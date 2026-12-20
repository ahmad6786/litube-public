//! Core YouTube data access for LiTube Windows.
//!
//! v1 data sources (all sign-in free):
//! - Search: YouTube Innertube `search` endpoint (WEB client, native Rust).
//! - Playback: Innertube `player` endpoint first (direct muxed mp4 when
//!   available); falls back to a yt-dlp sidecar (Android player client)
//!   for the direct stream URL.
//! - Subscriptions: public YouTube channel RSS feeds (no sign-in).

use serde::{Deserialize, Serialize};
use std::path::Path;
use std::sync::Mutex;

pub mod auth;
pub mod community;
pub mod downloads;
pub mod features;
pub mod sync;

pub use auth::{AccountInfo, DeviceCode, Tokens};
pub use community::{ChannelPage, Comment, CommentsPage, PlaylistInfo, PlaylistPage};
pub use downloads::DownloadItem;

pub const USER_AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
const INNERTUBE_BASE: &str = "https://www.youtube.com/youtubei/v1";
const WEB_CLIENT_VERSION: &str = "2.20240111.09.00";

/// Fallback signatureTimestamp (sts) for the WEB player client. The sts
/// changes when YouTube ships a new player; it is refreshed from base.js
/// automatically when a player request fails (see `refresh_sts`).
static STS: Mutex<u64> = Mutex::new(20779);

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct VideoItem {
    pub video_id: String,
    pub title: String,
    pub channel_name: String,
    pub channel_id: Option<String>,
    pub duration_seconds: Option<u64>,
    pub view_count: Option<String>,
    pub thumbnail_url: Option<String>,
    pub published: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StreamInfo {
    pub video_id: String,
    pub stream_url: String,
    pub quality: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChannelInfo {
    pub channel_id: String,
    pub title: String,
}

fn http_client() -> reqwest::Client {
    reqwest::Client::builder()
        .user_agent(USER_AGENT)
        .timeout(std::time::Duration::from_secs(25))
        .build()
        .expect("http client")
}

fn client_context() -> serde_json::Value {
    serde_json::json!({
        "client": {
            "clientName": "WEB",
            "clientVersion": WEB_CLIENT_VERSION,
            "hl": "en",
            "gl": "US"
        }
    })
}

/// Text of a `title`/`ownerText`-style node: either `simpleText` or the
/// concatenation of `runs[].text`.
fn text_of(v: &serde_json::Value) -> String {
    if let Some(s) = v.get("simpleText").and_then(|x| x.as_str()) {
        return s.to_string();
    }
    let mut out = String::new();
    if let Some(runs) = v.get("runs").and_then(|x| x.as_array()) {
        for r in runs {
            if let Some(t) = r.get("text").and_then(|x| x.as_str()) {
                out.push_str(t);
            }
        }
    }
    out
}

/// "1:01:48" -> 3708, "12:34" -> 754, "45" -> 45.
pub fn parse_duration(s: &str) -> Option<u64> {
    let s = s.trim();
    if s.is_empty() || s.eq_ignore_ascii_case("LIVE") {
        return None;
    }
    let mut total: u64 = 0;
    for part in s.split(':') {
        let n: u64 = part.trim().parse().ok()?;
        total = total * 60 + n;
    }
    Some(total)
}

/// Pick the largest thumbnail (last in the list is usually the biggest).
fn best_thumbnail(v: &serde_json::Value) -> Option<String> {
    let thumbs = v.get("thumbnail")?.get("thumbnails")?.as_array()?;
    let mut best: Option<&serde_json::Value> = None;
    let mut best_w = 0u64;
    for t in thumbs {
        let w = t.get("width").and_then(|x| x.as_u64()).unwrap_or(0);
        if w >= best_w {
            best_w = w;
            best = Some(t);
        }
    }
    best.and_then(|t| t.get("url")).and_then(|u| u.as_str()).map(|s| s.to_string())
}

fn parse_video_renderer(vr: &serde_json::Value) -> Option<VideoItem> {
    let video_id = vr.get("videoId")?.as_str()?.to_string();
    let title = text_of(vr.get("title").unwrap_or(&serde_json::Value::Null));
    let title = if title.is_empty() {
        return None;
    } else {
        title
    };
    let mut channel_name = String::new();
    let mut channel_id: Option<String> = None;
    if let Some(owner) = vr.get("ownerText") {
        channel_name = text_of(owner);
        if let Some(runs) = owner.get("runs").and_then(|x| x.as_array()) {
            if let Some(first) = runs.first() {
                channel_id = first
                    .pointer("/navigationEndpoint/browseEndpoint/browseId")
                    .and_then(|x| x.as_str())
                    .map(|s| s.to_string());
            }
        }
    }
    if channel_name.is_empty() {
        channel_name = vr
            .pointer("/longBylineText/runs/0/text")
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .to_string();
    }
    let duration_seconds = vr
        .get("lengthText")
        .and_then(|x| x.get("simpleText"))
        .and_then(|x| x.as_str())
        .and_then(parse_duration);
    let view_count = vr
        .get("viewCountText")
        .and_then(|x| x.get("simpleText"))
        .and_then(|x| x.as_str())
        .map(|s| s.to_string());
    Some(VideoItem {
        video_id,
        title,
        channel_name,
        channel_id,
        duration_seconds,
        view_count,
        thumbnail_url: best_thumbnail(vr),
        published: None,
    })
}

/// Search YouTube (Innertube WEB client). First page only, videos only.
pub async fn search_youtube(query: &str) -> Result<Vec<VideoItem>, String> {
    let client = http_client();
    let body = serde_json::json!({
        "context": client_context(),
        "query": query,
    });
    let resp = client
        .post(format!("{INNERTUBE_BASE}/search"))
        .header("Content-Type", "application/json")
        .header("Origin", "https://www.youtube.com")
        .json(&body)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بيوتيوب: {e}"))?;
    let v: serde_json::Value = resp
        .json()
        .await
        .map_err(|e| format!("تعذّر قراءة نتيجة البحث: {e}"))?;
    let mut out: Vec<VideoItem> = Vec::new();
    let sections = v
        .pointer("/contents/twoColumnSearchResultsRenderer/primaryContents/sectionListRenderer/contents")
        .and_then(|x| x.as_array());
    if let Some(sections) = sections {
        for sec in sections {
            if let Some(items) = sec
                .pointer("/itemSectionRenderer/contents")
                .and_then(|x| x.as_array())
            {
                for it in items {
                    if let Some(vr) = it.get("videoRenderer") {
                        if let Some(item) = parse_video_renderer(vr) {
                            out.push(item);
                        }
                    }
                }
            }
        }
    }
    if out.is_empty() {
        return Err("لا توجد نتائج مطابقة".to_string());
    }
    Ok(out)
}

/// Fetch a page as text.
async fn fetch_text(client: &reqwest::Client, url: &str) -> Result<String, String> {
    let resp = client
        .get(url)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال: {e}"))?;
    resp.text()
        .await
        .map_err(|e| format!("تعذّر قراءة الصفحة: {e}"))
}

/// Extract the signatureTimestamp (sts) from YouTube's player JS.
async fn refresh_sts(client: &reqwest::Client) -> Result<u64, String> {
    let home = fetch_text(client, "https://www.youtube.com/").await?;
    let js_url = home
        .split("\"jsUrl\":\"")
        .nth(1)
        .and_then(|s| s.split('"').next())
        .ok_or_else(|| "تعذّر العثور على مشغّل يوتيوب".to_string())?;
    let js = fetch_text(client, &format!("https://www.youtube.com{js_url}")).await?;
    let idx = js
        .find("signatureTimestamp")
        .ok_or_else(|| "تعذّر العثور على signatureTimestamp".to_string())?;
    let tail = &js[idx..];
    let digits: String = tail
        .chars()
        .skip_while(|c| !c.is_ascii_digit())
        .take_while(|c| c.is_ascii_digit())
        .collect();
    let sts: u64 = digits
        .parse()
        .map_err(|_| "تعذّر قراءة signatureTimestamp".to_string())?;
    if let Ok(mut cur) = STS.lock() {
        *cur = sts;
    }
    Ok(sts)
}

fn current_sts() -> u64 {
    STS.lock().map(|g| *g).unwrap_or(20779)
}

/// Innertube `player` call. Returns the raw JSON response.
async fn innertube_player(
    client: &reqwest::Client,
    video_id: &str,
    sts: u64,
) -> Result<serde_json::Value, String> {
    let body = serde_json::json!({
        "context": client_context(),
        "videoId": video_id,
        "playbackContext": {
            "contentPlaybackContext": {
                "html5Preference": "HTML5_PREF_WANTS",
                "signatureTimestamp": sts
            }
        },
        "racyCheckOk": true,
        "contentCheckOk": true
    });
    let resp = client
        .post(format!("{INNERTUBE_BASE}/player"))
        .header("Content-Type", "application/json")
        .header("Origin", "https://www.youtube.com")
        .json(&body)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بيوتيوب: {e}"))?;
    resp.json()
        .await
        .map_err(|e| format!("تعذّر قراءة ردّ المشغّل: {e}"))
}

/// Best direct muxed mp4 URL from a player response, if any.
/// If `max_height` is set, only formats with height <= max_height are
/// considered, and the tallest of those wins.
fn direct_muxed_url(v: &serde_json::Value, max_height: Option<u32>) -> Option<(String, String)> {
    let formats = v.pointer("/streamingData/formats")?.as_array()?;
    let mut best: Option<(&serde_json::Value, u32, u32)> = None;
    for f in formats {
        if f.get("url").and_then(|x| x.as_str()).is_none() {
            continue;
        }
        if f.get("signatureCipher").is_some() {
            continue;
        }
        let mime = f.get("mimeType").and_then(|x| x.as_str()).unwrap_or("");
        if !mime.starts_with("video/mp4") {
            continue;
        }
        let height = f.get("height").and_then(|x| x.as_u64()).unwrap_or(0) as u32;
        if let Some(max) = max_height {
            if height == 0 || height > max {
                continue;
            }
        }
        let itag = f.get("itag").and_then(|x| x.as_u64()).unwrap_or(0) as u32;
        let itag_score = match itag {
            22 => 3,
            18 => 2,
            _ => 1,
        };
        let better = match best {
            None => true,
            Some((_, bh, bs)) => (height, itag_score) > (bh, bs),
        };
        if better {
            best = Some((f, height, itag_score));
        }
    }
    let (f, _, _) = best?;
    let url = f.get("url")?.as_str()?.to_string();
    let quality = f
        .get("qualityLabel")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .to_string();
    Some((url, quality))
}

fn itag_quality(url: &str) -> String {
    let itag = url
        .split("itag=")
        .nth(1)
        .and_then(|s| s.split('&').next())
        .unwrap_or("")
        .to_string();
    match itag.as_str() {
        "18" => "360p".to_string(),
        "22" => "720p".to_string(),
        "137" => "1080p".to_string(),
        "136" => "720p".to_string(),
        "135" => "480p".to_string(),
        "134" => "360p".to_string(),
        "133" => "240p".to_string(),
        "160" => "144p".to_string(),
        other if !other.is_empty() => format!("itag {other}"),
        _ => String::new(),
    }
}

/// Get a direct stream URL for a video via the yt-dlp sidecar
/// (Android player client — no JS runtime needed).
/// If `max_height` is set, only a single muxed file at or below that
/// height is requested (a `<video>` element cannot play separate
/// video+audio streams).
/// yt-dlp format selector honoring the preferred codec (#15:
/// "av1" | "vp9" | "h264" | None=auto) and the disable-HDR toggle.
/// `best` in yt-dlp means one file containing video+audio, which is
/// what the <video> element (and the .mp4 download name) needs, so
/// every alternative keeps that shape and falls back to the old
/// selector when the preferred codec has no combined format.
/// Note: combined AV1/VP9 formats are rare on YouTube (those codecs
/// are mostly split video-only), so the preference is best-effort.
pub fn format_selector(
    max_height: Option<u32>,
    codec: Option<&str>,
    disable_hdr: bool,
    any_fallback: bool,
) -> String {
    let height = match max_height {
        Some(h) => format!("[height<={h}]"),
        None => String::new(),
    };
    let hdr = if disable_hdr { "[dynamic_range!=HDR]" } else { "" };
    // Playback's legacy selector ends in "/best"; downloads' did not.
    // any_fallback preserves each caller's exact old behaviour.
    let legacy = match (max_height, any_fallback) {
        (Some(h), true) => format!("best[height<={h}][ext=mp4]/best[height<={h}]/best"),
        (Some(h), false) => format!("best[height<={h}][ext=mp4]/best[height<={h}]"),
        (None, _) => "best[ext=mp4]/best".to_string(),
    };
    let vcodec = match codec {
        Some("av1") => Some("av01"),
        Some("vp9") => Some("vp9"),
        Some("h264") => Some("avc1"),
        _ => None,
    };
    match vcodec {
        Some(vc) => format!(
            "best{height}[vcodec^={vc}]{hdr}/best{height}[vcodec^={vc}]/{legacy}"
        ),
        None if disable_hdr => format!("best{height}{hdr}/{legacy}"),
        None => legacy,
    }
}

async fn ytdlp_stream_url(
    video_id: &str,
    ytdlp_path: &Path,
    max_height: Option<u32>,
    codec: Option<&str>,
    disable_hdr: bool,
) -> Result<String, String> {
    let watch = format!("https://www.youtube.com/watch?v={video_id}");
    let format = format_selector(max_height, codec, disable_hdr, true);
    let path = ytdlp_path.to_path_buf();
    let joined = tokio::time::timeout(
        std::time::Duration::from_secs(90),
        tokio::task::spawn_blocking(move || {
            std::process::Command::new(&path)
                .args([
                    "--extractor-args",
                    "youtube:player_client=android",
                    "-f",
                    &format,
                    "--get-url",
                    &watch,
                ])
                .output()
        }),
    )
    .await
    .map_err(|_| "انتهت مهلة استخراج رابط الفيديو".to_string())?;
    let out = joined
        .map_err(|e| format!("تعذّر تشغيل yt-dlp: {e}"))?
        .map_err(|e| format!("تعذّر تشغيل yt-dlp: {e}"))?;
    let stdout = String::from_utf8_lossy(&out.stdout).trim().to_string();
    if out.status.success() && stdout.starts_with("http") {
        return Ok(stdout.lines().next().unwrap_or("").trim().to_string());
    }
    let stderr = String::from_utf8_lossy(&out.stderr);
    let first_err = stderr
        .lines()
        .find(|l| l.contains("ERROR"))
        .unwrap_or("تعذّر استخراج رابط الفيديو")
        .trim()
        .to_string();
    Err(first_err)
}

/// Direct stream URL for a video (Innertube first, yt-dlp fallback).
/// `max_height` caps the quality (e.g. 360/720/1080); None = best
/// available, as in v1.
pub async fn get_stream_url(
    video_id: &str,
    ytdlp_path: &Path,
    max_height: Option<u32>,
    codec: Option<&str>,
    disable_hdr: bool,
) -> Result<StreamInfo, String> {
    // The Innertube fast path only yields muxed H.264 mp4, so a
    // non-H.264 codec preference goes straight to yt-dlp. (Muxed
    // formats are SDR, so disable_hdr alone keeps the fast path.)
    if matches!(codec, Some("av1") | Some("vp9")) {
        let url = ytdlp_stream_url(video_id, ytdlp_path, max_height, codec, disable_hdr).await?;
        return Ok(StreamInfo {
            video_id: video_id.to_string(),
            stream_url: url.clone(),
            quality: itag_quality(&url),
        });
    }
    let client = http_client();
    // 1) Innertube player (fast, native). Retries once with a fresh sts.
    for attempt in 0..2 {
        let sts = if attempt == 0 {
            current_sts()
        } else {
            refresh_sts(&client).await?
        };
        let v = innertube_player(&client, video_id, sts).await?;
        let playable = v
            .pointer("/playabilityStatus/status")
            .and_then(|x| x.as_str())
            .unwrap_or("");
        if playable == "OK" {
            if let Some((url, quality)) = direct_muxed_url(&v, max_height) {
                return Ok(StreamInfo {
                    video_id: video_id.to_string(),
                    stream_url: url,
                    quality,
                });
            }
            break; // playable but no direct muxed URL -> yt-dlp
        }
        if attempt == 0 {
            continue; // try once with a refreshed sts
        }
    }
    // 2) yt-dlp sidecar.
    let url = ytdlp_stream_url(video_id, ytdlp_path, max_height, codec, disable_hdr).await?;
    Ok(StreamInfo {
        video_id: video_id.to_string(),
        stream_url: url.clone(),
        quality: itag_quality(&url),
    })
}

/// Latest videos of a channel, from its public RSS feed.
pub async fn get_channel_videos(channel_id: &str) -> Result<Vec<VideoItem>, String> {
    let client = http_client();
    let url = format!(
        "https://www.youtube.com/feeds/videos.xml?channel_id={channel_id}"
    );
    let xml = fetch_text(&client, &url).await?;
    parse_rss(&xml)
}

/// Parse a YouTube channel RSS (Atom) feed into video items.
pub fn parse_rss(xml: &str) -> Result<Vec<VideoItem>, String> {
    let doc = roxmltree::Document::parse(xml).map_err(|e| format!("تعذّر قراءة الخلاصة: {e}"))?;
    let mut out: Vec<VideoItem> = Vec::new();
    let mut channel_name = String::new();
    for node in doc.descendants() {
        if node.tag_name().name() == "entry" {
            let mut video_id = String::new();
            let mut title = String::new();
            let mut published: Option<String> = None;
            let mut thumb: Option<String> = None;
            let mut author = String::new();
            for child in node.children() {
                if !child.is_element() {
                    continue;
                }
                match child.tag_name().name() {
                    "videoId" => video_id = child.text().unwrap_or("").to_string(),
                    "title" => title = child.text().unwrap_or("").to_string(),
                    "published" => published = child.text().map(|s| s.to_string()),
                    "author" => {
                        for a in child.children() {
                            if a.is_element() && a.tag_name().name() == "name" {
                                author = a.text().unwrap_or("").to_string();
                            }
                        }
                    }
                    "group" => {
                        for g in child.descendants() {
                            if g.is_element() && g.tag_name().name() == "thumbnail" {
                                if let Some(u) = g.attribute("url") {
                                    thumb = Some(u.to_string());
                                }
                            }
                        }
                    }
                    _ => {}
                }
            }
            if !video_id.is_empty() && !title.is_empty() {
                out.push(VideoItem {
                    video_id,
                    title,
                    channel_name: author.clone(),
                    channel_id: None,
                    duration_seconds: None,
                    view_count: None,
                    thumbnail_url: thumb,
                    published,
                });
            }
        }
        if node.tag_name().name() == "author" && channel_name.is_empty() {
            for a in node.children() {
                if a.is_element() && a.tag_name().name() == "name" {
                    channel_name = a.text().unwrap_or("").to_string();
                }
            }
        }
    }
    if out.is_empty() {
        return Err("لا توجد فيديوهات في هذه القناة".to_string());
    }
    Ok(out)
}

/// Extract a channel ID (UC...) from a block of HTML.
/// The canonical link is the most reliable (it is the page's own channel);
/// "channelId" / "browseId" JSON fields are fallbacks.
pub fn extract_channel_id(html: &str) -> Option<String> {
    // 1) canonical link
    if let Some(idx) = html.find("https://www.youtube.com/channel/UC") {
        let rest = &html[idx + "https://www.youtube.com/channel/".len()..];
        let id: String = rest.chars().take(24).collect();
        if id.starts_with("UC") && id.len() == 24 {
            return Some(id);
        }
    }
    // 2) "channelId":"UC..."
    if let Some(idx) = html.find("\"channelId\":\"") {
        let rest = &html[idx + 13..];
        let id: String = rest.chars().take(24).collect();
        if id.starts_with("UC") && id.len() == 24 {
            return Some(id);
        }
    }
    // 3) "browseId":"UC..."
    if let Some(idx) = html.find("\"browseId\":\"") {
        let rest = &html[idx + 12..];
        let id: String = rest.chars().take(24).collect();
        if id.starts_with("UC") && id.len() == 24 {
            return Some(id);
        }
    }
    None
}

/// Resolve a channel input (ID, @handle, or URL) to a channel ID + title.
pub async fn resolve_channel(input: &str) -> Result<ChannelInfo, String> {
    let input = input.trim();
    if input.is_empty() {
        return Err("اكتب رابط قناة أو اسمها".to_string());
    }
    let client = http_client();
    let mut channel_id: Option<String> = None;
    if input.starts_with("UC") && input.len() == 24 && input.chars().all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-') {
        channel_id = Some(input.to_string());
    } else if let Some(idx) = input.find("/channel/") {
        let rest = &input[idx + 9..];
        let id: String = rest.chars().take(24).collect();
        if id.starts_with("UC") {
            channel_id = Some(id);
        }
    }
    if channel_id.is_none() {
        let url = if input.starts_with('@') {
            format!("https://www.youtube.com/{input}")
        } else if input.starts_with("http") {
            input.to_string()
        } else {
            format!("https://www.youtube.com/@{input}")
        };
        let html = fetch_text(&client, &url).await?;
        channel_id = extract_channel_id(&html);
    }
    let channel_id = channel_id.ok_or_else(|| "تعذّر العثور على القناة".to_string())?;
    // Title from the public RSS feed.
    let feed_url = format!(
        "https://www.youtube.com/feeds/videos.xml?channel_id={channel_id}"
    );
    let xml = fetch_text(&client, &feed_url).await?;
    let doc = roxmltree::Document::parse(&xml).map_err(|e| format!("تعذّر قراءة الخلاصة: {e}"))?;
    let mut title = channel_id.clone();
    for node in doc.descendants() {
        if node.tag_name().name() == "title" && node.parent().map(|p| p.tag_name().name() == "feed").unwrap_or(false) {
            if let Some(t) = node.text() {
                if !t.trim().is_empty() {
                    title = t.trim().to_string();
                }
            }
            break;
        }
    }
    Ok(ChannelInfo { channel_id, title })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn duration_parsing() {
        assert_eq!(parse_duration("45"), Some(45));
        assert_eq!(parse_duration("12:34"), Some(754));
        assert_eq!(parse_duration("1:01:48"), Some(3708));
        assert_eq!(parse_duration("LIVE"), None);
        assert_eq!(parse_duration(""), None);
        assert_eq!(parse_duration("abc"), None);
    }

    #[test]
    fn rss_parsing() {
        let xml = r#"<?xml version="1.0" encoding="UTF-8"?>
<feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom">
 <title>Test Channel</title>
 <author><name>Test Channel</name></author>
 <entry>
  <id>yt:video:abc123</id>
  <yt:videoId>abc123</yt:videoId>
  <title>First video</title>
  <published>2026-11-30T10:00:00+00:00</published>
  <author><name>Test Channel</name></author>
  <media:group><media:thumbnail url="https://i.ytimg.com/vi/abc123/hqdefault.jpg" width="480" height="360"/></media:group>
 </entry>
</feed>"#;
        let items = parse_rss(xml).unwrap();
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].video_id, "abc123");
        assert_eq!(items[0].title, "First video");
        assert_eq!(items[0].channel_name, "Test Channel");
        assert_eq!(
            items[0].thumbnail_url.as_deref(),
            Some("https://i.ytimg.com/vi/abc123/hqdefault.jpg")
        );
    }

    #[test]
    fn channel_id_extraction() {
        let html = r#"{"channelId":"UCeTRLCDjg63RkpZnjh7IBqw","x":1}"#;
        assert_eq!(
            extract_channel_id(html).as_deref(),
            Some("UCeTRLCDjg63RkpZnjh7IBqw")
        );
        let html2 = r#"<link rel="canonical" href="https://www.youtube.com/channel/UCeTRLCDjg63RkpZnjh7IBqw">"#;
        assert_eq!(
            extract_channel_id(html2).as_deref(),
            Some("UCeTRLCDjg63RkpZnjh7IBqw")
        );
        assert_eq!(extract_channel_id("nothing here"), None);
    }

    #[test]
    fn itag_quality_map() {
        assert_eq!(itag_quality("https://x/?itag=18&foo=1"), "360p");
        assert_eq!(itag_quality("https://x/?itag=22"), "720p");
        assert_eq!(itag_quality("https://x/?a=b"), "");
    }

    #[test]
    fn format_selector_codec_and_hdr() {
        // Auto + HDR allowed = exactly the legacy selector.
        assert_eq!(format_selector(None, None, false, true), "best[ext=mp4]/best");
        assert_eq!(
            format_selector(Some(720), None, false, true),
            "best[height<=720][ext=mp4]/best[height<=720]/best"
        );
        // Codec preference comes first, legacy stays as fallback.
        let av1 = format_selector(Some(720), Some("av1"), true, true);
        assert!(av1.starts_with("best[height<=720][vcodec^=av01][dynamic_range!=HDR]/"));
        assert!(av1.ends_with("best[height<=720][ext=mp4]/best[height<=720]/best"));
        assert!(format_selector(None, Some("vp9"), false, true).contains("[vcodec^=vp9]"));
        assert!(format_selector(None, Some("h264"), false, true).contains("[vcodec^=avc1]"));
        assert!(format_selector(None, None, true, true).contains("[dynamic_range!=HDR]"));
    }

    #[test]
    fn muxed_url_respects_max_height() {
        let v = serde_json::json!({
            "streamingData": { "formats": [
                {"itag": 18, "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                 "width": 640, "height": 360, "qualityLabel": "360p",
                 "url": "https://x/18"},
                {"itag": 22, "mimeType": "video/mp4; codecs=\"avc1.64001F, mp4a.40.2\"",
                 "width": 1280, "height": 720, "qualityLabel": "720p",
                 "url": "https://x/22"}
            ]}
        });
        // No cap: tallest wins (720p).
        assert_eq!(
            direct_muxed_url(&v, None).map(|(u, _)| u),
            Some("https://x/22".to_string())
        );
        // Capped at 360: only the 360p format qualifies.
        assert_eq!(
            direct_muxed_url(&v, Some(360)).map(|(u, _)| u),
            Some("https://x/18".to_string())
        );
        // Capped at 144: nothing qualifies.
        assert_eq!(direct_muxed_url(&v, Some(144)), None);
    }
}
