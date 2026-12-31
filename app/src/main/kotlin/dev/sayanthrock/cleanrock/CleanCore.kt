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
    fun shizukuTrim(c: Context) = p(c).getBoolean("shizukuTrim", false)
    fun setShizukuTrim(c: Context, v: Boolean) = p(c).edit().putBoolean("shizukuTrim", v).apply()
    fun lastClean(c: Context) = p(c).getLong("last", 0L)
    fun setLastClean(c: Context, v: Long) = p(c).edit().putLong("last", v).apply()
    fun totalCleaned(c: Context) = p(c).getLong("total", 0L)
    fun addCleaned(c: Context, v: Long) = p(c).edit().putLong("total", totalCleaned(c) + v).apply()
    fun excluded(c: Context): Set<String> =
        (p(c).getString("excludedApps", "") ?: "").split(",").filter { it.isNotBlank() }.toSet()
    fun setExcluded(c: Context, pkg: String, excluded: Boolean) {
        val s = excluded(c).toMutableSet()
        if (excluded) s.add(pkg) else s.remove(pkg)
        p(c).edit().putString("excludedApps", s.joinToString(",")).apply()
    }
    fun resumeQueue(c: Context): List<String> =
        (p(c).getString("autoResumeQueue", "") ?: "").split(",").filter { it.isNotBlank() }
    fun setResumeQueue(c: Context, pkgs: List<String>) =
        p(c).edit().putString("autoResumeQueue", pkgs.joinToString(",")).apply()
    fun autoHour(c: Context) = p(c).getInt("autoHour", 3)
    fun setAutoHour(c: Context, v: Int) = p(c).edit().putInt("autoHour", v.coerceIn(0, 23)).apply()
}

fun fmt(b: Long): String {
    if (b < 0) return "Unknown"
    val u = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = b.toDouble(); var i = 0
    while (v >= 1024 && i < u.lastIndex) { v /= 1024; i++ }
    return if (i == 0) "$b B" else String.format("%.1f %s", v, u[i])
}

/** Real percentage of part in total, 0 when total is unknown. */
fun pct(part: Long, total: Long): Int =
    if (total > 0) ((part.coerceAtLeast(0) * 100) / total).toInt().coerceIn(0, 100) else 0
fun pctText(part: Long, total: Long): String = "${pct(part, total)}%"

data class StorageInfo(val total: Long, val free: Long) {
    val used get() = (total - free).coerceAtLeast(0)
    val usedPct get() = if (total > 0) (used * 100 / total).toInt() else 0
}

fun storageInfo(): StorageInfo {
    val s = StatFs(Environment.getDataDirectory().path)
    return StorageInfo(s.totalBytes, s.availableBytes)
}

data class VolumeInfo(val label: String, val total: Long, val free: Long) {
    val used get() = (total - free).coerceAtLeast(0)
    val usedPct get() = pct(used, total)
}

/** All real storage volumes (internal + SD card when present). */
fun storageVolumes(c: Context): List<VolumeInfo> = runCatching {
    val sm = c.getSystemService(Context.STORAGE_SERVICE) as StorageManager
    sm.storageVolumes.mapNotNull { v ->
        val dir = if (Build.VERSION.SDK_INT >= 30) v.directory else null
        val path = dir?.path ?: return@mapNotNull null
        val st = StatFs(path)
        VolumeInfo(v.getDescription(c) ?: "Storage", st.totalBytes, st.availableBytes)
    }.filter { it.total > 0 }.distinctBy { it.total to it.free }
}.getOrDefault(emptyList())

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

data class AppCache(val label: String, val pkg: String, val cache: Long, val data: Long, val appSize: Long,
                    val system: Boolean = false) {
    val total get() = cache + data + appSize
}

data class TodayUsage(val pkg: String, val foregroundMs: Long, val lastUsed: Long)

