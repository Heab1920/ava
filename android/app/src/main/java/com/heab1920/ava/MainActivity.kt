@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.heab1920.ava
import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import kotlinx.coroutines.*
import kotlin.math.*

// Colors (Bg, Card, Fg, …) and UI strings (L.*) live in Prefs.kt and follow the chosen theme / color / language.
// Layout: the left/right order of the UI is the same in both languages; in Persian only the text is right-aligned.

enum class Screen { Home, History, Settings, Transcribing, Transcript }

class MainActivity : ComponentActivity() {
    private var incoming = mutableStateOf<Uri?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incoming.value = extractUri(intent)
        setContent { AvaApp(incoming) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); extractUri(intent)?.let { incoming.value = it } }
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

/** Text alignment for the current UI language: Persian text sits on the right, the layout itself does not flip. */
val TextStart: TextAlign get() = if (AvaPrefs.fa) TextAlign.Right else TextAlign.Left
val ColStart: Alignment.Horizontal get() = if (AvaPrefs.fa) Alignment.End else Alignment.Start

@Composable
fun AvaApp(incoming: MutableState<Uri?>) {
    val ctx = LocalContext.current
    remember { AvaPrefs.load(ctx); HistoryStore.load(ctx); true }
    val systemDark = isSystemInDarkTheme()
    val dark = when (AvaPrefs.theme) { ThemeMode.SYSTEM -> systemDark; ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    val accent = AvaPrefs.accent
    val (main, second) = if (accent == Accent.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val sc = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        sc.primary to sc.tertiary
    } else {
        val a = if (accent == Accent.DYNAMIC) Accent.NEST else accent
        if (dark) Color(a.darkMain) to Color(a.darkSecond) else Color(a.lightMain) to Color(a.lightSecond)
    }
    val pal = remember(dark, main, second) { buildPalette(dark, main, second) }
    AvaPrefs.pal = pal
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
    val history = HistoryStore.items
    var currentId by remember { mutableStateOf<Long?>(null) }
    val current = currentId?.let { id -> history.firstOrNull { it.id == id } }
    val scope = rememberCoroutineScope()

    val tabs = listOf(Screen.Home, Screen.History, Screen.Settings)
    val pagerState = rememberPagerState(initialPage = 0) { tabs.size }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page -> if (screen in tabs) screen = tabs[page] }
    }
    fun goTab(target: Screen) {
        screen = target
        scope.launch { pagerState.animateScrollToPage(tabs.indexOf(target)) }
    }
    fun open(item: HistoryItem) { currentId = item.id; screen = Screen.Transcript }
    // Back from the progress screen just leaves it: the transcription keeps running in the background.
    BackHandler(enabled = screen != Screen.Home) { goTab(Screen.Home) }

    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun startTranscribe(uri: Uri) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        Transcriber.enqueue(ctx, uri)
        screen = Screen.Transcribing
    }
    LaunchedEffect(incoming.value) { incoming.value?.let { startTranscribe(it); incoming.value = null } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) {}
            startTranscribe(uri) }
    }

    LaunchedEffect(Unit) { Updater.autoCheck(ctx) }

    // Results from the background queue
    LaunchedEffect(Transcriber.finished) {
        Transcriber.finished?.let { item ->
            if (screen == Screen.Transcribing && !Transcriber.busy) open(item)
            Transcriber.finished = null
        }
    }
    LaunchedEffect(Transcriber.lastError) {
        Transcriber.lastError?.let { Toast.makeText(ctx, "${L.error}: $it", Toast.LENGTH_LONG).show(); Transcriber.lastError = null
            if (screen == Screen.Transcribing && !Transcriber.busy) goTab(Screen.Home) }
    }
    LaunchedEffect(Transcriber.lastCancelled) {
        if (Transcriber.lastCancelled) { Toast.makeText(ctx, L.cancelled, Toast.LENGTH_SHORT).show(); Transcriber.lastCancelled = false
            if (screen == Screen.Transcribing && !Transcriber.busy) goTab(Screen.Home) }
    }

    val scheme = if (pal.dark) darkColorScheme(primary = pal.blue, secondary = pal.cyan, background = pal.bg, surface = pal.card,
                    onBackground = pal.fg, onSurface = pal.fg, onPrimary = pal.onAccent, surfaceContainerHigh = pal.card2)
                 else lightColorScheme(primary = pal.blue, secondary = pal.cyan, background = pal.bg, surface = pal.card,
                    onBackground = pal.fg, onSurface = pal.fg, onPrimary = pal.onAccent, surfaceContainerHigh = pal.card2)
    MaterialTheme(colorScheme = scheme) {
      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr,
          LocalTextStyle provides LocalTextStyle.current.copy(textAlign = TextStart, textDirection = TextDirection.Content)) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(pal.bgTop, pal.bg, pal.bgBottom)))) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    if (screen in tabs) {
                        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                            when (tabs[page]) {
                                Screen.Home -> HomeScreen(history, { picker.launch(arrayOf("audio/*")) },
                                    onOpen = { open(it) }, onSeeAll = { goTab(Screen.History) }, onProgress = { screen = Screen.Transcribing })
                                Screen.History -> HistoryScreen(history, onOpen = { open(it) },
                                    onDelete = { ids -> HistoryStore.delete(ctx, ids); Toast.makeText(ctx, L.deleted, Toast.LENGTH_SHORT).show() })
                                Screen.Settings -> SettingsScreen()
                                else -> {}
                            }
                        }
                    } else when (screen) {
                        Screen.Transcribing -> TranscribingScreen(onBack = { goTab(Screen.Home) })
                        Screen.Transcript -> current?.let { TranscriptScreen(it, onUpdate = { u -> HistoryStore.update(ctx, u) }) { goTab(Screen.Home) } }
                            ?: LaunchedEffect(Unit) { goTab(Screen.Home) }
                        else -> {}
                    }
                }
                if (screen in tabs) BottomNav(screen) { goTab(it) }
            }
            Updater.available?.let { UpdateDialog(it) { Updater.available = null } }
        }
      }
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.clip(RoundedCornerShape(22.dp)).background(Brush.verticalGradient(listOf(Card2, Card)))
        .border(1.dp, Border, RoundedCornerShape(22.dp)).padding(16.dp), content = content)
}

