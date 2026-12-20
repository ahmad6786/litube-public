//! Downloads: fetch a video to disk with the yt-dlp sidecar and keep a
//! small JSON registry (status, progress, path, size) in the app data
//! dir. The download itself runs in a background blocking thread so the
//! UI stays responsive; the frontend polls `list_downloads` for status.

use serde::{Deserialize, Serialize};
use std::io::{BufRead, BufReader};
use std::path::Path;
use std::sync::Mutex;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DownloadItem {
    pub video_id: String,
    pub title: String,
    pub channel_name: String,
    /// Channel id (UC...), when known. Old registry entries lack it.
    #[serde(default)]
    pub channel_id: Option<String>,
    /// "downloading" | "done" | "error" | "missing"
    pub status: String,
    /// 0.0..=1.0 while downloading.
    pub progress: f32,
    pub file_path: String,
    /// Local cached thumbnail (<downloads>/thumbs/<video_id>.jpg).
    /// Old registry entries lack it.
    #[serde(default)]
    pub thumb_path: Option<String>,
    pub size_bytes: Option<u64>,
    pub error: Option<String>,
}

/// Max total size of cached video thumbnails (64 MiB, oldest evicted first).
const THUMBS_MAX_BYTES: u64 = 64 * 1024 * 1024;

/// Guards registry read-modify-write cycles.
static REGISTRY_LOCK: Mutex<()> = Mutex::new(());

/// Keep only filename-safe characters (Arabic letters are alphanumeric
/// in Unicode, so Arabic titles survive). Never empty.
pub fn sanitize_filename(title: &str) -> String {
    let mut out: String = title
        .chars()
        .map(|c| {
            if c.is_alphanumeric()
                || c == ' '
                || c == '-'
                || c == '_'
                || c == '.'
                || c == '('
                || c == ')'
            {
                c
            } else {
                '_'
            }
        })
        .collect();
    while out.contains("  ") {
        out = out.replace("  ", " ");
    }
    let out = out.trim().trim_matches('.').trim().to_string();
    if out.is_empty() {
        "video".to_string()
    } else {
        out
    }
}

fn read_registry_file(path: &Path) -> Vec<DownloadItem> {
    match std::fs::read_to_string(path) {
        Ok(text) => serde_json::from_str(&text).unwrap_or_default(),
        Err(_) => Vec::new(),
    }
}

fn write_registry_file(path: &Path, items: &[DownloadItem]) {
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    if let Ok(text) = serde_json::to_string_pretty(items) {
        let _ = std::fs::write(path, text);
    }
}

/// Load the registry, apply `f`, save it back — under one lock.
fn with_registry<F, R>(path: &Path, f: F) -> R
where
    F: FnOnce(&mut Vec<DownloadItem>) -> R,
{
    let _guard = REGISTRY_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let mut items = read_registry_file(path);
    let r = f(&mut items);
    write_registry_file(path, &items);
    r
}

/// Parse a yt-dlp progress line into 0.0..=1.0.
/// Lines look like: "[download]  45.2% of 123.45MiB at  1.20MiB/s ETA 00:42"
pub fn parse_progress_line(line: &str) -> Option<f32> {
    let line = line.trim();
    let line = line.strip_prefix("[download]")?.trim();
    let pct: f32 = line.split('%').next()?.trim().parse().ok()?;
    Some((pct / 100.0).clamp(0.0, 1.0))
}

fn update_progress(registry_path: &Path, video_id: &str, progress: f32) {
    with_registry(registry_path, |items| {
        if let Some(it) = items.iter_mut().find(|i| i.video_id == video_id) {
            it.progress = progress;
        }
    });
}

fn finish_download(registry_path: &Path, video_id: &str, ok: bool, error: Option<String>) {
    with_registry(registry_path, |items| {
        if let Some(it) = items.iter_mut().find(|i| i.video_id == video_id) {
            if ok && Path::new(&it.file_path).exists() {
                it.status = "done".to_string();
                it.progress = 1.0;
                it.size_bytes = std::fs::metadata(&it.file_path).ok().map(|m| m.len());
                it.error = None;
            } else {
                it.status = "error".to_string();
                it.error = Some(error.unwrap_or_else(|| "فشل التنزيل".to_string()));
            }
        }
    });
}

