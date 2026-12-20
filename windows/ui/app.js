const { invoke } = window.__TAURI__.core;
// Order-2 (#15): preferred codec + disable-HDR args for stream/download
// invokes. Settings live in appSettings.order2 (see features.js);
// absent = auto codec, HDR allowed = legacy behaviour.
function order2CodecArgs() {
  try {
    const o = appSettings.order2 || {};
    if (o.codecEnabled === false) return { codec: null, disableHdr: false };
    return { codec: o.codec && o.codec !== "auto" ? o.codec : null, disableHdr: !!o.disableHdr };
  } catch (e) { return { codec: null, disableHdr: false }; }
}

const $ = (id) => document.getElementById(id);
const statusEl = $("status");
const resultsEl = $("results");
const playerSection = $("player-section");
const player = $("player");
const SUBS_KEY = "litube_subs_v1";
const WATCH_LATER_KEY = "litube_watch_later_v2";
const PROGRESS_KEY = "litube_progress_v2";
// ---- v5: بيانات الاشتراكات ----
const SUBS_META_KEY = "litube_subs_meta_v1";
const SUBS_GROUPS_KEY = "litube_subs_groups_v1";
const WATCHED_KEY = "litube_watched_v1";
const SUBS_LASTSEEN_KEY = "litube_subs_lastseen_v1";
const SUBS_SETTINGS_KEY = "litube_subs_settings_v1";

let subs = [];
try { subs = JSON.parse(localStorage.getItem(SUBS_KEY) || "[]"); } catch (e) { subs = []; }
let watchLater = [];
try { watchLater = JSON.parse(localStorage.getItem(WATCH_LATER_KEY) || "[]"); } catch (e) { watchLater = []; }
let progress = {};
try { progress = JSON.parse(localStorage.getItem(PROGRESS_KEY) || "{}"); } catch (e) { progress = {}; }
let subsMeta = {};
try { subsMeta = JSON.parse(localStorage.getItem(SUBS_META_KEY) || "{}") || {}; } catch (e) { subsMeta = {}; }
let subsGroups = [];
try { subsGroups = JSON.parse(localStorage.getItem(SUBS_GROUPS_KEY) || "[]") || []; } catch (e) { subsGroups = []; }
let watchedMap = {};
try { watchedMap = JSON.parse(localStorage.getItem(WATCHED_KEY) || "{}") || {}; } catch (e) { watchedMap = {}; }
let subsLastSeen = {};
try { subsLastSeen = JSON.parse(localStorage.getItem(SUBS_LASTSEEN_KEY) || "{}") || {}; } catch (e) { subsLastSeen = {}; }
let subsSettings = { hideWatched: false, oldestFirst: false, windowDays: "all", customDays: 14, activeGroup: "all" };
try {
  const s = JSON.parse(localStorage.getItem(SUBS_SETTINGS_KEY) || "{}") || {};
  subsSettings = { ...subsSettings, ...s };
  if (!["all", "3", "7", "14", "30", "custom"].includes(subsSettings.windowDays)) subsSettings.windowDays = "all";
  subsSettings.customDays = Math.min(90, Math.max(1, Number(subsSettings.customDays) || 14));
} catch (e) {}

let currentVideos = [];
let currentRenderOpts = {};
let currentVideo = null;
let currentQuality = ""; // "" = auto, else max height as string ("360"/"720")
let pendingSeek = null;
let lastProgressSave = 0;
let downloadsPoll = null;
let currentTab = "search";
let lastTab = "search";
let commentsState = { videoId: null, next: null, loading: false };
let commentsById = {};
let playlistQueue = [];
let playlistIndex = -1;
let playlistTitle = "";

function setStatus(msg, isError) {
  statusEl.textContent = msg || "";
  statusEl.classList.toggle("error", !!isError);
}

function esc(s) {
  return String(s ?? "").replace(/[&<>"']/g, (c) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
  }[c]));
}

function fmtDuration(sec) {
  if (sec == null) return "";
  sec = Math.floor(sec);
  const h = Math.floor(sec / 3600);
  const m = Math.floor((sec % 3600) / 60);
  const s = sec % 60;
  const mm = h > 0 ? String(m).padStart(2, "0") : String(m);
  const ss = String(s).padStart(2, "0");
  return h > 0 ? `${h}:${mm}:${ss}` : `${mm}:${ss}`;
}

function fmtSize(bytes) {
  if (bytes == null) return "";
  if (bytes < 1024 * 1024) return Math.round(bytes / 1024) + " KB";
  if (bytes < 1024 * 1024 * 1024) return (bytes / 1024 / 1024).toFixed(1) + " MB";
  return (bytes / 1024 / 1024 / 1024).toFixed(2) + " GB";
}

function renderVideos(list, opts) {
  opts = opts || {};
  // v6: إخفاء الفيديوهات المخفية والمحجوبة (ما عدا شاهد لاحقاً)
  if (!opts.watchLaterTab && !opts.showAll) {
    list = list.filter((v) => !isHiddenVideo(v.video_id) && !isBlockedVideo(v));
  }
  currentVideos = list;
  currentRenderOpts = opts;
  if (!list.length) {
    resultsEl.innerHTML = '<div class="empty">لا توجد فيديوهات</div>';
    return;
  }
  resultsEl.innerHTML = list.map((v, i) => {
    const p = progress[v.video_id];
    const bar = p && p.frac > 0
      ? `<div class="prog"><div style="width:${Math.round(p.frac * 100)}%"></div></div>` : "";
    // مقروء = في litube_watched_v1 أو تقدّم مشاهدة >= 90%
    const badge = isWatched(v.video_id) ? `<span class="watched">✓ شوهد</span>` : "";
    const selBox = currentRenderOpts.selectMode
      ? `<label class="sel-check"><input type="checkbox" data-vid="${esc(v.video_id)}"${currentRenderOpts.selected && currentRenderOpts.selected.has(v.video_id) ? " checked" : ""}></label>`
      : "";
    const inWL = watchLater.some((w) => w.video_id === v.video_id);
    const wlLabel = currentRenderOpts.watchLaterTab
      ? "✕ إزالة"
      : (inWL ? "✓ شاهد لاحقاً" : "⏰ شاهد لاحقاً");
    return `
    <div class="card" data-i="${i}">
      <div class="thumb">
        ${v.thumbnail_url ? `<img src="${esc(v.thumbnail_url)}" alt="" loading="lazy">` : ""}
        ${v.duration_seconds != null ? `<span class="dur">${fmtDuration(v.duration_seconds)}</span>` : ""}
        ${badge}
        ${selBox}
        ${bar}
      </div>
      <div class="body">
        <div class="title">${esc(v.title)}</div>
        <div class="meta"><span class="ch-link" data-ch="${esc(v.channel_id || currentRenderOpts.channelId || "")}" data-name="${esc(v.channel_name)}">${esc(v.channel_name)}</span>${v.view_count ? " • " + esc(v.view_count) : ""}${v.published ? " • " + esc(v.published.slice(0, 10)) : ""}</div>
        <div class="actions">
          <button class="mini dl-btn" data-i="${i}">⬇ تنزيل</button>
          <button class="mini wl-btn" data-i="${i}">${wlLabel}</button>
          <button class="mini ghost hide-btn" data-i="${i}" title="إخفاء هذا الفيديو">🙈</button>
        </div>
      </div>
    </div>`;
  }).join("");
  resultsEl.querySelectorAll(".card").forEach((card) => {
    card.addEventListener("click", () => play(currentVideos[Number(card.dataset.i)]));
  });
  resultsEl.querySelectorAll(".dl-btn").forEach((btn) => {
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      downloadVideo(currentVideos[Number(btn.dataset.i)]);
    });
  });
  resultsEl.querySelectorAll(".ch-link").forEach((el) => {
    el.addEventListener("click", (e) => {
      e.stopPropagation();
      if (el.dataset.ch) openChannel(el.dataset.ch);
      else if (el.dataset.name) openChannelByName(el.dataset.name);
    });
  });
  resultsEl.querySelectorAll(".hide-btn").forEach((btn) => {
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      hideVideo(currentVideos[Number(btn.dataset.i)]);
    });
  });
  resultsEl.querySelectorAll(".wl-btn").forEach((btn) => {
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      toggleWatchLater(currentVideos[Number(btn.dataset.i)]);
    });
  });
  // وضع التحديد (فيد الاشتراكات): الضغط على المربع لا يشغّل الفيديو
  resultsEl.querySelectorAll(".sel-check").forEach((lbl) => {
    lbl.addEventListener("click", (e) => e.stopPropagation());
    lbl.querySelector("input").addEventListener("change", (e) => {
      if (currentRenderOpts.onToggleSelect) {
        currentRenderOpts.onToggleSelect(e.target.dataset.vid, e.target.checked);
      }
    });
  });
}

// ---- Sign-in (v4, code-based) ----
let authState = { signed_in: false, name: null, avatar_url: null, channel_id: null };
let authPollTimer = null;
let authDeviceCode = null;

function updateAccountBtn() {
  const btn = $("account-btn");
  btn.textContent = authState.signed_in
    ? (authState.name ? `👤 ${authState.name}` : "👤 مسجّل الدخول")
    : "تسجيل الدخول";
}

function updateCommentComposer() {
  $("comment-composer").classList.toggle("hidden", !(authState.signed_in && currentVideo));
}

async function refreshAuthStatus() {
  try {
    authState = await invoke("auth_status");
  } catch (e) {
    authState = { signed_in: false, name: null, avatar_url: null, channel_id: null };
  }
  updateAccountBtn();
  updateCommentComposer();
}

function stopAuthPoll() {
  if (authPollTimer) { clearInterval(authPollTimer); authPollTimer = null; }
  authDeviceCode = null;
}

function showSignedInView() {
  $("auth-signin-view").classList.add("hidden");
  $("auth-signedin-view").classList.remove("hidden");
  const acc = $("auth-account");
  acc.innerHTML = (authState.avatar_url
    ? `<img class="ch-avatar" style="width:64px;height:64px" src="${esc(authState.avatar_url)}" alt="">`
    : "") + `<div class="ch-title">${esc(authState.name || "مسجّل الدخول")}</div>`;
}

async function startSignIn() {
  if (["search", "subs", "watchlater", "downloads", "home"].includes(currentTab)) lastTab = currentTab;
  showView("auth");
  $("auth-signin-view").classList.remove("hidden");
  $("auth-signedin-view").classList.add("hidden");
  $("auth-code").textContent = "جارٍ طلب الكود...";
  $("auth-status").textContent = "";
  try {
    const dc = await invoke("auth_request_code");
    authDeviceCode = dc.device_code;
    $("auth-code").textContent = dc.user_code;
    $("auth-status").textContent = "في انتظار إدخال الكود — الكود صالح لمدة 30 دقيقة.";
    const intervalMs = Math.max(5, dc.interval || 5) * 1000;
    authPollTimer = setInterval(async () => {
      if (!authDeviceCode) return;
      let status;
      try {
        status = await invoke("auth_poll_token", { deviceCode: authDeviceCode });
      } catch (e) {
        $("auth-status").textContent = "تعذّر الاتصال: " + e;
        return;
      }
      if (status === "authorized") {
        stopAuthPoll();
        $("auth-status").textContent = "تم تسجيل الدخول بنجاح ✓";
        await refreshAuthStatus();
        showSignedInView();
      } else if (status === "access_denied") {
        stopAuthPoll();
        $("auth-status").textContent = "تم رفض الطلب من صفحة التفعيل.";
      } else if (status === "expired_token") {
        stopAuthPoll();
        $("auth-status").textContent = "انتهت صلاحية الكود — اطلب كوداً جديداً.";
      } else if (status === "slow_down") {
        $("auth-status").textContent = "في انتظار إدخال الكود...";
      }
      // authorization_pending / invalid_grant: keep waiting
    }, intervalMs);
  } catch (e) {
    $("auth-code").textContent = "";
    $("auth-status").textContent = "تعذّر بدء تسجيل الدخول: " + e;
  }
}

