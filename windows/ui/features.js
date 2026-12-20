// Order-2 features (Atlas) — Windows. Loaded after app.js; uses its
// globals (invoke, player, currentVideo, appSettings, play, ...).
// Every feature has its own Settings toggle (الإعدادات ← ميزات جديدة);
// net features (SponsorBlock, subtitles, DeArrow, transcript, sync)
// also have their own net policy: "wifi" = unmetered only,
// "all" = Wi-Fi + data (metered), "never" = no network for it.
// Settings live in appSettings.order2 inside litube_settings_v6, so
// the existing settings backup/export carries them too.

const O2_DEFAULTS = {
  sponsorblock: {
    enabled: true, policy: "all",
    categories: { sponsor: true, selfpromo: true, interaction: false, intro: false, outro: false, preview: false, music_offtopic: false, filler: false },
  },
  subtitles: { enabled: true, policy: "all", lang: "ar", fontSize: 22, color: "#ffffff" },
  dearrow: { enabled: true, policy: "all" },
  chapters: { enabled: true },
  seekPreview: { enabled: true },
  transcript: { enabled: true, policy: "all" },
  codecEnabled: true, codec: "auto", disableHdr: false,
  autostart: false,
  history: { enabled: true },
  playlists: { enabled: true },
  playlistDownload: { enabled: true },
  sync: { enabled: false, policy: "all", auto: false },
  linkOpen: { enabled: true },
};
function o2Merge(base, extra) {
  const out = Array.isArray(base) ? base.slice() : { ...base };
  if (!extra || typeof extra !== "object") return out;
  for (const k of Object.keys(extra)) {
    if (base && typeof base[k] === "object" && base[k] && !Array.isArray(base[k])) {
      out[k] = o2Merge(base[k], extra[k]);
    } else if (extra[k] !== undefined) out[k] = extra[k];
  }
  return out;
}
appSettings.order2 = o2Merge(O2_DEFAULTS, appSettings.order2 || {});
const O2 = () => appSettings.order2;
function o2Save() { saveAppSettings(); }

// ---- Net policy (Windows: "data" = metered connection) ----
let meteredCache = { ts: 0, metered: false, known: false };
async function connectionMetered() {
  if (Date.now() - meteredCache.ts < 60000) return meteredCache;
  try {
    const info = await invoke("connection_metered");
    meteredCache = { ts: Date.now(), metered: !!info.metered, known: !!info.known };
  } catch (e) {
    meteredCache = { ts: Date.now(), metered: false, known: false };
  }
  return meteredCache;
}
async function netPolicyAllows(policy) {
  if (policy === "never") return false;
  if (policy === "wifi") {
    const c = await connectionMetered();
    return !(c.known && c.metered); // unknown = best effort, allow
  }
  return true; // "all"
}
const POLICY_OPTIONS = `
  <option value="wifi">واي فاي فقط (اتصال غير محدود)</option>
  <option value="all">واي فاي وبيانات (حتى الاتصال المحدود)</option>
  <option value="never">أبداً (لا اتصال لهذه الميزة)</option>`;
function policySelect(id, value) {
  return `<label class="chk">سياسة الشبكة: <select id="${id}">${POLICY_OPTIONS}</select></label>`;
}

// ---- Settings page (الإعدادات ← ميزات جديدة) ----
const SB_CATEGORIES = [
  ["sponsor", "إعلان مدفوع (رعاية)"],
  ["selfpromo", "ترويج ذاتي"],
  ["interaction", "طلب تفاعل (اشترك/لايك)"],
  ["intro", "مقدمة"],
  ["outro", "خاتمة"],
  ["preview", "معاينة/ملخص"],
  ["music_offtopic", "موسيقى خارج الموضوع"],
  ["filler", "حشو"],
];
function buildFeaturesSettings() {
  const page = document.createElement("div");
  page.className = "subs-block set-page hidden";
  page.dataset.sp = "features";
  page.innerHTML = `
    <h3>ميزات جديدة</h3>
    <p class="o2-note">كل ميزة لها مفتاح تشغيل خاص بها. «سياسة الشبكة» على ويندوز تعني: واي فاي فقط = الاتصالات غير المحدودة فقط، وبيانات = الاتصال المحدود (بيانات موبايل/نقطة اتصال/شبكة معلّمة كمحدودة في ويندوز).</p>

    <div class="o2-feature"><h4>1. تخطي الإعلانات داخل الفيديو (SponsorBlock)</h4>
      <label class="chk"><input type="checkbox" id="o2-sb-enabled"> تفعيل التخطي التلقائي</label>
      ${policySelect("o2-sb-policy")}
      <div class="o2-cats">${SB_CATEGORIES.map(([k, label]) =>
        `<label class="chk"><input type="checkbox" id="o2-sb-cat-${k}"> ${label}</label>`).join("")}</div>
    </div>

    <div class="o2-feature"><h4>2. الترجمة الكاملة</h4>
      <label class="chk"><input type="checkbox" id="o2-subs-enabled"> إظهار الترجمة على الفيديو</label>
      ${policySelect("o2-subs-policy")}
      <label class="chk">اللغة المفضلة:
        <select id="o2-subs-lang">
          <option value="ar">العربية</option><option value="en">الإنجليزية</option>
          <option value="fr">الفرنسية</option><option value="de">الألمانية</option>
          <option value="es">الإسبانية</option><option value="tr">التركية</option>
        </select></label>
      <label class="chk">حجم الخط: <input type="range" id="o2-subs-size" min="14" max="40" step="1"> <span id="o2-subs-size-val"></span></label>
      <label class="chk">لون الخط: <input type="color" id="o2-subs-color"></label>
    </div>

    <div class="o2-feature"><h4>3. عناوين وصور هادئة (DeArrow)</h4>
      <label class="chk"><input type="checkbox" id="o2-dearrow-enabled"> استبدال العناوين الصارخة والصور المبالغ فيها بنسخ هادئة من المجتمع</label>
      ${policySelect("o2-dearrow-policy")}
    </div>

    <div class="o2-feature"><h4>5. فصول الفيديو</h4>
      <label class="chk"><input type="checkbox" id="o2-chapters-enabled"> علامات الفصول على شريط التقدم + قائمة فصول للتنقل</label>
    </div>

    <div class="o2-feature"><h4>10. النص المكتوب القابل للبحث</h4>
      <label class="chk"><input type="checkbox" id="o2-transcript-enabled"> زر «النص المكتوب» في المشغّل — ابحث واضغط أي سطر للانتقال إليه</label>
      ${policySelect("o2-transcript-policy")}
    </div>

    <div class="o2-feature"><h4>11. معاينة مصغّرة أثناء التقديم</h4>
      <label class="chk"><input type="checkbox" id="o2-preview-enabled"> صورة مصغّرة عند تمرير المؤشر على شريط التقدم</label>
    </div>

    <div class="o2-feature"><h4>15. الكودك المفضل و HDR</h4>
      <label class="chk"><input type="checkbox" id="o2-codec-enabled"> تطبيق تفضيل الكودك على التشغيل والتنزيل</label>
      <label class="chk">الكودك المفضل:
        <select id="o2-codec">
          <option value="auto">تلقائي</option><option value="av1">AV1</option>
          <option value="vp9">VP9</option><option value="h264">H.264</option>
        </select></label>
      <label class="chk"><input type="checkbox" id="o2-disable-hdr"> تعطيل HDR (تفضيل النسخ العادية SDR)</label>
      <p class="o2-note">ملحوظة: يوتيوب يقدّم AV1/VP9 غالباً كمسار فيديو منفصل بلا صوت، والتطبيق يشغّل ملفاً واحداً فيه الصوت — فالتفضيل يُطبّق عند توفر نسخة مدمجة، وإلا يرجع للتلقائي.</p>
    </div>

    <div class="o2-feature"><h4>17. الأسود الكامل ولون التمييز</h4>
      <p class="o2-note">من الإعدادات ← المظهر: اختر «أسود كامل (AMOLED)» في المظهر، ولون التمييز الذي يعجبك. يعمل مع التصميم الحالي والزجاجي.</p>
    </div>

    <div class="o2-feature"><h4>26. التشغيل مع بدء ويندوز</h4>
      <label class="chk"><input type="checkbox" id="o2-autostart"> تشغيل LiTube تلقائياً عند بدء ويندوز (مقفول افتراضياً — أوقفه من هنا في أي وقت)</label>
    </div>

    <div class="o2-feature"><h4>27. سجل المشاهدة</h4>
      <label class="chk"><input type="checkbox" id="o2-history-enabled"> تسجيل ما تشاهده في تبويب «السجل» (بحث وترتيب داخله)</label>
    </div>

    <div class="o2-feature"><h4>28. قوائم التشغيل الخاصة بي</h4>
      <label class="chk"><input type="checkbox" id="o2-playlists-enabled"> تبويب «قوائمي»: إنشاء قوائم وتعديلها وترتيب فيديوهاتها</label>
    </div>

    <div class="o2-feature"><h4>29. تنزيل قائمة كاملة بضغطة واحدة</h4>
      <label class="chk"><input type="checkbox" id="o2-pldl-enabled"> زر «تنزيل الكل» في صفحات قوائم التشغيل</label>
    </div>

    <div class="o2-feature"><h4>31. المزامنة مع حساب Google</h4>
      <label class="chk"><input type="checkbox" id="o2-sync-enabled"> تفعيل المزامنة (الاشتراكات / شاهد لاحقاً / السجل) مع الحساب المسجّل دخوله</label>
      ${policySelect("o2-sync-policy")}
      <label class="chk"><input type="checkbox" id="o2-sync-auto"> مزامنة تلقائياً عند فتح التطبيق</label>
      <div class="feed-row"><button id="o2-sync-now" class="ghost">مزامنة الآن</button>
      <span id="o2-sync-status" class="lbl"></span></div>
      <p class="o2-note">الاشتراكات تُزامَن فعلياً في الاتجاهين. «شاهد لاحقاً» والسجل: يوتيوب يمنع البرامج الخارجية من قراءتهما عبر واجهته الرسمية حتى لصاحب الحساب — التطبيق يحاول ويعرض نتيجة يوتيوب كما هي بدل ادعاء النجاح.</p>
    </div>

    <div class="o2-feature"><h4>32. فتح رابط يوتيوب باللصق أو السحب</h4>
      <label class="chk"><input type="checkbox" id="o2-link-enabled"> الصق رابط فيديو في أي مكان بالتطبيق أو اسحبه إليه لتشغيله/تنزيله فوراً</label>
    </div>`;
  $("settings-panel").appendChild(page);
  syncFeaturesSettingsUI();
  bindFeaturesSettings();
}

