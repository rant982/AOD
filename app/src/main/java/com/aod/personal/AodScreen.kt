package com.aod.personal

import android.app.Activity
import android.app.RemoteInput
import android.os.Bundle
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.geometry.Size
import android.app.NotificationManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.app.ActivityOptions
import android.net.Uri
import android.os.Build
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.graphics.BitmapFactory
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.launch
import androidx.compose.ui.composed
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

private var lastUpdateCheck = 0L
private var lastPending: Updater.Latest? = null

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AodScreen(covered: Boolean, onWake: () -> Unit) {
    val ctx = LocalContext.current
    val accent = remember { Color.hsv(Prefs.hue, Prefs.sat, 1f) }
    val dim = accent.copy(alpha = 0.65f)
    val family = when (Prefs.font) {
        0 -> FontFamily.SansSerif
        1 -> FontFamily.Serif
        2 -> FontFamily.Monospace
        else -> FontFamily.Cursive
    }
    val scale = Prefs.clockScale

    // Time, ticking on the minute
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - now % 60_000 + 50)
        }
    }

    // Battery
    var battery by remember { mutableStateOf(Pair(-1, false)) }
    DisposableEffect(Unit) {
        fun parse(i: Intent?) {
            i ?: return
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scaleMax = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            battery = Pair(level * 100 / scaleMax, st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL)
        }
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = parse(i)
        }
        parse(ctx.registerReceiver(r, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
        onDispose { ctx.unregisterReceiver(r) }
    }

    // Weather and calendar
    val scope = rememberCoroutineScope()
    var weatherStatus by remember { mutableStateOf("") }
    var weather by remember { mutableStateOf<Weather?>(null) }
    LaunchedEffect(Unit) {
        while (Prefs.showWeather) {
            weather = withContext(Dispatchers.IO) { WeatherRepo.load(ctx) }
            delay(30 * 60_000L)
        }
    }
    // Weather: tap once = full detail and a fresh forecast; tap again (within 10 seconds) = open the forecast.
    var weatherExpanded by remember { mutableStateOf(false) }
    var calExpanded by remember { mutableStateOf(false) }
    // Media controls appear when you tap the song title, and tuck themselves away again after 6 seconds without a press.
    var mediaControls by remember { mutableStateOf(false) }
    var hiddenTrack by remember { mutableStateOf("") }
    var diaryOpen by remember { mutableStateOf(false) }
    var diaryPick by remember { mutableStateOf(Prefs.diaryPicks) } // a screen-owned copy, so a tap redraws at once
    var diaryRows by remember { mutableStateOf<List<DiaryRow>>(emptyList()) }
    var readerControls by remember { mutableStateOf(false) }
    val players by NotifRepo.players.collectAsState()
    var mediaTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(mediaControls, readerControls, mediaTick) {
        if (mediaControls || readerControls) {
            delay(6_000)
            mediaControls = false
            readerControls = false
        }
    }
    var batteryExpanded by remember { mutableStateOf(false) }
    // While the charging detail is open, re-read the current every 2 seconds so it can be watched live.
    var batTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(batteryExpanded) { while (batteryExpanded) { delay(2_000); batTick++ } }
    var replying by remember { mutableStateOf<String?>(null) } // key of the notification being replied to
    var replyText by remember { mutableStateOf("") }
    var replyNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(replyNote) { if (replyNote != null) { delay(4_000); replyNote = null } }
    LaunchedEffect(covered) { if (covered) { replying = null; replyText = "" } } // never leave a half-typed reply in a pocket
    var showFull by remember { mutableStateOf<String?>(null) } // key of the notification whose whole text is showing
    var muting by remember { mutableStateOf<String?>(null) } // key of the notification whose "mute for how long" choices are showing
    LaunchedEffect(weatherExpanded) {
        if (weatherExpanded) {
            delay(10_000) // the full weather tucks itself away again after 10 seconds
            weatherExpanded = false
        }
    }
    val refreshWeather: () -> Unit = {
        if (weatherStatus.isEmpty()) {
            weatherStatus = "  ↻ updating…"
            scope.launch {
                val before = Prefs.wTime
                val fresh = withContext(Dispatchers.IO) { WeatherRepo.load(ctx, force = true) }
                if (fresh != null) weather = fresh
                weatherStatus = if (Prefs.wTime > before) "" else "  (couldn't update)"
                if (weatherStatus.isNotEmpty()) {
                    delay(3_000)
                    weatherStatus = ""
                }
            }
        }
    }
    var event by remember { mutableStateOf<CalEvent?>(null) }
    var calTick by remember { mutableIntStateOf(0) } // bump to look at the calendar again straight away
    LaunchedEffect(calTick) {
        while (Prefs.showCalendar) {
            event = withContext(Dispatchers.IO) { CalendarRepo.next(ctx) }
            // Look again when a snooze ends, otherwise every 10 minutes.
            val wake = CalendarRepo.nextSnoozeEnd()
            delay(if (wake != null) (wake - System.currentTimeMillis() + 500).coerceIn(1_000L, 10 * 60_000L) else 10 * 60_000L)
        }
    }

    val diaryScroll = rememberScrollState()
    LaunchedEffect(diaryOpen, calTick) {
        if (diaryOpen) diaryRows = withContext(Dispatchers.IO) { CalendarRepo.upcoming(ctx) }
    }
    // The panel closes itself 30 s after the last time you touched it (scrolling counts).
    LaunchedEffect(diaryOpen, diaryScroll.value / 30, diaryPick, calTick) {
        if (diaryOpen) {
            delay(30_000L)
            diaryOpen = false
        }
    }

    // Notifications and music
    val notifs by NotifRepo.items.collectAsState()
    val media by NotifRepo.media.collectAsState()
    // A track left paused for an hour clears itself from the screen.
    LaunchedEffect(media?.title, media?.artist, media?.playing) {
        val m = media
        if (m != null && !m.playing) {
            kotlinx.coroutines.delay(60 * 60_000L)
            hiddenTrack = m.title + "|" + m.artist
            mediaControls = false
        }
    }

    // Edge lighting
    val edge = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        var lastEdge = 0L
        if (Prefs.edgeLight) NotifRepo.events.collect {
            if (System.currentTimeMillis() - lastEdge < 8000) return@collect
            lastEdge = System.currentTimeMillis()
            repeat(3) {
                edge.animateTo(1f, tween(500))
                edge.animateTo(0f, tween(500))
            }
        }
    }

    // Icon flash: the new notification's icon pulses bigger and brighter for about 3 seconds.
    val flash = remember { Animatable(0f) }
    var flashPkg by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (Prefs.flashIcon) NotifRepo.events.collectLatest { pkg ->
            flashPkg = pkg
            repeat((Prefs.flashSeconds / 0.7f).toInt().coerceAtLeast(1)) { // one pulse takes 0.7 s
                flash.animateTo(1f, tween(350))
                flash.animateTo(0f, tween(350))
            }
            flashPkg = null
        }
    }

    // Night = Do Not Disturb is on. The backlight is lowered by the activity; here the clock, icons and text themselves are
    // dimmed too, because lowering only the backlight can still look very bright on some phones.
    var dnd by remember { mutableStateOf(isDndOn(ctx)) }
    DisposableEffect(Unit) {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                dnd = isDndOn(c)
            }
        }
        ContextCompat.registerReceiver(ctx, r, IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { ctx.unregisterReceiver(r) }
    }
    val inNightHours = remember(now) { inNightHours(ctx) } // re-checked every minute
    val night = dnd && inNightHours
    // Night: dim by the night level. By day: idle at a fraction of full brightness (saves battery on OLED), full for a while after a touch.
    val touched = AodState.brightTouch.value
    val dimK = when {
        night && Prefs.nightDim && AodState.ambientBright.value -> 1f
        night && Prefs.nightDim -> Prefs.nightContent.coerceIn(0.05f, 1f)
        !night && !touched && Prefs.dayDim < 0.98f -> Prefs.dayDim.coerceIn(0.2f, 1f)
        else -> 1f
    }

    // Pixel shift (burn-in protection): jump to a new random spot as soon as the AOD appears, then every 45 seconds.
    val density = LocalDensity.current
    var shift by remember { mutableStateOf(IntOffset.Zero) }
    LaunchedEffect(Unit) {
        if (!Prefs.pixelShift) return@LaunchedEffect
        val (hx, vy) = when (Prefs.shiftAmount) {
            0 -> 12 to 24
            2 -> 40 to 80
            else -> 24 to 48
        }
        while (true) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val night = isNightNow(ctx)
            // By day it only moves up and down (sideways looks untidy); at night it moves sideways too.
            val dx = if (night) with(density) { Random.nextInt(-hx, hx + 1).dp.roundToPx() } else 0
            val dy = with(density) { Random.nextInt(-vy, vy + 1).dp.roundToPx() }
            shift = IntOffset(dx, dy)
            AodState.shiftNote = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date()) + "  moved to ($dx, $dy) px (${if (night) "night: up/down and sideways" else "day: up/down only"})"
            delay(45_000)
        }
    }
    val shiftAnim by animateIntOffsetAsState(shift, tween(2500), label = "shift")

    val activity = ctx as? Activity
    var expanded by remember { mutableStateOf<String?>(null) }
    val pageScroll = rememberScrollState()
    // Opening an alert scrolls back to the top, where the clock is.
    LaunchedEffect(expanded) { pageScroll.scrollTo(0) }
    var showVersion by remember { mutableStateOf(true) }
    // "Hidden WhatsApp. Undo": shown for 7 seconds after a Never-this-app / Never-this-notification tap. No confirmation is ever asked.
    var undo by remember { mutableStateOf<UndoInfo?>(null) }
    LaunchedEffect(undo) {
        if (undo != null) {
            delay(7_000)
            undo = null
        }
    }
    // The version shows for 10 s when the AOD opens, and again for 10 s whenever the top-right corner is tapped.
    var versionTap by remember { mutableIntStateOf(0) }
    LaunchedEffect(versionTap) {
        showVersion = true
        delay(10_000)
        showVersion = false
    }
    // Hold the top-right corner for 2 s: check GitHub for a newer build. If there is one, tap the message to unlock and update.
    var updateMsg by remember { mutableStateOf<String?>(null) }
    var updateAvail by remember { mutableStateOf<Updater.Latest?>(null) }
    val uiScope = rememberCoroutineScope()
    LaunchedEffect(updateMsg) {
        if (updateMsg != null && updateAvail == null) {
            delay(8_000)
            updateMsg = null
        } else if (updateMsg != null) {
            delay(30_000)
            updateMsg = null
            updateAvail = null
        }
    }
    // A newer build: look every half hour in the background and, while one is waiting, flash the notice in the top-right corner every few minutes.
    var pendingUpdate by remember { mutableStateOf<Updater.Latest?>(null) }
    val coveredNow by rememberUpdatedState(covered)
    val nightNow by rememberUpdatedState(night)
    val openNow by rememberUpdatedState(expanded)
    LaunchedEffect(Unit) {
        delay(4_000)
        while (true) {
            if (!coveredNow) {
                if (System.currentTimeMillis() - lastUpdateCheck > 30 * 60_000L) {
                    val (l, err) = withContext(Dispatchers.IO) { Updater.check() }
                    AodLog.limited("updcheck", 20 * 60_000L, "update check: " + (if (err != null) "failed ($err)" else "latest build ${l?.build}, installed ${Updater.installedBuild(ctx)}"))
                    if (err == null) { lastUpdateCheck = System.currentTimeMillis(); lastPending = if (l != null && l.build > Updater.installedBuild(ctx)) l else null }
                }
                pendingUpdate = lastPending
            }
            delay(60_000L)
        }
    }
    fun checkForUpdate() {
        updateAvail = null
        updateMsg = "Checking for updates\u2026"
        uiScope.launch {
            val (l, err) = withContext(Dispatchers.IO) { Updater.check() }
            when {
                err != null -> updateMsg = if (err == "no internet connection") "\u25CB Offline" else "Couldn't check for updates"
                l != null && l.build > Updater.installedBuild(ctx) -> { updateAvail = l; updateMsg = "Update ${l.name} ready \u2013 hold here" }
                else -> updateMsg = "You have the latest (v${appVersion(ctx)})"
            }
        }
    }


    val anywherePx = with(LocalDensity.current) { 160.dp.toPx() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // With anything open (a notification, the weather or battery detail, the calendar list, the diary picker, the music
            // or reader buttons), one tap on any empty part of the screen closes it and puts everything back as normal.
            // (Taps on a button, icon or the clock are taken by them first. A reply being typed is never thrown away this way.)
            .then(
                if (expanded != null || weatherExpanded || calExpanded || diaryOpen || batteryExpanded || mediaControls || readerControls)
                    Modifier.pointerInput(expanded, replying, weatherExpanded, calExpanded, diaryOpen, batteryExpanded, mediaControls, readerControls) {
                        detectTapGestures(onTap = {
                            if (replying == null || replyText.isBlank()) {
                                expanded = null
                                showFull = null
                                replying = null
                                replyText = ""
                                muting = null
                            }
                            weatherExpanded = false
                            calExpanded = false
                            diaryOpen = false
                            batteryExpanded = false
                            mediaControls = false
                            readerControls = false
                        })
                    }
                else Modifier
            )
            // Swipe anywhere (an opt-in): one long, mostly vertical, single-finger swipe up, only while no alert is open
            // (an open alert scrolls instead). Watches the touches without taking them, so taps elsewhere still work.
            .then(
                if (Prefs.openSwipe && Prefs.swipeAnywhere && !covered) Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val start = down.position
                        var dx = 0f
                        var dy = 0f
                        var multi = false
                        var handled = false // something else (a swipe-to-clear, a scroll) already took this swipe
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Final)
                            if (ev.changes.size > 1) multi = true
                            val c = ev.changes.first()
                            if (c.positionChanged() && c.isConsumed) handled = true
                            dx = c.position.x - start.x
                            dy = c.position.y - start.y
                            if (!c.pressed) break
                        }
                        if (!multi && !handled && expanded == null && Math.hypot(dx.toDouble(), dy.toDouble()) > anywherePx) onWake()
                    }
                } else Modifier
            )
            .drawBehind {
                if (edge.value > 0f) drawRoundRect(
                    brush = Brush.sweepGradient(listOf(accent, Color.Cyan, Color.Magenta, accent)),
                    alpha = edge.value * dimK,
                    cornerRadius = CornerRadius(48.dp.toPx()),
                    style = Stroke(16.dp.toPx())
                )
            }
    ) {
        if (!covered) Box(
            Modifier
                .align(Alignment.TopEnd).systemBarsPadding()
                .size(if (updateMsg != null) 300.dp else if (pendingUpdate != null) 120.dp else 72.dp, 56.dp)
                .pointerInput(Unit) {
                    detectTapGestures(
                        // Press and hold for 2 seconds: look for an update.
                        onPress = {
                            val job = uiScope.launch {
                                delay(2_000)
                                if (updateAvail == null && pendingUpdate == null) checkForUpdate()
                            }
                            tryAwaitRelease()
                            job.cancel()
                        },
                        // Press and hold (not a single tap, so a stray touch can't start it): unlock and update.
                        onLongPress = {
                            val l = updateAvail ?: pendingUpdate
                            if (l != null) activity?.let { a -> openIntentAfterUnlock(a, Intent(a, MainActivity::class.java).putExtra("update", true), "update") }
                        },
                        onTap = { versionTap++ }
                    )
                },
            contentAlignment = Alignment.TopEnd
        ) {
            val msg = updateMsg
            if (msg != null) Text(
                msg, color = (if (updateAvail != null) Color(0xFF4FA3FF) else dim).copy(alpha = if (night) 0.6f else 0.95f), fontSize = 12.sp, textAlign = TextAlign.End, maxLines = 1, softWrap = false,
                fontWeight = if (updateAvail != null) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.padding(12.dp)
            ) else if (pendingUpdate != null && !covered) Text(
                "\u25CF Upgrade", color = Color(0xFF4CD97B).copy(alpha = if (night) 0.55f else 0.95f), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                // Drifts with the rest of the screen so it never sits on the same pixels.
                modifier = Modifier.offset { IntOffset(shiftAnim.x.coerceAtMost(0), shiftAnim.y.coerceAtLeast(0)) }.padding(12.dp) // only drifts left and down, never off the corner
            ) else if (showVersion) Text(
                "v${appVersion(ctx)}", color = dim.copy(alpha = 0.5f), fontSize = 11.sp,
                modifier = Modifier.padding(12.dp)
            )
        }
        // On its side: the whole screen is the time, like a bedside clock (turned so it reads the right way up).
        val side = AodState.landscape.intValue
        // A charger has just been connected: say so boldly for a few seconds (the small battery line is easy to miss at night).
        val chargeAt = AodState.chargeAt.longValue
        var chargeFlash by remember { mutableStateOf(false) }
        LaunchedEffect(chargeAt, covered) {
            // Once per connection: straight away if the AOD is up, or when it next appears if the phone lit its own screen first.
            if (chargeAt > 0L && !covered && AodState.chargeFlashed != chargeAt && System.currentTimeMillis() - chargeAt < 90_000L) {
                AodState.chargeFlashed = chargeAt
                chargeFlash = true
                delay(6_000L)
            }
            chargeFlash = false
        }
        if (chargeFlash && !covered) {
            val wireless = remember(battery, chargeAt) { batteryInfo(ctx).wireless }
            // A tap anywhere while it shows puts it away at once.
            ChargeFlash(battery.first, wireless, side, Modifier.fillMaxSize().zIndex(5f).onTapOnly { chargeFlash = false })
        }
        if (!covered && side != 0) {
            val hC = colorOr(Prefs.clockColor, accent)
            val mC = when {
                Prefs.clockMinColor != 0 -> Color(Prefs.clockMinColor)
                Prefs.clockStyle == 0 -> hC
                else -> hC.copy(alpha = 0.65f)
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .offset { shiftAnim }
                    .graphicsLayer { alpha = dimK }
                    .layout { measurable, c ->
                        // Lay it out as if the screen were the other way round, then turn it.
                        val p = measurable.measure(androidx.compose.ui.unit.Constraints(maxWidth = c.maxHeight, maxHeight = c.maxWidth))
                        layout(c.maxWidth, c.maxHeight) {
                            p.placeWithLayer((c.maxWidth - p.width) / 2, (c.maxHeight - p.height) / 2) { rotationZ = if (side > 0) 90f else -90f }
                        }
                    }
                    .tapOrTriple(onTap = {}, onTriple = onWake),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (Prefs.clockStyle == 3) {
                        AnalogClock(now, Prefs.analogFace, hC, mC, colorOr(Prefs.infoColor, dim), minOf(maxWidth, maxHeight) * 0.9f)
                    } else {
                        val hh = SimpleDateFormat(if (Prefs.use24h) "HH" else "h", Locale.getDefault()).format(Date(now))
                        val mm = SimpleDateFormat("mm", Locale.getDefault()).format(Date(now))
                        // As big as fits: five characters across, or the height.
                        val sz = minOf(maxWidth.value / 3.0f, maxHeight.value * 0.95f).sp
                        Text(
                            buildAnnotatedString {
                                withStyle(SpanStyle(color = hC)) { append(hh) }
                                withStyle(SpanStyle(color = mC)) { append(":$mm") }
                            },
                            fontFamily = family, fontWeight = FontWeight.Light, fontSize = sz, maxLines = 1, softWrap = false
                        )
                    }
                }
            }
        }
        // Festive theme (December): snow and a string of lights behind everything.
        if (!covered && side == 0 && Holiday.active(now)) HolidayLayer(now, touched, accent, Modifier.fillMaxSize().graphicsLayer { alpha = dimK })
        if (!covered && side == 0) Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                // Alert open: if everything is too tall for the screen, the page scrolls so no text is ever stuck off the bottom.
                .then(if (expanded != null) Modifier.verticalScroll(pageScroll) else Modifier)
                .padding(24.dp)
                // Modern pins the info row to the top edge, so leave room for the pixel shift to move it without running off the screen.
                .then(if (Prefs.layoutStyle == 1 && Prefs.pixelShift) {
                    val (px, py) = when (Prefs.shiftAmount) { 0 -> 12 to 24; 2 -> 40 to 80; else -> 24 to 48 }
                    Modifier.padding(horizontal = px.dp, vertical = py.dp)
                } else Modifier)
                .offset { shiftAnim }
                .graphicsLayer { alpha = dimK },
            horizontalAlignment = Alignment.CenterHorizontally,
            // With an alert open everything starts at the top (more room, and nothing re-centres as buttons come and go).
            verticalArrangement = Arrangement.spacedBy(Prefs.blockGap.dp, if (expanded != null) Alignment.Top else Alignment.CenterVertically)
        ) {
            val order = remember { Prefs.orderList() }
            // With an alert open the clock shrinks to make room for the message and its buttons.
            val scale = Prefs.clockScale * (if (expanded != null) 0.5f else 1f)
            val h = SimpleDateFormat(if (Prefs.use24h) "HH" else "h", Locale.getDefault()).format(Date(now))
            val m = SimpleDateFormat("mm", Locale.getDefault()).format(Date(now))
            val hourC = colorOr(Prefs.clockColor, accent)
            val minC = when {
                Prefs.clockMinColor != 0 -> Color(Prefs.clockMinColor)
                Prefs.clockStyle == 0 -> hourC
                else -> hourC.copy(alpha = 0.65f)
            }
            val infoC = colorOr(Prefs.infoColor, dim)
            // Battery current (like the Ampere app) and charging type, re-read every minute.
            val bat = remember(now, battery, batTick) { batteryInfo(ctx) }
            val batteryText = if (Prefs.showBattery && battery.first >= 0) batteryLine(battery.first, battery.second, bat, Prefs.showMilliamps, batteryExpanded) else null
            val weatherText = weather?.takeIf { Prefs.showWeather }?.let { wx ->
                val base = WeatherRepo.format(wx, Prefs.fahrenheit, if (weatherExpanded) 2 else Prefs.weatherStyle)
                if (!weatherExpanded) base else {
                    // Expanded: where, the forecast, and when it was last updated (it is refreshed the moment you tap).
                    val at = Prefs.wTime
                    val updated = when {
                        weatherStatus.contains("updating") -> "\u21BB updating\u2026"
                        weatherStatus.contains("couldn't") -> "couldn't update; showing the forecast from ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at))}"
                        at > 0 && System.currentTimeMillis() - at < 90_000 -> "\u2713 Updated just now"
                        at > 0 -> "Updated ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at))}"
                        else -> ""
                    }
                    (if (Prefs.wPlace.isNotBlank()) "\uD83D\uDCCD ${Prefs.wPlace}\n" else "") + base + (if (updated.isNotEmpty()) "\n$updated" else "")
                }
            }

            // The next alarm, if one is set ("07:30", "Tomorrow 07:30", "Wed 07:30").
            val alarmText: String? = run {
                val alarmAt = if (Prefs.showAlarm) remember(now) { NextAlarm.read(ctx) } else null
                if (alarmAt != null && alarmAt > now) {
                    val tf = SimpleDateFormat(if (Prefs.use24h) "HH:mm" else "h:mm a", Locale.getDefault())
                    val dayStart = java.util.Calendar.getInstance().apply { timeInMillis = now; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
                    val days = ((alarmAt - dayStart) / 86_400_000L).toInt()
                    val prefix = when { days <= 0 -> ""; days == 1 -> "Tomorrow "; else -> SimpleDateFormat("EEE ", Locale.getDefault()).format(Date(alarmAt)) }
                    "\u23F0 ${if (NextAlarm.estimated) "~" else ""}$prefix${tf.format(Date(alarmAt))}"
                } else null
            }
            val modern = Prefs.layoutStyle == 1
            // Modern look: a faint rounded outline round the appointment and the music.
            val cardMod = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(accent.copy(alpha = 0.06f), RoundedCornerShape(16.dp))
                .border(1.dp, accent.copy(alpha = 0.22f), RoundedCornerShape(16.dp)).padding(horizontal = 10.dp, vertical = 4.dp)
            // Reading a long message: the weather, battery, calendar and music lines step aside so everything still fits on screen.
            val reading = showFull != null && showFull == expanded
            val replyingNow = replying != null && replying == expanded
            // Blocks are drawn in the order chosen in Settings.
            if (!modern && Holiday.active(now) && expanded == null && !reading && !replyingNow) Line(Holiday.greeting(now), infoC, 15, Modifier.padding(top = 18.dp))
            val sequence = if (modern) listOf("INFO", "FILL", "LOGO", "GREET", "CLOCK", "GAP", "CALENDAR", "MUSIC", "NOTIFS", "FILLEND") else order
            sequence.forEachIndexed { idx, key ->
                if (reading && key in setOf("BATTERY", "WEATHER", "CALENDAR", "MUSIC", "INFO")) return@forEachIndexed
                if (replyingNow && key != "NOTIFS") return@forEachIndexed // typing a reply: only the message and the reply box
                when (key) {
                    // Modern: with nothing open, the gaps stretch so the info row sits at the top and the cards and icons at the bottom.
                    "FILL" -> if (expanded == null) androidx.compose.foundation.layout.Spacer(Modifier.weight(0.55f))
                    "FILLEND" -> if (expanded == null) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    "GAP" -> androidx.compose.foundation.layout.Spacer(Modifier.height(if (expanded == null) 20.dp else 4.dp))
                    "GREET" -> if (Holiday.active(now) && expanded == null) Line(Holiday.greeting(now), infoC, 15, Modifier.padding(top = 6.dp))
                    // Modern: date, battery, alarm and weather in one small row.
                    "INFO" -> FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
                        val dim2 = infoC.copy(alpha = 0.85f)
                        if (Prefs.showDate) Text(SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM"), Locale.getDefault()).format(Date(now)), color = dim2, fontSize = 14.sp)
                        batteryText?.let { Text(it, color = dim2, fontSize = 14.sp, modifier = Modifier.onTapOnly { batteryExpanded = !batteryExpanded }) }
                        weatherText?.let { w ->
                            val first = if (weatherExpanded) w else (w.lines().firstOrNull { "\u00B0" in it } ?: w.lines().first())
                            // Tap: expand (and refresh). Tap again: open the weather app. Same as Classic.
                            Text(first, color = dim2, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.onTapOnly {
                                if (!weatherExpanded) {
                                    weatherExpanded = true
                                    if (System.currentTimeMillis() - Prefs.wTime > 20_000L) refreshWeather()
                                } else {
                                    weatherExpanded = false
                                    activity?.let { act -> openWeather(act) }
                                }
                            })
                        }
                    }

                    "LOGO" -> Logo(accent)

                    "CLOCK" -> {
                        // Triple-tap the clock to reach the lock screen. Nothing else on the screen unlocks.
                        val tz2 = if (Prefs.tz2On) runCatching { java.util.TimeZone.getTimeZone(Prefs.tz2Id) }.getOrNull() else null
                        // One clock face in any time zone at any size.
                        @Composable
                        fun Face(tz: java.util.TimeZone, sc: Float) {
                            val hf = SimpleDateFormat(if (Prefs.use24h) "HH" else "h", Locale.getDefault()).apply { timeZone = tz }
                            val mf = SimpleDateFormat("mm", Locale.getDefault()).apply { timeZone = tz }
                            val fh = hf.format(Date(now)); val fm = mf.format(Date(now))
                            when (Prefs.clockStyle) {
                                3 -> AnalogClock(now, Prefs.analogFace, hourC, minC, infoC, (230 * sc).dp, tz)
                                0 -> Text(
                                    buildAnnotatedString {
                                        withStyle(SpanStyle(color = hourC)) { append(fh) }
                                        withStyle(SpanStyle(color = minC)) { append(":$fm") }
                                    },
                                    fontFamily = family, fontWeight = FontWeight.Light, fontSize = (88 * sc).sp
                                )
                                1 -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(fh, color = hourC, fontFamily = family, fontWeight = FontWeight.Bold, fontSize = (110 * sc).sp, lineHeight = (100 * sc).sp)
                                    Text(fm, color = minC, fontFamily = family, fontWeight = FontWeight.Light, fontSize = (110 * sc).sp, lineHeight = (100 * sc).sp)
                                }
                                else -> Text(
                                    buildAnnotatedString {
                                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = hourC)) { append(fh) }
                                        withStyle(SpanStyle(fontWeight = FontWeight.Light, color = minC)) { append(":$fm") }
                                    },
                                    fontFamily = family, fontSize = (88 * sc).sp
                                )
                            }
                        }
                        val here = java.util.TimeZone.getDefault()
                        // "London", plus the weekday when it is not the same day there.
                        val label = if (tz2 != null) {
                            val df = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
                            val other = df.apply { timeZone = tz2 }.format(Date(now)) != df.apply { timeZone = here }.format(Date(now))
                            Prefs.tz2Name + if (other) " \u00B7 " + SimpleDateFormat("EEE", Locale.getDefault()).apply { timeZone = tz2 }.format(Date(now)) else ""
                        } else ""
                        val layout = Prefs.tz2Layout
                        if (tz2 == null) {
                            Box(Modifier.tapOrTriple(onTap = {}, onTriple = onWake).padding(8.dp)) { Face(here, scale) }
                        } else if (layout == 2) {
                            // Side by side, each a little smaller so both fit.
                            Row(Modifier.tapOrTriple(onTap = {}, onTriple = onWake).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) { Face(here, scale * 0.52f); Text("Here", color = infoC, fontSize = 13.sp) }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) { Face(tz2, scale * 0.52f); Text(label, color = infoC, fontSize = 13.sp) }
                            }
                        } else {
                            Column(Modifier.tapOrTriple(onTap = {}, onTriple = onWake).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Face(here, scale)
                                when (layout) {
                                    1 -> { Face(tz2, scale); Text(label, color = infoC, fontSize = 14.sp) }
                                    3 -> Text(
                                        SimpleDateFormat(if (Prefs.use24h) "HH:mm" else "h:mm a", Locale.getDefault()).apply { timeZone = tz2 }.format(Date(now)) + "  " + label,
                                        color = infoC, fontSize = 20.sp
                                    )
                                    else -> { Face(tz2, scale * 0.4f); Text(label, color = infoC, fontSize = 13.sp) }
                                }
                            }
                        }
                    }

                    "DATE" -> if (Prefs.showDate) {
                        val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEMMMMd")
                        Line(SimpleDateFormat(pattern, Locale.getDefault()).format(Date(now)), infoC, 18)
                    }

                    // Just the percentage; tap once for the charging detail, tap again to hide it.
                    "BATTERY" -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        batteryText?.let {
                            Line(it, infoC, 16, Modifier.onTapOnly { batteryExpanded = !batteryExpanded }.padding(vertical = 4.dp))
                        }
                        alarmText?.let { Line(it, infoC, 16, Modifier.alarmHold { activity?.let { a -> openAlarmApp(a) } }.padding(vertical = 4.dp)) }
                    }

                    "WEATHER" -> weatherText?.let { w ->
                        Line(
                            if (weatherExpanded) w else w + weatherStatus, infoC, 16,
                            Modifier
                                .onTapOnly {
                                    if (!weatherExpanded) {
                                        weatherExpanded = true
                                        // Refresh the moment you tap (not more than every 20 s), so the forecast is the latest.
                                        if (System.currentTimeMillis() - Prefs.wTime > 20_000L) refreshWeather()
                                    } else {
                                        weatherExpanded = false
                                        activity?.let { act -> openWeather(act) }
                                    }
                                }
                                .padding(vertical = 4.dp)
                        )
                    }

                    // Swipe the next appointment away, or triple-tap it to open it in the calendar.
                    "CALENDAR" -> if (Prefs.showCalendar) Column(if (modern && (event != null || alarmText != null)) cardMod else Modifier, horizontalAlignment = Alignment.CenterHorizontally) {
                    event?.let { ev ->
                        // Collapsed: whose diary, the start time and the title. Tap once to add the end time.
                        val timeFmt = SimpleDateFormat(if (Prefs.use24h) "HH:mm" else "h:mm a", Locale.getDefault())
                        val open = calExpanded || Prefs.calendarStyle == 1
                        // Not today? Say so: "Tomorrow", or the date further out.
                        val dayDiff = run {
                            val a = java.util.Calendar.getInstance().apply { timeInMillis = now; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }
                            val b = java.util.Calendar.getInstance().apply { timeInMillis = ev.begin; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }
                            Math.round((b.timeInMillis - a.timeInMillis) / 86_400_000.0).toInt()
                        }
                        val dayText = when {
                            ev.begin <= now || dayDiff <= 0 -> ""
                            dayDiff == 1 -> "Tomorrow "
                            else -> SimpleDateFormat("EEE d MMM ", Locale.getDefault()).format(Date(ev.begin))
                        }
                        val span = if (ev.begin <= now) "Now until ${timeFmt.format(Date(ev.end))}" else "$dayText${timeFmt.format(Date(ev.begin))} \u2013 ${timeFmt.format(Date(ev.end))}"
                        val startText = if (ev.begin <= now) "Now" else "$dayText${timeFmt.format(Date(ev.begin))}"
                        val head = if (ev.calendar.isNotBlank()) "${ev.calendar} \u00B7 $span" else span
                        Line(
                            (if (ev.color != 0) "" else "\uD83D\uDCC5 ") + (if (open) "$head\n${ev.title}" else "$startText  ${ev.title}"), infoC, 14,
                            dot = if (ev.color != 0) Color(ev.color or 0xFF000000.toInt()) else null,
                            modifier = Modifier
                                // Swipe right: remove it. Swipe left: snooze it until 10 minutes before it starts.
                                .swipeAway(onLeft = {
                                    val nowMs = System.currentTimeMillis()
                                    val tenBefore = ev.begin - 10 * 60_000L
                                    val until = if (tenBefore > nowMs) tenBefore else ev.begin
                                    if (until > nowMs) {
                                        CalendarRepo.snooze(ev, until)
                                        event = null
                                        calExpanded = false
                                        calTick++
                                        undo = UndoInfo(
                                            if (tenBefore > nowMs) "Snoozed until ${timeFmt.format(Date(until))}, 10 minutes before" else "Snoozed until it starts at ${timeFmt.format(Date(until))}"
                                        ) {
                                            CalendarRepo.unsnooze(ev)
                                            calTick++
                                        }
                                    } else {
                                        // Already under way: nothing to snooze to, so remove it.
                                        CalendarRepo.dismiss(ev)
                                        event = null
                                        calExpanded = false
                                        calTick++
                                        undo = UndoInfo("Removed: ${ev.title.take(30)}") { CalendarRepo.undismiss(ev); calTick++ }
                                    }
                                }) {
                                    CalendarRepo.dismiss(ev)
                                    event = null
                                    calExpanded = false
                                    calTick++
                                    undo = UndoInfo("Removed: ${ev.title.take(30)}") { CalendarRepo.undismiss(ev); calTick++ }
                                }
                                .tapOrTriple(
                                    onTap = { calExpanded = !calExpanded },
                                    onTriple = { activity?.let { a -> openCalendarEvent(a, ev) } },
                                    delaySingle = true,
                                    sidewaysToo = false
                                )
                                .padding(vertical = 6.dp)
                        )
                    }
                    // Modern: the next alarm lives in this card, under the appointment.
                    if (modern) alarmText?.let { Line(it, infoC, 14, Modifier.alarmHold { activity?.let { a -> openAlarmApp(a) } }.padding(bottom = 2.dp)) }
                    // The diary: always there, whatever the calendar line is (or isn't) showing. Tap to list what's coming up.
                    val timeFmt2 = SimpleDateFormat(if (Prefs.use24h) "HH:mm" else "h:mm a", Locale.getDefault())
                    Line(if (diaryOpen) "\uD83D\uDCC5 Diary \u25B4" else "\uD83D\uDCC5 Diary \u25BE", infoC.copy(alpha = 0.75f), 12, Modifier.onTapOnly { diaryOpen = !diaryOpen }.padding(vertical = 4.dp))
                    if (diaryOpen) {
                        val nowD = now
                        // Which diary: all of them, or any number (remembered). Each has its own colour.
                        val diaries = diaryRows.map { it.ev.calendar }.filter { it.isNotBlank() }.distinct()
                        val picks = diaryPick.filter { it in diaries }.toSet() // none = every diary
                        val colourOf = diaryRows.associate { it.ev.calendar to it.color }
                        fun short(d: String) = if (d.contains('@') && diaries.count { x -> x.substringBefore('@') == d.substringBefore('@') } == 1) d.substringBefore('@') else d
                        if (diaries.size > 1) FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            HideChip("All", infoC, if (picks.isEmpty()) "\u25CF" else "\u25CB", primary = picks.isEmpty()) { diaryPick = emptySet(); Prefs.diaryPicks = emptySet(); calTick++ }
                            // Tap any number of diaries to follow just those; tap one again to drop it.
                            diaries.forEach { d ->
                                val on = d in picks
                                HideChip(short(d), Color(colourOf[d] ?: 0xFFFFFFFF.toInt()), if (on) "\u2611" else "\u2610", primary = on) {
                                    val next = if (on) picks - d else picks + d
                                    diaryPick = next; Prefs.diaryPicks = next; calTick++
                                }
                            }
                        }
                        val visibleRows = if (picks.isEmpty()) diaryRows else diaryRows.filter { it.ev.calendar in picks }
                        if (visibleRows.isEmpty()) Line("Nothing coming up", infoC, 13)
                        // A scroll window: swipe the list to look as far ahead as you like.
                        val dayStart = { ms: Long -> java.util.Calendar.getInstance().apply { timeInMillis = ms; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.42f).dp)
                                .verticalScroll(diaryScroll)
                                .padding(horizontal = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            var lastDay = -1L
                            visibleRows.forEach { r ->
                                val d0 = dayStart(maxOf(r.ev.begin, nowD))
                                val dayDiff = Math.round((d0 - dayStart(nowD)) / 86_400_000.0).toInt()
                                if (d0 != lastDay) {
                                    lastDay = d0
                                    val head = when {
                                        dayDiff <= 0 -> "Today"
                                        dayDiff == 1 -> "Tomorrow"
                                        else -> SimpleDateFormat("EEEE d MMM", Locale.getDefault()).format(Date(d0)) +
                                            "  \u00B7  " + (if (dayDiff >= 14) "in ${dayDiff / 7} weeks" else "in $dayDiff days")
                                    }
                                    Text(head, color = infoC, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                                }
                                val faded = r.hidden.isNotEmpty()
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .tapOrTriple(onTap = {}, onTriple = { activity?.let { a -> openCalendarEvent(a, r.ev) } }, swipeOpens = false, onLong = { activity?.let { a -> openCalendarEvent(a, r.ev) } })
                                        .padding(vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(Modifier.size(9.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(r.color).copy(alpha = if (faded) 0.4f else 1f)))
                                    Text(
                                        if (r.ev.begin <= nowD) "now" else timeFmt2.format(Date(r.ev.begin)),
                                        color = infoC.copy(alpha = if (faded) 0.5f else 1f), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(start = 8.dp).width(52.dp)
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(r.ev.title, color = infoC.copy(alpha = if (faded) 0.5f else 1f), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (faded) Text(r.hidden + " on the AOD", color = infoC.copy(alpha = 0.55f), fontSize = 10.sp)
                                    }
                                    if (faded) Text(
                                        "\u21BA Show",
                                        color = infoC, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                        modifier = Modifier.onTapOnly { CalendarRepo.restore(r.ev); calTick++ }.padding(start = 8.dp, top = 6.dp, bottom = 6.dp, end = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                    } else Unit

                    "MUSIC" -> { media?.takeIf { Prefs.showMusic && !(it.title + "|" + it.artist == hiddenTrack && !it.playing) }?.let {
                        Line(
                            (if (it.playing) "\u266A " else "\u23F8 ") + it.title + if (it.artist.isNotBlank()) " \u2013 ${it.artist}" else "", infoC, 14,
                            // Swipe sideways to clear a paused track (it comes back by itself if it plays again).
                            Modifier.swipeAway {
                                hiddenTrack = it.title + "|" + it.artist
                                mediaControls = false
                                undo = UndoInfo("Cleared: ${it.title.take(30)}") { hiddenTrack = "" }
                            }.onTapOnly { mediaControls = !mediaControls }.then(if (modern) cardMod else Modifier).padding(vertical = 4.dp)
                        )
                        // Back 15 s, pause or play, stop, forward 15 s. Only after you've tapped the title, and (like every touch)
                        // never while the pocket guard says the phone is covered.
                        if (mediaControls) FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            HideChip("Start", infoC, "\u23EE") { NotifService.mediaRestart(); mediaTick++ }
                            HideChip("15 s", infoC, "\u23EA") { NotifService.mediaSeek(-15_000); mediaTick++ }
                            HideChip(if (it.playing) "Pause" else "Play", infoC, if (it.playing) "\u23F8" else "\u25B6") { NotifService.mediaPlayPause(); mediaTick++ }
                            HideChip("Stop", infoC, "\u23F9") { NotifService.mediaStop(); mediaControls = false }
                            HideChip("15 s", infoC, "\u23E9") { NotifService.mediaSeek(15_000); mediaTick++ }
                            if (it.canLike) HideChip(if (it.liked) "Liked" else "Like", infoC, if (it.liked) "\u2665" else "+") { NotifService.mediaLike(); mediaTick++ }
                        }
                    }
                    // A reader or player with no media session (e.g. a text-to-speech app): its own buttons, after one tap on the line.
                    if (Prefs.showMusic && media?.playing != true) players.firstOrNull()?.let { pl ->
                        Line(
                            "\uD83D\uDD0A ${pl.app}" + if (pl.title.isNotBlank()) ": ${pl.title}" else "", infoC, 14,
                            Modifier.onTapOnly { readerControls = !readerControls }.padding(vertical = 4.dp)
                        )
                        if (readerControls) FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            pl.actions.forEach { (label, pi) ->
                                HideChip(label, infoC, "\u25B8") {
                                    try {
                                        pi.send()
                                    } catch (e: Exception) {
                                        AodLog.add("player button failed: ${e.message}")
                                    }
                                    AodLog.add("player button \"$label\" (${pl.pkg})")
                                    mediaTick++
                                }
                            }
                        }
                    }
                    }

                    "NOTIFS" -> if (Prefs.showNotifs && notifs.isNotEmpty()) {
                        val expandedPkg = notifs.firstOrNull { it.key == expanded }?.pkg
                        if (!replyingNow) FlowRow(
                            Modifier.padding(top = 8.dp).fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
                        ) {
                            notifs.distinctBy { it.pkg }.take(24).forEach { n ->
                                (if (Prefs.iconStyle == 2 || n.iconSolid) (n.appIcon ?: n.icon) else n.icon)?.let {
                                    val flashing = n.pkg == flashPkg
                                    val selected = n.pkg == expandedPkg
                                    val count = notifs.count { x -> x.pkg == n.pkg }
                                    Box(contentAlignment = Alignment.TopEnd) {
                                    Image(
                                        it.asImageBitmap(), null,
                                        Modifier
                                            .tapOrTriple(
                                                onTap = { expanded = if (selected) null else n.key },
                                                onTriple = { activity?.let { a -> openNotification(a, n) } }, // triple-tap an icon to open its app
                                                onLong = { activity?.let { a -> openNotification(a, n) } } // or press and hold
                                            )
                                            .alpha(if (Prefs.iconStyle != 0 && !selected) 0.8f else 1f)
                                            .padding(10.dp)
                                            .size(26.dp)
                                            .drawBehind {
                                                // A white ring around the icon for the few seconds after a new alert.
                                                if (flashing) drawCircle(
                                                    Color.White.copy(alpha = 0.55f + 0.45f * flash.value),
                                                    radius = size.minDimension / 2 + 7.dp.toPx(),
                                                    style = Stroke(width = 2.5.dp.toPx())
                                                )
                                            }
                                            .graphicsLayer {
                                                val k = if (flashing) flash.value else 0f
                                                scaleX = 1f + 0.7f * k
                                                scaleY = 1f + 0.7f * k
                                            },
                                        colorFilter = if (flashing && Prefs.iconStyle == 0) ColorFilter.tint(Color.White) else iconTint(n, selected, accent, dim)
                                    )
                                    // A small red dot on apps whose notification can be replied to (WhatsApp, messages, ...).
                                    if (Prefs.allowReply && notifs.any { x -> x.pkg == n.pkg && x.reply != null }) Box(
                                        Modifier.align(Alignment.BottomEnd).padding(end = 7.dp, bottom = 7.dp).size(9.dp).background(Color(0xFFFF3B30), CircleShape)
                                    )
                                    // Several alerts from one app: show how many.
                                    if (count > 1 && Prefs.showBadge) Text(
                                        "$count", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(top = 4.dp, end = 4.dp).background(accent, CircleShape).padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                    }
                                }
                            }
                        }
                        val shown = if (Prefs.showPreview && !reading && !replyingNow) notifs.take(3) else notifs.filter { it.key == expanded }
                        Column(Modifier.padding(top = 4.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            shown.forEach { n ->
                                val open = n.key == expanded
                                val txt = listOf(n.title, n.text).filter { it.isNotBlank() }.joinToString(": ")
                                // Tap an open message once to read all of it (and again to fold it back up).
                                // (An app that sends no separate long version, as plain notifications do, has its whole text in the normal one.)
                                val fullTxt = listOf(n.title, n.full.ifBlank { n.text }).filter { it.isNotBlank() }.joinToString(": ")
                                // More to read: the app sent a longer version, or what we show is simply cut off by the 3-line preview.
                                var cut by remember(n.key) { mutableStateOf(false) }
                                val hasMore = (n.full.isNotBlank() && n.full.trim() != n.text.trim() && fullTxt.length > txt.length) || cut
                                val all = open && showFull == n.key && hasMore
                                val scroll = rememberScrollState()
                                // A long message gets a window about a third of the screen tall and scrolls inside it.
                                val maxMsgH = (LocalConfiguration.current.screenHeightDp * 0.34f).dp
                                if (open && n.sentAt > 0L) {
                                    val cal = java.util.Calendar.getInstance()
                                    val sameDay = run {
                                        val a = java.util.Calendar.getInstance().apply { timeInMillis = n.sentAt }
                                        a.get(java.util.Calendar.YEAR) == cal.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == cal.get(java.util.Calendar.DAY_OF_YEAR)
                                    }
                                    val tf = SimpleDateFormat(if (Prefs.use24h) "HH:mm" else "h:mm a", Locale.getDefault())
                                    val stamp = (if (sameDay) "Today " else SimpleDateFormat("EEE d MMM ", Locale.getDefault()).format(Date(n.sentAt))) + tf.format(Date(n.sentAt))
                                    Text("Received $stamp", color = dim.copy(alpha = 0.7f), fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 2.dp))
                                }
                                Text(
                                    "${n.app} · ${if (all) fullTxt else txt}",
                                    color = dim.copy(alpha = if (open) 0.9f else 0.55f), fontSize = if (open) 15.sp else 13.sp,
                                    maxLines = if (all) Int.MAX_VALUE else if (open) 3 else 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                                    onTextLayout = { if (!all && open) cut = it.hasVisualOverflow },
                                    modifier = (if (all) Modifier.heightIn(max = maxMsgH).verticalScroll(scroll) else Modifier)
                                        .swipeAway {
                                            // Clears this one; the next alert from the same app (if any) comes up.
                                            val next = heldPosition(notifs.filter { x -> x.pkg == n.pkg }, n)
                                            NotifService.dismiss(n.key)
                                            if (expanded == n.key) expanded = next
                                        }
                                        .tapOrTriple(
                                            onTap = {
                                                if (open) {
                                                    if (hasMore) showFull = if (showFull == n.key) null else n.key
                                                    AodLog.add("message tapped pkg=${n.pkg} hasMore=$hasMore textLen=${n.text.length} fullLen=${n.full.length}")
                                                } else expanded = n.key
                                            },
                                            onTriple = { activity?.let { a -> openNotification(a, n) } },
                                            delaySingle = true,
                                            swipeOpens = false, // the message scrolls and clears by swiping; press and hold, or the Open button
                                            onLong = { activity?.let { a -> openNotification(a, n) } }
                                        )
                                        .padding(vertical = 6.dp, horizontal = 8.dp)
                                )
                                if (open && hasMore) Text(
                                    if (all) "\u25B4 Tap to fold up" else "\u25BE Tap to read all",
                                    color = dim.copy(alpha = 0.6f), fontSize = 12.sp, textAlign = TextAlign.Center,
                                    modifier = Modifier.onTapOnly { showFull = if (showFull == n.key) null else n.key }.padding(bottom = 4.dp, start = 12.dp, end = 12.dp)
                                )
                                if (open && replyingNow) ReplyBox(
                                    text = replyText, onText = { replyText = it }, color = dim, accent = accent,
                                    onCancel = { replying = null; replyText = "" },
                                    onSend = {
                                        val ok = sendReply(ctx, n, replyText)
                                        AodLog.add("reply to ${n.pkg} sent=$ok chars=${replyText.length}")
                                        if (ok) {
                                            // You've answered, so it counts as read: tell the app (if it has "Mark as read") and take it off the AOD.
                                            // The app often re-posts the chat with your reply added within a second, so clear it once more shortly after.
                                            try {
                                                n.markRead?.actionIntent?.send()
                                            } catch (e: Exception) {
                                                AodLog.add("mark as read after reply failed: ${e.message}")
                                            }
                                            NotifService.dismiss(n.key)
                                            expanded = heldPosition(notifs.filter { x -> x.pkg == n.pkg }, n)
                                            uiScope.launch {
                                                delay(1_500); NotifService.dismiss(n.key) // one quick re-clear only, so a new message isn't caught by it
                                            }
                                        }
                                        replying = null; replyText = ""
                                        replyNote = if (ok) "Reply sent to ${n.app}" else "Couldn't send the reply"
                                    }
                                )
                                // One-tap reply starters under an open message: the phone's suggested replies, then yours. Tapping one only
                                // fills the reply box; nothing is sent until you press and hold "Hold to send".
                                if (open && !replyingNow && n.reply != null && Prefs.allowReply) {
                                    // Replies that fit this message: the phone's own suggestions, then Google's on-device model, then simple
                                    // rules. Your own quick replies only fill in when nothing fits (so a photo isn't offered "On my way").
                                    var ctxReplies by remember(n.key, n.text) { mutableStateOf<List<String>>(emptyList()) }
                                    LaunchedEffect(n.key, n.text) { ctxReplies = SmartReplies.suggest(n) }
                                    val contextual = (n.suggestions + ctxReplies).distinct().take(4)
                                    val custom = Prefs.quickReplies.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                                    val quick = (if (contextual.size >= 2) contextual else contextual + custom).distinct().take(6)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        // "Reply" comes first, in the accent colour so it stands apart from the clearing buttons below.
                                        HideChip("Reply", accent, "\u21A9", primary = true) { replying = n.key; replyText = "" }
                                        quick.forEach { q -> HideChip(q, dim, "\u21A9") { replying = n.key; replyText = q } }
                                    }
                                }
                                if (open && !replyingNow) FlowRow(
                                    modifier = Modifier.padding(top = if (n.reply != null && Prefs.allowReply) 14.dp else 0.dp), // the clearing buttons sit apart from the reply ones
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val same = notifs.filter { x -> x.pkg == n.pkg }
                                    val pos = same.indexOfFirst { x -> x.key == n.key } + 1
                                    HideChip("Clear this", dim, primary = true) {
                                        val next = heldPosition(same, n)
                                        NotifService.dismiss(n.key)
                                        expanded = next
                                    }
                                    n.markRead?.let { a ->
                                        HideChip("Mark as read", dim, "\u2713") {
                                            val ok = try {
                                                a.actionIntent.send()
                                                true
                                            } catch (e: Exception) {
                                                AodLog.add("mark as read failed: ${e.message}")
                                                false
                                            }
                                            AodLog.add("mark as read pkg=${n.pkg} sent=$ok")
                                            if (ok) {
                                                val next = heldPosition(same, n)
                                                NotifService.dismiss(n.key)
                                                expanded = next
                                            }
                                        }
                                    }
                                    n.archive?.let { a ->
                                        HideChip("Archive", dim, "\uD83D\uDCE5") {
                                            val ok = try {
                                                a.actionIntent.send()
                                                true
                                            } catch (e: Exception) {
                                                AodLog.add("archive failed: ${e.message}")
                                                false
                                            }
                                            AodLog.add("archive pkg=${n.pkg} sent=$ok")
                                            if (ok) {
                                                val next = heldPosition(same, n)
                                                NotifService.dismiss(n.key)
                                                expanded = next
                                            }
                                        }
                                    }
                                    // A plain button for the same thing as double-tapping the message: unlock, then open it in its app.
                                    HideChip("Open", dim, "\u2197") { activity?.let { a -> openNotification(a, n) } }
                                    if (same.size > 1) {
                                        HideChip("Clear all ${same.size}", dim) {
                                            NotifService.dismissAll(same.map { x -> x.key })
                                            expanded = null
                                        }
                                        HideChip("Next ($pos/${same.size})", dim, "›") { expanded = same[pos % same.size].key }
                                    }
                                    HideChip("Mute\u2026", dim, "\uD83D\uDD15") { muting = if (muting == n.key) null else n.key }
                                    HideChip("Never this app", dim) {
                                        Prefs.blocked = Prefs.blocked + n.pkg
                                        NotifService.refreshNow()
                                        expanded = null
                                        undo = UndoInfo("Hidden: ${n.app}") {
                                            Prefs.blocked = Prefs.blocked - n.pkg
                                            NotifService.refreshNow()
                                        }
                                    }
                                    HideChip("Never this notification", dim) {
                                        Prefs.muted = Prefs.muted + "${n.pkg}|${n.title}"
                                        NotifService.refreshNow()
                                        expanded = null
                                        undo = UndoInfo("Hidden: this notification") {
                                            Prefs.muted = Prefs.muted - "${n.pkg}|${n.title}"
                                            NotifService.refreshNow()
                                        }
                                    }
                                }
                                // "Mute for how long": hides this conversation (same sender or chat) from the AOD for a while; it is not muted in the app itself.
                                if (open && !replyingNow && muting == n.key) FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf("15 min" to 15L, "1 hour" to 60L, "8 hours" to 480L, "1 day" to 1440L, "1 week" to 10080L).forEach { (label, mins) ->
                                        HideChip(label, dim, "\uD83D\uDD15") {
                                            Prefs.muteFor(n.pkg, n.title, mins * 60_000L)
                                            NotifService.refreshNow()
                                            NotifService.refreshAt(mins * 60_000L)
                                            muting = null
                                            expanded = heldPosition(notifs.filter { x -> x.pkg == n.pkg && x.title != n.title }.ifEmpty { notifs.filter { x -> x.pkg == n.pkg } }, n)
                                            undo = UndoInfo("Muted ${n.title.ifBlank { n.app }} on the AOD for $label") {
                                                Prefs.unmute(n.pkg, n.title)
                                                NotifService.refreshNow()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        // Fingerprint marker over an in-screen sensor. Hidden while anything is open, so it never covers a message or its buttons.
        if (Prefs.fpMarker && !covered && side == 0 && expanded == null && replying == null && undo == null && replyNote == null &&
            !weatherExpanded && !calExpanded && !diaryOpen && !batteryExpanded && !mediaControls && !readerControls
        ) {
            // The sensor doesn't move, so the marker drifts only a few dp (burn-in protection) rather than with the full pixel shift.
            val drift = with(density) { 5.dp.roundToPx() }
            FingerprintMarker(
                colorOr(Prefs.infoColor, dim),
                Modifier
                    .fillMaxSize()
                    .layout { measurable, c ->
                        val p = measurable.measure(androidx.compose.ui.unit.Constraints())
                        layout(c.maxWidth, c.maxHeight) {
                            p.place(
                                (c.maxWidth - p.width) / 2 + shiftAnim.x.coerceIn(-drift, drift),
                                (c.maxHeight * Prefs.fpMarkerY).roundToInt() - p.height / 2 + shiftAnim.y.coerceIn(-drift, drift)
                            )
                        }
                    }
                    .graphicsLayer { alpha = dimK }
            ) {
                AodLog.add("Fingerprint marker touched")
                activity?.let { unlock(it) }
            }
        }
        replyNote?.let { t ->
            Text(
                t, color = dim, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.BottomCenter).systemBarsPadding().padding(bottom = 24.dp)
                    .background(Color(0xFF222222), RoundedCornerShape(24.dp)).padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        undo?.let { u ->
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .systemBarsPadding()
                    .padding(bottom = 24.dp)
                    .background(Color(0xFF222222), RoundedCornerShape(24.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(u.text, color = dim, fontSize = 13.sp)
                HideChip("Undo", dim, "↶") {
                    u.restore()
                    undo = null
                }
            }
        }
    }
}

/**
 * Marks where the in-screen fingerprint sensor is. Apps can't read that sensor for unlocking: only the phone's own lock screen can.
 * So a touch here (a tap, or a finger resting for a moment; not a swipe passing over it) hands over to the lock screen.
 */
@Composable
private fun FingerprintMarker(color: Color, modifier: Modifier, onTouch: () -> Unit) {
    val act by rememberUpdatedState(onTouch)
    Box(
        modifier
            .size(84.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // Null = still resting there when the time ran out.
                    val swiped = withTimeoutOrNull(120L) {
                        var moved = false
                        while (true) {
                            val c = awaitPointerEvent().changes.first()
                            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) { moved = true; break }
                            if (!c.pressed) break
                        }
                        moved
                    } ?: false
                    if (!swiped) act()
                }
            }
            .drawBehind {
                val line = Stroke(1.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                val mid = androidx.compose.ui.geometry.Offset(size.width / 2, size.height / 2)
                drawCircle(color.copy(alpha = 0.35f), 32.dp.toPx(), mid, style = Stroke(1.dp.toPx()))
                // Ridges: tall ovals, one inside another, each with its gap in a different place (radius, start angle, sweep).
                listOf(Triple(3.5f, 150f, 300f), Triple(7.5f, 100f, 285f), Triple(11.5f, 160f, 275f), Triple(15.5f, 130f, 230f), Triple(19.5f, 205f, 130f)).forEach { (r, from, sweep) ->
                    val rx = r.dp.toPx()
                    val ry = rx * 1.25f
                    drawArc(
                        color.copy(alpha = 0.7f), from, sweep, false,
                        topLeft = androidx.compose.ui.geometry.Offset(mid.x - rx, mid.y - ry), size = Size(rx * 2, ry * 2), style = line
                    )
                }
            }
    )
}

private class UndoInfo(val text: String, val restore: () -> Unit)

@Composable
private fun Line(text: String, color: Color, size: Int, modifier: Modifier = Modifier, dot: Color? = null) {
    // Long lines (weather description, calendar titles) carry on to a second or third row.
    val shown = if (dot != null) androidx.compose.ui.text.buildAnnotatedString {
        pushStyle(androidx.compose.ui.text.SpanStyle(color = dot)); append("\u25CF "); pop(); append(text)
    } else androidx.compose.ui.text.AnnotatedString(text)
    Text(
        shown, color = color, fontSize = size.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center, modifier = modifier.fillMaxWidth()
    )
}

fun colorOr(v: Int, default: Color): Color = if (v == 0) default else Color(v)

@Composable
private fun Logo(accent: Color) {
    val ctx = LocalContext.current
    when (Prefs.logoMode) {
        1 -> {
            val bmp = remember {
                runCatching { BitmapFactory.decodeFile(File(ctx.filesDir, "logo.png").path)?.asImageBitmap() }.getOrNull()
            }
            bmp?.let { Image(it, null, Modifier.size(72.dp).padding(bottom = 12.dp)) }
        }
        2 -> if (Prefs.logoText.isNotBlank()) Text(
            Prefs.logoText, color = colorOr(Prefs.logoColor, accent.copy(alpha = 0.8f)), fontSize = 20.sp,
            fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 12.dp)
        )
    }
}

/** Single tap -> onTap; the set number of quick taps (2 by default) -> onTriple. Consumes the taps so the global wake gesture doesn't fire. */
private fun Modifier.tapOrTriple(onTap: () -> Unit, onTriple: () -> Unit, taps: Int = Prefs.openTaps, delaySingle: Boolean = false, sidewaysToo: Boolean = true, swipeOpens: Boolean = true, onLong: (() -> Unit)? = null): Modifier = composed {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val longAct by rememberUpdatedState(onLong)
    val tap by rememberUpdatedState(onTap)
    val triple by rememberUpdatedState(onTriple)
    val times = remember { mutableListOf<Long>() }
    val scope = rememberCoroutineScope()
    val pending = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    // For a 2-tap setting the second tap must come within 0.6 s; otherwise within 0.8 s.
    val gap = if (taps == 2) 600L else 800L
    val swipeMode = Prefs.openSwipe
    val swipeDrag = swipeMode && swipeOpens
    val swipePx = with(LocalDensity.current) { 90.dp.toPx() }
    val swipeModifier = if (!swipeDrag) Modifier else Modifier.pointerInput(Unit) {
        // One deliberate swipe in any direction does what several taps do. A short movement does nothing. Where a sideways swipe already
        // clears or snoozes the item (the calendar line, a message), only up and down open it.
        var dx = 0f
        var dy = 0f
        detectDragGestures(
            onDragStart = { dx = 0f; dy = 0f },
            onDragEnd = {
                val vertical = Math.abs(dy) >= Math.abs(dx)
                if (Math.hypot(dx.toDouble(), dy.toDouble()) > swipePx && (vertical || sidewaysToo)) triple()
            },
            onDragCancel = { dx = 0f; dy = 0f }
        ) { change, amount -> dx += amount.x; dy += amount.y; change.consume() }
    }
    swipeModifier.pointerInput(swipeMode) {
        if (swipeMode) {
            // Swipe mode: a tap is just a tap (select, show more); the swipe is what leaves the AOD.
            detectTapGestures(onTap = { tap() }, onLongPress = { if (Prefs.longPressOpen) longAct?.let { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); it() } })
            return@pointerInput
        }
        detectTapGestures(onLongPress = { if (Prefs.longPressOpen) longAct?.let { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); it() } }, onTap = {
            val t = System.currentTimeMillis()
            times.removeAll { t - it > gap }
            times.add(t)
            pending[0]?.cancel()
            pending[0] = null
            if (times.size >= taps) {
                times.clear()
                triple()
            } else if (times.size == 1) {
                // delaySingle: wait to see whether a second tap follows, so the single-tap action (e.g. showing the whole
                // message) doesn't fire and rearrange the screen under your finger in the middle of a double-tap.
                if (delaySingle) pending[0] = scope.launch {
                    delay(gap + 30)
                    tap()
                } else tap()
            }
        })
    }
}

/**
 * Triple-tap on the text: remember which message to open, reveal the real lock screen, and let the service
 * open it as soon as you unlock (face, fingerprint or PIN, whichever you use).
 */
private fun openCalendarEvent(activity: Activity, e: CalEvent) =
    openIntentAfterUnlock(activity, CalendarRepo.viewIntent(e), "calendar line")

/** Press and hold the alarm line: open the app the alarm belongs to (after unlocking). */
private fun Modifier.alarmHold(onHold: () -> Unit): Modifier = composed {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val act by rememberUpdatedState(onHold)
    pointerInput(Unit) {
        detectTapGestures(onLongPress = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); act() })
    }
}

private fun openAlarmApp(activity: Activity) {
    val pm = activity.packageManager
    val intent = listOf(Prefs.alarmPkg, "com.alarmclock.xtreme.free", "com.alarmclock.xtreme").filter { it.isNotBlank() }
        .firstNotNullOfOrNull { pm.getLaunchIntentForPackage(it) }
        ?: Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
    openIntentAfterUnlock(activity, intent, "alarm")
}

private fun openWeather(activity: Activity) {
    val pkg = Prefs.weatherApp
    val intent = (if (pkg.isNotEmpty()) activity.packageManager.getLaunchIntentForPackage(pkg) else null)
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=weather"))
    openIntentAfterUnlock(activity, intent, "weather")
}

/** Same rules as opening an app from a notification: unlock first (face, fingerprint or PIN), then open it. */
private fun openIntentAfterUnlock(activity: Activity, intent: Intent, what: String) {
    AodLog.add("Triple-tap on the $what")
    val km = activity.getSystemService(KeyguardManager::class.java)
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    fun start() {
        try {
            activity.startActivity(intent)
        } catch (ex: Exception) {
            AodLog.add("Could not open $what: ${ex.message}")
        }
        activity.finish()
    }
    when {
        activity.intent.getBooleanExtra("preview", false) -> start()
        km.isKeyguardLocked -> {
            AodState.pendingIntent = intent
            AodState.pendingAt = System.currentTimeMillis()
            AodState.suppressRelaunchUntil = System.currentTimeMillis() + 30_000
            activity.finish()
        }
        else -> authenticateThen(activity) { start() }
    }
}

private fun openNotification(activity: Activity, n: NotifItem) {
    AodLog.add("Triple-tap on notification text pkg=${n.pkg}")
    val km = activity.getSystemService(KeyguardManager::class.java)
    when {
        activity.intent.getBooleanExtra("preview", false) -> {
            openNotificationNow(activity, n)
            activity.finish()
        }
        km.isKeyguardLocked -> {
            AodState.pendingOpen = n
            AodState.pendingAt = System.currentTimeMillis()
            AodState.suppressRelaunchUntil = System.currentTimeMillis() + 30_000
            activity.finish()
        }
        else -> authenticateThen(activity) {
            AodService.instance?.holdScreenAwake()
            openNotificationNow(activity, n)
            activity.finish()
        }
    }
}

fun openNotificationNow(ctx: Context, n: NotifItem) {
    try {
        val pi: PendingIntent? = n.intent
        if (pi != null) {
            if (Build.VERSION.SDK_INT >= 34) {
                val o = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pi.send(ctx, 0, null, null, null, null, o.toBundle())
            } else pi.send()
        } else {
            ctx.packageManager.getLaunchIntentForPackage(n.pkg)?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    } catch (e: Exception) {
    }
}

/**
 * Triple-tap anywhere else: close the AOD so the real lock screen shows. While the AOD covers the lock screen
 * Android doesn't listen for face or fingerprint; once it's gone, both work as normal, with PIN only as a fallback.
 */
fun unlock(activity: Activity) {
    val km = activity.getSystemService(KeyguardManager::class.java)
    if (activity.intent.getBooleanExtra("preview", false)) {
        activity.finish()
        return
    }
    if (km.isKeyguardLocked) {
        // Heading into the phone: after unlocking, the phone shows the app you were in (nothing is opened over it), and
        // the AOD is kept from coming back meanwhile.
        AodState.suppressRelaunchUntil = System.currentTimeMillis() + 30_000
        // Face unlock already recognised you underneath: let the lock screen go too, so this one gesture takes you in.
        if (!km.isDeviceLocked) try { km.requestDismissKeyguard(activity, null) } catch (e: Exception) { }
        activity.finish()
    } else {
        authenticateThen(activity) {
            AodService.instance?.holdScreenAwake()
            activity.finish() // back to the app you were in
        }
    }
}

/** The home screen, whatever launcher is in use. */
fun goHome(ctx: Context) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        AodLog.add("Could not open the home screen: ${e.message}")
    }
}

/**
 * The lock screen is already gone (for example face unlock went straight to the home screen), so ask for face,
 * fingerprint or PIN before letting anyone out of the AOD.
 */
fun authenticateThen(activity: Activity, after: () -> Unit) {
    if (Build.VERSION.SDK_INT < 30) {
        after()
        return
    }
    AodState.unlocking = true
    try {
        BiometricPrompt.Builder(activity)
            .setTitle("Unlock")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
            .authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    AodState.unlocking = false
                    AodLog.add("Unlock check passed")
                    after()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    AodState.unlocking = false
                    AodLog.add("Unlock check cancelled/failed ($errorCode)")
                }
            })
    } catch (e: Exception) {
        AodState.unlocking = false
        AodLog.add("Unlock check could not start: ${e.message}")
    }
}

@Composable
private fun HideChip(label: String, color: Color, symbol: String = "✕", primary: Boolean = false, onClick: () -> Unit) {
    // The usual choice ("Clear this") is filled and bolder so it stands out from the rest.
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .then(if (primary) Modifier.background(color.copy(alpha = 0.22f), shape) else Modifier)
            .border(if (primary) 1.5.dp else 1.dp, color.copy(alpha = if (primary) 0.9f else 0.45f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = if (primary) 16.dp else 12.dp, vertical = if (primary) 8.dp else 6.dp)
    ) {
        Text(
            "$symbol $label", color = color.copy(alpha = if (primary) 1f else 0.8f),
            fontSize = if (primary) 14.sp else 12.sp,
            fontWeight = if (primary) FontWeight.Bold else FontWeight.Normal
        )
    }
}

fun appVersion(c: Context): String =
    try {
        c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

/** Drag sideways past about 100dp and let go to dismiss. Short drags spring back. */
private fun Modifier.swipeAway(onLeft: (() -> Unit)? = null, onDismiss: () -> Unit): Modifier = composed {
    val dismiss by rememberUpdatedState(onDismiss)
    val left by rememberUpdatedState(onLeft)
    var dx by remember { mutableFloatStateOf(0f) }
    val threshold = with(LocalDensity.current) { 100.dp.toPx() }
    this
        .offset { IntOffset(dx.roundToInt(), 0) }
        .pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragEnd = {
                    if (abs(dx) > threshold) {
                        val l = left
                        if (dx < 0 && l != null) l() else dismiss()
                    }
                    dx = 0f
                },
                onDragCancel = { dx = 0f },
                onHorizontalDrag = { _, d -> dx += d }
            )
        }
}