$("account-btn").addEventListener("click", () => {
  if (authState.signed_in) {
    if (["search", "subs", "watchlater", "downloads", "home"].includes(currentTab)) lastTab = currentTab;
    showView("auth");
    showSignedInView();
  } else {
    startSignIn();
  }
});
$("auth-back").addEventListener("click", () => { stopAuthPoll(); showView(lastTab); });
$("auth-cancel").addEventListener("click", () => { stopAuthPoll(); showView(lastTab); });
$("auth-signout").addEventListener("click", async () => {
  try { await invoke("auth_sign_out"); } catch (e) {}
  authState = { signed_in: false, name: null, avatar_url: null, channel_id: null };
  updateAccountBtn();
  updateCommentComposer();
  showView(lastTab);
});

// ---- Home feed (v4, signed in) ----
async function renderHome() {
  renderContinueWatching();
  if (!authState.signed_in) {
    resultsEl.innerHTML = '<div class="empty">سجّل الدخول من زر "تسجيل الدخول" بالأعلى لعرض فيديوهات مقترحة لك</div>';
    setStatus("");
    return;
  }
  setStatus("جارٍ تحميل التوصيات...");
  resultsEl.innerHTML = "";
  try {
    const list = await invoke("get_home_feed");
    renderVideos(list);
    setStatus(`فيديوهات مقترحة لك — ${list.length} فيديو`);
  } catch (e) {
    resultsEl.innerHTML = '<div class="empty">تعذّر تحميل التوصيات: ' + esc(e) + "</div>";
    setStatus("", false);
  }
}

// ---- Watch progress ----
function saveProgress() {
  if (!currentVideo || !player.duration || !isFinite(player.duration)) return;
  const pos = player.currentTime || 0;
  const dur = player.duration;
  progress[currentVideo.video_id] = {
    pos,
    dur,
    frac: Math.min(1, pos / dur),
    title: currentVideo.title || "",
    channel_name: currentVideo.channel_name || "",
    channel_id: currentVideo.channel_id || null,
    thumbnail_url: currentVideo.thumbnail_url || null,
    updated: Date.now(),
  };
  try { localStorage.setItem(PROGRESS_KEY, JSON.stringify(progress)); } catch (e) {}
}

player.addEventListener("loadedmetadata", () => {
  applyPlaybackSpeed();
  if (!currentVideo) return;
  if (pendingSeek != null && player.duration && pendingSeek < player.duration - 5) {
    player.currentTime = pendingSeek;
  } else {
    const saved = progress[currentVideo.video_id];
    if (saved && saved.pos > 0 && player.duration && saved.pos < player.duration - 10) {
      player.currentTime = saved.pos;
    }
  }
  pendingSeek = null;
});

player.addEventListener("timeupdate", () => {
  if (!currentVideo || !player.duration) return;
  const now = Date.now();
  if (now - lastProgressSave < 5000) return;
  lastProgressSave = now;
  saveProgress();
});
player.addEventListener("pause", saveProgress);
player.addEventListener("ended", saveProgress);
player.addEventListener("ended", playNextInQueue); // playlist auto-advance

// ---- Quality selection ----
// YouTube only offers muxed (single-file) mp4 up to 720p; 1080p+ is
// separate video+audio, which a <video> element cannot play. So the
// offered qualities are derived from the stream actually fetched:
// best is 720p -> offer 720p and 360p; best is 360p -> offer 360p only.
function populateQualitySelect(qualityLabel) {
  const sel = $("quality-select");
  const h = parseInt(String(qualityLabel || ""), 10) || 0;
  const options = [];
  if (h >= 720) options.push(720, 360);
  else if (h >= 360) options.push(360);
  sel.innerHTML = '<option value="">تلقائي</option>' +
    options.map((x) => `<option value="${x}">${x}p</option>`).join("");
  sel.value = currentQuality;
  sel.closest(".quality-label").style.display = options.length ? "" : "none";
}

$("quality-select").addEventListener("change", () => {
  if (!currentVideo) return;
  const h = $("quality-select").value ? Number($("quality-select").value) : null;
  play(currentVideo, h, player.currentTime || 0);
});

// ---- Player meta (channel name opens the channel page) ----
function setPlayerMeta(video, extra) {
  const meta = $("player-meta");
  meta.innerHTML = "";
  const link = document.createElement("span");
  link.className = "ch-link";
  link.textContent = video.channel_name || "";
  link.addEventListener("click", () => {
    if (video.channel_id) openChannel(video.channel_id);
    else if (video.channel_name) openChannelByName(video.channel_name);
  });
  meta.appendChild(link);
  if (extra) {
    const s = document.createElement("span");
    s.textContent = extra;
    meta.appendChild(s);
  }
}

// ---- Playback ----
async function play(video, maxHeight, resumePos) {
  currentVideo = video;
  currentQuality = maxHeight ? String(maxHeight) : "";
  pendingSeek = resumePos != null ? resumePos : null;
  setStatus("جارٍ تحميل الفيديو...");
  playerSection.classList.remove("hidden");
  player.removeAttribute("src");
  player.load();
  $("player-title").textContent = video.title;
  setPlayerMeta(video);
  updatePlayerWatchLaterBtn();
  window.scrollTo({ top: 0, behavior: "smooth" });
  try {
    const info = await invoke("get_stream_url", {
      videoId: video.video_id,
      maxHeight: maxHeight || null,
      ...order2CodecArgs(),
    });
    player.src = info.stream_url;
    setPlayerMeta(video, info.quality ? " • الجودة: " + info.quality : "");
    populateQualitySelect(info.quality);
    await player.play().catch(() => {});
    setStatus("");
    if (commentsState.videoId !== video.video_id) loadComments(video.video_id);
    updateCommentComposer();
  } catch (e) {
    setStatus("تعذّر تشغيل الفيديو: " + e, true);
  }
}

function playLocal(d) {
  const video = { video_id: d.video_id, title: d.title, channel_name: d.channel_name };
  currentVideo = video;
  currentQuality = "";
  pendingSeek = null;
  playerSection.classList.remove("hidden");
  player.removeAttribute("src");
  player.load();
  $("player-title").textContent = d.title;
  setPlayerMeta({ video_id: d.video_id, channel_name: d.channel_name }, " • تنزيل محلي — يعمل من غير إنترنت");
  updatePlayerWatchLaterBtn();
  window.scrollTo({ top: 0, behavior: "smooth" });
  player.src = window.__TAURI__.core.convertFileSrc(d.file_path);
  populateQualitySelect(""); // local file: no streaming quality
  player.play().catch(() => {});
  setStatus("");
}

function closePlayer() {
  saveProgress();
  player.pause();
  player.removeAttribute("src");
  player.load();
  playerSection.classList.add("hidden");
  currentVideo = null;
  updateCommentComposer();
  renderVideos(currentVideos, currentRenderOpts); // refresh progress bars
}

$("player-close").addEventListener("click", closePlayer);

// ---- Downloads ----
// جودة التنزيل الخاصة بقناة الفيديو (من بيانات الاشتراكات)، أو قناة
// الصفحة الحالية — null تعني تلقائي.
function channelQualityFor(video) {
  const cid = video.channel_id || currentRenderOpts.channelId || "";
  const q = cid ? (getSubMeta(cid).quality || "") : "";
  return q ? Number(q) : null;
}

async function downloadVideo(video, trim) {
  const quality = channelQualityFor(video);
  setStatus(`جارٍ بدء تنزيل "${video.title}"...`);
  try {
    await invoke("start_download", {
      videoId: video.video_id,
      title: video.title,
      channelName: video.channel_name || "",
      channelId: video.channel_id || currentRenderOpts.channelId || null,
      thumbnailUrl: video.thumbnail_url || null,
      quality,
      trimStart: trim ? trim.start : null,
      trimEnd: trim ? trim.end : null,
      ...order2CodecArgs(),
    });
    setStatus(trim
      ? `بدأ تنزيل الجزء المقصوص من "${video.title}" — تابع التقدم من تبويب التنزيلات`
      : `بدأ تنزيل "${video.title}" — تابع التقدم من تبويب التنزيلات`);
  } catch (e) {
    setStatus("تعذّر بدء التنزيل: " + e, true);
  }
}

$("player-download").addEventListener("click", () => {
  if (currentVideo) downloadVideo(currentVideo);
});

function downloadStatusText(d) {
  if (d.status === "downloading") return `جارٍ التنزيل… ${Math.round((d.progress || 0) * 100)}%`;
  if (d.status === "done") return `مكتمل • ${fmtSize(d.size_bytes)}`;
  if (d.status === "missing") return "الملف غير موجود على الجهاز";
  if (d.status === "error") return "فشل: " + (d.error || "");
  return d.status;
}

// ---- التنزيلات مجمّعة حسب القناة (v5.1) ----
let downloadsCache = [];
let currentDlChannel = null; // { name, channelId } عند فتح نافذة قناة
const avatarCache = {}; // channel_id -> local avatar path (null = لا توجد صورة)
const avatarPending = {}; // channel_id -> true أثناء الجلب

// معرّف القناة لعنصر تنزيل: من السجل، أو بمطابقة الاسم مع الاشتراكات
// (لعناصر قديمة نُزّلت قبل حفظ channel_id).
function channelIdForDownload(d) {
  if (d.channel_id) return d.channel_id;
  const sub = subs.find((s) => s.title === d.channel_name);
  return sub ? sub.channel_id : null;
}

function firstLetter(name) {
  const t = (name || "?").trim();
  return t ? t.charAt(0) : "?";
}

// صورة القناة من الكاش المحلي، أو دائرة بالحرف الأول كبديل.
function avatarHtml(name, channelId) {
  if (channelId && Object.prototype.hasOwnProperty.call(avatarCache, channelId) && avatarCache[channelId]) {
    return `<img class="dl-avatar" data-av="${esc(channelId)}" src="${esc(window.__TAURI__.core.convertFileSrc(avatarCache[channelId]))}" alt="">`;
  }
  if (channelId) ensureAvatar(channelId);
  return `<span class="dl-avatar-fallback" data-av="${esc(channelId || "")}">${esc(firstLetter(name))}</span>`;
}

// جلب صورة القناة في الخلفية (Rust يرجّع الكاش من القرص أولاً من غير
// إنترنت) ثم استبدال بدائل الحرف الأول بها — من غير حجب القايمة.
function ensureAvatar(channelId) {
  if (!channelId || Object.prototype.hasOwnProperty.call(avatarCache, channelId) || avatarPending[channelId]) return;
  avatarPending[channelId] = true;
  invoke("channel_avatar", { channelId }).then((path) => {
    avatarCache[channelId] = path || null;
    if (!path) return;
    const src = window.__TAURI__.core.convertFileSrc(path);
    document.querySelectorAll(`[data-av="${CSS.escape(channelId)}"]`).forEach((el) => {
      if (el.tagName === "SPAN") {
        const img = document.createElement("img");
        img.className = "dl-avatar";
        img.dataset.av = channelId;
        img.src = src;
        img.alt = "";
        el.replaceWith(img);
      }
    });
  }).catch(() => {
    avatarCache[channelId] = null;
  }).finally(() => {
    delete avatarPending[channelId];
  });
}

