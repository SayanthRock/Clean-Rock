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
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
        runCatching { AutoClean.schedule(this) }
        runCatching { CleanWidgetProvider.refreshAll(this) }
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
                    1 -> JunkTab(goApps = { tab = 2 })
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


fun openShizuku(ctx: Context) {
    ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        ?.let { runCatching { ctx.startActivity(it) } }
}

fun installShizuku(ctx: Context) {
    val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=moe.shizuku.privileged.api"))
    runCatching { ctx.startActivity(market) }.onFailure {
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api")))
        }
    }
}

/** Stop / Pause-Resume / Skip, visible inside Clean Rock during auto-touch. */
@Composable
fun AutoTouchControls(onMsg: (String) -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") tick
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            AutoTouchControl.stop = true; AutoTouchControl.paused = false; tick++
            onMsg("Stopping automatic clear…")
        }, modifier = Modifier.weight(1f)) { Text("Stop / Cancel") }
        OutlinedButton(onClick = {
            AutoTouchControl.paused = !AutoTouchControl.paused; tick++
            onMsg(if (AutoTouchControl.paused) "Paused. Tap Resume to continue."
                  else "Resumed automatic clear.")
        }, modifier = Modifier.weight(1f)) {
            Text(if (AutoTouchControl.paused) "Resume" else "Pause")
        }
        OutlinedButton(onClick = {
            AutoTouchControl.skip = true; AutoTouchControl.paused = false; tick++
            onMsg("Skipping this app…")
        }, modifier = Modifier.weight(1f)) { Text("Skip app") }
    }
    Text("Stop, Pause and Skip are also in the notification while Settings is open.",
        style = MaterialTheme.typography.bodySmall)
}

/**
 * One clear setup step when Shizuku is not ready: Android does not let
 * a normal app tap Storage → Clear cache by itself. Shizuku (free,
 * no root) is the way; guided tapping works right now without it.
 */
