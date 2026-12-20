# LiTube Windows

LiTube for Windows — a Rust desktop YouTube client.

**LiTube لنظام ويندوز — عميل يوتيوب لسطح المكتب مكتوب بلغة Rust.**

## صور توضيحية / Screenshots (illustrative)

> **ملاحظة:** الصور دي صور توضيحية للواجهة، مش لقطات حقيقية من البرنامج — البرنامج ويندوز ومش بيشتغل في بيئة التطوير، فاتعملت الصور دي لتوضيح شكل الواجهة.

### الرئيسية — التوصيات والبحث
![الرئيسية](docs/screenshots/home.png)

### المشغّل والتعليقات
![المشغّل والتعليقات](docs/screenshots/player.png)

### التنزيلات وشاهد لاحقاً
![التنزيلات وشاهد لاحقاً](docs/screenshots/downloads.png)

### تسجيل الدخول بالكود
![تسجيل الدخول بالكود](docs/screenshots/signin.png)

## What v6.1 adds / ماذا تضيف النسخة 6.1

- **Glass design (التصميم الزجاجي)** — تصميم بديل بجانب التصميم الحالي: لوحات وبطاقات شفافة مصنفرة (زجاجية) فوق خلفية متدرّجة، في الشريط العلوي والتبويبات وبطاقات الفيديو وشرائح القنوات والتنزيلات والإعدادات وشريط المشغّل. من **الإعدادات ← المظهر ← التصميم**: «الحالي» (الافتراضي، زي ما هو بالظبط) أو «زجاجي»، ويتطبّق فوراً من غير إعادة تشغيل، وبيشتغل مع المظهر الداكن والفاتح، واختيارك محفوظ ويدخل في النسخة الاحتياطية للإعدادات.

## What v5.1 adds / ماذا تضيف النسخة 5.1

- **Downloads grouped by channel (التنزيلات مجمّعة حسب القناة)** — تبويب "التنزيلات" يعرض كل قناة في صف واحد: صورتها واسمها وعدد فيديوهاتها المنزّلة. اضغط على صورة القناة لفتح نافذة منفصلة فيها فيديوهات القناة دي بس، مع زر رجوع.
- **Offline channel logos (صور القنوات من غير إنترنت)** — صورة كل قناة تُحفظ على الجهاز عند أول ظهور لها وهي متصلة، وتظهر بعدها حتى من غير إنترنت في تبويب التنزيلات وفي نافذة القناة. ولو مفيش صورة، تظهر دائرة بالحرف الأول من اسم القناة.
- **Thumbnail retention (الاحتفاظ بالصور المصغّرة)** — كل فيديو منزّل يحتفظ بصورته المصغّرة على الجهاز، فتظهر في قايمة التنزيلات حتى لو حُذف ملف الفيديو نفسه من خارج البرنامج. الكاش محدود بـ 64 ميجابايت، والأقدم يُحذف أولاً عند الامتلاء. وحذف فيديو من داخل البرنامج يحذف صورته المصغّرة معه.
- **Video links (روابط الفيديوهات)** — معرّف الفيديو محفوظ أصلاً في سجل التنزيلات، فالرابط `youtube.com/watch?v=<id>` متاح من غير أي تغيير.

## What v5 adds / ماذا تضيف النسخة 5

