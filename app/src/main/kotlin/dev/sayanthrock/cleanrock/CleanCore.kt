package dev.sayanthrock.cleanrock

import android.app.AlarmManager
import android.app.Application
import android.app.AppOpsManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.StorageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import androidx.core.app.NotificationCompat
import java.io.File
import java.security.MessageDigest
import java.util.Calendar
import java.util.UUID

class CleanApp : Application()

object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("cleanrock", Context.MODE_PRIVATE)
    fun theme(c: Context) = p(c).getString("theme", "system") ?: "system"
    fun setTheme(c: Context, v: String) = p(c).edit().putString("theme", v).apply()
    fun auto(c: Context) = p(c).getBoolean("auto", false)
    fun setAuto(c: Context, v: Boolean) = p(c).edit().putBoolean("auto", v).apply()
    fun intervalDays(c: Context) = p(c).getInt("days", 1)
    fun setIntervalDays(c: Context, v: Int) = p(c).edit().putInt("days", v).apply()
    fun rootTrim(c: Context) = p(c).getBoolean("rootTrim", false)
    fun setRootTrim(c: Context, v: Boolean) = p(c).edit().putBoolean("rootTrim", v).apply()
    fun lastClean(c: Context) = p(c).getLong("last", 0L)
    fun setLastClean(c: Context, v: Long) = p(c).edit().putLong("last", v).apply()
    fun totalCleaned(c: Context) = p(c).getLong("total", 0L)
    fun addCleaned(c: Context, v: Long) = p(c).edit().putLong("total", totalCleaned(c) + v).apply()
}

fun fmt(b: Long): String {
    if (b < 0) return "Unknown"
    val u = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = b.toDouble(); var i = 0
    while (v >= 1024 && i < u.lastIndex) { v /= 1024; i++ }
    return if (i == 0) "$b B" else String.format("%.1f %s", v, u[i])
}

data class StorageInfo(val total: Long, val free: Long) {
    val used get() = (total - free).coerceAtLeast(0)
    val usedPct get() = if (total > 0) (used * 100 / total).toInt() else 0
}

fun storageInfo(): StorageInfo {
    val s = StatFs(Environment.getDataDirectory().path)
    return StorageInfo(s.totalBytes, s.availableBytes)
}

fun dirSize(f: File?): Long {
    if (f == null || !f.exists()) return 0
    if (f.isFile) return f.length()
    var t = 0L
    f.walkTopDown().maxDepth(12).forEach { if (it.isFile) t += it.length() }
    return t
}

fun deleteContents(f: File?): Long {
    if (f == null || !f.exists()) return 0
    var freed = 0L
    f.walkBottomUp().forEach {
        if (it != f) { val len = if (it.isFile) it.length() else 0; if (it.delete()) freed += len }
    }
    return freed
}

fun ownCacheSize(c: Context): Long = dirSize(c.cacheDir) + dirSize(c.externalCacheDir) + dirSize(c.codeCacheDir)

fun cleanOwnCache(c: Context): Long =
    deleteContents(c.cacheDir) + deleteContents(c.externalCacheDir) + deleteContents(c.codeCacheDir)

fun hasUsageAccess(c: Context): Boolean = runCatching {
    val ops = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    val mode = if (Build.VERSION.SDK_INT >= 29)
        ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
    else @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
    mode == AppOpsManager.MODE_ALLOWED
}.getOrDefault(false)

data class AppCache(val label: String, val pkg: String, val cache: Long, val data: Long, val appSize: Long)

fun appCaches(c: Context): List<AppCache> {
    val ssm = c.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
    val pm = c.packageManager
    val out = ArrayList<AppCache>()
    for (ai in pm.getInstalledApplications(0)) {
        try {
            val st = ssm.queryStatsForUid(StorageManager.UUID_DEFAULT, ai.uid)
            if (st.cacheBytes > 0) out += AppCache(
                pm.getApplicationLabel(ai).toString(), ai.packageName,
                st.cacheBytes, st.dataBytes, st.appBytes
            )
        } catch (_: Exception) { }
    }
    return out.sortedByDescending { it.cache }
}

enum class JunkKind { APK, TEMP, THUMBNAIL, LARGE, DUPLICATE }
data class Junk(val file: File, val kind: JunkKind) { val size get() = file.length() }

data class ScanResult(val junk: List<Junk>, val scanned: Int, val duplicates: List<Junk>)