/** Mono: tinted to the AOD colour. Brand colour: the app's own accent colour (lightened if too dark). App icon: untouched. */
private fun iconTint(n: NotifItem, selected: Boolean, accent: Color, dim: Color): ColorFilter? = if (n.iconSolid && n.appIcon != null) null else when (Prefs.iconStyle) {
    1 -> {
        val base = if (n.color != 0) Color(n.color or 0xFF000000.toInt()) else accent
        ColorFilter.tint(if (base.luminance() < 0.3f) lerp(base, Color.White, 0.5f) else base)
    }
    2 -> if (n.appIcon != null) null else ColorFilter.tint(if (selected) accent else dim)
    else -> ColorFilter.tint(if (selected) accent else dim)
}

/** Plain single-tap handler (no counting). */
private fun Modifier.onTapOnly(action: () -> Unit): Modifier = composed {
    val act by rememberUpdatedState(action)
    pointerInput(Unit) { detectTapGestures(onTap = { act() }) }
}

/** True when the clock is inside the chosen night hours (always true if the hours limit is switched off). */
fun inNightHours(ctx: Context): Boolean {
    if (!Prefs.nightHoursOnly) return true
    if (Prefs.nightBySun) Sun.isDark(ctx)?.let { return it } // sunset to sunrise where you are
    val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    val from = Prefs.nightFrom
    val to = Prefs.nightTo
    return if (from > to) h >= from || h < to else h in from until to
}