async function renderDownloads() {
  const listEl = $("downloads-list");
  let items;
  try {
    items = await invoke("list_downloads");
  } catch (e) {
    listEl.innerHTML = '<div class="empty">تعذّر قراءة التنزيلات: ' + esc(e) + "</div>";
    return;
  }
  downloadsCache = items;
  updateDownloadsSizeLabels(items);
  // نافذة قناة مفتوحة: حدّث فيديوهاتها بدل قايمة المجموعات.
  if (currentDlChannel) {
    renderDlChannel(currentDlChannel, items);
    return;
  }
  if (!items.length) {
    listEl.innerHTML = '<div class="empty">لا توجد تنزيلات بعد — اضغط ⬇ تنزيل على أي فيديو</div>';
    return;
  }
  items = filterDownloadsBySearch(items);
  if (!items.length) {
    listEl.innerHTML = '<div class="empty">لا توجد تنزيلات مطابقة لبحثك</div>';
    return;
  }
  // تجميع حسب القناة (بترتيب أول ظهور). كل قناة صف واحد: الصورة +
  // الاسم + عدد الفيديوهات — من غير أي توسعة داخل الصف.
  const groups = [];
  const byName = new Map();
  items.forEach((d) => {
    const key = d.channel_name || "قناة غير معروفة";
    if (!byName.has(key)) {
      const g = { name: key, channelId: channelIdForDownload(d), items: [] };
      byName.set(key, g);
      groups.push(g);
    }
    byName.get(key).items.push(d);
  });
  listEl.innerHTML = groups.map((g) => {
    const size = g.items.reduce((s, d) => s + (d.size_bytes || 0), 0);
    return `
    <div class="dl-group" data-cid="${esc(g.channelId || "")}" data-name="${esc(g.name)}" title="عرض تنزيلات القناة">
      <button class="dl-group-avatar">${avatarHtml(g.name, g.channelId)}</button>
      <div class="dl-group-info">
        <div class="dl-group-name">${esc(g.name)}</div>
        <div class="dl-group-count">${g.items.length} ${g.items.length === 1 ? "فيديو" : "فيديوهات"}${size ? " • " + fmtSize(size) : ""}</div>
      </div>
    </div>`;
  }).join("");
  // الصف كله (الصورة + الاسم + العدد) يفتح نافذة القناة — mod.21 بند 17
  listEl.querySelectorAll(".dl-group").forEach((row) => {
    row.addEventListener("click", () => openDlChannel(row.dataset.name, row.dataset.cid || null));
  });
}

// نافذة تنزيلات قناة منفصلة (زر رجوع + اسم القناة عنواناً + فيديوهاتها).
function openDlChannel(name, channelId) {
  currentDlChannel = { name, channelId: channelId || null };
  $("downloads-panel").classList.add("hidden");
  $("dl-channel-panel").classList.remove("hidden");
  renderDlChannel(currentDlChannel, downloadsCache);
}

function closeDlChannel() {
  currentDlChannel = null;
  $("dl-channel-panel").classList.add("hidden");
  $("downloads-panel").classList.remove("hidden");
  renderDownloads();
}

function renderDlChannel(ch, items) {
  const list = filterDownloadsBySearch(
    items.filter((d) => (d.channel_name || "قناة غير معروفة") === ch.name));
  $("dl-channel-header").innerHTML = `
    <div class="dl-channel-head">
      ${avatarHtml(ch.name, ch.channelId)}
      <div>
        <div class="dl-channel-title">${esc(ch.name)}</div>
        <div class="dl-group-count">${list.length} ${list.length === 1 ? "فيديو" : "فيديوهات"}${list.reduce((s, d) => s + (d.size_bytes || 0), 0) ? " • " + fmtSize(list.reduce((s, d) => s + (d.size_bytes || 0), 0)) : ""}</div>
      </div>
    </div>`;
  const listEl = $("dl-channel-list");
  if (!list.length) {
    listEl.innerHTML = '<div class="empty">لا توجد تنزيلات لهذه القناة</div>';
    return;
  }
  listEl.innerHTML = list.map((d, i) => `
    <div class="dl-row">
      ${d.thumb_path ? `<img class="dl-thumb" src="${esc(window.__TAURI__.core.convertFileSrc(d.thumb_path))}" alt="">` : ""}
      <div class="dl-info">
        <div class="dl-title">${esc(d.title)}</div>
        <div class="dl-meta">${esc(downloadStatusText(d))}</div>
        ${d.status === "downloading" ? `<div class="dl-bar"><div style="width:${Math.round((d.progress || 0) * 100)}%"></div></div>` : ""}
        <div class="dl-path">${esc(d.file_path)}</div>
      </div>
      <div class="dl-actions">
        ${d.status === "done" ? `<button class="mini play-local" data-i="${i}">▶ تشغيل</button>` : ""}
        <button class="mini ghost del-dl" data-i="${i}">حذف</button>
      </div>
    </div>`).join("");
  listEl.querySelectorAll(".play-local").forEach((btn) => {
    btn.addEventListener("click", () => playLocal(list[Number(btn.dataset.i)]));
  });
  listEl.querySelectorAll(".del-dl").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const d = list[Number(btn.dataset.i)];
      try {
        await invoke("delete_download", { videoId: d.video_id });
        renderDownloads();
      } catch (e) {
        setStatus("تعذّر الحذف: " + e, true);
      }
    });
  });
}

$("dl-channel-back").addEventListener("click", closeDlChannel);

// ---- Watch Later ----
function saveWatchLater() {
  try { localStorage.setItem(WATCH_LATER_KEY, JSON.stringify(watchLater)); } catch (e) {}
  updateWlCount();
}

function updateWlCount() {
  $("wl-count").textContent = watchLater.length ? `(${watchLater.length})` : "";
}

function isWatchLater(id) {
  return watchLater.some((w) => w.video_id === id);
}

function toggleWatchLater(video) {
  if (isWatchLater(video.video_id)) {
    watchLater = watchLater.filter((w) => w.video_id !== video.video_id);
    setStatus("تمت الإزالة من شاهد لاحقاً");
  } else {
    watchLater.unshift({
      video_id: video.video_id,
      title: video.title,
      channel_name: video.channel_name,
      channel_id: video.channel_id || null,
      duration_seconds: video.duration_seconds ?? null,
      view_count: video.view_count || null,
      thumbnail_url: video.thumbnail_url || null,
      published: video.published || null,
    });
    setStatus("تمت الإضافة إلى شاهد لاحقاً");
  }
  saveWatchLater();
  updatePlayerWatchLaterBtn();
  renderVideos(currentVideos, currentRenderOpts);
  if (currentTab === "watchlater") renderWatchLater();
}

function updatePlayerWatchLaterBtn() {
  const btn = $("player-watchlater");
  btn.textContent = currentVideo && isWatchLater(currentVideo.video_id)
    ? "✓ في شاهد لاحقاً"
    : "⏰ شاهد لاحقاً";
}

$("player-watchlater").addEventListener("click", () => {
  if (currentVideo) toggleWatchLater(currentVideo);
});

function renderWatchLater() {
  renderVideos(watchLater, { watchLaterTab: true });
  setStatus(watchLater.length ? `شاهد لاحقاً — ${watchLater.length} فيديو` : "قايمة شاهد لاحقاً فاضية — اضغط ⏰ على أي فيديو");
}

// ---- Comments (v3) ----
function commentHtml(c, isReply) {
  return `<div class="comment${isReply ? " reply" : ""}">
    ${c.avatar_url ? `<img class="c-avatar" src="${esc(c.avatar_url)}" alt="">` : ""}
    <div class="c-body">
      <div class="c-head"><span class="c-author">${esc(c.author_name)}</span>${c.published ? `<span class="c-time">${esc(c.published)}</span>` : ""}</div>
      <div class="c-text">${esc(c.text)}</div>
      <div class="c-foot">
        <span>👍 ${c.like_count}</span>
        ${c.reply_count > 0 ? `<button class="mini ghost c-replies" data-id="${esc(c.comment_id)}">عرض الردود (${c.reply_count})</button>` : ""}
      </div>
      <div class="c-replies-list" data-id="${esc(c.comment_id)}"></div>
    </div>
  </div>`;
}

function bindReplyButtons(root) {
  root.querySelectorAll(".c-replies").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const id = btn.dataset.id;
      const listEl = root.querySelector(`.c-replies-list[data-id="${CSS.escape(id)}"]`);
      if (!listEl) return;
      if (listEl.dataset.loaded) {
        listEl.classList.toggle("hidden");
        btn.textContent = listEl.classList.contains("hidden") ? btn.dataset.label : "إخفاء الردود";
        return;
      }
      const c = commentsById[id];
      if (!c || !c.reply_continuation) return;
      btn.dataset.label = btn.textContent;
      btn.textContent = "جارٍ التحميل...";
      try {
        const page = await invoke("get_comments_more", { continuation: c.reply_continuation });
        page.comments.forEach((r) => { commentsById[r.comment_id] = r; });
        listEl.innerHTML = page.comments.map((r) => commentHtml(r, true)).join("");
        listEl.dataset.loaded = "1";
        btn.textContent = "إخفاء الردود";
      } catch (e) {
        btn.textContent = "تعذّر تحميل الردود";
      }
    });
  });
}

function renderComments(list, append) {
  const el = $("comments-list");
  if (!append) el.innerHTML = "";
  if (!list.length && !append) {
    el.innerHTML = '<div class="empty">لا توجد تعليقات</div>';
    return;
  }
  list.forEach((c) => { commentsById[c.comment_id] = c; });
  el.insertAdjacentHTML("beforeend", list.map((c) => commentHtml(c, false)).join(""));
  bindReplyButtons(el);
}

async function loadComments(videoId) {
  commentsState = { videoId, next: null, loading: true };
  $("comments-list").innerHTML = '<div class="empty">جارٍ تحميل التعليقات...</div>';
  $("comments-count").textContent = "";
  $("comments-more").classList.add("hidden");
  try {
    const page = await invoke("get_comments", { videoId });
    renderComments(page.comments, false);
    commentsState.next = page.next_continuation || null;
    $("comments-count").textContent = page.total_count ? `(${page.total_count})` : "";
    $("comments-more").classList.toggle("hidden", !commentsState.next);
  } catch (e) {
    $("comments-list").innerHTML = '<div class="empty">تعذّر تحميل التعليقات: ' + esc(e) + "</div>";
  } finally {
    commentsState.loading = false;
  }
}

$("comments-more").addEventListener("click", async () => {
  if (!commentsState.next) return;
  const btn = $("comments-more");
  btn.textContent = "جارٍ التحميل...";
  try {
    const page = await invoke("get_comments_more", { continuation: commentsState.next });
    renderComments(page.comments, true);
    commentsState.next = page.next_continuation || null;
    btn.classList.toggle("hidden", !commentsState.next);
    btn.textContent = "المزيد من التعليقات";
  } catch (e) {
    btn.textContent = "تعذّر التحميل — حاول مرة أخرى";
  }
});

// ---- Post a comment (v4, signed in) ----
$("comment-post").addEventListener("click", async () => {
  if (!currentVideo) return;
  const text = $("comment-input").value.trim();
  if (!text) return;
  const btn = $("comment-post");
  btn.textContent = "جارٍ النشر...";
  btn.disabled = true;
  try {
    await invoke("post_comment", { videoId: currentVideo.video_id, text });
    $("comment-input").value = "";
    setStatus("تم نشر التعليق ✓");
    loadComments(currentVideo.video_id);
  } catch (e) {
    setStatus("تعذّر نشر التعليق: " + e, true);
  } finally {
    btn.textContent = "نشر التعليق";
    btn.disabled = false;
  }
});

// ---- Channel pages (v3) ----
async function openChannel(channelId) {
  if (["search", "subs", "watchlater", "downloads", "home"].includes(currentTab)) lastTab = currentTab;
  setStatus("جارٍ فتح صفحة القناة...");
  showView("channel");
  $("channel-header").innerHTML = '<div class="empty">جارٍ التحميل...</div>';
  $("channel-playlists").innerHTML = "";
  try {
    const page = await invoke("get_channel_page", { channelId });
    $("channel-header").innerHTML = `
      <div class="ch-head">
        ${page.avatar_url ? `<img class="ch-avatar" src="${esc(page.avatar_url)}" alt="">` : ""}
        <div class="ch-info">
          <div class="ch-title">${esc(page.title)}</div>
          <div class="ch-meta">${esc(page.handle || "")}${page.subscriber_count ? " • " + esc(page.subscriber_count) : ""}${page.video_count_text ? " • " + esc(page.video_count_text) : ""}</div>
          ${page.description ? `<div class="ch-desc">${esc(page.description)}</div>` : ""}
        </div>
      </div>`;
    const pl = $("channel-playlists");
    if (page.playlists.length) {
      pl.innerHTML = `<h3>قوائم التشغيل</h3><div class="pl-grid">` + page.playlists.map((p, i) => `
        <div class="pl-card" data-i="${i}">
          ${p.thumbnail_url ? `<img src="${esc(p.thumbnail_url)}" alt="">` : ""}
          <div class="pl-title">${esc(p.title)}</div>
          ${p.subtitle ? `<div class="pl-sub">${esc(p.subtitle)}</div>` : ""}
        </div>`).join("") + `</div>`;
      pl.querySelectorAll(".pl-card").forEach((card) => {
        card.addEventListener("click", () => openPlaylist(page.playlists[Number(card.dataset.i)]));
      });
    } else {
      pl.innerHTML = "";
    }
    renderVideos(page.videos, { channelId: page.channel_id });
    setStatus(`${page.title} — ${page.videos.length} فيديو`);
  } catch (e) {
    $("channel-header").innerHTML = '<div class="empty">تعذّر فتح القناة: ' + esc(e) + "</div>";
    setStatus("", false);
  }
}

