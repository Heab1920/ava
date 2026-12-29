package com.heab1920.ava
import android.content.*
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat
import kotlinx.coroutines.*
import org.json.*
import java.io.File
import kotlin.math.*

// Colors (Bg, Card, Fg, …) and UI strings (L.*) live in Prefs.kt and follow the chosen theme / language.

enum class Screen { Home, Files, History, Settings, Transcribing, Transcript }

class MainActivity : ComponentActivity() {
    private var incoming = mutableStateOf<Uri?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incoming.value = extractUri(intent)
        setContent { AvaApp(incoming) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); incoming.value = extractUri(intent) }
    private fun extractUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
    }
}

fun fileName(ctx: Context, uri: Uri): String {
    var name = "recording.mp3"
    try { ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) name = c.getString(i) ?: name } } catch (e: Exception) {}
    return name
}
fun loadHistory(ctx: Context): MutableList<HistoryItem> {
    val f = File(ctx.filesDir, "history.json"); if (!f.exists()) return mutableListOf()
    return try {
        val arr = JSONArray(f.readText()); val out = mutableListOf<HistoryItem>()
        for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); val wa = o.getJSONArray("words"); val ws = mutableListOf<Word>()
            for (j in 0 until wa.length()) { val w = wa.getJSONObject(j); ws += Word(w.getString("t"), w.getDouble("s"), w.getDouble("e")) }
            out += HistoryItem(o.getLong("id"), o.getString("name"), o.optString("uri"), o.optString("lang","fa"), o.optDouble("dur"), o.optLong("date"), ws) }
        out
    } catch (e: Exception) { mutableListOf() }
}
fun saveHistory(ctx: Context, items: List<HistoryItem>) {
    val arr = JSONArray()
    for (it in items) { val o = JSONObject(); o.put("id", it.id); o.put("name", it.name); o.put("uri", it.uri)
        o.put("lang", it.lang); o.put("dur", it.durationSec); o.put("date", it.date)
        val wa = JSONArray(); for (w in it.words) wa.put(JSONObject().put("t", w.text).put("s", w.start).put("e", w.end))
        o.put("words", wa); arr.put(o) }
    File(ctx.filesDir, "history.json").writeText(arr.toString())
}