function syncFeaturesSettingsUI() {
  const o = O2();
  const set = (id, v) => { const el = $(id); if (el) el.checked = !!v; };
  const val = (id, v) => { const el = $(id); if (el) el.value = v; };
  set("o2-sb-enabled", o.sponsorblock.enabled);
  val("o2-sb-policy", o.sponsorblock.policy);
  SB_CATEGORIES.forEach(([k]) => set("o2-sb-cat-" + k, o.sponsorblock.categories[k]));
  set("o2-subs-enabled", o.subtitles.enabled);
  val("o2-subs-policy", o.subtitles.policy);
  val("o2-subs-lang", o.subtitles.lang);
  val("o2-subs-size", o.subtitles.fontSize);
  if ($("o2-subs-size-val")) $("o2-subs-size-val").textContent = o.subtitles.fontSize + "px";
  val("o2-subs-color", o.subtitles.color);
  set("o2-dearrow-enabled", o.dearrow.enabled);
  val("o2-dearrow-policy", o.dearrow.policy);
  set("o2-chapters-enabled", o.chapters.enabled);
  set("o2-transcript-enabled", o.transcript.enabled);
  val("o2-transcript-policy", o.transcript.policy);
  set("o2-preview-enabled", o.seekPreview.enabled);
  set("o2-codec-enabled", o.codecEnabled);
  val("o2-codec", o.codec);
  set("o2-disable-hdr", o.disableHdr);
  set("o2-autostart", o.autostart);
  set("o2-history-enabled", o.history.enabled);
  set("o2-playlists-enabled", o.playlists.enabled);
  set("o2-pldl-enabled", o.playlistDownload.enabled);
  set("o2-sync-enabled", o.sync.enabled);
  val("o2-sync-policy", o.sync.policy);
  set("o2-sync-auto", o.sync.auto);
  set("o2-link-enabled", o.linkOpen.enabled);
}

function bindFeaturesSettings() {
  const on = (id, fn) => { const el = $(id); if (el) el.addEventListener("change", () => fn(el)); };
  on("o2-sb-enabled", (el) => { O2().sponsorblock.enabled = el.checked; o2Save(); reloadPlayerExtras(); });
  on("o2-sb-policy", (el) => { O2().sponsorblock.policy = el.value; o2Save(); reloadPlayerExtras(); });
  SB_CATEGORIES.forEach(([k]) => on("o2-sb-cat-" + k, (el) => {
    O2().sponsorblock.categories[k] = el.checked; o2Save(); reloadPlayerExtras();
  }));
  on("o2-subs-enabled", (el) => { O2().subtitles.enabled = el.checked; o2Save(); applySubtitleStyle(); reloadPlayerExtras(); });
  on("o2-subs-policy", (el) => { O2().subtitles.policy = el.value; o2Save(); reloadPlayerExtras(); });
  on("o2-subs-lang", (el) => { O2().subtitles.lang = el.value; o2Save(); reloadPlayerExtras(); });
  on("o2-subs-size", (el) => {
    O2().subtitles.fontSize = Number(el.value) || 22; o2Save();
    $("o2-subs-size-val").textContent = O2().subtitles.fontSize + "px";
    applySubtitleStyle();
  });
  on("o2-subs-color", (el) => { O2().subtitles.color = el.value; o2Save(); applySubtitleStyle(); });
  on("o2-dearrow-enabled", (el) => {
    O2().dearrow.enabled = el.checked; o2Save();
    renderVideos(currentVideos, currentRenderOpts); // restore or apply titles
  });
  on("o2-dearrow-policy", (el) => { O2().dearrow.policy = el.value; o2Save(); applyDearrowToCards(); });
  on("o2-chapters-enabled", (el) => { O2().chapters.enabled = el.checked; o2Save(); renderSeekbar(); });
  on("o2-transcript-enabled", (el) => { O2().transcript.enabled = el.checked; o2Save(); reloadPlayerExtras(); });
  on("o2-transcript-policy", (el) => { O2().transcript.policy = el.value; o2Save(); reloadPlayerExtras(); });
  on("o2-preview-enabled", (el) => { O2().seekPreview.enabled = el.checked; o2Save(); renderSeekbar(); });
  on("o2-codec-enabled", (el) => { O2().codecEnabled = el.checked; o2Save(); });
  on("o2-codec", (el) => { O2().codec = el.value; o2Save(); });
  on("o2-disable-hdr", (el) => { O2().disableHdr = el.checked; o2Save(); });
  on("o2-autostart", async (el) => {
    try {
      await invoke("set_autostart", { enabled: el.checked });
      O2().autostart = el.checked; o2Save();
      setStatus(el.checked
        ? "سيعمل LiTube تلقائياً عند بدء ويندوز — لإيقافه ألغِ هذا الخيار"
        : "أُوقف التشغيل التلقائي مع بدء ويندوز");
    } catch (e) {
      el.checked = !el.checked;
      setStatus("تعذّر تغيير التشغيل التلقائي: " + e, true);
    }
  });
  on("o2-history-enabled", (el) => { O2().history.enabled = el.checked; o2Save(); applyFeatureToggles(); });
  on("o2-playlists-enabled", (el) => { O2().playlists.enabled = el.checked; o2Save(); applyFeatureToggles(); renderVideos(currentVideos, currentRenderOpts); });
  on("o2-pldl-enabled", (el) => { O2().playlistDownload.enabled = el.checked; o2Save(); applyFeatureToggles(); });
  on("o2-sync-enabled", (el) => { O2().sync.enabled = el.checked; o2Save(); });
  on("o2-sync-policy", (el) => { O2().sync.policy = el.value; o2Save(); });
  on("o2-sync-auto", (el) => { O2().sync.auto = el.checked; o2Save(); });
  on("o2-link-enabled", (el) => { O2().linkOpen.enabled = el.checked; o2Save(); });
  const syncBtn = $("o2-sync-now");
  if (syncBtn) syncBtn.addEventListener("click", () => runSync(true));
  // Accent colour (Appearance page, #17)
  const accent = $("set-accent");
  if (accent) accent.addEventListener("input", () => {
    appSettings.accent = accent.value; saveAppSettings(); applyLanguageTheme();
  });
  const accentReset = $("set-accent-reset");
  if (accentReset) accentReset.addEventListener("click", () => {
    appSettings.accent = "#ff0000"; saveAppSettings(); applyLanguageTheme();
  });
}