/** Rounded square with the accent gradient, used for icons next to list rows. */
@Composable
fun IconTile(icon: androidx.compose.ui.graphics.vector.ImageVector, size: Int = 46) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(14.dp))
        .background(Brush.linearGradient(listOf(Blue.copy(alpha = .30f), Cyan.copy(alpha = .22f)))),
        contentAlignment = Alignment.Center) { Icon(icon, null, tint = Cyan) }
}

@Composable
fun AccentButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(50)).background(Brush.horizontalGradient(listOf(Blue, lerp(Blue, Cyan, .55f))))
        .clickable { onClick() }.padding(horizontal = 22.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = AvaPrefs.pal.onAccent); Spacer(Modifier.width(8.dp))
            Text(text, color = AvaPrefs.pal.onAccent, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun AvaLogo(size: Int = 34) {
    val blue = Blue; val cyan = Cyan
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("A", fontSize = size.sp, fontWeight = FontWeight.Bold, color = Fg)
        Canvas(Modifier.width((size * 1.1).toInt().dp).height(size.dp)) {
            val pts = listOf(0.5f,0.35f,0.65f,0.2f,0.8f,0.95f,0.55f,0.75f,0.3f,0.5f)
            val path = Path()
            pts.forEachIndexed { i, y -> val x = this.size.width * i / (pts.size - 1)
                if (i == 0) path.moveTo(x, this.size.height * y) else path.lineTo(x, this.size.height * y) }
            drawPath(path, Brush.horizontalGradient(listOf(blue, cyan)), style = androidx.compose.ui.graphics.drawscope.Stroke(3.5f, cap = StrokeCap.Round))
        }
        Text("A", fontSize = size.sp, fontWeight = FontWeight.Bold, color = Fg)
    }
}

/** Card on Home while a file is being transcribed in the background. */
@Composable
fun BackgroundJobCard(onClick: () -> Unit) {
    val cur = Transcriber.current
    GlassCard(Modifier.fillMaxWidth().clickable { onClick() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = { Transcriber.progress }, Modifier.size(46.dp), color = Cyan,
                    trackColor = AvaPrefs.pal.track, strokeWidth = 4.dp)
                Text("${(Transcriber.progress * 100).toInt()}", color = Fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), horizontalAlignment = ColStart) {
                Text(cur?.name ?: L.transcribing, color = Fg, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                val more = Transcriber.queue.size
                Text(L.inBackground + if (more > 0) " • +$more ${L.queued}" else "", color = Muted, fontSize = 12.sp)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Muted)
        }
    }
}

@Composable
fun HomeScreen(history: List<HistoryItem>, onBrowse: () -> Unit, onOpen: (HistoryItem) -> Unit, onSeeAll: () -> Unit, onProgress: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), contentPadding = PaddingValues(vertical = 18.dp)) {
        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                AvaLogo(36)
                Text(L.appName, color = Cyan, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                Text(L.subtitle, color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(18.dp))
            if (Transcriber.busy) { BackgroundJobCard(onProgress); Spacer(Modifier.height(14.dp)) }
            GlassCard(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    .border(1.5.dp, Brush.linearGradient(listOf(Blue.copy(alpha = .7f), Cyan.copy(alpha = .5f))), RoundedCornerShape(18.dp))
                    .background(Brush.linearGradient(listOf(Blue.copy(alpha = .10f), Cyan.copy(alpha = .05f)))).padding(22.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(66.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Blue, Cyan))),
                            contentAlignment = Alignment.Center) { Icon(Icons.Filled.GraphicEq, null, tint = AvaPrefs.pal.onAccent, modifier = Modifier.size(32.dp)) }
                        Spacer(Modifier.height(12.dp))
                        Text(L.dropTitle, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Fg, textAlign = TextAlign.Center)
                        Text(L.dropFormats, color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(14.dp))
                        AccentButton(L.browse, Icons.Filled.FolderOpen, onClick = onBrowse)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            HeaderRow(title = { Text(L.recent, color = Fg, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                action = { Text(L.seeAll, color = Cyan, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onSeeAll() }.padding(4.dp)) })
            Spacer(Modifier.height(10.dp))
            if (history.isEmpty()) Text(L.noRecordings, color = Muted, modifier = Modifier.fillMaxWidth())
        }
        items(history.take(6), key = { it.id }) { item -> HistoryRow(item, onClick = { onOpen(item) }); Spacer(Modifier.height(10.dp)) }
    }
}

/** A title and an action on one line: the title sits where the language reads from (right in Persian, left in English). */
@Composable
fun HeaderRow(title: @Composable () -> Unit, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (AvaPrefs.fa) { action(); Spacer(Modifier.weight(1f)); title() } else { title(); Spacer(Modifier.weight(1f)); action() }
    }
}

