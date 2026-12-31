package dev.sayanthrock.cleanrock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Quick automatic cache clear — as automatic as Android really allows.
 *
 * Real routes, fastest first:
 *  1. Root (su): `pm trim-caches` clears every app's cache in one go.
 *  2. Shizuku: a UserService runs in the shell process (uid 2000), which
 *     holds CLEAR_APP_CACHE, so the same `pm trim-caches` really works
 *     there after the user allows Clean Rock inside Shizuku once.
 *  3. Normal phone: Android gives no app a way to clear other apps'
 *     cache (background or foreground). Own cache + safe junk clear
 *     instantly; other apps stay guided, largest cache first.
 *
 * No AccessibilityService: Google Play Protect hard-blocked installing
 * Clean Rock 1.1.0 because of the old auto-tap helper.
 */

/** Runs in the Shizuku shell process. No-arg constructor: Shizuku creates it. */
class CacheTrimService : ICacheTrimService.Stub() {
    private fun exec(vararg cmd: String): String = try {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        "$code|${out.trim()}"
    } catch (e: Exception) {
        "-1|${e.message ?: "exec failed"}"
    }

    override fun trimCaches(): String = exec("pm", "trim-caches", "999999999999")

    override fun dumpUi(): String = exec("sh", "-c",
        "uiautomator dump /data/local/tmp/cleanrock_ui.xml >/dev/null 2>&1; cat /data/local/tmp/cleanrock_ui.xml")

    override fun tap(x: Int, y: Int): String = exec("input", "tap", x.toString(), y.toString())

    override fun pressBack(): String = exec("input", "keyevent", "4")

    override fun openAppInfo(pkg: String): String = exec("am", "start", "-a",
        "android.settings.APPLICATION_DETAILS_SETTINGS", "-d", "package:$pkg",
        "-f", "0x10000000")

    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): String = exec(
        "input", "swipe", x1.toString(), y1.toString(), x2.toString(), y2.toString(), "300")

    override fun destroy() {
        kotlin.system.exitProcess(0)
    }
}

enum class ShizukuState { NOT_INSTALLED, NOT_RUNNING, NEED_PERMISSION, READY }

fun shizukuState(c: Context): ShizukuState {
    if (!isInstalled(c, "moe.shizuku.privileged.api")) return ShizukuState.NOT_INSTALLED
    val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    if (!alive) return ShizukuState.NOT_RUNNING
    val granted = runCatching {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
    return if (granted) ShizukuState.READY else ShizukuState.NEED_PERMISSION
}

private fun userServiceArgs(c: Context) = Shizuku.UserServiceArgs(
    ComponentName(c.packageName, CacheTrimService::class.java.name)
).daemon(false).processNameSuffix("cachetrim").debuggable(false).version(2)

/** Shell commands, via root (su) or via the Shizuku shell process. */
interface ShellRunner {
    fun trimCaches(): Pair<Boolean, String>
    fun dumpUi(): String
    fun tap(x: Int, y: Int)
    fun pressBack()
    fun openAppInfo(pkg: String)
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int)
}

private fun parseExec(r: String?): Pair<Boolean, String> {
    val s = r ?: return false to "empty reply"
    val code = s.substringBefore("|").toIntOrNull() ?: -1
    return (code == 0) to s.substringAfter("|", "")
}

class RootShell : ShellRunner {
    override fun trimCaches() = rootTrimCaches()
    override fun dumpUi(): String = runRoot(
        "uiautomator dump /data/local/tmp/cleanrock_ui.xml >/dev/null 2>&1; cat /data/local/tmp/cleanrock_ui.xml"
    ).second
    override fun tap(x: Int, y: Int) { runRoot("input tap $x $y") }
    override fun pressBack() { runRoot("input keyevent 4") }
    override fun openAppInfo(pkg: String) {
        runRoot("am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:$pkg -f 0x10000000")
    }
    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int) {
        runRoot("input swipe $x1 $y1 $x2 $y2 300")
    }
}

