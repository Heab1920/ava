package com.heab1920.ava
import android.content.Context
import android.os.Build
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/** Theme mode chosen in Settings. SYSTEM follows the phone. */
enum class ThemeMode { SYSTEM, DARK, LIGHT }
/** UI language. Only the text changes; the layout keeps the same left/right order in both. */
enum class UiLang { FA, EN }

/**
 * Speed / accuracy profile. TinyASR's knobs for a recorded file are the beam width of its full-context pass
 * and the strength of context biasing (personal dictionary). The three profiles sit far apart on both:
 *  FAST      greedy decoding (beam 1), no biasing: several times faster than ACCURATE.
 *  BALANCED  beam 3 with the personal dictionary.
 *  ACCURATE  beam 8 (the engine's maximum) with the personal dictionary: slowest, fewest mistakes.
 */
enum class Quality(val beam: Int, val useDictionary: Boolean) { FAST(1, false), BALANCED(3, true), ACCURATE(8, true) }

/** Accent colors. DYNAMIC takes the phone's wallpaper colors (Material You, Android 12+). */
enum class Accent(val darkMain: Long, val darkSecond: Long, val lightMain: Long, val lightSecond: Long) {
    DYNAMIC(0, 0, 0, 0),
    OCEAN(0xFF3B9BFF, 0xFF22D3EE, 0xFF1570EF, 0xFF0E7490),
    VIOLET(0xFFA78BFA, 0xFFF0ABFC, 0xFF7C3AED, 0xFFC026D3),
    EMERALD(0xFF34D399, 0xFFA3E635, 0xFF059669, 0xFF4D7C0F),
    ROSE(0xFFFB7185, 0xFFFDBA74, 0xFFE11D48, 0xFFEA580C),
    AMBER(0xFFFBBF24, 0xFFFB923C, 0xFFB45309, 0xFFC2410C);
    companion object { val dynamicSupported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S }
}

data class Palette(
    val dark: Boolean,
    val bg: Color, val bgTop: Color, val bgBottom: Color,
    val card: Color, val card2: Color, val border: Color,
    val fg: Color, val muted: Color,
    val blue: Color, val cyan: Color,
    val track: Color, val nav: Color,
    val danger: Color, val okBg: Color, val ok: Color,
    val onAccent: Color,
)

/** Builds the app palette from light/dark and two accent colors; backgrounds and cards take a faint tint of the accent. */
fun buildPalette(dark: Boolean, main: Color, second: Color): Palette = if (dark) {
    val base = Color(0xFF050B1A)
    Palette(
        dark = true,
        bg = lerp(base, main, .05f), bgTop = lerp(Color(0xFF07122A), main, .12f), bgBottom = lerp(Color(0xFF02050F), second, .05f),
        card = lerp(Color(0xFF0B1630), main, .07f), card2 = lerp(Color(0xFF0F1D3B), main, .12f), border = lerp(Color(0xFF1C3358), main, .25f),
        fg = Color.White, muted = Color(0xFF9AAFCB),
        blue = main, cyan = second,
        track = lerp(Color(0xFF22385C), main, .25f), nav = lerp(Color(0xFF060E22), main, .06f),
        danger = Color(0xFFFF6B81), okBg = Color(0xFF0E3B2E), ok = Color(0xFF34D399),
        onAccent = if (main.luminance() > .55f) Color(0xFF0B1730) else Color.White,
    )
} else {
    Palette(
        dark = false,
        bg = lerp(Color(0xFFF5F7FB), main, .04f), bgTop = lerp(Color.White, main, .08f), bgBottom = lerp(Color(0xFFECF1F8), second, .06f),
        card = Color.White, card2 = lerp(Color.White, main, .04f), border = lerp(Color(0xFFD9E2EF), main, .18f),
        fg = Color(0xFF0B1730), muted = Color(0xFF5A6B85),
        blue = main, cyan = second,
        track = lerp(Color(0xFFD4DEEC), main, .2f), nav = Color.White,
        danger = Color(0xFFD92D4B), okBg = Color(0xFFD1FAE5), ok = Color(0xFF047857),
        onAccent = Color.White,
    )
}