/// The blocking yt-dlp run: streams progress lines into the registry,
/// then marks the download done or failed.
/// `quality` caps the height (None = best available).
fn run_ytdlp_download(
    ytdlp_path: &Path,
    video_id: &str,
    registry_id: &str,
    out_path: &Path,
    registry_path: &Path,
    quality: Option<u32>,
    trim: Option<(f64, f64)>,
    ffmpeg_path: Option<&Path>,
    codec: Option<String>,
    disable_hdr: bool,
) {
    let watch = format!("https://www.youtube.com/watch?v={video_id}");
    let out_arg = out_path.to_string_lossy().to_string();
    // #15: preferred codec / disable HDR, via the shared selector.
    // Auto + HDR allowed keeps the exact legacy format string.
    let format = crate::format_selector(quality, codec.as_deref(), disable_hdr, false);
    let mut cmd = std::process::Command::new(ytdlp_path);
    cmd.args([
        "--extractor-args",
        "youtube:player_client=android",
        "-f",
        &format,
        "-o",
        &out_arg,
        "--no-playlist",
        "--newline",
        "--progress",
    ]);
    if let Some((start, end)) = trim {
        // Trimmed download: only the [start, end] section (seconds).
        // Needs ffmpeg for cutting; bundled as a sidecar resource.
        let section = format!("*{start}-{end}");
        cmd.args(["--download-sections", &section, "--force-keyframes-at-cuts"]);
        if let Some(ff) = ffmpeg_path {
            cmd.args(["--ffmpeg-location", &ff.to_string_lossy()]);
        }
    }
    cmd.arg(&watch)
        .stdout(std::process::Stdio::piped())
        .stderr(std::process::Stdio::piped());
    let mut child = match cmd.spawn() {
        Ok(c) => c,
        Err(e) => {
            finish_download(registry_path, registry_id, false, Some(format!("تعذّر تشغيل yt-dlp: {e}")));
            return;
        }
    };
    let mut last_pct = -1i32;
    if let Some(stdout) = child.stdout.take() {
        let reader = BufReader::new(stdout);
        for line in reader.lines() {
            let line = match line {
                Ok(l) => l,
                Err(_) => continue,
            };
            if let Some(p) = parse_progress_line(&line) {
                let pct = (p * 100.0) as i32;
                if pct != last_pct {
                    last_pct = pct;
                    update_progress(registry_path, registry_id, p);
                }
            }
        }
    }
    let status = child.wait();
    match status {
        Ok(s) if s.success() && out_path.exists() => {
            finish_download(registry_path, registry_id, true, None);
        }
        _ => {
            let stderr = child
                .stderr
                .take()
                .map(|mut e| {
                    let mut buf = String::new();
                    use std::io::Read;
                    let _ = e.read_to_string(&mut buf);
                    buf
                })
                .unwrap_or_default();
            let err = stderr
                .lines()
                .find(|l| l.contains("ERROR"))
                .unwrap_or("فشل التنزيل")
                .trim()
                .to_string();
            finish_download(registry_path, registry_id, false, Some(err));
        }
    }
}

/// Fetch a video thumbnail into `<downloads>/thumbs/<video_id>.jpg`
/// and record its path in the registry. Best effort: any failure is
/// silently ignored — the download itself is unaffected.
async fn fetch_thumbnail(
    video_id: &str,
    url: &str,
    thumbs_dir: &Path,
    registry_path: &Path,
) {
    let bytes = match crate::http_client().get(url).send().await {
        Ok(r) => match r.bytes().await {
            Ok(b) => b,
            Err(_) => return,
        },
        Err(_) => return,
    };
    if bytes.is_empty() {
        return;
    }
    let _ = std::fs::create_dir_all(thumbs_dir);
    let path = thumbs_dir.join(format!("{video_id}.jpg"));
    if std::fs::write(&path, &bytes).is_err() {
        return;
    }
    let path_str = path.to_string_lossy().to_string();
    with_registry(registry_path, |items| {
        if let Some(it) = items.iter_mut().find(|i| i.video_id == video_id) {
            it.thumb_path = Some(path_str);
        }
    });
    prune_thumbs(thumbs_dir, registry_path);
}

/// Cap the thumbnails cache at 64 MiB, evicting the oldest files
/// first. Evicted files also lose their `thumb_path` registry entry.
fn prune_thumbs(thumbs_dir: &Path, registry_path: &Path) {
    let mut entries: Vec<(u64, u64, std::path::PathBuf)> = Vec::new();
    let Ok(rd) = std::fs::read_dir(thumbs_dir) else {
        return;
    };
    let mut total: u64 = 0;
    for e in rd.flatten() {
        let p = e.path();
        if p.extension().and_then(|x| x.to_str()) != Some("jpg") {
            continue;
        }
        let Ok(md) = e.metadata() else {
            continue;
        };
        let mtime = md
            .modified()
            .ok()
            .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
            .map(|d| d.as_secs())
            .unwrap_or(0);
        total += md.len();
        entries.push((mtime, md.len(), p));
    }
    if total <= THUMBS_MAX_BYTES {
        return;
    }
    entries.sort_by_key(|(mtime, _, _)| *mtime); // oldest first
    let mut removed: Vec<String> = Vec::new();
    for (_, size, path) in entries {
        if total <= THUMBS_MAX_BYTES {
            break;
        }
        if std::fs::remove_file(&path).is_ok() {
            total = total.saturating_sub(size);
            if let Some(stem) = path.file_stem().and_then(|s| s.to_str()) {
                removed.push(stem.to_string());
            }
        }
    }
    if !removed.is_empty() {
        with_registry(registry_path, |items| {
            for it in items.iter_mut() {
                if let Some(tp) = &it.thumb_path {
                    if removed
                        .iter()
                        .any(|vid| tp.ends_with(&format!("{vid}.jpg")))
                    {
                        it.thumb_path = None;
                    }
                }
            }
        });
    }
}