@Composable
fun ShizukuSetupDialog(state: ShizukuState, onDismiss: () -> Unit, onGuided: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("One step for hands-free automatic clear") },
        text = {
            Text(
                "Clean Rock will open each app, go to Storage, and tap Clear cache by itself, " +
                "app after app. Android only allows those taps through Shizuku (free, no root) " +
                "or root.\n\n" +
                when (state) {
                    ShizukuState.NOT_INSTALLED ->
                        "Your step: 1) Install Shizuku (free). 2) Open Shizuku and Start it " +
                        "(wireless debugging — Shizuku shows the steps). 3) Come back and tap " +
                        "\"Clear cache automatically\" again. 4) Tap Allow once.\n\n" +
                        "After that one time, automatic clear works with one tap. " +
                        "You only start Shizuku again after a phone restart."
                    ShizukuState.NOT_RUNNING ->
                        "Shizuku is installed but not running. Your step: 1) Open Shizuku. " +
                        "2) Tap Start (wireless debugging). 3) Come back and tap " +
                        "\"Clear cache automatically\" again. 4) Tap Allow once if asked."
                    else ->
                        "Shizuku is running. Tap the automatic button again and tap Allow once."
                } +
                "\n\nNo Shizuku? Start guided now: Clean Rock opens each app one by one, " +
                "you tap Storage → Clear cache, and the next app opens by itself. " +
                "Clear storage is never tapped, so logins and files stay."
            )
        },
        confirmButton = {
            TextButton(onClick = {
                if (state == ShizukuState.NOT_INSTALLED) installShizuku(ctx) else openShizuku(ctx)
                onDismiss()
            }) {
                Text(if (state == ShizukuState.NOT_INSTALLED) "Install Shizuku (free)"
                     else "Open Shizuku — Start it")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onDismiss(); onGuided() }) { Text("Start guided now") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
fun HomeTab(goApps: () -> Unit, goJunk: () -> Unit, goAuto: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var topApps by remember { mutableStateOf<List<AppCache>?>(null) }
    var setupState by remember { mutableStateOf<ShizukuState?>(null) }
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
            topApps = withContext(Dispatchers.IO) { runCatching { appCaches(ctx) }.getOrDefault(emptyList()) }
            today = withContext(Dispatchers.IO) { runCatching { todayUsage(ctx) }.getOrDefault(emptyMap()) }
        }
    }
    GuidedResumeEffect(onMsg = { msg = it }, onDone = { refresh++ })
    setupState?.let { st ->
        ShizukuSetupDialog(st, onDismiss = { setupState = null }, onGuided = {
            scope.launch {
                val queue = withContext(Dispatchers.IO) {
                    if (hasUsageAccess(ctx)) appCaches(ctx) else emptyList()
                }.filter { it.cache > 0 && it.pkg !in Prefs.excluded(ctx) }
                    .sortedByDescending { it.cache }
                    .map { GuidedClean.Item(it.pkg, it.label, it.cache) }
                if (queue.isEmpty()) msg = "No app cache found. Turn on Usage access in Apps."
                else {
                    GuidedClean.start(ctx, queue)
                    msg = "Cleaning ${queue[0].label} (1/${queue.size})… tap Storage, then Clear cache."
                    GuidedClean.markOpened(ctx)
                    openAppInfo(ctx, queue[0].pkg)
                }
            }
        })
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
                    val totalCacheHome = topApps?.sumOf { it.cache }
                    Text(
                        (if (totalCacheHome != null)
                            "Storage ${storage.usedPct}% used • all app cache ${fmt(totalCacheHome)} (${pctText(totalCacheHome, storage.total)} of storage). "
                        else "Storage ${storage.usedPct}% used. ") +
                        "One tap clears cache automatically: own cache + safe junk instantly, and every app's cache " +
                        "through root or Shizuku when ready. On a normal phone Android blocks clearing other apps' cache, " +
                        "so that part stays guided in Apps (largest cache first). APK, large and duplicate files are never auto-deleted.",
                        style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(12.dp))
                    Button(enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp), onClick = {
                        scope.launch { busy = true
                            msg = "Automatic clear starting: app → Storage → Clear cache, app after app. Do not touch the screen. Stop is in the notification."
                            val out = defaultAutoClear(ctx, topApps) { d, tot, label, freed ->
                                scope.launch { msg = "Automatic clear $d/$tot • $label • freed ${fmt(freed)} so far" }
                            }
                            val r = out.result
                            when {
                                r != null -> {
                                    Prefs.addCleaned(ctx, r.freedMeasured)
                                    Prefs.setLastClean(ctx, System.currentTimeMillis())
                                    msg = (if (r.stopped) "Automatic clear stopped. " else "Automatic clear done. ") +
                                        "${r.done}/${r.total} apps cleared, ${r.skipped} skipped. " +
                                        "Freed ${fmt(r.freedMeasured)} measured. Clear storage was never tapped." +
                                        if (r.stopped) " Resume the rest in Apps." else ""
                                }
                                out.needsSetup != null -> {
                                    msg = out.message.ifEmpty {
                                        "One Shizuku step is needed for hands-free automatic clear."
                                    }
                                    setupState = out.needsSetup
                                }
                                else -> msg = out.message
                            }
                            busy = false; refresh++
                            CleanWidgetProvider.refreshAll(ctx) }
                    }) { Text(if (busy) "Clearing automatically…" else "Clear cache automatically", fontWeight = FontWeight.Bold) }
                    Text("Default: opens each app → Storage → Clear cache by itself (Shizuku/root). " +
                        "Stop, Pause and Skip stay in the notification.",
                        style = MaterialTheme.typography.bodySmall)
                    if (busy) AutoTouchControls { msg = it }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                        scope.launch { busy = true
                            msg = "Quick trim clearing…"
                            val r = quickAutoClear(ctx, allowShizukuPrompt = true)
                            Prefs.addCleaned(ctx, r.freedMeasured)
                            Prefs.setLastClean(ctx, System.currentTimeMillis())
                            msg = when (r.method) {
                                "root" -> "Quick trim done (root). Freed ${fmt(r.freedMeasured)} measured."
                                "shizuku" -> "Quick trim done (Shizuku). Freed ${fmt(r.freedMeasured)} measured."
                                else -> "Own cache + junk cleared. Freed ${fmt(r.freedMeasured)} measured. " +
                                    "For every app, use the automatic button above (Shizuku step) or guided clear."
                            }
                            busy = false; refresh++
                            CleanWidgetProvider.refreshAll(ctx) }
                    }) { Text("Quick trim (no screen tapping)") }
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
            var shizukuTick by remember { mutableIntStateOf(0) }
            val state = remember(shizukuTick, refresh) { shizukuState(ctx) }
            InfoCard("Shizuku — automatic cache clear without root",
                when (state) {
                    ShizukuState.READY -> "Shizuku is ready. The quick button above and the schedule clear every app's cache automatically through Shizuku. Apps tab also has auto-touch clear (the phone taps Storage → Clear cache itself)."
                    ShizukuState.NEED_PERMISSION -> "Shizuku is running. Tap Allow once, then cache clears automatically — no app-by-app tapping."
                    ShizukuState.NOT_RUNNING -> "Shizuku is installed but not running. Step: open Shizuku, tap Start (wireless debugging), come back, tap Clear cache automatically, Allow once."
                    ShizukuState.NOT_INSTALLED -> "Step: install Shizuku (free), open it and Start it (wireless debugging), come back, tap Clear cache automatically, Allow once. After that, one tap clears app → Storage → Clear cache by itself, without root."
                },
                when (state) {
                    ShizukuState.NEED_PERMISSION -> "Allow Shizuku"
                    ShizukuState.NOT_RUNNING -> "Open Shizuku — Start it"
                    ShizukuState.NOT_INSTALLED -> "Install Shizuku (free)"
                    else -> null
                }) {
                if (state == ShizukuState.NEED_PERMISSION) {
                    scope.launch {
                        if (requestShizukuPermission()) {
                            Prefs.setShizukuTrim(ctx, true)
                            msg = "Shizuku allowed. Automatic cache clear is ready — tap the quick button."
                        } else msg = "Shizuku permission was not allowed."
                        shizukuTick++
                    }
                } else if (state == ShizukuState.NOT_INSTALLED) {
                    installShizuku(ctx)
                } else {
                    openShizuku(ctx)
                }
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


/** Real app / installation-package icon, drawn from the actual package. */
@Composable
fun AppIcon(pkg: String? = null, apkFile: java.io.File? = null, label: String = "?") {
    val ctx = LocalContext.current
    val bmp = remember(pkg, apkFile?.absolutePath) {
        runCatching {
            val pm = ctx.packageManager
            val drawable = when {
                pkg != null -> pm.getApplicationIcon(pkg)
                apkFile != null -> {
                    val pi = pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
                    val ai = pi?.applicationInfo
                    if (ai != null) {
                        ai.sourceDir = apkFile.absolutePath
                        ai.publicSourceDir = apkFile.absolutePath
                        ai.loadIcon(pm)
                    } else null
                }
                else -> null
            } ?: return@runCatching null
            val b = android.graphics.Bitmap.createBitmap(112, 112, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(b)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            b
        }.getOrNull()
    }
    if (bmp != null) {
        Image(bmp.asImageBitmap(), label, Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Crop)
    } else {
        Surface(Modifier.size(44.dp), shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer) {
            Box(contentAlignment = Alignment.Center) {
                Text(label.take(1).uppercase(), fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

/** Junk-size ring (own design): arc is the real share of used storage. */
@Composable
fun JunkRing(sizeBytes: Long, usedBytes: Long) {
    val frac = if (usedBytes > 0) (sizeBytes.toFloat() / usedBytes).coerceIn(0f, 1f) else 0f
    val arc = MaterialTheme.colorScheme.tertiary
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.size(148.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 16.dp.toPx()
            drawArc(track, -90f, 360f, false, Offset(stroke / 2, stroke / 2),
                Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round))
            if (frac > 0f) drawArc(arc, -90f, 360f * frac, false, Offset(stroke / 2, stroke / 2),
                Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val text = fmt(sizeBytes)
            Text(text.substringBeforeLast(" "), style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold)
            Text(text.substringAfterLast(" ", ""), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Segmented storage bar: each segment is a real measured category. */
@Composable
fun SegmentedBar(segments: List<Pair<Long, Color>>, total: Long) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(50))) {
        drawRect(track)
        if (total > 0) {
            var x = 0f
            for ((size, color) in segments) {
                if (size <= 0) continue
                val w = (size.toFloat() / total * this.size.width).coerceAtMost(this.size.width - x)
                if (w <= 0f) break
                drawRect(color, Offset(x, 0f), Size(w, this.size.height))
                x += w
            }
        }
    }
}

/**
 * Guided cache-clear resume handling, shared by Junk (Safe to Clean) and
 * Apps: on return from App info, measure the real freed cache and open
 * the next selected app.
 */
@Composable
fun GuidedResumeEffect(onMsg: (String) -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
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
                        onMsg("All app cache clear finished. Real freed: ${fmt(totalFreed)}.")
                        onDone()
                        CleanWidgetProvider.refreshAll(ctx)
                    } else {
                        onMsg("Cleaning ${next.label} (${nextIdx + 1}/${items.size})…")
                        GuidedClean.markOpened(ctx)
                        openAppInfo(ctx, next.pkg)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

@Composable
fun JunkTab(goApps: () -> Unit = {}) {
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
    // Clean up / Safe to Clean / Storage views (screenshot behaviour, own design)
    var view by remember { mutableStateOf("cleanup") } // cleanup | safe | storage | tools
    var apps by remember { mutableStateOf<List<AppCache>?>(null) }
    var systemUsed by remember { mutableLongStateOf(-2L) }
    val safeSelected = remember { mutableStateMapOf<String, Boolean>() }
    var confirmSafe by remember { mutableStateOf(false) }
    var expandCache by remember { mutableStateOf(true) }
    var expandApk by remember { mutableStateOf(true) }
    var expandOther by remember { mutableStateOf(false) }
    val expandedApps = remember { mutableStateMapOf<String, Boolean>() }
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

    // ---- Safe to Clean derived data (real cache + real files only) ----
    val storageJ = remember { runCatching { storageInfo() }.getOrDefault(StorageInfo(0, 0)) }
    val cacheAppsSafe = (apps ?: emptyList()).filter { it.cache > 0 }.sortedByDescending { it.cache }
    val apkFiles = (result?.junk ?: emptyList()).filter { it.kind == JunkKind.APK }
    val otherSafe = (result?.junk ?: emptyList())
        .filter { it.kind == JunkKind.TEMP || it.kind == JunkKind.THUMBNAIL || it.kind == JunkKind.EMPTY }
    val cacheJunkTotal = cacheAppsSafe.sumOf { it.cache }
    val apkTotal = apkFiles.sumOf { it.size }
    val otherSafeTotal = otherSafe.sumOf { it.size }
    val safeTotal = cacheJunkTotal + apkTotal + otherSafeTotal
    val selCacheApps = cacheAppsSafe.filter { safeSelected["app:" + it.pkg] == true }
    val selSafeFiles = (apkFiles + otherSafe).filter { safeSelected["file:" + it.file.absolutePath] == true }
    val selSafeTotal = selCacheApps.sumOf { it.cache } + selSafeFiles.sumOf { it.size }
    val scannedYet = result != null || apps != null

    fun selectAllSafe(cacheList: List<AppCache>?, res: ScanResult?) {
        safeSelected.clear()
        (cacheList ?: emptyList()).filter { it.cache > 0 }
            .forEach { safeSelected["app:" + it.pkg] = true }
        (res?.junk ?: emptyList())
            .filter { it.kind == JunkKind.APK || it.kind == JunkKind.TEMP ||
                it.kind == JunkKind.THUMBNAIL || it.kind == JunkKind.EMPTY }
            .forEach { safeSelected["file:" + it.file.absolutePath] = true }
    }

    fun startScan() {
        if (busy) return
        busy = true; scannedSoFar = 0
        scope.launch {
            if (hasUsageAccess(ctx)) apps = withContext(Dispatchers.IO) { appCaches(ctx) }
            systemUsed = withContext(Dispatchers.IO) { systemPartitionUsed() }
            if (allFiles) result = withContext(Dispatchers.IO) { scanJunk { n -> scannedSoFar = n } }
            selectAllSafe(apps, result)
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        if ((allFiles || hasUsageAccess(ctx)) && result == null && apps == null) startScan()
    }
    GuidedResumeEffect(onMsg = { msg = it }, onDone = { startScan() })

    if (confirmSafe) AlertDialog(
        onDismissRequest = { confirmSafe = false },
        title = { Text("Clear ${fmt(selSafeTotal)}?") },
        text = {
            Text(
                buildString {
                    if (selSafeFiles.isNotEmpty())
                        append("${selSafeFiles.size} selected files (${fmt(selSafeFiles.sumOf { it.size })}) will be deleted. Deleted files cannot come back.\n\n")
                    if (selCacheApps.isNotEmpty())
                        append("${selCacheApps.size} apps' cache (${fmt(selCacheApps.sumOf { it.cache })}): Android does not let Clean Rock clear other apps' cache directly, so Clean Rock opens each selected app one by one — you tap Storage, then Clear cache (never Clear storage), come back, and the next app opens by itself. The real freed size is measured.\n\n")
                    append("Only ticked items are touched.")
                }
            )
        },
        confirmButton = { TextButton(onClick = {
            confirmSafe = false; busy = true
            val filesToDelete = selSafeFiles
            val queue = selCacheApps.map { GuidedClean.Item(it.pkg, it.label, it.cache) }
            scope.launch {
                var freed = 0L; var failed = 0
                withContext(Dispatchers.IO) {
                    filesToDelete.forEach { val l = it.size; if (it.file.delete()) freed += l else failed++ }
                }
                if (freed > 0) {
                    Prefs.addCleaned(ctx, freed); Prefs.setLastClean(ctx, System.currentTimeMillis())
                }
                busy = false
                msg = when {
                    queue.isNotEmpty() && freed > 0 -> "Deleted files freed ${fmt(freed)}. Now cleaning ${queue[0].label} (1/${queue.size})…"
                    queue.isNotEmpty() -> "Cleaning ${queue[0].label} (1/${queue.size})…"
                    else -> "Freed ${fmt(freed)}" + if (failed > 0) " ($failed could not be deleted)" else ""
                }
                CleanWidgetProvider.refreshAll(ctx)
                if (queue.isNotEmpty()) {
                    GuidedClean.start(ctx, queue)
                    GuidedClean.markOpened(ctx)
                    openAppInfo(ctx, queue[0].pkg)
                } else startScan()
            }
        }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirmSafe = false }) { Text("Cancel") } }
    )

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

    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize().padding(bottom = if (view == "safe") 88.dp else 0.dp)) {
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
        item {
            LazyRow(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                items(listOf("cleanup" to "Clean up", "safe" to "Safe to Clean",
                    "storage" to "Storage", "tools" to "More tools")) { (v, label) ->
                    FilterChip(view == v, { view = v }, { Text(label) })
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
        if (view == "cleanup") {
            item {
                if (!hasUsageAccess(ctx)) InfoCard("Usage access needed for cache junk",
                    "Per-app cache sizes (Cache Junk) need Usage access. Turn it on for Clean Rock, then come back and scan.",
                    "Open Usage access") { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(32.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Junk files\ndetected", style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    when {
                                        busy -> "Scanning real cache and files… $scannedSoFar files so far"
                                        scannedYet -> "${fmt(safeTotal)} safe to clean\nCache junk ${fmt(cacheJunkTotal)} • Installation packages ${fmt(apkTotal)}" +
                                            if (otherSafeTotal > 0) " • Other safe junk ${fmt(otherSafeTotal)}" else ""
                                        else -> "Scan to detect real cache junk and installation packages."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(onClick = { view = "safe" }) {
                                    Text("View details")
                                    Icon(Icons.Default.KeyboardArrowRight, null)
                                }
                            }
                            JunkRing(safeTotal, storageJ.used)
                        }
                        Spacer(Modifier.height(16.dp))
                        Button(enabled = !busy && (selSafeTotal > 0 || !scannedYet),
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            onClick = { if (!scannedYet) startScan() else confirmSafe = true }) {
                            Text(when {
                                busy -> "Scanning…"
                                !scannedYet -> "Scan for junk"
                                else -> "Clean ${fmt(selSafeTotal)}"
                            }, style = MaterialTheme.typography.titleMedium)
                        }
                        if (scannedYet && selSafeTotal < safeTotal) Text(
                            "${fmt(selSafeTotal)} of ${fmt(safeTotal)} selected in Safe to Clean",
                            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                Card(onClick = { view = "storage" },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(28.dp)) {
                    Column(Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Storage space", Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("${fmt(storageJ.used)} of ${fmt(storageJ.total)} used",
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(12.dp))
                        SegmentedBar(listOf(
                            (apps?.sumOf { it.total } ?: 0L) to MaterialTheme.colorScheme.primary,
                            (result?.scannedBytes ?: 0L) to MaterialTheme.colorScheme.tertiary
                        ), storageJ.total)
                        Spacer(Modifier.height(8.dp))
                        Text("${fmt(storageJ.free)} free (${pct(storageJ.free, storageJ.total)}%) • Tap for Apps, Images, Videos and more",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
        if (view == "safe") {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text("Safe to Clean", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("${fmt(selSafeTotal)} selected / Total ${fmt(safeTotal)}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (busy) Text("Scanning… $scannedSoFar files so far")
                    if (!scannedYet && !busy) {
                        Spacer(Modifier.height(8.dp))
                        Button(enabled = allFiles || hasUsageAccess(ctx), onClick = { startScan() }) { Text("Scan") }
                    }
                    Row(Modifier.padding(top = 8.dp)) {
                        OutlinedButton(onClick = { selectAllSafe(apps, result) }) { Text("Select all") }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { safeSelected.clear() }) { Text("Clear selection") }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { startScan() }, enabled = !busy) { Text("Rescan") }
                    }
                }
            }
            item {
                val apkInfos = remember(result) {
                    apkFiles.associate { it.file.absolutePath to apkInfo(ctx, it.file) }
                }
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(28.dp)) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        // ---- Cache Junk group ----
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Surface(Modifier.size(44.dp), shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Cache Junk", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text("${fmt(cacheJunkTotal)} • ${cacheAppsSafe.size} apps",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { expandCache = !expandCache }) {
                                Icon(if (expandCache) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    if (expandCache) "Collapse cache junk" else "Expand cache junk")
                            }
                            Checkbox(
                                checked = cacheAppsSafe.isNotEmpty() && selCacheApps.size == cacheAppsSafe.size,
                                onCheckedChange = { on -> cacheAppsSafe.forEach { safeSelected["app:" + it.pkg] = on } })
                        }
                        if (expandCache) {
                            if (apps == null) Text(
                                if (hasUsageAccess(ctx)) "Scanning app cache…"
                                else "Usage access is off, so per-app cache cannot be shown.",
                                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.bodySmall)
                            cacheAppsSafe.take(30).forEach { a ->
                                val key = "app:" + a.pkg
                                Column {
                                    Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        AppIcon(pkg = a.pkg, label = a.label)
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(a.label, maxLines = 1, fontWeight = FontWeight.SemiBold)
                                            Text(fmt(a.cache), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        IconButton(onClick = { expandedApps[a.pkg] = expandedApps[a.pkg] != true }) {
                                            Icon(if (expandedApps[a.pkg] == true) Icons.Default.KeyboardArrowUp
                                                else Icons.Default.KeyboardArrowDown, "Details for ${a.label}")
                                        }
                                        Checkbox(safeSelected[key] == true, { safeSelected[key] = it })
                                    }
                                    if (expandedApps[a.pkg] == true) Row(
                                        Modifier.fillMaxWidth().padding(start = 84.dp, end = 16.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text("System Cache", fontWeight = FontWeight.Medium)
                                            Text("${fmt(a.cache)}  Cleanup recommended",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Checkbox(safeSelected[key] == true, { safeSelected[key] = it })
                                    }
                                }
                            }
                            if (cacheAppsSafe.size > 30) Text(
                                "…and ${cacheAppsSafe.size - 30} more apps with cache (included in the total and selection)",
                                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        // ---- Installation packages group ----
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Surface(Modifier.size(44.dp), shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.List, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Installation packages", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text("${fmt(apkTotal)} • ${apkFiles.size} packages",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { expandApk = !expandApk }) {
                                Icon(if (expandApk) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    if (expandApk) "Collapse installation packages" else "Expand installation packages")
                            }
                            Checkbox(
                                checked = apkFiles.isNotEmpty() &&
                                    apkFiles.all { safeSelected["file:" + it.file.absolutePath] == true },
                                onCheckedChange = { on -> apkFiles.forEach { safeSelected["file:" + it.file.absolutePath] = on } })
                        }
                        if (expandApk) {
                            if (result == null) Text(
                                if (allFiles) "Scanning installation packages…"
                                else "All-files access is off, so installation packages cannot be shown.",
                                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.bodySmall)
                            apkFiles.forEach { j ->
                                val info = apkInfos[j.file.absolutePath]
                                Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    AppIcon(apkFile = j.file, label = info?.label ?: j.file.name)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(info?.label ?: j.file.name, maxLines = 1, fontWeight = FontWeight.SemiBold)
                                        Text(fmt(j.size) + (info?.version?.takeIf { it.isNotEmpty() }?.let { " • v$it" } ?: "") +
                                            " • ${j.file.name}", maxLines = 1,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Checkbox(safeSelected["file:" + j.file.absolutePath] == true,
                                        { safeSelected["file:" + j.file.absolutePath] = it })
                                }
                            }
                        }
                        if (otherSafe.isNotEmpty()) {
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Surface(Modifier.size(44.dp), shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.Refresh, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Temp & thumbnails", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Text("${fmt(otherSafeTotal)} • ${otherSafe.size} items",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { expandOther = !expandOther }) {
                                    Icon(if (expandOther) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                        if (expandOther) "Collapse temp files" else "Expand temp files")
                                }
                                Checkbox(
                                    checked = otherSafe.all { safeSelected["file:" + it.file.absolutePath] == true },
                                    onCheckedChange = { on -> otherSafe.forEach { safeSelected["file:" + it.file.absolutePath] = on } })
                            }
                            if (expandOther) otherSafe.take(30).forEach { j ->
                                Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(j.file.name, maxLines = 1)
                                        Text("${j.kind.name} • ${fmt(j.size)}", style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Checkbox(safeSelected["file:" + j.file.absolutePath] == true,
                                        { safeSelected["file:" + j.file.absolutePath] = it })
                                }
                            }
                        }
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text("Ticked files are deleted after you confirm. Ticked app cache is cleared " +
                        "app by app with the guided clear (Android blocks direct clearing), " +
                        "or all at once on a rooted phone from the Apps tab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
        if (view == "storage") {
            item {
                val catMap = result?.categories?.associate { it.name to it.size } ?: emptyMap()
                fun cat(name: String): Long? = if (result == null) null else (catMap[name] ?: 0L)
                val appsTotal: Long? = apps?.sumOf { it.total }
                val otherUser: Long? = if (result != null && apps != null)
                    (storageJ.used - (appsTotal ?: 0L) - (result?.scannedBytes ?: 0L)).coerceAtLeast(0) else null
                val palette = listOf(
                    Color(0xFF3B5BFF), Color(0xFF00A6C8), Color(0xFF7C4DFF), Color(0xFFB388FF),
                    Color(0xFF00A651), Color(0xFFFFB300), Color(0xFFFF7A1A), Color(0xFFFF5252),
                    Color(0xFF5C6BC0), Color(0xFF90A4AE))
                // name, real size (null = Android does not provide it), tap action
                val userRows: List<Triple<String, Long?, String?>> = listOf(
                    Triple("Apps", appsTotal, "apps"),
                    Triple("Images", cat("Images"), "images"),
                    Triple("Videos", cat("Videos"), "tools"),
                    Triple("Audio", cat("Audio"), "tools"),
                    Triple("Documents", cat("Documents"), "tools"),
                    Triple("APKs", cat("APKs"), "safe"),
                    Triple("Archives", cat("Archives"), "tools"),
                    Triple("Recently deleted", cat("Recently deleted"), "tools"),
                    Triple("Other files", cat("Other"), "tools"),
                    Triple("Other user data", otherUser, null)
                )
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text("Storage", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(fmt(storageJ.used), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Text("| ${fmt(storageJ.total)}", style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 6.dp))
                    }
                    Text("${pct(storageJ.used, storageJ.total)}% used • ${fmt(storageJ.free)} free",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    SegmentedBar(userRows.mapIndexed { i, row -> (row.second ?: 0L) to palette[i % palette.size] },
                        storageJ.used)
                    if (busy) Text("Scanning… $scannedSoFar files so far", Modifier.padding(top = 8.dp))
                    if (!scannedYet && !busy) {
                        Spacer(Modifier.height(8.dp))
                        Button(enabled = allFiles || hasUsageAccess(ctx), onClick = { startScan() }) { Text("Scan storage") }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("User data", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp)) {
                        Column(Modifier.padding(vertical = 6.dp)) {
                            userRows.forEachIndexed { i, (name, size, action) ->
                                Row(Modifier.fillMaxWidth()
                                    .then(if (action != null) Modifier.clickable {
                                        when (action) {
                                            "apps" -> goApps()
                                            "images" -> { mode = "images"; view = "tools" }
                                            "safe" -> view = "safe"
                                            else -> { mode = "junk"; view = "tools" }
                                        }
                                    } else Modifier)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(12.dp).clip(RoundedCornerShape(50))
                                        .background(palette[i % palette.size]))
                                    Spacer(Modifier.width(14.dp))
                                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                    Text(if (size == null) "Not provided" else fmt(size),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (size != null && storageJ.used > 0) Text(
                                        "  ${pct(size, storageJ.used)}%",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (action != null) Icon(Icons.Default.KeyboardArrowRight, "Open $name",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (i < userRows.lastIndex)
                                    HorizontalDivider(Modifier.padding(start = 42.dp, end = 16.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("System data", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp)) {
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(12.dp).clip(RoundedCornerShape(50))
                                    .background(Color(0xFF90A4AE)))
                                Spacer(Modifier.width(14.dp))
                                Text("System", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                Text(when {
                                    systemUsed == -2L -> "Measuring…"
                                    systemUsed < 0 -> "Not provided by Android"
                                    else -> fmt(systemUsed)
                                }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider(Modifier.padding(start = 42.dp, end = 16.dp))
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(12.dp).clip(RoundedCornerShape(50))
                                    .background(Color(0xFFB0BEC5)))
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Other", style = MaterialTheme.typography.bodyLarge)
                                    Text("Remaining used space not in the measured categories above",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(if (otherUser == null) "Not provided" else fmt(otherUser),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Measured for real: Apps from Android storage stats, file categories from the " +
                        "shared-storage scan, System from the system partitions. Other user data / Other is " +
                        "the calculated remainder, so categories can overlap a little with app data. " +
                        "Nothing here is a made-up number.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(16.dp))
                    Button(modifier = Modifier.fillMaxWidth().height(56.dp),
                        onClick = { view = "safe" }) {
                        Text("Clean up", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
        if (view == "tools") {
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
    if (view == "safe") {
        Button(enabled = !busy && selSafeTotal > 0,
            modifier = Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).height(56.dp),
            onClick = { confirmSafe = true }) {
            Text("Clear ${fmt(selSafeTotal)}", style = MaterialTheme.typography.titleMedium)
        }
    }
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
    var setupState by remember { mutableStateOf<ShizukuState?>(null) }
    var excludeTick by remember { mutableIntStateOf(0) }
    val access = hasUsageAccess(ctx)
    val storage = remember { runCatching { storageInfo() }.getOrDefault(StorageInfo(0, 0)) }

    fun load() {
        busy = true
        scope.launch {
            apps = withContext(Dispatchers.IO) { runCatching { appCaches(ctx) }.getOrDefault(emptyList()) }
            today = withContext(Dispatchers.IO) { runCatching { todayUsage(ctx) }.getOrDefault(emptyMap()) }
            busy = false
        }
    }
    LaunchedEffect(Unit) { if (access && apps == null) load() }

    GuidedResumeEffect(onMsg = { msg = it; guidedTick++ }, onDone = { guidedTick++; load() })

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
    setupState?.let { st ->
        ShizukuSetupDialog(st, onDismiss = { setupState = null },
            onGuided = { confirmGuided = true })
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
                        Button(enabled = !busy && cacheApps.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth().height(52.dp), onClick = {
                            scope.launch { busy = true
                                msg = "Automatic clear starting: app → Storage → Clear cache, app after app. Do not touch the screen. Stop is in the notification."
                                val out = defaultAutoClear(ctx, cacheApps) { d, tot, label, freed ->
                                    scope.launch { msg = "Automatic clear $d/$tot • $label • freed ${fmt(freed)} so far" }
                                }
                                val r = out.result
                                when {
                                    r != null -> {
                                        Prefs.addCleaned(ctx, r.freedMeasured)
                                        Prefs.setLastClean(ctx, System.currentTimeMillis())
                                        msg = (if (r.stopped) "Automatic clear stopped. " else "Automatic clear done. ") +
                                            "${r.done}/${r.total} apps cleared, ${r.skipped} skipped. " +
                                            "Freed ${fmt(r.freedMeasured)} measured. Clear storage was never tapped."
                                    }
                                    out.needsSetup != null -> {
                                        msg = out.message.ifEmpty {
                                            "One Shizuku step is needed for hands-free automatic clear."
                                        }
                                        setupState = out.needsSetup
                                    }
                                    else -> msg = out.message
                                }
                                busy = false; load() }
                        }) { Text("Clear cache automatically", fontWeight = FontWeight.Bold) }
                        Text("Default flow: each app opens, Storage opens, Clear cache is tapped by the phone itself. " +
                            "Excluded apps are skipped. Stop / Pause / Skip are in the notification and below.",
                            style = MaterialTheme.typography.bodySmall)
                        if (busy) AutoTouchControls { msg = it }
                        val resumePkgs = remember(guidedTick, apps) { Prefs.resumeQueue(ctx) }
                        if (!busy && resumePkgs.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                                scope.launch { busy = true
                                    val byPkg = (apps ?: withContext(Dispatchers.IO) { appCaches(ctx) })
                                        .associateBy { it.pkg }
                                    val queue = resumePkgs.mapNotNull { byPkg[it] }
                                        .filter { it.cache > 0 }
                                    if (queue.isEmpty()) {
                                        Prefs.setResumeQueue(ctx, emptyList())
                                        msg = "Nothing left to resume — those caches are already clear."
                                        busy = false
                                    } else {
                                        msg = "Resuming automatic clear (${queue.size} apps left)…"
                                        val out = defaultAutoClear(ctx, queue) { d, tot, label, freed ->
                                            scope.launch { msg = "Automatic clear $d/$tot • $label • freed ${fmt(freed)} so far" }
                                        }
                                        val r = out.result
                                        when {
                                            r != null -> {
                                                Prefs.addCleaned(ctx, r.freedMeasured)
                                                msg = (if (r.stopped) "Stopped again. " else "Resume done. ") +
                                                    "${r.done}/${r.total} apps cleared. Freed ${fmt(r.freedMeasured)} measured."
                                            }
                                            out.needsSetup != null -> setupState = out.needsSetup
                                            else -> msg = out.message
                                        }
                                        busy = false; guidedTick++; load()
                                    }
                                }
                            }) { Text("Resume automatic clear (${resumePkgs.size} apps left)") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                            scope.launch { busy = true
                                msg = "Quick trim clearing…"
                                val r = quickAutoClear(ctx, allowShizukuPrompt = true)
                                Prefs.addCleaned(ctx, r.freedMeasured)
                                Prefs.setLastClean(ctx, System.currentTimeMillis())
                                msg = when (r.method) {
                                    "root" -> "Quick trim done (root). Freed ${fmt(r.freedMeasured)} measured."
                                    "shizuku" -> "Quick trim done (Shizuku). Freed ${fmt(r.freedMeasured)} measured."
                                    else -> "Own cache + junk cleared (${fmt(r.freedMeasured)}). " +
                                        "For every app, use the automatic button above (Shizuku step) or guided clear below."
                                }
                                busy = false; load() }
                        }) { Text("Quick trim (no screen tapping)") }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(enabled = cacheApps.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { confirmGuided = true }) {
                            Text("Guided clear (you tap Clear cache)")
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("Android gives no normal app a direct button for other apps' cache. " +
                            "Hands-free taps need Shizuku (free, no root) or root; the accessibility way " +
                            "made Play Protect block installing Clean Rock, so it is not used. " +
                            "Only Clear cache is ever tapped — never Clear storage.",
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
                            @Suppress("UNUSED_EXPRESSION") excludeTick
                            val excluded = a.pkg in Prefs.excluded(ctx)
                            TextButton(onClick = {
                                Prefs.setExcluded(ctx, a.pkg, !excluded); excludeTick++
                                msg = if (!excluded) "${a.label} excluded from automatic clear."
                                      else "${a.label} included in automatic clear again."
                            }) { Text(if (excluded) "Excluded — include" else "Exclude") }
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
                "With root or Shizuku ready it also trims every app's cache automatically. Without them Android does not allow background clearing of other apps' cache — " +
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
                    Spacer(Modifier.height(8.dp))
                    var shizukuTrim by remember { mutableStateOf(Prefs.shizukuTrim(ctx)) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Shizuku: trim all app caches")
                            Text("Automatic all-app cache clear without root. Shizuku must be running and Clean Rock allowed in it.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(shizukuTrim, { shizukuTrim = it; Prefs.setShizukuTrim(ctx, it) })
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