function applyFeatureToggles() {
  const o = O2();
  $("tab-history").style.display = o.history.enabled ? "" : "none";
  $("tab-myplaylists").style.display = o.playlists.enabled ? "" : "none";
  const dl = $("playlist-downloadall");
  if (dl) dl.style.display = o.playlistDownload.enabled ? "" : "none";
  const mdl = $("myplaylist-downloadall");
  if (mdl) mdl.style.display = o.playlistDownload.enabled ? "" : "none";
}

// ---- Player extras state (#1, #2, #5, #10, #11) ----
let extrasVideoId = null;   // video the loaded extras belong to
let videoExtras = null;     // chapters / subtitle tracks / storyboard
let sponsorSegments = [];
let subtitleCues = [];
let subtitleTrackUrl = null;
let lastSkippedEnd = -1;
let skipNoticeTimer = null;

function isLocalPlayback() {
  const src = player.currentSrc || player.src || "";
  return src.includes("asset.localhost") || src.startsWith("asset:") || src.startsWith("file:");
}

async function loadPlayerExtras(video) {
  const videoId = video.video_id;
  extrasVideoId = videoId;
  videoExtras = null;
  sponsorSegments = [];
  subtitleCues = [];
  subtitleTrackUrl = null;
  lastSkippedEnd = -1;
  $("subtitle-overlay").classList.add("hidden");
  $("chapters-list").classList.add("hidden");
  $("transcript-panel").classList.add("hidden");
  renderSeekbar();

  const o = O2();
  const wantExtras = o.chapters.enabled || o.seekPreview.enabled ||
    o.subtitles.enabled || o.transcript.enabled;
  const jobs = [];
  if (o.sponsorblock.enabled) {
    jobs.push((async () => {
      if (!(await netPolicyAllows(o.sponsorblock.policy))) return;
      const cats = SB_CATEGORIES.map(([k]) => k).filter((k) => o.sponsorblock.categories[k]);
      if (!cats.length) return;
      try {
        const segs = await invoke("sponsorblock_segments", { videoId, categories: cats });
        if (extrasVideoId === videoId) sponsorSegments = segs || [];
      } catch (e) { /* SponsorBlock is best-effort */ }
    })());
  }
  if (wantExtras) {
    jobs.push((async () => {
      // Subtitles/transcript are net features; chapters/preview ride
      // along on the same metadata call. If both net features are
      // policy-blocked and chapters/preview are off, skip entirely.
      const subsOk = o.subtitles.enabled && await netPolicyAllows(o.subtitles.policy);
      const trOk = o.transcript.enabled && await netPolicyAllows(o.transcript.policy);
      if (!subsOk && !trOk && !o.chapters.enabled && !o.seekPreview.enabled) return;
      try {
        const extras = await invoke("get_video_extras", { videoId });
        if (extrasVideoId !== videoId) return;
        videoExtras = extras;
        renderSeekbar();
        populateSubtitleTracks(subsOk, trOk);
      } catch (e) { /* extras are best-effort; playback unaffected */ }
    })());
  }
  await Promise.allSettled(jobs);
}

function reloadPlayerExtras() {
  if (currentVideo && !isLocalPlayback()) loadPlayerExtras(currentVideo);
  else renderSeekbar();
}

function populateSubtitleTracks(subsOk, trOk) {
  const wrap = $("subtitle-lang-wrap");
  const sel = $("subtitle-lang");
  const tracks = (videoExtras && videoExtras.subtitles) || [];
  const showSelect = (subsOk || trOk) && tracks.length > 0;
  wrap.classList.toggle("hidden", !showSelect);
  $("transcript-toggle").classList.toggle("hidden", !(trOk && tracks.length));
  if (!showSelect) { subtitleCues = []; renderTranscript(); return; }
  sel.innerHTML = '<option value="">بدون</option>' + tracks.map((t, i) =>
    `<option value="${i}">${esc(t.name)} (${esc(t.lang)})${t.auto ? " — تلقائية" : ""}</option>`).join("");
  const pref = O2().subtitles.lang;
  let pick = tracks.findIndex((t) => !t.auto && t.lang.split("-")[0] === pref);
  if (pick < 0) pick = tracks.findIndex((t) => t.lang.split("-")[0] === pref);
  if (pick < 0) pick = tracks.findIndex((t) => t.lang.split("-")[0] === "ar");
  if (pick < 0) pick = tracks.findIndex((t) => t.lang.split("-")[0] === "en");
  if (pick < 0) pick = 0;
  sel.value = String(pick);
  loadSubtitleTrack(tracks[pick]);
}

async function loadSubtitleTrack(track) {
  subtitleCues = [];
  subtitleTrackUrl = track ? track.url : null;
  renderTranscript();
  if (!track) { $("subtitle-overlay").classList.add("hidden"); return; }
  try {
    const cues = await invoke("get_subtitle_cues", { url: track.url });
    if (subtitleTrackUrl !== track.url) return; // user switched meanwhile
    subtitleCues = cues || [];
    renderTranscript();
  } catch (e) {
    setStatus("تعذّر جلب الترجمة: " + e, true);
  }
}

function applySubtitleStyle() {
  const el = $("subtitle-overlay");
  el.style.fontSize = (O2().subtitles.fontSize || 22) + "px";
  el.style.color = O2().subtitles.color || "#ffffff";
  if (!O2().subtitles.enabled) el.classList.add("hidden");
}

function cueAt(time) {
  // Linear scan from a moving hint is plenty for cue counts here.
  for (const cue of subtitleCues) {
    if (time >= cue.start && time < cue.end) return cue;
    if (cue.start > time) break;
  }
  return null;
}

// SponsorBlock skip + subtitle overlay + seekbar fill, on timeupdate.
let lastSeekbarSecond = -1;
player.addEventListener("timeupdate", () => {
  const t = player.currentTime || 0;
  // #1 auto-skip
  if (O2().sponsorblock.enabled && sponsorSegments.length && !player.paused) {
    for (const seg of sponsorSegments) {
      if (t >= seg.start && t < seg.end - 0.4 && Math.abs(lastSkippedEnd - seg.end) > 0.01) {
        lastSkippedEnd = seg.end;
        const from = t;
        player.currentTime = seg.end + 0.05;
        showSkipNotice(seg, from);
        break;
      }
    }
  }
  // #2 subtitle overlay
  const overlay = $("subtitle-overlay");
  if (O2().subtitles.enabled && subtitleCues.length) {
    const cue = cueAt(t);
    if (cue) {
      if (overlay.textContent !== cue.text) overlay.textContent = cue.text;
      overlay.classList.remove("hidden");
    } else {
      overlay.classList.add("hidden");
    }
  } else {
    overlay.classList.add("hidden");
  }
  // Seekbar fill + chapter label (once per second is enough)
  const sec = Math.floor(t);
  if (sec !== lastSeekbarSecond) {
    lastSeekbarSecond = sec;
    updateSeekbarFill();
    updateChapterHighlight();
  }
});

