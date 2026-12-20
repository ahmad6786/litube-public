//! Order-2 features (Atlas): SponsorBlock, DeArrow, subtitles/transcript,
//! chapters, storyboard previews, metered-connection check.
//!
//! Data sources (all free, no API key, no tracking beyond the request
//! itself):
//! - SponsorBlock / DeArrow: the public sponsor.ajay.app API. Only the
//!   video ID is sent (the hash-prefix privacy variant needs SHA-256,
//!   which would mean a new dependency; noted in the delivery report).
//! - Chapters / subtitle tracks / storyboard: one `yt-dlp -J` metadata
//!   dump per video (the sidecar the app already ships), parsed here.
//! - Subtitle cues: the track URL yt-dlp reports (json3 preferred,
//!   WebVTT fallback), parsed into timed cues for both the on-screen
//!   subtitles and the searchable transcript.

use serde::{Deserialize, Serialize};
use std::path::Path;

use super::http_client;

// ---------------------------------------------------------------------
// SponsorBlock (#1)
// ---------------------------------------------------------------------

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SponsorSegment {
    pub start: f64,
    pub end: f64,
    pub category: String,
}

/// Skip segments for a video, restricted to `categories`
/// (sponsor, selfpromo, interaction, intro, outro, preview,
/// music_offtopic, filler). Empty vec when the video has none
/// (the API answers 404 in that case — not an error for us).
pub async fn sponsorblock_segments(
    video_id: &str,
    categories: &[String],
) -> Result<Vec<SponsorSegment>, String> {
    if categories.is_empty() {
        return Ok(Vec::new());
    }
    let cats = categories
        .iter()
        .map(|c| format!("\"{}\"", c.replace('"', "")))
        .collect::<Vec<_>>()
        .join(",");
    let url = format!(
        "https://sponsor.ajay.app/api/skipSegments?videoID={}&categories=[{}]",
        urlencode(video_id),
        urlencode(&format!("[{cats}]")).replace("%5B", "[").replace("%5D", "]")
    );
    let resp = http_client()
        .get(&url)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بـ SponsorBlock: {e}"))?;
    if resp.status().as_u16() == 404 {
        return Ok(Vec::new());
    }
    let v: serde_json::Value = resp
        .json()
        .await
        .map_err(|e| format!("تعذّر قراءة ردّ SponsorBlock: {e}"))?;
    Ok(parse_sponsor_segments(&v))
}

pub fn parse_sponsor_segments(v: &serde_json::Value) -> Vec<SponsorSegment> {
    let mut out = Vec::new();
    if let Some(arr) = v.as_array() {
        for item in arr {
            // Only auto-skippable segments; "mute"/"full"/"poi" are left alone.
            let action = item.get("actionType").and_then(|x| x.as_str()).unwrap_or("skip");
            if action != "skip" {
                continue;
            }
            let seg = match item.get("segment").and_then(|x| x.as_array()) {
                Some(s) if s.len() >= 2 => s,
                _ => continue,
            };
            let start = seg[0].as_f64().unwrap_or(0.0);
            let end = seg[1].as_f64().unwrap_or(0.0);
            if end <= start {
                continue;
            }
            out.push(SponsorSegment {
                start,
                end,
                category: item
                    .get("category")
                    .and_then(|x| x.as_str())
                    .unwrap_or("sponsor")
                    .to_string(),
            });
        }
    }
    out.sort_by(|a, b| a.start.partial_cmp(&b.start).unwrap_or(std::cmp::Ordering::Equal));
    out
}

// ---------------------------------------------------------------------
// DeArrow (#3)
// ---------------------------------------------------------------------

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DearrowBranding {
    /// Community calm title, when one exists and differs from the original.
    pub title: Option<String>,
    /// Timestamp (seconds) of the community thumbnail frame, if any.
    pub thumbnail_time: Option<f64>,
    /// Ready-to-use thumbnail image URL for that frame, if any.
    pub thumbnail_url: Option<String>,
}