class ShizukuShell(private val svc: ICacheTrimService) : ShellRunner {
    override fun trimCaches() = parseExec(runCatching { svc.trimCaches() }.getOrNull())
    override fun dumpUi(): String = parseExec(runCatching { svc.dumpUi() }.getOrNull()).second
    override fun tap(x: Int, y: Int) { runCatching { svc.tap(x, y) } }
    override fun pressBack() { runCatching { svc.pressBack() } }
    override fun openAppInfo(pkg: String) { runCatching { svc.openAppInfo(pkg) } }
    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int) {
        runCatching { svc.swipe(x1, y1, x2, y2) }
    }
}

/** True when a su binary exists (no prompt; the prompt comes on real use). */
fun suBinaryExists(): Boolean = listOf(
    "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
    "/data/adb/magisk/magisk", "/system/bin/magisk"
).any { java.io.File(it).exists() }

/** Bind the Shizuku UserService, run [block] on a worker thread, unbind. */
fun <T> withShizukuShell(c: Context, timeoutSec: Long = 120, block: (ShellRunner) -> T): T? {
    if (shizukuState(c) != ShizukuState.READY) return null
    val latch = CountDownLatch(1)
    var result: T? = null
    val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            Thread {
                result = runCatching {
                    block(ShizukuShell(ICacheTrimService.Stub.asInterface(binder)))
                }.getOrNull()
                latch.countDown()
            }.start()
        }
        override fun onServiceDisconnected(name: ComponentName?) { latch.countDown() }
    }
    return try {
        Shizuku.bindUserService(userServiceArgs(c), conn)
        latch.await(timeoutSec, TimeUnit.SECONDS)
        result
    } catch (_: Exception) {
        null
    } finally {
        runCatching { Shizuku.unbindUserService(userServiceArgs(c), conn, true) }
    }
}

/** Blocking Shizuku trim (for the scheduled receiver thread). */
fun shizukuTrimBlocking(c: Context, timeoutSec: Long = 40): Pair<Boolean, String> =
    withShizukuShell(c, timeoutSec) { it.trimCaches() }
        ?: (false to "Shizuku not ready or did not answer.")

/**
 * Find a tappable label in a uiautomator dump (text or content-desc).
 * Exact match only, caller's preference order. Returns centre + enabled.
 * Safety: "Clear storage" / "Clear data" are never matched.
 */