/** Apps actually used today (since midnight), real foreground time. */
fun todayUsage(c: Context): Map<String, TodayUsage> = runCatching {
    val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager
    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val out = HashMap<String, TodayUsage>()
    for (u in usm.queryUsageStats(android.app.usage.UsageStatsManager.INTERVAL_DAILY,
            cal.timeInMillis, System.currentTimeMillis())) {
        if (u.totalTimeInForeground > 0 || u.lastTimeUsed >= cal.timeInMillis) {
            val prev = out[u.packageName]
            out[u.packageName] = TodayUsage(u.packageName,
                maxOf(prev?.foregroundMs ?: 0, u.totalTimeInForeground),
                maxOf(prev?.lastUsed ?: 0, u.lastTimeUsed))
        }
    }
    out
}.getOrDefault(emptyMap())

fun fmtDuration(ms: Long): String {
    val min = ms / 60000
    return when {
        min < 1 -> "<1 min"
        min < 60 -> "$min min"
        else -> "${min / 60}h ${min % 60}m"
    }
}

/** Current cache bytes for one package, or -1 when Android will not say. */
fun cacheOf(c: Context, pkg: String): Long = runCatching {
    val ssm = c.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
    val ai = c.packageManager.getApplicationInfo(pkg, 0)
    ssm.queryStatsForUid(StorageManager.UUID_DEFAULT, ai.uid).cacheBytes
}.getOrDefault(-1L)

fun appCaches(c: Context): List<AppCache> = runCatching {
    val ssm = c.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
    val pm = c.packageManager
    val out = ArrayList<AppCache>()
    val seenUids = HashSet<Int>()
    for (ai in pm.getInstalledApplications(0)) {
        // Shared-UID apps report identical stats; count each UID once.
        if (!seenUids.add(ai.uid)) continue
        try {
            val st = ssm.queryStatsForUid(StorageManager.UUID_DEFAULT, ai.uid)
            if (st.cacheBytes + st.dataBytes + st.appBytes > 0) out += AppCache(
                pm.getApplicationLabel(ai).toString(), ai.packageName,
                st.cacheBytes, st.dataBytes, st.appBytes,
                system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            )
        } catch (_: Exception) { }
    }
    out.sortedByDescending { it.cache }
}.getOrDefault(emptyList())

enum class JunkKind { APK, TEMP, THUMBNAIL, LARGE, DUPLICATE, EMPTY }
data class Junk(val file: File, val kind: JunkKind) { val size get() = file.length() }

data class CategoryStat(val name: String, val size: Long, val count: Int)
data class ScanResult(val junk: List<Junk>, val scanned: Int, val duplicates: List<Junk>,
                      val categories: List<CategoryStat> = emptyList(), val scannedBytes: Long = 0L)

private fun categoryOf(name: String): String = when {
    name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") ||
        name.endsWith(".gif") || name.endsWith(".webp") || name.endsWith(".heic") -> "Images"
    name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".mov") ||
        name.endsWith(".avi") || name.endsWith(".webm") -> "Videos"
    name.endsWith(".mp3") || name.endsWith(".m4a") || name.endsWith(".wav") ||
        name.endsWith(".flac") || name.endsWith(".ogg") -> "Audio"
    name.endsWith(".pdf") || name.endsWith(".doc") || name.endsWith(".docx") ||
        name.endsWith(".xls") || name.endsWith(".xlsx") || name.endsWith(".ppt") ||
        name.endsWith(".pptx") || name.endsWith(".txt") -> "Documents"
    name.endsWith(".zip") || name.endsWith(".rar") || name.endsWith(".7z") ||
        name.endsWith(".tar") || name.endsWith(".gz") -> "Archives"
    name.endsWith(".apk") -> "APKs"
    else -> "Other"
}