pub async fn dearrow_branding(video_id: &str) -> Result<DearrowBranding, String> {
    let url = format!(
        "https://sponsor.ajay.app/api/branding?videoID={}",
        urlencode(video_id)
    );
    let resp = http_client()
        .get(&url)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بـ DeArrow: {e}"))?;
    if resp.status().as_u16() == 404 {
        return Ok(DearrowBranding { title: None, thumbnail_time: None, thumbnail_url: None });
    }
    let v: serde_json::Value = resp
        .json()
        .await
        .map_err(|e| format!("تعذّر قراءة ردّ DeArrow: {e}"))?;
    Ok(parse_dearrow(&v, video_id))
}

pub fn parse_dearrow(v: &serde_json::Value, video_id: &str) -> DearrowBranding {
    // Titles: pick the best-voted non-original one.
    let mut best_title: Option<(i64, String)> = None;
    if let Some(titles) = v.get("titles").and_then(|x| x.as_array()) {
        for t in titles {
            if t.get("original").and_then(|x| x.as_bool()).unwrap_or(false) {
                continue;
            }
            let title = t.get("title").and_then(|x| x.as_str()).unwrap_or("").trim();
            if title.is_empty() {
                continue;
            }
            let votes = t.get("votes").and_then(|x| x.as_i64()).unwrap_or(0);
            if best_title.as_ref().map(|(bv, _)| votes > *bv).unwrap_or(true) {
                best_title = Some((votes, title.to_string()));
            }
        }
    }
    // Thumbnails: best-voted non-original frame timestamp.
    let mut best_thumb: Option<(i64, f64)> = None;
    if let Some(thumbs) = v.get("thumbnails").and_then(|x| x.as_array()) {
        for t in thumbs {
            if t.get("original").and_then(|x| x.as_bool()).unwrap_or(false) {
                continue;
            }
            let ts = match t.get("timestamp").and_then(|x| x.as_f64()) {
                Some(x) => x,
                None => continue,
            };
            let votes = t.get("votes").and_then(|x| x.as_i64()).unwrap_or(0);
            if best_thumb.as_ref().map(|(bv, _)| votes > *bv).unwrap_or(true) {
                best_thumb = Some((votes, ts));
            }
        }
    }
    let thumbnail_time = best_thumb.map(|(_, ts)| ts);
    let thumbnail_url = thumbnail_time.map(|ts| {
        format!(
            "https://dearrow-thumb.ajay.app/api/v1/getThumbnail?videoID={}&time={}",
            urlencode(video_id),
            ts
        )
    });
    DearrowBranding {
        title: best_title.map(|(_, t)| t),
        thumbnail_time,
        thumbnail_url,
    }
}