async function openChannelByName(name) {
  setStatus("جارٍ فتح صفحة القناة...");
  try {
    const ch = await invoke("resolve_channel", { input: name });
    openChannel(ch.channel_id);
  } catch (e) {
    setStatus("تعذّر فتح القناة: " + e, true);
  }
}

$("channel-back").addEventListener("click", () => showView(lastTab));

// ---- Playlists (v3) ----
let currentPlaylist = null;
async function openPlaylist(p) {
  currentPlaylist = { playlist_id: p.playlist_id, title: p.title, channel_name: p.channel_name || "" };
  syncPlaylistFollowUI();
  if (["search", "subs", "watchlater", "downloads", "home"].includes(currentTab)) lastTab = currentTab;
  setStatus("جارٍ فتح قائمة التشغيل...");
  showView("playlist");
  playlistQueue = [];
  playlistIndex = -1;
  playlistTitle = p.title;
  updateQueueBar();
  $("playlist-header").innerHTML = `<div class="pl-view-title">${esc(p.title)}</div>`;
  $("playlist-list").innerHTML = '<div class="empty">جارٍ التحميل...</div>';
  try {
    const page = await invoke("get_playlist_videos", { playlistId: p.playlist_id });
    playlistQueue = page.videos;
    playlistTitle = page.title || p.title;
    if (currentPlaylist) {
      currentPlaylist.title = playlistTitle;
      currentPlaylist.channel_name = page.channel_name || currentPlaylist.channel_name;
    }
    syncPlaylistFollowUI();
    $("playlist-header").innerHTML = `
      <div class="pl-view-title">${esc(playlistTitle)}</div>
      <div class="pl-view-meta">${page.channel_name ? esc(page.channel_name) + " • " : ""}${page.videos.length} فيديو</div>
      ${page.description ? `<div class="ch-desc">${esc(page.description)}</div>` : ""}`;
    renderPlaylistList();
    setStatus(`${playlistTitle} — ${page.videos.length} فيديو`);
  } catch (e) {
    $("playlist-list").innerHTML = '<div class="empty">تعذّر فتح قائمة التشغيل: ' + esc(e) + "</div>";
  }
}

function renderPlaylistList() {
  const el = $("playlist-list");
  el.innerHTML = playlistQueue.map((v, i) => `
    <div class="pl-row${i === playlistIndex ? " playing" : ""}" data-i="${i}">
      <span class="pl-num">${i + 1}</span>
      ${v.thumbnail_url ? `<img src="${esc(v.thumbnail_url)}" alt="">` : ""}
      <div class="pl-row-info">
        <div class="pl-row-title">${esc(v.title)}</div>
        <div class="pl-row-meta">${esc(v.channel_name)}${v.duration_seconds != null ? " • " + fmtDuration(v.duration_seconds) : ""}</div>
      </div>
    </div>`).join("");
  el.querySelectorAll(".pl-row").forEach((row) => {
    row.addEventListener("click", () => playFromPlaylist(Number(row.dataset.i)));
  });
}

function playFromPlaylist(i) {
  playlistIndex = i;
  updateQueueBar();
  renderPlaylistList();
  play(playlistQueue[i]);
}

function playNextInQueue() {
  if (playlistIndex >= 0 && playlistIndex + 1 < playlistQueue.length) {
    playFromPlaylist(playlistIndex + 1);
  }
}

function updateQueueBar() {
  const bar = $("queue-bar");
  if (playlistIndex < 0 || !playlistQueue.length) {
    bar.classList.add("hidden");
    return;
  }
  bar.classList.remove("hidden");
  $("queue-info").textContent = `قائمة التشغيل: ${playlistTitle} — فيديو ${playlistIndex + 1} من ${playlistQueue.length}`;
}

$("playlist-playall").addEventListener("click", () => {
  if (playlistQueue.length) playFromPlaylist(0);
});
$("queue-next").addEventListener("click", () => playNextInQueue());
$("playlist-back").addEventListener("click", () => showView(lastTab));

// ---- Search (v1) ----
let lastSearchList = [];
let lastSearchQuery = "";
function applyDurationFilter(list) {
  const mode = $("search-duration") ? $("search-duration").value : "all";
  if (mode === "all") return list;
  return list.filter((v) => {
    const d = v.duration_seconds;
    if (d == null) return false;
    if (mode === "short") return d < 240;
    if (mode === "medium") return d >= 240 && d <= 1200;
    return d > 1200;
  });
}
async function doSearch() {
  const q = $("search-input").value.trim();
  if (!q) return;
  if (currentTab !== "search") showView("search");
  setStatus("جارٍ البحث...");
  resultsEl.innerHTML = "";
  try {
    lastSearchList = await invoke("search_youtube", { query: q });
    lastSearchQuery = q;
    const list = applyDurationFilter(lastSearchList);
    renderVideos(list);
    setStatus(`نتائج البحث عن "${q}" — ${list.length} فيديو`);
  } catch (e) {
    setStatus("تعذّر البحث: " + e, true);
  }
}

$("search-btn").addEventListener("click", doSearch);
$("search-input").addEventListener("keydown", (e) => {
  if (e.key === "Enter") doSearch();
});

// ---- Subscriptions (v5: فيد موحّد) ----
function saveSubs() {
  localStorage.setItem(SUBS_KEY, JSON.stringify(subs));
}

function saveSubsMetaAll() {
  try { localStorage.setItem(SUBS_META_KEY, JSON.stringify(subsMeta)); } catch (e) {}
}
function saveSubsGroups() {
  try { localStorage.setItem(SUBS_GROUPS_KEY, JSON.stringify(subsGroups)); } catch (e) {}
}
function saveWatched() {
  try { localStorage.setItem(WATCHED_KEY, JSON.stringify(watchedMap)); } catch (e) {}
}
function saveSubsLastSeen() {
  try { localStorage.setItem(SUBS_LASTSEEN_KEY, JSON.stringify(subsLastSeen)); } catch (e) {}
}
function saveSubsSettings() {
  try { localStorage.setItem(SUBS_SETTINGS_KEY, JSON.stringify(subsSettings)); } catch (e) {}
}

// بيانات قناة واحدة (تثبيت / إيقاف مؤقت / جودة / مجموعة) مع قيم افتراضية.
function getSubMeta(id) {
  const m = subsMeta[id] || {};
  return {
    pinned: !!m.pinned,
    snoozedUntil: m.snoozedUntil || null,
    quality: m.quality || "",
    group: m.group || null,
    autoDownload: !!m.autoDownload,
  };
}
function saveSubMeta(id, patch) {
  subsMeta[id] = { ...getSubMeta(id), ...patch };
  saveSubsMetaAll();
}

// مقروء = في litube_watched_v1 أو تقدّم مشاهدة >= 90%
function isWatched(id) {
  if (watchedMap[id]) return true;
  const p = progress[id];
  return !!(p && p.frac >= 0.9);
}

function isSnoozed(id, now) {
  const until = getSubMeta(id).snoozedUntil;
  return !!(until && until > (now || Date.now()));
}

function fmtDay(ts) {
  const d = new Date(ts);
  return `${String(d.getDate()).padStart(2, "0")}/${String(d.getMonth() + 1).padStart(2, "0")}/${d.getFullYear()}`;
}

// عدد الفيديوهات الجديدة في قناة: عناصر مخزّنة أحدث من آخر مشاهدة.
// مخفي لو القناة لم تُحمّل بعد (لا عناصر مخزّنة ولا آخر مشاهدة).
function channelNewCount(channelId) {
  const items = feedCache[channelId];
  const seen = subsLastSeen[channelId];
  if (!items || !items.length || !seen) return 0;
  let n = 0;
  for (const v of items) {
    if (v.published && Date.parse(v.published) > seen) n++;
  }
  return n;
}

// حالة الفيد — تُبنى عند تحميل الفيد وتُصفّى عند كل تغيير في الفلاتر.
let feedCache = {};        // channelId -> [VideoItem]
let subsFeedItems = [];    // كل فيديوهات الفيد المدمجة
let currentFeedVisible = []; // المعروضة حالياً بعد الفلاتر
let feedSelectMode = false;
let feedSelected = new Set();

function renderChannels() {
  const list = $("channel-list");
  renderGroupFilters();
  if (!subs.length) {
    list.innerHTML = '<div class="empty">لا توجد قنوات بعد — أضف قناة من الأعلى</div>';
    return;
  }
  const now = Date.now();
  // المثبّتة أولاً، والباقي بنفس الترتيب (الفرز مستقر).
  const ordered = subs.map((c, i) => ({ c, i })).sort((a, b) => {
    const pa = getSubMeta(a.c.channel_id).pinned ? 0 : 1;
    const pb = getSubMeta(b.c.channel_id).pinned ? 0 : 1;
    return pa - pb;
  });
  const qOpts = (q) => ["", "144", "240", "360", "480", "720", "1080", "2160"].map((x) =>
    `<option value="${x}"${q === x ? " selected" : ""}>${x === "" ? "تلقائي" : x + "p"}</option>`).join("");
  list.innerHTML = ordered.map(({ c, i }) => {
    const m = getSubMeta(c.channel_id);
    const snoozed = m.snoozedUntil && m.snoozedUntil > now;
    const newCount = channelNewCount(c.channel_id);
    const gOpts = `<option value="">بلا مجموعة</option>` + subsGroups.map((g) =>
      `<option value="${esc(g)}"${m.group === g ? " selected" : ""}>${esc(g)}</option>`).join("");
    return `
    <div class="channel-chip${m.pinned ? " pinned" : ""}${snoozed ? " snoozed" : ""}" data-i="${i}">
      <div class="chip-top">
        <span class="chip-title">${esc(c.title)}</span>
        ${newCount > 0 ? `<span class="chip-badge">• ${newCount} جديد</span>` : ""}
        <button class="mini chip-btn pin-btn" title="${m.pinned ? "إلغاء التثبيت" : "تثبيت"}">📌</button>
        <button class="mini chip-btn snooze-btn" title="إيقاف مؤقت">🕐</button>
        <button class="rm" title="إزالة">✕</button>
      </div>
      <div class="chip-controls">
        <select class="q-sel" title="جودة التنزيل">${qOpts(m.quality)}</select>
        <select class="g-sel" title="المجموعة">${gOpts}</select>
        <button class="mini chip-dl-btn" title="تنزيل فيديوهات القناة غير المقروءة">⬇ تنزيل القناة</button>
        <label class="chk" title="تنزيل تلقائي عند الفتح/التحديث (يحتاج تفعيله من الإعدادات)"><input type="checkbox" class="auto-dl-chk"${m.autoDownload ? " checked" : ""}> تنزيل تلقائي</label>
      </div>
      ${snoozed ? `<div class="chip-snooze">متوقفة حتى ${fmtDay(m.snoozedUntil)} <button class="mini unsnooze-btn">إنهاء</button></div>` : ""}
    </div>`;
  }).join("");
  list.querySelectorAll(".channel-chip").forEach((chip) => {
    chip.addEventListener("click", (e) => {
      // الضغط على أي زر أو قائمة داخل الشريحة لا يفتح القناة
      if (e.target.closest("button,select,input")) return;
      openChannel(subs[Number(chip.dataset.i)].channel_id);
    });
  });
  list.querySelectorAll(".pin-btn").forEach((btn) => {
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      const c = subs[Number(btn.closest(".channel-chip").dataset.i)];
      saveSubMeta(c.channel_id, { pinned: !getSubMeta(c.channel_id).pinned });
      renderChannels();
    });
  });
  list.querySelectorAll(".snooze-btn").forEach((btn) => {
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      const c = subs[Number(btn.closest(".channel-chip").dataset.i)];
      snoozeChannel(c.channel_id);
    });
  });
  list.querySelectorAll(".unsnooze-btn").forEach((btn) => {
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      const c = subs[Number(btn.closest(".channel-chip").dataset.i)];
      saveSubMeta(c.channel_id, { snoozedUntil: null });
      renderChannels();
      if (currentTab === "subs") loadSubsFeed();
    });
  });
  list.querySelectorAll(".rm").forEach((btn) => {
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      const c = subs[Number(btn.closest(".channel-chip").dataset.i)];
      subs.splice(subs.indexOf(c), 1);
      delete subsMeta[c.channel_id];
      delete subsLastSeen[c.channel_id];
      delete feedCache[c.channel_id];
      saveSubs();
      saveSubsMetaAll();
      saveSubsLastSeen();
      renderChannels();
      if (currentTab === "subs") loadSubsFeed();
    });
  });
  list.querySelectorAll(".chip-dl-btn").forEach((btn) => {
    btn.addEventListener("click", async (e) => {
      e.stopPropagation();
      const c = subs[Number(btn.closest(".channel-chip").dataset.i)];
      await downloadChannelVideos(c, false);
    });
  });
  list.querySelectorAll(".auto-dl-chk").forEach((chk) => {
    chk.addEventListener("click", (e) => e.stopPropagation());
    chk.addEventListener("change", () => {
      const c = subs[Number(chk.closest(".channel-chip").dataset.i)];
      saveSubMeta(c.channel_id, { autoDownload: chk.checked });
      setStatus(chk.checked
        ? `التنزيل التلقائي مفعّل لقناة ${c.title} (فعّله أيضاً من الإعدادات ← الاشتراكات)`
        : `أُلغي التنزيل التلقائي لقناة ${c.title}`);
    });
  });
  list.querySelectorAll(".q-sel").forEach((sel) => {
    sel.addEventListener("change", () => {
      const c = subs[Number(sel.closest(".channel-chip").dataset.i)];
      saveSubMeta(c.channel_id, { quality: sel.value });
      setStatus(`جودة تنزيل قناة ${c.title}: ${sel.value ? sel.value + "p" : "تلقائي"}`);
    });
  });
  list.querySelectorAll(".g-sel").forEach((sel) => {
    sel.addEventListener("change", () => {
      const c = subs[Number(sel.closest(".channel-chip").dataset.i)];
      saveSubMeta(c.channel_id, { group: sel.value || null });
      renderGroupFilters();
      if (currentTab === "subs") loadSubsFeed();
    });
  });
}