/** Night mode: Do Not Disturb is on, and it is night-time by the chosen hours. */
fun isNightNow(c: Context): Boolean = isDndOn(c) && inNightHours(c)

/** True while Do Not Disturb (any mode other than "allow all") is on. */
fun isDndOn(c: Context): Boolean {
    val f = c.getSystemService(NotificationManager::class.java).currentInterruptionFilter
    return f != NotificationManager.INTERRUPTION_FILTER_ALL && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
}

/**
 * Shown for a few seconds when a charger connects: large and at full strength (the night dimming does not apply to it), with a
 * pulsing green outline, so it is obvious in the dark that the phone is sitting properly on the charger.
 */
@Composable
private fun ChargeFlash(level: Int, wireless: Boolean, side: Int, modifier: Modifier = Modifier) {
    val green = Color(0xFF4CD97B)
    val pulse = remember { Animatable(0.3f) }
    LaunchedEffect(Unit) { while (true) { pulse.animateTo(1f, tween(550)); pulse.animateTo(0.3f, tween(550)) } }
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .graphicsLayer { rotationZ = if (side > 0) 90f else if (side < 0) -90f else 0f }
                .clip(RoundedCornerShape(28.dp))
                .background(Color.Black, RoundedCornerShape(28.dp))
                .border(3.dp, green.copy(alpha = pulse.value), RoundedCornerShape(28.dp))
                .padding(horizontal = 40.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("\u26A1", fontSize = 54.sp, modifier = Modifier.graphicsLayer { alpha = 0.55f + 0.45f * pulse.value })
            Text(if (wireless) "Wireless charging" else "Charging", color = green, fontSize = 30.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            if (level >= 0) Text("$level%", color = Color.White, fontSize = 46.sp, fontWeight = FontWeight.Light, maxLines = 1)
        }
    }
}