@Composable
fun AvaApp(incoming: MutableState<Uri?>) {
    val ctx = LocalContext.current
    remember { AvaPrefs.load(ctx); true }
    val systemDark = isSystemInDarkTheme()
    val dark = when (AvaPrefs.theme) { ThemeMode.SYSTEM -> systemDark; ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    AvaPrefs.pal = if (dark) DarkPalette else LightPalette
    val pal = AvaPrefs.pal
    val view = LocalView.current
    SideEffect {
        (ctx as? android.app.Activity)?.window?.let { w ->
            @Suppress("DEPRECATION") run { w.statusBarColor = pal.bgTop.toArgb(); w.navigationBarColor = pal.nav.toArgb() }
            WindowCompat.getInsetsController(w, view).apply {
                isAppearanceLightStatusBars = !pal.dark; isAppearanceLightNavigationBars = !pal.dark
            }
        }
    }

    var screen by remember { mutableStateOf(Screen.Home) }
    // Base biasing terms; the personal dictionary (words the user corrected) is added on top at transcription time.
    var keywords by remember { mutableStateOf("پرستاری داروشناسی قلبی عروقی آنژین anesthesia pharmacology nursing") }
    val history = remember { mutableStateListOf<HistoryItem>().apply { addAll(loadHistory(ctx)) } }
    var current by remember { mutableStateOf<HistoryItem?>(null) }
    var liveWords = remember { mutableStateListOf<Word>() }
    var progress by remember { mutableFloatStateOf(0f) }
    var transcribingName by remember { mutableStateOf("") }
    var startedAt by remember { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()

    val tabs = listOf(Screen.Home, Screen.Files, Screen.History, Screen.Settings)
    val pagerState = rememberPagerState(initialPage = 0) { tabs.size }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page -> if (screen in tabs) screen = tabs[page] }
    }
    fun goTab(target: Screen) {
        screen = target
        scope.launch { pagerState.animateScrollToPage(tabs.indexOf(target)) }
    }
    BackHandler(enabled = screen != Screen.Home) {
        if (screen == Screen.Transcribing) Engine.cancelled = true
        goTab(Screen.Home)
    }

    fun startTranscribe(uri: Uri) {
        val name = fileName(ctx, uri); transcribingName = name
        liveWords.clear(); progress = 0f; startedAt = System.currentTimeMillis(); screen = Screen.Transcribing
        val beam = AvaPrefs.quality.beam
        val bias = (listOf(keywords) + AvaPrefs.dictionary.take(120)).joinToString(" ")
        scope.launch(Dispatchers.IO) {
            try {
                val dur = Engine.duration(ctx, uri)
                val words = Engine.transcribe(ctx, uri, "fa", bias, beam,
                    onWords = { ws -> scope.launch(Dispatchers.Main) { liveWords.addAll(ws) } },
                    onProgress = { p -> scope.launch(Dispatchers.Main) { progress = p } })
                val item = HistoryItem(System.currentTimeMillis(), name, uri.toString(), "fa", dur, System.currentTimeMillis(), words)
                withContext(Dispatchers.Main) {
                    history.add(0, item); val snap = history.toList(); scope.launch(Dispatchers.IO) { saveHistory(ctx, snap) }; current = item; screen = Screen.Transcript
                }
            } catch (e: InterruptedException) {
                withContext(Dispatchers.Main) { screen = Screen.Home; Toast.makeText(ctx, L.cancelled, Toast.LENGTH_SHORT).show() }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { screen = Screen.Home; Toast.makeText(ctx, "${L.error}: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }
    fun updateItem(updated: HistoryItem) {
        val i = history.indexOfFirst { it.id == updated.id }
        if (i >= 0) history[i] = updated
        current = updated
        val snap = history.toList(); scope.launch(Dispatchers.IO) { saveHistory(ctx, snap) }
    }
    LaunchedEffect(incoming.value) { incoming.value?.let { startTranscribe(it); incoming.value = null } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) {}
            startTranscribe(uri) }
    }

    val scheme = if (pal.dark) darkColorScheme(primary = pal.blue, background = pal.bg, surface = pal.card, onBackground = pal.fg, onSurface = pal.fg)
                 else lightColorScheme(primary = pal.blue, background = pal.bg, surface = pal.card, onBackground = pal.fg, onSurface = pal.fg)
    val dir = if (AvaPrefs.lang == UiLang.FA) LayoutDirection.Rtl else LayoutDirection.Ltr
    MaterialTheme(colorScheme = scheme) {
      CompositionLocalProvider(LocalLayoutDirection provides dir) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(pal.bgTop, pal.bg, pal.bgBottom)))) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    if (screen in tabs) {
                        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                            when (tabs[page]) {
                                Screen.Home -> HomeScreen(history, { picker.launch(arrayOf("audio/*")) },
                                    onOpen = { current = it; screen = Screen.Transcript }, onSeeAll = { goTab(Screen.History) })
                                Screen.Files -> FilesScreen(history, onBrowse = { picker.launch(arrayOf("audio/*")) },
                                    onOpen = { current = it; screen = Screen.Transcript })
                                Screen.History -> HistoryScreen(history, onOpen = { current = it; screen = Screen.Transcript },
                                    onDelete = { history.remove(it); saveHistory(ctx, history) })
                                Screen.Settings -> SettingsScreen()
                                else -> {}
                            }
                        }
                    } else when (screen) {
                        Screen.Transcribing -> TranscribingScreen(transcribingName, progress, liveWords, startedAt) { Engine.cancelled = true }
                        Screen.Transcript -> current?.let { TranscriptScreen(it, onUpdate = { u -> updateItem(u) }) { goTab(Screen.Home) } }
                            ?: HomeScreen(history, { picker.launch(arrayOf("audio/*")) }, { current = it; screen = Screen.Transcript }, { goTab(Screen.History) })
                        else -> {}
                    }
                }
                if (screen in tabs) BottomNav(screen) { goTab(it) }
            }
        }
      }
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(Brush.verticalGradient(listOf(Card2, Card)))
        .border(1.dp, Border, RoundedCornerShape(20.dp)).padding(16.dp), content = content)
}