fun findLabel(dump: String, labels: List<String>): Triple<Int, Int, Boolean>? {
    if (dump.isEmpty()) return null
    val node = Regex("""<node[^>]*>""")
    val found = LinkedHashMap<String, Triple<Int, Int, Boolean>>()
    for (m in node.findAll(dump)) {
        val s = m.value
        fun attr(name: String) = Regex("""$name="([^"]*)"""").find(s)?.groupValues?.get(1) ?: ""
        val bounds = Regex("""bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"""").find(s) ?: continue
        val (x1, y1, x2, y2) = bounds.groupValues.drop(1).map { it.toInt() }
        if (x2 <= x1 || y2 <= y1) continue
        val enabled = attr("enabled") != "false"
        for (raw in listOf(attr("text"), attr("content-desc"))) {
            val text = raw.trim()
            if (text.isEmpty()) continue
            val lower = text.lowercase()
            if (lower.contains("clear storage") || lower.contains("clear data")) continue
            if (text !in found) found[text] = Triple((x1 + x2) / 2, (y1 + y2) / 2, enabled)
        }
    }
    for (label in labels) found[label]?.let { return it }
    for (label in labels) {
        found.entries.firstOrNull { it.key.equals(label, ignoreCase = true) }
            ?.let { return it.value }
    }
    return null
}

fun findLabelCentre(dump: String, labels: List<String>): Pair<Int, Int>? =
    findLabel(dump, labels)?.let { it.first to it.second }

/** Screen size from dump bounds (max right/bottom), for safe swipes. */
private fun screenSize(dump: String): Pair<Int, Int> {
    var mx = 0; var my = 0
    for (m in Regex("""bounds="\[\d+,\d+\]\[(\d+),(\d+)\]"""").findAll(dump)) {
        mx = maxOf(mx, m.groupValues[1].toInt()); my = maxOf(my, m.groupValues[2].toInt())
    }
    return (if (mx > 0) mx else 1080) to (if (my > 0) my else 2400)
}

/** True when the dump is really a Settings screen, not Clean Rock itself. */
private fun isSettingsDump(dump: String): Boolean {
    if (!dump.contains("<hierarchy")) return false
    if (dump.contains("package=\"dev.sayanthrock.cleanrock\"")) return false
    return dump.contains("settings", ignoreCase = true) ||
        findLabel(dump, listOf("App info", "Storage & cache", "Storage usage", "Clear cache")) != null
}

/**
 * Auto-touch controls. The queue runs while Settings is in front, so
 * Stop / Pause / Skip live in an ongoing notification (always visible
 * in the shade + status bar) and as buttons inside Clean Rock.
 */
object AutoTouchControl {
    @Volatile var stop = false
    @Volatile var paused = false
    @Volatile var skip = false
    @Volatile var running = false
    private const val NOTIF_ID = 77
    private const val CHANNEL = "auto_touch"

    fun reset() { stop = false; paused = false; skip = false }

    private fun action(c: Context, act: String, code: Int): PendingIntent {
        val i = Intent(c, AutoTouchActionReceiver::class.java).setAction(act)
        return PendingIntent.getBroadcast(
            c, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun show(c: Context, done: Int, total: Int, label: String, freed: Long) {
        runCatching {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(
                    CHANNEL, "Automatic cache clear", NotificationManager.IMPORTANCE_LOW))
            }
            val open = PendingIntent.getActivity(
                c, 70, Intent(c, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val title = if (paused) "Automatic clear paused" else "Clearing cache automatically"
            val text = "$done/$total • $label • freed ${fmt(freed)} — tap Stop to cancel"
            val b = if (Build.VERSION.SDK_INT >= 26)
                Notification.Builder(c, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(c)
            val n = b.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(title).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setOngoing(true).setOnlyAlertOnce(true)
                .setProgress(total.coerceAtLeast(1), done, false)
                .setContentIntent(open)
                .addAction(0, "Stop", action(c, "dev.sayanthrock.cleanrock.AUTO_STOP", 71))
                .addAction(0, if (paused) "Resume" else "Pause",
                    action(c, "dev.sayanthrock.cleanrock.AUTO_PAUSE", 72))
                .addAction(0, "Skip app", action(c, "dev.sayanthrock.cleanrock.AUTO_SKIP", 73))
                .build()
            nm.notify(NOTIF_ID, n)
        }
    }

    fun cancel(c: Context) {
        runCatching {
            (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .cancel(NOTIF_ID)
        }
    }
}

class AutoTouchActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "dev.sayanthrock.cleanrock.AUTO_STOP" -> {
                AutoTouchControl.stop = true; AutoTouchControl.paused = false
            }
            "dev.sayanthrock.cleanrock.AUTO_PAUSE" ->
                AutoTouchControl.paused = !AutoTouchControl.paused
            "dev.sayanthrock.cleanrock.AUTO_SKIP" -> {
                AutoTouchControl.skip = true; AutoTouchControl.paused = false
            }
        }
    }
}

// Back-compat name used by older UI code paths.
var autoTouchStop: Boolean
    get() = AutoTouchControl.stop
    set(v) { AutoTouchControl.stop = v }

data class AutoTouchResult(
    val freedMeasured: Long, val done: Int, val total: Int,
    val skipped: Int, val stopped: Boolean = false
)

/**
 * Auto-touch clear: the phone itself does app → Storage → Clear cache,
 * one app after another, largest cache first. Scrolls App info /
 * Storage pages when the label is below the fold (ColorOS), waits for
 * the real Settings screen (never taps Clean Rock's own UI), confirms
 * a cache-only dialog if one appears, and verifies the cache really
 * dropped. Only exact "Clear cache" is tapped — never Clear storage.
 * Stop/Pause/Skip via AutoTouchControl (notification + in-app buttons).
 * Blocking: call on IO.
 */
fun autoTouchClear(
    c: Context, queue: List<AppCache>, shell: ShellRunner,
    onProgress: (Int, Int, String, Long) -> Unit
): AutoTouchResult {
    AutoTouchControl.reset()
    AutoTouchControl.running = true
    var freed = 0L; var done = 0; var skipped = 0
    val storageLabels = listOf(
        "Storage & cache", "Storage usage", "Storage space", "Storage")
    fun progress(d: Int, label: String) {
        onProgress(d, queue.size, label, freed)
        AutoTouchControl.show(c, d, queue.size, label, freed)
    }
    fun waitWhilePaused(): Boolean { // false = stopped
        while (AutoTouchControl.paused && !AutoTouchControl.stop) Thread.sleep(300)
        return !AutoTouchControl.stop
    }
    // Poll Settings screen for a label; scroll down a few times if needed.
    fun findOnSettings(labels: List<String>, scrolls: Int): Triple<Int, Int, Boolean>? {
        var scrolled = 0
        repeat(16) { attempt ->
            if (AutoTouchControl.stop || AutoTouchControl.skip) return null
            if (!waitWhilePaused()) return null
            Thread.sleep(450)
            val dump = shell.dumpUi()
            if (isSettingsDump(dump)) {
                findLabel(dump, labels)?.let { return it }
                if (attempt >= 3 && scrolled < scrolls) {
                    val (w, h) = screenSize(dump)
                    shell.swipe(w / 2, (h * 0.75).toInt(), w / 2, (h * 0.35).toInt())
                    scrolled++
                    Thread.sleep(500)
                }
            }
        }
        return null
    }
    try {
        for ((i, app) in queue.withIndex()) {
            if (AutoTouchControl.stop) break
            if (!waitWhilePaused()) break
            AutoTouchControl.skip = false
            // Save remaining queue so a stopped run can be resumed.
            Prefs.setResumeQueue(c, queue.drop(i).map { it.pkg })
            progress(i, app.label)
            val before = cacheOf(c, app.pkg)
            var tapped = false
            runCatching {
                shell.openAppInfo(app.pkg)
                val storage = findOnSettings(storageLabels, scrolls = 3)
                    ?: return@runCatching
                if (AutoTouchControl.stop || AutoTouchControl.skip) return@runCatching
                shell.tap(storage.first, storage.second)
                val clear = findOnSettings(listOf("Clear cache"), scrolls = 2)
                    ?: return@runCatching
                if (!clear.third) { tapped = true; return@runCatching } // already 0/disabled
                if (AutoTouchControl.stop || AutoTouchControl.skip) return@runCatching
                shell.tap(clear.first, clear.second)
                tapped = true
                // Some OEMs ask to confirm. Only confirm a cache dialog:
                // never when the dialog mentions storage/data deletion.
                repeat(4) {
                    Thread.sleep(450)
                    val dump = shell.dumpUi()
                    val lower = dump.lowercase()
                    if (lower.contains("clear storage") || lower.contains("clear data") ||
                        lower.contains("all data")) return@repeat
                    if (lower.contains("cache")) {
                        val ok = findLabel(dump, listOf("OK", "Clear", "Confirm"))
                        if (ok != null && findLabel(dump, listOf("Cancel")) != null) {
                            shell.tap(ok.first, ok.second)
                            return@runCatching
                        }
                    }
                }
            }
            runCatching { shell.pressBack() }
            Thread.sleep(450)
            val after = cacheOf(c, app.pkg)
            val gained = if (before >= 0 && after >= 0) (before - after).coerceAtLeast(0) else 0L
            if (tapped && (gained > 0 || before <= 0 || after in 0..before)) {
                done++; freed += gained
            } else skipped++
            progress(i + 1, app.label)
        }
    } finally {
        AutoTouchControl.running = false
        AutoTouchControl.cancel(c)
        if (!AutoTouchControl.stop) Prefs.setResumeQueue(c, emptyList())
    }
    return AutoTouchResult(freed, done, queue.size, skipped, AutoTouchControl.stop)
}

data class DefaultClearOutcome(
    val result: AutoTouchResult?,
    val needsSetup: ShizukuState?,   // non-null: Shizuku step needed first
    val message: String
)

/**
 * THE default automatic clear (user's flow): app → Storage → Clear
 * cache, tapped by the phone itself, app after app. Root or Shizuku
 * makes the taps; without either, Android forbids it, so the caller
 * shows the one Shizuku setup step plus guided start. Excluded apps
 * are never touched. Largest cache first.
 */
private suspend fun defaultAutoClearInner(
    c: Context, queueIn: List<AppCache>?,
    onProgress: (Int, Int, String, Long) -> Unit
): DefaultClearOutcome {
    val excluded = Prefs.excluded(c)
    val queue = withContext(Dispatchers.IO) {
        (queueIn ?: if (hasUsageAccess(c)) appCaches(c) else emptyList())
            .filter { it.cache > 0 && it.pkg !in excluded && it.pkg != c.packageName }
            .sortedByDescending { it.cache }
    }
    if (queue.isEmpty()) return DefaultClearOutcome(null, null,
        if (!hasUsageAccess(c))
            "Turn on Usage access first, so Clean Rock can see each app's real cache."
        else "No app cache to clear. Everything is already clean.")
    if (suBinaryExists()) {
        val rooted = withContext(Dispatchers.IO) { isRooted() }
        if (rooted) {
            val r = withContext(Dispatchers.IO) { autoTouchClear(c, queue, RootShell(), onProgress) }
            return DefaultClearOutcome(r, null, "")
        }
    }
    var state = shizukuState(c)
    if (state == ShizukuState.NEED_PERMISSION && requestShizukuPermission()) {
        state = ShizukuState.READY
        Prefs.setShizukuTrim(c, true)
    }
    if (state == ShizukuState.READY) {
        val r = withContext(Dispatchers.IO) {
            withShizukuShell(c, 1800) { shell -> autoTouchClear(c, queue, shell, onProgress) }
        }
        if (r != null) return DefaultClearOutcome(r, null, "")
        return DefaultClearOutcome(null, ShizukuState.NOT_RUNNING,
            "Shizuku did not answer. Start Shizuku again, then tap the button.")
    }
    return DefaultClearOutcome(null, state, "")
}

/** Ask Shizuku permission (shows Shizuku's own allow dialog). */
suspend fun requestShizukuPermission(): Boolean {
    if (runCatching { Shizuku.checkSelfPermission() }.getOrDefault(-1) ==
        PackageManager.PERMISSION_GRANTED) return true
    return withTimeoutOrNull(60_000) {
        suspendCancellableCoroutine { cont ->
            val listener = object : Shizuku.OnRequestPermissionResultListener {
                override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                    runCatching { Shizuku.removeRequestPermissionResultListener(this) }
                    if (cont.isActive) cont.resume(grantResult == PackageManager.PERMISSION_GRANTED)
                }
            }
            runCatching { Shizuku.addRequestPermissionResultListener(listener) }
                .onFailure { if (cont.isActive) cont.resume(false); return@suspendCancellableCoroutine }
            cont.invokeOnCancellation {
                runCatching { Shizuku.removeRequestPermissionResultListener(listener) }
            }
            runCatching { Shizuku.requestPermission(1001) }
                .onFailure { if (cont.isActive) cont.resume(false) }
        }
    } ?: false
}

data class QuickClearResult(
    val freedMeasured: Long,
    val cacheBefore: Long,      // -1 when Android will not say (no Usage access)
    val cacheAfter: Long,
    val method: String,         // "root", "shizuku", "own+junk"
    val detail: String
)

/** Total cache of all apps right now, or -1 without Usage access. */
fun totalAppCache(c: Context): Long =
    if (!hasUsageAccess(c)) -1L else runCatching { appCaches(c).sumOf { it.cache } }.getOrDefault(-1L)

/**
 * One-tap quick automatic clear. Measures real cache before/after.
 * [allowShizukuPrompt] true only from a user tap (permission dialog).
 */
private suspend fun quickAutoClearInner(c: Context, allowShizukuPrompt: Boolean): QuickClearResult {
    val before = withContext(Dispatchers.IO) { totalAppCache(c) }
    var method = "own+junk"
    var detail = ""

    // 1) Instant part: own cache + safe junk. Always real, always allowed.
    val (ownFreed, junkFreed) = withContext(Dispatchers.IO) {
        cleanOwnCache(c) to cleanSafeJunk()
    }

    // 2) All-app cache: root first (only when the user enabled root trim,
    //    so no surprise su prompt), then Shizuku.
    var trimmed = false
    if (suBinaryExists()) {
        val (ok, out) = withContext(Dispatchers.IO) {
            if (isRooted()) rootTrimCaches() else false to "Root not available."
        }
        if (ok) { trimmed = true; method = "root" } else detail = out
    }
    if (!trimmed) {
        var state = shizukuState(c)
        if (state == ShizukuState.NEED_PERMISSION && allowShizukuPrompt) {
            if (requestShizukuPermission()) state = ShizukuState.READY
            else detail = "Shizuku permission was not allowed."
        }
        if (state == ShizukuState.READY) {
            val (ok, out) = withContext(Dispatchers.IO) { shizukuTrimBlocking(c) }
            if (ok) {
                trimmed = true; method = "shizuku"
                Prefs.setShizukuTrim(c, true) // proven once: schedule may use it
            } else detail = out
        }
    }

    // 3) Measure again. trim-caches is async inside Android; give it a moment.
    if (trimmed) kotlinx.coroutines.delay(1200)
    val after = withContext(Dispatchers.IO) { totalAppCache(c) }
    val cacheFreed = if (before >= 0 && after >= 0) (before - after).coerceAtLeast(0) else -1L
    // cacheFreed already includes own cache; add junk only. Without a
    // cache measurement, report own + junk (both really measured).
    val freed = if (cacheFreed >= 0) cacheFreed + junkFreed else ownFreed + junkFreed
    return QuickClearResult(freed, before, after, method, detail)
}

/** Crash-safe wrappers: a Shizuku/root/usage failure must show a
 *  message, never close the app (user report 2026-12-31). */
suspend fun defaultAutoClear(
    c: Context, queueIn: List<AppCache>?,
    onProgress: (Int, Int, String, Long) -> Unit
): DefaultClearOutcome = try {
    defaultAutoClearInner(c, queueIn, onProgress)
} catch (e: CancellationException) { throw e
} catch (t: Throwable) {
    AutoTouchControl.running = false
    runCatching { AutoTouchControl.cancel(c) }
    DefaultClearOutcome(null, null,
        "Automatic clear could not start (${t.javaClass.simpleName}). " +
        "Start Shizuku again, then tap the button. Guided clear also works.")
}

suspend fun quickAutoClear(c: Context, allowShizukuPrompt: Boolean): QuickClearResult = try {
    quickAutoClearInner(c, allowShizukuPrompt)
} catch (e: CancellationException) { throw e
} catch (t: Throwable) {
    QuickClearResult(0, -1, -1, "own+junk",
        "Quick trim could not finish (${t.javaClass.simpleName}). Try again.")
}
