package dev.sayanthrock.cleanrock

import android.accessibilityservice.AccessibilityService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.RemoteViews

/** Guided all-app cache clear.
 * Android gives a normal app no API to clear another app's cache.
 * Real routes, in order: root pm trim-caches (one tap, Home/Apps),
 * this guided queue (opens each app's App info; the user taps
 * Storage -> Clear cache and comes back, Clean Rock measures the real
 * freed size and opens the next app), and the same queue with the
 * optional accessibility helper doing those two taps automatically.
 * The helper only ever clicks an exact "Clear cache" label (and the
 * Storage entry leading to it). It never clicks Clear storage/data.
 */
object GuidedClean {
    data class Item(val pkg: String, val label: String, val cacheBefore: Long)

    private fun p(c: Context) = c.getSharedPreferences("cleanrock", Context.MODE_PRIVATE)
    fun active(c: Context) = p(c).getBoolean("guidedActive", false)
    fun autoClick(c: Context) = p(c).getBoolean("guidedAuto", false)
    fun index(c: Context) = p(c).getInt("guidedIndex", 0)
    fun freed(c: Context) = p(c).getLong("guidedFreed", 0L)
    fun waitingReturn(c: Context) = p(c).getBoolean("guidedWaiting", false)
    fun items(c: Context): List<Item> =
        (p(c).getString("guidedQueue", "") ?: "").lines().filter { it.contains("|") }.map {
            val parts = it.split("|")
            Item(parts[0], parts.getOrElse(1) { parts[0] }, parts.getOrElse(2) { "0" }.toLongOrNull() ?: 0L)
        }

    fun start(c: Context, queue: List<Item>, auto: Boolean) {
        p(c).edit()
            .putString("guidedQueue", queue.joinToString("\n") { "${it.pkg}|${it.label.replace("|", " ")}|${it.cacheBefore}" })
            .putInt("guidedIndex", 0).putLong("guidedFreed", 0L)
            .putBoolean("guidedActive", true).putBoolean("guidedAuto", auto)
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

    fun accessibilityEnabled(c: Context): Boolean {
        val enabled = Settings.Secure.getString(
            c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val comp = ComponentName(c, CleanAccessibilityService::class.java).flattenToString()
        return enabled.split(":").any { it.equals(comp, ignoreCase = true) }
    }
}

class CleanAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastActionAt = 0L
    private var clearClickedForIndex = -1

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        runCatching {
            if (event == null) return
            if (!GuidedClean.active(this) || !GuidedClean.autoClick(this)) return
            val pkg = event.packageName?.toString() ?: return
            if (!pkg.contains("settings", ignoreCase = true)) return
            val now = System.currentTimeMillis()
            if (now - lastActionAt < 700) return
            val root = rootInActiveWindow ?: return

            // 1) Exact "Clear cache" only. Never Clear storage / Clear data.
            val clearNode = findExact(root, listOf(
                "Clear cache", "Clear Cache", "CLEAR CACHE"))
            if (clearNode != null) {
                val idx = GuidedClean.index(this)
                if (clearClickedForIndex == idx) return
                if (clickNode(clearNode)) {
                    clearClickedForIndex = idx
                    lastActionAt = now
                    // Some phones show a confirm dialog; handle it, then go back twice.
                    handler.postDelayed({ confirmIfShown() }, 900)
                    handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_BACK) }, 1900)
                    handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_BACK) }, 2700)
                }
                return
            }
            // 2) Storage entry on the App info screen.
            val storageNode = findExact(root, listOf(
                "Storage & cache", "Storage and cache", "Storage usage",
                "Storage space", "Storage"))
            if (storageNode != null && clickNode(storageNode)) {
                lastActionAt = now
            }
        }
    }

    private fun confirmIfShown() {
        runCatching {
            if (!GuidedClean.active(this)) return
            val root = rootInActiveWindow ?: return
            // Only confirm when the dialog is about cache.
            val texts = ArrayList<String>()
            collectTexts(root, texts)
            if (texts.none { it.contains("cache", ignoreCase = true) }) return
            val ok = findExact(root, listOf("OK", "Ok", "Clear", "Delete", "Confirm"))
            if (ok != null) clickNode(ok)
        }
    }

    private fun collectTexts(node: AccessibilityNodeInfo, out: MutableList<String>) {
        node.text?.toString()?.let { out += it }
        for (i in 0 until node.childCount) node.getChild(i)?.let { collectTexts(it, out) }
    }

    private fun findExact(node: AccessibilityNodeInfo, labels: List<String>): AccessibilityNodeInfo? {
        val text = node.text?.toString()?.trim()
        if (text != null && labels.any { it.equals(text, ignoreCase = true) }) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findExact(child, labels)?.let { return it }
        }
        return null
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isClickable && n.isEnabled) {
                return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            n = n.parent
        }
        return false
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
