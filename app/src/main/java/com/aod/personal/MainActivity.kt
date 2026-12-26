package com.aod.personal

import android.Manifest
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF6CC4FF), onPrimary = Color(0xFF00334D), primaryContainer = Color(0xFF004A6E), onPrimaryContainer = Color(0xFFCDE9FF),
                secondaryContainer = Color(0xFF1E4C6B), onSecondaryContainer = Color(0xFFD6EEFF),
                background = Color(0xFF0C1014), surface = Color(0xFF0C1014), surfaceVariant = Color(0xFF1A2128), onSurfaceVariant = Color(0xFFB6C4CF),
                surfaceContainer = Color(0xFF151B21), outline = Color(0xFF4A5963), outlineVariant = Color(0xFF2B353D)
            )) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        SettingsScreen()
                        Text(
                            "v${appVersion(this@MainActivity)}",
                            Modifier.align(Alignment.TopEnd).padding(16.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

private fun hasPerm(ctx: Context, p: String) = ctx.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED

private fun saveLogo(ctx: Context, uri: Uri) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
    val bmp = ctx.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return
    FileOutputStream(File(ctx.filesDir, "logo.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SettingsScreen() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    // Just after an update the AOD service and the helper services take a few seconds to come back, so the first check can be stale.
    // Re-run the checks by themselves: every second for a few seconds, then every 15 s while this screen is showing.
    LaunchedEffect(Unit) {
        repeat(8) { kotlinx.coroutines.delay(1000); tick++ }
        while (true) { kotlinx.coroutines.delay(15_000); tick++ }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            saveLogo(ctx, uri)
            Prefs.logoMode = 1
            tick++
        }
    }

    val checks = remember(tick) { Requirements.checks(ctx) }
    val missing = checks.filter { it.required && !it.ok }
    val ready = missing.isEmpty() // green only when EVERYTHING required is done, including the steps the user confirms by hand
    val canRun = missing.none { it.blocksService } // what actually stops the AOD: a missing permission, not an unconfirmed step
    val running = remember(tick) { AodService.running }

    var enabled by remember { mutableStateOf(Prefs.enabled) }
    var showBlocked by remember { mutableStateOf(false) }
    var statusOpen by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var openSec by remember { mutableStateOf<String?>(if (ready) null else "Setup checks") }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var showWeatherApp by remember { mutableStateOf(false) }

    // Never leave the AOD switched on if setup has broken (e.g. a permission revoked).
    LaunchedEffect(tick) {
        if (Prefs.enabled && !canRun) {
            Prefs.enabled = false
            enabled = false
            ctx.stopService(Intent(ctx, AodService::class.java))
        } else if (Prefs.enabled && canRun && !AodService.running) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, AodService::class.java))
        }
    }

    val checklist: LazyListScope.() -> Unit = {
        for ((level, title) in listOf(0 to "Required setup (this must all be done before setup shows green)", 1 to "Recommended", 2 to "Optional features")) {
            val group = checks.filter { it.level == level }
            if (group.isEmpty()) continue
            item { Header(title) }
            items(group) { c ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text((if (c.ok) "✅ " else if (c.required) "⛔ " else "⚠️ ") + c.title)
                        Text(c.why, style = MaterialTheme.typography.bodySmall)
                        if (!c.ok) c.steps.forEach { s ->
                            Text(s.text, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton({ ctx.startActivity(s.intent) }, Modifier.fillMaxWidth()) { Text(s.label) }
                        }
                    }
                    if (c.manualKey != null) Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (!c.ok && c.intents.isNotEmpty()) Button({
                            // Phone-maker settings pages differ between models: try each, ending with this app's own settings page.
                            for (i in c.intents) {
                                try {
                                    ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    break
                                } catch (e: Exception) {
                                }
                            }
                        }) { Text(c.fixLabel) }
                        OutlinedButton({
                            val key = c.manualKey
                            Prefs.confirmedSteps = if (c.ok) Prefs.confirmedSteps - key else Prefs.confirmedSteps + key
                            tick++
                        }) { Text(if (c.ok) "Undo" else "I've done this") }
                    } else if (!c.ok && (c.permission != null || c.intent != null)) Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Button({
                            if (c.permission != null) permLauncher.launch(c.permission) else ctx.startActivity(c.intent)
                        }) { Text(c.fixLabel) }
                    }
                }
            }
            if (level == 1) item {
                Text(
                    "Also check Settings → Security → Smart Lock and turn off On-body detection. Otherwise Android can keep the phone unlocked in your pocket. The app can't detect this setting.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }

    val sections = (if (ready) listOf<String>() else listOf("Setup checks")) + listOf("Clock", "Screen order", "Logo", "Info lines", "Notifications", "Behaviour", "Diagnostics") + (if (ready) listOf("Setup checks") else listOf())
    // Items before the first section: title, status, updates, enable, lock test, preview, jump menu, sticky preview.
    val prelude = 8
    LaunchedEffect(openSec) { openSec?.let { listState.animateScrollToItem(prelude + sections.indexOf(it)) } }
    var query by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("My AOD", style = MaterialTheme.typography.headlineMedium)
            }
        }
        // Search every setting: type "alarm" to see whether it is on, flip it there, or jump to where it lives.
        item {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Search settings (e.g. alarm, weather, swipe)") },
                leadingIcon = { Text("\uD83D\uDD0D") },
                trailingIcon = if (query.isNotEmpty()) ({ Text("\u2715", Modifier.clickable { query = "" }.padding(12.dp)) }) else null,
                shape = RoundedCornerShape(14.dp)
            )
        }
        if (query.isNotBlank()) {
            val words = query.trim().lowercase().split(Regex("\\s+"))
            val hits = SETTINGS_INDEX.filter { h -> words.all { w -> (h.label + " " + h.section).lowercase().contains(w) } }
            if (hits.isEmpty()) item { Text("Nothing matches \"${query.trim()}\".", style = MaterialTheme.typography.bodyMedium) }
            items(hits) { h ->
                var on by remember(h, tick, query) { mutableStateOf(h.state?.invoke() == "On") }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable { openSec = h.section; query = "" }.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(h.label.substringBefore(" (").substringBefore(": ").take(80), style = MaterialTheme.typography.bodyLarge)
                        Text(h.section + (h.state?.let { st -> val v = if (h.set != null) (if (on) "On" else "Off") else st(); if (v.isNotBlank()) " \u00B7 $v" else "" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (h.set != null) Switch(on, { on = it; h.set.invoke(it) }) else Text("Open \u203A", color = MaterialTheme.colorScheme.primary)
                }
            }
            return@LazyColumn
        }
        item {
            val (bg, head, body) = when {
                !canRun -> Triple(Color(0xFF5C1A1A), "⛔ AOD can't run yet", "Fix the ${missing.count { it.blocksService }} required item${if (missing.count { it.blocksService } == 1) "" else "s"} below. Until then it stays switched off.")
                !ready -> Triple(Color(0xFF5A4A16), "⚠️ Setup isn't finished: ${missing.size} step${if (missing.size == 1) "" else "s"} left", "The AOD can run, but your phone may stop it overnight until these are done. They're listed below.")
                !enabled -> Triple(Color(0xFF1F3D2B), "✅ All required checks passed", "Turn on \"Enable always-on display\" below.")
                running -> Triple(Color(0xFF1F3D2B), "✅ All required checks passed", "AOD is running. Switch the screen off and it should appear. Use the lock test below to confirm.")
                else -> Triple(Color(0xFF5A4A16), "⚠️ Enabled, but the service isn't running", "Switch Enable off and on again.")
            }
            Card(Modifier.fillMaxWidth().clickable { statusOpen = !statusOpen }, colors = CardDefaults.cardColors(containerColor = bg)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(head, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(if (statusOpen) "Hide details \u25B4" else "Details \u25BE", style = MaterialTheme.typography.bodySmall)
                    }
                    if (!(ready && enabled && running)) Text(body, style = MaterialTheme.typography.bodyMedium)
                    if (!statusOpen && ready && todo0(checks) > 0) Text("\u26A0\uFE0F ${todo0(checks)} recommended item${if (todo0(checks) == 1) "" else "s"} still to do", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    if (statusOpen) {
                    val todo = checks.count { !it.ok && it.level == 1 }
                    if (ready && todo > 0) Text(
                        "⚠️ $todo recommended item${if (todo == 1) "" else "s"} still to do. See the setup checks at the bottom.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    Text("Last screen-off: ${AodState.lastEvent}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                    Text("Service started: ${Prefs.lastStart.ifEmpty { "not yet" }}", style = MaterialTheme.typography.bodySmall)
                    val kills = remember(tick) { AodLog.recentKills(ctx, System.currentTimeMillis() - 3600_000L) }
                    Text(
                        if (kills.isEmpty()) "Restarted by the phone in the last hour: none"
                        else "Restarted by the phone in the last hour: ${kills.size} (last at ${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(kills.max()))}). If this keeps growing, finish the Vivo battery and autostart steps below.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(remember(tick) { AodMeter.summary(ctx) }, style = MaterialTheme.typography.bodySmall)
                    val pocketLines = remember(tick) { AodLog.read().lines().filter { it.contains("Pocket sleep") } }
                    Text(
                        remember(tick) {
                            val starts = pocketLines.count { it.contains("being switched off") }
                            val wakes = pocketLines.count { it.contains("Pocket sleep over") }
                            val notes = pocketLines.filter { it.contains("not sleeping") || it.contains("not possible") || it.contains("paused") }
                            "Pocket sleep (in the log): $starts sleeps, $wakes wake-ups" +
                                if (notes.isNotEmpty()) ". Last time it didn't sleep: " + notes.last().substringAfter("  ").take(140) else ""
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text("Pixel shift: ${AodState.shiftNote}", style = MaterialTheme.typography.bodySmall)
                    Text("Night mode: ${if (isNightNow(ctx)) "ON (Do Not Disturb is on, within night hours)" else if (isDndOn(ctx)) "off (Do Not Disturb is on, but it's outside the night hours)" else "off (Do Not Disturb is off)"}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "After a phone restart, unlock once (Android requires it) and the AOD starts by itself. If it doesn't, allow Auto-launch / background activity for My AOD under App settings > Battery.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ tick++ }) { Text("Re-run checks") }
                        OutlinedButton({ Prefs.meterMs = 0L; Prefs.meterUah = 0L; tick++ }) { Text("Reset battery meter") }
                        OutlinedButton({
                            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                        }) { Text("App settings") }
                    }
                    }
                }
            }
        }
        item { UpdateCard(ctx) }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Enable always-on display", Modifier.weight(1f))
                Switch(enabled, {
                    enabled = it
                    Prefs.enabled = it
                    val i = Intent(ctx, AodService::class.java)
                    if (it) ContextCompat.startForegroundService(ctx, i) else ctx.stopService(i)
                    tick++
                }, enabled = canRun || enabled)
            }
        }
        item {
            Column {
                Button(
                    { lockPhone(ctx) },
                    enabled = canRun && enabled && running
                ) { Text("Lock test: lock phone now") }
                Text(
                    "Locks the phone right now. The AOD should appear within a second and a quick double-tap on the clock should show your lock screen, where face or fingerprint work. If the screen stays off, check \"Last screen-off\" above.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        item {
            OutlinedButton({ ctx.startActivity(Intent(ctx, AodActivity::class.java).putExtra("preview", true)) }) { Text("Preview (tap the clock ${Prefs.openTaps} times to close)") }
        }

        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sections.forEach { t -> val lab = if (t == "Diagnostics") "Log & diagnostics" else t; if (openSec == t) androidx.compose.material3.FilledTonalButton({ openSec = t }) { Text(lab) } else OutlinedButton({ openSec = t }) { Text(lab) } }
            }
        }

        stickyHeader { SettingsPreview() }

        if (!ready) {
            item { SectionHeader("Setup checks", openSec == "Setup checks") { openSec = if (openSec == "Setup checks") null else "Setup checks" } }
            if (openSec == "Setup checks") checklist()
        }

        item { SectionHeader("Clock", openSec == "Clock") { openSec = if (openSec == "Clock") null else "Clock" } }
        if (openSec == "Clock") {
            settingItem {
                var lay by remember { mutableIntStateOf(Prefs.layoutStyle) }
                Chips("Layout", listOf("Classic", "Modern"), lay.let { if (it == 1) 1 else 0 }) { lay = it; Prefs.layoutStyle = it }
            }
            settingItem {
                var style by remember { mutableIntStateOf(Prefs.clockStyle) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chips("Style", listOf("Single line", "Stacked", "Bold + light", "Analog"), style) { style = it; Prefs.clockStyle = it }
                    if (style == 3) {
                        var face by remember { mutableIntStateOf(Prefs.analogFace) }
                        Chips("Analog face", ANALOG_FACES, face) { face = it; Prefs.analogFace = it }
                    }
                }
            }
            settingItem {
                var on by remember { mutableStateOf(Prefs.tz2On) }
                var name by remember { mutableStateOf(Prefs.tz2Name) }
                var id by remember { mutableStateOf(Prefs.tz2Id) }
                var layout by remember { mutableIntStateOf(Prefs.tz2Layout) }
                var q by remember { mutableStateOf("") }
                val cities = listOf(
                    "London" to "Europe/London", "New York" to "America/New_York", "Los Angeles" to "America/Los_Angeles", "Chicago" to "America/Chicago",
                    "Toronto" to "America/Toronto", "Barbados" to "America/Barbados", "Paris" to "Europe/Paris", "Jerusalem" to "Asia/Jerusalem",
                    "Dubai" to "Asia/Dubai", "Mumbai" to "Asia/Kolkata", "Singapore" to "Asia/Singapore", "Hong Kong" to "Asia/Hong_Kong",
                    "Tokyo" to "Asia/Tokyo", "Sydney" to "Australia/Sydney", "Auckland" to "Pacific/Auckland", "Johannesburg" to "Africa/Johannesburg"
                )
                // Any place: type part of a city name and pick from what the phone knows.
                val found = remember(q) {
                    if (q.length < 2) emptyList() else java.util.TimeZone.getAvailableIDs()
                        .filter { it.contains('/') && it.replace('_', ' ').contains(q.trim(), ignoreCase = true) }.take(8)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SwitchRow("Second time zone under the clock", on) { on = it; Prefs.tz2On = it }
                    if (on) {
                        Text("Showing: $name", style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            cities.forEach { (n, z) -> SelChip(id == z, { name = n; id = z; Prefs.tz2Name = n; Prefs.tz2Id = z }, { Text(n) }) }
                        }
                        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), label = { Text("Another place (type a city)") }, singleLine = true)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            found.forEach { z ->
                                val n = z.substringAfterLast('/').replace('_', ' ')
                                SelChip(id == z, { name = n; id = z; Prefs.tz2Name = n; Prefs.tz2Id = z; q = "" }, { Text(n) })
                            }
                        }
                        Chips("Layout", listOf("Small, below", "Same size, below", "Side by side", "Small, one line"), layout) { layout = it; Prefs.tz2Layout = it }
                    }
                }
            }
            settingItem { SwitchRow("Festive theme: snow, lights and a greeting, shown by itself at Christmas time (18 Dec to 1 Jan) and during Hanukkah", Prefs.holiday) { Prefs.holiday = it } }
            settingItem { SwitchRow("Turn the phone on its side for a full-screen bedside clock", Prefs.landscapeClock) { Prefs.landscapeClock = it } }
            settingItem {
                var font by remember { mutableIntStateOf(Prefs.font) }
                Chips("Font", listOf("Sans", "Serif", "Mono", "Script"), font) { font = it; Prefs.font = it }
            }
            settingItem { SwitchRow("24-hour clock", Prefs.use24h) { Prefs.use24h = it } }
            settingItem { MainColourEditor() }
            settingItem { ColorSetting("Time colour (hours)", Prefs.clockColor, "Same as main colour") { Prefs.clockColor = it } }
            settingItem { ColorSetting("Minutes colour", Prefs.clockMinColor, "Automatic") { Prefs.clockMinColor = it } }
            settingItem { SliderRow("Clock size", Prefs.clockScale, 0.6f..1.4f) { Prefs.clockScale = it } }
            settingItem { SliderRow("Spacing between items", Prefs.blockGap, 0f..60f) { Prefs.blockGap = it } }
            settingItem { Text("Daytime brightness follows your phone's brightness setting (including automatic).", style = MaterialTheme.typography.bodySmall) }
            settingItem { SwitchRow("Dim at night when Do Not Disturb is on", Prefs.nightDim) { Prefs.nightDim = it } }
            settingItem { SwitchRow("Only during night hours (Do Not Disturb in the daytime, e.g. an interview, stays bright)", Prefs.nightHoursOnly) { Prefs.nightHoursOnly = it; tick++ } }
            if (Prefs.nightHoursOnly) {
                settingItem {
                    var bySun by remember { mutableStateOf(Prefs.nightBySun) }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SwitchRow("Night follows sunset and sunrise where you are", bySun) { bySun = it; Prefs.nightBySun = it; tick++ }
                        val loc = remember(tick) { Sun.location(ctx) }
                        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                        val d = loc?.let { Sun.day(it.first, it.second, System.currentTimeMillis()) }
                        Text(
                            when {
                                !bySun -> "Using the fixed hours below."
                                loc == null -> "Your location isn't known yet, so the fixed hours below are used. Allow Location for My AOD, or enter latitude and longitude under Weather."
                                d?.rise != null && d.set != null -> "Today: sunrise ${fmt.format(java.util.Date(d.rise))}, sunset ${fmt.format(java.util.Date(d.set))}. Night is after sunset until sunrise."
                                d?.polarNight == true -> "The sun doesn't rise today where you are, so it counts as night all day."
                                else -> "The sun doesn't set today where you are, so it counts as day all day."
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                if (!Prefs.nightBySun) item {
                    var from by remember { mutableIntStateOf(Prefs.nightFrom) }
                    val opts = listOf(18, 19, 20, 21, 22, 23)
                    Chips("Night starts at", opts.map { "%02d:00".format(it) }, opts.indexOf(from).coerceAtLeast(0)) { from = opts[it]; Prefs.nightFrom = from }
                }
                if (!Prefs.nightBySun) item {
                    var to by remember { mutableIntStateOf(Prefs.nightTo) }
                    val opts = listOf(5, 6, 7, 8, 9, 10)
                    Chips("Night ends at", opts.map { "%02d:00".format(it) }, opts.indexOf(to).coerceAtLeast(0)) { to = opts[it]; Prefs.nightTo = to }
                }
            }
            settingItem {
                // One control for both: it sets how bright the screen's backlight is and how bright the clock and icons are drawn.
                SliderRow("Night brightness (left = dimmest that is still visible)", ((Prefs.nightContent - 0.2f) / 0.75f).coerceIn(0f, 1f), 0f..1f) { v ->
                    Prefs.nightContent = 0.2f + 0.75f * v
                    Prefs.nightBrightness = 0.02f + 0.3f * v * v
                }
            }

        }

        item { SectionHeader("Screen order (top to bottom)", openSec == "Screen order") { openSec = if (openSec == "Screen order") null else "Screen order" } }
        if (openSec == "Screen order") {
            settingItem { OrderEditor() }

        }

        item { SectionHeader("Logo", openSec == "Logo") { openSec = if (openSec == "Logo") null else "Logo" } }
        if (openSec == "Logo") {
            settingItem {
                var mode by remember(tick) { mutableIntStateOf(Prefs.logoMode) }
                Chips("Show", listOf("None", "Image", "Text"), mode) { mode = it; Prefs.logoMode = it }
            }
            settingItem { OutlinedButton({ imagePicker.launch("image/*") }) { Text("Choose logo image") } }
            settingItem {
                var text by remember { mutableStateOf(Prefs.logoText) }
                OutlinedTextField(text, { text = it; Prefs.logoText = it }, Modifier.fillMaxWidth(), label = { Text("Logo text") }, singleLine = true)
            }
            settingItem { ColorSetting("Logo text colour", Prefs.logoColor, "Automatic") { Prefs.logoColor = it } }

        }

        item { SectionHeader("Info lines", openSec == "Info lines") { openSec = if (openSec == "Info lines") null else "Info lines" } }
        if (openSec == "Info lines") {
            settingItem { ColorSetting("Info line colour (date, battery, weather, calendar, music)", Prefs.infoColor, "Automatic") { Prefs.infoColor = it } }
            settingItem { SwitchRow("Date", Prefs.showDate) { Prefs.showDate = it } }
            settingItem { SwitchRow("Battery", Prefs.showBattery) { Prefs.showBattery = it } }
            settingItem {
                Column {
                    SwitchRow("Next alarm (shown in the appointment card, only when one is set)", Prefs.showAlarm) { Prefs.showAlarm = it }
                    // Some phones (vivo) put system alarms in front of the real one, so the alarm is read from the alarm app's own list.
                    Text(AlarmApp.summary(ctx), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Phone: ${NextAlarm.status}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({
                            try {
                                val pm = ctx.packageManager
                                val i = AlarmApp.packages().firstNotNullOfOrNull { pm.getLaunchIntentForPackage(it) } ?: android.content.Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
                                ctx.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (e: Exception) { }
                        }) { Text("Open alarm app") }
                        OutlinedButton({
                            try {
                                (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                                    .setPrimaryClip(android.content.ClipData.newPlainText("My AOD alarm reading", AlarmApp.report(ctx)))
                            } catch (e: Exception) { }
                        }) { Text("Copy what was read") }
                    }
                }
            }
            settingItem { SwitchRow("Battery current in mA (+ charging, - on battery)", Prefs.showMilliamps) { Prefs.showMilliamps = it } }
            settingItem {
                Text(
                    "Battery symbol: 🔋 on battery or full, 🐢 slow charging (under 1000 mA), 🔌 normal, ⚡ fast (3000 mA+), 🚀 super fast (6000 mA+). \"wireless\" is added when charging wirelessly.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            settingItem { SwitchRow("Weather", Prefs.showWeather) { Prefs.showWeather = it } }
            settingItem { SwitchRow("Use °F", Prefs.fahrenheit) { Prefs.fahrenheit = it } }
            settingItem {
                var style by remember { mutableIntStateOf(Prefs.weatherStyle) }
                Chips("Weather detail", listOf("Temp only", "With description", "Full"), style) { style = it; Prefs.weatherStyle = it }
            }
            settingItem {
                val appLabel = remember(tick, showWeatherApp) {
                    val pkg = Prefs.weatherApp
                    if (pkg.isEmpty()) "Google weather (browser)" else try {
                        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
                    } catch (e: Exception) {
                        "Google weather (browser)"
                    }
                }
                Column {
                    Text("On the AOD, tap the weather once for full detail and a fresh forecast, then tap again to open the forecast.", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton({ showWeatherApp = true }) { Text("Forecast opens in: $appLabel") }
                }
            }
            settingItem {
                var lat by remember { mutableStateOf(Prefs.lat) }
                var lon by remember { mutableStateOf(Prefs.lon) }
                Column {
                    Text("Weather location override (blank = use phone location)", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(lat, { lat = it; Prefs.lat = it }, Modifier.weight(1f), label = { Text("Latitude") }, singleLine = true)
                        OutlinedTextField(lon, { lon = it; Prefs.lon = it }, Modifier.weight(1f), label = { Text("Longitude") }, singleLine = true)
                    }
                }
            }
            settingItem { SwitchRow("Next calendar event", Prefs.showCalendar) { Prefs.showCalendar = it } }
            settingItem { DiaryColours() }
            settingItem {
                var cs by remember { mutableIntStateOf(Prefs.calendarStyle) }
                Chips("Calendar line", listOf("Name, time and title (tap for end time)", "Always full detail"), cs) { cs = it; Prefs.calendarStyle = it }
            }
            settingItem { SwitchRow("Music now playing", Prefs.showMusic) { Prefs.showMusic = it } }

        }

        item { SectionHeader("Notifications", openSec == "Notifications") { openSec = if (openSec == "Notifications") null else "Notifications" } }
        if (openSec == "Notifications") {
            settingItem { SwitchRow("Notification icons", Prefs.showNotifs) { Prefs.showNotifs = it } }
            settingItem {
                var iconStyle by remember { mutableIntStateOf(Prefs.iconStyle) }
                Chips("Icon style", listOf("Mono", "Brand colour", "App icon"), iconStyle) { iconStyle = it; Prefs.iconStyle = it }
            }
            settingItem { SwitchRow("Always show notification text (off = tap an icon to read it)", Prefs.showPreview) { Prefs.showPreview = it } }
            settingItem { SwitchRow("Edge lighting on new notification", Prefs.edgeLight) { Prefs.edgeLight = it } }
            settingItem { SwitchRow("Flash the icon of a new notification", Prefs.flashIcon) { Prefs.flashIcon = it } }
            settingItem { SwitchRow("Allow replying from the AOD (a Reply button on messages that accept replies; sending needs a 1.5 s press and hold)", Prefs.allowReply) { Prefs.allowReply = it } }
            settingItem {
                var qr by remember { mutableStateOf(Prefs.quickReplies) }
                OutlinedTextField(qr, { qr = it; Prefs.quickReplies = it }, Modifier.fillMaxWidth(), label = { Text("Your quick replies (separated by commas)") }, singleLine = true)
            }
            settingItem {
                var secs by remember { mutableIntStateOf(Prefs.flashSeconds) }
                val opts = listOf(3, 5, 10, 30, 60)
                Chips("How long the icon flashes", opts.map { "$it s" }, opts.indexOf(secs).coerceAtLeast(0)) { secs = opts[it]; Prefs.flashSeconds = secs }
            }
            settingItem { SwitchRow("Count badge when an app has several notifications", Prefs.showBadge) { Prefs.showBadge = it } }
            settingItem { OutlinedButton({ showBlocked = true }) { Text("Choose apps to hide (${Prefs.blocked.size} hidden)") } }
            settingItem { Text("Tip: tap an icon on the AOD, then 'Never this app' or 'Never this notification'.", style = MaterialTheme.typography.bodySmall) }
            settingItem {
                OutlinedButton({
                    Prefs.muted = emptySet()
                    NotifService.refreshNow()
                    tick++
                }) { Text("Un-hide muted notifications (${Prefs.muted.size})") }
            }

        }

        item { SectionHeader("Behaviour", openSec == "Behaviour") { openSec = if (openSec == "Behaviour") null else "Behaviour" } }
        if (openSec == "Behaviour") {
            settingItem {
                Column {
                    SwitchRow("Go straight into the phone when your fingerprint unlocks it", Prefs.unlockThrough) { Prefs.unlockThrough = it }
                    Text(
                        (if (android.os.Build.VERSION.SDK_INT >= 35)
                            "Your fingerprint on the AOD unlocks the phone and closes the AOD in one go. Face unlock is ignored, so just looking at the AOD never opens the phone. "
                        else "This phone (older than Android 15) cannot tell a fingerprint from face unlock, so either one takes you straight in. ") +
                            "Whether the fingerprint sensor works while the AOD is showing depends on the phone.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            settingItem {
                var marker by remember { mutableStateOf(Prefs.fpMarker) }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SwitchRow("Fingerprint marker on the AOD (for phones with the sensor under the screen)", marker) { marker = it; Prefs.fpMarker = it }
                    Text(
                        "Touch the marker to go to the lock screen, where the sensor works. You may need to lift your finger and touch again.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (marker) {
                        SliderRow("Marker position (left = higher, right = lower). Line it up with the fingerprint symbol on your lock screen", Prefs.fpMarkerY, 0.55f..0.95f) { Prefs.fpMarkerY = it }
                        OutlinedButton({ ctx.startActivity(Intent(ctx, AodActivity::class.java).putExtra("preview", true)) }) { Text("See it on the AOD (touch the marker to come back)") }
                    }
                }
            }
            settingItem { SwitchRow("Press and hold a notification icon or its message to open the app", Prefs.longPressOpen) { Prefs.longPressOpen = it } }
            settingItem {
                var taps by remember { mutableIntStateOf(Prefs.openTaps) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    var swipe by remember { mutableStateOf(Prefs.openSwipe) }
                    SwitchRow("Leave the AOD with one swipe in any direction on the clock or an icon, or up or down on the calendar line (instead of tapping)", swipe) { swipe = it; Prefs.openSwipe = it }
                    if (swipe) {
                        var any by remember { mutableStateOf(Prefs.swipeAnywhere) }
                        SwitchRow("Swipe in any direction anywhere on the screen (not just on the clock or icons). Easier, but a bump in a pocket is more likely to count", any) { any = it; Prefs.swipeAnywhere = it }
                    }
                    if (!swipe) Chips("Taps to leave the AOD (clock, icons, calendar line)", listOf("2 taps", "3 taps"), taps - 2) { taps = it + 2; Prefs.openTaps = it + 2 }
                }
            }
            settingItem {
                // The AOD takes over when the phone's screen timeout ends, so this sets that timeout while the AOD is on.
                var mins by remember { mutableIntStateOf(Prefs.idleMinutes) }
                var allowed by remember { mutableStateOf(IdleTimeout.canWrite(ctx)) }
                val opts = listOf(0, 1, 2, 3, 5)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chips(
                        "Switch to the AOD after no use for (sets the phone's screen timeout while the AOD is on; Default leaves it alone)",
                        opts.map { if (it == 0) "Default" else "$it min" }, opts.indexOf(mins).coerceAtLeast(0)
                    ) {
                        mins = opts[it]; Prefs.idleMinutes = mins
                        IdleTimeout.apply(ctx, Prefs.enabled && AodService.running)
                        tick++
                    }
                    if (mins > 0 && !allowed) {
                        Text("This needs permission to change the screen timeout. Allow \"Modify system settings\" for My AOD, then come back.", style = MaterialTheme.typography.bodySmall)
                        Button({
                            ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                        }) { Text("Allow") }
                        OutlinedButton({ allowed = IdleTimeout.canWrite(ctx); IdleTimeout.apply(ctx, Prefs.enabled && AodService.running) }) { Text("I've allowed it") }
                    }
                }
            }
            settingItem {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SwitchRow("At night, also set the phone's own brightness to minimum while the AOD is up (a lock-screen flash is then dim)", Prefs.nightSystem) { Prefs.nightSystem = it; if (!it) NightBrightness.restore(ctx) }
                    if (!IdleTimeout.canWrite(ctx)) {
                        Text("Needs \"Modify system settings\" (the same permission as the idle timer).", style = MaterialTheme.typography.bodySmall)
                        Button({ ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }) { Text("Allow") }
                    }
                }
            }
            settingItem { SwitchRow("Low refresh rate while the AOD is up (saves battery; the clock only changes once a minute)", Prefs.lowRefresh) { Prefs.lowRefresh = it } }
            settingItem { SliderRow("Daytime AOD brightness when idle (right = full, left = dimmer; a touch brings it to full for 15 s)", Prefs.dayDim, 0.2f..1f) { Prefs.dayDim = it } }
            settingItem { SwitchRow("Pixel shift (burn-in protection)", Prefs.pixelShift) { Prefs.pixelShift = it } }
            settingItem {
                var amount by remember { mutableIntStateOf(Prefs.shiftAmount) }
                Chips("Pixel shift distance", listOf("Small", "Medium", "Large"), amount) { amount = it; Prefs.shiftAmount = it }
            }
            settingItem { SwitchRow("Go black when face-down or in pocket", Prefs.hideCovered) { Prefs.hideCovered = it } }
            settingItem { SwitchRow("Also go black when it is dark, held upright and not charging (a pocket or bag the proximity sensor missed)", Prefs.darkPocket) { Prefs.darkPocket = it } }
            settingItem {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SwitchRow("Pocket sleep: switch the screen fully off when the phone has been covered for about 8 seconds, and back on when uncovered (saves battery and heat in a pocket)", Prefs.pocketSleep) {
                        Prefs.pocketSleep = it
                        if (!it) AodService.instance?.endPocketSleep("switched off in settings", relaunch = false)
                    }
                    Text("Needs the Lock helper. If the AOD ever misbehaves after covering the phone, switch this off.", style = MaterialTheme.typography.bodySmall)
                }
            }
            settingItem { SwitchRow("Pocket guard: ignore all touches when covered, just pulled out, or rubbed by fabric or a palm", Prefs.pocketGuard) { Prefs.pocketGuard = it } }
            settingItem { SwitchRow("Power button turns the screen fully off (otherwise the AOD comes straight back)", Prefs.powerOff) { Prefs.powerOff = it } }
            settingItem {
                val tapWord = if (Prefs.openSwipe) "Swipe on" else if (Prefs.openTaps == 2) "Double-tap" else "Triple-tap"
                Text(
                    "Tap an icon (e.g. WhatsApp) to show its text. ${if (Prefs.longPressOpen) "Press and hold" else tapWord} an icon or its text to open that app (swipe the text sideways to clear it). $tapWord the clock to go to your home screen. $tapWord the calendar line to open that appointment, or swipe it away. Tap the weather once for full detail, again to open the forecast. Taps anywhere else do nothing, so the pocket is safe.",
                    style = MaterialTheme.typography.bodySmall
                )
            }

        }

        item { SectionHeader("Diagnostics", openSec == "Diagnostics") { openSec = if (openSec == "Diagnostics") null else "Diagnostics" } }
        if (openSec == "Diagnostics") {
            settingItem {
                val logText = remember(tick) { AodLog.read().lines().takeLast(30).joinToString("\n") }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "If the AOD ever switches to the lock or home screen by itself, tap Copy event log straight afterwards and paste it to Claude. It holds app names and lock states only, never notification text.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({
                            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                            // The newest 300 lines only: the whole log is so long that a chat message cuts off its end (the newest part).
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("AOD event log", AodLog.read().lines().takeLast(300).joinToString("\n")))
                            android.widget.Toast.makeText(ctx, "Copied the newest 300 lines", android.widget.Toast.LENGTH_SHORT).show()
                        }) { Text("Copy event log") }
                        OutlinedButton({
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, AodLog.read())
                            ctx.startActivity(Intent.createChooser(send, "Share event log"))
                        }) { Text("Share") }
                        OutlinedButton({
                            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                            // Only the pocket-sleep and screen on/off lines, so a whole day fits in one message.
                            val keep = AodLog.read().lines().filter { l -> listOf("Pocket sleep", "SCREEN_OFF", "SCREEN_ON", "covered=", "battery:", "Screen off", "service started", "process started", "PREVIOUS PROCESS").any { l.contains(it) } }
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("AOD pocket log", keep.takeLast(300).joinToString("\n")))
                            android.widget.Toast.makeText(ctx, "Copied ${keep.takeLast(300).size} pocket-sleep and screen lines", android.widget.Toast.LENGTH_SHORT).show()
                        }) { Text("Copy pocket lines") }
                        OutlinedButton({ tick++ }) { Text("Refresh") }
                        OutlinedButton({
                            AodLog.clear()
                            tick++
                        }) { Text("Clear") }
                    }
                    OutlinedButton({ showLog = !showLog }) { Text(if (showLog) "Hide recent log" else "Show recent log") }
                    if (showLog) Text(
                        logText.ifBlank { "(no events yet)" },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                    )
                }
            }
        }

        if (ready) {
            item { SectionHeader("Setup checks", openSec == "Setup checks") { openSec = if (openSec == "Setup checks") null else "Setup checks" } }
            if (openSec == "Setup checks") checklist()
        }
    }

    if (showBlocked) BlockedAppsDialog { showBlocked = false }
    if (showWeatherApp) WeatherAppDialog { showWeatherApp = false }
}

