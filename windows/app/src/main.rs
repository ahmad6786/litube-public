#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod autostart;

use std::path::PathBuf;
use tauri::Manager;

struct AppState {
    ytdlp: PathBuf,
    ffmpeg: Option<PathBuf>,
    downloads_dir: PathBuf,
    registry_path: PathBuf,
    auth_path: PathBuf,
    app_data_dir: PathBuf,
}

/// Load the stored tokens, refreshing the access token when it expired.
/// The refreshed tokens are written back to auth.json.
async fn load_valid_tokens(state: &AppState) -> Result<litube_core::Tokens, String> {
    let raw = std::fs::read_to_string(&state.auth_path)
        .map_err(|_| "غير مسجّل الدخول".to_string())?;
    let mut tokens: litube_core::Tokens =
        serde_json::from_str(&raw).map_err(|_| "بيانات الدخول تالفة — سجّل الدخول من جديد".to_string())?;
    if tokens.is_expired() {
        let refresh = tokens
            .refresh_token
            .clone()
            .ok_or_else(|| "انتهت الجلسة — سجّل الدخول من جديد".to_string())?;
        tokens = litube_core::auth::refresh_access_token(&refresh)
            .await
            .map_err(|e| format!("تعذّر تجديد الجلسة ({e}) — سجّل الدخول من جديد"))?;
        let _ = std::fs::write(
            &state.auth_path,
            serde_json::to_string(&tokens).unwrap_or_default(),
        );
    }
    Ok(tokens)
}

fn save_tokens(state: &AppState, tokens: &litube_core::Tokens) -> Result<(), String> {
    let s = serde_json::to_string(tokens).map_err(|e| e.to_string())?;
    std::fs::write(&state.auth_path, s).map_err(|e| e.to_string())
}

fn resolve_sidecar(app: &tauri::AppHandle, exe_name: &str) -> PathBuf {
    // 1) Bundled resource (installed app).
    if let Ok(res) = app.path().resource_dir() {
        let p = res.join(exe_name);
        if p.exists() {
            return p;
        }
    }
    // 2) Next to the app binary.
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            let p = dir.join(exe_name);
            if p.exists() {
                return p;
            }
        }
    }
    // 3) On PATH.
    PathBuf::from(exe_name)
}

fn resolve_ytdlp(app: &tauri::AppHandle) -> PathBuf {
    resolve_sidecar(app, if cfg!(windows) { "yt-dlp.exe" } else { "yt-dlp" })
}

fn resolve_ffmpeg(app: &tauri::AppHandle) -> Option<PathBuf> {
    let p = resolve_sidecar(app, if cfg!(windows) { "ffmpeg.exe" } else { "ffmpeg" });
    if p.exists() { Some(p) } else { None }
}

/// Save an exported text file (channel list / backup / settings) into
/// Downloads/LiTube and return its path. Filename is sanitised.
#[tauri::command]
fn save_export_file(
    filename: String,
    content: String,
    state: tauri::State<'_, AppState>,
) -> Result<String, String> {
    let safe: String = filename
        .chars()
        .map(|c| if c.is_alphanumeric() || matches!(c, ' ' | '-' | '_' | '.') { c } else { '_' })
        .collect();
    let safe = safe.trim().trim_matches('.').to_string();
    if safe.is_empty() {
        return Err("اسم ملف غير صالح".to_string());
    }
    let _ = std::fs::create_dir_all(&state.downloads_dir);
    let path = state.downloads_dir.join(safe);
    std::fs::write(&path, content).map_err(|e| e.to_string())?;
    Ok(path.to_string_lossy().to_string())
}

#[tauri::command]
async fn search_youtube(query: String) -> Result<Vec<litube_core::VideoItem>, String> {
    litube_core::search_youtube(&query).await
}

#[tauri::command]
async fn get_stream_url(
    video_id: String,
    max_height: Option<u32>,
    codec: Option<String>,
    disable_hdr: Option<bool>,
    state: tauri::State<'_, AppState>,
) -> Result<litube_core::StreamInfo, String> {
    litube_core::get_stream_url(
        &video_id,
        &state.ytdlp,
        max_height,
        codec.as_deref(),
        disable_hdr.unwrap_or(false),
    )
    .await
}

#[tauri::command]
async fn get_comments(video_id: String) -> Result<litube_core::CommentsPage, String> {
    litube_core::community::get_comments(&video_id).await
}

#[tauri::command]
async fn get_comments_more(continuation: String) -> Result<litube_core::CommentsPage, String> {
    litube_core::community::fetch_comments_continuation(&continuation).await
}

#[tauri::command]
async fn get_channel_page(channel_id: String) -> Result<litube_core::ChannelPage, String> {
    litube_core::community::get_channel_page(&channel_id).await
}

#[tauri::command]
async fn get_playlist_videos(playlist_id: String) -> Result<litube_core::PlaylistPage, String> {
    litube_core::community::get_playlist_videos(&playlist_id).await
}