@Composable
fun AvaLogo(size: Int = 34) {
    val blue = Blue; val cyan = Cyan
    // The logo reads "A~A" left to right in both languages.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("A", fontSize = size.sp, fontWeight = FontWeight.Bold, color = Fg)
            Canvas(Modifier.width((size * 1.1).toInt().dp).height(size.dp)) {
                val pts = listOf(0.5f,0.35f,0.65f,0.2f,0.8f,0.95f,0.55f,0.75f,0.3f,0.5f)
                val path = Path()
                pts.forEachIndexed { i, y -> val x = this.size.width * i / (pts.size - 1)
                    if (i == 0) path.moveTo(x, this.size.height * y) else path.lineTo(x, this.size.height * y) }
                drawPath(path, Brush.horizontalGradient(listOf(blue, cyan)), style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
            }
            Text("A", fontSize = size.sp, fontWeight = FontWeight.Bold, color = Fg)
        }
    }
}

@Composable
fun HomeScreen(history: List<HistoryItem>, onBrowse: () -> Unit, onOpen: (HistoryItem) -> Unit, onSeeAll: () -> Unit = {}) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), contentPadding = PaddingValues(vertical = 18.dp)) {
        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                AvaLogo(36)
                Text(if (AvaPrefs.lang == UiLang.FA) "آوا" else "Persian Voice to Text", color = Cyan, fontSize = 14.sp)
                Text(L.subtitle, color = Muted, fontSize = 13.sp)
            }
            Spacer(Modifier.height(18.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.5.dp, Blue.copy(alpha = .6f), RoundedCornerShape(16.dp))
                    .background(Blue.copy(alpha = .07f)).padding(22.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(64.dp).clip(CircleShape).background(Brush.radialGradient(listOf(Blue, Color(0xFF0B3D91)))),
                            contentAlignment = Alignment.Center) { Icon(Icons.Filled.UploadFile, null, tint = Color.White, modifier = Modifier.size(30.dp)) }
                        Spacer(Modifier.height(12.dp))
                        Text(L.dropTitle, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Fg, textAlign = TextAlign.Center)
                        Text(L.dropFormats, color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(14.dp))
                        Button(onClick = onBrowse, colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = Color.White),
                            shape = RoundedCornerShape(50)) { Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text(L.browse) }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(L.recent, color = Fg, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text(L.seeAll, color = Cyan, fontSize = 13.sp, modifier = Modifier.clickable { onSeeAll() })
            }
            Spacer(Modifier.height(10.dp))
            if (history.isEmpty()) Text(L.noRecordings, color = Muted)
        }
        items(history.take(6)) { item -> HistoryRow(item) { onOpen(item) }; Spacer(Modifier.height(10.dp)) }
    }
}

@Composable
fun HistoryRow(item: HistoryItem, onClick: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth().clickable { onClick() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(Blue.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.GraphicEq, null, tint = Cyan) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, color = Fg, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text("${Export.fmt(item.durationSec)}  •  ${L.persian}  •  ${item.words.count { !it.text.contains('\n') }} ${L.words}", color = Muted, fontSize = 12.sp)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Muted)
        }
    }
}

@Composable
fun FilesScreen(history: List<HistoryItem>, onBrowse: () -> Unit, onOpen: (HistoryItem) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(18.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            Text(L.files, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Fg)
            Spacer(Modifier.height(6.dp))
            Text(L.filesHint, color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            Button(onClick = onBrowse, colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = Color.White),
                shape = RoundedCornerShape(50)) { Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text(L.browse) }
            Spacer(Modifier.height(18.dp))
            if (history.isEmpty()) Text(L.noFiles, color = Muted)
        }
        items(history) { item -> HistoryRow(item) { onOpen(item) }; Spacer(Modifier.height(10.dp)) }
    }
}