@Composable
private fun BlockedAppsDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var blocked by remember { mutableStateOf(Prefs.blocked) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }
                .sortedBy { it.second.lowercase() }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClose) { Text("Done") } },
        title = { Text("Hide notifications from") },
        text = {
            LazyColumn {
                items(apps) { (pkg, label) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(pkg in blocked, {
                            blocked = if (it) blocked + pkg else blocked - pkg
                            Prefs.blocked = blocked
                        })
                        Text(label)
                    }
                }
            }
        }
    )
}

private fun todo0(checks: List<Check>) = checks.count { !it.ok && it.level == 1 }

/** Pick a colour for each diary (otherwise it uses its own colour from the calendar app, e.g. Gmail or Outlook). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DiaryColours() {
    val ctx = LocalContext.current
    val diaries = remember { CalendarRepo.diaries(ctx) }
    var changed by remember { mutableIntStateOf(0) }
    if (diaries.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Diary colours", style = MaterialTheme.typography.titleSmall)
        Text("Each diary uses the colour it has in your calendar app, unless you choose one here.", style = MaterialTheme.typography.bodySmall)
        diaries.forEach { (name, own) ->
            @Suppress("UNUSED_EXPRESSION") changed
            val shown = Color(diaryColor(name, own))
            val chosen = Prefs.diaryColors.firstOrNull { it.startsWith("$name\u0001") }?.substringAfter('\u0001')?.toIntOrNull()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(14.dp).background(shown, androidx.compose.foundation.shape.CircleShape))
                Text(name, Modifier.padding(start = 8.dp).weight(1f))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ Prefs.setDiaryColor(name, null); changed++ }, enabled = chosen != null) { Text("Calendar's own") }
                DIARY_PALETTE.forEach { c ->
                    Box(
                        Modifier.size(34.dp)
                            .background(Color(c), androidx.compose.foundation.shape.CircleShape)
                            .border(if (chosen == c) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape)
                            .clickable { Prefs.setDiaryColor(name, c); changed++ }
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(t: String, open: Boolean, onClick: () -> Unit) {
    val icon = when {
        t.startsWith("Setup") -> "\u2705"; t.startsWith("Clock") -> "\uD83D\uDD52"; t.startsWith("Screen") -> "\u2195\uFE0F"; t.startsWith("Logo") -> "\u2728"
        t.startsWith("Info") -> "\u2139\uFE0F"; t.startsWith("Notif") -> "\uD83D\uDD14"; t.startsWith("Behav") -> "\u2699\uFE0F"; else -> "\uD83D\uDEE0\uFE0F"
    }
    val shape = RoundedCornerShape(14.dp)
    val bg = if (open) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp).clip(shape).background(bg).clickable(onClick = onClick)
            .border(if (open) 1.dp else 0.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), shape)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, Modifier.padding(end = 12.dp))
        Text(
            t, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            color = if (open) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
        )
        Text(if (open) "\u25B4" else "\u25BE", color = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One setting inside an open section: its own soft card, so it is clear where one setting ends and the next begins. */