function snoozeChannel(channelId) {
  const input = prompt("عدد الأيام (7 أو 30):", "7");
  if (input == null) return;
  const days = Number(String(input).trim());
  if (days !== 7 && days !== 30) {
    setStatus("اختر 7 أو 30 يوماً فقط", true);
    return;
  }
  saveSubMeta(channelId, { snoozedUntil: Date.now() + days * 86400000 });
  renderChannels();
  if (currentTab === "subs") loadSubsFeed();
  setStatus(`تم إيقاف القناة مؤقتاً لمدة ${days} يوم`);
}

// ---- مجموعات القنوات ----
function renderGroupFilters() {
  const el = $("subs-group-filters");
  if (!el) return;
  const now = Date.now();
  // عدد القنوات النشطة (غير المتوقفة) في كل مجموعة
  const countFor = (g) => subs.filter((c) => {
    if (isSnoozed(c.channel_id, now)) return false;
    return g === "all" ? true : getSubMeta(c.channel_id).group === g;
  }).length;
  el.innerHTML = `<button class="chip${subsSettings.activeGroup === "all" ? " active" : ""}" data-g="all">الكل (${countFor("all")})</button>` +
    subsGroups.map((g) => `<button class="chip${subsSettings.activeGroup === g ? " active" : ""}" data-g="${esc(g)}">${esc(g)} (${countFor(g)})</button>`).join("");
  el.querySelectorAll("button").forEach((b) => {
    b.addEventListener("click", () => {
      subsSettings.activeGroup = b.dataset.g;
      saveSubsSettings();
      renderGroupFilters();
      if (currentTab === "subs") loadSubsFeed();
    });
  });
}

function renderGroupsList() {
  const el = $("subs-group-list");
  if (!el) return;
  el.innerHTML = subsGroups.length
    ? subsGroups.map((g) => `<span class="group-item">${esc(g)} <button class="rm" data-g="${esc(g)}" title="حذف المجموعة">✕</button></span>`).join("")
    : '<span class="muted">لا توجد مجموعات بعد</span>';
  el.querySelectorAll(".rm").forEach((btn) => {
    btn.addEventListener("click", () => {
      const g = btn.dataset.g;
      subsGroups = subsGroups.filter((x) => x !== g);
      saveSubsGroups();
      Object.keys(subsMeta).forEach((id) => {
        if (subsMeta[id].group === g) subsMeta[id].group = null;
      });
      saveSubsMetaAll();
      if (subsSettings.activeGroup === g) {
        subsSettings.activeGroup = "all";
        saveSubsSettings();
      }
      renderGroupsList();
      renderGroupFilters();
      renderChannels();
      if (currentTab === "subs") loadSubsFeed();
      setStatus(`تم حذف مجموعة "${g}"`);
    });
  });
}

function addGroup(name) {
  const g = (name || "").trim();
  if (!g) return;
  if (subsGroups.includes(g)) {
    setStatus("هذه المجموعة موجودة بالفعل", true);
    return;
  }
  subsGroups.push(g);
  saveSubsGroups();
  renderGroupsList();
  renderGroupFilters();
  renderChannels();
  setStatus(`تمت إضافة مجموعة "${g}"`);
}

// ---- الفيد الموحّد ----
function windowDaysValue() {
  const w = subsSettings.windowDays;
  if (w === "all") return null;
  if (w === "custom") return subsSettings.customDays;
  return Number(w);
}

async function loadSubsFeed(opts) {
  const background = !!(opts && opts.background);
  if (!subs.length) {
    subsFeedItems = [];
    if (!background) { applyFeedFilters(); setStatus("لا توجد قنوات بعد — أضف قناة من الأعلى"); }
    return;
  }
  const now = Date.now();
  const channels = subs.filter((c) => {
    if (isSnoozed(c.channel_id, now)) return false; // المتوقفة خارج الفيد
    if (subsSettings.activeGroup !== "all" &&
        getSubMeta(c.channel_id).group !== subsSettings.activeGroup) return false;
    return true;
  });
  if (!channels.length) {
    subsFeedItems = [];
    if (!background) {
      applyFeedFilters();
      setStatus(subsSettings.activeGroup !== "all"
        ? "لا توجد قنوات في هذه المجموعة"
        : "كل القنوات متوقفة مؤقتاً");
    }
    return;
  }
  if (!background) setStatus("جارٍ تحميل فيد الاشتراكات...");
  const results = await Promise.allSettled(
    channels.map((c) => invoke("get_channel_videos", { channelId: c.channel_id }))
  );
  if (!background && currentTab !== "subs") return; // المستخدم غادر التبويب أثناء التحميل
  const failed = [];
  subsFeedItems = [];
  results.forEach((r, i) => {
    const ch = channels[i];
    if (r.status === "fulfilled" && Array.isArray(r.value)) {
      const items = r.value.map((v) => ({ ...v, channel_id: ch.channel_id }));
      feedCache[ch.channel_id] = items;
      subsFeedItems.push(...items);
    } else {
      failed.push(ch.title);
    }
  });
  // حساب شارات "جديد" أولاً (من آخر مشاهدة القديمة)، ثم تحديث آخر مشاهدة
  let totalNew = 0;
  channels.forEach((c) => { totalNew += channelNewCount(c.channel_id); });
  channels.forEach((c) => { subsLastSeen[c.channel_id] = now; });
  saveSubsLastSeen();
  renderChannels();
  if (!background || currentTab === "subs") applyFeedFilters();
  let msg = `فيد الاشتراكات — ${subsFeedItems.length} فيديو`;
  if (totalNew > 0) msg += ` • ${totalNew} جديد`;
  if (failed.length) msg += ` • تعذّر تحميل: ${failed.join("، ")}`;
  if (!background) setStatus(msg);
  maybeAutoDownloadChannels();
}

function applyFeedFilters() {
  let list = subsFeedItems.slice();
  // فلتر الفترة
  const days = windowDaysValue();
  if (days) {
    const cutoff = Date.now() - days * 86400000;
    list = list.filter((v) => !v.published || Date.parse(v.published) >= cutoff);
  }
  // بحث داخل الفيد (العنوان + اسم القناة)
  const q = ($("subs-search").value || "").trim().toLowerCase();
  if (q) {
    list = list.filter((v) =>
      (v.title || "").toLowerCase().includes(q) ||
      (v.channel_name || "").toLowerCase().includes(q));
  }
  const total = list.length;
  const unwatched = list.filter((v) => !isWatched(v.video_id));
  if (subsSettings.hideWatched) list = unwatched;
  // الترتيب
  list.sort((a, b) => {
    const ta = a.published ? Date.parse(a.published) : 0;
    const tb = b.published ? Date.parse(b.published) : 0;
    return subsSettings.oldestFirst ? ta - tb : tb - ta;
  });
  currentFeedVisible = list;
  renderVideos(list, {
    subsFeed: true,
    selectMode: feedSelectMode,
    selected: feedSelected,
    onToggleSelect: toggleFeedSelect,
  });
  $("subs-unwatched-count").textContent =
    `${unwatched.length} فيديو غير مقروء من أصل ${total}`;
  updateSelectionBar();
}

function updateSelectionBar() {
  $("subs-selection-bar").classList.toggle("hidden", !feedSelectMode);
  $("subs-sel-count").textContent = `تم تحديد ${feedSelected.size} فيديو`;
  $("subs-select-toggle").textContent = feedSelectMode ? "إنهاء التحديد" : "تحديد";
}

function toggleFeedSelect(id, checked) {
  if (checked) feedSelected.add(id);
  else feedSelected.delete(id);
  updateSelectionBar();
}

function markVideosWatched(videos) {
  let n = 0;
  videos.forEach((v) => {
    if (!watchedMap[v.video_id]) { watchedMap[v.video_id] = true; n++; }
  });
  if (n) saveWatched();
  return n;
}

function syncSubsSettingsUI() {
  $("subs-hide-watched").checked = subsSettings.hideWatched;
  $("subs-set-hide-watched").checked = subsSettings.hideWatched;
  $("subs-set-oldest-first").checked = subsSettings.oldestFirst;
  $("subs-oldest-first").classList.toggle("active", subsSettings.oldestFirst);
  document.querySelectorAll("#subs-window .win-chip").forEach((b) => {
    b.classList.toggle("active", b.dataset.days === subsSettings.windowDays);
  });
  $("subs-custom-days").value = subsSettings.customDays;
  $("subs-custom-wrap").classList.toggle("hidden", subsSettings.windowDays !== "custom");
}

function setHideWatched(v) {
  subsSettings.hideWatched = v;
  saveSubsSettings();
  syncSubsSettingsUI();
  applyFeedFilters();
}

function setOldestFirst(v) {
  subsSettings.oldestFirst = v;
  saveSubsSettings();
  syncSubsSettingsUI();
  applyFeedFilters();
}

async function loadChannel(ch) {
  openChannel(ch.channel_id);
}

$("channel-add-btn").addEventListener("click", async () => {
  const input = $("channel-input").value.trim();
  if (!input) return;
  setStatus("جارٍ إضافة القناة...");
  try {
    const ch = await invoke("resolve_channel", { input });
    if (subs.some((s) => s.channel_id === ch.channel_id)) {
      setStatus("هذه القناة موجودة بالفعل");
      return;
    }
    subs.push(ch);
    saveSubs();
    renderChannels();
    $("channel-input").value = "";
    setStatus(`تمت إضافة قناة ${ch.title}`);
    loadChannel(ch);
  } catch (e) {
    setStatus("تعذّر إضافة القناة: " + e, true);
  }
});
$("channel-input").addEventListener("keydown", (e) => {
  if (e.key === "Enter") $("channel-add-btn").click();
});