fun scanJunk(onProgress: ((Int) -> Unit)? = null): ScanResult {
    val root = Environment.getExternalStorageDirectory()
    val junk = ArrayList<Junk>()
    val bySize = HashMap<Long, MutableList<File>>()
    val catSize = HashMap<String, Long>()
    val catCount = HashMap<String, Int>()
    val dirs = ArrayList<File>()
    var scanned = 0
    var scannedBytes = 0L
    val skip = setOf("Android")
    root.walkTopDown().maxDepth(8).onEnter { it.name !in skip || it == root }.forEach { f ->
        if (f.isDirectory) { if (f != root && dirs.size < 4000) dirs += f; return@forEach }
        if (!f.isFile) return@forEach
        scanned++
        if (scanned % 2000 == 0) onProgress?.invoke(scanned)
        if (scanned > 80000) return@forEach
        val len = f.length()
        scannedBytes += len
        val name = f.name.lowercase()
        val path = f.absolutePath.lowercase()
        val cat = if (name.startsWith(".trashed")) "Recently deleted" else categoryOf(name)
        catSize[cat] = (catSize[cat] ?: 0L) + len
        catCount[cat] = (catCount[cat] ?: 0) + 1
        val kind = when {
            name.endsWith(".apk") -> JunkKind.APK
            path.contains("/.thumbnails/") -> JunkKind.THUMBNAIL
            name.endsWith(".tmp") || name.endsWith(".temp") || name.endsWith(".log") ||
                name.endsWith(".bak") || name.startsWith(".trashed") -> JunkKind.TEMP
            len >= 50L * 1024 * 1024 -> JunkKind.LARGE
            else -> null
        }
        if (kind != null && junk.size < 800) junk += Junk(f, kind)
        if (len >= 1024 * 1024) bySize.getOrPut(len) { ArrayList() } += f
    }
    // Empty folders (no file anywhere inside). Safe to remove.
    var emptyAdded = 0
    for (d in dirs) {
        if (emptyAdded >= 200) break
        val hasFile = runCatching {
            d.walkTopDown().maxDepth(4).any { it.isFile }
        }.getOrDefault(true)
        if (!hasFile && d.listFiles()?.isEmpty() == true) {
            junk += Junk(d, JunkKind.EMPTY); emptyAdded++
        }
    }
    val dups = ArrayList<Junk>()
    for ((_, files) in bySize) {
        if (files.size < 2) continue
        // Full-file hash: same size + same first bytes is NOT proof of a
        // duplicate, and deleting a different file would be data loss.
        val byHash = files.groupBy { fullHash(it) }
        for ((h, group) in byHash) {
            if (h.isEmpty() || group.size < 2) continue
            group.drop(1).forEach { if (dups.size < 300) dups += Junk(it, JunkKind.DUPLICATE) }
        }
    }
    val categories = catSize.entries.map { CategoryStat(it.key, it.value, catCount[it.key] ?: 0) }
        .sortedByDescending { it.size }
    return ScanResult(junk.sortedByDescending { it.size }, scanned,
        dups.sortedByDescending { it.size }, categories, scannedBytes)
}

