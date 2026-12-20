//! #31: Google-account sync (subscriptions / Watch Later / history),
//! built on the existing YouTube TV device-code sign-in (auth.rs).
//! The stored token already carries the `youtube` scope, so no new
//! OAuth client or extra consent is needed code-side.
//!
//! What the YouTube Data API v3 allows with that token:
//! - Subscriptions: list mine + insert — fully supported.
//! - Watch Later ("WL") and History ("HL"): these are special private
//!   playlists. The Data API historically refuses playlistItems access
//!   to WL/HL (403, "playlistItemsNotAccessible") even for the owner.
//!   We still attempt both reads and the WL insert, and report the
//!   API's own error per part instead of pretending it worked — if
//!   Google ever opens them, sync starts working with no code change.
//!   Until then subscriptions sync for real; Watch Later/history are
//!   best-effort and the UI says so.
//!
//! Quota note: each insert costs 50 units of the TV client's shared
//! Data API quota, so the UI pushes only items it has not pushed
//! before (it keeps a local pushed-set) and caps one push run.

use serde::{Deserialize, Serialize};

use super::http_client;

const YT_API_BASE: &str = "https://www.googleapis.com/youtube/v3";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SyncChannel {
    pub channel_id: String,
    pub title: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SyncVideo {
    pub video_id: String,
    pub title: String,
    pub channel_name: String,
    pub channel_id: Option<String>,
    pub thumbnail_url: Option<String>,
    /// When it was added to the playlist (ISO), when known.
    pub added_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct SyncPull {
    pub subscriptions: Vec<SyncChannel>,
    pub watch_later: Vec<SyncVideo>,
    pub history: Vec<SyncVideo>,
    /// Per-part errors, e.g. "watch_later: 403 ..." — a part that
    /// failed is empty, the others still count.
    pub errors: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct SyncPush {
    pub subscriptions_added: u32,
    pub watch_later_added: u32,
    pub errors: Vec<String>,
}

async fn api_get(
    path_and_query: &str,
    access_token: &str,
) -> Result<serde_json::Value, String> {
    let resp = http_client()
        .get(format!("{YT_API_BASE}/{path_and_query}"))
        .bearer_auth(access_token)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بيوتيوب: {e}"))?;
    let status = resp.status().as_u16();
    let v: serde_json::Value = resp
        .json()
        .await
        .map_err(|e| format!("تعذّر قراءة ردّ يوتيوب: {e}"))?;
    if status >= 400 {
        return Err(api_error(&v, status));
    }
    Ok(v)
}

async fn api_post(
    path: &str,
    body: serde_json::Value,
    access_token: &str,
) -> Result<serde_json::Value, String> {
    let resp = http_client()
        .post(format!("{YT_API_BASE}/{path}"))
        .bearer_auth(access_token)
        .json(&body)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بيوتيوب: {e}"))?;
    let status = resp.status().as_u16();
    let v: serde_json::Value = resp.json().await.unwrap_or(serde_json::Value::Null);
    if status >= 400 {
        return Err(api_error(&v, status));
    }
    Ok(v)
}

fn api_error(v: &serde_json::Value, status: u16) -> String {
    let reason = v
        .pointer("/error/errors/0/reason")
        .and_then(|x| x.as_str())
        .unwrap_or("");
    let message = v
        .pointer("/error/message")
        .and_then(|x| x.as_str())
        .unwrap_or("خطأ غير معروف");
    if reason.is_empty() {
        format!("{status}: {message}")
    } else {
        format!("{status} {reason}: {message}")
    }
}

/// All of the account's subscriptions (paged, 50 per page).
async fn pull_subscriptions(access_token: &str) -> Result<Vec<SyncChannel>, String> {
    let mut out = Vec::new();
    let mut page_token: Option<String> = None;
    loop {
        let mut q = "subscriptions?part=snippet&mine=true&maxResults=50".to_string();
        if let Some(t) = &page_token {
            q.push_str(&format!("&pageToken={t}"));
        }
        let v = api_get(&q, access_token).await?;
        out.extend(parse_subscriptions(&v));
        page_token = v
            .get("nextPageToken")
            .and_then(|x| x.as_str())
            .map(|s| s.to_string());
        if page_token.is_none() || out.len() >= 1000 {
            break;
        }
    }
    Ok(out)
}

pub fn parse_subscriptions(v: &serde_json::Value) -> Vec<SyncChannel> {
    let mut out = Vec::new();
    if let Some(items) = v.get("items").and_then(|x| x.as_array()) {
        for item in items {
            let snippet = item.get("snippet").unwrap_or(&serde_json::Value::Null);
            let channel_id = snippet
                .pointer("/resourceId/channelId")
                .and_then(|x| x.as_str())
                .unwrap_or("");
            if channel_id.is_empty() {
                continue;
            }
            out.push(SyncChannel {
                channel_id: channel_id.to_string(),
                title: snippet
                    .get("title")
                    .and_then(|x| x.as_str())
                    .unwrap_or(channel_id)
                    .to_string(),
            });
        }
    }
    out
}

/// Videos of a special playlist ("WL" Watch Later / "HL" history).
/// Expected to 403 on WL/HL today — the error is surfaced, not hidden.
async fn pull_special_playlist(
    playlist_id: &str,
    access_token: &str,
) -> Result<Vec<SyncVideo>, String> {
    let mut out = Vec::new();
    let mut page_token: Option<String> = None;
    loop {
        let mut q = format!(
            "playlistItems?part=snippet&playlistId={playlist_id}&maxResults=50"
        );
        if let Some(t) = &page_token {
            q.push_str(&format!("&pageToken={t}"));
        }
        let v = api_get(&q, access_token).await?;
        out.extend(parse_playlist_items(&v));
        page_token = v
            .get("nextPageToken")
            .and_then(|x| x.as_str())
            .map(|s| s.to_string());
        if page_token.is_none() || out.len() >= 500 {
            break;
        }
    }
    Ok(out)
}

pub fn parse_playlist_items(v: &serde_json::Value) -> Vec<SyncVideo> {
    let mut out = Vec::new();
    if let Some(items) = v.get("items").and_then(|x| x.as_array()) {
        for item in items {
            let snippet = item.get("snippet").unwrap_or(&serde_json::Value::Null);
            let video_id = snippet
                .pointer("/resourceId/videoId")
                .and_then(|x| x.as_str())
                .unwrap_or("");
            if video_id.is_empty() {
                continue;
            }
            let thumb = snippet
                .pointer("/thumbnails/high/url")
                .or_else(|| snippet.pointer("/thumbnails/medium/url"))
                .or_else(|| snippet.pointer("/thumbnails/default/url"))
                .and_then(|x| x.as_str())
                .map(|s| s.to_string());
            out.push(SyncVideo {
                video_id: video_id.to_string(),
                title: snippet
                    .get("title")
                    .and_then(|x| x.as_str())
                    .unwrap_or("")
                    .to_string(),
                channel_name: snippet
                    .get("videoOwnerChannelTitle")
                    .and_then(|x| x.as_str())
                    .unwrap_or("")
                    .to_string(),
                channel_id: snippet
                    .get("videoOwnerChannelId")
                    .and_then(|x| x.as_str())
                    .map(|s| s.to_string()),
                thumbnail_url: thumb,
                added_at: snippet
                    .get("publishedAt")
                    .and_then(|x| x.as_str())
                    .map(|s| s.to_string()),
            });
        }
    }
    out
}

/// Pull subscriptions + Watch Later + history. Each part succeeds or
/// fails independently; failures land in `errors` with their part name.
pub async fn sync_pull(access_token: &str) -> SyncPull {
    let mut pull = SyncPull::default();
    match pull_subscriptions(access_token).await {
        Ok(list) => pull.subscriptions = list,
        Err(e) => pull.errors.push(format!("subscriptions: {e}")),
    }
    match pull_special_playlist("WL", access_token).await {
        Ok(list) => pull.watch_later = list,
        Err(e) => pull.errors.push(format!("watch_later: {e}")),
    }
    match pull_special_playlist("HL", access_token).await {
        Ok(list) => pull.history = list,
        Err(e) => pull.errors.push(format!("history: {e}")),
    }
    pull
}

/// Push local subscriptions / Watch Later the account does not have
/// yet. The caller passes only not-yet-pushed items (quota, see top).
/// Already-subscribed / duplicate answers count as success quietly.
pub async fn sync_push(
    access_token: &str,
    channel_ids: &[String],
    watch_later_video_ids: &[String],
) -> SyncPush {
    let mut push = SyncPush::default();
    for channel_id in channel_ids.iter().take(50) {
        let body = serde_json::json!({
            "snippet": { "resourceId": { "kind": "youtube#channel", "channelId": channel_id } }
        });
        match api_post("subscriptions?part=snippet", body, access_token).await {
            Ok(_) => push.subscriptions_added += 1,
            Err(e) if e.contains("subscriptionDuplicate") => {
                push.subscriptions_added += 1;
            }
            Err(e) => push.errors.push(format!("subscribe {channel_id}: {e}")),
        }
    }
    for video_id in watch_later_video_ids.iter().take(50) {
        let body = serde_json::json!({
            "snippet": {
                "playlistId": "WL",
                "resourceId": { "kind": "youtube#video", "videoId": video_id }
            }
        });
        match api_post("playlistItems?part=snippet", body, access_token).await {
            Ok(_) => push.watch_later_added += 1,
            Err(e) => push.errors.push(format!("watch_later {video_id}: {e}")),
        }
    }
    push
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn subscriptions_parsing() {
        let v = serde_json::json!({"items": [
            {"snippet": {"title": "Chan", "resourceId": {"kind": "youtube#channel", "channelId": "UCabc"}}},
            {"snippet": {"title": "No id", "resourceId": {}}}
        ]});
        let list = parse_subscriptions(&v);
        assert_eq!(list.len(), 1);
        assert_eq!(list[0].channel_id, "UCabc");
        assert_eq!(list[0].title, "Chan");
    }

    #[test]
    fn playlist_items_parsing() {
        let v = serde_json::json!({"items": [
            {"snippet": {
                "title": "Vid", "publishedAt": "2026-12-01T10:00:00Z",
                "videoOwnerChannelTitle": "Chan", "videoOwnerChannelId": "UCabc",
                "resourceId": {"kind": "youtube#video", "videoId": "vid123"},
                "thumbnails": {"high": {"url": "https://i.ytimg.com/vi/vid123/hq.jpg"}}
            }}
        ]});
        let list = parse_playlist_items(&v);
        assert_eq!(list.len(), 1);
        assert_eq!(list[0].video_id, "vid123");
        assert_eq!(list[0].channel_name, "Chan");
        assert!(list[0].thumbnail_url.is_some());
    }

    #[test]
    fn api_error_formatting() {
        let v = serde_json::json!({"error": {"message": "not accessible",
            "errors": [{"reason": "playlistItemsNotAccessible"}]}});
        assert_eq!(
            api_error(&v, 403),
            "403 playlistItemsNotAccessible: not accessible"
        );
    }
}