/// Resolve a channel's avatar to a cached local file, so it stays
/// visible offline. Disk-first: an existing cached file is returned
/// without any network. Otherwise the avatar URL is resolved via the
/// Innertube channel page and the image is downloaded into
/// `<app_data>/avatars/<channel_id>.jpg`.
pub async fn channel_avatar(channel_id: &str, app_data_dir: &Path) -> Result<String, String> {
    let safe_id: String = channel_id
        .chars()
        .filter(|c| c.is_alphanumeric() || *c == '-' || *c == '_')
        .collect();
    if safe_id.is_empty() {
        return Err("معرّف قناة غير صالح".to_string());
    }
    let dir = app_data_dir.join("avatars");
    let path = dir.join(format!("{safe_id}.jpg"));
    if path.exists() {
        return Ok(path.to_string_lossy().to_string());
    }
    let page = crate::community::get_channel_page(channel_id).await?;
    let url = page
        .avatar_url
        .ok_or_else(|| "لا توجد صورة للقناة".to_string())?;
    let bytes = crate::http_client()
        .get(&url)
        .send()
        .await
        .map_err(|e| format!("تعذّر تنزيل صورة القناة: {e}"))?
        .bytes()
        .await
        .map_err(|e| format!("تعذّر قراءة صورة القناة: {e}"))?;
    if bytes.is_empty() {
        return Err("صورة القناة فارغة".to_string());
    }
    let _ = std::fs::create_dir_all(&dir);
    std::fs::write(&path, &bytes)
        .map_err(|e| format!("تعذّر حفظ صورة القناة: {e}"))?;
    Ok(path.to_string_lossy().to_string())
}

/// Start a download in the background and return its registry entry.
/// If the video is already downloaded (file exists) or already
/// downloading, the existing entry is returned and nothing is started.
/// `quality` caps the height (None = best available).
#[allow(clippy::too_many_arguments)]
pub async fn start_download(
    video_id: &str,
    title: &str,
    channel_name: &str,
    channel_id: Option<String>,
    thumbnail_url: Option<String>,
    quality: Option<u32>,
    trim_start: Option<f64>,
    trim_end: Option<f64>,
    codec: Option<String>,
    disable_hdr: bool,
    ytdlp_path: &Path,
    ffmpeg_path: Option<&Path>,
    downloads_dir: &Path,
    registry_path: &Path,
) -> Result<DownloadItem, String> {
    let _ = std::fs::create_dir_all(downloads_dir);
    // A trimmed download is its own registry entry/file, so it never
    // clashes with (or is deduped against) a full download of the video.
    let trim = match (trim_start, trim_end) {
        (Some(s), Some(e)) if e > s && s >= 0.0 => Some((s, e)),
        _ => None,
    };
    let registry_id = match trim {
        Some((s, e)) => format!("{video_id}-trim{}-{}", s as u64, e as u64),
        None => video_id.to_string(),
    };
    let filename = format!("{} - {}.mp4", registry_id, sanitize_filename(title));
    let file_path = downloads_dir.join(filename);
    let file_path_str = file_path.to_string_lossy().to_string();
    let (item, is_new) = with_registry(registry_path, |items| {
        if let Some(existing) = items.iter().find(|i| i.video_id == registry_id) {
            if existing.status == "done" && Path::new(&existing.file_path).exists() {
                return (Some(existing.clone()), false);
            }
            if existing.status == "downloading" {
                return (Some(existing.clone()), false);
            }
        }
        let item = DownloadItem {
            video_id: registry_id.clone(),
            title: title.to_string(),
            channel_name: channel_name.to_string(),
            channel_id: channel_id.clone(),
            status: "downloading".to_string(),
            progress: 0.0,
            file_path: file_path_str.clone(),
            thumb_path: None,
            size_bytes: None,
            error: None,
        };
        items.retain(|i| i.video_id != registry_id);
        items.push(item.clone());
        (Some(item), true)
    });
    let item = item.ok_or_else(|| "تعذّر بدء التنزيل".to_string())?;
    if is_new {
        // Thumbnail: one small fetch at download time, cached on disk.
        if let Some(url) = thumbnail_url {
            let thumbs = downloads_dir.join("thumbs");
            let registry = registry_path.to_path_buf();
            let vid = registry_id.clone();
            tokio::spawn(async move {
                fetch_thumbnail(&vid, &url, &thumbs, &registry).await;
            });
        }
        let ytdlp = ytdlp_path.to_path_buf();
        let ffmpeg = ffmpeg_path.map(|p| p.to_path_buf());
        let out_path = file_path.clone();
        let registry = registry_path.to_path_buf();
        let vid = video_id.to_string();
        let reg_id = registry_id.clone();
        tokio::task::spawn_blocking(move || {
            run_ytdlp_download(
                &ytdlp,
                &vid,
                &reg_id,
                &out_path,
                &registry,
                quality,
                trim,
                ffmpeg.as_deref(),
                codec,
                disable_hdr,
            );
        });
    }
    Ok(item)
}

