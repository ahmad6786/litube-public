//! v3 data: comments, playlists, channel pages.
//!
//! All sign-in free, native Innertube (WEB client) — the same API family
//! v1/v2 already use. Two format notes, both verified live 2026-12-01:
//!
//! - Comments: YouTube's WEB client now returns comments as view models.
//!   The thread list lives in `onResponseReceivedEndpoints[].*ContinuationItemsCommand.continuationItems`
//!   (commentThreadRenderer with a commentKey), while the actual comment
//!   data lives in `frameworkUpdates.entityBatchUpdate.mutations` as
//!   commentEntityPayload (text, author, avatar, likes, reply count),
//!   joined to the thread by the payload key. Replies are NOT inline:
//!   a thread with replies carries `replies.commentRepliesRenderer`
//!   holding a continuation token that loads them (same response shape).
//! - Channel/playlist pages: video and playlist cards are now
//!   lockupViewModel items inside richGridRenderer/sectionListRenderer
//!   (contentId, contentType, title, thumbnail sources, duration badge,
//!   metadata rows). The channel header is pageHeaderViewModel.

use serde::{Deserialize, Serialize};

use super::{best_thumbnail, client_context, http_client, parse_duration, text_of};

const INNERTUBE_BASE: &str = "https://www.youtube.com/youtubei/v1";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Comment {
    pub comment_id: String,
    pub author_name: String,
    pub author_channel_id: Option<String>,
    pub avatar_url: Option<String>,
    pub text: String,
    pub published: Option<String>,
    pub like_count: u64,
    pub reply_count: u64,
    /// Continuation token that loads this comment's replies, if any.
    pub reply_continuation: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CommentsPage {
    pub comments: Vec<Comment>,
    pub total_count: Option<String>,
    /// Continuation token for the next page of comments, if any.
    pub next_continuation: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlaylistInfo {
    pub playlist_id: String,
    pub title: String,
    pub subtitle: Option<String>,
    pub thumbnail_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChannelPage {
    pub channel_id: String,
    pub title: String,
    pub handle: Option<String>,
    pub avatar_url: Option<String>,
    pub subscriber_count: Option<String>,
    pub video_count_text: Option<String>,
    pub description: Option<String>,
    pub videos: Vec<super::VideoItem>,
    pub playlists: Vec<PlaylistInfo>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlaylistPage {
    pub playlist_id: String,
    pub title: String,
    pub description: Option<String>,
    pub channel_name: Option<String>,
    pub videos: Vec<super::VideoItem>,
}

/// POST a JSON body to an Innertube endpoint, return the parsed JSON.
async fn innertube_post(path: &str, body: serde_json::Value) -> Result<serde_json::Value, String> {
    let client = http_client();
    let resp = client
        .post(format!("{INNERTUBE_BASE}{path}"))
        .header("Content-Type", "application/json")
        .header("Origin", "https://www.youtube.com")
        .json(&body)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بيوتيوب: {e}"))?;
    resp.json()
        .await
        .map_err(|e| format!("تعذّر قراءة ردّ يوتيوب: {e}"))
}

fn innertube_next_body(continuation: Option<&str>, video_id: Option<&str>) -> serde_json::Value {
    let mut body = serde_json::json!({ "context": client_context() });
    if let Some(c) = continuation {
        body["continuation"] = serde_json::Value::String(c.to_string());
    }
    if let Some(v) = video_id {
        body["videoId"] = serde_json::Value::String(v.to_string());
    }
    body
}

fn innertube_browse_body(browse_id: &str, params: Option<&str>) -> serde_json::Value {
    let mut body = serde_json::json!({
        "context": client_context(),
        "browseId": browse_id,
    });
    if let Some(p) = params {
        body["params"] = serde_json::Value::String(p.to_string());
    }
    body
}

/// Depth-first search for the first value under `key` anywhere in `v`.
pub(crate) fn find_key<'a>(v: &'a serde_json::Value, key: &str) -> Option<&'a serde_json::Value> {
    match v {
        serde_json::Value::Object(map) => {
            if let Some(x) = map.get(key) {
                return Some(x);
            }
            for val in map.values() {
                if let Some(x) = find_key(val, key) {
                    return Some(x);
                }
            }
            None
        }
        serde_json::Value::Array(arr) => {
            for val in arr {
                if let Some(x) = find_key(val, key) {
                    return Some(x);
                }
            }
            None
        }
        _ => None,
    }
}

/// Collect every value stored under `key` anywhere in `v`.
fn find_all_keys<'a>(v: &'a serde_json::Value, key: &str, out: &mut Vec<&'a serde_json::Value>) {
    match v {
        serde_json::Value::Object(map) => {
            if let Some(x) = map.get(key) {
                out.push(x);
            }
            for val in map.values() {
                find_all_keys(val, key, out);
            }
        }
        serde_json::Value::Array(arr) => {
            for val in arr {
                find_all_keys(val, key, out);
            }
        }
        _ => {}
    }
}

fn continuation_token(cir: &serde_json::Value) -> Option<String> {
    cir.pointer("/continuationEndpoint/continuationCommand/token")
        .and_then(|x| x.as_str())
        .map(|s| s.to_string())
}

/// "1.2K" -> 1200, "2,462,916" -> 2462916, "1" -> 1, "" -> 0.
pub fn parse_count(s: &str) -> u64 {
    let s = s.trim().replace(',', "");
    if s.is_empty() {
        return 0;
    }
    let (num, mult): (&str, f64) = if let Some(x) = s.strip_suffix('K') {
        (x, 1_000.0)
    } else if let Some(x) = s.strip_suffix('M') {
        (x, 1_000_000.0)
    } else if let Some(x) = s.strip_suffix('B') {
        (x, 1_000_000_000.0)
    } else {
        (s.as_str(), 1.0)
    };
    num.parse::<f64>().map(|n| (n * mult) as u64).unwrap_or(0)
}

/// First integer found in a label like "1 like" / "3 replies".
fn count_from_label(s: &str) -> u64 {
    let first = s.split_whitespace().next().unwrap_or("");
    parse_count(first)
}

/// Largest image source (last = biggest is unreliable; compare widths).
fn largest_source(v: &serde_json::Value) -> Option<String> {
    let sources = v.get("sources")?.as_array()?;
    let mut best: Option<&serde_json::Value> = None;
    let mut best_w = 0u64;
    for s in sources {
        let w = s.get("width").and_then(|x| x.as_u64()).unwrap_or(0);
        if w >= best_w {
            best_w = w;
            best = Some(s);
        }
    }
    best.and_then(|s| s.get("url")).and_then(|u| u.as_str()).map(|s| s.to_string())
}

// ---------------------------------------------------------------------------
// Comments
// ---------------------------------------------------------------------------

/// Build one Comment from a commentEntityPayload (keyed by its `key`).
fn comment_from_entity(payload: &serde_json::Value) -> Option<Comment> {
    let key = payload.get("key")?.as_str()?;
    let props = payload.get("properties")?;
    let comment_id = props
        .get("commentId")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .to_string();
    let text = props
        .pointer("/content/content")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .to_string();
    if text.is_empty() {
        return None;
    }
    let published = props
        .get("publishedTime")
        .and_then(|x| x.as_str())
        .map(|s| s.to_string());
    // NOTE: `author` and `toolbar` are siblings of `properties` in the
    // payload, not nested inside it.
    let author = payload.get("author");
    let author_name = author
        .and_then(|a| a.get("displayName"))
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .to_string();
    let author_channel_id = author
        .and_then(|a| a.get("channelId"))
        .and_then(|x| x.as_str())
        .map(|s| s.to_string());
    let avatar_url = author
        .and_then(|a| a.get("avatarThumbnailUrl"))
        .and_then(|x| x.as_str())
        .map(|s| s.to_string());
    let toolbar = payload.get("toolbar");
    let like_count = toolbar
        .and_then(|t| t.get("likeCountNotliked"))
        .and_then(|x| x.as_str())
        .and_then(|s| s.parse::<u64>().ok())
        .unwrap_or_else(|| {
            toolbar
                .and_then(|t| t.get("likeCountA11y"))
                .and_then(|x| x.as_str())
                .map(count_from_label)
                .unwrap_or(0)
        });
    let reply_count = toolbar
        .and_then(|t| t.get("replyCount"))
        .and_then(|x| x.as_str())
        .map(parse_count)
        .unwrap_or_else(|| {
            toolbar
                .and_then(|t| t.get("replyCountA11y"))
                .and_then(|x| x.as_str())
                .map(count_from_label)
                .unwrap_or(0)
        });
    Some(Comment {
        comment_id,
        author_name,
        author_channel_id,
        avatar_url,
        text,
        published,
        like_count,
        reply_count,
        reply_continuation: None,
    })
    .map(|mut c| {
        // Keep the entity key around through the comment id only; the
        // thread join uses the key, which equals the payload `key`.
        c.author_name = if c.author_name.is_empty() {
            props
                .get("authorButtonA11y")
                .and_then(|x| x.as_str())
                .unwrap_or("")
                .to_string()
        } else {
            c.author_name
        };
        let _ = key;
        c
    })
}

/// Parse a comments continuation response (the shape returned by
/// /next with a comments/replies continuation token).
pub fn parse_comments_response(v: &serde_json::Value) -> CommentsPage {
    // 1) Entity map: commentKey -> Comment.
    let mut entities: std::collections::HashMap<String, Comment> =
        std::collections::HashMap::new();
    if let Some(muts) = v
        .pointer("/frameworkUpdates/entityBatchUpdate/mutations")
        .and_then(|x| x.as_array())
    {
        for m in muts {
            if let Some(payload) = m.get("payload").and_then(|p| p.get("commentEntityPayload")) {
                if let Some(key) = payload.get("key").and_then(|x| x.as_str()) {
                    if let Some(c) = comment_from_entity(payload) {
                        entities.insert(key.to_string(), c);
                    }
                }
            }
        }
    }

    // 2) Threads + header + trailing continuation.
    let mut comments: Vec<Comment> = Vec::new();
    let mut total_count: Option<String> = None;
    let mut next_continuation: Option<String> = None;
    if let Some(endpoints) = v
        .get("onResponseReceivedEndpoints")
        .and_then(|x| x.as_array())
    {
        for ep in endpoints {
            let cmd = ep
                .get("reloadContinuationItemsCommand")
                .or_else(|| ep.get("appendContinuationItemsAction"));
            let Some(cmd) = cmd else { continue };
            let Some(items) = cmd.get("continuationItems").and_then(|x| x.as_array()) else {
                continue;
            };
            for item in items {
                if let Some(header) = item.get("commentsHeaderRenderer") {
                    if let Some(t) = header.get("countText") {
                        let s = text_of(t);
                        if !s.is_empty() {
                            total_count = Some(s);
                        }
                    }
                }
                if let Some(cir) = item.get("continuationItemRenderer") {
                    if next_continuation.is_none() {
                        next_continuation = continuation_token(cir);
                    }
                }
                if let Some(thread) = item.get("commentThreadRenderer") {
                    let vm = thread
                        .pointer("/commentViewModel/commentViewModel");
                    let Some(vm) = vm else { continue };
                    let Some(key) = vm.get("commentKey").and_then(|x| x.as_str()) else {
                        continue;
                    };
                    let Some(mut c) = entities.get(key).cloned() else {
                        continue;
                    };
                    // Replies continuation, if this thread has replies.
                    if let Some(replies) = thread.get("replies") {
                        let mut toks: Vec<&serde_json::Value> = Vec::new();
                        find_all_keys(replies, "continuationItemRenderer", &mut toks);
                        if let Some(t) = toks.first().and_then(|cir| continuation_token(cir)) {
                            c.reply_continuation = Some(t);
                        }
                    }
                    comments.push(c);
                }
                // Replies arrive as bare commentViewModel items (not
                // wrapped in a commentThreadRenderer).
                if let Some(vm) = item.get("commentViewModel") {
                    let Some(key) = vm.get("commentKey").and_then(|x| x.as_str()) else {
                        continue;
                    };
                    if let Some(c) = entities.get(key).cloned() {
                        comments.push(c);
                    }
                }
            }
        }
    }

    CommentsPage {
        comments,
        total_count,
        next_continuation,
    }
}

/// First page of comments for a video.
pub async fn get_comments(video_id: &str) -> Result<CommentsPage, String> {
    // 1) /next with the video id -> find the comments continuation token
    // (tokens starting with "Eg0S" in the main results area).
    let v = innertube_post("/next", innertube_next_body(None, Some(video_id))).await?;
    let mut tokens: Vec<String> = Vec::new();
    if let Some(results) = v.pointer("/contents/twoColumnWatchNextResults/results") {
        let mut cirs: Vec<&serde_json::Value> = Vec::new();
        find_all_keys(results, "continuationItemRenderer", &mut cirs);
        for cir in cirs {
            if let Some(t) = continuation_token(cir) {
                tokens.push(t);
            }
        }
    }
    let token = tokens
        .into_iter()
        .find(|t| t.starts_with("Eg0S"))
        .ok_or_else(|| "التعليقات غير متاحة لهذا الفيديو".to_string())?;
    // 2) Follow the continuation -> the comments page.
    fetch_comments_continuation(&token).await
}

/// A further page of comments, or the replies of one comment.
/// (Same response shape for both.)
pub async fn fetch_comments_continuation(token: &str) -> Result<CommentsPage, String> {
    let v = innertube_post("/next", innertube_next_body(Some(token), None)).await?;
    let page = parse_comments_response(&v);
    if page.comments.is_empty() && page.next_continuation.is_none() {
        return Err("لا توجد تعليقات".to_string());
    }
    Ok(page)
}

// ---------------------------------------------------------------------------
// Lockups (new-format video / playlist cards)
// ---------------------------------------------------------------------------

/// Metadata rows of a lockupMetadataViewModel as plain text parts.
fn lockup_meta_parts(lock: &serde_json::Value) -> Vec<String> {
    let mut out = Vec::new();
    if let Some(rows) = lock
        .pointer("/metadata/lockupMetadataViewModel/metadata/contentMetadataViewModel/metadataRows")
        .and_then(|x| x.as_array())
    {
        for row in rows {
            if let Some(parts) = row.get("metadataParts").and_then(|x| x.as_array()) {
                for p in parts {
                    if let Some(t) = p.pointer("/text/content").and_then(|x| x.as_str()) {
                        if !t.trim().is_empty() {
                            out.push(t.to_string());
                        }
                    }
                }
            }
        }
    }
    out
}

/// Duration badge text ("30:06") from a lockup's thumbnail overlays.
fn lockup_duration(lock: &serde_json::Value) -> Option<u64> {
    let overlays = lock
        .pointer("/contentImage/thumbnailViewModel/overlays")
        .and_then(|x| x.as_array())?;
    for ov in overlays {
        if let Some(badges) = ov
            .pointer("/thumbnailBottomOverlayViewModel/badges")
            .and_then(|x| x.as_array())
        {
            for b in badges {
                if let Some(t) = b
                    .pointer("/thumbnailBadgeViewModel/text")
                    .and_then(|x| x.as_str())
                {
                    if let Some(d) = parse_duration(t) {
                        return Some(d);
                    }
                }
            }
        }
    }
    None
}

fn lockup_thumbnail(lock: &serde_json::Value) -> Option<String> {
    let img = lock.pointer("/contentImage/thumbnailViewModel/image")?;
    largest_source(img).or_else(|| best_thumbnail(lock.pointer("/contentImage/thumbnailViewModel")?))
}

/// Parse a video lockup into a VideoItem.
fn parse_lockup_video(
    lock: &serde_json::Value,
    default_channel: &str,
    default_channel_id: Option<&str>,
) -> Option<super::VideoItem> {
    if lock.get("contentType").and_then(|x| x.as_str()) != Some("LOCKUP_CONTENT_TYPE_VIDEO") {
        return None;
    }
    let video_id = lock.get("contentId")?.as_str()?.to_string();
    let title = lock
        .pointer("/metadata/lockupMetadataViewModel/title/content")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .to_string();
    if title.is_empty() {
        return None;
    }
    let parts = lockup_meta_parts(lock);
    let mut channel_name = default_channel.to_string();
    let mut view_count: Option<String> = None;
    let mut published: Option<String> = None;
    for p in &parts {
        if p.contains("views") || p.contains("مشاهدة") {
            view_count = Some(p.clone());
        } else if p.contains("ago") || p.contains("منذ") {
            published = Some(p.clone());
        } else if channel_name.is_empty() || channel_name == default_channel {
            // A part that is neither views nor time is usually the
            // channel name (playlist videos show it here).
            if !p.contains("View full") && !p.contains("Playlist") {
                channel_name = p.clone();
            }
        }
    }
    Some(super::VideoItem {
        video_id,
        title,
        channel_name,
        channel_id: default_channel_id.map(|s| s.to_string()),
        duration_seconds: lockup_duration(lock),
        view_count,
        thumbnail_url: lockup_thumbnail(lock),
        published,
    })
}

/// Parse a playlist/show lockup into a PlaylistInfo.
fn parse_lockup_playlist(lock: &serde_json::Value) -> Option<PlaylistInfo> {
    let ctype = lock.get("contentType").and_then(|x| x.as_str())?;
    if ctype != "LOCKUP_CONTENT_TYPE_PLAYLIST" && ctype != "LOCKUP_CONTENT_TYPE_SHOW" {
        return None;
    }
    let playlist_id = lock.get("contentId")?.as_str()?.to_string();
    let title = lock
        .pointer("/metadata/lockupMetadataViewModel/title/content")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .to_string();
    if title.is_empty() {
        return None;
    }
    let parts = lockup_meta_parts(lock);
    let subtitle = parts
        .into_iter()
        .find(|p| p != "Playlist" && p != "View full playlist" && !p.starts_with("View full"));
    Some(PlaylistInfo {
        playlist_id,
        title,
        subtitle,
        thumbnail_url: lockup_thumbnail(lock),
    })
}

/// All lockupViewModel objects anywhere under `v`.
fn all_lockups(v: &serde_json::Value) -> Vec<&serde_json::Value> {
    let mut out = Vec::new();
    find_all_keys(v, "lockupViewModel", &mut out);
    out
}

/// All video lockups anywhere in `v` as VideoItems (used for the
/// signed-in home feed, which is a rich grid of lockups just like the
/// channel Videos tab). Deduped by video id.
pub fn lockup_videos(v: &serde_json::Value) -> Vec<super::VideoItem> {
    let mut out: Vec<super::VideoItem> = Vec::new();
    for lock in all_lockups(v) {
        if let Some(item) = parse_lockup_video(lock, "", None) {
            if !out.iter().any(|x| x.video_id == item.video_id) {
                out.push(item);
            }
        }
    }
    out
}

// ---------------------------------------------------------------------------
// Channel pages & playlists
// ---------------------------------------------------------------------------

/// The content of the currently selected tab of a browse response.
fn selected_tab_content(v: &serde_json::Value) -> Option<&serde_json::Value> {
    let tabs = v
        .pointer("/contents/twoColumnBrowseResultsRenderer/tabs")
        .and_then(|x| x.as_array())?;
    for t in tabs {
        let tr = t.get("tabRenderer")?;
        if tr.get("selected").and_then(|x| x.as_bool()).unwrap_or(false) {
            return tr.get("content");
        }
    }
    None
}

/// The browse params of a named tab (e.g. "Playlists") of a browse response.
fn tab_params(v: &serde_json::Value, title: &str) -> Option<String> {
    let tabs = v
        .pointer("/contents/twoColumnBrowseResultsRenderer/tabs")
        .and_then(|x| x.as_array())?;
    for t in tabs {
        let tr = t.get("tabRenderer")?;
        if tr.get("title").and_then(|x| x.as_str()) == Some(title) {
            return tr
                .pointer("/endpoint/browseEndpoint/params")
                .and_then(|x| x.as_str())
                .map(|s| s.to_string());
        }
    }
    None
}

/// A channel's playlists (from its Playlists tab).
pub async fn get_channel_playlists(channel_id: &str) -> Result<Vec<PlaylistInfo>, String> {
    let v = innertube_post(
        "/browse",
        innertube_browse_body(channel_id, None),
    )
    .await?;
    let Some(params) = tab_params(&v, "Playlists") else {
        return Ok(Vec::new());
    };
    let v2 = innertube_post("/browse", innertube_browse_body(channel_id, Some(&params))).await?;
    let content = selected_tab_content(&v2).unwrap_or(&v2);
    let mut out: Vec<PlaylistInfo> = Vec::new();
    for lock in all_lockups(content) {
        if let Some(p) = parse_lockup_playlist(lock) {
            if !out.iter().any(|x: &PlaylistInfo| x.playlist_id == p.playlist_id) {
                out.push(p);
            }
        }
    }
    Ok(out)
}

/// Full channel page: header + videos + playlists.
pub async fn get_channel_page(channel_id: &str) -> Result<ChannelPage, String> {
    let v = innertube_post("/browse", innertube_browse_body(channel_id, None)).await?;

    // Header (pageHeaderRenderer). Prefer the top-level /header one:
    // some responses also carry one inside `contents` (e.g. the playlist
    // page), and the top-level one has the channel/owner metadata.
    let header = v
        .pointer("/header/pageHeaderRenderer")
        .or_else(|| find_key(&v, "pageHeaderRenderer"));
    let phv = header.and_then(|h| h.pointer("/content/pageHeaderViewModel"));
    let title = phv
        .and_then(|p| p.pointer("/title/dynamicTextViewModel/text/content"))
        .and_then(|x| x.as_str())
        .or_else(|| {
            find_key(&v, "channelMetadataRenderer")
                .and_then(|m| m.get("title"))
                .and_then(|x| x.as_str())
        })
        .unwrap_or("")
        .to_string();
    let avatar_url = phv
        .and_then(|p| p.pointer("/image/decoratedAvatarViewModel/avatar/avatarViewModel/image"))
        .and_then(largest_source);
    let mut handle: Option<String> = None;
    let mut subscriber_count: Option<String> = None;
    let mut video_count_text: Option<String> = None;
    if let Some(rows) = phv
        .and_then(|p| p.pointer("/metadata/contentMetadataViewModel/metadataRows"))
        .and_then(|x| x.as_array())
    {
        for row in rows {
            if let Some(parts) = row.get("metadataParts").and_then(|x| x.as_array()) {
                for p in parts {
                    if let Some(t) = p.pointer("/text/content").and_then(|x| x.as_str()) {
                        if t.starts_with('@') {
                            handle = Some(t.to_string());
                        } else if t.contains("subscriber") {
                            subscriber_count = Some(t.to_string());
                        } else if t.contains("videos") {
                            video_count_text = Some(t.to_string());
                        }
                    }
                }
            }
        }
    }
    let description = find_key(&v, "channelMetadataRenderer")
        .and_then(|m| m.get("description"))
        .and_then(|x| x.as_str())
        .map(|s| s.to_string())
        .or_else(|| {
            phv.and_then(|p| {
                p.pointer("/description/descriptionPreviewViewModel/description/content")
            })
            .and_then(|x| x.as_str())
            .map(|s| s.to_string())
        });

    // Videos (selected Videos tab lockups; RSS as fallback).
    let mut videos: Vec<super::VideoItem> = Vec::new();
    if let Some(content) = selected_tab_content(&v) {
        for lock in all_lockups(content) {
            if let Some(item) =
                parse_lockup_video(lock, &title, Some(channel_id))
            {
                if !videos.iter().any(|x| x.video_id == item.video_id) {
                    videos.push(item);
                }
            }
        }
    }
    if videos.is_empty() {
        if let Ok(rss) = super::get_channel_videos(channel_id).await {
            videos = rss;
        }
    }
    if title.is_empty() && videos.is_empty() {
        return Err("تعذّر فتح صفحة القناة".to_string());
    }

    // Playlists (best effort — a missing Playlists tab is not fatal).
    let playlists = get_channel_playlists(channel_id).await.unwrap_or_default();

    Ok(ChannelPage {
        channel_id: channel_id.to_string(),
        title: if title.is_empty() {
            videos
                .first()
                .map(|x| x.channel_name.clone())
                .unwrap_or_default()
        } else {
            title
        },
        handle,
        avatar_url,
        subscriber_count,
        video_count_text,
        description,
        videos,
        playlists,
    })
}

/// A playlist's videos (browse "VL" + playlist id).
pub async fn get_playlist_videos(playlist_id: &str) -> Result<PlaylistPage, String> {
    let browse_id = format!("VL{playlist_id}");
    let v = innertube_post("/browse", innertube_browse_body(&browse_id, None)).await?;

    let title = v
        .pointer("/header/pageHeaderRenderer")
        .or_else(|| find_key(&v, "pageHeaderRenderer"))
        .and_then(|h| h.pointer("/content/pageHeaderViewModel/title/dynamicTextViewModel/text/content"))
        .and_then(|x| x.as_str())
        .or_else(|| {
            find_key(&v, "playlistMetadataRenderer")
                .and_then(|m| m.get("title"))
                .and_then(|x| x.as_str())
        })
        .unwrap_or("")
        .to_string();
    let description = find_key(&v, "playlistMetadataRenderer")
        .and_then(|m| m.get("description"))
        .and_then(|x| x.as_str())
        .map(|s| s.to_string());
    // Channel name: header metadata part starting with "by ".
    let mut channel_name: Option<String> = None;
    if let Some(phv) = v
        .pointer("/header/pageHeaderRenderer")
        .or_else(|| find_key(&v, "pageHeaderRenderer"))
        .and_then(|h| h.pointer("/content/pageHeaderViewModel"))
    {
        if let Some(rows) = phv
            .pointer("/metadata/contentMetadataViewModel/metadataRows")
            .and_then(|x| x.as_array())
        {
            for row in rows {
                if let Some(parts) = row.get("metadataParts").and_then(|x| x.as_array()) {
                    for p in parts {
                        if let Some(t) = p.pointer("/text/content").and_then(|x| x.as_str()) {
                            if let Some(name) = t.strip_prefix("by ") {
                                channel_name = Some(name.to_string());
                            }
                        }
                    }
                }
            }
        }
    }
    let channel_name = channel_name.unwrap_or_default();
    let mut videos: Vec<super::VideoItem> = Vec::new();
    for lock in all_lockups(&v) {
        if let Some(item) = parse_lockup_video(lock, &channel_name, None) {
            if !videos.iter().any(|x| x.video_id == item.video_id) {
                videos.push(item);
            }
        }
    }
    if videos.is_empty() {
        return Err("تعذّر فتح قائمة التشغيل".to_string());
    }
    // The playlist header has no owner row for some playlists; the
    // videos' own metadata rows carry the channel name.
    let channel_name = if channel_name.is_empty() {
        videos
            .first()
            .map(|v| v.channel_name.clone())
            .unwrap_or_default()
    } else {
        channel_name
    };
    Ok(PlaylistPage {
        playlist_id: playlist_id.to_string(),
        title,
        description,
        channel_name: if channel_name.is_empty() {
            None
        } else {
            Some(channel_name)
        },
        videos,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn count_parsing() {
        assert_eq!(parse_count("1"), 1);
        assert_eq!(parse_count("2,462,916"), 2_462_916);
        assert_eq!(parse_count("1.2K"), 1200);
        assert_eq!(parse_count("4.62K"), 4620);
        assert_eq!(parse_count(""), 0);
        assert_eq!(count_from_label("1 like"), 1);
        assert_eq!(count_from_label("0 replies"), 0);
    }

    #[test]
    fn comments_response_parsing() {
        // Minimal view-model-format response: one thread + header + more.
        let v = serde_json::json!({
            "onResponseReceivedEndpoints": [
                {"reloadContinuationItemsCommand": {"continuationItems": [
                    {"commentsHeaderRenderer": {"countText": {"simpleText": "2,462,916 Comments"}}}
                ]}},
                {"reloadContinuationItemsCommand": {"continuationItems": [
                    {"commentThreadRenderer": {"commentViewModel": {"commentViewModel": {
                        "commentKey": "KEY1",
                        "commentId": "Ugx123"
                    }}, "replies": {"commentRepliesRenderer": {"contents": [
                        {"continuationItemRenderer": {"continuationEndpoint": {"continuationCommand": {"token": "REPLYTOK"}}}}
                    ]}}}},
                    {"continuationItemRenderer": {"continuationEndpoint": {"continuationCommand": {"token": "MORETOK"}}}}
                ]}}
            ],
            "frameworkUpdates": {"entityBatchUpdate": {"mutations": [
                {"payload": {"commentEntityPayload": {
                    "key": "KEY1",
                    "properties": {
                        "commentId": "Ugx123",
                        "content": {"content": "Great video!"},
                        "publishedTime": "2 days ago",
                        "authorButtonA11y": "@someone"
                    },
                    "author": {"channelId": "UCabc", "displayName": "@someone",
                               "avatarThumbnailUrl": "https://x/avatar.jpg"},
                    "toolbar": {"likeCountNotliked": "42", "replyCount": "3"}
                }}}
            ]}}
        });
        let page = parse_comments_response(&v);
        assert_eq!(page.comments.len(), 1);
        assert_eq!(page.comments[0].text, "Great video!");
        assert_eq!(page.comments[0].author_name, "@someone");
        assert_eq!(page.comments[0].like_count, 42);
        assert_eq!(page.comments[0].reply_count, 3);
        assert_eq!(page.comments[0].reply_continuation.as_deref(), Some("REPLYTOK"));
        assert_eq!(page.next_continuation.as_deref(), Some("MORETOK"));
        assert_eq!(page.total_count.as_deref(), Some("2,462,916 Comments"));
    }

    #[test]
    fn lockup_video_parsing() {
        let lock = serde_json::json!({
            "contentId": "abc123",
            "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
            "contentImage": {"thumbnailViewModel": {
                "image": {"sources": [
                    {"url": "https://i.ytimg.com/vi/abc123/hq720.jpg", "width": 360, "height": 202},
                    {"url": "https://i.ytimg.com/vi/abc123/hq720.jpg", "width": 720, "height": 404}
                ]},
                "overlays": [{"thumbnailBottomOverlayViewModel": {"badges": [
                    {"thumbnailBadgeViewModel": {"text": "12:34"}}
                ]}}]
            }},
            "metadata": {"lockupMetadataViewModel": {
                "title": {"content": "Test title"},
                "metadata": {"contentMetadataViewModel": {"metadataRows": [
                    {"metadataParts": [
                        {"text": {"content": "11K views"}},
                        {"text": {"content": "16 hours ago"}}
                    ]}
                ]}}
            }}
        });
        let item = parse_lockup_video(&lock, "Some Channel", Some("UCxyz")).unwrap();
        assert_eq!(item.video_id, "abc123");
        assert_eq!(item.title, "Test title");
        assert_eq!(item.duration_seconds, Some(754));
        assert_eq!(item.view_count.as_deref(), Some("11K views"));
        assert_eq!(item.published.as_deref(), Some("16 hours ago"));
        assert_eq!(item.channel_id.as_deref(), Some("UCxyz"));
    }

    #[test]
    fn lockup_playlist_parsing() {
        let lock = serde_json::json!({
            "contentId": "PLabc",
            "contentType": "LOCKUP_CONTENT_TYPE_PLAYLIST",
            "contentImage": {"thumbnailViewModel": {"image": {"sources": [
                {"url": "https://i.ytimg.com/vi/x/hq720.jpg", "width": 720, "height": 404}
            ]}}},
            "metadata": {"lockupMetadataViewModel": {
                "title": {"content": "My Playlist"},
                "metadata": {"contentMetadataViewModel": {"metadataRows": [
                    {"metadataParts": [{"text": {"content": "Playlist"}}]},
                    {"metadataParts": [{"text": {"content": "View full playlist"}}]}
                ]}}
            }}
        });
        let p = parse_lockup_playlist(&lock).unwrap();
        assert_eq!(p.playlist_id, "PLabc");
        assert_eq!(p.title, "My Playlist");
        assert!(p.subtitle.is_none());
    }
}