- **Combined Subscriptions feed (فيد اشتراكات موحّد)** — تبويب "الاشتراكات" يعرض فيديوهات كل قنواتك في فيد واحد مرتب حسب الأحدث، ويُحمّل تلقائياً عند فتح التبويب، مع زر "تحديث الفيد".
- **Period filter, search & hide-watched (فلتر الفترة والبحث وإخفاء المقروءة)** — فلتر الفترة (الكل / 3 أيام / 7 أيام / 14 يوم / 30 يوم / مخصص من 1 إلى 90 يوم)، وبحث داخل الفيد (بالعنوان واسم القناة)، وخيار إخفاء الفيديوهات المقروءة — وكلها محفوظة.
- **New-video badges & unread count (شارات الجديد وعدد غير المقروء)** — كل قناة تعرض "• N جديد" للفيديوهات المنشورة منذ آخر مرة فتحت فيها الفيد، وسطر تحت الفلاتر يعرض "X فيديو غير مقروء من أصل Y".
- **Mark as read (تحديد كمقروء)** — زر "تحديد الكل كمقروء" للفيديوهات المعروضة، أو حدّد فيديوهات بنفسك بزر "تحديد" ثم "تحديد كمقروء"، أو حدّد فترة بتاريخين (من / إلى) وعلّم كل فيديوهاتها كمقروءة. المقروء = في قايمة المقروءة أو مشاهدة 90% فأكثر.
- **Pin & snooze channels (تثبيت وإيقاف مؤقت للقنوات)** — زر 📌 يثبّت القناة في أول القايمة، وزر 🕐 يوقفها مؤقتاً 7 أو 30 يوم (تختفي من الفيد ومن عدّادات المجموعات) مع "إنهاء" لإلغاء الإيقاف قبل موعده.
- **Oldest-first & play all unread (الأقدم أولًا وتشغيل كل غير المقروء)** — ترتيب الأقدم أولًا (محفوظ)، وزر "تشغيل كل غير المقروء" يشغّل حتى 50 فيديو بالترتيب الحالي في قائمة تشغيل.
- **Download all unread & per-channel quality (تنزيل كل غير المقروء وجودة لكل قناة)** — زر "تنزيل كل غير المقروء" ينزّل حتى 50 فيديو بجودة كل قناة، وكل قناة لها قائمة جودة خاصة بها (تلقائي / 144p حتى 2160p) تُستخدم في كل تنزيلاتها.
- **Channel groups (مجموعات القنوات)** — أنشئ مجموعات واحذفها من "إدارة المجموعات"، واختر مجموعة لكل قناة من قائمتها، وصفِّ الفيد بمجموعة من شرائح "الكل" وأسماء المجموعات.

## What v4 adds (final version) / ماذا تضيف النسخة 4 (النهائية)

- **Code sign-in (تسجيل الدخول بالكود)** — زي الليTube على الأندرويد: اضغط "تسجيل الدخول" في الأعلى، افتح **youtube.com/activate** على تليفونك أو الكمبيوتر واكتب الكود اللي يظهر لك. من غير اسم مستخدم ولا كلمة مرور. بعد الدخول يظهر اسم قناتك وصورتك في الأعلى، وفي زر "تسجيل الخروج".
- **Personal recommendations (توصيات لك)** — تبويب "الرئيسية" يعرض فيديوهات مقترحة لحسابك بعد تسجيل الدخول.
- **Posting comments (كتابة التعليقات)** — بعد تسجيل الدخول يظهر صندوق كتابة تعليق فوق التعليقات تحت المشغّل، وزر "نشر التعليق".

## What v3 adds / ماذا تضيف النسخة 3

- **Comments (التعليقات)** — تعليقات الفيديو تحت المشغّل (الكاتب، الصورة، النص، عدد الإعجابات، وقت النشر)، مع زر "المزيد من التعليقات" و"عرض الردود" لكل تعليق.
- **Playlists (قوائم التشغيل)** — قوائم تشغيل القناة من صفحة القناة؛ افتح أي قائمة وشغّل فيديوهاتها بالترتيب (زر "تشغيل الكل"، والتشغيل التلقائي للفيديو التالي).
- **Channel pages (صفحات القنوات)** — اضغط على اسم أي قناة (في بطاقة فيديو أو تحت المشغّل أو في الاشتراكات) لفتح صفحتها: الصورة والاسم وعدد المشتركين والوصف وفيديوهاتها وقوائم تشغيلها.

## What v2 adds / ماذا تضيف النسخة 2

- **Downloads (التنزيلات)** — نزّل أي فيديو على الجهاز (زر ⬇ تنزيل على بطاقة الفيديو أو من المشغّل)، وتابع التقدم من تبويب التنزيلات، وشغّل الفيديوهات المنزّلة من غير إنترنت. ملفات التنزيل في مجلد `Downloads\LiTube`.
- **Watch Later (شاهد لاحقاً)** — احفظ فيديو في قايمة شاهد لاحقاً (زر ⏰ على بطاقة الفيديو أو من المشغّل) وافتح القايمة من التبويب الخاص بها.
- **Watch progress (تقدّم المشاهدة)** — يتذكّر موضع التشغيل لكل فيديو ويكمل من حيث توقفت عند إعادة فتحه، مع شريط تقدّم على الصور المصغّرة وشارة "✓ شوهد" للفيديوهات المكتملة.
- **Quality selection (اختيار الجودة)** — اختر الجودة من المشغّل (تلقائي / 360p / 720p) حسب ما يوفّره الفيديو. ملاحظة: يوتيوب لا يوفّر ملفاً مدمجاً واحداً بجودة 1080p — الجودات الأعلى من 720p صوت وفيديو منفصلان، والمشغّل المدمج يحتاج ملفاً واحداً، لذلك أعلى جودة معروضة هي 720p.