// ---- ربط عناصر تحكم الفيد ----
$("subs-search").addEventListener("input", () => applyFeedFilters());
$("subs-refresh").addEventListener("click", () => loadSubsFeed());
document.querySelectorAll("#subs-window .win-chip").forEach((b) => {
  b.addEventListener("click", () => {
    subsSettings.windowDays = b.dataset.days;
    saveSubsSettings();
    syncSubsSettingsUI();
    applyFeedFilters();
  });
});
$("subs-custom-apply").addEventListener("click", () => {
  const n = Math.min(90, Math.max(1, Number($("subs-custom-days").value) || 14));
  subsSettings.windowDays = "custom";
  subsSettings.customDays = n;
  saveSubsSettings();
  syncSubsSettingsUI();
  applyFeedFilters();
});
$("subs-hide-watched").addEventListener("change", (e) => setHideWatched(e.target.checked));
$("subs-set-hide-watched").addEventListener("change", (e) => setHideWatched(e.target.checked));
$("subs-oldest-first").addEventListener("click", () => setOldestFirst(!subsSettings.oldestFirst));
$("subs-set-oldest-first").addEventListener("change", (e) => setOldestFirst(e.target.checked));
$("subs-mark-all").addEventListener("click", () => {
  const n = markVideosWatched(currentFeedVisible);
  setStatus(n ? `تم تحديد ${n} فيديو كمقروء` : "كل الفيديوهات المعروضة مقروءة بالفعل");
  applyFeedFilters();
});
$("subs-select-toggle").addEventListener("click", () => {
  feedSelectMode = !feedSelectMode;
  if (!feedSelectMode) feedSelected.clear();
  applyFeedFilters();
});
$("subs-sel-cancel").addEventListener("click", () => {
  feedSelectMode = false;
  feedSelected.clear();
  applyFeedFilters();
});
$("subs-mark-selected").addEventListener("click", () => {
  const videos = subsFeedItems.filter((v) => feedSelected.has(v.video_id));
  const n = markVideosWatched(videos);
  feedSelected.clear();
  setStatus(n ? `تم تحديد ${n} فيديو كمقروء` : "لا توجد فيديوهات محددة");
  applyFeedFilters();
});
$("subs-mark-range").addEventListener("click", () => {
  const from = $("subs-from").value;
  const to = $("subs-to").value;
  if (!from || !to) { setStatus("اختر تاريخ البداية والنهاية أولاً", true); return; }
  if (from > to) { setStatus("تاريخ البداية بعد تاريخ النهاية", true); return; }
  const inRange = subsFeedItems.filter((v) => {
    if (!v.published) return false; // بلا تاريخ نشر لا يُحدَّد بالفترة
    const d = v.published.slice(0, 10);
    return d >= from && d <= to;
  });
  const n = markVideosWatched(inRange);
  setStatus(n ? `تم تحديد ${n} فيديو كمقروء (من ${from} إلى ${to})` : "لا توجد فيديوهات في هذه الفترة");
  applyFeedFilters();
});
$("subs-play-all").addEventListener("click", () => {
  const items = currentFeedVisible.filter((v) => !isWatched(v.video_id)).slice(0, 50);
  if (!items.length) { setStatus("لا توجد فيديوهات غير مقروءة لتشغيلها"); return; }
  playlistQueue = items;
  playlistTitle = "تشغيل كل غير المقروء";
  playFromPlaylist(0);
});
$("subs-download-all").addEventListener("click", async () => {
  const items = currentFeedVisible.filter((v) => !isWatched(v.video_id)).slice(0, 50);
  if (!items.length) { setStatus("لا توجد فيديوهات غير مقروءة لتنزيلها"); return; }
  setStatus(`جارٍ بدء تنزيل ${items.length} فيديو...`);
  const results = await Promise.allSettled(items.map((v) => invoke("start_download", {
    videoId: v.video_id,
    title: v.title,
    channelName: v.channel_name || "",
    channelId: v.channel_id || null,
    thumbnailUrl: v.thumbnail_url || null,
    quality: channelQualityFor(v),
    trimStart: null,
    trimEnd: null,
    ...order2CodecArgs(),
  })));
  const ok = results.filter((r) => r.status === "fulfilled").length;
  setStatus(`بدأ تنزيل ${ok} من ${items.length} فيديو — تابع التقدم من تبويب التنزيلات`);
});
$("subs-group-add").addEventListener("click", () => {
  addGroup($("subs-group-input").value);
  $("subs-group-input").value = "";
});
$("subs-group-input").addEventListener("keydown", (e) => {
  if (e.key === "Enter") $("subs-group-add").click();
});

// ---- v6: Windows port of mod.20 + mod.21/17 + phase-2 ----
const SETTINGS_KEY = "litube_settings_v6";
const HIDDEN_KEY = "litube_hidden_v1";
const BLOCKER_KEY = "litube_blocker_v1";
const FOLLOWED_PL_KEY = "litube_followed_playlists_v1";
const AUTO_BACKUPS_KEY = "litube_auto_backups_v1";
const AUTODL_SEEN_KEY = "litube_autodl_seen_v1";
function loadJSON(key, fallback) {
  try { const v = JSON.parse(localStorage.getItem(key) || "null"); return v == null ? fallback : v; }
  catch (e) { return fallback; }
}
function saveJSON(key, v) { try { localStorage.setItem(key, JSON.stringify(v)); } catch (e) {} }
let appSettings = {
  language: "ar", theme: "dark", design: "current", speed: 1,
  refreshOnOpen: true, periodicRefresh: false, refreshHours: 4,
  autoDownload: false, scheduledBackup: false, backupHours: 24,
  ...loadJSON(SETTINGS_KEY, {}),
};
let hiddenVideos = loadJSON(HIDDEN_KEY, []);
let blocker = { enabled: false, channels: [], keywords: [], minViews: 0, languages: [], ...loadJSON(BLOCKER_KEY, {}) };
let followedPlaylists = loadJSON(FOLLOWED_PL_KEY, []);
let autoBackups = loadJSON(AUTO_BACKUPS_KEY, []);
let autodlSeen = loadJSON(AUTODL_SEEN_KEY, {});
function saveAppSettings() { saveJSON(SETTINGS_KEY, appSettings); }
function saveBlocker() { saveJSON(BLOCKER_KEY, blocker); }

// Hide a video (restore list in Settings > Channels)
function isHiddenVideo(id) { return hiddenVideos.some((h) => h.video_id === id); }
function hideVideo(video) {
  if (!video || isHiddenVideo(video.video_id)) return;
  hiddenVideos.unshift({ video_id: video.video_id, title: video.title || "", channel_name: video.channel_name || "" });
  saveJSON(HIDDEN_KEY, hiddenVideos);
  setStatus("تم إخفاء الفيديو — للاستعادة: الإعدادات ← القنوات ← الفيديوهات المخفية");
  renderVideos(currentVideos, currentRenderOpts);
}
$("player-hide").addEventListener("click", () => { if (currentVideo) hideVideo(currentVideo); });

// Video blocker: channel / keyword / low views / title language
function parseViewCount(s) {
  if (!s) return null;
  const t = String(s).replace(/,/g, "").trim();
  const m = t.match(/([\d.]+)\s*([KMBkmb]|ألف|مليون|مليار)?/);
  if (!m) return null;
  let n = parseFloat(m[1]);
  const suf = (m[2] || "").toLowerCase();
  if (suf === "k" || suf === "ألف") n *= 1e3;
  else if (suf === "m" || suf === "مليون") n *= 1e6;
  else if (suf === "b" || suf === "مليار") n *= 1e9;
  return n;
}
function titleLanguage(title) {
  const t = String(title || "");
  if (/[\u0600-\u06FF]/.test(t)) return "ar";
  if (/[A-Za-z]/.test(t)) return "en";
  return "other";
}
function isBlockedVideo(v) {
  if (!blocker.enabled) return false;
  const ch = (v.channel_name || "").toLowerCase();
  if (blocker.channels.some((c) => c && ch.includes(c.toLowerCase()))) return true;
  const title = (v.title || "").toLowerCase();
  if (blocker.keywords.some((k) => k && title.includes(k.toLowerCase()))) return true;
  if (blocker.minViews > 0) {
    const views = parseViewCount(v.view_count);
    if (views != null && views < blocker.minViews) return true;
  }
  if (blocker.languages.includes(titleLanguage(v.title))) return true;
  return false;
}

// Playback speed 0.1x-5x
function applyPlaybackSpeed() {
  const s = Math.min(5, Math.max(0.1, Number(appSettings.speed) || 1));
  try { player.playbackRate = s; } catch (e) {}
  if ($("speed-select")) $("speed-select").value = String(s);
  if ($("set-speed")) $("set-speed").value = String(s);
}
$("speed-select").addEventListener("change", (e) => {
  appSettings.speed = Number(e.target.value) || 1;
  saveAppSettings(); applyPlaybackSpeed();
});

// Trim download by time range (start/end as m:ss or seconds)
function parseTimeInput(s) {
  s = String(s || "").trim();
  if (!s) return null;
  if (/^\d+(\.\d+)?$/.test(s)) return Number(s);
  const parts = s.split(":").map((x) => Number(x));
  if (parts.some((x) => isNaN(x))) return null;
  return parts.reduce((acc, x) => acc * 60 + x, 0);
}
$("player-trim-download").addEventListener("click", () => {
  if (!currentVideo) return;
  const start = parseTimeInput($("trim-start").value);
  const end = parseTimeInput($("trim-end").value);
  if (start == null || end == null || end <= start) {
    setStatus("أدخل بداية ونهاية صحيحة للقص (مثال: من 0:30 إلى 1:45)", true);
    return;
  }
  downloadVideo(currentVideo, { start, end });
});

// Downloads search + sizes
function filterDownloadsBySearch(items) {
  const q = ($("downloads-search") ? $("downloads-search").value : "").trim().toLowerCase();
  if (!q) return items;
  return items.filter((d) =>
    (d.title || "").toLowerCase().includes(q) ||
    (d.channel_name || "").toLowerCase().includes(q));
}
function updateDownloadsSizeLabels(items) {
  const total = items.reduce((s, d) => s + (d.size_bytes || 0), 0);
  const txt = items.length ? `الإجمالي: ${items.length} فيديو • ${fmtSize(total)}` : "";
  if ($("downloads-total-size")) $("downloads-total-size").textContent = txt;
  if ($("settings-downloads-size")) $("settings-downloads-size").textContent = txt ? "حجم التنزيلات — " + txt : "";
}
$("downloads-search").addEventListener("input", () => renderDownloads());

// Continue watching row (Home)
function renderContinueWatching() {
  const sec = $("continue-section");
  const row = $("continue-row");
  if (!sec || !row) return;
  const items = Object.entries(progress)
    .filter(([, p]) => p && p.frac > 0.02 && p.frac < 0.9 && p.title)
    .sort((a, b) => (b[1].updated || 0) - (a[1].updated || 0))
    .slice(0, 20)
    .map(([id, p]) => ({
      video_id: id, title: p.title, channel_name: p.channel_name || "",
      channel_id: p.channel_id || null, thumbnail_url: p.thumbnail_url || null,
      duration_seconds: p.dur ? Math.round(p.dur) : null, _pos: p.pos,
    }));
  sec.classList.toggle("hidden", currentTab !== "home" || !items.length);
  row.innerHTML = items.map((v, i) => `
    <div class="card" data-i="${i}">
      <div class="thumb">${v.thumbnail_url ? `<img src="${esc(v.thumbnail_url)}" alt="" loading="lazy">` : ""}
        <div class="prog"><div style="width:${Math.round((progress[v.video_id].frac || 0) * 100)}%"></div></div>
      </div>
      <div class="body"><div class="title">${esc(v.title)}</div>
      <div class="meta">${esc(v.channel_name)} • توقفت عند ${fmtDuration(v._pos)}</div></div>
    </div>`).join("");
  row.querySelectorAll(".card").forEach((card) => {
    card.addEventListener("click", () => {
      const v = items[Number(card.dataset.i)];
      play(v, null, v._pos);
    });
  });
}

