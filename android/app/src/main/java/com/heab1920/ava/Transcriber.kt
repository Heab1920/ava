package com.heab1920.ava
import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.*
import androidx.compose.runtime.*
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import org.json.*
import java.io.File

/** Transcription history, shared by the screens and the background service. Saved atomically (temp file + rename). */
object HistoryStore {
    val items = mutableStateListOf<HistoryItem>()
    private var loaded = false
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun load(ctx: Context) {
        if (loaded) return; loaded = true
        items.clear(); items.addAll(read(ctx.applicationContext))
    }
    private fun read(ctx: Context): List<HistoryItem> {
        val f = File(ctx.filesDir, "history.json"); if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText()); val out = mutableListOf<HistoryItem>()
            for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); val wa = o.getJSONArray("words"); val ws = mutableListOf<Word>()
                for (j in 0 until wa.length()) { val w = wa.getJSONObject(j); ws += Word(w.getString("t"), w.getDouble("s"), w.getDouble("e")) }
                out += HistoryItem(o.getLong("id"), o.getString("name"), o.optString("uri"), o.optString("lang", "fa"), o.optDouble("dur"), o.optLong("date"), ws) }
            out
        } catch (e: Exception) { emptyList() }
    }
    fun persist(ctx: Context) {
        val app = ctx.applicationContext; val snap = items.toList()
        scope.launch(io) {
            val arr = JSONArray()
            for (it in snap) { val o = JSONObject(); o.put("id", it.id); o.put("name", it.name); o.put("uri", it.uri)
                o.put("lang", it.lang); o.put("dur", it.durationSec); o.put("date", it.date)
                val wa = JSONArray(); for (w in it.words) wa.put(JSONObject().put("t", w.text).put("s", w.start).put("e", w.end))
                o.put("words", wa); arr.put(o) }
            val tmp = File(app.filesDir, "history.json.tmp"); tmp.writeText(arr.toString())
            tmp.renameTo(File(app.filesDir, "history.json"))
        }
    }
    fun add(ctx: Context, item: HistoryItem) { items.add(0, item); persist(ctx) }
    fun update(ctx: Context, item: HistoryItem) { val i = items.indexOfFirst { it.id == item.id }; if (i >= 0) { items[i] = item; persist(ctx) } }
    fun delete(ctx: Context, ids: Set<Long>) { items.removeAll { it.id in ids }; persist(ctx) }
}

data class Pending(val uri: Uri, val name: String)

/**
 * The transcription queue. Files run one after another in [TranscribeService], which keeps going when the app is
 * closed. Screens read this state; it lives in the process, not in a screen.
 */
object Transcriber {
    val queue = mutableStateListOf<Pending>()
    var current by mutableStateOf<Pending?>(null)
    val liveWords = mutableStateListOf<Word>()
    var progress by mutableFloatStateOf(0f)
    var startedAt by mutableLongStateOf(0L)
    /** Seconds of the current file the engine has already decoded into text (playback may not go past this). */
    var readySec by mutableDoubleStateOf(0.0)
    /** Length of the current file in seconds, 0 until known. */
    var totalSec by mutableDoubleStateOf(0.0)
    /** Set when a file finishes, so the screen can open it. Cleared by the screen. */
    var finished by mutableStateOf<HistoryItem?>(null)
    var lastError by mutableStateOf<String?>(null)
    var lastCancelled by mutableStateOf(false)
    @Volatile var token: CancelToken? = null
    val busy: Boolean get() = current != null || queue.isNotEmpty()

    fun enqueue(ctx: Context, uri: Uri) {
        queue += Pending(uri, fileName(ctx, uri))
        val i = Intent(ctx, TranscribeService::class.java)
        ContextCompat.startForegroundService(ctx, i)
    }
    fun cancelCurrent() { token?.cancel() }
    fun cancelAll() { queue.clear(); token?.cancel() }
}

class TranscribeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var worker: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var lastNotify = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AvaPrefs.load(this); HistoryStore.load(this)
        createChannel(this)
        startInForeground(progressNotification(null, 0f))
        if (intent?.action == ACTION_CANCEL) { Transcriber.cancelAll() }
        if (worker?.isActive != true) worker = scope.launch { runQueue() }
        return START_NOT_STICKY
    }

    private fun startInForeground(n: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTIF_PROGRESS, n, type)
    }

    private suspend fun runQueue() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ava:transcribe").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        try {
            while (Transcriber.queue.isNotEmpty()) {
                val job = Transcriber.queue.removeAt(0)
                runOne(job)
            }
        } finally {
            wake?.let { if (it.isHeld) it.release() }; wake = null
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private suspend fun runOne(job: Pending) {
        val token = CancelToken()
        Transcriber.token = token
        Transcriber.current = job
        Transcriber.liveWords.clear(); Transcriber.progress = 0f; Transcriber.startedAt = System.currentTimeMillis()
        Transcriber.readySec = 0.0; Transcriber.totalSec = 0.0
        Transcriber.lastCancelled = false
        notifyProgress(job, 0f, force = true)
        val q = AvaPrefs.quality
        val bias = if (q.useDictionary) AvaPrefs.dictionary.take(120).joinToString(" ") else ""
        val app = applicationContext
        try {
            val words = withContext(Dispatchers.IO) {
                val dur = Engine.duration(app, job.uri)
                scope.launch { Transcriber.totalSec = dur }
                val ws = Engine.transcribe(app, job.uri, "fa", bias, q.beam, token,
                    onWords = { ws -> scope.launch {
                        Transcriber.liveWords.addAll(ws)
                        // The transcribed part ends exactly where the last emitted word ends, so the player's
                        // limit lines up with the text the user can actually see.
                        val end = ws.filter { !it.text.contains("\n") }.maxOfOrNull { it.end } ?: 0.0
                        if (end > Transcriber.readySec) Transcriber.readySec = end
                    } },
                    onProgress = { p -> scope.launch { Transcriber.progress = p; notifyProgress(job, p) } })
                dur to ws
            }
            Transcriber.readySec = words.first
            val item = HistoryItem(System.currentTimeMillis(), job.name, job.uri.toString(), "fa", words.first, System.currentTimeMillis(), words.second)
            HistoryStore.add(app, item)
            Transcriber.finished = item
            notifyDone(job.name, true)
        } catch (e: InterruptedException) {
            Transcriber.lastCancelled = true
        } catch (e: Throwable) {
            Transcriber.lastError = e.message ?: e.javaClass.simpleName
            notifyDone(job.name, false)
        } finally {
            Transcriber.current = null; Transcriber.token = null
        }
    }

    private fun notifyProgress(job: Pending, p: Float, force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastNotify < 1000) return
        lastNotify = now
        if (canNotify(this)) NotificationManagerCompat.from(this).notify(NOTIF_PROGRESS, progressNotification(job, p))
    }

    private fun progressNotification(job: Pending?, p: Float): Notification {
        val cancel = PendingIntent.getService(this, 1, Intent(this, TranscribeService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val more = Transcriber.queue.size
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ava)
            .setContentTitle(job?.name ?: L.transcribing)
            .setContentText("${L.transcribing} • ${(p * 100).toInt()}%" + if (more > 0) " • +$more ${L.queued}" else "")
            .setProgress(100, (p * 100).toInt(), job == null || p <= 0f)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setContentIntent(openApp(this))
            .addAction(0, L.cancel, cancel)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun notifyDone(name: String, ok: Boolean) {
        if (!canNotify(this)) return
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ava)
            .setContentTitle(if (ok) L.doneNotif else L.failedNotif)
            .setContentText(name)
            .setAutoCancel(true)
            .setContentIntent(openApp(this))
            .build()
        NotificationManagerCompat.from(this).notify(NOTIF_DONE + (name.hashCode() and 0xffff), n)
    }

    override fun onDestroy() { scope.cancel(); wake?.let { if (it.isHeld) it.release() }; super.onDestroy() }

    companion object {
        const val CHANNEL = "transcribe"
        const val ACTION_CANCEL = "com.heab1920.ava.CANCEL"
        const val NOTIF_PROGRESS = 41
        const val NOTIF_DONE = 1000
        fun createChannel(ctx: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(NotificationChannel(CHANNEL, L.notifChannel, NotificationManager.IMPORTANCE_LOW))
            }
        }
        fun canNotify(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