fun scanJunk(): ScanResult {
    val root = Environment.getExternalStorageDirectory()
    val junk = ArrayList<Junk>()
    val bySize = HashMap<Long, MutableList<File>>()
    var scanned = 0
    val skip = setOf("Android")
    root.walkTopDown().maxDepth(6).onEnter { it.name !in skip || it == root }.forEach { f ->
        if (!f.isFile) return@forEach
        scanned++
        if (scanned > 60000) return@forEach
        val name = f.name.lowercase()
        val path = f.absolutePath.lowercase()
        val kind = when {
            name.endsWith(".apk") -> JunkKind.APK
            path.contains("/.thumbnails/") -> JunkKind.THUMBNAIL
            name.endsWith(".tmp") || name.endsWith(".temp") || name.endsWith(".log") ||
                name.endsWith(".bak") || name.startsWith(".trashed") -> JunkKind.TEMP
            f.length() >= 50L * 1024 * 1024 -> JunkKind.LARGE
            else -> null
        }
        if (kind != null && junk.size < 500) junk += Junk(f, kind)
        if (f.length() >= 1024 * 1024) bySize.getOrPut(f.length()) { ArrayList() } += f
    }
    val dups = ArrayList<Junk>()
    for ((_, files) in bySize) {
        if (files.size < 2) continue
        val byHash = files.groupBy { quickHash(it) }
        for ((h, group) in byHash) {
            if (h.isEmpty() || group.size < 2) continue
            group.drop(1).forEach { if (dups.size < 300) dups += Junk(it, JunkKind.DUPLICATE) }
        }
    }
    return ScanResult(junk.sortedByDescending { it.size }, scanned, dups.sortedByDescending { it.size })
}

private fun quickHash(f: File): String = try {
    val md = MessageDigest.getInstance("SHA-256")
    f.inputStream().use { ins ->
        val buf = ByteArray(65536)
        val n = ins.read(buf)
        if (n > 0) md.update(buf, 0, n)
    }
    md.update(f.length().toString().toByteArray())
    md.digest().joinToString("") { "%02x".format(it) }
} catch (_: Exception) { "" }

/** Safe auto-clean set: temp/log/thumbnail files only. Never APK/large/duplicate. */
fun cleanSafeJunk(): Long {
    if (!Environment.isExternalStorageManager()) return 0
    var freed = 0L
    scanJunk().junk.filter { it.kind == JunkKind.TEMP || it.kind == JunkKind.THUMBNAIL }
        .forEach { val len = it.size; if (it.file.delete()) freed += len }
    return freed
}

fun runRoot(cmd: String): Pair<Boolean, String> = try {
    val p = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
    val out = p.inputStream.bufferedReader().readText()
    val err = p.errorStream.bufferedReader().readText()
    val code = p.waitFor()
    (code == 0) to (out + err).trim()
} catch (e: Exception) { false to (e.message ?: "su not available") }

fun isRooted(): Boolean = runRoot("id").let { it.first && it.second.contains("uid=0") }

fun rootTrimCaches(): Pair<Boolean, String> = runRoot("pm trim-caches 999999999999")

fun isInstalled(c: Context, pkg: String): Boolean = try {
    c.packageManager.getPackageInfo(pkg, 0); true
} catch (_: Exception) { false }

object AutoClean {
    fun schedule(c: Context) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(c)
        if (!Prefs.auto(c)) { am.cancel(pi); return }
        val cal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, Prefs.intervalDays(c))
            set(Calendar.HOUR_OF_DAY, 3); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }
        try {
            if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms())
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
        }
    }
    private fun pending(c: Context): PendingIntent = PendingIntent.getBroadcast(
        c, 42, Intent(c, AutoCleanReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

class AutoCleanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val pending = goAsync()
        Thread {
            var freed = cleanOwnCache(context) + cleanSafeJunk()
            if (Prefs.rootTrim(context)) rootTrimCaches()
            Prefs.setLastClean(context, System.currentTimeMillis())
            Prefs.addCleaned(context, freed)
            notify(context, freed)
            AutoClean.schedule(context)
            pending.finish()
        }.start()
    }
    private fun notify(c: Context, freed: Long) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("clean", "Auto clean", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(7, NotificationCompat.Builder(c, "clean")
            .setSmallIcon(android.R.drawable.ic_menu_delete)
            .setContentTitle("Clean Rock auto clean done")
            .setContentText("Freed ${fmt(freed)}")
            .setContentIntent(open).setAutoCancel(true).build())
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) { AutoClean.schedule(context) }
}