private fun fullHash(f: File): String = try {
    val md = MessageDigest.getInstance("SHA-256")
    f.inputStream().use { ins ->
        val buf = ByteArray(65536)
        while (true) {
            val n = ins.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
    }
    md.digest().joinToString("") { "%02x".format(it) }
} catch (_: Exception) { "" }

/** Safe auto-clean set: temp/log/thumbnail files only. Never APK/large/duplicate.
 *  Lightweight walk on purpose: no duplicate hashing while the phone sleeps. */
fun cleanSafeJunk(): Long {
    if (!Environment.isExternalStorageManager()) return 0
    var freed = 0L
    val root = Environment.getExternalStorageDirectory()
    runCatching {
        root.walkTopDown().maxDepth(8)
            .onEnter { it.name != "Android" || it == root }
            .forEach { f ->
                if (!f.isFile) return@forEach
                val name = f.name.lowercase()
                val path = f.absolutePath.lowercase()
                val safe = path.contains("/.thumbnails/") || name.endsWith(".tmp") ||
                    name.endsWith(".temp") || name.endsWith(".log") ||
                    name.endsWith(".bak") || name.startsWith(".trashed")
                if (safe) { val len = f.length(); if (f.delete()) freed += len }
            }
    }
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
    /** Next run time in millis, for display. */
    fun nextRun(c: Context, addDays: Int = 0): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, Prefs.autoHour(c))
            set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (addDays > 0) add(Calendar.DAY_OF_YEAR, addDays)
            else if (timeInMillis <= System.currentTimeMillis()) {
                // Daily: tomorrow. Weekly: keep the weekly rhythm from today.
                add(Calendar.DAY_OF_YEAR, if (Prefs.intervalDays(c) >= 7) 7 else 1)
            }
        }
        return cal.timeInMillis
    }

    fun schedule(c: Context, addDays: Int = 0) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(c)
        if (!Prefs.auto(c)) { am.cancel(pi); return }
        // Inexact on purpose: no exact-alarm permission to ask for, and
        // Android may shift it a little to save battery. That is fine here.
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextRun(c, addDays), pi)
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
        Thread { try {
            // Scheduled automatic clear: same quick flow as the one-tap
            // button. Root/Shizuku trim every app's cache when enabled and
            // ready; freed size is measured from real cache before/after.
            val cacheBefore = totalAppCache(context)
            val ownFreed = cleanOwnCache(context)
            val junkFreed = cleanSafeJunk()
            var trimmed = false
            if (Prefs.rootTrim(context) && isRooted()) trimmed = rootTrimCaches().first
            if (!trimmed && Prefs.shizukuTrim(context) &&
                shizukuState(context) == ShizukuState.READY)
                trimmed = shizukuTrimBlocking(context).first
            if (trimmed) Thread.sleep(1200)
            val cacheAfter = totalAppCache(context)
            val cacheFreed = if (cacheBefore >= 0 && cacheAfter >= 0)
                (cacheBefore - cacheAfter).coerceAtLeast(0) else -1L
            var freed = if (cacheFreed >= 0) cacheFreed + junkFreed else ownFreed + junkFreed
            Prefs.setLastClean(context, System.currentTimeMillis())
            Prefs.addCleaned(context, freed)
            notify(context, freed)
            AutoClean.schedule(context, Prefs.intervalDays(context))
            CleanWidgetProvider.refreshAll(context)
            } catch (_: Throwable) { } finally { pending.finish() }
        }.start()
    }
    private fun notify(c: Context, freed: Long) { runCatching {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("clean", "Auto clean", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(7, NotificationCompat.Builder(c, "clean")
            .setSmallIcon(android.R.drawable.ic_menu_delete)
            .setContentTitle("Clean Rock auto clean done")
            .setContentText("Freed ${fmt(freed)}")
            .setContentIntent(open).setAutoCancel(true).build())
    } }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) { AutoClean.schedule(context) }
}

data class UnusedApp(val app: AppCache, val lastUsed: Long)

/** Apps not used for 90+ days (or never recorded), biggest first. Real uninstall candidates. */
fun unusedApps(c: Context, apps: List<AppCache>): List<UnusedApp> = runCatching {
    val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager
    val now = System.currentTimeMillis()
    val since = now - 365L * 24 * 3600 * 1000
    val last = HashMap<String, Long>()
    for (u in usm.queryUsageStats(android.app.usage.UsageStatsManager.INTERVAL_YEARLY, since, now)) {
        last[u.packageName] = maxOf(last[u.packageName] ?: 0L, u.lastTimeUsed)
    }
    val cutoff = now - 90L * 24 * 3600 * 1000
    apps.filter { !it.system && it.pkg != c.packageName }
        .map { UnusedApp(it, last[it.pkg] ?: 0L) }
        .filter { it.lastUsed < cutoff }
        .sortedByDescending { it.app.total }
}.getOrDefault(emptyList())

data class PhoneHealth(val batteryPct: Int, val tempC: Float, val charging: Boolean, val uptimeMs: Long)

fun phoneHealth(c: Context): PhoneHealth = runCatching {
    val bm = c.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
    val intent = c.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val temp = (intent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
    val status = intent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
    PhoneHealth(
        bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY),
        temp,
        status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
            status == android.os.BatteryManager.BATTERY_STATUS_FULL,
        android.os.SystemClock.elapsedRealtime()
    )
}.getOrDefault(PhoneHealth(-1, 0f, false, 0L))