#[tauri::command]
async fn get_channel_videos(channel_id: String) -> Result<Vec<litube_core::VideoItem>, String> {
    litube_core::get_channel_videos(&channel_id).await
}

#[tauri::command]
async fn resolve_channel(input: String) -> Result<litube_core::ChannelInfo, String> {
    litube_core::resolve_channel(&input).await
}

#[tauri::command]
async fn start_download(
    video_id: String,
    title: String,
    channel_name: String,
    channel_id: Option<String>,
    thumbnail_url: Option<String>,
    quality: Option<u32>,
    trim_start: Option<f64>,
    trim_end: Option<f64>,
    codec: Option<String>,
    disable_hdr: Option<bool>,
    state: tauri::State<'_, AppState>,
) -> Result<litube_core::DownloadItem, String> {
    litube_core::downloads::start_download(
        &video_id,
        &title,
        &channel_name,
        channel_id,
        thumbnail_url,
        quality,
        trim_start,
        trim_end,
        codec,
        disable_hdr.unwrap_or(false),
        &state.ytdlp,
        state.ffmpeg.as_deref(),
        &state.downloads_dir,
        &state.registry_path,
    )
    .await
}

/// A channel's avatar as a cached local file path (disk-first, so it
/// works offline once cached). Returns an error when no avatar can be
/// resolved or downloaded.
#[tauri::command]
async fn channel_avatar(
    channel_id: String,
    state: tauri::State<'_, AppState>,
) -> Result<String, String> {
    litube_core::downloads::channel_avatar(&channel_id, &state.app_data_dir).await
}

#[tauri::command]
fn list_downloads(state: tauri::State<'_, AppState>) -> Vec<litube_core::DownloadItem> {
    litube_core::downloads::list_downloads(&state.registry_path)
}

#[tauri::command]
fn delete_download(video_id: String, state: tauri::State<'_, AppState>) -> Result<(), String> {
    litube_core::downloads::delete_download(&video_id, &state.registry_path)
}

// ---- Sign-in (v4, code-based) ----

/// Step 1: ask Google for a device code + user code to show.
#[tauri::command]
async fn auth_request_code() -> Result<litube_core::DeviceCode, String> {
    litube_core::auth::request_device_code().await
}

/// One poll for the token. Returns the Google status string:
/// "authorized" | "authorization_pending" | "slow_down" |
/// "access_denied" | "expired_token" | "invalid_grant".
/// On "authorized" the tokens are saved to auth.json.
#[tauri::command]
async fn auth_poll_token(
    device_code: String,
    state: tauri::State<'_, AppState>,
) -> Result<String, String> {
    match litube_core::auth::poll_device_token(&device_code).await {
        Ok(tokens) => {
            save_tokens(&state, &tokens)?;
            Ok("authorized".to_string())
        }
        Err(e) => Ok(e),
    }
}

#[derive(serde::Serialize)]
struct AuthStatus {
    signed_in: bool,
    name: Option<String>,
    avatar_url: Option<String>,
    channel_id: Option<String>,
}

/// Signed-in state + account (name/avatar). Refreshes the token when
/// needed; if the account lookup fails, the user is still signed in,
/// just without a name/avatar.
#[tauri::command]
async fn auth_status(state: tauri::State<'_, AppState>) -> Result<AuthStatus, String> {
    let tokens = match load_valid_tokens(&state).await {
        Ok(t) => t,
        Err(_) => {
            return Ok(AuthStatus {
                signed_in: false,
                name: None,
                avatar_url: None,
                channel_id: None,
            })
        }
    };
    match litube_core::auth::get_account_info(&tokens.access_token).await {
        Ok(info) => Ok(AuthStatus {
            signed_in: true,
            name: Some(info.name),
            avatar_url: info.avatar_url,
            channel_id: info.channel_id,
        }),
        Err(_) => Ok(AuthStatus {
            signed_in: true,
            name: None,
            avatar_url: None,
            channel_id: None,
        }),
    }
}

/// Sign out: revoke both tokens (best effort) and delete auth.json.
#[tauri::command]
async fn auth_sign_out(state: tauri::State<'_, AppState>) -> Result<(), String> {
    if let Ok(raw) = std::fs::read_to_string(&state.auth_path) {
        if let Ok(tokens) = serde_json::from_str::<litube_core::Tokens>(&raw) {
            litube_core::auth::revoke_token(&tokens.access_token).await;
            if let Some(rt) = tokens.refresh_token {
                litube_core::auth::revoke_token(&rt).await;
            }
        }
    }
    let _ = std::fs::remove_file(&state.auth_path);
    Ok(())
}

/// Personal recommendations (signed-in home feed).
#[tauri::command]
async fn get_home_feed(state: tauri::State<'_, AppState>) -> Result<Vec<litube_core::VideoItem>, String> {
    let tokens = load_valid_tokens(&state).await?;
    litube_core::auth::get_home_feed(&tokens.access_token).await
}

