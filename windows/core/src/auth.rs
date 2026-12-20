//! v4: code-based sign-in (YouTube TV-style device flow), personal home
//! feed, and posting comments.
//!
//! The flow (verified live 2026-12-01 — see the tests in
//! `core/tests/live.rs`):
//!
//! - Device code: POST `https://oauth2.googleapis.com/device/code` with
//!   the public YouTube TV OAuth client id and scope
//!   `https://www.googleapis.com/auth/youtube`. Google returns a
//!   `device_code`, a `user_code` (e.g. "DKW-LBW-NWT"), a
//!   `verification_url` and an `interval`. The user enters the code at
//!   **youtube.com/activate** — the TV activation page for this exact
//!   client (the same code also works at google.com/device, which is the
//!   URL Google returns). No username or password is ever asked for or
//!   stored.
//! - Poll: POST `https://oauth2.googleapis.com/token` with
//!   `grant_type=urn:ietf:params:oauth:grant-type:device_code` until the
//!   user authorizes. While waiting Google answers `authorization_pending`
//!   (or `slow_down`); denied codes answer `access_denied`, expired ones
//!   `expired_token`. Success returns `access_token` + `refresh_token`.
//! - Refresh: POST `/token` with `grant_type=refresh_token`.
//! - Tokens live in the app data dir (`auth.json`) — the refresh token is
//!   what keeps the user signed in across restarts. Sign-out revokes both
//!   tokens and deletes the file.
//!
//! Authenticated calls use `Authorization: Bearer <access_token>` on the
//! same Innertube WEB client the app already uses:
//! - Home feed: `/browse` with browseId `FEwhat_to_watch` — a rich grid
//!   of video lockups, parsed by the v3 lockup parser.
//! - Account: YouTube Data API v3 `channels?part=snippet&mine=true`
//!   (an OAuth token is enough — no API key is needed for authenticated
//!   Data API calls). If that call fails, the app still treats the user
//!   as signed in, just without a name/avatar.
//! - Post a comment: `/comment/create_comment` with `commentText`,
//!   `videoId` and `createCommentParams`. The params string is extracted
//!   (deep search) from the authenticated `/next` response for that
//!   video — it only appears once signed in.
//!
//! Scope note: the TV client rejects the
//! `youtube.force-ssl` scope ("Invalid device flow scope"), so only the
//! `youtube` scope ("Manage your YouTube account", which covers comments)
//! is requested. That is also why comment posting goes through Innertube
//! rather than the Data API (which requires force-ssl for
//! commentThreads.insert).
//!
//! What is NOT verifiable in this VM: the full sign-in (entering the code
//! at youtube.com/activate needs a real Google account), the authenticated
//! home feed, and posting a comment. Those three paths are implemented
//! exactly per the documented endpoints above and will be exercised for
//! the first time when the user signs in on his machine.

use serde::{Deserialize, Serialize};

use super::{client_context, http_client};
use crate::community::{find_key, lockup_videos};

/// The public YouTube TV (TVHTML5) OAuth client — the same client the
/// official YouTube TV app uses, and the one LiTube (Android) uses for
/// its code sign-in. Found in yt-dlp's removed OAuth support
/// (commit 52c0ffe, "Remove broken OAuth support") and verified live:
/// Google accepts this client id + secret (bogus codes answer
/// `invalid_grant`, never `invalid_client`).
const OAUTH_CLIENT_ID: &str =
    "861556708454-d6dlm3lh05idd8npek18k6be8ba3oc68.apps.googleusercontent.com";
const OAUTH_CLIENT_SECRET: &str = "SboVhoG9s0rNafixCSGGKXAT";
const OAUTH_SCOPE: &str = "https://www.googleapis.com/auth/youtube";
const DEVICE_CODE_URL: &str = "https://oauth2.googleapis.com/device/code";
const TOKEN_URL: &str = "https://oauth2.googleapis.com/token";
const REVOKE_URL: &str = "https://oauth2.googleapis.com/revoke";
const YT_API_BASE: &str = "https://www.googleapis.com/youtube/v3";

