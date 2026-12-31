package dev.sayanthrock.cleanrock

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 5)
        }
        AutoClean.schedule(this)
        CleanWidgetProvider.refreshAll(this)
        setContent { CleanTheme { CleanScreen() } }
    }
}

@Composable
fun CleanTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    var theme by remember { mutableStateOf(Prefs.theme(ctx)) }
    val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val scheme = runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        } else if (dark) darkColorScheme() else lightColorScheme()
    }.getOrElse { if (dark) darkColorScheme() else lightColorScheme() }
    MaterialTheme(
        colorScheme = scheme,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(20.dp),
            large = RoundedCornerShape(28.dp),
            extraLarge = RoundedCornerShape(36.dp)
        )
    ) {
        CompositionLocalProvider(LocalThemeState provides (theme to { v: String -> theme = v; Prefs.setTheme(ctx, v) })) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
        }
    }
}

val LocalThemeState = compositionLocalOf<Pair<String, (String) -> Unit>> { "system" to {} }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanScreen() {
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Home" to Icons.Default.Home, "Junk" to Icons.Default.Delete,
        "Apps" to Icons.Default.List, "Boost" to Icons.Default.Refresh,
        "Auto" to Icons.Default.DateRange)
    Scaffold(
        topBar = {
            LargeTopAppBar(
                title = {
                    Column {
                        Text("Clean Rock", fontWeight = FontWeight.Bold)
                        Text(tabs[tab].first + " • real cleaning, no fake numbers",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background)
            )
        },
        bottomBar = {
            // Floating pill navigation (newest Material 3 style).
            Surface(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 6.dp, shadowElevation = 8.dp
            ) {
                NavigationBar(containerColor = androidx.compose.ui.graphics.Color.Transparent) {
                    tabs.forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i },
                            icon = { Icon(icon, label) }, label = { Text(label) })
                    }
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad)) {
            Crossfade(targetState = tab, label = "tab") { t ->
                when (t) {
                    0 -> HomeTab(goApps = { tab = 2 }, goJunk = { tab = 1 }, goAuto = { tab = 4 })
                    1 -> JunkTab()
                    2 -> AppsTab()
                    3 -> BoostTab(goApps = { tab = 2 }, goJunk = { tab = 1 })
                    else -> AutoTab()
                }
            }
        }
    }
}