/// Post a comment on a video (signed in only).
#[tauri::command]
async fn post_comment(
    video_id: String,
    text: String,
    state: tauri::State<'_, AppState>,
) -> Result<(), String> {
    let tokens = load_valid_tokens(&state).await?;
    litube_core::auth::post_comment(&video_id, &text, &tokens.access_token).await
}

// ---- Order-2 features (Atlas) ----

/// #1 SponsorBlock skip segments for the enabled categories.
#[tauri::command]
async fn sponsorblock_segments(
    video_id: String,
    categories: Vec<String>,
) -> Result<Vec<litube_core::features::SponsorSegment>, String> {
    litube_core::features::sponsorblock_segments(&video_id, &categories).await
}

/// #3 DeArrow calm title / thumbnail frame for one video.
#[tauri::command]
async fn dearrow_branding(
    video_id: String,
) -> Result<litube_core::features::DearrowBranding, String> {
    litube_core::features::dearrow_branding(&video_id).await
}

/// #2/#5/#10/#11/#32: chapters, subtitle tracks, storyboard and
/// basic metadata for a video (one yt-dlp -J dump).
#[tauri::command]
async fn get_video_extras(
    video_id: String,
    state: tauri::State<'_, AppState>,
) -> Result<litube_core::features::VideoExtras, String> {
    litube_core::features::get_video_extras(&video_id, &state.ytdlp).await
}

/// #2/#10: timed cues of one subtitle track.
#[tauri::command]
async fn get_subtitle_cues(
    url: String,
) -> Result<Vec<litube_core::features::SubtitleCue>, String> {
    litube_core::features::get_subtitle_cues(&url).await
}

/// Net policies: is the current connection metered ("data")?
#[tauri::command]
fn connection_metered() -> litube_core::features::ConnectionInfo {
    litube_core::features::connection_metered()
}

/// #26 launch on Windows startup (registry Run key, off by default).
#[tauri::command]
fn get_autostart() -> bool {
    autostart::autostart_enabled()
}

#[tauri::command]
fn set_autostart(enabled: bool) -> Result<(), String> {
    autostart::set_autostart(enabled)
}

/// #31 pull subscriptions / Watch Later / history from the account.
#[tauri::command]
async fn sync_pull(
    state: tauri::State<'_, AppState>,
) -> Result<litube_core::sync::SyncPull, String> {
    let tokens = load_valid_tokens(&state).await?;
    Ok(litube_core::sync::sync_pull(&tokens.access_token).await)
}

/// #31 push local subscriptions / Watch Later the account lacks.
/// The UI passes only not-yet-pushed items (Data API quota).
#[tauri::command]
async fn sync_push(
    channel_ids: Vec<String>,
    watch_later_video_ids: Vec<String>,
    state: tauri::State<'_, AppState>,
) -> Result<litube_core::sync::SyncPush, String> {
    let tokens = load_valid_tokens(&state).await?;
    Ok(litube_core::sync::sync_push(
        &tokens.access_token,
        &channel_ids,
        &watch_later_video_ids,
    )
    .await)
}

fn main() {
    tauri::Builder::default()
        .setup(|app| {
            let ytdlp = resolve_ytdlp(app.handle());
            let ffmpeg = resolve_ffmpeg(app.handle());
            // Downloaded videos go to the user's Downloads folder, in a
            // "LiTube" subfolder, so they are easy to find and play
            // outside the app too.
            let downloads_dir = app
                .path()
                .download_dir()
                .map(|d| d.join("LiTube"))
                .unwrap_or_else(|_| {
                    app.path()
                        .app_data_dir()
                        .map(|d| d.join("downloads"))
                        .unwrap_or_else(|_| PathBuf::from("downloads"))
                });
            let _ = std::fs::create_dir_all(&downloads_dir);
            let app_data_dir = app
                .path()
                .app_data_dir()
                .unwrap_or_else(|_| downloads_dir.clone());
            let registry_path = app_data_dir.join("downloads.json");
            let auth_path = app_data_dir.join("auth.json");
            app.manage(AppState {
                ytdlp,
                ffmpeg,
                downloads_dir,
                registry_path,
                auth_path,
                app_data_dir,
            });
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            search_youtube,
            get_stream_url,
            get_channel_videos,
            resolve_channel,
            start_download,
            save_export_file,
            list_downloads,
            delete_download,
            channel_avatar,
            get_comments,
            get_comments_more,
            get_channel_page,
            get_playlist_videos,
            auth_request_code,
            auth_poll_token,
            auth_status,
            auth_sign_out,
            get_home_feed,
            post_comment,
            sponsorblock_segments,
            dearrow_branding,
            get_video_extras,
            get_subtitle_cues,
            connection_metered,
            get_autostart,
            set_autostart,
            sync_pull,
            sync_push
        ])
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}