data class ImageItem(val file: File, val group: String, val width: Int, val height: Int) {
    val size get() = file.length()
    val modified get() = file.lastModified()
}

/** Real image cleaning scan: screenshots, WhatsApp images, camera, downloads, large and old images. */
fun scanImages(onProgress: ((Int) -> Unit)? = null): List<ImageItem> {
    if (!Environment.isExternalStorageManager()) return emptyList()
    val root = Environment.getExternalStorageDirectory()
    val out = ArrayList<ImageItem>()
    var scanned = 0
    val exts = setOf(".jpg", ".jpeg", ".png", ".gif", ".webp", ".heic", ".bmp")
    runCatching {
        root.walkTopDown().maxDepth(8)
            .onEnter { it.name != "Android" || it == root }
            .forEach { f ->
                if (!f.isFile) return@forEach
                val name = f.name.lowercase()
                if (exts.none { name.endsWith(it) }) return@forEach
                scanned++
                if (scanned % 1000 == 0) onProgress?.invoke(scanned)
                if (out.size >= 1500) return@forEach
                val path = f.absolutePath.lowercase()
                val group = when {
                    path.contains("screenshot") -> "Screenshots"
                    path.contains("whatsapp") -> "WhatsApp"
                    path.contains("/dcim/") || path.contains("camera") -> "Camera"
                    path.contains("download") -> "Downloads"
                    path.contains(".thumbnails") -> "Thumbnails"
                    else -> "Other"
                }
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                runCatching { android.graphics.BitmapFactory.decodeFile(f.absolutePath, opts) }
                out += ImageItem(f, group, opts.outWidth.coerceAtLeast(0), opts.outHeight.coerceAtLeast(0))
            }
    }
    return out.sortedByDescending { it.size }
}


data class ApkInfo(val label: String, val pkg: String, val version: String)

/** Real label/package/version inside an installation package file, when Android can parse it. */
fun apkInfo(c: Context, f: File): ApkInfo? = runCatching {
    val pi = c.packageManager.getPackageArchiveInfo(f.absolutePath, 0) ?: return null
    val ai = pi.applicationInfo ?: return null
    ai.sourceDir = f.absolutePath
    ai.publicSourceDir = f.absolutePath
    ApkInfo(c.packageManager.getApplicationLabel(ai).toString(), pi.packageName, pi.versionName ?: "")
}.getOrNull()

/**
 * Used bytes of the read-only system partitions (/system, /vendor, ...),
 * measured with StatFs and de-duplicated (several paths often share one
 * partition). Returns -1 when Android will not report them, so the UI can
 * say "not provided" instead of inventing a system size.
 */
fun systemPartitionUsed(): Long {
    val seen = HashSet<Pair<Long, Long>>()
    var used = 0L
    for (path in listOf("/system", "/vendor", "/product", "/system_ext", "/odm")) {
        runCatching {
            val st = StatFs(path)
            if (st.totalBytes > 0 && seen.add(st.totalBytes to st.availableBytes)) {
                used += (st.totalBytes - st.availableBytes).coerceAtLeast(0)
            }
        }
    }
    return if (used > 0) used else -1L
}

/** Real RAM free: asks Android to kill background processes of non-system apps
 *  (KILL_BACKGROUND_PROCESSES). This is NOT force-stop and Android may restart
 *  apps; the measured before/after free RAM is reported honestly. */
fun freeRamReal(c: Context): Triple<Long, Long, Int> {
    val am = c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    fun avail(): Long {
        val mi = android.app.ActivityManager.MemoryInfo(); am.getMemoryInfo(mi); return mi.availMem
    }
    val before = avail()
    var killed = 0
    runCatching {
        for (ai in c.packageManager.getInstalledApplications(0)) {
            if (ai.packageName == c.packageName) continue
            if ((ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
            runCatching { am.killBackgroundProcesses(ai.packageName); killed++ }
        }
    }
    Thread.sleep(600)
    return Triple(before, avail(), killed)
}