## What v1 does / ماذا تفعل النسخة 1

- **Search YouTube** — بحث في يوتيوب (من غير تسجيل دخول).
- **Play videos without ads** — تشغيل الفيديوهات من غير إعلانات (رابط مباشر للفيديو).
- **Subscriptions feed** — خلاصة الاشتراكات: أضف قناة برابطها أو `@الاسم` أو معرّفها (UC...)، وشاهد أحدث فيديوهاتها من خلاصة RSS العامة.

No Google sign-in is required in v1. لا حاجة لتسجيل الدخول إلى Google.

## How to run / التشغيل

Download the installer from the **Releases** page (`LiTube.Windows_6.1.0_x64_en-US.msi`) and run it — or run `litube-windows.exe` directly (no install).

حمّل المثبّت (ملف MSI) من صفحة Releases وشغّله — أو شغّل `litube-windows.exe` مباشرة من غير تثبيت.

## How it works / كيف يعمل

- Search uses YouTube's Innertube API (WEB client) — no API key needed.
- Playback uses a direct stream URL: Innertube first, then a bundled `yt-dlp` sidecar (Android player client) as fallback. The video plays in the built-in player — no ads, no YouTube page.
- Subscriptions use public YouTube channel RSS feeds (`youtube.com/feeds/videos.xml`) as a fallback; channel pages use the Innertube browse API (header, videos, playlists tab).
- Subscriptions are stored locally on your machine (browser localStorage inside the app).
- Downloads use the bundled `yt-dlp` sidecar (`best[ext=mp4]/best`) into `Downloads\LiTube`; a small JSON registry in the app data dir tracks status and progress. Downloaded videos play offline through the app's asset protocol. Each channel can cap its own download quality (per-channel setting in the Subscriptions tab), applied as `best[height<=H][ext=mp4]/best[height<=H]`.
- Watch Later and watch progress are stored locally (localStorage inside the app).
- Quality selection re-requests the stream at the chosen max height (360p/720p). YouTube offers no single-file muxed format above 720p, so 1080p is not offered as a streaming quality.
- Comments use the Innertube `next` API (WEB client): the comment list comes as view models whose data lives in the response's `frameworkUpdates` entity payloads; replies load through their own continuation token. The ANDROID client returns a 400 for comments, and yt-dlp comment extraction is blocked by YouTube's bot check in some environments — so the native WEB path is the one used.
- Playlists and channel pages use the Innertube `browse` API; video/playlist cards are parsed from the new `lockupViewModel` format.
- Sign-in uses the OAuth 2.0 device flow with the public YouTube TV client (the same client LiTube on Android uses): the app requests a device code from Google and shows a user code; the user enters it at youtube.com/activate. Tokens are stored in the app data dir (`auth.json`) and refreshed automatically. No username or password is ever asked for. The home feed is the Innertube `browse` call for `FEwhat_to_watch` with the access token; posting a comment uses Innertube `comment/create_comment` with the `createCommentParams` taken from the signed-in `/next` response for that video.

## Not in v4 yet / ليس في النسخة 4 بعد

- Some videos may not play if no direct stream URL is available (v4 shows an error in that case).
- Some videos have comments disabled — v4 shows "التعليقات غير متاحة لهذا الفيديو" in that case.
- The full sign-in, home feed and comment posting could only be verified once a real Google account signs in on a machine — the device-code request itself was verified live, but entering the code at youtube.com/activate needs a real account.

## Build

```sh
cargo tauri build   # from the app/ directory (Windows)
```

The GitHub Actions workflow (`.github/workflows/build.yml`) builds on `windows-latest` on every push to `main` and on version tags (`v*`), and creates a GitHub Release with the installer on tags.

`yt-dlp.exe` (the stream-URL extractor sidecar) is downloaded by the workflow at build time and bundled as a resource — it is not committed to the repo.