private fun LazyListScope.settingItem(content: @Composable () -> Unit) = item {
    Box(
        Modifier.fillMaxWidth().padding(start = 6.dp).clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 14.dp, vertical = 12.dp)
    ) { content() }
}

/** A choice chip: the chosen one is filled and ticked, the others plain, so you can always see what is selected. */
@Composable
private fun SelChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit) = FilterChip(
    selected, onClick, label,
    leadingIcon = if (selected) ({ Text("\u2713", color = MaterialTheme.colorScheme.onPrimary) }) else null,
    colors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.primary,
        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
    )
)

@Composable
private fun Header(t: String) = Text(t, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

@Composable
private fun PermRow(label: String, granted: Boolean, onGrant: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text((if (granted) "✅ " else "⚠️ ") + label, Modifier.weight(1f))
        if (!granted) Button(onGrant) { Text("Grant") }
    }
}

@Composable
private fun SwitchRow(label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(v, { v = it; onChange(it) })
    }
}

@Composable
private fun SliderRow(label: String, initial: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    var v by remember { mutableFloatStateOf(initial) }
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Slider(v, { v = it; onChange(it) }, valueRange = range)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall)
        // Wraps onto a second line instead of squeezing the last chip.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEachIndexed { i, o -> SelChip(selected == i, { onSelect(i) }, { Text(o) }) }
        }
    }
}