@Composable
fun HistoryRow(item: HistoryItem, selected: Boolean? = null, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val sel = selected == true
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
        .background(if (sel) Brush.linearGradient(listOf(Blue.copy(alpha = .28f), Cyan.copy(alpha = .16f))) else Brush.verticalGradient(listOf(Card2, Card)))
        .border(if (sel) 1.5.dp else 1.dp, if (sel) Blue else Border, RoundedCornerShape(22.dp))
        .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selected != null) {
                Icon(if (sel) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null, tint = if (sel) Cyan else Muted)
                Spacer(Modifier.width(10.dp))
            }
            IconTile(Icons.Filled.GraphicEq)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), horizontalAlignment = ColStart) {
                Text(item.name, color = Fg, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text("${Export.fmt(item.durationSec)}  •  ${L.persian}  •  ${item.words.count { !it.text.contains('\n') }} ${L.words}", color = Muted, fontSize = 12.sp)
            }
            if (selected == null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Muted)
        }
    }
}

/** History: long-press a row (or tap Select) to pick one or several, then delete them together. */
@Composable
fun HistoryScreen(history: List<HistoryItem>, onOpen: (HistoryItem) -> Unit, onDelete: (Set<Long>) -> Unit) {
    var selecting by remember { mutableStateOf(false) }
    val chosen = remember { mutableStateListOf<Long>() }
    var confirm by remember { mutableStateOf(false) }
    BackHandler(enabled = selecting) { selecting = false; chosen.clear() }
    fun toggle(id: Long) { if (id in chosen) chosen.remove(id) else chosen.add(id) }
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                IconButton(onClick = { selecting = false; chosen.clear() }) { Icon(Icons.Filled.Close, L.cancel, tint = Fg) }
                Text("${chosen.size} ${L.selected}", color = Fg, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), textAlign = TextAlign.Left)
                TextButton(onClick = { if (chosen.size == history.size) chosen.clear() else { chosen.clear(); chosen.addAll(history.map { it.id }) } }) {
                    Icon(Icons.Filled.SelectAll, null, tint = Cyan); Spacer(Modifier.width(4.dp)); Text(L.selectAll, color = Cyan) }
                IconButton(onClick = { if (chosen.isNotEmpty()) confirm = true }, enabled = chosen.isNotEmpty()) {
                    Icon(Icons.Filled.Delete, L.delete, tint = if (chosen.isNotEmpty()) AvaPrefs.pal.danger else Muted) }
            } else {
                HeaderRow(title = { Text(L.history, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Fg) },
                    action = { if (history.isNotEmpty()) TextButton(onClick = { selecting = true }) {
                        Icon(Icons.Filled.Checklist, null, tint = Cyan); Spacer(Modifier.width(4.dp)); Text(L.select, color = Cyan) } })
            }
        }
        Spacer(Modifier.height(10.dp))
        if (history.isEmpty()) Text(L.nothingYet, color = Muted, modifier = Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
            items(history, key = { it.id }) { item ->
                HistoryRow(item, selected = if (selecting) item.id in chosen else null,
                    onLongClick = { if (!selecting) selecting = true; toggle(item.id) },
                    onClick = { if (selecting) toggle(item.id) else onOpen(item) })
                Spacer(Modifier.height(10.dp))
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, containerColor = Card,
        title = { Text("${L.deleteTitle} (${chosen.size})", color = Fg) },
        text = { Text(L.deleteConfirm, color = Muted) },
        confirmButton = { TextButton(onClick = { onDelete(chosen.toSet()); chosen.clear(); selecting = false; confirm = false }) {
            Text(L.delete, color = AvaPrefs.pal.danger, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(L.cancel, color = Muted) } })
}

/** A row of pill buttons; exactly one is selected. */
@Composable
fun Segmented(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Blue.copy(alpha = .08f))
        .border(1.dp, Border, RoundedCornerShape(50)).padding(4.dp)) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Box(Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(50))
                .background(if (on) Brush.horizontalGradient(listOf(Blue, lerp(Blue, Cyan, .5f))) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)))
                .clickable { onSelect(i) }, contentAlignment = Alignment.Center) {
                Text(label, color = if (on) AvaPrefs.pal.onAccent else Fg, fontSize = 13.sp, textAlign = TextAlign.Center,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
fun SectionTitle(text: String) = Text(text, color = Fg, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth())

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(18.dp).verticalScroll(rememberScrollState())) {
        Text(L.settings, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Fg, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))

        GlassCard(Modifier.fillMaxWidth()) {
            SectionTitle(L.quality)
            Spacer(Modifier.height(10.dp))
            val qs = Quality.values().toList()
            Segmented(qs.map { qualityLabel(it) }, qs.indexOf(AvaPrefs.quality)) { AvaPrefs.quality = qs[it]; AvaPrefs.save(ctx) }
            Spacer(Modifier.height(8.dp))
            Text(qualityHint(AvaPrefs.quality), color = Muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(14.dp))

        GlassCard(Modifier.fillMaxWidth()) {
            SectionTitle(L.theme)
            Spacer(Modifier.height(10.dp))
            val ts = ThemeMode.values().toList()
            Segmented(ts.map { themeLabel(it) }, ts.indexOf(AvaPrefs.theme)) { AvaPrefs.theme = ts[it]; AvaPrefs.save(ctx) }
            Spacer(Modifier.height(16.dp))
            SectionTitle(L.colors)
            Spacer(Modifier.height(10.dp))
            val dark = AvaPrefs.pal.dark
            val accents = Accent.values().filter { it != Accent.DYNAMIC || Accent.dynamicSupported }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                accents.forEach { a ->
                    val on = AvaPrefs.accent == a
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(46.dp).clip(RoundedCornerShape(12.dp))
                        .clickable { AvaPrefs.chooseAccent(ctx, a) }.padding(4.dp)) {
                        val brush = if (a == Accent.DYNAMIC) Brush.sweepGradient(listOf(Color(0xFF3B9BFF), Color(0xFFA78BFA), Color(0xFFFB7185), Color(0xFFFBBF24), Color(0xFF34D399), Color(0xFF3B9BFF)))
                            else Brush.linearGradient(if (dark) listOf(Color(a.darkMain), Color(a.darkSecond)) else listOf(Color(a.lightMain), Color(a.lightSecond)))
                        Box(Modifier.size(34.dp).clip(CircleShape).background(brush)
                            .border(if (on) 3.dp else 1.dp, if (on) Fg else Border, CircleShape), contentAlignment = Alignment.Center) {
                            if (on) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(accentLabel(a), color = if (on) Fg else Muted, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            SectionTitle(L.language)
            Spacer(Modifier.height(10.dp))
            val ls = UiLang.values().toList()
            Segmented(listOf("فارسی", "English"), ls.indexOf(AvaPrefs.lang)) { AvaPrefs.lang = ls[it]; AvaPrefs.save(ctx) }
        }
        Spacer(Modifier.height(14.dp))

        GlassCard(Modifier.fillMaxWidth()) {
            HeaderRow(title = { Text(L.dictionary, color = Fg, fontWeight = FontWeight.SemiBold) },
                action = { if (AvaPrefs.dictionary.isNotEmpty())
                    TextButton(onClick = { AvaPrefs.dictionary.clear(); AvaPrefs.save(ctx) }) { Text(L.clear, color = AvaPrefs.pal.danger) } })
            Text(L.dictionaryHint, color = Muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            if (AvaPrefs.dictionary.isEmpty()) Text(L.dictionaryEmpty, color = Muted, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
            else FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, if (AvaPrefs.fa) Alignment.End else Alignment.Start),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AvaPrefs.dictionary.toList().forEach { w ->
                    Row(Modifier.clip(RoundedCornerShape(50)).background(Blue.copy(alpha = .14f)).border(1.dp, Border, RoundedCornerShape(50))
                        .clickable { AvaPrefs.removeFromDictionary(ctx, w) }.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(w, color = Fg, fontSize = 13.sp); Spacer(Modifier.width(4.dp))
                        Icon(Icons.Filled.Close, null, tint = Muted, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        UpdatesCard()
        Spacer(Modifier.height(14.dp))
        GlassCard(Modifier.fillMaxWidth()) {
            SectionTitle(L.model)
            Text(L.modelInfo, color = Muted, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(14.dp))
        AboutCard()
    }
}
/** Opens a public link (Telegram, Instagram, GitHub) in the browser; silent if no browser is available. */
private fun openLink(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
@Composable
fun LinkRow(icon: ImageVector, label: String, value: String, url: String) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { openLink(ctx, url) }.padding(vertical = 7.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, 38)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), horizontalAlignment = ColStart) {
            Text(label, color = Fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(value, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = Muted, modifier = Modifier.size(18.dp))
    }
}
/** The About card: AVA under its maker's brand HeabNest, with channels and the optional USDT support address. */
@Composable
fun AboutCard() {
    val ctx = LocalContext.current
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.ava_icon), "AVA", Modifier.size(84.dp).clip(RoundedCornerShape(22.dp)))
            Spacer(Modifier.height(10.dp))
            Text(L.appName, color = Fg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("v" + appVersion(ctx), color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(L.aboutLead, color = Muted, fontSize = 13.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = Border)
        Spacer(Modifier.height(14.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.heabnest_logo), "HeabNest", Modifier.size(96.dp).clip(RoundedCornerShape(20.dp))
                .border(1.dp, Border, RoundedCornerShape(20.dp)))
            Spacer(Modifier.height(8.dp))
            Text(L.brandName, color = Fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(L.brandTagline, color = Cyan, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Text(L.aboutMaker, color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(10.dp))
        LinkRow(Icons.Filled.Send, L.telegram, "@heabnest", "https://t.me/heabnest")
        LinkRow(Icons.Filled.PhotoCamera, L.instagram, "@heabnest", "https://instagram.com/heabnest")
        LinkRow(Icons.Filled.Code, L.github, "github.com/Heab1920/ava", "https://github.com/Heab1920/ava")
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = Border)
        Spacer(Modifier.height(12.dp))
        // Support address: tap to copy the full address to the clipboard.
        Text(L.supportUsdt, color = Fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card2).border(1.dp, Border, RoundedCornerShape(12.dp))
            .clickable {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("USDT TRC20", "TTNEbeaiTe65dho6BHGwUQfVLeLo5eq2K7"))
                Toast.makeText(ctx, L.copied, Toast.LENGTH_SHORT).show()
            }.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text("TTNEbeaiTe65dho6BHGwUQfVLeLo5eq2K7", color = Cyan, fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(4.dp))
        Text(L.supportHint, color = Muted, fontSize = 11.sp, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = Border)
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("arianrobn17@gmail.com", color = Muted, fontSize = 12.sp)
            Text(L.poweredBy, color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun UpdateDialog(info: UpdateInfo, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(onDismissRequest = onDismiss, containerColor = Card,
        icon = { Icon(Icons.Filled.SystemUpdate, null, tint = Cyan) },
        title = { Text(L.updateTitle, color = Fg, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
        text = { Text(L.updateBody.format(info.version), color = Muted, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = {
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            onDismiss() }) { Text(L.getUpdate, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.later, color = Muted) } })
}

@Composable
fun UpdatesCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    GlassCard(Modifier.fillMaxWidth()) {
        SectionTitle(L.updates)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { AvaPrefs.autoUpdateCheck = !AvaPrefs.autoUpdateCheck; AvaPrefs.save(ctx) },
            verticalAlignment = Alignment.CenterVertically) {
            Switch(AvaPrefs.autoUpdateCheck, { AvaPrefs.autoUpdateCheck = it; AvaPrefs.save(ctx) },
                colors = SwitchDefaults.colors(checkedTrackColor = Blue, checkedThumbColor = AvaPrefs.pal.onAccent))
            Spacer(Modifier.width(10.dp))
            Text(L.autoCheck, color = Fg, fontSize = 14.sp, modifier = Modifier.weight(1f))
        }
        Text(L.autoCheckHint, color = Muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (AvaPrefs.fa) Arrangement.End else Arrangement.Start) {
            AccentButton(if (Updater.checking) L.checking else L.checkNow, Icons.Filled.SystemUpdate) {
                if (Updater.checking) return@AccentButton
                Updater.checking = true
                scope.launch {
                    try {
                        val u = Updater.check(ctx)
                        if (u != null) Updater.available = u else Toast.makeText(ctx, L.upToDate, Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) { Toast.makeText(ctx, L.checkFailed, Toast.LENGTH_SHORT).show() }
                    finally { Updater.checking = false }
                }
            }
        }
    }
}

fun appVersion(ctx: Context): String = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }

@Composable
fun Waveform(modifier: Modifier = Modifier, progress: Float = 1f, animated: Boolean = false) {
    val t = if (animated) {
        val tr = rememberInfiniteTransition(label = "w")
        tr.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "p").value
    } else 0f
    val on = Cyan; val on2 = Blue; val off = AvaPrefs.pal.track
    Canvas(modifier) {
        val bars = 72; val bw = size.width / bars
        for (i in 0 until bars) {
            val x = i * bw + bw / 2
            val env = sin(PI * i / bars).toFloat().pow(0.7f)
            val h = size.height * env * (0.25f + 0.75f * abs(sin(i * 1.7f + t)).toFloat())
            val active = i.toFloat() / bars <= progress
            drawLine(if (active) lerp(on2, on, i.toFloat() / bars) else off, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2),
                strokeWidth = bw * 0.55f, cap = StrokeCap.Round)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranscribingScreen(onBack: () -> Unit) {
    val cur = Transcriber.current
    val progress = Transcriber.progress
    val words = Transcriber.liveWords
    val ctx = LocalContext.current
    val clip = remember(cur?.uri) { ClipPlayer(ctx.applicationContext, cur?.uri?.toString()) }
    DisposableEffect(cur?.uri) { onDispose { clip.release() } }
    // Playback may only go as far as the engine has transcribed; it resumes by itself as more text arrives.
    LaunchedEffect(Transcriber.readySec) { clip.updateLimit((Transcriber.readySec * 1000).toLong()) }
    LaunchedEffect(clip.playing) {
        while (clip.playing) { clip.tick(); delay(80) }
    }
    val spoken = if (clip.playing || clip.posMs > 0) words.indexOfLast { it.start <= clip.posMs / 1000.0 } else -1
    // Set when the user picks a spot on the player slider: the live text scrolls to that spot.
    var revealMs by remember { mutableLongStateOf(-1L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = System.currentTimeMillis() } }
    val elapsed = if (Transcriber.startedAt > 0) (now - Transcriber.startedAt) / 1000 else 0
    val remain = if (progress > 0.02f) (elapsed * (1 - progress) / progress).toLong() else 0
    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Fg) }
            Text(L.transcribing, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Fg, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Filled.GraphicEq)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), horizontalAlignment = ColStart) {
                    Text(cur?.name ?: (Transcriber.queue.firstOrNull()?.name ?: "…"), color = Fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val more = Transcriber.queue.size
                    Text("${L.processing} • ${qualityLabel(AvaPrefs.quality)}" + if (more > 0) " • +$more ${L.queued}" else "", color = Muted, fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        // Listen to the file while it is being transcribed; only the word being heard right now lights up below.
        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { clip.toggle() }, enabled = cur != null && (clip.limitMs > 0 || clip.playing)) {
                    Icon(if (clip.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (clip.playing) L.pause else L.play,
                        tint = if (cur != null && (clip.limitMs > 0 || clip.playing)) Cyan else Muted, modifier = Modifier.size(32.dp)) }
                Spacer(Modifier.width(4.dp))
                Column(Modifier.weight(1f), horizontalAlignment = ColStart) {
                    Text(if (clip.waiting) L.waitingForText else L.listenWhileTranscribing, color = if (clip.waiting) Cyan else Fg, fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${Export.fmt(clip.posMs / 1000.0)} / ${Export.fmt(if (clip.durMs > 0) clip.durMs / 1000.0 else 0.0)}", color = Muted, fontSize = 11.sp)
                }
                Box(Modifier.clip(RoundedCornerShape(50)).border(1.dp, Border, RoundedCornerShape(50)).clickable(enabled = cur != null) { clip.cycleSpeed() }
                    .padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text("${if (clip.speed % 1f == 0f) clip.speed.toInt().toString() else clip.speed.toString()}×", color = Cyan, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold) }
            }
            val frac = if (clip.durMs > 0) (clip.posMs.toFloat() / clip.durMs).coerceIn(0f, 1f) else 0f
            // The track past the transcribed part is dimmed and cannot be dragged into: seekTo clamps to clip.limitMs.
            val limitFrac = if (clip.durMs > 0) (clip.limitMs.toFloat() / clip.durMs).coerceIn(0f, 1f) else 0f
            val canPlay = cur != null && clip.durMs > 0 && clip.limitMs > 0
            Slider(value = frac, onValueChange = { val ms = (it * clip.durMs).toLong(); clip.seekTo(ms); revealMs = ms },
                onValueChangeFinished = { clip.play() },
                enabled = canPlay,
                colors = SliderDefaults.colors(thumbColor = Cyan, activeTrackColor = Cyan, inactiveTrackColor = AvaPrefs.pal.track,
                    disabledThumbColor = Muted, disabledActiveTrackColor = Cyan.copy(alpha = .5f), disabledInactiveTrackColor = AvaPrefs.pal.track),
                track = { st -> ClipTrack(st, limitFrac, canPlay, AvaPrefs.pal) },
                modifier = Modifier.fillMaxWidth().height(24.dp))
        }
        Spacer(Modifier.height(12.dp))
        GlassCard(Modifier.fillMaxWidth()) {
            Waveform(Modifier.fillMaxWidth().height(96.dp), progress = 1f, animated = true)
            Spacer(Modifier.height(8.dp))
            Text("${(progress * 100).toInt()}%", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Fg, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                color = Cyan, trackColor = AvaPrefs.pal.track)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${Export.fmt(elapsed.toDouble())} ${L.elapsed}", color = Muted, fontSize = 12.sp)
                Text(if (remain > 0) "~ ${Export.fmt(remain.toDouble())} ${L.left}" else L.estimating, color = Muted, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Blue.copy(alpha = .10f)).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Info, null, tint = Cyan, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
            Text(L.backgroundHint, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(L.persian, color = Muted, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text(L.live, color = Fg, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp)); Box(Modifier.size(8.dp).clip(CircleShape).background(Cyan))
        }
        Spacer(Modifier.height(8.dp))
        GlassCard(Modifier.fillMaxWidth().weight(1f)) {
            val pal = AvaPrefs.pal
            // No automatic scrolling while new words arrive; the text only moves when the user seeks with the slider.
            val paras = remember(words.size) { liveParas(words) }
            val listState = rememberLazyListState()
            val scope = rememberCoroutineScope()
            fun reveal(ms: Long) {
                val sec = ms / 1000.0
                val wi = words.indexOfLast { it.start <= sec && !it.text.contains("\n") }
                if (wi < 0 || paras.isEmpty()) return
                val pi = paras.indexOfFirst { wi in it.second }
                if (pi >= 0) scope.launch { listState.scrollToItem(pi) }
            }
            LaunchedEffect(revealMs) { if (revealMs >= 0) reveal(revealMs) }
            if (words.isEmpty()) Text(L.listening, color = Fg, fontSize = 16.sp, lineHeight = 26.sp, textAlign = TextAlign.Right,
                modifier = Modifier.fillMaxWidth())
            else LazyColumn(Modifier.fillMaxWidth(), state = listState) {
                itemsIndexed(paras) { _, (_, idxs) ->
                    val annotated = paraAnnotated(words, idxs, spoken, emptySet(), -1, pal)
                    val annState = rememberUpdatedState(annotated)
                    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                    Text(annotated, color = Fg, fontSize = 16.sp, lineHeight = 26.sp,
                        style = TextStyle(textDirection = TextDirection.Rtl, textAlign = TextAlign.Right),
                        onTextLayout = { layout = it },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).pointerInput(idxs) {
                            // Tap a word to play from that word, the same way the finished transcript works.
                            detectTapGestures { pos ->
                                val l = layout ?: return@detectTapGestures
                                val off = l.getOffsetForPosition(pos)
                                val wi = annState.value.getStringAnnotations("WORD", off, off).firstOrNull()?.item?.toIntOrNull()
                                if (wi != null && wi in words.indices) clip.playFrom((words[wi].start * 1000).toLong())
                            }
                        })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = { Transcriber.cancelCurrent() }, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(50),
            enabled = cur != null,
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
        // Only touch playbackParams while playing: setting speed on a paused MediaPlayer resumes playback.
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
            Text(L.transcript, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Fg, modifier = Modifier.weight(1f))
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
                IconTile(Icons.Filled.GraphicEq, 44)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), horizontalAlignment = ColStart) {
                    Text(item.name, color = Fg, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text("${L.englishTerms} • ${Export.fmt(item.durationSec)}", color = Muted, fontSize = 12.sp)
                }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.clip(RoundedCornerShape(50)).background(AvaPrefs.pal.okBg).padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Text(L.ready, color = AvaPrefs.pal.ok, fontSize = 12.sp) }
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(L.search, color = Muted, modifier = Modifier.fillMaxWidth()) },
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
            singleLine = true, shape = RoundedCornerShape(16.dp),
            textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Blue, unfocusedBorderColor = Border,
                focusedTextColor = Fg, unfocusedTextColor = Fg, focusedContainerColor = Card, unfocusedContainerColor = Card))
        Spacer(Modifier.height(6.dp))
        Text(L.longPressHint, color = Muted, fontSize = 11.sp, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        val pal = AvaPrefs.pal
        LazyColumn(Modifier.weight(1f), state = listState) {
            itemsIndexed(paras) { _, (t, idxs) ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Row {
                        Text(Export.fmt(t), color = Cyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { playFromMs((t * 1000).toLong()) }.padding(2.dp))
                        Spacer(Modifier.width(12.dp))
                        val annotated = paraAnnotated(words, idxs, currentWord, matchSet, currentMatchWord, pal)
                        val annState = rememberUpdatedState(annotated)
                        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                        fun wordAt(pos: Offset): Int? {
                            val l = layout ?: return null
                            val off = l.getOffsetForPosition(pos)
                            return annState.value.getStringAnnotations("WORD", off, off).firstOrNull()?.item?.toIntOrNull()
                        }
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
                Spacer(Modifier.height(10.dp))
            }
        }
        // Player
        val frac = if (scrubbing) scrubFrac else if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(Brush.linearGradient(listOf(Card2, lerp(Card, Blue, .10f))))
            .border(1.dp, Border, RoundedCornerShape(26.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
            Slider(value = frac,
                onValueChange = { scrubbing = true; scrubFrac = it },
                onValueChangeFinished = { scrubbing = false; if (durMs > 0) seekToMs((scrubFrac * durMs).toLong()) },
                colors = SliderDefaults.colors(thumbColor = Cyan, activeTrackColor = Cyan, inactiveTrackColor = pal.track),
                modifier = Modifier.height(28.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(Export.fmt((if (scrubbing) scrubFrac * durMs else posMs.toFloat()) / 1000.0), color = Muted, fontSize = 11.sp)
                Text(Export.fmt(durMs / 1000.0), color = Muted, fontSize = 11.sp)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.width(56.dp).clip(RoundedCornerShape(50)).border(1.dp, Border, RoundedCornerShape(50)).clickable {
                    speed = when (speed) { 1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f; 2f -> 0.75f; else -> 1f }
                    player?.let { applySpeed(it) }
                }.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                    Text("${if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()}×", color = Cyan, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { seekToMs(posMs - 10_000) }) { Icon(Icons.Filled.Replay10, L.rewind, tint = Fg, modifier = Modifier.size(28.dp)) }
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(58.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Blue, Cyan)))
                        .clickable { toggle() }, contentAlignment = Alignment.Center) {
                        Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = pal.onAccent, modifier = Modifier.size(32.dp)) }
                    Spacer(Modifier.width(6.dp))
                    IconButton(onClick = { seekToMs(posMs + 10_000) }) { Icon(Icons.Filled.Forward10, L.forward, tint = Fg, modifier = Modifier.size(28.dp)) }
                }
                Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                    if (playing) Waveform(Modifier.width(40.dp).height(22.dp), progress = 1f, animated = true)
                    else Icon(Icons.Filled.GraphicEq, null, tint = Muted)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
    }

    val ei = editIdx
    if (ei != null && ei in words.indices) {
        val para = paras.firstOrNull { ei in it.second }?.second ?: listOf(ei)
        CorrectionDialog(words, ei, para,
            onDismiss = { editIdx = null },
            onSave = { first, last, newCore, alsoSimilar ->
                val updated = if (first == last) {
                    val targets = listOf(first) + alsoSimilar
                    item.copy(words = Correction.apply(item.words, targets.map { cleanToOrig[it] }, newCore))
                } else {
                    item.copy(words = Correction.mergeRuns(item.words, cleanToOrig, listOf(first) + alsoSimilar, last - first + 1, newCore))
                }
                onUpdate(updated)
                AvaPrefs.addToDictionary(ctx, newCore)
                Toast.makeText(ctx, "${if (first == last) L.corrected else L.merged}: ${1 + alsoSimilar.size}", Toast.LENGTH_SHORT).show()
                editIdx = null
            })
    }
}

/**
 * Edit one word, or join it with its neighbours when the model split one word in pieces ("دو سه" → "دوست").
 * The neighbours inside the same paragraph show as chips; tapping one adds it to the selection.
 * Optionally fixes every similar word (or the same split pieces) in the rest of the transcript too.
 */
@Composable
fun CorrectionDialog(words: List<Word>, index: Int, para: List<Int>, onDismiss: () -> Unit, onSave: (Int, Int, String, List<Int>) -> Unit) {
    var first by remember(index) { mutableIntStateOf(index) }
    var last by remember(index) { mutableIntStateOf(index) }
    val selText = remember(first, last) { (first..last).joinToString("") { Correction.split(words[it].text).second } }
    val original = remember(first, last) { (first..last).joinToString(" ") { Correction.split(words[it].text).second } }
    var text by remember(index) { mutableStateOf(Correction.split(words[index].text).second) }
    LaunchedEffect(first, last) { if (first != last) text = selText }
    val similar = remember(first, last, words) {
        if (first == last) Correction.findSimilar(words, first) else Correction.findSimilarRuns(words, first, last)
    }
    var applyAll by remember(index) { mutableStateOf(true) }
    val n = last - first + 1
    val preview = remember(similar) {
        similar.map { s -> (s until s + n).joinToString(" ") { Correction.split(words[it].text).second } }.distinct().take(6).joinToString("، ")
    }
    val canSave = text.isNotBlank() && (first != last || text.trim() != original)
    val prev = first - 1; val next = last + 1
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text(L.editWord, color = Fg, modifier = Modifier.fillMaxWidth()) },
        text = {
            Column {
                // Word chips in reading order (right to left): previous word, selection, next word.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (prev in para) WordChip("+ " + Correction.split(words[prev].text).second, false) { first = prev }
                        WordChip(original, true) { if (first != last) { first = index; last = index; text = Correction.split(words[index].text).second } }
                        if (next in para) WordChip(Correction.split(words[next].text).second + " +", false) { last = next }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(L.mergeHint, color = Muted, fontSize = 11.sp, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(L.editHint) },
                    textStyle = TextStyle(fontSize = 18.sp, textDirection = TextDirection.Content, color = Fg),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Blue, unfocusedBorderColor = Border,
                        focusedTextColor = Fg, unfocusedTextColor = Fg, focusedLabelColor = Blue, unfocusedLabelColor = Muted))
                Spacer(Modifier.height(12.dp))
                if (similar.isEmpty()) Text(L.noSimilar, color = Muted, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
                else {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { applyAll = !applyAll },
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(applyAll, { applyAll = it }, colors = CheckboxDefaults.colors(checkedColor = Blue))
                        Column(Modifier.weight(1f), horizontalAlignment = ColStart) {
                            Text(L.applySimilar, color = Fg, fontSize = 14.sp)
                            Text("${similar.size} ${L.similarFound}", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Text(preview, color = Cyan, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(first, last, text.trim(), if (applyAll) similar else emptyList()) }, enabled = canSave) { Text(L.save) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.cancel, color = Muted) } }
    )
}

@Composable
fun WordChip(label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50))
        .background(if (on) Blue.copy(alpha = .25f) else Color.Transparent)
        .border(1.dp, if (on) Blue else Border, RoundedCornerShape(50))
        .clickable { onClick() }.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(label, color = if (on) Fg else Muted, fontSize = 14.sp, maxLines = 1, textAlign = TextAlign.Center)
    }
}

/**
 * Player track for the transcribing screen. It is drawn in the same coordinates as the Material slider's
 * track (the slider lays the track slot out exactly as wide as the space between the thumb centres), so
 * [limitFrac] and the thumb line up: audio up to the limit is bright, the not-yet-transcribed rest is dim
 * with a small stop bar at the exact point where transcription has reached.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipTrack(st: SliderState, limitFrac: Float, enabled: Boolean, pal: Palette) {
    val frac = st.value.coerceIn(0f, 1f)
    val lim = limitFrac.coerceIn(0f, 1f)
    Canvas(Modifier.fillMaxWidth().height(24.dp)) {
        val cy = size.height / 2
        val w = size.width
        val h = 4.dp.toPx()
        fun line(from: Float, to: Float, color: Color) {
            if (to <= from) return
            drawLine(color, Offset(w * from, cy), Offset(w * to, cy), strokeWidth = h, cap = StrokeCap.Round)
        }
        if (!enabled) { line(0f, 1f, pal.track.copy(alpha = .6f)); return@Canvas }
        // Transcribed part in the normal track color; the played part in the accent color.
        line(0f, lim, pal.track)
        line(0f, minOf(frac, lim), pal.blue)
        // Everything past the transcribed edge is clearly muted and cannot be dragged into.
        if (lim < 1f) {
            line(lim, 1f, pal.track.copy(alpha = .35f))
            // Stop bar at the exact point where transcription has reached.
            val x = w * lim
            drawLine(pal.muted, Offset(x, cy - 7.dp.toPx()), Offset(x, cy + 7.dp.toPx()), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}
/** Live words grouped into paragraphs: a new paragraph starts at a break marker, after a 1.5 s pause or every 30 s. */
fun liveParas(words: List<Word>): List<Pair<Double, List<Int>>> {
    val out = mutableListOf<Pair<Double, List<Int>>>()
    var cur = mutableListOf<Int>(); var startT = 0.0; var lastEnd = 0.0
    words.forEachIndexed { i, w ->
        if (w.text.contains("\n")) {
            if (cur.isNotEmpty()) { out += startT to cur; cur = mutableListOf() }
        } else {
            if (cur.isEmpty()) startT = w.start
            else if (w.start - lastEnd > 1.5 || w.end - startT >= 30) { out += startT to cur; cur = mutableListOf(); startT = w.start }
            cur += i; lastEnd = w.end
        }
    }
    if (cur.isNotEmpty()) out += startT to cur
    return out
}
/** Transcript paragraph: the current word is highlighted solid; search matches keep their own colors. */
fun paraAnnotated(words: List<Word>, idxs: List<Int>, currentWord: Int, matchSet: Set<Int>, currentMatchWord: Int, pal: Palette): AnnotatedString =
    buildAnnotatedString {
        pushStyle(ParagraphStyle(textAlign = TextAlign.Right, textDirection = TextDirection.Rtl))
        idxs.forEachIndexed { n, idx ->
            if (n > 0) append(" ")
            val w = words[idx].text
            val style = when {
                idx == currentWord -> SpanStyle(color = pal.onAccent, background = pal.blue, fontWeight = FontWeight.Bold)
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
    Row(Modifier.fillMaxWidth().background(AvaPrefs.pal.nav).border(1.dp, Border.copy(alpha = .6f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        listOf(Screen.Home to (Icons.Filled.Home to L.home),
            Screen.History to (Icons.Filled.History to L.history), Screen.Settings to (Icons.Filled.Settings to L.settings)).forEach { (s, pair) ->
            val active = screen == s
            Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).clickable { go(s) }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.clip(RoundedCornerShape(50))
                    .background(if (active) Brush.horizontalGradient(listOf(Blue.copy(alpha = .30f), Cyan.copy(alpha = .22f))) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)))
                    .padding(horizontal = 18.dp, vertical = 4.dp)) {
                    Icon(pair.first, null, tint = if (active) Cyan else Muted)
                }
                Text(pair.second, color = if (active) Fg else Muted, fontSize = 12.sp, textAlign = TextAlign.Center,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}
