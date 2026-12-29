package com.heab1920.ava
import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color

/** Theme mode chosen in Settings. SYSTEM follows the phone. */
enum class ThemeMode { SYSTEM, DARK, LIGHT }
/** UI language. FA lays the whole app out right-to-left. */
enum class UiLang { FA, EN }
/** Speed / accuracy profile = TinyASR beam width (1 greedy … 4 library default). */
enum class Quality(val beam: Int) { FAST(1), BALANCED(2), ACCURATE(4) }

data class Palette(
    val dark: Boolean,
    val bg: Color, val bgTop: Color, val bgBottom: Color,
    val card: Color, val card2: Color, val border: Color,
    val fg: Color, val muted: Color,
    val blue: Color, val cyan: Color,
    val track: Color, val nav: Color,
    val danger: Color, val okBg: Color, val ok: Color,
)

val DarkPalette = Palette(
    dark = true,
    bg = Color(0xFF040B1E), bgTop = Color(0xFF06122B), bgBottom = Color(0xFF02061A),
    card = Color(0xFF0A1730), card2 = Color(0xFF0D1E3D), border = Color(0xFF1D3A66),
    fg = Color.White, muted = Color(0xFF8FA8C8),
    blue = Color(0xFF1E90FF), cyan = Color(0xFF22D3EE),
    track = Color(0xFF274B7A), nav = Color(0xFF050F26),
    danger = Color(0xFFFF6B81), okBg = Color(0xFF0E3B2E), ok = Color(0xFF34D399),
)

val LightPalette = Palette(
    dark = false,
    bg = Color(0xFFF4F7FC), bgTop = Color(0xFFFFFFFF), bgBottom = Color(0xFFEAF0FA),
    card = Color(0xFFFFFFFF), card2 = Color(0xFFF7FAFF), border = Color(0xFFD5E0F0),
    fg = Color(0xFF0B1730), muted = Color(0xFF5A6B85),
    blue = Color(0xFF1570EF), cyan = Color(0xFF0E7490),
    track = Color(0xFFC9D6EA), nav = Color(0xFFFFFFFF),
    danger = Color(0xFFD92D4B), okBg = Color(0xFFD1FAE5), ok = Color(0xFF047857),
)

/** App-wide settings, kept in SharedPreferences and exposed as Compose state so every screen updates at once. */
object AvaPrefs {
    private const val FILE = "ava_prefs"
    var theme by mutableStateOf(ThemeMode.SYSTEM)
    var lang by mutableStateOf(UiLang.FA)
    var quality by mutableStateOf(Quality.BALANCED)
    /** Personal dictionary: words the user corrected. Fed to TinyASR as context biasing on the next files. */
    val dictionary = mutableStateListOf<String>()
    /** Resolved palette (set by AvaApp from theme + system setting). */
    var pal by mutableStateOf(DarkPalette)