private fun blockLabel(key: String) = when (key) {
    "LOGO" -> "Logo"
    "CLOCK" -> "Time"
    "DATE" -> "Date"
    "BATTERY" -> "Battery"
    "WEATHER" -> "Weather"
    "CALENDAR" -> "Next calendar event"
    "MUSIC" -> "Music"
    else -> "Notifications (icons and text)"
}

@Composable
private fun OrderEditor() {
    var order by remember { mutableStateOf(Prefs.orderList()) }
    fun save(l: List<String>) {
        order = l
        Prefs.order = l.joinToString(",")
    }
    Column {
        Text("Use the arrows to move items. Items you've switched off don't show.", style = MaterialTheme.typography.bodySmall)
        order.forEachIndexed { i, key ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}.  ${blockLabel(key)}", Modifier.weight(1f))
                TextButton({ save(order.toMutableList().also { java.util.Collections.swap(it, i, i - 1) }) }, enabled = i > 0) { Text("▲") }
                TextButton({ save(order.toMutableList().also { java.util.Collections.swap(it, i, i + 1) }) }, enabled = i < order.size - 1) { Text("▼") }
            }
        }
        OutlinedButton({ save(Prefs.ALL_BLOCKS) }) { Text("Reset order") }
    }
}


private val SWATCHES = listOf(
    0xFFFFFFFF, 0xFFFFE9C4, 0xFF9E9E9E, 0xFFFF5252, 0xFFFF9800, 0xFFFFC107, 0xFFFFEB3B,
    0xFF66BB6A, 0xFF4DD0A1, 0xFF26C6DA, 0xFF5C9DFF, 0xFFB388FF, 0xFFFF80AB
).map { it.toInt() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorSetting(label: String, initial: Int, autoLabel: String, onChange: (Int) -> Unit) {
    var cur by remember { mutableIntStateOf(initial) }
    var hue by remember { mutableFloatStateOf(hueOf(initial)) } // start where the current colour is, not always at the left
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                cur = 0
                onChange(0)
            }) { Text(if (cur == 0) "✓ $autoLabel" else autoLabel) }
            SWATCHES.forEach { c ->
                Box(
                    Modifier
                        .size(36.dp)
                        .background(Color(c), CircleShape)
                        .border(if (cur == c) 3.dp else 1.dp, if (cur == c) Color.White else Color.Gray, CircleShape)
                        .clickable {
                            cur = c
                            onChange(c)
                        }
                )
            }
        }
        Text("Or slide for any colour", style = MaterialTheme.typography.bodySmall)
        Slider(hue, {
            hue = it
            val c = android.graphics.Color.HSVToColor(floatArrayOf(it, 1f, 1f))
            cur = c
            onChange(c)
        }, valueRange = 0f..360f)
    }
}