function showSkipNotice(seg, fromTime) {
  const labels = Object.fromEntries(SB_CATEGORIES);
  const el = $("skip-notice");
  el.innerHTML = `تم تخطي: ${esc(labels[seg.category] || seg.category)} (${fmtDuration(seg.end - seg.start)})` +
    `<button class="mini" id="skip-undo">رجوع</button>`;
  el.classList.remove("hidden");
  $("skip-undo").addEventListener("click", () => {
    lastSkippedEnd = seg.end; // do not re-skip this segment right away
    player.currentTime = fromTime;
    el.classList.add("hidden");
  });
  if (skipNoticeTimer) clearTimeout(skipNoticeTimer);
  skipNoticeTimer = setTimeout(() => el.classList.add("hidden"), 6000);
}

// ---- Seekbar: chapters (#5) + preview (#11) ----
function renderSeekbar() {
  const wrap = $("seekbar-wrap");
  const o = O2();
  const show = !!currentVideo && (o.chapters.enabled || o.seekPreview.enabled ||
    o.subtitles.enabled || o.transcript.enabled);
  wrap.classList.toggle("hidden", !show);
  if (!show) return;
  const chapters = o.chapters.enabled && videoExtras ? videoExtras.chapters : [];
  const dur = (videoExtras && videoExtras.duration_seconds) || player.duration || 0;
  $("seekbar-chapters").innerHTML = dur > 0
    ? chapters.filter((c) => c.start > 0).map((c) =>
        `<div class="chapter-mark" style="left:${Math.min(100, c.start / dur * 100)}%"></div>`).join("")
    : "";
  $("chapters-toggle").classList.toggle("hidden", !chapters.length);
  renderChaptersList(chapters);
  updateSeekbarFill();
}

function updateSeekbarFill() {
  const dur = player.duration || 0;
  const t = player.currentTime || 0;
  $("seekbar-fill").style.width = dur > 0 ? Math.min(100, t / dur * 100) + "%" : "0";
  $("seekbar-time").textContent = dur > 0 ? `${fmtDuration(t)} / ${fmtDuration(dur)}` : "";
  const chapters = O2().chapters.enabled && videoExtras ? videoExtras.chapters : [];
  let current = null;
  for (const c of chapters) if (t >= c.start) current = c;
  $("chapter-current").textContent = current ? "الفصل: " + current.title : "";
}

function renderChaptersList(chapters) {
  const el = $("chapters-list");
  el.innerHTML = chapters.map((c, i) => `
    <div class="chapter-row" data-i="${i}" data-start="${c.start}">
      <span class="chapter-time">${fmtDuration(c.start)}</span>
      <span>${esc(c.title)}</span>
    </div>`).join("");
  el.querySelectorAll(".chapter-row").forEach((row) => {
    row.addEventListener("click", () => {
      player.currentTime = Number(row.dataset.start) + 0.05;
      player.play().catch(() => {});
    });
  });
}

function updateChapterHighlight() {
  const t = player.currentTime || 0;
  const chapters = O2().chapters.enabled && videoExtras ? videoExtras.chapters : [];
  let active = -1;
  chapters.forEach((c, i) => { if (t >= c.start) active = i; });
  document.querySelectorAll("#chapters-list .chapter-row").forEach((row, i) => {
    row.classList.toggle("active", i === active);
  });
  // Transcript active line
  if (!$("transcript-panel").classList.contains("hidden") && subtitleCues.length) {
    const cue = cueAt(t);
    document.querySelectorAll("#transcript-list .transcript-row").forEach((row) => {
      const on = cue && Number(row.dataset.start) === cue.start;
      if (on && !row.classList.contains("active")) {
        row.classList.add("active");
        if (!$("transcript-search").value) row.scrollIntoView({ block: "nearest" });
      } else if (!on) row.classList.remove("active");
    });
  }
}

player.addEventListener("loadedmetadata", () => { renderSeekbar(); updateSeekbarFill(); });
$("chapters-toggle").addEventListener("click", () => {
  $("chapters-list").classList.toggle("hidden");
  $("transcript-panel").classList.add("hidden");
});
$("transcript-toggle").addEventListener("click", () => {
  $("transcript-panel").classList.toggle("hidden");
  $("chapters-list").classList.add("hidden");
});
$("subtitle-lang").addEventListener("change", (e) => {
  const tracks = (videoExtras && videoExtras.subtitles) || [];
  const track = e.target.value === "" ? null : tracks[Number(e.target.value)];
  if (track) { O2().subtitles.lang = track.lang.split("-")[0]; o2Save(); syncFeaturesSettingsUI(); }
  loadSubtitleTrack(track);
});

// Seekbar click-to-seek + hover preview.
function seekbarRatio(e) {
  const rect = $("seekbar").getBoundingClientRect();
  return Math.min(1, Math.max(0, (e.clientX - rect.left) / rect.width));
}
$("seekbar").addEventListener("click", (e) => {
  const dur = player.duration || 0;
  if (dur > 0) player.currentTime = seekbarRatio(e) * dur;
});
$("seekbar").addEventListener("mousemove", (e) => {
  const preview = $("seekbar-preview");
  const dur = player.duration || (videoExtras && videoExtras.duration_seconds) || 0;
  if (!O2().seekPreview.enabled || !dur) { preview.classList.add("hidden"); return; }
  const ratio = seekbarRatio(e);
  const t = ratio * dur;
  const img = $("seekbar-preview-img");
  const sb = videoExtras && videoExtras.storyboard;
  if (sb && sb.sheets.length && sb.columns > 0 && sb.rows > 0) {
    // Storyboard sprite sheets: frames laid out columns x rows per sheet.
    const perSheet = sb.columns * sb.rows;
    const totalFrames = perSheet * sb.sheets.length;
    const frame = Math.min(totalFrames - 1, Math.floor(t / dur * totalFrames));
    const sheet = Math.floor(frame / perSheet);
    const within = frame % perSheet;
    const col = within % sb.columns;
    const row = Math.floor(within / sb.columns);
    img.style.backgroundImage = `url("${sb.sheets[sheet]}")`;
    img.style.backgroundSize = `${sb.columns * 100}% ${sb.rows * 100}%`;
    img.style.backgroundPosition =
      `${sb.columns > 1 ? col / (sb.columns - 1) * 100 : 0}% ${sb.rows > 1 ? row / (sb.rows - 1) * 100 : 0}%`;
  } else if (currentVideo && currentVideo.thumbnail_url) {
    // Best effort: no storyboard for this video — static thumbnail.
    img.style.backgroundImage = `url("${currentVideo.thumbnail_url}")`;
    img.style.backgroundSize = "cover";
    img.style.backgroundPosition = "center";
  } else {
    preview.classList.add("hidden");
    return;
  }
  const chapters = O2().chapters.enabled && videoExtras ? videoExtras.chapters : [];
  let chapter = null;
  for (const c of chapters) if (t >= c.start) chapter = c;
  $("seekbar-preview-label").textContent =
    fmtDuration(t) + (chapter ? " — " + chapter.title : "");
  preview.style.left = (ratio * 100) + "%";
  preview.classList.remove("hidden");
});
$("seekbar").addEventListener("mouseleave", () => {
  $("seekbar-preview").classList.add("hidden");
});

// ---- Transcript (#10) ----
function renderTranscript() {
  const list = $("transcript-list");
  const q = ($("transcript-search").value || "").trim().toLowerCase();
  if (!subtitleCues.length) {
    list.innerHTML = '<div class="empty">لا يوجد نص مكتوب لهذا الفيديو بعد — اختر لغة الترجمة أو جرّب فيديو آخر</div>';
    return;
  }
  const shown = subtitleCues
    .filter((c) => !q || c.text.toLowerCase().includes(q))
    .slice(0, 1500);
  list.innerHTML = shown.map((c) => {
    let text = esc(c.text);
    if (q) {
      const idx = c.text.toLowerCase().indexOf(q);
      if (idx >= 0) {
        text = esc(c.text.slice(0, idx)) + "<mark>" +
          esc(c.text.slice(idx, idx + q.length)) + "</mark>" +
          esc(c.text.slice(idx + q.length));
      }
    }
    return `<div class="transcript-row" data-start="${c.start}">
      <span class="transcript-time">${fmtDuration(c.start)}</span><span>${text}</span></div>`;
  }).join("") || '<div class="empty">لا توجد نتائج مطابقة في النص</div>';
  list.querySelectorAll(".transcript-row").forEach((row) => {
    row.addEventListener("click", () => {
      player.currentTime = Number(row.dataset.start) + 0.05;
      player.play().catch(() => {});
    });
  });
}
$("transcript-search").addEventListener("input", renderTranscript);

