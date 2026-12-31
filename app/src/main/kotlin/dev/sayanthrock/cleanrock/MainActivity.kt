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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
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
import kotlinx.coroutines.Dispatchers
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
    MaterialTheme(colorScheme = scheme) {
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
    Scaffold(
        topBar = { TopAppBar(title = { Text("Clean Rock", fontWeight = FontWeight.Bold) }) },
        bottomBar = {
            NavigationBar {
                listOf("Home" to Icons.Default.Home, "Junk" to Icons.Default.Delete,
                    "Apps" to Icons.Default.List, "Auto" to Icons.Default.DateRange).forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i },
                        icon = { Icon(icon, label) }, label = { Text(label) })
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad)) {
            when (tab) { 0 -> HomeTab(); 1 -> JunkTab(); 2 -> AppsTab(); else -> AutoTab() }
        }
    }
}

@Composable
fun Ring(pct: Int, label: String, sub: String) {
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.size(180.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 18.dp.toPx()
            drawArc(track, -90f, 360f, false, Offset(stroke / 2, stroke / 2),
                Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(primary, -90f, 360f * pct / 100f, false, Offset(stroke / 2, stroke / 2),
                Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$pct%", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(sub, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun InfoCard(title: String, body: String, button: String? = null, onClick: (() -> Unit)? = null) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp)); Text(body, style = MaterialTheme.typography.bodyMedium)
            if (button != null && onClick != null) {
                Spacer(Modifier.height(8.dp)); Button(onClick = onClick) { Text(button) }
            }
        }
    }
}

@Composable
fun HomeTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val storage = remember(refresh) { runCatching { storageInfo() }.getOrDefault(StorageInfo(0, 0)) }
    val ownCache = remember(refresh) { runCatching { ownCacheSize(ctx) }.getOrDefault(0L) }
    val ram = remember(refresh) {
        runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi); mi
        }.getOrDefault(ActivityManager.MemoryInfo())
    }
    val ramPct = if (ram.totalMem > 0) ((ram.totalMem - ram.availMem) * 100 / ram.totalMem).toInt() else 0
    LazyColumn(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        item {
            Spacer(Modifier.height(16.dp))
            Ring(storage.usedPct, "Storage used", "${fmt(storage.free)} free")
            Text("${fmt(storage.used)} / ${fmt(storage.total)}", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            if (busy) CircularProgressIndicator()
            if (msg.isNotEmpty()) Text(msg, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.primary)
        }
        item {
            InfoCard("Clean Rock cache — ${fmt(ownCache)}",
                "This app's own cache. Clearing it is always allowed and real.",
                "Clear now") {
                scope.launch { busy = true
                    val freed = withContext(Dispatchers.IO) { cleanOwnCache(ctx) }
                    Prefs.addCleaned(ctx, freed); Prefs.setLastClean(ctx, System.currentTimeMillis())
                    msg = "Freed ${fmt(freed)}"; busy = false; refresh++ }
            }
        }
        item {
            InfoCard("RAM — $ramPct% used",
                "${fmt(ram.totalMem - ram.availMem)} used of ${fmt(ram.totalMem)}. Android manages RAM itself; fake RAM boosters do not help, so Clean Rock does not kill apps.")
        }
        item {
            var rootMsg by remember { mutableStateOf("") }
            InfoCard("Root cache clear (all apps)",
                "With root, Android's own pm trim-caches clears every app's cache for real. Without root Android blocks other apps' cache — no app can honestly do it." +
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
                if (shizuku) "Shizuku is installed. Open it and start the service; per-app cache clear still needs each app's App info screen on stock Android."
                else "Shizuku is not installed. It can help advanced tools, but Android still does not give a normal cache-clear API for other apps.",
                if (shizuku) "Open Shizuku" else null) {
                ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { ctx.startActivity(it) }
            }
        }
        item {
            val last = Prefs.lastClean(ctx)
            InfoCard("Cleaned so far",
                "Total freed by Clean Rock: ${fmt(Prefs.totalCleaned(ctx))}" +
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
    var msg by remember { mutableStateOf("") }
    var showDups by remember { mutableStateOf(false) }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    var confirm by remember { mutableStateOf(false) }
    val allFiles = Environment.isExternalStorageManager()
    val list = (if (showDups) result?.duplicates else result?.junk) ?: emptyList()
    val selItems = list.filter { selected[it.file.absolutePath] == true }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Delete ${selItems.size} files?") },
        text = { Text("This frees ${fmt(selItems.sumOf { it.size })}. Deleted files cannot come back. Check the list first.") },
        confirmButton = { TextButton(onClick = {
            confirm = false; busy = true
            scope.launch {
                var freed = 0L; var failed = 0
                withContext(Dispatchers.IO) { selItems.forEach { val l = it.size; if (it.file.delete()) freed += l else failed++ } }
                Prefs.addCleaned(ctx, freed)
                msg = "Freed ${fmt(freed)}" + if (failed > 0) " ($failed could not be deleted)" else ""
                selected.clear(); busy = false
                result = withContext(Dispatchers.IO) { scanJunk() }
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
                    busy = true; selected.clear()
                    scope.launch { result = withContext(Dispatchers.IO) { scanJunk() }; busy = false }
                }) { Icon(Icons.Default.Search, null); Spacer(Modifier.width(6.dp)); Text("Scan") }
                Spacer(Modifier.width(12.dp))
                if (busy) CircularProgressIndicator(Modifier.size(24.dp))
                else result?.let { Text("Scanned ${it.scanned} files") }
            }
            if (msg.isNotEmpty()) Text(msg, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.primary)
            Row(Modifier.padding(horizontal = 16.dp)) {
                FilterChip(!showDups, { showDups = false }, { Text("Junk & large") })
                Spacer(Modifier.width(8.dp))
                FilterChip(showDups, { showDups = true }, { Text("Duplicates") })
            }
            result?.let {
                val total = (if (showDups) it.duplicates else it.junk).sumOf { j -> j.size }
                Text("${list.size} files • ${fmt(total)} • selected ${selItems.size} (${fmt(selItems.sumOf { j -> j.size })})",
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
                Column(Modifier.weight(1f)) {
                    Text(j.file.name, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                    Text("${j.kind.name} • ${j.file.parent ?: ""}", maxLines = 1,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(fmt(j.size), fontWeight = FontWeight.SemiBold)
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
    var busy by remember { mutableStateOf(false) }
    val access = hasUsageAccess(ctx)
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            if (!access) InfoCard("Usage access needed",
                "Android shows each app's real cache size only with Usage access. Turn it on for Clean Rock, then come back and tap Load.",
                "Open Usage access") { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            else InfoCard("App cache (real sizes)",
                "Tap an app to open its App info, then Storage → Clear cache. Android does not let any normal app clear another app's cache directly; root clear is on Home.")
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = access && !busy, onClick = {
                    busy = true; scope.launch { apps = withContext(Dispatchers.IO) { appCaches(ctx) }; busy = false }
                }) { Text("Load app cache") }
                Spacer(Modifier.width(12.dp))
                if (busy) CircularProgressIndicator(Modifier.size(24.dp))
                apps?.let { Text("${it.size} apps • ${fmt(it.sumOf { a -> a.cache })} cache") }
            }
        }
        items(apps ?: emptyList(), key = { it.pkg }) { a ->
            Card(onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + a.pkg)))
                }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(a.label, maxLines = 1, fontWeight = FontWeight.SemiBold)
                        Text("App ${fmt(a.appSize)} • Data ${fmt(a.data)}", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(fmt(a.cache), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun AutoTab() {
    val ctx = LocalContext.current
    var auto by remember { mutableStateOf(Prefs.auto(ctx)) }
    var days by remember { mutableIntStateOf(Prefs.intervalDays(ctx)) }
    var rootTrim by remember { mutableStateOf(Prefs.rootTrim(ctx)) }
    val (theme, setTheme) = LocalThemeState.current
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            InfoCard("Auto clean",
                "At 3 AM on the chosen schedule Clean Rock clears its own cache and safe junk only (temp, log and thumbnail files). APK, large and duplicate files are never auto-deleted. You get a notification with the real freed size.")
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Auto clean", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Switch(auto, { auto = it; Prefs.setAuto(ctx, it); AutoClean.schedule(ctx) })
                    }
                    Spacer(Modifier.height(8.dp))
                    Row {
                        FilterChip(days == 1, { days = 1; Prefs.setIntervalDays(ctx, 1); AutoClean.schedule(ctx) }, { Text("Every day") })
                        Spacer(Modifier.width(8.dp))
                        FilterChip(days == 7, { days = 7; Prefs.setIntervalDays(ctx, 7); AutoClean.schedule(ctx) }, { Text("Every week") })
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Root: trim all app caches")
                            Text("Only works on rooted phones.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(rootTrim, { rootTrim = it; Prefs.setRootTrim(ctx, it) })
                    }
                }
            }
            InfoCard("Theme", "Choose how Clean Rock looks.")
            Row(Modifier.padding(horizontal = 16.dp)) {
                listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (v, label) ->
                    FilterChip(theme == v, { setTheme(v) }, { Text(label) }); Spacer(Modifier.width(8.dp))
                }
            }
            InfoCard("About Clean Rock",
                "Version 1.0.2 • Made by Sayanth Rock\nReal cleaning only: no fake numbers, no fake RAM boost, nothing deleted without your selection and confirmation (auto clean touches safe junk only).",
                "GitHub — follow SayanthRock") {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/SayanthRock")))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
