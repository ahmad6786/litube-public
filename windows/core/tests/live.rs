//! Live tests — they hit real YouTube endpoints. Run with:
//!   cargo test -p litube-core --test live -- --ignored --nocapture
//! They are ignored by default so `cargo test` stays offline-safe.

use litube_core::*;
use std::path::PathBuf;

fn ytdlp_path() -> PathBuf {
    if let Ok(p) = std::env::var("YTDLP_PATH") {
        return PathBuf::from(p);
    }
    PathBuf::from("yt-dlp")
}

#[tokio::test]
#[ignore]
async fn live_search() {
    let items = search_youtube("cats").await.expect("search failed");
    assert!(!items.is_empty());
    assert!(!items[0].video_id.is_empty());
    assert!(!items[0].title.is_empty());
    println!("search returned {} videos, first: {}", items.len(), items[0].title);
}

#[tokio::test]
#[ignore]
async fn live_rss() {
    // Meow & Paws channel (from the search results used during development).
    let items = get_channel_videos("UCeTRLCDjg63RkpZnjh7IBqw")
        .await
        .expect("rss failed");
    assert!(!items.is_empty());
    println!("rss returned {} videos, first: {}", items.len(), items[0].title);
}

#[tokio::test]
#[ignore]
async fn live_stream_url() {
    let info = get_stream_url("t2EgsDg2so4", &ytdlp_path(), None)
        .await
        .expect("stream url failed");
    assert!(info.stream_url.starts_with("http"));
    assert!(info.stream_url.contains("googlevideo.com"));
    println!("stream url ok, quality: {}", info.quality);
}

#[tokio::test]
#[ignore]
async fn live_stream_url_capped() {
    let info = get_stream_url("t2EgsDg2so4", &ytdlp_path(), Some(360))
        .await
        .expect("capped stream url failed");
    assert!(info.stream_url.starts_with("http"));
    assert!(info.stream_url.contains("googlevideo.com"));
    println!("capped stream url ok, quality: {}", info.quality);
}

#[tokio::test]
#[ignore]
async fn live_resolve_channel() {
    let ch = resolve_channel("@meowandpaws")
        .await
        .expect("resolve failed");
    assert!(ch.channel_id.starts_with("UC"));
    println!("resolved: {} -> {}", ch.title, ch.channel_id);
}

#[tokio::test]
#[ignore]
async fn live_comments() {
    let page = litube_core::community::get_comments("t2EgsDg2so4")
        .await
        .expect("comments failed");
    assert!(!page.comments.is_empty());
    let c = &page.comments[0];
    assert!(!c.text.is_empty());
    assert!(!c.author_name.is_empty());
    println!(
        "comments: {} shown, total: {:?}, first by {} ({} likes, {} replies): {}",
        page.comments.len(),
        page.total_count,
        c.author_name,
        c.like_count,
        c.reply_count,
        c.text.chars().take(80).collect::<String>()
    );
}

#[tokio::test]
#[ignore]
async fn live_comment_replies() {
    // Rick Astley video: many threads have replies.
    let page = litube_core::community::get_comments("dQw4w9WgXcQ")
        .await
        .expect("comments failed");
    let with_replies = page
        .comments
        .iter()
        .find(|c| c.reply_count > 0 && c.reply_continuation.is_some());
    let c = with_replies.expect("no thread with replies on first page");
    println!("thread by {} has {} replies", c.author_name, c.reply_count);
    let replies = litube_core::community::fetch_comments_continuation(
        c.reply_continuation.as_ref().unwrap(),
    )
    .await
    .expect("replies failed");
    assert!(!replies.comments.is_empty());
    println!(
        "replies loaded: {}, first by {}: {}",
        replies.comments.len(),
        replies.comments[0].author_name,
        replies.comments[0].text.chars().take(80).collect::<String>()
    );
}

#[tokio::test]
#[ignore]
async fn live_channel_page() {
    let page = litube_core::community::get_channel_page("UCeTRLCDjg63RkpZnjh7IBqw")
        .await
        .expect("channel page failed");
    assert!(!page.title.is_empty());
    assert!(!page.videos.is_empty());
    println!(
        "channel: {} ({:?}, subs {:?}) — {} videos, {} playlists, first video: {}",
        page.title,
        page.handle,
        page.subscriber_count,
        page.videos.len(),
        page.playlists.len(),
        page.videos[0].title
    );
}