// Export helper: Rust writes into Downloads/LiTube
async function saveExport(filename, content, label) {
  try {
    const path = await invoke("save_export_file", { filename, content });
    setStatus(`${label} — حُفظ في: ${path}`);
  } catch (e) {
    setStatus("تعذّر الحفظ: " + e, true);
  }
}
function dateStamp() { return new Date().toISOString().slice(0, 10); }

// Export channel list as a file
$("export-channels").addEventListener("click", () => {
  if (!subs.length) { setStatus("لا توجد قنوات لتصديرها", true); return; }
  const lines = subs.map((c) => {
    const m = getSubMeta(c.channel_id);
    return `${c.title}\t${c.channel_id}\thttps://www.youtube.com/channel/${c.channel_id}` +
      (m.group ? `\tالمجموعة: ${m.group}` : "") + (m.pinned ? "\tمثبّتة" : "");
  });
  saveExport(`litube-channels-${dateStamp()}.txt`, lines.join("\n") + "\n", "تم تصدير قائمة القنوات");
});

// Backup: full (incl. watched/pinned/snoozed via subsMeta+watched) + settings-only
function buildBackup(settingsOnly) {
  const base = {
    app: "LiTube Windows", version: "6.1.0", exportedAt: new Date().toISOString(),
    settings: appSettings, subsSettings,
  };
  if (settingsOnly) return { ...base, kind: "settings" };
  return {
    ...base, kind: "full",
    subs, subsMeta, subsGroups, watchedMap, subsLastSeen,
    watchLater, progress, hiddenVideos, blocker, followedPlaylists,
    history: typeof watchHistory !== "undefined" ? watchHistory : [],
    myPlaylists: typeof myPlaylists !== "undefined" ? myPlaylists : [],
  };
}
function applyBackup(data) {
  if (!data || typeof data !== "object") throw new Error("ملف غير صالح");
  if (data.settings) { appSettings = { ...appSettings, ...data.settings }; saveAppSettings(); }
  if (data.subsSettings) { subsSettings = { ...subsSettings, ...data.subsSettings }; saveSubsSettings(); }
  if (data.kind !== "settings") {
    if (Array.isArray(data.subs)) { subs = data.subs; saveSubs(); }
    if (data.subsMeta) { subsMeta = data.subsMeta; saveSubsMetaAll(); }
    if (Array.isArray(data.subsGroups)) { subsGroups = data.subsGroups; saveSubsGroups(); }
    if (data.watchedMap) { watchedMap = data.watchedMap; saveWatched(); }
    if (data.subsLastSeen) { subsLastSeen = data.subsLastSeen; saveSubsLastSeen(); }
    if (Array.isArray(data.watchLater)) { watchLater = data.watchLater; saveWatchLater(); }
    if (data.progress) { progress = data.progress; saveJSON(PROGRESS_KEY, progress); }
    if (Array.isArray(data.hiddenVideos)) { hiddenVideos = data.hiddenVideos; saveJSON(HIDDEN_KEY, hiddenVideos); }
    if (data.blocker) { blocker = { ...blocker, ...data.blocker }; saveBlocker(); }
    if (Array.isArray(data.followedPlaylists)) { followedPlaylists = data.followedPlaylists; saveJSON(FOLLOWED_PL_KEY, followedPlaylists); }
    if (Array.isArray(data.history) && typeof saveWatchHistory === "function") { watchHistory = data.history; saveWatchHistory(); }
    if (Array.isArray(data.myPlaylists) && typeof saveMyPlaylists === "function") { myPlaylists = data.myPlaylists; saveMyPlaylists(); }
  }
  applyLanguageTheme(); renderChannels(); renderGroupsList(); syncSubsSettingsUI(); renderSettings();
}
$("backup-export").addEventListener("click", () =>
  saveExport(`litube-backup-${dateStamp()}.json`, JSON.stringify(buildBackup(false), null, 2), "تم تصدير النسخة الاحتياطية الكاملة"));
$("settings-export").addEventListener("click", () =>
  saveExport(`litube-settings-${dateStamp()}.json`, JSON.stringify(buildBackup(true), null, 2), "تم تصدير الإعدادات"));
function bindImport(id, label) {
  $(id).addEventListener("change", async (e) => {
    const f = e.target.files && e.target.files[0];
    if (!f) return;
    try {
      applyBackup(JSON.parse(await f.text()));
      setStatus(label + " — تم الاستيراد بنجاح");
    } catch (err) {
      setStatus("تعذّر الاستيراد: " + err.message, true);
    }
    e.target.value = "";
  });
}
bindImport("backup-import", "النسخة الاحتياطية");
bindImport("settings-import", "الإعدادات");

// Scheduled auto backup (in-app, keep last 3)
function maybeScheduledBackup() {
  if (!appSettings.scheduledBackup) return;
  const intervalMs = (Number(appSettings.backupHours) || 24) * 3600000;
  const last = autoBackups.length ? autoBackups[0].ts : 0;
  if (Date.now() - last < intervalMs) return;
  autoBackups.unshift({ ts: Date.now(), data: buildBackup(false) });
  autoBackups = autoBackups.slice(0, 3);
  saveJSON(AUTO_BACKUPS_KEY, autoBackups);
  if (currentTab === "settings") renderSettings();
}

// Download all for a channel / group (per-channel button stays in the chip)
async function downloadVideosList(videos, label) {
  const items = videos.filter((v) => !isWatched(v.video_id) && !isHiddenVideo(v.video_id) && !isBlockedVideo(v)).slice(0, 50);
  if (!items.length) { setStatus(`لا توجد فيديوهات جديدة لتنزيلها — ${label}`); return 0; }
  setStatus(`جارٍ بدء تنزيل ${items.length} فيديو — ${label}...`);
  const results = await Promise.allSettled(items.map((v) => invoke("start_download", {
    videoId: v.video_id, title: v.title, channelName: v.channel_name || "",
    channelId: v.channel_id || null, thumbnailUrl: v.thumbnail_url || null,
    quality: channelQualityFor(v), trimStart: null, trimEnd: null, ...order2CodecArgs(),
  })));
  const ok = results.filter((r) => r.status === "fulfilled").length;
  items.forEach((v) => { autodlSeen[v.video_id] = true; });
  saveJSON(AUTODL_SEEN_KEY, autodlSeen);
  setStatus(`بدأ تنزيل ${ok} من ${items.length} فيديو — ${label} — تابع التقدم من تبويب التنزيلات`);
  return ok;
}
async function downloadChannelVideos(ch, silent) {
  let videos = feedCache[ch.channel_id];
  if (!videos) {
    try {
      videos = (await invoke("get_channel_videos", { channelId: ch.channel_id }))
        .map((v) => ({ ...v, channel_id: ch.channel_id }));
      feedCache[ch.channel_id] = videos;
    } catch (e) {
      if (!silent) setStatus("تعذّر تحميل فيديوهات القناة: " + e, true);
      return 0;
    }
  }
  return downloadVideosList(videos, ch.title);
}
$("subs-group-download-all").addEventListener("click", async () => {
  const g = subsSettings.activeGroup;
  if (g === "all") { setStatus("اختر مجموعة أولاً من أزرار المجموعات بالأعلى", true); return; }
  const channels = subs.filter((c) => getSubMeta(c.channel_id).group === g && !isSnoozed(c.channel_id));
  if (!channels.length) { setStatus("لا توجد قنوات في هذه المجموعة", true); return; }
  let videos = [];
  for (const c of channels) {
    if (!feedCache[c.channel_id]) {
      try {
        feedCache[c.channel_id] = (await invoke("get_channel_videos", { channelId: c.channel_id }))
          .map((v) => ({ ...v, channel_id: c.channel_id }));
      } catch (e) { /* تخطَّ القناة المتعذّرة */ }
    }
    videos.push(...(feedCache[c.channel_id] || []));
  }
  await downloadVideosList(videos, `مجموعة ${g}`);
});

// Auto-download for opted-in channels on open/refresh (master off by default)
let autodlRunning = false;
async function maybeAutoDownloadChannels() {
  if (!appSettings.autoDownload || autodlRunning) return;
  const channels = subs.filter((c) => getSubMeta(c.channel_id).autoDownload && !isSnoozed(c.channel_id));
  if (!channels.length) return;
  autodlRunning = true;
  try {
    for (const c of channels) {
      const videos = (feedCache[c.channel_id] || [])
        .filter((v) => !autodlSeen[v.video_id] && !isWatched(v.video_id));
      if (videos.length) await downloadVideosList(videos.slice(0, 10), c.title);
    }
  } finally { autodlRunning = false; }
}

// Follow a playlist (opt-in auto-download of new videos, off by default)
function followedEntry(id) { return followedPlaylists.find((f) => f.playlist_id === id); }
function syncPlaylistFollowUI() {
  const btn = $("playlist-follow");
  if (!btn || !currentPlaylist) return;
  const entry = followedEntry(currentPlaylist.playlist_id);
  btn.textContent = entry ? "✓ متابَعة — إلغاء المتابعة" : "متابعة القائمة";
  $("playlist-autodl").checked = !!(entry && entry.autoDownload);
}
$("playlist-follow").addEventListener("click", () => {
  if (!currentPlaylist) return;
  const entry = followedEntry(currentPlaylist.playlist_id);
  if (entry) {
    followedPlaylists = followedPlaylists.filter((f) => f.playlist_id !== currentPlaylist.playlist_id);
    setStatus("أُلغيت متابعة القائمة");
  } else {
    followedPlaylists.push({
      ...currentPlaylist,
      autoDownload: $("playlist-autodl").checked,
      seen: playlistQueue.map((v) => v.video_id),
    });
    setStatus("أنت الآن تتابع هذه القائمة — الجديد يظهر عند الفحص/الفتح");
  }
  saveJSON(FOLLOWED_PL_KEY, followedPlaylists);
  syncPlaylistFollowUI();
});
$("playlist-autodl").addEventListener("change", (e) => {
  if (!currentPlaylist) return;
  const entry = followedEntry(currentPlaylist.playlist_id);
  if (entry) {
    entry.autoDownload = e.target.checked;
    saveJSON(FOLLOWED_PL_KEY, followedPlaylists);
  } else if (e.target.checked) {
    setStatus("اضغط «متابعة القائمة» أولاً لتفعيل التنزيل التلقائي");
  }
});
async function checkFollowedPlaylists(announce) {
  if (!followedPlaylists.length) {
    if (announce) setStatus("لا توجد قوائم متابَعة بعد — افتح قائمة واضغط «متابعة القائمة»");
    return;
  }
  let totalNew = 0;
  for (const entry of followedPlaylists) {
    try {
      const page = await invoke("get_playlist_videos", { playlistId: entry.playlist_id });
      const fresh = page.videos.filter((v) => !entry.seen.includes(v.video_id));
      if (fresh.length) {
        totalNew += fresh.length;
        if (entry.autoDownload) await downloadVideosList(fresh, entry.title);
      }
      entry.seen = page.videos.map((v) => v.video_id);
    } catch (e) { /* تخطَّ القائمة المتعذّرة */ }
  }
  saveJSON(FOLLOWED_PL_KEY, followedPlaylists);
  if (announce || totalNew) {
    setStatus(totalNew ? `قوائم التشغيل المتابَعة: ${totalNew} فيديو جديد` : "قوائم التشغيل المتابَعة: لا جديد");
  }
  if (currentTab === "settings") renderSettings();
}
$("followed-check").addEventListener("click", () => checkFollowedPlaylists(true));

// Advanced search: duration filter re-applies without refetching
$("search-duration").addEventListener("change", () => {
  if (!lastSearchList.length) return;
  const list = applyDurationFilter(lastSearchList);
  renderVideos(list);
  setStatus(`نتائج البحث عن "${lastSearchQuery}" — ${list.length} فيديو`);
});

// Language / theme / design (current = default, glass = v6.1 alternative)
function applyLanguageTheme() {
  document.documentElement.lang = appSettings.language === "en" ? "en" : "ar";
  document.documentElement.dir = appSettings.language === "en" ? "ltr" : "rtl";
  document.body.classList.toggle("light", appSettings.theme === "light");
  document.body.classList.toggle("amoled", appSettings.theme === "amoled");
  document.body.classList.toggle("glass", appSettings.design === "glass");
  // #17 user accent colour (default = the classic red)
  document.documentElement.style.setProperty("--accent", appSettings.accent || "#ff0000");
  if ($("set-accent")) $("set-accent").value = appSettings.accent || "#ff0000";
  applyPlaybackSpeed();
}