class BatInfo(val wireless: Boolean, val full: Boolean, val ma: Int?)

/** Instantaneous battery current in mA, signed: positive while charging, negative on battery (null if the phone doesn't say). */
fun batteryInfo(ctx: Context): BatInfo {
    val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val plugged = i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    val full = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) == BatteryManager.BATTERY_STATUS_FULL
    val raw = try {
        ctx.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
    } catch (e: Exception) {
        Int.MIN_VALUE
    }
    // Most phones report microamps; a few report milliamps. Real currents never reach 20,000 mA.
    val magnitude = (if (raw == Int.MIN_VALUE) null else abs(if (abs(raw.toLong()) >= 20_000L) raw / 1000 else raw))
        ?.takeIf { it <= 12_000 } // readings like +19000 mA on a full wireless charger are glitches
    // Phones disagree about the sign of that number (some report charging as negative), so the direction comes from the
    // battery status instead: + while charging, - on battery, like the Ampere app.
    val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val sign = when {
        status == BatteryManager.BATTERY_STATUS_CHARGING -> 1
        status == BatteryManager.BATTERY_STATUS_DISCHARGING -> -1
        plugged != 0 -> 1 // full, or plugged in but not charging
        else -> -1
    }
    val ma = magnitude?.let { sign * it }
    return BatInfo(plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS, full, ma)
}