private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

/** App-wide settings, kept in SharedPreferences and exposed as Compose state so every screen updates at once. */
object AvaPrefs {
    private const val FILE = "ava_prefs"
    var theme by mutableStateOf(ThemeMode.SYSTEM)
    var lang by mutableStateOf(UiLang.FA)
    var quality by mutableStateOf(Quality.BALANCED)
    var accent by mutableStateOf(if (Accent.dynamicSupported) Accent.DYNAMIC else Accent.OCEAN)
    /** Personal dictionary: words the user corrected. Fed to TinyASR as context biasing on the next files. */
    val dictionary = mutableStateListOf<String>()
    /** Check GitHub for a new version once a day. */
    var autoUpdateCheck by mutableStateOf(true)
    /** Resolved palette (set by AvaApp from theme, accent and system setting). */
    var pal by mutableStateOf(buildPalette(true, Color(Accent.OCEAN.darkMain), Color(Accent.OCEAN.darkSecond)))

    private var loaded = false
    fun load(ctx: Context) {
        if (loaded) return; loaded = true
        val p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        theme = runCatching { ThemeMode.valueOf(p.getString("theme", "SYSTEM")!!) }.getOrDefault(ThemeMode.SYSTEM)
        lang = runCatching { UiLang.valueOf(p.getString("lang", "FA")!!) }.getOrDefault(UiLang.FA)
        quality = runCatching { Quality.valueOf(p.getString("quality", "BALANCED")!!) }.getOrDefault(Quality.BALANCED)
        accent = runCatching { Accent.valueOf(p.getString("accent", accent.name)!!) }.getOrDefault(accent)
        if (accent == Accent.DYNAMIC && !Accent.dynamicSupported) accent = Accent.OCEAN
        autoUpdateCheck = p.getBoolean("autoUpdate", true)
        dictionary.clear()
        p.getString("dict", "")!!.split('\n').filter { it.isNotBlank() }.forEach { dictionary += it }
    }
    fun save(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("theme", theme.name).putString("lang", lang.name).putString("quality", quality.name)
            .putString("accent", accent.name).putBoolean("autoUpdate", autoUpdateCheck)
            .putString("dict", dictionary.joinToString("\n"))
            .apply()
    }
    fun addToDictionary(ctx: Context, word: String) {
        val w = word.trim()
        if (w.isEmpty() || dictionary.any { it == w }) return
        dictionary.add(0, w)
        while (dictionary.size > 300) dictionary.removeAt(dictionary.lastIndex)
        save(ctx)
    }
    fun removeFromDictionary(ctx: Context, word: String) { dictionary.remove(word); save(ctx) }
    val fa: Boolean get() = lang == UiLang.FA
    val s: Strings get() = if (fa) FaStrings else EnStrings
}

// Short accessors used across the UI. They read Compose state, so screens recompose when the theme changes.
val Bg: Color get() = AvaPrefs.pal.bg
val Card: Color get() = AvaPrefs.pal.card
val Card2: Color get() = AvaPrefs.pal.card2
val Blue: Color get() = AvaPrefs.pal.blue
val Cyan: Color get() = AvaPrefs.pal.cyan
val Muted: Color get() = AvaPrefs.pal.muted
val Border: Color get() = AvaPrefs.pal.border
val Fg: Color get() = AvaPrefs.pal.fg
val L: Strings get() = AvaPrefs.s

