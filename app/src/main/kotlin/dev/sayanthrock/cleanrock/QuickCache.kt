package dev.sayanthrock.cleanrock

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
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
        val p = Runtime.getRuntime().exec(cmd)
        val out = p.inputStream.bufferedReader().readText()
        val err = p.errorStream.bufferedReader().readText()
        val code = p.waitFor()
        "$code|${(out + err).trim()}"
    } catch (e: Exception) {
        "-1|${e.message ?: "exec failed"}"
    }

    override fun trimCaches(): String = exec("pm", "trim-caches", "999999999999")

    override fun dumpUi(): String = exec("sh", "-c",
        "uiautomator dump /data/local/tmp/cleanrock_ui.xml >/dev/null 2>&1; cat /data/local/tmp/cleanrock_ui.xml")

    override fun tap(x: Int, y: Int): String = exec("input", "tap", x.toString(), y.toString())

    override fun pressBack(): String = exec("input", "keyevent", "4")

    override fun openAppInfo(pkg: String): String = exec("am", "start", "-a",
        "android.settings.APPLICATION_DETAILS_SETTINGS", "-d", "package:$pkg")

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
).daemon(false).processNameSuffix("cachetrim").debuggable(false).version(1)

/** Shell commands, via root (su) or via the Shizuku shell process. */
interface ShellRunner {
    fun trimCaches(): Pair<Boolean, String>
    fun dumpUi(): String
    fun tap(x: Int, y: Int)
    fun pressBack()
    fun openAppInfo(pkg: String)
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
        runRoot("am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:$pkg")
    }
}

class ShizukuShell(private val svc: ICacheTrimService) : ShellRunner {
    override fun trimCaches() = parseExec(runCatching { svc.trimCaches() }.getOrNull())
    override fun dumpUi(): String = parseExec(runCatching { svc.dumpUi() }.getOrNull()).second
    override fun tap(x: Int, y: Int) { runCatching { svc.tap(x, y) } }
    override fun pressBack() { runCatching { svc.pressBack() } }
    override fun openAppInfo(pkg: String) { runCatching { svc.openAppInfo(pkg) } }
}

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
 * Find a tappable label in a uiautomator dump. Exact text match only,
 * in the caller's preference order. Returns centre coordinates.
 * Safety: callers only ever pass "Storage…" / "Clear cache" labels;
 * "Clear storage" / "Clear data" are never matched (exact match, and
 * any label containing "clear storage"/"clear data" is skipped).
 */
fun findLabelCentre(dump: String, labels: List<String>): Pair<Int, Int>? {
    if (dump.isEmpty()) return null
    val node = Regex("""text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"""")
    val found = HashMap<String, Pair<Int, Int>>()
    for (m in node.findAll(dump)) {
        val text = m.groupValues[1].trim()
        val lower = text.lowercase()
        if (lower.contains("clear storage") || lower.contains("clear data")) continue
        val (x1, y1, x2, y2) = m.groupValues.drop(2).map { it.toInt() }
        if (x2 <= x1 || y2 <= y1) continue
        if (text !in found) found[text] = (x1 + x2) / 2 to (y1 + y2) / 2
    }
    for (label in labels) found[label]?.let { return it }
    // Case-insensitive exact fallback (OEM capitalisation differences).
    for (label in labels) {
        found.entries.firstOrNull { it.key.equals(label, ignoreCase = true) }
            ?.let { return it.value }
    }
    return null
}

@Volatile var autoTouchStop = false

data class AutoTouchResult(val freedMeasured: Long, val done: Int, val total: Int, val skipped: Int)

/**
 * Auto-touch clear: the screen is touched by the phone itself.
 * For each app (largest cache first): open App info, read the real
 * screen layout, tap Storage, tap Clear cache, go back. Only exact
 * "Clear cache" is ever tapped — never Clear storage/data, so logins
 * and files stay. Needs root or Shizuku; a normal phone cannot do
 * this (and the accessibility way made Play Protect block install).
 * Blocking: call on IO. [onProgress] gets (done, total, label, freed).
 */
fun autoTouchClear(
    c: Context, queue: List<AppCache>, shell: ShellRunner,
    onProgress: (Int, Int, String, Long) -> Unit
): AutoTouchResult {
    autoTouchStop = false
    var freed = 0L; var done = 0; var skipped = 0
    val storageLabels = listOf("Storage & cache", "Storage usage", "Storage")
    for ((i, app) in queue.withIndex()) {
        if (autoTouchStop) break
        onProgress(i, queue.size, app.label, freed)
        val before = cacheOf(c, app.pkg)
        var ok = false
        runCatching {
            shell.openAppInfo(app.pkg)
            // Poll the real screen until Storage appears (max ~5 s).
            var storage: Pair<Int, Int>? = null
            repeat(10) {
                if (storage == null && !autoTouchStop) {
                    Thread.sleep(500)
                    storage = findLabelCentre(shell.dumpUi(), storageLabels)
                }
            }
            val s = storage ?: return@runCatching
            shell.tap(s.first, s.second)
            var clear: Pair<Int, Int>? = null
            repeat(10) {
                if (clear == null && !autoTouchStop) {
                    Thread.sleep(500)
                    clear = findLabelCentre(shell.dumpUi(), listOf("Clear cache"))
                }
            }
            val cl = clear ?: return@runCatching
            shell.tap(cl.first, cl.second)
            Thread.sleep(700)
            ok = true
        }
        runCatching { shell.pressBack() }
        Thread.sleep(400)
        if (ok) {
            done++
            val after = cacheOf(c, app.pkg)
            if (before >= 0 && after >= 0) freed += (before - after).coerceAtLeast(0)
        } else skipped++
        onProgress(i + 1, queue.size, app.label, freed)
    }
    return AutoTouchResult(freed, done, queue.size, skipped)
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
            Shizuku.addRequestPermissionResultListener(listener)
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
suspend fun quickAutoClear(c: Context, allowShizukuPrompt: Boolean): QuickClearResult {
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
    if (Prefs.rootTrim(c)) {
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