fn now_unix() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

/// What Google returns for a device-code request.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DeviceCode {
    pub device_code: String,
    pub user_code: String,
    pub verification_url: String,
    pub expires_in: u64,
    pub interval: u64,
}

fn parse_device_code(v: &serde_json::Value) -> Result<DeviceCode, String> {
    if let Some(err) = v.get("error").and_then(|x| x.as_str()) {
        return Err(format!("تعذّر بدء تسجيل الدخول: {err}"));
    }
    Ok(DeviceCode {
        device_code: v
            .get("device_code")
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .to_string(),
        user_code: v
            .get("user_code")
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .to_string(),
        verification_url: v
            .get("verification_url")
            .and_then(|x| x.as_str())
            .unwrap_or("https://www.google.com/device")
            .to_string(),
        expires_in: v.get("expires_in").and_then(|x| x.as_u64()).unwrap_or(1800),
        interval: v.get("interval").and_then(|x| x.as_u64()).unwrap_or(5),
    })
}

/// Request a device code + user code from Google.
pub async fn request_device_code() -> Result<DeviceCode, String> {
    let client = http_client();
    let params = [
        ("client_id", OAUTH_CLIENT_ID),
        ("scope", OAUTH_SCOPE),
    ];
    let resp = client
        .post(DEVICE_CODE_URL)
        .form(&params)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بجوجل: {e}"))?;
    let v: serde_json::Value = resp
        .json()
        .await
        .map_err(|e| format!("تعذّر قراءة ردّ جوجل: {e}"))?;
    let dc = parse_device_code(&v)?;
    if dc.device_code.is_empty() || dc.user_code.is_empty() {
        return Err("ردّ غير مكتمل من جوجل".to_string());
    }
    Ok(dc)
}

/// Stored tokens (written to auth.json in the app data dir).
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Tokens {
    pub access_token: String,
    pub refresh_token: Option<String>,
    pub expires_in: u64,
    pub obtained_at: u64,
}

impl Tokens {
    /// True when the access token is expired or about to expire.
    pub fn is_expired(&self) -> bool {
        let now = now_unix();
        now >= self.obtained_at + self.expires_in.saturating_sub(60)
    }
}

fn parse_tokens(v: &serde_json::Value) -> Result<Tokens, String> {
    if let Some(err) = v.get("error").and_then(|x| x.as_str()) {
        return Err(err.to_string());
    }
    let access = v
        .get("access_token")
        .and_then(|x| x.as_str())
        .ok_or_else(|| "لا يوجد access_token في الردّ".to_string())?;
    Ok(Tokens {
        access_token: access.to_string(),
        refresh_token: v
            .get("refresh_token")
            .and_then(|x| x.as_str())
            .map(|s| s.to_string()),
        expires_in: v.get("expires_in").and_then(|x| x.as_u64()).unwrap_or(3600),
        obtained_at: now_unix(),
    })
}

/// One poll of the token endpoint for a device code.
/// Returns Ok(tokens) once the user authorized, or Err with one of the
/// Google error strings: `authorization_pending`, `slow_down`,
/// `access_denied`, `expired_token`, `invalid_grant`.
pub async fn poll_device_token(device_code: &str) -> Result<Tokens, String> {
    let client = http_client();
    let params = [
        ("client_id", OAUTH_CLIENT_ID),
        ("client_secret", OAUTH_CLIENT_SECRET),
        ("device_code", device_code),
        (
            "grant_type",
            "urn:ietf:params:oauth:grant-type:device_code",
        ),
    ];
    let resp = client
        .post(TOKEN_URL)
        .form(&params)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بجوجل: {e}"))?;
    let v: serde_json::Value = resp
        .json()
        .await
        .map_err(|e| format!("تعذّر قراءة ردّ جوجل: {e}"))?;
    parse_tokens(&v)
}