@Composable
private fun WeatherAppDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }
                .sortedBy { it.second.lowercase() }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClose) { Text("Cancel") } },
        title = { Text("Open the forecast in") },
        text = {
            LazyColumn {
                item {
                    TextButton({
                        Prefs.weatherApp = ""
                        onClose()
                    }) { Text("Google weather (browser)") }
                }
                items(apps) { (pkg, label) ->
                    TextButton({
                        Prefs.weatherApp = pkg
                        onClose()
                    }) { Text(label) }
                }
            }
        }
    )
}


private fun hueOf(argb: Int): Float {
    if (argb == 0) return 0f
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(argb, hsv)
    return hsv[0]
}

/** The main colour: a swatch showing it, a Hue slider and a Strength slider, with a hint when Strength is at white. */
@Composable
private fun MainColourEditor() {
    var hue by remember { mutableFloatStateOf(Prefs.hue) }
    var sat by remember { mutableFloatStateOf(Prefs.sat) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Main colour. This is the default for the clock, logo, info lines and mono icons. The specific colours further down override it.", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).background(Color.hsv(hue, sat, 1f), CircleShape).border(1.dp, Color.Gray, CircleShape))
            Column(Modifier.weight(1f)) {
                Text("Hue", style = MaterialTheme.typography.bodySmall)
                Slider(hue, { hue = it; Prefs.hue = it }, valueRange = 0f..360f)
                Text("Strength (left = plain white)", style = MaterialTheme.typography.bodySmall)
                Slider(sat, { sat = it; Prefs.sat = it }, valueRange = 0f..1f)
            }
        }
        if (sat < 0.05f) Text(
            "Strength is at plain white, so Hue shows nothing yet. Slide Strength to the right.",
            style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFB74D)
        )
    }
}