// ---- DeArrow (#3) + add-to-playlist button on cards ----
const DEARROW_KEY = "litube_dearrow_v1";
let dearrowCache = loadJSON(DEARROW_KEY, {});
let dearrowQueue = [];
let dearrowRunning = 0;
function dearrowPump() {
  while (dearrowRunning < 4 && dearrowQueue.length) {
    const job = dearrowQueue.shift();
    dearrowRunning++;
    job().finally(() => { dearrowRunning--; dearrowPump(); });
  }
}
async function applyDearrowToCards() {
  if (!O2().dearrow.enabled) return;
  if (!(await netPolicyAllows(O2().dearrow.policy))) return;
  const cards = document.querySelectorAll("#results .card");
  cards.forEach((card) => {
    const v = currentVideos[Number(card.dataset.i)];
    if (!v || card.dataset.dearrowDone === v.video_id) return;
    card.dataset.dearrowDone = v.video_id;
    const apply = (branding) => {
      if (!branding || !O2().dearrow.enabled) return;
      if (branding.title) {
        const titleEl = card.querySelector(".title");
        if (titleEl) titleEl.textContent = branding.title;
      }
      if (branding.thumbnail_url) {
        const img = card.querySelector(".thumb img");
        if (img) img.src = branding.thumbnail_url;
      }
    };
    const cached = dearrowCache[v.video_id];
    if (cached && Date.now() - cached.ts < 7 * 24 * 3600000) { apply(cached); return; }
    dearrowQueue.push(async () => {
      try {
        const branding = await invoke("dearrow_branding", { videoId: v.video_id });
        dearrowCache[v.video_id] = { ...branding, ts: Date.now() };
        // Keep the cache bounded (newest 500).
        const keys = Object.keys(dearrowCache);
        if (keys.length > 500) {
          keys.sort((a, b) => dearrowCache[a].ts - dearrowCache[b].ts)
            .slice(0, keys.length - 500)
            .forEach((k) => delete dearrowCache[k]);
        }
        saveJSON(DEARROW_KEY, dearrowCache);
        apply(branding);
      } catch (e) { /* DeArrow is best-effort */ }
    });
  });
  dearrowPump();
}

function injectCardButtons() {
  if (!O2().playlists.enabled) return;
  document.querySelectorAll("#results .card").forEach((card) => {
    const actions = card.querySelector(".actions");
    if (!actions || actions.querySelector(".pl-add-btn")) return;
    const btn = document.createElement("button");
    btn.className = "mini ghost pl-add-btn";
    btn.textContent = "＋ قائمة";
    btn.title = "إضافة إلى قائمة من قوائمي";
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      const v = currentVideos[Number(card.dataset.i)];
      if (v) choosePlaylistFor(v);
    });
    actions.appendChild(btn);
  });
}

// Re-apply card extras whenever the results grid is re-rendered.
new MutationObserver(() => { injectCardButtons(); applyDearrowToCards(); })
  .observe(resultsEl, { childList: true });

// ---- History (#27): storage (new — the app only had progress before),
// search + sort page ----
const HISTORY_KEY = "litube_history_v1";
let watchHistory = loadJSON(HISTORY_KEY, []);
if (!Array.isArray(watchHistory)) watchHistory = [];
function saveWatchHistory() { saveJSON(HISTORY_KEY, watchHistory); }
function recordHistory(video) {
  if (!O2().history.enabled || !video || !video.video_id) return;
  if (!/^[A-Za-z0-9_-]{11}$/.test(video.video_id)) return; // local/trim ids are not playable online
  const existing = watchHistory.find((h) => h.video_id === video.video_id);
  const entry = {
    video_id: video.video_id,
    title: video.title || (existing && existing.title) || "",
    channel_name: video.channel_name || (existing && existing.channel_name) || "",
    channel_id: video.channel_id || (existing && existing.channel_id) || null,
    thumbnail_url: video.thumbnail_url || (existing && existing.thumbnail_url) ||
      `https://i.ytimg.com/vi/${video.video_id}/hqdefault.jpg`,
    duration_seconds: video.duration_seconds || (existing && existing.duration_seconds) || null,
    ts: Date.now(),
    plays: (existing ? existing.plays || 1 : 0) + 1,
  };
  watchHistory = [entry, ...watchHistory.filter((h) => h.video_id !== video.video_id)].slice(0, 500);
  saveWatchHistory();
}
function renderHistory() {
  const list = $("history-list");
  const q = ($("history-search").value || "").trim().toLowerCase();
  const sort = $("history-sort").value;
  let items = watchHistory.filter((h) =>
    !q || (h.title || "").toLowerCase().includes(q) ||
    (h.channel_name || "").toLowerCase().includes(q));
  const by = {
    newest: (a, b) => b.ts - a.ts,
    oldest: (a, b) => a.ts - b.ts,
    title: (a, b) => (a.title || "").localeCompare(b.title || "", "ar"),
    channel: (a, b) => (a.channel_name || "").localeCompare(b.channel_name || "", "ar"),
    duration: (a, b) => (b.duration_seconds || 0) - (a.duration_seconds || 0),
  };
  items = items.slice().sort(by[sort] || by.newest);
  $("history-count").textContent = watchHistory.length
    ? `السجل: ${watchHistory.length} فيديو${q ? ` — المطابق للبحث: ${items.length}` : ""}`
    : "";
  list.innerHTML = items.length ? items.map((h, i) => `
    <div class="history-row" data-i="${i}">
      ${h.thumbnail_url ? `<img src="${esc(h.thumbnail_url)}" alt="" loading="lazy">` : ""}
      <div class="history-info">
        <div class="history-title">${esc(h.title)}</div>
        <div class="history-meta">${esc(h.channel_name)} • ${new Date(h.ts).toLocaleString("ar-EG")}${h.plays > 1 ? ` • شوهد ${h.plays} مرات` : ""}${h.duration_seconds ? " • " + fmtDuration(h.duration_seconds) : ""}</div>
      </div>
      <div class="row-actions">
        <button class="mini dl-btn" data-i="${i}">⬇ تنزيل</button>
        <button class="mini ghost pl-btn" data-i="${i}">＋ قائمة</button>
        <button class="mini ghost rm-btn" data-i="${i}" title="حذف من السجل">✕</button>
      </div>
    </div>`).join("")
    : '<div class="empty">لا يوجد شيء في السجل بعد — الفيديوهات التي تشاهدها ستظهر هنا</div>';
  list.querySelectorAll(".history-row").forEach((row) => {
    row.addEventListener("click", () => play(items[Number(row.dataset.i)]));
  });
  list.querySelectorAll(".dl-btn").forEach((btn) => btn.addEventListener("click", (e) => {
    e.stopPropagation(); downloadVideo(items[Number(btn.dataset.i)]);
  }));
  list.querySelectorAll(".pl-btn").forEach((btn) => btn.addEventListener("click", (e) => {
    e.stopPropagation(); choosePlaylistFor(items[Number(btn.dataset.i)]);
  }));
  list.querySelectorAll(".rm-btn").forEach((btn) => btn.addEventListener("click", (e) => {
    e.stopPropagation();
    const id = items[Number(btn.dataset.i)].video_id;
    watchHistory = watchHistory.filter((h) => h.video_id !== id);
    saveWatchHistory(); renderHistory();
  }));
}
$("history-search").addEventListener("input", renderHistory);
$("history-sort").addEventListener("change", renderHistory);
$("history-clear").addEventListener("click", () => {
  if (!watchHistory.length) return;
  watchHistory = [];
  saveWatchHistory(); renderHistory();
  setStatus("تم مسح سجل المشاهدة");
});