/// Exchange a refresh token for a fresh access token. The response
/// usually carries no new refresh token — keep the old one.
pub async fn refresh_access_token(refresh_token: &str) -> Result<Tokens, String> {
    let client = http_client();
    let params = [
        ("client_id", OAUTH_CLIENT_ID),
        ("client_secret", OAUTH_CLIENT_SECRET),
        ("refresh_token", refresh_token),
        ("grant_type", "refresh_token"),
    ];
    let resp = client
        .post(TOKEN_URL)
        .form(&params)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بجوجل: {e}"))?;
    let v: serde_json::Value = resp
        .json()
        .await
        .map_err(|e| format!("تعذّر قراءة ردّ جوجل: {e}"))?;
    let mut tokens = parse_tokens(&v)?;
    if tokens.refresh_token.is_none() {
        tokens.refresh_token = Some(refresh_token.to_string());
    }
    Ok(tokens)
}

/// Revoke a token (access or refresh). Best effort — errors are ignored
/// by the caller.
pub async fn revoke_token(token: &str) {
    let client = http_client();
    let _ = client
        .post(REVOKE_URL)
        .form(&[("token", token)])
        .send()
        .await;
}

/// The signed-in account, from the YouTube Data API.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AccountInfo {
    pub channel_id: Option<String>,
    pub name: String,
    pub avatar_url: Option<String>,
}

pub async fn get_account_info(access_token: &str) -> Result<AccountInfo, String> {
    let client = http_client();
    let resp = client
        .get(format!("{YT_API_BASE}/channels?part=snippet&mine=true"))
        .bearer_auth(access_token)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بيوتيوب: {e}"))?;
    let v: serde_json::Value = resp
        .json()
        .await
        .map_err(|e| format!("تعذّر قراءة ردّ يوتيوب: {e}"))?;
    let item = v
        .pointer("/items/0")
        .ok_or_else(|| "لا توجد قناة مرتبطة بهذا الحساب".to_string())?;
    let snippet = item.get("snippet").unwrap_or(&serde_json::Value::Null);
    let name = snippet
        .get("title")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .to_string();
    let avatar_url = snippet
        .pointer("/thumbnails/default/url")
        .and_then(|x| x.as_str())
        .map(|s| s.to_string());
    let channel_id = item
        .get("id")
        .and_then(|x| x.as_str())
        .map(|s| s.to_string());
    if name.is_empty() && channel_id.is_none() {
        return Err("تعذّر قراءة بيانات الحساب".to_string());
    }
    Ok(AccountInfo {
        channel_id,
        name,
        avatar_url,
    })
}

/// POST a JSON body to an Innertube endpoint with a Bearer access token.
async fn innertube_post_auth(
    path: &str,
    body: serde_json::Value,
    access_token: &str,
) -> Result<serde_json::Value, String> {
    let client = http_client();
    let resp = client
        .post(format!("https://www.youtube.com/youtubei/v1{path}"))
        .header("Content-Type", "application/json")
        .header("Origin", "https://www.youtube.com")
        .bearer_auth(access_token)
        .json(&body)
        .send()
        .await
        .map_err(|e| format!("تعذّر الاتصال بيوتيوب: {e}"))?;
    resp.json()
        .await
        .map_err(|e| format!("تعذّر قراءة ردّ يوتيوب: {e}"))
}

/// Personal recommendations for the signed-in account (the home feed).
pub async fn get_home_feed(access_token: &str) -> Result<Vec<super::VideoItem>, String> {
    let body = serde_json::json!({
        "context": client_context(),
        "browseId": "FEwhat_to_watch",
    });
    let v = innertube_post_auth("/browse", body, access_token).await?;
    let items = lockup_videos(&v);
    if items.is_empty() {
        return Err("لا توجد توصيات بعد — شاهد بعض الفيديوهات أولاً".to_string());
    }
    Ok(items)
}