@Composable
fun HistoryScreen(history: List<HistoryItem>, onOpen: (HistoryItem) -> Unit, onDelete: (HistoryItem) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(18.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        item { Text(L.history, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Fg); Spacer(Modifier.height(14.dp))
            if (history.isEmpty()) Text(L.nothingYet, color = Muted) }
        items(history) { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { HistoryRow(item) { onOpen(item) } }
                IconButton(onClick = { onDelete(item) }) { Icon(Icons.Filled.Delete, null, tint = AvaPrefs.pal.danger) }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

/** A row of pill buttons; exactly one is selected. */
@Composable
fun Segmented(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Blue.copy(alpha = .08f))
        .border(1.dp, Border, RoundedCornerShape(50)).padding(4.dp)) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Box(Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(50))
                .background(if (on) Blue else Color.Transparent).clickable { onSelect(i) },
                contentAlignment = Alignment.Center) {
                Text(label, color = if (on) Color.White else Fg, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(18.dp).verticalScroll(rememberScrollState())) {
        Text(L.settings, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Fg)
        Spacer(Modifier.height(16.dp))

        GlassCard(Modifier.fillMaxWidth()) {
            Text(L.quality, color = Fg, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            val qs = Quality.values().toList()
            Segmented(qs.map { qualityLabel(it) }, qs.indexOf(AvaPrefs.quality)) { AvaPrefs.quality = qs[it]; AvaPrefs.save(ctx) }
            Spacer(Modifier.height(8.dp))
            Text(qualityHint(AvaPrefs.quality), color = Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(14.dp))

        GlassCard(Modifier.fillMaxWidth()) {
            Text(L.theme, color = Fg, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            val ts = ThemeMode.values().toList()
            Segmented(ts.map { themeLabel(it) }, ts.indexOf(AvaPrefs.theme)) { AvaPrefs.theme = ts[it]; AvaPrefs.save(ctx) }
            Spacer(Modifier.height(16.dp))
            Text(L.language, color = Fg, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            val ls = UiLang.values().toList()
            Segmented(listOf("فارسی", "English"), ls.indexOf(AvaPrefs.lang)) { AvaPrefs.lang = ls[it]; AvaPrefs.save(ctx) }
        }
        Spacer(Modifier.height(14.dp))

        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L.dictionary, color = Fg, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (AvaPrefs.dictionary.isNotEmpty())
                    TextButton(onClick = { AvaPrefs.dictionary.clear(); AvaPrefs.save(ctx) }) { Text(L.clear, color = AvaPrefs.pal.danger) }
            }
            Text(L.dictionaryHint, color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            if (AvaPrefs.dictionary.isEmpty()) Text(L.dictionaryEmpty, color = Muted, fontSize = 13.sp)
            else Text(AvaPrefs.dictionary.joinToString("  •  "), color = Cyan, fontSize = 14.sp, lineHeight = 24.sp)
        }
        Spacer(Modifier.height(14.dp))

        GlassCard(Modifier.fillMaxWidth()) {
            Text(L.model, color = Fg, fontWeight = FontWeight.SemiBold)
            Text(L.modelInfo, color = Muted, fontSize = 13.sp)
        }
        Spacer(Modifier.height(14.dp))
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { AvaLogo(26) }
            Text("AVA — Persian Voice to Text\nآوا؛ تبدیل ویس به متن فارسی\nby Arian Zoraghy Khajeh (heab1920)\narianrobn17@gmail.com\nPowered by TinyASR (Telegram) • GPL-3.0", color = Muted, fontSize = 13.sp)
        }
    }
}

@Composable
fun Waveform(modifier: Modifier = Modifier, progress: Float = 1f, animated: Boolean = false) {
    val t = if (animated) {
        val tr = rememberInfiniteTransition(label = "w")
        tr.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "p").value
    } else 0f
    val on = Cyan; val off = AvaPrefs.pal.track
    Canvas(modifier) {
        val bars = 72; val bw = size.width / bars
        for (i in 0 until bars) {
            val x = i * bw + bw / 2
            val env = sin(PI * i / bars).toFloat().pow(0.7f)
            val h = size.height * env * (0.25f + 0.75f * abs(sin(i * 1.7f + t)).toFloat())
            val active = i.toFloat() / bars <= progress
            drawLine(if (active) on else off, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2),
                strokeWidth = bw * 0.55f, cap = StrokeCap.Round)
        }
    }
}

@Composable
fun TranscribingScreen(name: String, progress: Float, words: List<Word>, startedAt: Long, onCancel: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = System.currentTimeMillis() } }
    val elapsed = (now - startedAt) / 1000
    val remain = if (progress > 0.02f) (elapsed * (1 - progress) / progress).toLong() else 0
    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Text(L.transcribing, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Fg, modifier = Modifier.align(Alignment.CenterHorizontally))
        Spacer(Modifier.height(16.dp))
        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(Blue.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.GraphicEq, null, tint = Cyan) }
                Spacer(Modifier.width(12.dp))
                Column { Text(name, color = Fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${L.processing} • ${qualityLabel(AvaPrefs.quality)}", color = Muted, fontSize = 12.sp) }
            }
        }
        Spacer(Modifier.height(14.dp))
        GlassCard(Modifier.fillMaxWidth()) {
            Waveform(Modifier.fillMaxWidth().height(110.dp), progress = 1f, animated = true)
            Spacer(Modifier.height(10.dp))
            Text("${(progress * 100).toInt()}%", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Fg)
            LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                color = Cyan, trackColor = AvaPrefs.pal.track)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${Export.fmt(elapsed.toDouble())} ${L.elapsed}", color = Muted, fontSize = 12.sp)
                Text(if (remain > 0) "~ ${Export.fmt(remain.toDouble())} ${L.left}" else L.estimating, color = Muted, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Cyan)); Spacer(Modifier.width(8.dp))
            Text(L.live, color = Fg, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f)); Text(L.persian, color = Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        GlassCard(Modifier.fillMaxWidth().weight(1f)) {
            val tail = if (words.size > 150) words.subList(words.size - 150, words.size) else words
            val text = remember(words.size) { tail.joinToString(" ") { it.text } }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Text(text.ifBlank { L.listening }, color = Fg, fontSize = 16.sp, lineHeight = 26.sp,
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), textAlign = TextAlign.Right)
            }
        }
        Spacer(Modifier.height(14.dp))
        OutlinedButton(onClick = onCancel, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, AvaPrefs.pal.danger), colors = ButtonDefaults.outlinedButtonColors(contentColor = AvaPrefs.pal.danger)) {
            Icon(Icons.Filled.Close, null); Spacer(Modifier.width(8.dp)); Text(L.cancel) }
    }
}