// ---- Own playlists (#28) ----
const MY_PLAYLISTS_KEY = "litube_my_playlists_v1";
let myPlaylists = loadJSON(MY_PLAYLISTS_KEY, []);
if (!Array.isArray(myPlaylists)) myPlaylists = [];
let openMyPlaylistId = null;
function saveMyPlaylists() { saveJSON(MY_PLAYLISTS_KEY, myPlaylists); }
function videoSnapshot(v) {
  return {
    video_id: v.video_id, title: v.title || "", channel_name: v.channel_name || "",
    channel_id: v.channel_id || null,
    thumbnail_url: v.thumbnail_url || `https://i.ytimg.com/vi/${v.video_id}/hqdefault.jpg`,
    duration_seconds: v.duration_seconds || null,
  };
}
function createMyPlaylist(name) {
  const pl = {
    id: "pl" + Date.now().toString(36) + Math.floor(Math.random() * 1e4),
    name: name.trim(), created: Date.now(), videos: [],
  };
  myPlaylists.unshift(pl);
  saveMyPlaylists();
  return pl;
}
function addToMyPlaylist(pl, video) {
  if (pl.videos.some((v) => v.video_id === video.video_id)) {
    setStatus(`«${video.title}» موجود بالفعل في قائمة «${pl.name}»`);
    return;
  }
  pl.videos.push(videoSnapshot(video));
  saveMyPlaylists();
  setStatus(`أُضيف إلى قائمة «${pl.name}» (${pl.videos.length} فيديو)`);
  if (openMyPlaylistId === pl.id) renderMyPlaylists();
}
function choosePlaylistFor(video) {
  if (!myPlaylists.length) {
    const pl = createMyPlaylist("المفضلة");
    addToMyPlaylist(pl, video);
    setStatus("أُنشئت قائمة «المفضلة» وأُضيف الفيديو إليها — عدّلها من تبويب «قوائمي»");
    return;
  }
  const dlg = $("link-dialog");
  $("link-dialog-title").textContent = "إضافة إلى قائمة";
  $("link-dialog-body").innerHTML =
    `<p>${esc(video.title)}</p>` +
    myPlaylists.map((pl, i) =>
      `<div class="feed-row"><button class="ghost pl-choice" data-i="${i}">＋ ${esc(pl.name)} (${pl.videos.length})</button></div>`).join("") +
    `<div class="feed-row"><input id="pl-new-name" type="text" placeholder="أو قائمة جديدة...">
     <button id="pl-new-create" class="ghost">إنشاء وإضافة</button></div>`;
  $("link-dialog-play").style.display = "none";
  $("link-dialog-download").style.display = "none";
  $("link-dialog-watchlater").style.display = "none";
  dlg.classList.remove("hidden");
  const close = () => {
    dlg.classList.add("hidden");
    $("link-dialog-play").style.display = "";
    $("link-dialog-download").style.display = "";
    $("link-dialog-watchlater").style.display = "";
  };
  $("link-dialog-cancel").onclick = close;
  dlg.querySelectorAll(".pl-choice").forEach((btn) => btn.addEventListener("click", () => {
    addToMyPlaylist(myPlaylists[Number(btn.dataset.i)], video);
    close();
  }));
  $("pl-new-create").addEventListener("click", () => {
    const name = $("pl-new-name").value.trim();
    if (!name) return;
    addToMyPlaylist(createMyPlaylist(name), video);
    close();
  });
}
function renderMyPlaylists() {
  const list = $("myplaylists-list");
  const detail = $("myplaylist-detail");
  const open = myPlaylists.find((p) => p.id === openMyPlaylistId);
  list.classList.toggle("hidden", !!open);
  detail.classList.toggle("hidden", !open);
  if (!open) {
    list.innerHTML = myPlaylists.length ? myPlaylists.map((pl, i) => `
      <div class="myplaylist-row" data-i="${i}">
        ${pl.videos[0] && pl.videos[0].thumbnail_url ? `<img src="${esc(pl.videos[0].thumbnail_url)}" alt="" loading="lazy">` : ""}
        <div class="myplaylist-info">
          <div class="myplaylist-name">${esc(pl.name)}</div>
          <div class="myplaylist-meta">${pl.videos.length} فيديو</div>
        </div>
        <div class="row-actions">
          <button class="mini play-btn" data-i="${i}">▶ تشغيل الكل</button>
          <button class="mini ghost dl-btn" data-i="${i}">⬇ تنزيل الكل</button>
        </div>
      </div>`).join("")
      : '<div class="empty">لا توجد قوائم بعد — أنشئ أول قائمة من الأعلى، أو اضغط «＋ قائمة» على أي فيديو</div>';
    list.querySelectorAll(".myplaylist-row").forEach((row) => {
      row.addEventListener("click", () => {
        openMyPlaylistId = myPlaylists[Number(row.dataset.i)].id;
        renderMyPlaylists();
      });
    });
    list.querySelectorAll(".play-btn").forEach((btn) => btn.addEventListener("click", (e) => {
      e.stopPropagation(); playMyPlaylist(myPlaylists[Number(btn.dataset.i)]);
    }));
    list.querySelectorAll(".dl-btn").forEach((btn) => btn.addEventListener("click", (e) => {
      e.stopPropagation();
      downloadWholePlaylist(myPlaylists[Number(btn.dataset.i)].videos, myPlaylists[Number(btn.dataset.i)].name);
    }));
    return;
  }
  $("myplaylist-title").textContent = `${open.name} — ${open.videos.length} فيديو`;
  const videosEl = $("myplaylist-videos");
  videosEl.innerHTML = open.videos.length ? open.videos.map((v, i) => `
    <div class="pl-row" data-i="${i}">
      <span class="pl-num">${i + 1}</span>
      ${v.thumbnail_url ? `<img src="${esc(v.thumbnail_url)}" alt="" loading="lazy">` : ""}
      <div class="pl-row-info">
        <div class="pl-row-title">${esc(v.title)}</div>
        <div class="pl-row-meta">${esc(v.channel_name)}${v.duration_seconds != null ? " • " + fmtDuration(v.duration_seconds) : ""}</div>
      </div>
      <div class="row-actions">
        <button class="mini ghost up-btn" data-i="${i}" title="نقل لأعلى">↑</button>
        <button class="mini ghost down-btn" data-i="${i}" title="نقل لأسفل">↓</button>
        <button class="mini ghost rm-btn" data-i="${i}" title="إزالة من القائمة">✕</button>
      </div>
    </div>`).join("")
    : '<div class="empty">القائمة فارغة — اضغط «＋ قائمة» على أي فيديو لإضافته هنا</div>';
  videosEl.querySelectorAll(".pl-row").forEach((row) => {
    row.addEventListener("click", () => {
      playlistQueue = open.videos.slice();
      playlistTitle = open.name;
      playFromPlaylist(Number(row.dataset.i));
    });
  });
  const move = (i, dir) => {
    const j = i + dir;
    if (j < 0 || j >= open.videos.length) return;
    [open.videos[i], open.videos[j]] = [open.videos[j], open.videos[i]];
    saveMyPlaylists(); renderMyPlaylists();
  };
  videosEl.querySelectorAll(".up-btn").forEach((b) => b.addEventListener("click", (e) => {
    e.stopPropagation(); move(Number(b.dataset.i), -1);
  }));
  videosEl.querySelectorAll(".down-btn").forEach((b) => b.addEventListener("click", (e) => {
    e.stopPropagation(); move(Number(b.dataset.i), 1);
  }));
  videosEl.querySelectorAll(".rm-btn").forEach((b) => b.addEventListener("click", (e) => {
    e.stopPropagation();
    open.videos.splice(Number(b.dataset.i), 1);
    saveMyPlaylists(); renderMyPlaylists();
  }));
}
function playMyPlaylist(pl) {
  if (!pl || !pl.videos.length) { setStatus("القائمة فارغة", true); return; }
  playlistQueue = pl.videos.slice();
  playlistTitle = pl.name;
  playFromPlaylist(0);
}
$("myplaylist-add").addEventListener("click", () => {
  const name = $("myplaylist-input").value.trim();
  if (!name) { setStatus("اكتب اسم القائمة أولاً", true); return; }
  createMyPlaylist(name);
  $("myplaylist-input").value = "";
  openMyPlaylistId = null;
  renderMyPlaylists();
  setStatus(`أُنشئت قائمة «${name}»`);
});
$("myplaylist-input").addEventListener("keydown", (e) => {
  if (e.key === "Enter") $("myplaylist-add").click();
});
$("myplaylist-back").addEventListener("click", () => {
  openMyPlaylistId = null; renderMyPlaylists();
});
$("myplaylist-playall").addEventListener("click", () => {
  playMyPlaylist(myPlaylists.find((p) => p.id === openMyPlaylistId));
});
$("myplaylist-downloadall").addEventListener("click", () => {
  const pl = myPlaylists.find((p) => p.id === openMyPlaylistId);
  if (pl) downloadWholePlaylist(pl.videos, pl.name);
});
$("myplaylist-rename").addEventListener("click", () => {
  const pl = myPlaylists.find((p) => p.id === openMyPlaylistId);
  if (!pl) return;
  const titleEl = $("myplaylist-title");
  titleEl.innerHTML = `<input id="myplaylist-rename-input" type="text" value="${esc(pl.name)}">
    <button id="myplaylist-rename-save" class="mini">حفظ الاسم</button>`;
  $("myplaylist-rename-save").addEventListener("click", () => {
    const name = $("myplaylist-rename-input").value.trim();
    if (name) { pl.name = name; saveMyPlaylists(); }
    renderMyPlaylists();
  });
  $("myplaylist-rename-input").focus();
});
$("myplaylist-delete").addEventListener("click", (e) => {
  const pl = myPlaylists.find((p) => p.id === openMyPlaylistId);
  if (!pl) return;
  if (e.target.dataset.confirm !== "1") {
    e.target.dataset.confirm = "1";
    e.target.textContent = "متأكد؟ اضغط تاني للحذف";
    setTimeout(() => { e.target.dataset.confirm = ""; e.target.textContent = "حذف القائمة"; }, 4000);
    return;
  }
  myPlaylists = myPlaylists.filter((p) => p.id !== pl.id);
  saveMyPlaylists();
  openMyPlaylistId = null;
  renderMyPlaylists();
  setStatus(`حُذفت قائمة «${pl.name}»`);
});