/** A small live copy of the AOD (clock, logo, date, battery) that updates as you move the sliders. */
@Composable
private fun SettingsPreview() {
    var t by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(250)
            t++
        }
    }
    @Suppress("UNUSED_VARIABLE") val repaint = t + UiTick.n // redraw at once when any setting changes (and a few times a second as a backstop)
    val accent = Color.hsv(Prefs.hue, Prefs.sat, 1f)
    val dim = accent.copy(alpha = 0.65f)
    val hourC = colorOr(Prefs.clockColor, accent)
    val minC = when {
        Prefs.clockMinColor != 0 -> Color(Prefs.clockMinColor)
        Prefs.clockStyle == 0 -> hourC
        else -> hourC.copy(alpha = 0.65f)
    }
    val infoC = colorOr(Prefs.infoColor, dim)
    val family = when (Prefs.font) {
        0 -> androidx.compose.ui.text.font.FontFamily.SansSerif
        1 -> androidx.compose.ui.text.font.FontFamily.Serif
        2 -> androidx.compose.ui.text.font.FontFamily.Monospace
        else -> androidx.compose.ui.text.font.FontFamily.Cursive
    }
    val weightHour = if (Prefs.clockStyle == 0) androidx.compose.ui.text.font.FontWeight.Light else androidx.compose.ui.text.font.FontWeight.Bold
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.Black)) {
        Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Live preview", color = Color.Gray, fontSize = 10.sp)
            if (Prefs.logoMode == 2 && Prefs.logoText.isNotBlank()) {
                Text(Prefs.logoText, color = colorOr(Prefs.logoColor, accent.copy(alpha = 0.8f)), fontSize = 13.sp)
            }
            if (Prefs.clockStyle == 3) AnalogClock(System.currentTimeMillis(), Prefs.analogFace, hourC, minC, infoC, (90 * Prefs.clockScale).dp) else Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    withStyle(androidx.compose.ui.text.SpanStyle(color = hourC, fontWeight = weightHour)) { append("08") }
                    withStyle(androidx.compose.ui.text.SpanStyle(color = minC, fontWeight = androidx.compose.ui.text.font.FontWeight.Light)) { append(":44") }
                },
                fontFamily = family, fontSize = (54 * Prefs.clockScale).sp
            )
            Text("Thursday 26 November   🔋 99%  -420 mA", color = infoC, fontSize = 11.sp)

            // Which colour is which, and which of them still follow the main colour.
            val showLogo = Prefs.logoMode == 2 && Prefs.logoText.isNotBlank()
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("● Main", color = accent, fontSize = 10.sp)
                Text("● Hours", color = hourC, fontSize = 10.sp)
                Text("● Minutes", color = minC, fontSize = 10.sp)
                if (showLogo) Text("● Logo", color = colorOr(Prefs.logoColor, accent.copy(alpha = 0.8f)), fontSize = 10.sp)
                Text("● Info", color = infoC, fontSize = 10.sp)
            }
            val follows = listOfNotNull(
                if (Prefs.clockColor == 0) "hours" else null,
                if (Prefs.clockMinColor == 0) "minutes" else null,
                if (showLogo && Prefs.logoColor == 0) "logo" else null,
                if (Prefs.infoColor == 0) "info lines" else null
            )
            Text(
                if (follows.isEmpty()) "Hue and Strength change nothing right now: each part has its own colour. Press 'Same as main colour' or 'Automatic' to make it follow again."
                else "Hue and Strength currently change: ${follows.joinToString(", ")}.",
                color = Color.Gray, fontSize = 10.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}