    private var loaded = false
    fun load(ctx: Context) {
        if (loaded) return; loaded = true
        val p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        theme = runCatching { ThemeMode.valueOf(p.getString("theme", "SYSTEM")!!) }.getOrDefault(ThemeMode.SYSTEM)
        lang = runCatching { UiLang.valueOf(p.getString("lang", "FA")!!) }.getOrDefault(UiLang.FA)
        quality = runCatching { Quality.valueOf(p.getString("quality", "BALANCED")!!) }.getOrDefault(Quality.BALANCED)
        dictionary.clear()
        p.getString("dict", "")!!.split('\n').filter { it.isNotBlank() }.forEach { dictionary += it }
    }
    fun save(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("theme", theme.name).putString("lang", lang.name).putString("quality", quality.name)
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
    val s: Strings get() = if (lang == UiLang.FA) FaStrings else EnStrings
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
    val subtitle: String, val dropTitle: String, val dropFormats: String, val browse: String,
    val recent: String, val seeAll: String, val noRecordings: String,
    val files: String, val filesHint: String, val noFiles: String,
    val history: String, val nothingYet: String,
    val settings: String, val home: String,
    val model: String, val modelInfo: String,
    val quality: String, val qFast: String, val qBalanced: String, val qAccurate: String,
    val qFastHint: String, val qBalancedHint: String, val qAccurateHint: String,
    val theme: String, val tSystem: String, val tDark: String, val tLight: String,
    val language: String,
    val dictionary: String, val dictionaryHint: String, val dictionaryEmpty: String, val clear: String,
    val transcribing: String, val processing: String, val elapsed: String, val left: String, val estimating: String,
    val live: String, val persian: String, val listening: String, val cancel: String, val cancelled: String, val error: String,
    val transcript: String, val download: String, val saveTxt: String, val saveDocx: String, val copy: String,
    val copied: String, val saved: String, val saveFailed: String, val audioMissing: String,
    val englishTerms: String, val ready: String, val search: String, val words: String,
    val editWord: String, val editHint: String, val applySimilar: String, val similarFound: String, val noSimilar: String,
    val save: String, val corrected: String, val longPressHint: String,
)

val FaStrings = Strings(
    subtitle = "تبدیل ویس به متن فارسی", dropTitle = "ویس کلاست رو انتخاب کن", dropFormats = "MP3، M4A، WAV، OGG، MP4 — کاملاً آفلاین",
    browse = "انتخاب فایل", recent = "فایل‌های اخیر", seeAll = "همه", noRecordings = "هنوز فایلی نداری. یه ویس کلاس انتخاب کن تا شروع کنیم.",
    files = "فایل‌ها", filesHint = "یه فایل صوتی انتخاب کن، یا یکی از تبدیل‌های قبلی رو باز کن.", noFiles = "هنوز فایلی نیست.",
    history = "تاریخچه", nothingYet = "هنوز چیزی اینجا نیست.",
    settings = "تنظیمات", home = "خانه",
    model = "مدل", modelInfo = "TinyASR فارسی و انگلیسی • آفلاین\nمدل آماده‌ست ✓ • بدون اینترنت، صدا از گوشی بیرون نمی‌ره.",
    quality = "سرعت و دقت", qFast = "سریع", qBalanced = "متعادل", qAccurate = "دقیق",
    qFastHint = "سریع‌ترین حالت، برای ویس‌های طولانی", qBalancedHint = "تعادل سرعت و کیفیت", qAccurateHint = "بیشترین دقت، کندتر",
    theme = "پوسته", tSystem = "مثل سیستم", tDark = "تیره", tLight = "روشن",
    language = "زبان برنامه",
    dictionary = "دیکشنری شخصی", dictionaryHint = "کلمه‌هایی که اصلاح کردی؛ در تبدیل‌های بعدی به مدل کمک می‌کنن درست‌تر بنویسه.",
    dictionaryEmpty = "هنوز کلمه‌ای اصلاح نکردی. روی هر کلمه توی متن انگشتت رو نگه دار.", clear = "پاک کردن",
    transcribing = "در حال تبدیل", processing = "در حال پردازش • آفلاین", elapsed = "گذشته", left = "مانده", estimating = "در حال تخمین…",
    live = "متن زنده", persian = "فارسی", listening = "در حال شنیدن…", cancel = "لغو", cancelled = "لغو شد", error = "خطا",
    transcript = "متن", download = "ذخیره", saveTxt = "ذخیره TXT", saveDocx = "ذخیره DOCX", copy = "کپی در کلیپ‌بورد",
    copied = "کپی شد ✓", saved = "ذخیره شد ✓", saveFailed = "ذخیره نشد", audioMissing = "فایل صوتی پیدا نشد",
    englishTerms = "فارسی • اصطلاح‌های انگلیسی", ready = "✓ آماده", search = "جستجو در متن…", words = "کلمه",
    editWord = "اصلاح کلمه", editHint = "شکل درست کلمه", applySimilar = "موارد مشابه رو هم اصلاح کن",
    similarFound = "مورد مشابه در بقیه‌ی متن", noSimilar = "مورد مشابهی پیدا نشد",
    save = "ثبت", corrected = "اصلاح شد", longPressHint = "برای اصلاح، انگشتت رو روی کلمه نگه دار",
)

val EnStrings = Strings(
    subtitle = "Persian Voice to Text", dropTitle = "Drop your class recording here", dropFormats = "MP3, M4A, WAV, OGG, MP4 — fully offline",
    browse = "Browse files", recent = "Recent files", seeAll = "See all", noRecordings = "No recordings yet. Pick a class voice file to begin.",
    files = "Files", filesHint = "Pick a recording to transcribe, or open one you already converted.", noFiles = "No files yet.",
    history = "History", nothingYet = "Nothing here yet.",
    settings = "Settings", home = "Home",
    model = "Model", modelInfo = "TinyASR en-fa • Offline • Persian\nModel ready ✓  •  No internet needed, audio never leaves your phone.",
    quality = "Speed & accuracy", qFast = "Fast", qBalanced = "Balanced", qAccurate = "Accurate",
    qFastHint = "Fastest, for long recordings", qBalancedHint = "A balance of speed and quality", qAccurateHint = "Best accuracy, slower",
    theme = "Theme", tSystem = "System", tDark = "Dark", tLight = "Light",
    language = "App language",
    dictionary = "Personal dictionary", dictionaryHint = "Words you corrected; they help the model on your next files.",
    dictionaryEmpty = "No corrections yet. Long-press any word in a transcript.", clear = "Clear",
    transcribing = "Transcribing", processing = "Processing • Offline", elapsed = "elapsed", left = "left", estimating = "estimating…",
    live = "Live transcript", persian = "Persian", listening = "Listening…", cancel = "Cancel", cancelled = "Cancelled", error = "Error",
    transcript = "Transcript", download = "Download", saveTxt = "Save TXT", saveDocx = "Save DOCX", copy = "Copy to clipboard",
    copied = "Copied ✓", saved = "Saved ✓", saveFailed = "Save failed", audioMissing = "Audio file not available",
    englishTerms = "Persian • English terms", ready = "✓ Ready", search = "Search in transcript…", words = "words",
    editWord = "Correct word", editHint = "Correct spelling", applySimilar = "Also fix similar words",
    similarFound = "similar in the rest of the transcript", noSimilar = "No similar words found",
    save = "Save", corrected = "Corrected", longPressHint = "Long-press a word to correct it",
)

fun qualityLabel(q: Quality) = when (q) { Quality.FAST -> L.qFast; Quality.BALANCED -> L.qBalanced; Quality.ACCURATE -> L.qAccurate }
fun qualityHint(q: Quality) = when (q) { Quality.FAST -> L.qFastHint; Quality.BALANCED -> L.qBalancedHint; Quality.ACCURATE -> L.qAccurateHint }
fun themeLabel(t: ThemeMode) = when (t) { ThemeMode.SYSTEM -> L.tSystem; ThemeMode.DARK -> L.tDark; ThemeMode.LIGHT -> L.tLight }