// ---- Download a whole playlist (#29) ----
async function downloadWholePlaylist(videos, label) {
  if (!O2().playlistDownload.enabled) return;
  const items = (videos || []).slice(0, 100);
  if (!items.length) { setStatus("القائمة فارغة — لا شيء لتنزيله", true); return; }
  setStatus(`جارٍ بدء تنزيل ${items.length} فيديو من «${label}»...`);
  let ok = 0;
  for (const v of items) {
    try {
      await invoke("start_download", {
        videoId: v.video_id, title: v.title, channelName: v.channel_name || "",
        channelId: v.channel_id || null, thumbnailUrl: v.thumbnail_url || null,
        quality: channelQualityFor(v), trimStart: null, trimEnd: null,
        ...order2CodecArgs(),
      });
      ok++;
    } catch (e) { /* أكمل الباقي */ }
    setStatus(`تنزيل قائمة «${label}»: بدأ ${ok} من ${items.length}...`);
  }
  setStatus(`بدأ تنزيل ${ok} من ${items.length} فيديو من قائمة «${label}» — تابع التقدم من تبويب التنزيلات`);
}
$("playlist-downloadall").addEventListener("click", () => {
  downloadWholePlaylist(playlistQueue, playlistTitle || "قائمة التشغيل");
});

// ---- Google sync (#31) ----
const SYNC_PUSHED_KEY = "litube_sync_pushed_v1";
let syncPushed = loadJSON(SYNC_PUSHED_KEY, { channels: [], videos: [] });
if (!syncPushed.channels) syncPushed = { channels: [], videos: [] };
let syncRunning = false;
async function runSync(manual) {
  const o = O2();
  const statusEl2 = $("o2-sync-status");
  const say = (msg) => { if (statusEl2) statusEl2.textContent = msg; if (manual) setStatus(msg); };
  if (!o.sync.enabled) { say("فعّل المزامنة أولاً من هذا القسم"); return; }
  if (syncRunning) return;
  if (!authState.signed_in) { say("سجّل الدخول بحساب Google أولاً من زر «تسجيل الدخول» بالأعلى"); return; }
  if (!(await netPolicyAllows(o.sync.policy))) {
    say("المزامنة متوقفة حسب سياسة الشبكة الحالية (اتصال محدود)");
    return;
  }
  syncRunning = true;
  say("جارٍ المزامنة مع حساب Google...");
  try {
    const pull = await invoke("sync_pull");
    let addedSubs = 0, addedWl = 0, addedHist = 0;
    for (const ch of pull.subscriptions || []) {
      if (!syncPushed.channels.includes(ch.channel_id)) syncPushed.channels.push(ch.channel_id);
      if (!subs.some((s) => s.channel_id === ch.channel_id)) {
        subs.push({ channel_id: ch.channel_id, title: ch.title });
        addedSubs++;
      }
    }
    if (addedSubs) { saveSubs(); renderChannels(); }
    for (const v of pull.watch_later || []) {
      if (!syncPushed.videos.includes(v.video_id)) syncPushed.videos.push(v.video_id);
      if (!watchLater.some((w) => w.video_id === v.video_id)) {
        watchLater.push(videoSnapshot(v));
        addedWl++;
      }
    }
    if (addedWl) { saveWatchLater(); updateWlCount(); }
    for (const v of pull.history || []) {
      if (!watchHistory.some((h) => h.video_id === v.video_id)) {
        watchHistory.push({
          ...videoSnapshot(v),
          ts: v.added_at ? Date.parse(v.added_at) || Date.now() : Date.now(),
          plays: 1,
        });
        addedHist++;
      }
    }
    if (addedHist) {
      watchHistory.sort((a, b) => b.ts - a.ts);
      watchHistory = watchHistory.slice(0, 500);
      saveWatchHistory();
    }
    // Push what the account does not have yet (not pushed before).
    const pushChannels = subs.map((s) => s.channel_id)
      .filter((id) => id && !syncPushed.channels.includes(id)).slice(0, 50);
    const pushVideos = watchLater.map((w) => w.video_id)
      .filter((id) => !syncPushed.videos.includes(id)).slice(0, 50);
    let pushNote = "";
    if (pushChannels.length || pushVideos.length) {
      const push = await invoke("sync_push", {
        channelIds: pushChannels, watchLaterVideoIds: pushVideos,
      });
      // Mark only successful items as pushed, so failures retry on
      // the next sync but quota is not burned re-pushing successes.
      const failed = new Set((push.errors || []).map((e) => e.split(" ")[1]));
      syncPushed.channels.push(...pushChannels.filter((id) => !failed.has(id)));
      syncPushed.videos.push(...pushVideos.filter((id) => !failed.has(id)));
      pushNote = ` — رُفع للحساب: ${push.subscriptions_added} اشتراك، ${push.watch_later_added} شاهد لاحقاً`;
      if (push.errors && push.errors.length) {
        pushNote += ` (تعذّر ${push.errors.length}: ${push.errors[0]})`;
      }
    }
    saveJSON(SYNC_PUSHED_KEY, syncPushed);
    let msg = `اكتملت المزامنة: وصل من الحساب ${addedSubs} اشتراك جديد، ${addedWl} شاهد لاحقاً، ${addedHist} من السجل${pushNote}`;
    const wlBlocked = (pull.errors || []).some((e) => e.startsWith("watch_later") || e.startsWith("history"));
    if (wlBlocked) {
      msg += " — ملحوظة: يوتيوب يمنع قراءة «شاهد لاحقاً»/السجل عبر واجهته الرسمية، فلم يصلا من الحساب (الاشتراكات تُزامَن فعلياً).";
    } else if (pull.errors && pull.errors.length) {
      msg += " — أخطاء: " + pull.errors.join("؛ ");
    }
    say(msg);
  } catch (e) {
    say("تعذّرت المزامنة: " + e);
  } finally {
    syncRunning = false;
  }
}