/**
 * One symbol for the state: 🔋 on battery or full, 🐢 slow (under 1000 mA), 🔌 normal, ⚡ fast (3000 mA+), 🚀 super fast (6000 mA+).
 * Then the percentage and the signed current, e.g. "⚡ 67%  +3450 mA" or "🔋 100%  -420 mA".
 */
fun batteryLine(level: Int, charging: Boolean, b: BatInfo, showMa: Boolean, expanded: Boolean = true): String {
    val ma = b.ma
    val symbol = when {
        !charging || b.full -> "🔋"
        ma == null -> "⚡"
        abs(ma) < 50 -> "🔋"
        abs(ma) < 1000 -> "🐢"
        abs(ma) < 3000 -> "🔌"
        abs(ma) < 6000 -> "⚡"
        else -> "🚀"
    }
    if (!expanded) return "$symbol $level%"
    val current = if (showMa && ma != null) "  " + (if (ma == 0) "0" else String.format(Locale.US, "%+d", ma)) + " mA" else ""
    val wireless = if (charging && b.wireless) "  wireless" else ""
    return "$symbol $level%$current$wireless"
}


/** Sends a reply through the notification's own Reply action (the same way the lock screen's quick reply does). */
private fun sendReply(ctx: Context, n: NotifItem, text: String): Boolean {
    val action = n.reply ?: return false
    val inputs = action.remoteInputs ?: return false
    return try {
        val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        val results = Bundle()
        inputs.forEach { results.putCharSequence(it.resultKey, text) }
        RemoteInput.addResultsToIntent(inputs, intent, results)
        action.actionIntent.send(ctx, 0, intent)
        true
    } catch (e: Exception) {
        AodLog.add("reply failed: ${e.message}")
        false
    }
}