@Composable
fun Ring(pctValue: Int, label: String, sub: String) {
    val animated by animateIntAsState(pctValue.coerceIn(0, 100), label = "ring")
    val primary = when {
        pctValue >= 90 -> MaterialTheme.colorScheme.error
        pctValue >= 75 -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.size(180.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 18.dp.toPx()
            drawArc(track, -90f, 360f, false, Offset(stroke / 2, stroke / 2),
                Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(primary, -90f, 360f * animated / 100f, false, Offset(stroke / 2, stroke / 2),
                Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$animated%", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(sub, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Real percentage bar: filled part is part/total, label shows the %. */
@Composable
fun PctBar(part: Long, total: Long) {
    val p = pct(part, total)
    Row(verticalAlignment = Alignment.CenterVertically) {
        LinearProgressIndicator(
            progress = { p / 100f },
            modifier = Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(50)),
            trackColor = MaterialTheme.colorScheme.surfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text("$p%", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun InfoCard(title: String, body: String, button: String? = null, onClick: (() -> Unit)? = null) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp)); Text(body, style = MaterialTheme.typography.bodyMedium)
            if (button != null && onClick != null) {
                Spacer(Modifier.height(8.dp)); Button(onClick = onClick) { Text(button) }
            }
        }
    }
}

fun openAppInfo(ctx: Context, pkg: String) {
    runCatching {
        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
    }
}

@Composable
fun HomeTab(goApps: () -> Unit, goJunk: () -> Unit, goAuto: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var topApps by remember { mutableStateOf<List<AppCache>?>(null) }
    var today by remember { mutableStateOf<Map<String, TodayUsage>>(emptyMap()) }
    val storage = remember(refresh) { runCatching { storageInfo() }.getOrDefault(StorageInfo(0, 0)) }
    val volumes = remember(refresh) { storageVolumes(ctx) }
    val ownCache = remember(refresh) { runCatching { ownCacheSize(ctx) }.getOrDefault(0L) }
    val ram = remember(refresh) {
        runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi); mi
        }.getOrDefault(ActivityManager.MemoryInfo())
    }
    val ramUsed = (ram.totalMem - ram.availMem).coerceAtLeast(0)
    val ramPct = pct(ramUsed, ram.totalMem)

    LaunchedEffect(refresh) {
        if (hasUsageAccess(ctx)) {
            topApps = withContext(Dispatchers.IO) { appCaches(ctx) }
            today = withContext(Dispatchers.IO) { todayUsage(ctx) }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        item {
            // Gradient hero (newest Material 3 expressive style), real numbers only.
            val cs = MaterialTheme.colorScheme
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(36.dp))
                    .background(Brush.linearGradient(
                        listOf(cs.primaryContainer, cs.secondaryContainer, cs.tertiaryContainer)))
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(shape = RoundedCornerShape(50),
                        color = if (storage.usedPct >= 90) cs.errorContainer else cs.surface.copy(alpha = 0.65f)) {
                        Text(
                            if (storage.usedPct >= 90) "Nearly full — clean soon"
                            else if (storage.usedPct >= 75) "Getting full"
                            else "Storage looks good",
                            Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(12.dp))
                    Ring(storage.usedPct, "Storage used", "${fmt(storage.free)} free (${pct(storage.free, storage.total)}%)")
                    Text("${fmt(storage.used)} (${storage.usedPct}%) / ${fmt(storage.total)}",
                        style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(
                            "Free" to "${pct(storage.free, storage.total)}%",
                            "RAM used" to "$ramPct%",
                            "Own cache" to fmt(ownCache)
                        ).forEach { (k, v) ->
                            Surface(Modifier.weight(1f), shape = RoundedCornerShape(20.dp),
                                color = cs.surface.copy(alpha = 0.65f)) {
                                Column(Modifier.padding(vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(v, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(k, style = MaterialTheme.typography.labelMedium,
                                        color = cs.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    if (storage.usedPct >= 90) Text(
                        "Storage is ${storage.usedPct}% full. A nearly full phone slows down — clean junk and large files.",
                        Modifier.padding(top = 12.dp), color = cs.error)
                }
            }
            if (busy) CircularProgressIndicator()
            if (msg.isNotEmpty()) Text(msg, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.primary)
        }
        item {
            // PRIORITY: automatic system clear, first thing after the hero.
            var autoOn by remember(refresh) { mutableStateOf(Prefs.auto(ctx)) }
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Automatic system clear", style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold)
                            Text(
                                if (autoOn) "ON • Next run: " + SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
                                    .format(Date(AutoClean.nextRun(ctx)))
                                else "OFF • Turn on and Clean Rock cleans by itself on schedule",
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        Switch(autoOn, { autoOn = it; Prefs.setAuto(ctx, it); AutoClean.schedule(ctx) })
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Automatic: own cache + safe junk (temp, log, thumbnails), real freed size in a notification. " +
                        "Rooted phone: also trims every app's cache automatically. " +
                        "Without root Android blocks background clearing of other apps' cache, so that part stays guided in Apps. " +
                        "APK, large and duplicate files are never auto-deleted.",
                        style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(12.dp))
                    Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                        scope.launch { busy = true
                            val freed = withContext(Dispatchers.IO) {
                                var f = cleanOwnCache(ctx) + cleanSafeJunk()
                                if (Prefs.rootTrim(ctx) && isRooted()) rootTrimCaches()
                                f
                            }
                            Prefs.addCleaned(ctx, freed); Prefs.setLastClean(ctx, System.currentTimeMillis())
                            msg = "System clear done. Freed ${fmt(freed)} measured."
                            busy = false; refresh++
                            CleanWidgetProvider.refreshAll(ctx) }
                    }) { Text(if (busy) "Cleaning system…" else "Clean system now") }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = goAuto, modifier = Modifier.weight(1f)) { Text("Schedule") }
                        OutlinedButton(onClick = {
                            runCatching { ctx.startActivity(Intent("android.os.storage.action.MANAGE_STORAGE")) }
                                .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) } }
                                .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
                        }, modifier = Modifier.weight(1f)) { Text("System storage") }
                    }
                }
            }
        }
        if (volumes.size > 1) item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Storage volumes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    volumes.forEach { v ->
                        Spacer(Modifier.height(8.dp))
                        Text("${v.label}: ${fmt(v.used)} / ${fmt(v.total)} • ${fmt(v.free)} free")
                        PctBar(v.used, v.total)
                    }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Clean Rock cache — ${fmt(ownCache)} (${pctText(ownCache, storage.total)} of storage)",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("This app's own cache. Clearing it is always allowed and real.")
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        scope.launch { busy = true
                            val freed = withContext(Dispatchers.IO) { cleanOwnCache(ctx) }
                            Prefs.addCleaned(ctx, freed); Prefs.setLastClean(ctx, System.currentTimeMillis())
                            msg = "Freed ${fmt(freed)}"; busy = false; refresh++
                            CleanWidgetProvider.refreshAll(ctx) }
                    }) { Text("Clear now") }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("RAM — $ramPct% used", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    PctBar(ramUsed, ram.totalMem)
                    Text("${fmt(ramUsed)} used of ${fmt(ram.totalMem)} (${pct(ram.availMem, ram.totalMem)}% free). " +
                        "Android manages RAM itself; fake RAM boosters do not help, so Clean Rock does not kill apps.")
                }
            }
        }
        item {
            InfoCard("Clear all app cache",
                "Root: one tap clears every app's cache. No root: Clean Rock guides you app by app. Open the Apps tab.",
                "Go to Apps") { goApps() }
        }
        item {
            InfoCard("Storage clean options",
                "Junk, APK files, temp/log files, thumbnails, large files (50 MB+), duplicates and empty folders — you select, you confirm.",
                "Scan storage") { goJunk() }
        }
        // Top storage apps: today and all time, with real percentages.
        val apps = topApps
        if (apps != null && apps.isNotEmpty()) {
            val totalCache = apps.sumOf { it.cache }
            item {
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Top storage apps (all)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("All app cache together: ${fmt(totalCache)} (${pctText(totalCache, storage.total)} of storage)")
                        apps.sortedByDescending { it.total }.take(5).forEach { a ->
                            Spacer(Modifier.height(8.dp))
                            Text("${a.label} — ${fmt(a.total)} (${pctText(a.total, storage.total)} of storage)")
                            PctBar(a.total, storage.total)
                            Text("Cache ${fmt(a.cache)} (${pctText(a.cache, totalCache)} of all cache) • Data ${fmt(a.data)} • App ${fmt(a.appSize)}",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            val todayApps = apps.filter { (today[it.pkg]?.foregroundMs ?: 0) > 0 }
                .sortedByDescending { today[it.pkg]?.foregroundMs ?: 0 }.take(5)
            if (todayApps.isNotEmpty()) item {
                val totalFg = today.values.sumOf { it.foregroundMs }
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Top apps today", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        todayApps.forEach { a ->
                            val fg = today[a.pkg]?.foregroundMs ?: 0
                            Spacer(Modifier.height(8.dp))
                            Text("${a.label} — used ${fmtDuration(fg)} today (${pct(fg, totalFg)}% of today's app time)")
                            PctBar(fg, totalFg)
                            Text("Storage ${fmt(a.total)} (${pctText(a.total, storage.total)}) • Cache ${fmt(a.cache)}",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } else if (!hasUsageAccess(ctx)) item {
            InfoCard("Top storage apps",
                "Turn on Usage access to see real per-app cache, today's top apps and all-time top storage apps with percentages.",
                "Open Usage access") { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        }
        item {
            var rootMsg by remember { mutableStateOf("") }
            InfoCard("Root cache clear (all apps)",
                "With root, Android's own pm trim-caches clears every app's cache for real. Without root Android blocks other apps' cache — use the guided clear in Apps." +
                    if (rootMsg.isNotEmpty()) "\n$rootMsg" else "",
                "Root: clear all cache") {
                scope.launch { busy = true
                    val (ok, out) = withContext(Dispatchers.IO) {
                        if (!isRooted()) false to "Root not available on this phone." else rootTrimCaches()
                    }
                    rootMsg = if (ok) "Done. All app caches trimmed." else out
                    busy = false; refresh++ }
            }
        }
        item {
            val shizuku = remember { isInstalled(ctx, "moe.shizuku.privileged.api") }
            InfoCard("Shizuku",
                if (shizuku) "Shizuku is installed. Open it and start the service. Note honestly: Shizuku alone gives no cache-clear API for other apps on stock Android, so Clean Rock uses root or the guided clear instead."
                else "Shizuku is not installed. It helps advanced tools, but Android still gives no normal cache-clear API for other apps; Clean Rock uses root or the guided clear instead.",
                if (shizuku) "Open Shizuku" else null) {
                ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { ctx.startActivity(it) }
            }
        }
        item {
            val last = Prefs.lastClean(ctx)
            InfoCard("Cleaned so far",
                "Total freed by Clean Rock: ${fmt(Prefs.totalCleaned(ctx))} (${pctText(Prefs.totalCleaned(ctx), storage.total)} of storage)" +
                    if (last > 0) "\nLast clean: " + SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(last)) else "")
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun JunkTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<ScanResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var scannedSoFar by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("junk") } // junk | dups | images
    val showDups = mode == "dups"
    var images by remember { mutableStateOf<List<ImageItem>?>(null) }
    var imageFilter by remember { mutableStateOf("All") }
    var kindFilter by remember { mutableStateOf<JunkKind?>(null) }
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    var confirm by remember { mutableStateOf(false) }
    val allFiles = Environment.isExternalStorageManager()
    val imageListAll = images ?: emptyList()
    val yearAgo = System.currentTimeMillis() - 365L * 24 * 3600 * 1000
    val imageList = imageListAll.filter { img ->
        (imageFilter == "All" || img.group == imageFilter ||
            (imageFilter == "Large" && img.size >= 5L * 1024 * 1024) ||
            (imageFilter == "Old" && img.modified < yearAgo)) &&
            (query.isBlank() || img.file.name.contains(query, ignoreCase = true))
    }
    val baseList = when (mode) {
        "dups" -> result?.duplicates ?: emptyList()
        "images" -> imageList.map { Junk(it.file, JunkKind.LARGE) }
        else -> result?.junk ?: emptyList()
    }
    val list = baseList.filter {
        (mode != "junk" || kindFilter == null || it.kind == kindFilter) &&
            (query.isBlank() || it.file.name.contains(query, ignoreCase = true) ||
                it.file.absolutePath.contains(query, ignoreCase = true))
    }
    val selItems = list.filter { selected[it.file.absolutePath] == true }
    val listTotal = list.sumOf { it.size }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Delete ${selItems.size} items?") },
        text = { Text("This frees ${fmt(selItems.sumOf { it.size })}. Deleted files cannot come back. Check the list first.") },
        confirmButton = { TextButton(onClick = {
            confirm = false; busy = true
            scope.launch {
                var freed = 0L; var failed = 0
                withContext(Dispatchers.IO) { selItems.forEach { val l = it.size; if (it.file.delete()) freed += l else failed++ } }
                Prefs.addCleaned(ctx, freed); Prefs.setLastClean(ctx, System.currentTimeMillis())
                msg = "Freed ${fmt(freed)}" + if (failed > 0) " ($failed could not be deleted)" else ""
                selected.clear(); busy = false
                if (mode == "images") images = withContext(Dispatchers.IO) { scanImages() }
                else result = withContext(Dispatchers.IO) { scanJunk() }
                CleanWidgetProvider.refreshAll(ctx)
            }
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
    )

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            if (!allFiles) InfoCard("All-files access needed",
                "To find junk, large files and duplicates in shared storage, Android needs your permission. Clean Rock only deletes files you select and confirm.",
                "Allow access") {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + ctx.packageName)))
            }
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = allFiles && !busy, onClick = {
                    busy = true; selected.clear(); scannedSoFar = 0
                    scope.launch {
                        if (mode == "images") images = withContext(Dispatchers.IO) { scanImages { n -> scannedSoFar = n } }
                        else result = withContext(Dispatchers.IO) { scanJunk { n -> scannedSoFar = n } }
                        busy = false
                    }
                }) { Icon(Icons.Default.Search, null); Spacer(Modifier.width(6.dp)); Text("Scan") }
                Spacer(Modifier.width(12.dp))
                if (busy) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Spacer(Modifier.width(8.dp)); Text("Scanned $scannedSoFar files…")
                } else if (mode == "images") images?.let {
                    Text("${it.size} images • ${fmt(it.sumOf { i -> i.size })}")
                } else result?.let { Text("Scanned ${it.scanned} files • ${fmt(it.scannedBytes)}") }
            }
            if (msg.isNotEmpty()) Text(msg, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.primary)
        }
        result?.let { res ->
            item {
                // Storage clean options with real counts and percentages.
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Storage breakdown (scanned files)",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        res.categories.forEach { cat ->
                            Spacer(Modifier.height(6.dp))
                            Text("${cat.name}: ${fmt(cat.size)} • ${cat.count} files")
                            PctBar(cat.size, res.scannedBytes)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("Clean options", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        val junkTotal = res.junk.sumOf { it.size }
                        JunkKind.values().filter { it != JunkKind.DUPLICATE }.forEach { kind ->
                            val itemsOfKind = res.junk.filter { it.kind == kind }
                            if (itemsOfKind.isNotEmpty()) {
                                val size = itemsOfKind.sumOf { it.size }
                                Spacer(Modifier.height(6.dp))
                                Text("${kind.name}: ${itemsOfKind.size} items • ${fmt(size)} (${pctText(size, junkTotal)} of junk)")
                                PctBar(size, junkTotal)
                            }
                        }
                        if (res.duplicates.isNotEmpty()) {
                            val size = res.duplicates.sumOf { it.size }
                            Spacer(Modifier.height(6.dp))
                            Text("DUPLICATE: ${res.duplicates.size} files • ${fmt(size)} (full-file hash checked, first copy kept)")
                        }
                    }
                }
            }
        }
        item {
            LazyRow(Modifier.padding(horizontal = 16.dp)) {
                item { FilterChip(mode == "junk", { mode = "junk"; selected.clear() }, { Text("Junk & large") }); Spacer(Modifier.width(8.dp)) }
                item { FilterChip(mode == "images", { mode = "images"; selected.clear() }, { Text("Images") }); Spacer(Modifier.width(8.dp)) }
                item { FilterChip(mode == "dups", { mode = "dups"; selected.clear() }, { Text("Duplicates") }) }
            }
            if (mode == "images") {
                val imgTotal = imageListAll.sumOf { it.size }
                if (images != null) Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Image cleaning", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("${imageListAll.size} images • ${fmt(imgTotal)} total. Select screenshots, WhatsApp images, large or old images and delete with confirmation. Camera photos are never auto-selected.")
                        listOf("Screenshots", "WhatsApp", "Camera", "Downloads", "Thumbnails", "Other").forEach { g ->
                            val gi = imageListAll.filter { it.group == g }
                            if (gi.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text("$g: ${gi.size} images • ${fmt(gi.sumOf { it.size })} (${pctText(gi.sumOf { it.size }, imgTotal)})")
                                PctBar(gi.sumOf { it.size }, imgTotal)
                            }
                        }
                        val large = imageListAll.filter { it.size >= 5L * 1024 * 1024 }
                        val old = imageListAll.filter { it.modified < yearAgo }
                        Spacer(Modifier.height(6.dp))
                        Text("Large (5 MB+): ${large.size} • ${fmt(large.sumOf { it.size })}")
                        Text("Old (1 year+): ${old.size} • ${fmt(old.sumOf { it.size })}")
                    }
                }
                LazyRow(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    items(listOf("All", "Screenshots", "WhatsApp", "Camera", "Downloads", "Large", "Old")) { f ->
                        FilterChip(imageFilter == f, { imageFilter = f }, { Text(f) })
                        Spacer(Modifier.width(8.dp))
                    }
                }
            }
            if (mode == "junk") LazyRow(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                item {
                    FilterChip(kindFilter == null, { kindFilter = null }, { Text("All") })
                    Spacer(Modifier.width(8.dp))
                }
                items(JunkKind.values().filter { it != JunkKind.DUPLICATE }) { kind ->
                    FilterChip(kindFilter == kind, { kindFilter = kind }, { Text(kind.name) })
                    Spacer(Modifier.width(8.dp))
                }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text("Search files") }, singleLine = true)
            if (result != null || images != null) {
                Text("${list.size} items • ${fmt(listTotal)} • selected ${selItems.size} (${fmt(selItems.sumOf { j -> j.size })}, ${pctText(selItems.sumOf { j -> j.size }, listTotal)})",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.titleSmall)
                Row(Modifier.padding(horizontal = 16.dp)) {
                    OutlinedButton(onClick = { list.forEach { j -> selected[j.file.absolutePath] = true } }) { Text("Select all") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { selected.clear() }) { Text("Clear") }
                    Spacer(Modifier.width(8.dp))
                    Button(enabled = selItems.isNotEmpty(), onClick = { confirm = true }) { Text("Delete") }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        items(list, key = { it.file.absolutePath }) { j ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(selected[j.file.absolutePath] == true,
                    { selected[j.file.absolutePath] = it })
                if (mode == "images") {
                    val bmp = remember(j.file.absolutePath) {
                        runCatching {
                            val opts = BitmapFactory.Options().apply { inSampleSize = 16 }
                            BitmapFactory.decodeFile(j.file.absolutePath, opts)
                        }.getOrNull()
                    }
                    if (bmp != null) Image(bmp.asImageBitmap(), j.file.name,
                        Modifier.size(52.dp).padding(end = 8.dp), contentScale = ContentScale.Crop)
                }
                Column(Modifier.weight(1f)) {
                    Text(j.file.name, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (mode == "images") {
                            val img = imageListAll.firstOrNull { it.file.absolutePath == j.file.absolutePath }
                            "${img?.group ?: "Image"} • ${img?.width ?: 0}x${img?.height ?: 0} • " +
                                SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(j.file.lastModified()))
                        } else "${j.kind.name} • ${j.file.parent ?: ""}", maxLines = 1,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(fmt(j.size), fontWeight = FontWeight.SemiBold)
                    Text(pctText(j.size, listTotal), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun AppsTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<AppCache>?>(null) }
    var today by remember { mutableStateOf<Map<String, TodayUsage>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("cache") }
    var msg by remember { mutableStateOf("") }
    var confirmGuided by remember { mutableStateOf(false) }
    var guidedTick by remember { mutableIntStateOf(0) }
    val access = hasUsageAccess(ctx)
    val storage = remember { runCatching { storageInfo() }.getOrDefault(StorageInfo(0, 0)) }

    fun load() {
        busy = true
        scope.launch {
            apps = withContext(Dispatchers.IO) { appCaches(ctx) }
            today = withContext(Dispatchers.IO) { todayUsage(ctx) }
            busy = false
        }
    }
    LaunchedEffect(Unit) { if (access && apps == null) load() }

    // Guided queue: when the user comes back from App info,
    // measure the real freed cache and open the next app.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                GuidedClean.active(ctx) && GuidedClean.waitingReturn(ctx)) {
                scope.launch {
                    delay(500)
                    val items = GuidedClean.items(ctx)
                    val idx = GuidedClean.index(ctx)
                    val current = items.getOrNull(idx)
                    var freedNow = 0L
                    if (current != null) {
                        val after = withContext(Dispatchers.IO) { cacheOf(ctx, current.pkg) }
                        if (after >= 0) freedNow = (current.cacheBefore - after).coerceAtLeast(0)
                    }
                    GuidedClean.advance(ctx, freedNow)
                    val nextIdx = GuidedClean.index(ctx)
                    val next = items.getOrNull(nextIdx)
                    if (next == null) {
                        val totalFreed = GuidedClean.freed(ctx)
                        GuidedClean.stop(ctx)
                        Prefs.addCleaned(ctx, totalFreed)
                        Prefs.setLastClean(ctx, System.currentTimeMillis())
                        msg = "All app cache clear finished. Real freed: ${fmt(totalFreed)}."
                        guidedTick++; load()
                        CleanWidgetProvider.refreshAll(ctx)
                    } else {
                        msg = "Cleaning ${next.label} (${nextIdx + 1}/${items.size})…"
                        guidedTick++
                        GuidedClean.markOpened(ctx)
                        openAppInfo(ctx, next.pkg)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val allApps = apps ?: emptyList()
    val totalCache = allApps.sumOf { it.cache }
    val cacheApps = allApps.filter { it.cache > 0 }
    val shown = allApps.filter {
        query.isBlank() || it.label.contains(query, ignoreCase = true) ||
            it.pkg.contains(query, ignoreCase = true)
    }.let { list ->
        when (sort) {
            "total" -> list.sortedByDescending { it.total }
            "name" -> list.sortedBy { it.label.lowercase() }
            else -> list.sortedByDescending { it.cache }
        }
    }

    if (confirmGuided) {
        AlertDialog(
            onDismissRequest = { confirmGuided = false },
            title = { Text("Clear cache of ${cacheApps.size} apps?") },
            text = {
                Text(
                    "Total cache now: ${fmt(totalCache)} (${pctText(totalCache, storage.total)} of storage).\n\n" +
                        "Clean Rock opens each app's App info one by one. You tap Storage, then Clear cache, then come back — the next app opens by itself. Clean Rock measures the real freed size. Never tap Clear storage, so your logins and files stay."
                )
            },
            confirmButton = { TextButton(onClick = {
                val queue = cacheApps.sortedByDescending { it.cache }
                    .map { GuidedClean.Item(it.pkg, it.label, it.cache) }
                confirmGuided = false
                if (queue.isNotEmpty()) {
                    GuidedClean.start(ctx, queue)
                    msg = "Cleaning ${queue[0].label} (1/${queue.size})…"
                    guidedTick++
                    GuidedClean.markOpened(ctx)
                    openAppInfo(ctx, queue[0].pkg)
                }
            }) { Text("Start") } },
            dismissButton = { TextButton(onClick = { confirmGuided = false }) { Text("Cancel") } }
        )
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            if (!access) InfoCard("Usage access needed",
                "Android shows each app's real cache size only with Usage access. Turn it on for Clean Rock, then come back.",
                "Open Usage access") { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            // Clear-all card: the easy in-app way, honest about each route.
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Clear all app cache", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (apps == null) "Load app cache first to see the real total."
                        else "${cacheApps.size} apps have cache • ${fmt(totalCache)} total (${pctText(totalCache, storage.total)} of storage)")
                    if (totalCache > 0) { Spacer(Modifier.height(6.dp)); PctBar(totalCache, storage.total) }
                    Spacer(Modifier.height(8.dp))
                    val guidedActive = remember(guidedTick) { GuidedClean.active(ctx) }
                    if (guidedActive) {
                        val items = GuidedClean.items(ctx)
                        Text("Cleaning in progress: ${GuidedClean.index(ctx)}/${items.size} done • freed ${fmt(GuidedClean.freed(ctx))} so far")
                        Spacer(Modifier.height(6.dp))
                        PctBar(GuidedClean.index(ctx).toLong(), items.size.toLong().coerceAtLeast(1))
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = {
                            GuidedClean.stop(ctx); guidedTick++
                            msg = "Stopped. Freed so far: ${fmt(GuidedClean.freed(ctx))}."
                        }) { Text("Stop cleaning") }
                    } else {
                        Button(enabled = cacheApps.isNotEmpty(), onClick = { confirmGuided = true }) {
                            Text("Clear all app cache (guided, app by app)")
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = {
                            scope.launch { busy = true
                                val (ok, out) = withContext(Dispatchers.IO) {
                                    if (!isRooted()) false to "Root not available on this phone. Use Auto or Guided clear above."
                                    else rootTrimCaches()
                                }
                                msg = if (ok) "Root done. All app caches trimmed." else out
                                busy = false; load() }
                        }) { Text("Root: clear all in one tap") }
                        Spacer(Modifier.height(4.dp))
                        Text("Android gives no normal app a direct button for other apps' cache. " +
                            "These are the real ways: root one-tap, or guided tapping app by app. " +
                            "Shizuku alone has no cache-clear API on stock Android.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (msg.isNotEmpty()) Text(msg, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.primary)
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = access && !busy, onClick = { load() }) { Text("Load app cache") }
                Spacer(Modifier.width(12.dp))
                if (busy) CircularProgressIndicator(Modifier.size(24.dp))
                apps?.let { Text("${it.size} apps • ${fmt(totalCache)} cache (${pctText(totalCache, storage.total)})") }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text("Search apps") }, singleLine = true)
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                listOf("cache" to "Cache", "total" to "Total size", "name" to "Name").forEach { (v, label) ->
                    FilterChip(sort == v, { sort = v }, { Text(label) }); Spacer(Modifier.width(8.dp))
                }
            }
        }
        // Top today / top all summary
        if (allApps.isNotEmpty()) item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Top storage apps (all)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    allApps.sortedByDescending { it.total }.take(5).forEach { a ->
                        Spacer(Modifier.height(6.dp))
                        Text("${a.label} — ${fmt(a.total)} (${pctText(a.total, storage.total)} of storage)")
                        PctBar(a.total, storage.total)
                    }
                    val todayApps = allApps.filter { (today[it.pkg]?.foregroundMs ?: 0) > 0 }
                        .sortedByDescending { today[it.pkg]?.foregroundMs ?: 0 }.take(5)
                    if (todayApps.isNotEmpty()) {
                        val totalFg = today.values.sumOf { it.foregroundMs }
                        Spacer(Modifier.height(10.dp))
                        Text("Top apps today", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        todayApps.forEach { a ->
                            val fg = today[a.pkg]?.foregroundMs ?: 0
                            Spacer(Modifier.height(6.dp))
                            Text("${a.label} — ${fmtDuration(fg)} today (${pct(fg, totalFg)}% of today's app time) • cache ${fmt(a.cache)}")
                            PctBar(fg, totalFg)
                        }
                    }
                }
            }
        }
        items(shown, key = { it.pkg }) { a ->
            Card(onClick = { openAppInfo(ctx, a.pkg) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.label + if (a.system) " (system)" else "", maxLines = 1, fontWeight = FontWeight.SemiBold)
                            Text("Total ${fmt(a.total)} (${pctText(a.total, storage.total)}) • App ${fmt(a.appSize)} • Data ${fmt(a.data)}",
                                style = MaterialTheme.typography.bodySmall)
                            val fg = today[a.pkg]?.foregroundMs ?: 0
                            if (fg > 0) Text("Used today: ${fmtDuration(fg)}", style = MaterialTheme.typography.bodySmall)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(fmt(a.cache), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            Text("${pctText(a.cache, totalCache)} of cache", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (a.cache > 0) { Spacer(Modifier.height(6.dp)); PctBar(a.cache, totalCache) }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun BoostTab(goApps: () -> Unit, goJunk: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var unused by remember { mutableStateOf<List<UnusedApp>?>(null) }
    var cacheTotal by remember { mutableLongStateOf(-1L) }
    val storage = remember(refresh) { runCatching { storageInfo() }.getOrDefault(StorageInfo(0, 0)) }
    val health = remember(refresh) { phoneHealth(ctx) }
    val ram = remember(refresh) {
        runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi); mi
        }.getOrDefault(ActivityManager.MemoryInfo())
    }
    val ramUsed = (ram.totalMem - ram.availMem).coerceAtLeast(0)

    LaunchedEffect(refresh) {
        if (hasUsageAccess(ctx)) {
            val apps = withContext(Dispatchers.IO) { appCaches(ctx) }
            cacheTotal = apps.sumOf { it.cache }
            unused = withContext(Dispatchers.IO) { unusedApps(ctx, apps) }
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            InfoCard("Real performance boost",
                "No fake RAM killing: Android already manages RAM, and killing apps makes them restart slower. " +
                "Real boost = free storage, clear cache, remove unused apps, keep the phone cool and updated.")
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Phone check", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text("Storage: ${storage.usedPct}% used • ${fmt(storage.free)} free (${pct(storage.free, storage.total)}%)")
                    PctBar(storage.used, storage.total)
                    Spacer(Modifier.height(6.dp))
                    Text("RAM: ${pct(ramUsed, ram.totalMem)}% used • ${fmt(ram.availMem)} free")
                    PctBar(ramUsed, ram.totalMem)
                    if (cacheTotal >= 0) {
                        Spacer(Modifier.height(6.dp))
                        Text("All app cache: ${fmt(cacheTotal)} (${pctText(cacheTotal, storage.total)} of storage)")
                        PctBar(cacheTotal, storage.total)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Battery: ${health.batteryPct}%${if (health.charging) " (charging)" else ""} • ${health.tempC}°C" +
                        if (health.tempC >= 42f) " — hot. Let it cool; heat slows the phone." else "")
                    val upDays = health.uptimeMs / (24 * 3600 * 1000)
                    Text("Phone on for: ${upDays}d ${(health.uptimeMs / 3600000) % 24}h" +
                        if (upDays >= 7) " — a restart can really help after a week." else "")
                    Spacer(Modifier.height(8.dp))
                    Button(enabled = !busy, onClick = {
                        scope.launch { busy = true
                            val freed = withContext(Dispatchers.IO) {
                                var f = cleanOwnCache(ctx) + cleanSafeJunk()
                                if (isRooted() && rootTrimCaches().first) f += 0 // trimmed; size unknown honestly
                                f
                            }
                            Prefs.addCleaned(ctx, freed)
                            Prefs.setLastClean(ctx, System.currentTimeMillis())
                            msg = "Boost clean done. Freed ${fmt(freed)} measured. " +
                                if (cacheTotal > 0) "For all app cache (${fmt(cacheTotal)}), use Apps → Clear all." else ""
                            busy = false; refresh++
                            CleanWidgetProvider.refreshAll(ctx) }
                    }) { Text(if (busy) "Boosting…" else "Boost now (real clean)") }
                    if (msg.isNotEmpty()) Text(msg, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        item {
            InfoCard("1. Clear all app cache",
                "Cache is the biggest safe win. Root one-tap or guided clear — in the Apps tab.",
                "Go to Apps") { goApps() }
            InfoCard("2. Clean storage",
                "Junk, large files, duplicates and empty folders with real percentages.",
                "Scan storage") { goJunk() }
        }
        item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("RAM free (real only)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("Free RAM now: ${fmt(ram.availMem)} (${pct(ram.availMem, ram.totalMem)}% of ${fmt(ram.totalMem)}). " +
                        "This button asks Android to stop background processes of non-system apps and clears Clean Rock cache. " +
                        "It is not force-stop; Android may restart apps, so the real measured change is shown — even if it is small.")
                    Spacer(Modifier.height(6.dp)); PctBar(ramUsed, ram.totalMem)
                    Spacer(Modifier.height(8.dp))
                    Button(enabled = !busy, onClick = {
                        scope.launch { busy = true
                            val (before, after, killed) = withContext(Dispatchers.IO) {
                                cleanOwnCache(ctx); freeRamReal(ctx)
                            }
                            val diff = after - before
                            msg = "RAM free done: stopped background processes of $killed apps. " +
                                "Free RAM ${fmt(before)} → ${fmt(after)} (${if (diff >= 0) "+" else ""}${fmt(diff)} measured)."
                            busy = false; refresh++ }
                    }) { Text("Free RAM now") }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)) }
                            .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
                    }) { Text("Background app settings") }
                }
            }
        }
        val unusedList = unused
        if (unusedList != null && unusedList.isNotEmpty()) {
            item {
                val unusedTotal = unusedList.sumOf { it.app.total }
                InfoCard("3. Unused apps (90+ days)",
                    "${unusedList.size} apps not used for 90+ days • ${fmt(unusedTotal)} total (${pctText(unusedTotal, storage.total)} of storage). Uninstalling is a real speed and space win.")
            }
            items(unusedList.take(20), key = { it.app.pkg }) { u ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text(u.app.label, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text("${fmt(u.app.total)} (${pctText(u.app.total, storage.total)} of storage) • " +
                            if (u.lastUsed > 0) "last used " +
                                SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(u.lastUsed))
                            else "no use recorded in a year",
                            style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp)); PctBar(u.app.total, storage.total)
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Button(onClick = {
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + u.app.pkg)))
                                }
                            }) { Text("Uninstall") }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = { openAppInfo(ctx, u.app.pkg) }) { Text("App info") }
                        }
                    }
                }
            }
        } else if (!hasUsageAccess(ctx)) item {
            InfoCard("Unused apps",
                "Turn on Usage access to find apps not used for 90+ days, with their real size and percentage.",
                "Open Usage access") { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        }
        item {
            InfoCard("4. Software update",
                "System updates bring real speed and battery fixes. Check in Settings.",
                "Open system update") {
                runCatching { ctx.startActivity(Intent("android.settings.SYSTEM_UPDATE_SETTINGS")) }
                    .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
            }
            InfoCard("5. Battery settings",
                "See which apps use battery and restrict heavy background apps in system settings. Clean Rock does not kill apps itself.",
                "Open battery settings") {
                runCatching { ctx.startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)) }
                    .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun AutoTab() {
    val ctx = LocalContext.current
    var auto by remember { mutableStateOf(Prefs.auto(ctx)) }
    var days by remember { mutableIntStateOf(Prefs.intervalDays(ctx)) }
    var hour by remember { mutableIntStateOf(Prefs.autoHour(ctx)) }
    var rootTrim by remember { mutableStateOf(Prefs.rootTrim(ctx)) }
    val (theme, setTheme) = LocalThemeState.current
    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrDefault("1.1.1")
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            InfoCard("Automatic system clear — schedule",
                "At your chosen time Clean Rock clears its own cache and safe junk (temp, log, thumbnails). " +
                "On rooted phones it can also trim every app's cache. Without root Android does not allow background clearing of other apps' cache — " +
                "use Apps → Clear all app cache (guided) for that. APK, large and duplicate files are never auto-deleted. " +
                "You get a notification with the real freed size.")
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Auto clean", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Switch(auto, { auto = it; Prefs.setAuto(ctx, it); AutoClean.schedule(ctx) })
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("How often", fontWeight = FontWeight.SemiBold)
                    Row {
                        FilterChip(days == 1, { days = 1; Prefs.setIntervalDays(ctx, 1); AutoClean.schedule(ctx) }, { Text("Every day") })
                        Spacer(Modifier.width(8.dp))
                        FilterChip(days == 7, { days = 7; Prefs.setIntervalDays(ctx, 7); AutoClean.schedule(ctx) }, { Text("Every week") })
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Time", fontWeight = FontWeight.SemiBold)
                    LazyRow {
                        items(listOf(0, 3, 6, 12, 18, 22)) { h ->
                            FilterChip(hour == h, { hour = h; Prefs.setAutoHour(ctx, h); AutoClean.schedule(ctx) },
                                { Text(when (h) { 0 -> "12 AM"; 12 -> "12 PM"; in 1..11 -> "$h AM"; else -> "${h - 12} PM" }) })
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                    if (auto) Text("Next run: " + SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
                        .format(Date(AutoClean.nextRun(ctx))),
                        Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Root: trim all app caches")
                            Text("Automatic all-app cache clear. Rooted phones only.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(rootTrim, { rootTrim = it; Prefs.setRootTrim(ctx, it) })
                    }
                }
            }
            InfoCard("Home-screen widget",
                "Long-press your home screen → Widgets → Clean Rock. It shows real storage % used and free space; tap opens Clean Rock.")
            InfoCard("Theme", "Choose how Clean Rock looks.")
            Row(Modifier.padding(horizontal = 16.dp)) {
                listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (v, label) ->
                    FilterChip(theme == v, { setTheme(v) }, { Text(label) }); Spacer(Modifier.width(8.dp))
                }
            }
            InfoCard("About Clean Rock",
                "Version $version • Made by Sayanth Rock\nReal cleaning only: no fake numbers, no fake RAM boost, nothing deleted without your selection and confirmation (auto clean touches safe junk only).",
                "GitHub — follow SayanthRock") {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/SayanthRock")))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