// Settings tabs + rendering
document.querySelectorAll(".set-tab").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll(".set-tab").forEach((b) => b.classList.toggle("active", b === btn));
    document.querySelectorAll(".set-page").forEach((pg) =>
      pg.classList.toggle("hidden", pg.dataset.sp !== btn.dataset.st));
  });
});
function chipList(el, items, onRemove) {
  el.innerHTML = items.length
    ? items.map((x, i) => `<span class="group-item">${esc(x)} <button class="rm" data-i="${i}" title="حذف">✕</button></span>`).join("")
    : '<span class="muted">لا شيء بعد</span>';
  el.querySelectorAll(".rm").forEach((b) => b.addEventListener("click", () => onRemove(Number(b.dataset.i))));
}
function renderSettings() {
  $("set-language").value = appSettings.language;
  $("set-theme").value = appSettings.theme;
  $("set-design").value = appSettings.design === "glass" ? "glass" : "current";
  $("set-hide-watched").checked = subsSettings.hideWatched;
  $("set-oldest-first").checked = subsSettings.oldestFirst;
  $("set-refresh-on-open").checked = !!appSettings.refreshOnOpen;
  $("set-periodic-refresh").checked = !!appSettings.periodicRefresh;
  $("set-refresh-hours").value = String(appSettings.refreshHours || 4);
  $("set-auto-download").checked = !!appSettings.autoDownload;
  $("set-scheduled-backup").checked = !!appSettings.scheduledBackup;
  $("set-backup-hours").value = String(appSettings.backupHours || 24);
  $("blocker-enabled").checked = !!blocker.enabled;
  $("blocker-min-views").value = blocker.minViews || 0;
  $("blocker-lang-ar").checked = blocker.languages.includes("ar");
  $("blocker-lang-en").checked = blocker.languages.includes("en");
  $("blocker-lang-other").checked = blocker.languages.includes("other");
  chipList($("blocker-channels-list"), blocker.channels, (i) => { blocker.channels.splice(i, 1); saveBlocker(); renderSettings(); });
  chipList($("blocker-keywords-list"), blocker.keywords, (i) => { blocker.keywords.splice(i, 1); saveBlocker(); renderSettings(); });
  $("hidden-videos-list").innerHTML = hiddenVideos.length
    ? hiddenVideos.map((h, i) => `<div class="hidden-row"><span>${esc(h.title)} <span class="muted">${esc(h.channel_name)}</span></span><button class="mini ghost" data-i="${i}">استعادة</button></div>`).join("")
    : '<span class="muted">لا توجد فيديوهات مخفية</span>';
  $("hidden-videos-list").querySelectorAll("button").forEach((b) => b.addEventListener("click", () => {
    hiddenVideos.splice(Number(b.dataset.i), 1);
    saveJSON(HIDDEN_KEY, hiddenVideos);
    renderSettings();
    setStatus("تمت استعادة الفيديو");
  }));
  $("followed-playlists-list").innerHTML = followedPlaylists.length
    ? followedPlaylists.map((f, i) => `<div class="followed-row"><span>${esc(f.title)} <span class="muted">${esc(f.channel_name || "")}</span></span>
        <label class="chk"><input type="checkbox" data-i="${i}" class="followed-autodl"${f.autoDownload ? " checked" : ""}> تنزيل تلقائي</label>
        <button class="mini ghost followed-rm" data-i="${i}">إلغاء المتابعة</button></div>`).join("")
    : '<span class="muted">لا توجد قوائم متابَعة — افتح أي قائمة تشغيل واضغط «متابعة القائمة»</span>';
  $("followed-playlists-list").querySelectorAll(".followed-autodl").forEach((chk) =>
    chk.addEventListener("change", () => {
      followedPlaylists[Number(chk.dataset.i)].autoDownload = chk.checked;
      saveJSON(FOLLOWED_PL_KEY, followedPlaylists);
    }));
  $("followed-playlists-list").querySelectorAll(".followed-rm").forEach((b) =>
    b.addEventListener("click", () => {
      followedPlaylists.splice(Number(b.dataset.i), 1);
      saveJSON(FOLLOWED_PL_KEY, followedPlaylists);
      renderSettings(); syncPlaylistFollowUI();
    }));
  $("auto-backups-list").innerHTML = autoBackups.length
    ? autoBackups.map((b, i) => `<div class="backup-row"><span>نسخة تلقائية — ${new Date(b.ts).toLocaleString()}</span>
        <button class="mini ghost backup-restore" data-i="${i}">استعادة</button>
        <button class="mini ghost backup-save" data-i="${i}">حفظ كملف</button></div>`).join("")
    : '<span class="muted">لا توجد نسخ تلقائية بعد</span>';
  $("auto-backups-list").querySelectorAll(".backup-restore").forEach((b) =>
    b.addEventListener("click", () => {
      try { applyBackup(autoBackups[Number(b.dataset.i)].data); setStatus("تمت استعادة النسخة التلقائية"); }
      catch (e) { setStatus("تعذّرت الاستعادة: " + e.message, true); }
    }));
  $("auto-backups-list").querySelectorAll(".backup-save").forEach((b) =>
    b.addEventListener("click", () =>
      saveExport(`litube-backup-auto-${dateStamp()}.json`,
        JSON.stringify(autoBackups[Number(b.dataset.i)].data, null, 2), "تم حفظ النسخة التلقائية")));
  invoke("list_downloads").then(updateDownloadsSizeLabels).catch(() => {});
}
function bindSetting(id, fn) { $(id).addEventListener("change", (e) => fn(e.target)); }
bindSetting("set-language", (el) => { appSettings.language = el.value; saveAppSettings(); applyLanguageTheme(); });
bindSetting("set-theme", (el) => { appSettings.theme = el.value; saveAppSettings(); applyLanguageTheme(); });
bindSetting("set-design", (el) => { appSettings.design = el.value === "glass" ? "glass" : "current"; saveAppSettings(); applyLanguageTheme(); });
bindSetting("set-speed", (el) => { appSettings.speed = Number(el.value) || 1; saveAppSettings(); applyPlaybackSpeed(); });
bindSetting("set-hide-watched", (el) => setHideWatched(el.checked));
bindSetting("set-oldest-first", (el) => setOldestFirst(el.checked));
bindSetting("set-refresh-on-open", (el) => { appSettings.refreshOnOpen = el.checked; saveAppSettings(); });
bindSetting("set-periodic-refresh", (el) => { appSettings.periodicRefresh = el.checked; saveAppSettings(); startPeriodicTimers(); });
bindSetting("set-refresh-hours", (el) => { appSettings.refreshHours = Number(el.value) || 4; saveAppSettings(); startPeriodicTimers(); });
bindSetting("set-auto-download", (el) => {
  appSettings.autoDownload = el.checked; saveAppSettings();
  if (el.checked) maybeAutoDownloadChannels();
});
bindSetting("set-scheduled-backup", (el) => {
  appSettings.scheduledBackup = el.checked; saveAppSettings();
  if (el.checked) { maybeScheduledBackup(); renderSettings(); }
});
bindSetting("set-backup-hours", (el) => { appSettings.backupHours = Number(el.value) || 24; saveAppSettings(); });
bindSetting("blocker-enabled", (el) => { blocker.enabled = el.checked; saveBlocker(); });
bindSetting("blocker-min-views", (el) => { blocker.minViews = Math.max(0, Number(el.value) || 0); saveBlocker(); });
[["blocker-lang-ar", "ar"], ["blocker-lang-en", "en"], ["blocker-lang-other", "other"]].forEach(([id, lang]) =>
  bindSetting(id, (el) => {
    blocker.languages = blocker.languages.filter((l) => l !== lang);
    if (el.checked) blocker.languages.push(lang);
    saveBlocker();
  }));
$("blocker-channel-add").addEventListener("click", () => {
  const v = $("blocker-channel-input").value.trim();
  if (!v) return;
  blocker.channels.push(v); saveBlocker();
  $("blocker-channel-input").value = ""; renderSettings();
});
$("blocker-keyword-add").addEventListener("click", () => {
  const v = $("blocker-keyword-input").value.trim();
  if (!v) return;
  blocker.keywords.push(v); saveBlocker();
  $("blocker-keyword-input").value = ""; renderSettings();
});

// Periodic refresh + scheduled backup timers (only while the app is open)
let periodicTimer = null;
function startPeriodicTimers() {
  if (periodicTimer) { clearInterval(periodicTimer); periodicTimer = null; }
  const tickMs = 15 * 60 * 1000;
  let lastRefresh = Date.now();
  periodicTimer = setInterval(() => {
    maybeScheduledBackup();
    if (appSettings.periodicRefresh &&
        Date.now() - lastRefresh >= (Number(appSettings.refreshHours) || 4) * 3600000) {
      lastRefresh = Date.now();
      if (subs.length) loadSubsFeed({ background: currentTab !== "subs" });
      checkFollowedPlaylists(false);
    }
  }, tickMs);
}

// v6 startup: language/theme/speed, refresh on open, followed playlists, backup check
applyLanguageTheme();
startPeriodicTimers();
maybeScheduledBackup();
if (appSettings.refreshOnOpen && subs.length) loadSubsFeed({ background: true });
checkFollowedPlaylists(false);

// ---- Tabs & views ----
function showView(name) {
  currentTab = name;
  if (name !== "downloads") currentDlChannel = null;
  ["home", "search", "subs", "watchlater", "downloads", "history", "myplaylists", "settings"].forEach((t) => {
    $("tab-" + t).classList.toggle("active", t === name);
  });
  $("subs-panel").classList.toggle("hidden", name !== "subs");
  $("downloads-panel").classList.toggle("hidden", name !== "downloads" || !!currentDlChannel);
  $("dl-channel-panel").classList.toggle("hidden", name !== "downloads" || !currentDlChannel);
  $("channel-panel").classList.toggle("hidden", name !== "channel");
  $("playlist-panel").classList.toggle("hidden", name !== "playlist");
  $("auth-panel").classList.toggle("hidden", name !== "auth");
  $("settings-panel").classList.toggle("hidden", name !== "settings");
  $("history-panel").classList.toggle("hidden", name !== "history");
  $("myplaylists-panel").classList.toggle("hidden", name !== "myplaylists");
  $("continue-section").classList.toggle("hidden", name !== "home");
  resultsEl.classList.toggle("hidden", name === "downloads" || name === "auth" || name === "settings" || name === "history" || name === "myplaylists");
  if (downloadsPoll) { clearInterval(downloadsPoll); downloadsPoll = null; }
  if (name === "subs") {
    renderChannels();
    renderGroupsList();
    syncSubsSettingsUI();
    if (subs.length) loadSubsFeed(); // تحميل الفيد تلقائياً عند فتح التبويب
  }
  if (name === "watchlater") renderWatchLater();
  if (name === "history" && typeof renderHistory === "function") renderHistory();
  if (name === "myplaylists" && typeof renderMyPlaylists === "function") renderMyPlaylists();
  if (name === "settings") renderSettings();
  if (name === "home") { renderContinueWatching(); renderHome(); }
  if (name === "downloads") {
    currentDlChannel = null;
    $("downloads-panel").classList.remove("hidden");
    $("dl-channel-panel").classList.add("hidden");
    renderDownloads();
    downloadsPoll = setInterval(renderDownloads, 3000);
  }
}
function showTab(name) { showView(name); }
$("tab-home").addEventListener("click", () => showView("home"));
$("tab-search").addEventListener("click", () => showView("search"));
$("tab-subs").addEventListener("click", () => showView("subs"));
$("tab-watchlater").addEventListener("click", () => showView("watchlater"));
$("tab-downloads").addEventListener("click", () => showView("downloads"));
$("tab-settings").addEventListener("click", () => showView("settings"));

renderChannels();
renderGroupsList();
syncSubsSettingsUI();
updateWlCount();
refreshAuthStatus();
setStatus("ابحث عن فيديو، أو أضف قنواتك في تبويب الاشتراكات.");