/** Type a reply, then press and hold "Hold to send" for 1.5 s. A short touch (or a pocket) never sends anything. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun ReplyBox(text: String, onText: (String) -> Unit, color: Color, accent: Color, onSend: () -> Unit, onCancel: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(150)
        try {
            focus.requestFocus()
            keyboard?.show()
        } catch (e: Exception) {
        }
    }
    val hold = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var sent by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicTextField(
            value = text, onValueChange = onText,
            textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
            cursorBrush = SolidColor(accent),
            maxLines = 5,
            modifier = Modifier.fillMaxWidth().focusRequester(focus).border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(12.dp),
            decorationBox = { inner ->
                if (text.isEmpty()) Text("Type your reply\u2026", color = color.copy(alpha = 0.5f), fontSize = 16.sp)
                inner()
            }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            HideChip("Cancel", color) { onCancel() }
            Box(
                Modifier
                    .border(1.5.dp, accent.copy(alpha = if (text.isBlank()) 0.35f else 0.9f), shape)
                    .drawBehind { drawRoundRect(accent.copy(alpha = 0.45f), size = Size(size.width * hold.value, size.height), cornerRadius = CornerRadius(16.dp.toPx())) }
                    .pointerInput(text) {
                        detectTapGestures(onPress = {
                            if (text.isNotBlank() && !sent) {
                                val job = scope.launch {
                                    hold.snapTo(0f)
                                    hold.animateTo(1f, tween(1500, easing = LinearEasing))
                                    sent = true
                                    onSend()
                                }
                                tryAwaitRelease()
                                job.cancel()
                                if (!sent) hold.snapTo(0f)
                            }
                        })
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text("Hold to send", color = color.copy(alpha = if (text.isBlank()) 0.4f else 1f), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}


/**
 * After clearing, archiving or marking one of several alerts from the same app: show the one that now sits in the same place
 * in the list (the next one along), instead of jumping back to the first. At the end of the list, the last one.
 */
private fun heldPosition(sameApp: List<NotifItem>, n: NotifItem): String? {
    val at = sameApp.indexOfFirst { it.key == n.key }
    val rest = sameApp.filter { it.key != n.key }
    if (rest.isEmpty()) return null
    return rest[(if (at < 0) 0 else at).coerceAtMost(rest.size - 1)].key
}