@Composable
fun TranscriptScreen(item: HistoryItem, onUpdate: (HistoryItem) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var query by remember { mutableStateOf("") }
    // "Clean" words = everything except the paragraph-break markers; cleanToOrig maps them back into item.words.
    val cleanToOrig = remember(item) { item.words.indices.filter { !item.words[it].text.contains("\n") } }
    val words = remember(item) { cleanToOrig.map { item.words[it] } }
    // Paragraphs as (startTime, clean word indices), ~30s chunks like Export.paragraphs
    val paras = remember(item) {
        val out = mutableListOf<Pair<Double, List<Int>>>()
        var cur = mutableListOf<Int>(); var startT = 0.0; var clean = -1
        for (w in item.words) {
            if (w.text.contains("\n")) {
                if (cur.isNotEmpty()) { out += startT to cur; cur = mutableListOf() }
                continue
            }
            clean++
            if (cur.isEmpty()) startT = w.start
            cur += clean
            if (w.end - startT >= 30) { out += startT to cur; cur = mutableListOf() }
        }
        if (cur.isNotEmpty()) out += startT to cur
        out
    }
    fun paraOf(wordIdx: Int) = paras.indexOfFirst { wordIdx in it.second }

    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var posMs by remember { mutableLongStateOf(0L) }
    var durMs by remember { mutableLongStateOf((item.durationSec * 1000).toLong()) }
    var speed by remember { mutableFloatStateOf(1f) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubFrac by remember { mutableFloatStateOf(0f) }
    var editIdx by remember { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()

    // Keyed on the id, so correcting a word (which makes a new item) does not tear down the player.
    DisposableEffect(item.id) { onDispose { player?.release(); player = null } }
    LaunchedEffect(playing) {
        while (playing) { player?.let { posMs = it.currentPosition.toLong() }; delay(100) }
    }
    fun ensurePlayer(): MediaPlayer? {
        if (player == null) {
            try {
                player = MediaPlayer().apply {
                    setDataSource(ctx, Uri.parse(item.uri)); prepare()
                    if (duration > 0) durMs = duration.toLong()
                    setOnCompletionListener { playing = false; posMs = durMs }
                }
            } catch (e: Exception) {
                player = null
                Toast.makeText(ctx, L.audioMissing, Toast.LENGTH_SHORT).show()
            }
        }
        return player
    }
    fun applySpeed(p: MediaPlayer) {
        // Only touch playbackParams while playing: setting speed on a paused
        // MediaPlayer resumes playback, which the user does not want.
        if (p.isPlaying) try { p.playbackParams = p.playbackParams.setSpeed(speed) } catch (e: Exception) {}
    }
    fun toggle() {
        val p = ensurePlayer() ?: return
        if (p.isPlaying) { p.pause(); playing = false; posMs = p.currentPosition.toLong() }
        else { p.start(); applySpeed(p); playing = true }
    }
    fun seekToMs(ms: Long) {
        val p = ensurePlayer() ?: return
        val target = ms.coerceIn(0, if (durMs > 0) durMs else ms)
        p.seekTo(target.toInt()); posMs = target
    }
    fun playFromMs(ms: Long) {
        val p = ensurePlayer() ?: return
        val target = ms.coerceIn(0, if (durMs > 0) durMs else ms)
        p.seekTo(target.toInt()); posMs = target
        if (!p.isPlaying) { p.start(); applySpeed(p) }
        playing = true
    }

    // Karaoke: current word from playback position
    val currentWord = remember(posMs, words) {
        val sec = posMs / 1000.0
        words.indexOfLast { it.start <= sec }
    }
    val currentPara = if (currentWord >= 0) paraOf(currentWord) else -1
    LaunchedEffect(currentPara, playing) {
        if (playing && currentPara >= 0) listState.animateScrollToItem(currentPara)
    }

    // Search matches (word indices)
    val matches = remember(query, words) {
        if (query.isBlank()) emptyList()
        else words.indices.filter { words[it].text.contains(query, ignoreCase = true) }
    }
    var matchPos by remember { mutableIntStateOf(0) }
    LaunchedEffect(query) { matchPos = 0 }
    LaunchedEffect(matchPos, matches) {
        if (matches.isNotEmpty()) {
            val p = paraOf(matches[matchPos.coerceIn(0, matches.size - 1)])
            if (p >= 0) listState.animateScrollToItem(p)
        }
    }
    val matchSet = remember(matches) { matches.toSet() }
    val currentMatchWord = if (matches.isNotEmpty()) matches[matchPos.coerceIn(0, matches.size - 1)] else -1

    // Save-to-device (SAF)
    var pendingKind by remember { mutableStateOf("txt") }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(Export.bytes(item, pendingKind).first) }
                Toast.makeText(ctx, L.saved, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(ctx, "${L.saveFailed}: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
    fun save(kind: String) {
        pendingKind = kind
        val base = item.name.substringBeforeLast('.').ifBlank { "ava" }
        saver.launch("$base.${Export.ext(kind)}")
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Fg) }
            Text(L.transcript, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Fg)
            Spacer(Modifier.weight(1f))
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.Download, L.download, tint = Fg) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text(L.saveTxt) }, onClick = { menuOpen = false; save("txt") })
                    DropdownMenuItem(text = { Text(L.saveDocx) }, onClick = { menuOpen = false; save("docx") })
                    DropdownMenuItem(text = { Text(L.copy) }, onClick = {
                        menuOpen = false
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("AVA transcript", item.text))
                        Toast.makeText(ctx, L.copied, Toast.LENGTH_SHORT).show() })
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Blue.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.GraphicEq, null, tint = Cyan) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.name, color = Fg, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text("${L.englishTerms} • ${Export.fmt(item.durationSec)}", color = Muted, fontSize = 12.sp)
                }
                Box(Modifier.clip(RoundedCornerShape(50)).background(AvaPrefs.pal.okBg).padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Text(L.ready, color = AvaPrefs.pal.ok, fontSize = 12.sp) }
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(L.search, color = Muted) },
            leadingIcon = { Icon(Icons.Filled.Search, null, tint = Muted) },
            trailingIcon = {
                if (query.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (matches.isEmpty()) "0" else "${matchPos + 1}/${matches.size}", color = Muted, fontSize = 12.sp)
                    IconButton(onClick = { if (matches.isNotEmpty()) matchPos = (matchPos - 1 + matches.size) % matches.size }) {
                        Icon(Icons.Filled.KeyboardArrowUp, null, tint = Cyan) }
                    IconButton(onClick = { if (matches.isNotEmpty()) matchPos = (matchPos + 1) % matches.size }) {
                        Icon(Icons.Filled.KeyboardArrowDown, null, tint = Cyan) }
                }
            },
            singleLine = true, shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Blue, unfocusedBorderColor = Border,
                focusedTextColor = Fg, unfocusedTextColor = Fg, focusedContainerColor = Card, unfocusedContainerColor = Card))
        Spacer(Modifier.height(6.dp))
        Text(L.longPressHint, color = Muted, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        val pal = AvaPrefs.pal
        LazyColumn(Modifier.weight(1f), state = listState) {
            itemsIndexed(paras) { _, (t, idxs) ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Row {
                        Text(Export.fmt(t), color = Cyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { playFromMs((t * 1000).toLong()) })
                        Spacer(Modifier.width(12.dp))
                        val annotated = paraAnnotated(words, idxs, currentWord, matchSet, currentMatchWord, pal)
                        val annState = rememberUpdatedState(annotated)
                        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                        fun wordAt(pos: Offset): Int? {
                            val l = layout ?: return null
                            val off = l.getOffsetForPosition(pos)
                            return annState.value.getStringAnnotations("WORD", off, off).firstOrNull()?.item?.toIntOrNull()
                        }
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            Text(annotated,
                                style = TextStyle(color = Fg, fontSize = 16.sp, lineHeight = 27.sp,
                                    textAlign = TextAlign.Right, textDirection = TextDirection.Rtl),
                                onTextLayout = { layout = it },
                                modifier = Modifier.weight(1f).pointerInput(Unit) {
                                    detectTapGestures(
                                        onTap = { pos -> wordAt(pos)?.let { wi -> playFromMs((words[wi].start * 1000).toLong()) } },
                                        onLongPress = { pos -> wordAt(pos)?.let { wi ->
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress); editIdx = wi } }
                                    )
                                })
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
        // Player pill with seek slider
        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(Brush.radialGradient(listOf(Blue, Color(0xFF0B3D91))))
                    .clickable { toggle() }, contentAlignment = Alignment.Center) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(28.dp)) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    val frac = if (scrubbing) scrubFrac else if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f
                    // Time always runs left to right, even in the Persian layout.
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Column {
                            Slider(value = frac,
                                onValueChange = { scrubbing = true; scrubFrac = it },
                                onValueChangeFinished = {
                                    scrubbing = false
                                    if (durMs > 0) seekToMs((scrubFrac * durMs).toLong())
                                },
                                colors = SliderDefaults.colors(thumbColor = Cyan, activeTrackColor = Cyan, inactiveTrackColor = pal.track))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(Export.fmt((if (scrubbing) scrubFrac * durMs else posMs.toFloat()) / 1000.0), color = Muted, fontSize = 11.sp)
                                Text(Export.fmt(durMs / 1000.0), color = Muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.clip(CircleShape).border(1.dp, Border, CircleShape).clickable {
                    speed = when (speed) { 1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f; 2f -> 0.75f; else -> 1f }
                    player?.let { applySpeed(it) }
                }.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text("${if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()}×", color = Cyan, fontSize = 12.sp) }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    val ei = editIdx
    if (ei != null && ei in words.indices) {
        CorrectionDialog(words, ei,
            onDismiss = { editIdx = null },
            onSave = { newCore, alsoSimilar ->
                val targets = listOf(ei) + alsoSimilar
                val updated = item.copy(words = Correction.apply(item.words, targets.map { cleanToOrig[it] }, newCore))
                onUpdate(updated)
                AvaPrefs.addToDictionary(ctx, newCore)
                Toast.makeText(ctx, "${L.corrected}: ${targets.size}", Toast.LENGTH_SHORT).show()
                editIdx = null
            })
    }
}

/** Edit one word; optionally fix every similar word in the transcript too. */
@Composable
fun CorrectionDialog(words: List<Word>, index: Int, onDismiss: () -> Unit, onSave: (String, List<Int>) -> Unit) {
    val original = remember(index) { Correction.split(words[index].text).second }
    var text by remember(index) { mutableStateOf(original) }
    val similar = remember(index, words) { Correction.findSimilar(words, index) }
    var applyAll by remember(index) { mutableStateOf(true) }
    val preview = remember(similar) { similar.map { Correction.split(words[it].text).second }.distinct().take(6).joinToString("، ") }
    val canSave = text.isNotBlank() && text.trim() != original
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text(L.editWord, color = Fg) },
        text = {
            Column {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(L.editHint) },
                    textStyle = TextStyle(fontSize = 18.sp, textDirection = TextDirection.Content),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Blue, unfocusedBorderColor = Border,
                        focusedTextColor = Fg, unfocusedTextColor = Fg, focusedLabelColor = Blue, unfocusedLabelColor = Muted))
                Spacer(Modifier.height(12.dp))
                if (similar.isEmpty()) Text(L.noSimilar, color = Muted, fontSize = 13.sp)
                else {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { applyAll = !applyAll },
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(applyAll, { applyAll = it }, colors = CheckboxDefaults.colors(checkedColor = Blue))
                        Column {
                            Text(L.applySimilar, color = Fg, fontSize = 14.sp)
                            Text("${similar.size} ${L.similarFound}", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Text(preview, color = Cyan, fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp, top = 4.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text.trim(), if (applyAll) similar else emptyList()) }, enabled = canSave) { Text(L.save) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.cancel, color = Muted) } }
    )
}