class Strings(
    val appName: String, val subtitle: String, val dropTitle: String, val dropFormats: String, val browse: String,
    val recent: String, val seeAll: String, val noRecordings: String,
    val history: String, val nothingYet: String,
    val settings: String, val home: String,
    val model: String, val modelInfo: String,
    val quality: String, val qFast: String, val qBalanced: String, val qAccurate: String,
    val qFastHint: String, val qBalancedHint: String, val qAccurateHint: String,
    val theme: String, val tSystem: String, val tDark: String, val tLight: String,
    val colors: String, val accentNames: List<String>,
    val language: String,
    val dictionary: String, val dictionaryHint: String, val dictionaryEmpty: String, val clear: String,
    val transcribing: String, val processing: String, val elapsed: String, val left: String, val estimating: String,
    val live: String, val persian: String, val listening: String, val cancel: String, val cancelled: String, val error: String,
    val transcript: String, val download: String, val saveTxt: String, val saveDocx: String, val copy: String,
    val copied: String, val saved: String, val saveFailed: String, val audioMissing: String,
    val englishTerms: String, val ready: String, val search: String, val words: String,
    val editWord: String, val editHint: String, val applySimilar: String, val similarFound: String, val noSimilar: String,
    val save: String, val corrected: String, val longPressHint: String,
    val mergeHint: String, val merged: String,
    val select: String, val selected: String, val selectAll: String, val delete: String,
    val deleteConfirm: String, val deleteTitle: String, val deleted: String,
    val inBackground: String, val backgroundHint: String, val queued: String, val openProgress: String,
    val doneNotif: String, val failedNotif: String, val notifChannel: String,
    val about: String, val aboutText: String,
    val rewind: String, val forward: String, val speed: String,
    val updates: String, val checkNow: String, val autoCheck: String, val autoCheckHint: String, val checking: String,
    val upToDate: String, val updateTitle: String, val updateBody: String, val getUpdate: String, val later: String, val checkFailed: String,
)