/// All downloads, newest last. Entries whose file vanished are
/// reported as "missing".
pub fn list_downloads(registry_path: &Path) -> Vec<DownloadItem> {
    with_registry(registry_path, |items| {
        for it in items.iter_mut() {
            if it.status == "done" && !Path::new(&it.file_path).exists() {
                it.status = "missing".to_string();
            }
        }
        items.clone()
    })
}

/// Remove a download: delete its file and its cached thumbnail,
/// and drop the registry entry.
pub fn delete_download(video_id: &str, registry_path: &Path) -> Result<(), String> {
    with_registry(registry_path, |items| {
        if let Some(pos) = items.iter().position(|i| i.video_id == video_id) {
            let item = items.remove(pos);
            let _ = std::fs::remove_file(&item.file_path);
            if let Some(tp) = &item.thumb_path {
                let _ = std::fs::remove_file(tp);
            }
        }
    });
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn filename_sanitizing() {
        assert_eq!(sanitize_filename("Hello World!"), "Hello World_");
        assert_eq!(sanitize_filename("فيديو: اختبار/جديد؟"), "فيديو_ اختبار_جديد_");
        assert_eq!(sanitize_filename("a/b\\c:d*e?f\"g<h>i|j"), "a_b_c_d_e_f_g_h_i_j");
        assert_eq!(sanitize_filename(""), "video");
        assert_eq!(sanitize_filename("..."), "video");
        assert_eq!(sanitize_filename("  spaced  out  "), "spaced out");
    }

    #[test]
    fn progress_line_parsing() {
        let p = parse_progress_line("[download]  45.2% of 123.45MiB at  1.20MiB/s ETA 00:42")
            .expect("should parse");
        assert!((p - 0.452).abs() < 0.001);
        assert_eq!(parse_progress_line("[download] 100% of 10.00MiB"), Some(1.0));
        assert_eq!(parse_progress_line("[download] Downloading item 1 of 1"), None);
        assert_eq!(parse_progress_line("[youtube] Extracting URL"), None);
        assert_eq!(parse_progress_line(""), None);
    }

    #[test]
    fn registry_round_trip() {
        let dir = std::env::temp_dir().join(format!(
            "litube_dl_test_{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let registry = dir.join("downloads.json");
        let item = DownloadItem {
            video_id: "abc123".to_string(),
            title: "Test".to_string(),
            channel_name: "Ch".to_string(),
            channel_id: Some("UCtest".to_string()),
            status: "done".to_string(),
            progress: 1.0,
            file_path: dir.join("abc123 - Test.mp4").to_string_lossy().to_string(),
            thumb_path: Some(dir.join("thumbs").join("abc123.jpg").to_string_lossy().to_string()),
            size_bytes: Some(42),
            error: None,
        };
        with_registry(&registry, |items| items.push(item.clone()));
        let loaded = list_downloads(&registry);
        assert_eq!(loaded.len(), 1);
        // The file does not exist, so a "done" entry is reported missing.
        assert_eq!(loaded[0].status, "missing");
        assert_eq!(loaded[0].video_id, "abc123");
        // A "missing" entry keeps its cached thumbnail path.
        assert_eq!(loaded[0].thumb_path, item.thumb_path);
        delete_download("abc123", &registry).unwrap();
        assert!(list_downloads(&registry).is_empty());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn old_registry_entries_still_load() {
        // v5.0 entries have neither channel_id nor thumb_path.
        let old = r#"[{"video_id":"x","title":"T","channel_name":"C","status":"done","progress":1.0,"file_path":"C:\\x.mp4","size_bytes":null,"error":null}]"#;
        let items: Vec<DownloadItem> = serde_json::from_str(old).unwrap();
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].video_id, "x");
        assert_eq!(items[0].channel_id, None);
        assert_eq!(items[0].thumb_path, None);
    }
}