fun paraAnnotated(words: List<Word>, idxs: List<Int>, currentWord: Int, matchSet: Set<Int>, currentMatchWord: Int, pal: Palette): AnnotatedString =
    buildAnnotatedString {
        pushStyle(ParagraphStyle(textAlign = TextAlign.Right, textDirection = TextDirection.Rtl))
        idxs.forEachIndexed { n, idx ->
            if (n > 0) append(" ")
            val w = words[idx].text
            val style = when {
                idx == currentWord -> SpanStyle(color = Color.White, background = pal.blue, fontWeight = FontWeight.Bold)
                idx == currentMatchWord -> SpanStyle(color = Color.Black, background = Color(0xFFFFB020), fontWeight = FontWeight.Bold)
                idx in matchSet -> SpanStyle(color = Color.Black, background = Color(0xFFFFE082))
                w.any { it in 'A'..'Z' || it in 'a'..'z' } -> SpanStyle(color = pal.cyan, fontWeight = FontWeight.Medium)
                else -> SpanStyle(color = pal.fg)
            }
            pushStringAnnotation("WORD", idx.toString()); withStyle(style) { append(w) }; pop()
        }
        pop()
    }

@Composable
fun BottomNav(screen: Screen, go: (Screen) -> Unit) {
    Row(Modifier.fillMaxWidth().background(AvaPrefs.pal.nav).border(1.dp, Border).padding(vertical = 8.dp)) {
        listOf(Screen.Home to (Icons.Filled.Home to L.home), Screen.Files to (Icons.Filled.Folder to L.files),
            Screen.History to (Icons.Filled.History to L.history), Screen.Settings to (Icons.Filled.Settings to L.settings)).forEach { (s, pair) ->
            val active = screen == s
            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                .background(if (active) Blue.copy(alpha = .16f) else Color.Transparent)
                .clickable { go(s) }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(pair.first, null, tint = if (active) Cyan else Muted)
                Text(pair.second, color = if (active) Cyan else Muted, fontSize = 12.sp)
            }
        }
    }
}