/// The `createCommentParams` for a video, from the authenticated /next
/// response (it only appears once signed in). Found by deep search, so
/// the exact nesting in YouTube's response does not matter.
pub async fn get_create_comment_params(
    video_id: &str,
    access_token: &str,
) -> Result<String, String> {
    let body = serde_json::json!({
        "context": client_context(),
        "videoId": video_id,
    });
    let v = innertube_post_auth("/next", body, access_token).await?;
    find_key(&v, "createCommentParams")
        .and_then(|x| x.as_str())
        .map(|s| s.to_string())
        .ok_or_else(|| "تعذّر العثور على إعدادات التعليق لهذا الفيديو".to_string())
}

/// Post a comment on a video (signed in only).
pub async fn post_comment(
    video_id: &str,
    text: &str,
    access_token: &str,
) -> Result<(), String> {
    let text = text.trim();
    if text.is_empty() {
        return Err("اكتب التعليق أولاً".to_string());
    }
    let params = get_create_comment_params(video_id, access_token).await?;
    let body = serde_json::json!({
        "context": client_context(),
        "commentText": text,
        "videoId": video_id,
        "createCommentParams": params,
    });
    let v = innertube_post_auth("/comment/create_comment", body, access_token).await?;
    if let Some(err) = v.get("error") {
        let msg = err
            .get("message")
            .and_then(|x| x.as_str())
            .unwrap_or("تعذّر نشر التعليق");
        return Err(msg.to_string());
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn device_code_parsing() {
        let v = serde_json::json!({
            "device_code": "DEV123",
            "user_code": "DKW-LBW-NWT",
            "verification_url": "https://www.google.com/device",
            "expires_in": 1800,
            "interval": 5
        });
        let dc = parse_device_code(&v).unwrap();
        assert_eq!(dc.device_code, "DEV123");
        assert_eq!(dc.user_code, "DKW-LBW-NWT");
        assert_eq!(dc.verification_url, "https://www.google.com/device");
        assert_eq!(dc.expires_in, 1800);
        assert_eq!(dc.interval, 5);
    }

    #[test]
    fn device_code_error_parsing() {
        let v = serde_json::json!({"error": "invalid_client", "error_description": "x"});
        assert!(parse_device_code(&v).is_err());
    }

    #[test]
    fn token_parsing_and_expiry() {
        let v = serde_json::json!({
            "access_token": "ya29.abc",
            "refresh_token": "1//refresh",
            "expires_in": 3600,
            "token_type": "Bearer"
        });
        let t = parse_tokens(&v).unwrap();
        assert_eq!(t.access_token, "ya29.abc");
        assert_eq!(t.refresh_token.as_deref(), Some("1//refresh"));
        assert!(!t.is_expired());
        // An old token is expired.
        let old = Tokens {
            access_token: "x".to_string(),
            refresh_token: None,
            expires_in: 3600,
            obtained_at: now_unix() - 7200,
        };
        assert!(old.is_expired());
    }

    #[test]
    fn token_error_parsing() {
        for err in [
            "authorization_pending",
            "slow_down",
            "access_denied",
            "expired_token",
            "invalid_grant",
        ] {
            let v = serde_json::json!({"error": err});
            assert_eq!(parse_tokens(&v).unwrap_err(), err);
        }
    }

    #[test]
    fn tokens_round_trip() {
        let t = Tokens {
            access_token: "ya29.abc".to_string(),
            refresh_token: Some("1//refresh".to_string()),
            expires_in: 3600,
            obtained_at: now_unix(),
        };
        let s = serde_json::to_string(&t).unwrap();
        let back: Tokens = serde_json::from_str(&s).unwrap();
        assert_eq!(back.access_token, t.access_token);
        assert_eq!(back.refresh_token, t.refresh_token);
    }

    #[test]
    fn comment_params_deep_search() {
        let v = serde_json::json!({
            "contents": {"twoColumnWatchNextResults": {"results": {"results": {"contents": [
                {"commentSectionRenderer": {"commentComposerRenderer": {"createCommentParams": "PARAMS123"}}}
            ]}}}}
        });
        assert_eq!(
            find_key(&v, "createCommentParams").and_then(|x| x.as_str()),
            Some("PARAMS123")
        );
        assert_eq!(find_key(&v, "nope"), None);
    }
}