// ---- Paste / drag a YouTube link (#32) ----
function parseYouTubeLink(text) {
  const t = String(text || "").trim();
  if (!t) return null;
  const playlistMatch = t.match(/[?&]list=([A-Za-z0-9_-]+)/);
  const playlistId = playlistMatch ? playlistMatch[1] : null;
  const patterns = [
    /[?&]v=([A-Za-z0-9_-]{11})/,
    /youtu\.be\/([A-Za-z0-9_-]{11})/,
    /youtube\.com\/(?:shorts|live|embed|v)\/([A-Za-z0-9_-]{11})/,
  ];
  for (const re of patterns) {
    const m = t.match(re);
    if (m) return { videoId: m[1], playlistId };
  }
  if (/^[A-Za-z0-9_-]{11}$/.test(t)) return { videoId: t, playlistId: null };
  if (playlistId && /youtube\.com|youtu\.be/.test(t)) return { videoId: null, playlistId };
  return null;
}
let linkDialogVideo = null;
async function openLinkDialog(parsed) {
  const dlg = $("link-dialog");
  $("link-dialog-play").style.display = "";
  $("link-dialog-download").style.display = "";
  $("link-dialog-watchlater").style.display = "";
  if (!parsed.videoId && parsed.playlistId) {
    dlg.classList.add("hidden");
    openPlaylist({ playlist_id: parsed.playlistId, title: "قائمة تشغيل", channel_name: "" });
    return;
  }
  linkDialogVideo = {
    video_id: parsed.videoId, title: "فيديو يوتيوب", channel_name: "",
    channel_id: null,
    thumbnail_url: `https://i.ytimg.com/vi/${parsed.videoId}/hqdefault.jpg`,
    duration_seconds: null,
  };
  $("link-dialog-title").textContent = "رابط يوتيوب";
  $("link-dialog-body").innerHTML =
    `<img src="${esc(linkDialogVideo.thumbnail_url)}" alt="">
     <p id="link-dialog-meta">جارٍ جلب بيانات الفيديو...</p>`;
  dlg.classList.remove("hidden");
  try {
    const extras = await invoke("get_video_extras", { videoId: parsed.videoId });
    if (!linkDialogVideo || linkDialogVideo.video_id !== parsed.videoId) return;
    linkDialogVideo.title = extras.title || linkDialogVideo.title;
    linkDialogVideo.channel_name = extras.channel_name || "";
    linkDialogVideo.channel_id = extras.channel_id || null;
    linkDialogVideo.duration_seconds = extras.duration_seconds
      ? Math.round(extras.duration_seconds) : null;
    if (extras.thumbnail_url) linkDialogVideo.thumbnail_url = extras.thumbnail_url;
    $("link-dialog-body").innerHTML =
      `<img src="${esc(linkDialogVideo.thumbnail_url)}" alt="">
       <p><b>${esc(linkDialogVideo.title)}</b></p>
       <p class="muted">${esc(linkDialogVideo.channel_name)}${linkDialogVideo.duration_seconds ? " • " + fmtDuration(linkDialogVideo.duration_seconds) : ""}</p>`;
  } catch (e) {
    const meta = $("link-dialog-meta");
    if (meta) meta.textContent = "تعذّر جلب البيانات — يمكنك التشغيل أو التنزيل مباشرة.";
  }
}
function closeLinkDialog() {
  $("link-dialog").classList.add("hidden");
  linkDialogVideo = null;
}
$("link-dialog-cancel").addEventListener("click", closeLinkDialog);
$("link-dialog-play").addEventListener("click", () => {
  if (linkDialogVideo) { const v = linkDialogVideo; closeLinkDialog(); play(v); }
});
$("link-dialog-download").addEventListener("click", () => {
  if (linkDialogVideo) { const v = linkDialogVideo; closeLinkDialog(); downloadVideo(v); }
});
$("link-dialog-watchlater").addEventListener("click", () => {
  if (linkDialogVideo) { toggleWatchLater(linkDialogVideo); closeLinkDialog(); }
});
document.addEventListener("paste", (e) => {
  if (!O2().linkOpen.enabled) return;
  const target = e.target;
  if (target && (target.tagName === "INPUT" || target.tagName === "TEXTAREA" || target.isContentEditable)) return;
  const text = e.clipboardData && e.clipboardData.getData("text");
  const parsed = parseYouTubeLink(text);
  if (parsed) { e.preventDefault(); openLinkDialog(parsed); }
});
document.addEventListener("dragover", (e) => {
  if (!O2().linkOpen.enabled) return;
  e.preventDefault();
  document.body.classList.add("o2-dragging");
});
document.addEventListener("dragleave", (e) => {
  if (!e.relatedTarget) document.body.classList.remove("o2-dragging");
});
document.addEventListener("drop", (e) => {
  document.body.classList.remove("o2-dragging");
  if (!O2().linkOpen.enabled) return;
  const text = e.dataTransfer &&
    (e.dataTransfer.getData("text/uri-list") || e.dataTransfer.getData("text"));
  const parsed = parseYouTubeLink(text);
  if (parsed) { e.preventDefault(); openLinkDialog(parsed); }
});
// Header button: paste a link manually (same dialog).
(function addLinkButton() {
  const btn = document.createElement("button");
  btn.id = "link-open-btn";
  btn.className = "ghost";
  btn.textContent = "🔗 رابط";
  btn.title = "الصق رابط يوتيوب لتشغيله أو تنزيله";
  $("search-btn").after(btn);
  btn.addEventListener("click", () => {
    if (!O2().linkOpen.enabled) {
      setStatus("فعّل «فتح رابط يوتيوب باللصق أو السحب» من الإعدادات ← ميزات جديدة", true);
      return;
    }
    const dlg = $("link-dialog");
    $("link-dialog-title").textContent = "فتح رابط يوتيوب";
    $("link-dialog-body").innerHTML =
      `<div class="feed-row"><input id="link-manual-input" type="text"
        placeholder="الصق رابط الفيديو هنا..." autocomplete="off" style="flex:1">
       <button id="link-manual-go">فتح</button></div>`;
    $("link-dialog-play").style.display = "none";
    $("link-dialog-download").style.display = "none";
    $("link-dialog-watchlater").style.display = "none";
    dlg.classList.remove("hidden");
    const go = () => {
      const parsed = parseYouTubeLink($("link-manual-input").value);
      if (!parsed) { setStatus("هذا ليس رابط يوتيوب صالحاً", true); return; }
      openLinkDialog(parsed);
    };
    $("link-manual-go").addEventListener("click", go);
    $("link-manual-input").addEventListener("keydown", (e) => { if (e.key === "Enter") go(); });
    $("link-manual-input").focus();
  });
})();

// ---- Tabs + player-change detection + init ----
$("tab-history").addEventListener("click", () => showView("history"));
$("tab-myplaylists").addEventListener("click", () => showView("myplaylists"));

let lastSeenVideoId = null;
setInterval(() => {
  const id = currentVideo ? currentVideo.video_id : null;
  if (id === lastSeenVideoId) return;
  lastSeenVideoId = id;
  if (!id) {
    extrasVideoId = null;
    sponsorSegments = [];
    subtitleCues = [];
    $("subtitle-overlay").classList.add("hidden");
    $("seekbar-wrap").classList.add("hidden");
    return;
  }
  recordHistory(currentVideo);
  // Local downloads have no online extras (and trim ids are not video ids).
  setTimeout(() => {
    if (currentVideo && currentVideo.video_id === id && !isLocalPlayback()) {
      loadPlayerExtras(currentVideo);
    } else {
      renderSeekbar();
    }
  }, 1200);
}, 700);

buildFeaturesSettings();
applyFeatureToggles();
applySubtitleStyle();
injectCardButtons();
applyDearrowToCards();
// Autostart checkbox mirrors the real registry state (default off).
invoke("get_autostart").then((enabled) => {
  O2().autostart = !!enabled;
  o2Save();
  syncFeaturesSettingsUI();
}).catch(() => {});
// Auto-sync on open, once auth state has had a chance to load.
setTimeout(() => {
  if (O2().sync.enabled && O2().sync.auto) runSync(false);
}, 4000);