#[tokio::test]
#[ignore]
async fn live_channel_playlists() {
    // MKBHD definitely has playlists.
    let lists = litube_core::community::get_channel_playlists("UCBJycsmduvYEL83R_U4JriQ")
        .await
        .expect("channel playlists failed");
    assert!(!lists.is_empty());
    println!(
        "playlists: {}, first: {} ({})",
        lists.len(),
        lists[0].title,
        lists[0].playlist_id
    );
}

#[tokio::test]
#[ignore]
async fn live_playlist_videos() {
    // MKBHD "Retro Tech" playlist.
    let page = litube_core::community::get_playlist_videos("PLBsP89CPrMeMV1oP42Zn2DrWpnFoSaufA")
        .await
        .expect("playlist videos failed");
    assert!(!page.title.is_empty());
    assert!(!page.videos.is_empty());
    println!(
        "playlist: {} by {:?} — {} videos, first: {}",
        page.title,
        page.channel_name,
        page.videos.len(),
        page.videos[0].title
    );
}

#[tokio::test]
#[ignore]
async fn live_device_code() {
    // v4: the device-code request itself is verifiable without signing in.
    // Each run mints a real (unused) code that expires after 30 minutes.
    let dc = litube_core::auth::request_device_code()
        .await
        .expect("device code request failed");
    assert!(!dc.device_code.is_empty());
    assert!(dc.user_code.contains('-'), "user code: {}", dc.user_code);
    assert!(!dc.verification_url.is_empty());
    assert!(dc.expires_in >= 900);
    println!(
        "device code ok: user_code={} verification_url={} interval={}s",
        dc.user_code, dc.verification_url, dc.interval
    );
}

#[tokio::test]
#[ignore]
async fn live_poll_bogus_device_code() {
    // A bogus device code must answer invalid_grant (not invalid_client —
    // the latter would mean the OAuth client id/secret is wrong).
    let err = litube_core::auth::poll_device_token("bogus-device-code")
        .await
        .expect_err("bogus poll should fail");
    assert_eq!(err, "invalid_grant", "unexpected error: {err}");
    println!("bogus poll correctly rejected: {err}");
}

#[tokio::test]
#[ignore]
async fn live_refresh_bogus_token() {
    let err = litube_core::auth::refresh_access_token("bogus-refresh-token")
        .await
        .expect_err("bogus refresh should fail");
    assert_eq!(err, "invalid_grant", "unexpected error: {err}");
    println!("bogus refresh correctly rejected: {err}");
}

#[tokio::test]
#[ignore]
async fn live_download() {
    // End-to-end: download a real video to a temp dir and check the file.
    let dir = std::env::temp_dir().join("litube_dl_live_test");
    let _ = std::fs::remove_dir_all(&dir);
    let registry = dir.join("downloads.json");
    let item = litube_core::downloads::start_download(
        "t2EgsDg2so4",
        "Test video",
        "Test",
        None,
        None,
        None,
        None,
        None,
        &ytdlp_path(),
        None,
        &dir,
        &registry,
    )
    .await
    .expect("start download failed");
    assert_eq!(item.status, "downloading");
    let deadline = std::time::Instant::now() + std::time::Duration::from_secs(300);
    loop {
        let items = litube_core::downloads::list_downloads(&registry);
        let it = items
            .iter()
            .find(|i| i.video_id == "t2EgsDg2so4")
            .expect("entry missing");
        println!(
            "download status: {} progress: {:.0}%",
            it.status,
            it.progress * 100.0
        );
        if it.status == "done" {
            assert!(PathBuf::from(&it.file_path).exists());
            assert!(it.size_bytes.unwrap_or(0) > 1_000_000);
            break;
        }
        if it.status == "error" {
            panic!("download failed: {:?}", it.error);
        }
        assert!(std::time::Instant::now() < deadline, "download timed out");
        tokio::time::sleep(std::time::Duration::from_secs(5)).await;
    }
    let _ = std::fs::remove_dir_all(&dir);
}