val FaStrings = Strings(
    appName = "آوا",
    subtitle = "تبدیل ویس به متن فارسی", dropTitle = "فایل صوتی‌ات رو انتخاب کن", dropFormats = "MP3، M4A، WAV، OGG، MP4 — کاملاً آفلاین",
    browse = "انتخاب فایل", recent = "فایل‌های اخیر", seeAll = "همه", noRecordings = "هنوز فایلی نداری. یه فایل صوتی انتخاب کن تا شروع کنیم.",
    history = "تاریخچه", nothingYet = "هنوز چیزی اینجا نیست.",
    settings = "تنظیمات", home = "خانه",
    model = "مدل", modelInfo = "TinyASR فارسی و انگلیسی • آفلاین\nمدل آماده‌ست ✓ • بدون اینترنت، صدا از گوشی بیرون نمی‌ره.",
    quality = "سرعت و دقت", qFast = "سریع", qBalanced = "متعادل", qAccurate = "دقیق",
    qFastHint = "رمزگشایی ساده (beam ۱) بدون دیکشنری؛ چند برابر سریع‌تر از «دقیق»، برای ویس‌های خیلی طولانی",
    qBalancedHint = "beam ۳ با دیکشنری شخصی؛ برای بیشتر فایل‌ها مناسبه",
    qAccurateHint = "beam ۸ (بیشترین مقدار) با دیکشنری شخصی؛ کندترین حالت، کمترین اشتباه",
    theme = "پوسته", tSystem = "مثل سیستم", tDark = "تیره", tLight = "روشن",
    colors = "رنگ", accentNames = listOf("پویا", "اقیانوسی", "بنفش", "زمردی", "گلبهی", "کهربایی"),
    language = "زبان برنامه",
    dictionary = "دیکشنری شخصی", dictionaryHint = "کلمه‌هایی که اصلاح کردی؛ در تبدیل‌های بعدی به مدل کمک می‌کنن درست‌تر بنویسه. برای حذف یه کلمه، روش بزن.",
    dictionaryEmpty = "هنوز کلمه‌ای اصلاح نکردی. روی هر کلمه توی متن انگشتت رو نگه دار.", clear = "پاک کردن همه",
    transcribing = "در حال تبدیل", processing = "در حال پردازش • آفلاین", elapsed = "گذشته", left = "مانده", estimating = "در حال تخمین…",
    live = "متن زنده", persian = "فارسی", listening = "در حال شنیدن…", cancel = "لغو", cancelled = "لغو شد", error = "خطا",
    transcript = "متن", download = "ذخیره", saveTxt = "ذخیره TXT", saveDocx = "ذخیره DOCX", copy = "کپی در کلیپ‌بورد",
    copied = "کپی شد ✓", saved = "ذخیره شد ✓", saveFailed = "ذخیره نشد", audioMissing = "فایل صوتی پیدا نشد",
    englishTerms = "فارسی • اصطلاح‌های انگلیسی", ready = "✓ آماده", search = "جستجو در متن…", words = "کلمه",
    editWord = "اصلاح کلمه", editHint = "شکل درست کلمه", applySimilar = "موارد مشابه رو هم اصلاح کن",
    similarFound = "مورد مشابه در بقیه‌ی متن", noSimilar = "مورد مشابهی پیدا نشد",
    save = "ثبت", corrected = "اصلاح شد", longPressHint = "برای اصلاح، انگشتت رو روی کلمه نگه دار",
    mergeHint = "کلمه جدا نوشته شده؟ کلمه‌ی قبل یا بعد رو بزن تا یکی بشن", merged = "یکی شد",
    select = "انتخاب", selected = "انتخاب شده", selectAll = "همه", delete = "حذف",
    deleteConfirm = "این موارد از تاریخچه حذف می‌شن. فایل صوتی اصلی دست نمی‌خوره.", deleteTitle = "حذف از تاریخچه", deleted = "حذف شد",
    inBackground = "تبدیل در پس‌زمینه ادامه داره", backgroundHint = "می‌تونی از برنامه بیرون بری یا فایل‌های دیگه رو گوش بدی",
    queued = "در صف", openProgress = "نمایش", doneNotif = "تبدیل تموم شد", failedNotif = "تبدیل انجام نشد", notifChannel = "تبدیل ویس",
    about = "درباره",
    aboutText = "آوا؛ تبدیل ویس به متن فارسی\nساخته‌ی آرین ذورقی خواجه (heab1920)\narianrobn17@gmail.com\nبر پایه‌ی TinyASR تلگرام • مجوز GPL-3.0",
    rewind = "۱۰ ثانیه عقب", forward = "۱۰ ثانیه جلو", speed = "سرعت پخش",
    updates = "به‌روزرسانی", checkNow = "بررسی نسخه‌ی جدید", autoCheck = "بررسی خودکار (روزی یک بار)",
    autoCheckHint = "فقط شماره‌ی آخرین نسخه از گیت‌هاب خونده می‌شه؛ هیچ صدا یا متنی از گوشی بیرون نمی‌ره.", checking = "در حال بررسی…",
    upToDate = "آخرین نسخه رو داری ✓", updateTitle = "نسخه‌ی جدید آوا", updateBody = "نسخه‌ی %s منتشر شده. الان دانلودش می‌کنی؟",
    getUpdate = "دانلود", later = "بعداً", checkFailed = "بررسی انجام نشد؛ اینترنت رو چک کن",
)