// ---------------------------------------------------------------------
// Video extras via yt-dlp -J (#2 subtitles, #5 chapters, #10 transcript,
// #11 storyboard, #32 link metadata)
// ---------------------------------------------------------------------

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Chapter {
    pub title: String,
    pub start: f64,
    pub end: Option<f64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SubtitleTrack {
    pub lang: String,
    pub name: String,
    /// true = auto-generated captions, false = uploaded subtitles.
    pub auto: bool,
    pub url: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Storyboard {
    pub columns: u32,
    pub rows: u32,
    /// Sprite-sheet image URLs, in order.
    pub sheets: Vec<String>,
    pub duration: Option<f64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct VideoExtras {
    pub video_id: String,
    pub title: String,
    pub channel_name: String,
    pub channel_id: Option<String>,
    pub duration_seconds: Option<f64>,
    pub thumbnail_url: Option<String>,
    pub chapters: Vec<Chapter>,
    pub subtitles: Vec<SubtitleTrack>,
    pub storyboard: Option<Storyboard>,
}

/// One yt-dlp metadata dump for a video. Used lazily by the UI only
/// when a feature that needs it is enabled (and its net policy allows).
pub async fn get_video_extras(video_id: &str, ytdlp_path: &Path) -> Result<VideoExtras, String> {
    let watch = format!("https://www.youtube.com/watch?v={video_id}");
    let path = ytdlp_path.to_path_buf();
    let joined = tokio::time::timeout(
        std::time::Duration::from_secs(90),
        tokio::task::spawn_blocking(move || {
            std::process::Command::new(&path)
                .args([
                    "--extractor-args",
                    "youtube:player_client=android",
                    "-J",
                    "--no-playlist",
                    "--no-warnings",
                    &watch,
                ])
                .output()
        }),
    )
    .await
    .map_err(|_| "انتهت مهلة جلب بيانات الفيديو".to_string())?;
    let out = joined
        .map_err(|e| format!("تعذّر تشغيل yt-dlp: {e}"))?
        .map_err(|e| format!("تعذّر تشغيل yt-dlp: {e}"))?;
    if !out.status.success() {
        let stderr = String::from_utf8_lossy(&out.stderr);
        let first_err = stderr
            .lines()
            .find(|l| l.contains("ERROR"))
            .unwrap_or("تعذّر جلب بيانات الفيديو")
            .trim()
            .to_string();
        return Err(first_err);
    }
    let v: serde_json::Value = serde_json::from_slice(&out.stdout)
        .map_err(|e| format!("تعذّر قراءة بيانات الفيديو: {e}"))?;
    Ok(parse_video_extras(&v, video_id))
}

pub fn parse_video_extras(v: &serde_json::Value, video_id: &str) -> VideoExtras {
    let chapters = v
        .get("chapters")
        .and_then(|x| x.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|c| {
                    Some(Chapter {
                        title: c.get("title")?.as_str()?.to_string(),
                        start: c.get("start_time")?.as_f64()?,
                        end: c.get("end_time").and_then(|x| x.as_f64()),
                    })
                })
                .collect()
        })
        .unwrap_or_default();

    let mut subtitles = Vec::new();
    collect_subtitle_tracks(v.get("subtitles"), false, &mut subtitles);
    collect_subtitle_tracks(v.get("automatic_captions"), true, &mut subtitles);

    // Storyboard: yt-dlp exposes sprite sheets as formats with
    // format_id "sb0"/"sb1"/... (best resolution first). Each has
    // columns/rows and fragments[] = the sheet images.
    let mut storyboard: Option<Storyboard> = None;
    if let Some(formats) = v.get("formats").and_then(|x| x.as_array()) {
        for f in formats {
            let fid = f.get("format_id").and_then(|x| x.as_str()).unwrap_or("");
            if !fid.starts_with("sb") {
                continue;
            }
            let columns = f.get("columns").and_then(|x| x.as_u64()).unwrap_or(0) as u32;
            let rows = f.get("rows").and_then(|x| x.as_u64()).unwrap_or(0) as u32;
            let sheets: Vec<String> = f
                .get("fragments")
                .and_then(|x| x.as_array())
                .map(|arr| {
                    arr.iter()
                        .filter_map(|fr| fr.get("url").and_then(|u| u.as_str()).map(|s| s.to_string()))
                        .collect()
                })
                .unwrap_or_default();
            if columns > 0 && rows > 0 && !sheets.is_empty() {
                storyboard = Some(Storyboard {
                    columns,
                    rows,
                    sheets,
                    duration: v.get("duration").and_then(|x| x.as_f64()),
                });
                break; // first sb format is the highest resolution
            }
        }
    }

    VideoExtras {
        video_id: video_id.to_string(),
        title: v.get("title").and_then(|x| x.as_str()).unwrap_or("").to_string(),
        channel_name: v
            .get("channel")
            .or_else(|| v.get("uploader"))
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .to_string(),
        channel_id: v
            .get("channel_id")
            .and_then(|x| x.as_str())
            .map(|s| s.to_string()),
        duration_seconds: v.get("duration").and_then(|x| x.as_f64()),
        thumbnail_url: v
            .get("thumbnail")
            .and_then(|x| x.as_str())
            .map(|s| s.to_string()),
        chapters,
        subtitles,
        storyboard,
    }
}

/// yt-dlp subtitle dict: { lang: [ {ext, url, name}, ... ], ... }.
/// Prefer json3 (easiest exact timing), then vtt.
fn collect_subtitle_tracks(
    dict: Option<&serde_json::Value>,
    auto: bool,
    out: &mut Vec<SubtitleTrack>,
) {
    let dict = match dict.and_then(|x| x.as_object()) {
        Some(d) => d,
        None => return,
    };
    for (lang, formats) in dict {
        let formats = match formats.as_array() {
            Some(f) => f,
            None => continue,
        };
        let pick = |ext: &str| {
            formats.iter().find(|f| {
                f.get("ext").and_then(|x| x.as_str()) == Some(ext)
                    && f.get("url").and_then(|x| x.as_str()).is_some()
            })
        };
        let chosen = pick("json3").or_else(|| pick("vtt")).or_else(|| pick("srv3"));
        if let Some(f) = chosen {
            out.push(SubtitleTrack {
                lang: lang.clone(),
                name: f
                    .get("name")
                    .and_then(|x| x.as_str())
                    .unwrap_or(lang)
                    .to_string(),
                auto,
                url: f.get("url").and_then(|x| x.as_str()).unwrap_or("").to_string(),
            });
        }
    }
    // Manual tracks first, then by language code — stable UI order.
    out.sort_by(|a, b| (a.auto, a.lang.clone()).cmp(&(b.auto, b.lang.clone())));
}

// ---------------------------------------------------------------------
// Subtitle cues (#2 on-screen subtitles, #10 transcript)
// ---------------------------------------------------------------------

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SubtitleCue {
    pub start: f64,
    pub end: f64,
    pub text: String,
}

/// Fetch and parse one subtitle track URL (json3 or WebVTT).
/// Only YouTube timedtext URLs are accepted — this is not a generic
/// URL fetcher.
pub async fn get_subtitle_cues(url: &str) -> Result<Vec<SubtitleCue>, String> {
    if !url.starts_with("https://www.youtube.com/api/timedtext") {
        return Err("رابط ترجمة غير صالح".to_string());
    }
    let text = http_client()
        .get(url)
        .send()
        .await
        .map_err(|e| format!("تعذّر جلب الترجمة: {e}"))?
        .text()
        .await
        .map_err(|e| format!("تعذّر قراءة الترجمة: {e}"))?;
    Ok(parse_subtitle_cues(&text))
}

pub fn parse_subtitle_cues(text: &str) -> Vec<SubtitleCue> {
    let trimmed = text.trim_start();
    if trimmed.starts_with('{') {
        if let Ok(v) = serde_json::from_str::<serde_json::Value>(text) {
            return parse_json3_cues(&v);
        }
    }
    parse_vtt_cues(text)
}

/// YouTube json3: { events: [ { tStartMs, dDurationMs, segs: [{utf8}] } ] }
pub fn parse_json3_cues(v: &serde_json::Value) -> Vec<SubtitleCue> {
    let mut out = Vec::new();
    if let Some(events) = v.get("events").and_then(|x| x.as_array()) {
        for ev in events {
            let start = ev.get("tStartMs").and_then(|x| x.as_f64()).unwrap_or(0.0) / 1000.0;
            let dur = ev.get("dDurationMs").and_then(|x| x.as_f64()).unwrap_or(0.0) / 1000.0;
            let mut text = String::new();
            if let Some(segs) = ev.get("segs").and_then(|x| x.as_array()) {
                for s in segs {
                    if let Some(t) = s.get("utf8").and_then(|x| x.as_str()) {
                        text.push_str(t);
                    }
                }
            }
            let text = text.trim().to_string();
            if text.is_empty() {
                continue;
            }
            out.push(SubtitleCue {
                start,
                end: if dur > 0.0 { start + dur } else { start + 3.0 },
                text,
            });
        }
    }
    out
}

/// Minimal WebVTT parser (cue timing lines + following text lines).
pub fn parse_vtt_cues(text: &str) -> Vec<SubtitleCue> {
    let mut out: Vec<SubtitleCue> = Vec::new();
    let mut current: Option<(f64, f64, Vec<String>)> = None;
    let flush = |cur: &mut Option<(f64, f64, Vec<String>)>, out: &mut Vec<SubtitleCue>| {
        if let Some((start, end, lines)) = cur.take() {
            let joined = lines.join(" ").trim().to_string();
            // Auto-captions repeat rolling text; drop exact repeats.
            if !joined.is_empty() && out.last().map(|c: &SubtitleCue| c.text != joined).unwrap_or(true) {
                out.push(SubtitleCue { start, end, text: joined });
            }
        }
    };
    for line in text.lines() {
        let line = line.trim();
        if line.contains("-->") {
            flush(&mut current, &mut out);
            let mut parts = line.split("-->");
            let start = parts.next().and_then(parse_vtt_time).unwrap_or(0.0);
            let end = parts
                .next()
                .and_then(|s| s.split_whitespace().next())
                .and_then(parse_vtt_time)
                .unwrap_or(start + 3.0);
            current = Some((start, end, Vec::new()));
        } else if line.is_empty() {
            flush(&mut current, &mut out);
        } else if let Some((_, _, lines)) = current.as_mut() {
            if line != "WEBVTT" && !line.starts_with("NOTE") {
                lines.push(strip_vtt_tags(line));
            }
        }
    }
    flush(&mut current, &mut out);
    out
}

fn parse_vtt_time(s: &str) -> Option<f64> {
    let s = s.trim().replace(',', ".");
    let mut total = 0.0f64;
    for part in s.split(':') {
        total = total * 60.0 + part.parse::<f64>().ok()?;
    }
    Some(total)
}

fn strip_vtt_tags(line: &str) -> String {
    let mut out = String::new();
    let mut in_tag = false;
    for c in line.chars() {
        match c {
            '<' => in_tag = true,
            '>' => in_tag = false,
            _ if !in_tag => out.push(c),
            _ => {}
        }
    }
    out.trim().to_string()
}

// ---------------------------------------------------------------------
// Metered connection (net policies on Windows: "data" = metered)
// ---------------------------------------------------------------------

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ConnectionInfo {
    /// true when Windows reports the current connection as metered
    /// (mobile data / hotspot / a Wi-Fi network marked metered).
    pub metered: bool,
    /// false when the check could not run (non-Windows / API failure);
    /// the UI then treats the connection as unmetered (best effort).
    pub known: bool,
}

/// Ask Windows (via the WinRT NetworkInformation API through
/// PowerShell — no new crate needed) whether the internet connection
/// profile is metered: NetworkCostType Fixed/Variable = metered,
/// Unrestricted = not.
pub fn connection_metered() -> ConnectionInfo {
    #[cfg(windows)]
    {
        let script = "[Windows.Networking.Connectivity.NetworkInformation,Windows.Networking.Connectivity,ContentType=WindowsRuntime] | Out-Null; \
            $p = [Windows.Networking.Connectivity.NetworkInformation]::GetInternetConnectionProfile(); \
            if ($null -eq $p) { 'unknown' } else { $p.GetConnectionCost().NetworkCostType.ToString() }";
        let out = std::process::Command::new("powershell")
            .args(["-NoProfile", "-NonInteractive", "-Command", script])
            .output();
        if let Ok(out) = out {
            let s = String::from_utf8_lossy(&out.stdout).trim().to_lowercase();
            return match s.as_str() {
                "unrestricted" => ConnectionInfo { metered: false, known: true },
                "fixed" | "variable" => ConnectionInfo { metered: true, known: true },
                _ => ConnectionInfo { metered: false, known: false },
            };
        }
        ConnectionInfo { metered: false, known: false }
    }
    #[cfg(not(windows))]
    {
        ConnectionInfo { metered: false, known: false }
    }
}

fn urlencode(s: &str) -> String {
    let mut out = String::new();
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char)
            }
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sponsor_segments_parsing() {
        let v = serde_json::json!([
            {"segment": [10.0, 25.5], "category": "sponsor", "actionType": "skip"},
            {"segment": [0.0, 5.0], "category": "intro", "actionType": "skip"},
            {"segment": [30.0, 32.0], "category": "sponsor", "actionType": "mute"},
            {"segment": [40.0, 40.0], "category": "filler", "actionType": "skip"}
        ]);
        let segs = parse_sponsor_segments(&v);
        assert_eq!(segs.len(), 2);
        assert_eq!(segs[0].category, "intro"); // sorted by start
        assert_eq!(segs[1].end, 25.5);
    }

    #[test]
    fn dearrow_parsing() {
        let v = serde_json::json!({
            "titles": [
                {"title": "ORIGINAL SHOUTY TITLE!!!", "original": true, "votes": 0},
                {"title": "Calm title", "original": false, "votes": 3}
            ],
            "thumbnails": [
                {"timestamp": 0.0, "original": true, "votes": 0},
                {"timestamp": 42.5, "original": false, "votes": 2}
            ]
        });
        let b = parse_dearrow(&v, "abc123");
        assert_eq!(b.title.as_deref(), Some("Calm title"));
        assert_eq!(b.thumbnail_time, Some(42.5));
        assert!(b.thumbnail_url.unwrap().contains("videoID=abc123"));
    }

    #[test]
    fn extras_parsing() {
        let v = serde_json::json!({
            "title": "T", "channel": "Ch", "channel_id": "UCx", "duration": 600.0,
            "thumbnail": "https://i.ytimg.com/vi/x/hq.jpg",
            "chapters": [{"title": "Intro", "start_time": 0.0, "end_time": 30.0}],
            "subtitles": {"ar": [{"ext": "vtt", "url": "https://www.youtube.com/api/timedtext?v=1", "name": "Arabic"}]},
            "automatic_captions": {"en": [{"ext": "json3", "url": "https://www.youtube.com/api/timedtext?v=2", "name": "English"}]},
            "formats": [
                {"format_id": "18", "ext": "mp4"},
                {"format_id": "sb0", "columns": 5, "rows": 5,
                 "fragments": [{"url": "https://i.ytimg.com/sb/x/0.jpg"}]}
            ]
        });
        let ex = parse_video_extras(&v, "x");
        assert_eq!(ex.chapters.len(), 1);
        assert_eq!(ex.subtitles.len(), 2);
        assert!(!ex.subtitles[0].auto); // manual first
        let sb = ex.storyboard.unwrap();
        assert_eq!(sb.columns, 5);
        assert_eq!(sb.sheets.len(), 1);
    }

    #[test]
    fn json3_and_vtt_cues() {
        let v = serde_json::json!({"events": [
            {"tStartMs": 1000, "dDurationMs": 2000, "segs": [{"utf8": "hello "}, {"utf8": "world"}]},
            {"tStartMs": 3000, "segs": [{"utf8": "\n"}]}
        ]});
        let cues = parse_json3_cues(&v);
        assert_eq!(cues.len(), 1);
        assert_eq!(cues[0].text, "hello world");
        assert_eq!(cues[0].end, 3.0);

        let vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:03.000\n<c>hello</c> there\n\n00:00:04.500 --> 00:00:06.000\nsecond line\n";
        let cues = parse_vtt_cues(vtt);
        assert_eq!(cues.len(), 2);
        assert_eq!(cues[0].text, "hello there");
        assert_eq!(cues[1].start, 4.5);
    }
}
