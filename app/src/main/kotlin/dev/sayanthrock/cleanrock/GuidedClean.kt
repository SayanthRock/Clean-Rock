package dev.sayanthrock.cleanrock

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Guided all-app cache clear.
 * Android gives a normal app no API to clear another app's cache.
 * Real routes: root pm trim-caches (one tap, Home/Apps), and this
 * guided queue (opens each app's App info; the user taps
 * Storage -> Clear cache and comes back, Clean Rock measures the real
 * freed size and opens the next app).
 * NOTE: an earlier auto-tap helper was removed in 1.1.1 because
 * Google Play Protect blocked installing the app over it.
 */
object GuidedClean {
    data class Item(val pkg: String, val label: String, val cacheBefore: Long)

    private fun p(c: Context) = c.getSharedPreferences("cleanrock", Context.MODE_PRIVATE)
    fun active(c: Context) = p(c).getBoolean("guidedActive", false)
    fun index(c: Context) = p(c).getInt("guidedIndex", 0)
    fun freed(c: Context) = p(c).getLong("guidedFreed", 0L)
    fun waitingReturn(c: Context) = p(c).getBoolean("guidedWaiting", false)
    fun items(c: Context): List<Item> =
        (p(c).getString("guidedQueue", "") ?: "").lines().filter { it.contains("|") }.map {
            val parts = it.split("|")
            Item(parts[0], parts.getOrElse(1) { parts[0] }, parts.getOrElse(2) { "0" }.toLongOrNull() ?: 0L)
        }

    fun start(c: Context, queue: List<Item>) {
        p(c).edit()
            .putString("guidedQueue", queue.joinToString("\n") { "${it.pkg}|${it.label.replace("|", " ")}|${it.cacheBefore}" })
            .putInt("guidedIndex", 0).putLong("guidedFreed", 0L)
            .putBoolean("guidedActive", true)
            .putBoolean("guidedWaiting", false).apply()
    }

    fun markOpened(c: Context) = p(c).edit().putBoolean("guidedWaiting", true).apply()
    fun advance(c: Context, freedNow: Long) {
        p(c).edit().putInt("guidedIndex", index(c) + 1)
            .putLong("guidedFreed", freed(c) + freedNow.coerceAtLeast(0))
            .putBoolean("guidedWaiting", false).apply()
    }
    fun stop(c: Context) {
        p(c).edit().putBoolean("guidedActive", false).putBoolean("guidedWaiting", false).apply()
    }

}

/** Home-screen widget: real storage % used and free space, tap opens Clean Rock. */
class CleanWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) updateOne(context, manager, id)
    }
    companion object {
        fun updateOne(context: Context, manager: AppWidgetManager, id: Int) {
            val s = runCatching { storageInfo() }.getOrDefault(StorageInfo(0, 0))
            // Resource IDs by name so the manual build (no generated R at
            // Kotlin compile time) and the Gradle build both work.
            val res = context.resources
            fun id(name: String, type: String) = res.getIdentifier(name, type, context.packageName)
            val views = RemoteViews(context.packageName, id("widget_clean", "layout"))
            views.setTextViewText(id("widget_pct", "id"), "${s.usedPct}%")
            views.setTextViewText(id("widget_sub", "id"), "Storage used\n${fmt(s.free)} free")
            val open = android.app.PendingIntent.getActivity(
                context, 9, Intent(context, MainActivity::class.java),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(id("widget_root", "id"), open)
            manager.updateAppWidget(id, views)
        }
        fun refreshAll(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, CleanWidgetProvider::class.java))
                for (id in ids) updateOne(context, manager, id)
            }
        }
    }
}