val EnStrings = Strings(
    appName = "AVA",
    subtitle = "Persian Voice to Text", dropTitle = "Pick an audio file", dropFormats = "MP3, M4A, WAV, OGG, MP4 — fully offline",
    browse = "Browse files", recent = "Recent files", seeAll = "See all", noRecordings = "No recordings yet. Pick an audio file to begin.",
    history = "History", nothingYet = "Nothing here yet.",
    settings = "Settings", home = "Home",
    model = "Model", modelInfo = "TinyASR en-fa • Offline • Persian\nModel ready ✓  •  No internet needed, audio never leaves your phone.",
    quality = "Speed & accuracy", qFast = "Fast", qBalanced = "Balanced", qAccurate = "Accurate",
    qFastHint = "Greedy decoding (beam 1), no dictionary; several times faster than Accurate, for very long recordings",
    qBalancedHint = "Beam 3 with your personal dictionary; right for most files",
    qAccurateHint = "Beam 8 (the maximum) with your personal dictionary; slowest, fewest mistakes",
    theme = "Theme", tSystem = "System", tDark = "Dark", tLight = "Light",
    colors = "Color", accentNames = listOf("Dynamic", "Ocean", "Violet", "Emerald", "Rose", "Amber"),
    language = "App language",
    dictionary = "Personal dictionary", dictionaryHint = "Words you corrected; they help the model on your next files. Tap a word to remove it.",
    dictionaryEmpty = "No corrections yet. Long-press any word in a transcript.", clear = "Clear all",
    transcribing = "Transcribing", processing = "Processing • Offline", elapsed = "elapsed", left = "left", estimating = "estimating…",
    live = "Live transcript", persian = "Persian", listening = "Listening…", cancel = "Cancel", cancelled = "Cancelled", error = "Error",
    transcript = "Transcript", download = "Download", saveTxt = "Save TXT", saveDocx = "Save DOCX", copy = "Copy to clipboard",
    copied = "Copied ✓", saved = "Saved ✓", saveFailed = "Save failed", audioMissing = "Audio file not available",
    englishTerms = "Persian • English terms", ready = "✓ Ready", search = "Search in transcript…", words = "words",
    editWord = "Correct word", editHint = "Correct spelling", applySimilar = "Also fix similar words",
    similarFound = "similar in the rest of the transcript", noSimilar = "No similar words found",
    save = "Save", corrected = "Corrected", longPressHint = "Long-press a word to correct it",
    mergeHint = "Split into pieces? Tap the word before or after to join them", merged = "Joined",
    select = "Select", selected = "selected", selectAll = "All", delete = "Delete",
    deleteConfirm = "These will be removed from history. The original audio files are not touched.", deleteTitle = "Delete from history", deleted = "Deleted",
    inBackground = "Transcription continues in the background", backgroundHint = "You can leave the app or listen to other files",
    queued = "Queued", openProgress = "Show", doneNotif = "Transcription finished", failedNotif = "Transcription failed", notifChannel = "Transcription",
    about = "About",
    aboutText = "AVA — Persian Voice to Text\nby Arian Zoraghy Khajeh (heab1920)\narianrobn17@gmail.com\nPowered by TinyASR (Telegram) • GPL-3.0",
    rewind = "Back 10 s", forward = "Forward 10 s", speed = "Playback speed",
    updates = "Updates", checkNow = "Check for updates", autoCheck = "Check automatically (once a day)",
    autoCheckHint = "Only the latest version number is read from GitHub; no audio or text leaves your phone.", checking = "Checking…",
    upToDate = "You have the latest version ✓", updateTitle = "New AVA version", updateBody = "Version %s is out. Download it now?",
    getUpdate = "Download", later = "Later", checkFailed = "Couldn't check; check your connection",
)

fun qualityLabel(q: Quality) = when (q) { Quality.FAST -> L.qFast; Quality.BALANCED -> L.qBalanced; Quality.ACCURATE -> L.qAccurate }
fun qualityHint(q: Quality) = when (q) { Quality.FAST -> L.qFastHint; Quality.BALANCED -> L.qBalancedHint; Quality.ACCURATE -> L.qAccurateHint }
fun themeLabel(t: ThemeMode) = when (t) { ThemeMode.SYSTEM -> L.tSystem; ThemeMode.DARK -> L.tDark; ThemeMode.LIGHT -> L.tLight }
fun accentLabel(a: Accent) = L.accentNames[a.ordinal]