/** One-tap updating: checks the latest GitHub release and installs it from inside the app. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateCard(ctx: Context) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Opened from the AOD's "Update ready" message: start the update as soon as the check finishes.
    var auto by remember { mutableStateOf((ctx as? android.app.Activity)?.intent?.getBooleanExtra("update", false) == true) }
    var latest by remember { mutableStateOf<Updater.Latest?>(null) }
    var msg by remember { mutableStateOf("Checking for updates\u2026") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    val mine = remember { Updater.installedBuild(ctx) }
    fun startInstall(l: Updater.Latest) {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            msg = "Allow \"Install unknown apps\" for My AOD, come back, then press Update now again."
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
        } else {
            busy = true
            progress = 0
            msg = "Downloading ${l.name}\u2026"
            scope.launch {
                val err = withContext(Dispatchers.IO) { Updater.install(ctx, l) { progress = it } }
                msg = if (err != null) "Update failed: $err" else "Downloaded. Confirm the install when Android asks."
                busy = false
            }
        }
    }
    fun check() {
        busy = true
        msg = "Checking for updates\u2026"
        scope.launch {
            val (l, err) = withContext(Dispatchers.IO) { Updater.check() }
            latest = l
            msg = when {
                err != null -> "Couldn't check: $err"
                l != null && l.build > mine -> "Update available: ${l.name}"
                l != null -> "You have the latest version."
                else -> ""
            }
            busy = false
            if (auto && l != null && l.build > mine) {
                auto = false
                startInstall(l)
            }
        }
    }
    LaunchedEffect(Unit) { check() }
    // Release notes: shown by the "What's new" button, and once automatically the first time a new version opens.
    var showNotes by remember { mutableStateOf(false) }
    var justUpdated by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val seen = Prefs.lastSeenBuild
        if (seen in 1 until mine) {
            justUpdated = true
            showNotes = true
        } else if (seen == 0) Prefs.lastSeenBuild = mine
    }
    if (showNotes) NotesDialog(ctx, if (justUpdated) "Updated to v${appVersion(ctx)}" else "What's new") {
        showNotes = false
        justUpdated = false
        Prefs.lastSeenBuild = mine
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Updates", style = MaterialTheme.typography.titleMedium)
            Text("Installed: ${appVersion(ctx)}    " + msg, style = MaterialTheme.typography.bodyMedium)
            latest?.let { n -> if (n.build > mine && n.notes.isNotBlank()) Text("What's new:\n" + n.notes, style = MaterialTheme.typography.bodySmall) }
            if (busy && progress in 1..99) Text("Downloading\u2026 $progress%", style = MaterialTheme.typography.bodySmall)
            val l = latest
            // Wraps instead of squeezing the last button into a thin column.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (l != null && l.build > mine) Button({ startInstall(l) }, enabled = !busy) { Text("Update now") }
                OutlinedButton({ showNotes = true }) { Text("What's new") }
                OutlinedButton({ check() }, enabled = !busy) { Text("Check again") }
                OutlinedButton({ ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.PAGE))) }) { Text("Releases page") }
            }
        }
    }
}


/** The release notes of recent versions, newest first, in a window that stays until you close it. */
@Composable
private fun NotesDialog(ctx: Context, title: String, onClose: () -> Unit) {
    var releases by remember { mutableStateOf<List<Updater.Release>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val (r, e) = withContext(Dispatchers.IO) { Updater.history() }
        releases = r
        error = e
    }
    val mineName = appVersion(ctx)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        confirmButton = { TextButton(onClose) { Text("Close") } },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val list = releases
                when {
                    list == null -> Text("Loading\u2026")
                    error != null -> Text("Couldn't load the notes: $error")
                    list.isEmpty() -> Text("No releases found.")
                    else -> list.forEach { r ->
                        Column {
                            Text(r.name + (if (r.name.endsWith(mineName)) "  (installed)" else "") + "  \u00B7  " + r.date, style = MaterialTheme.typography.titleSmall)
                            Text(r.notes.ifBlank { "No details recorded." }, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    )
}
