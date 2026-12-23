package com.aod.personal

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.media.AudioManager
import android.os.PowerManager
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.lang.ref.WeakReference

object AodState {
    /** True for a while after a touch by day: the AOD is drawn at full brightness instead of the dimmer idle level. */
    val brightTouch = androidx.compose.runtime.mutableStateOf(false)
    /** Bright surroundings (daylight, a lit room): the night dimming steps aside so the AOD can still be seen. */
    val ambientBright = androidx.compose.runtime.mutableStateOf(false)
    /** When a charger (cable or wireless pad) was last connected; 0 once it is disconnected again. Drives the big "Charging" confirmation. */
    val chargeAt = androidx.compose.runtime.mutableLongStateOf(0L)
    /** The connection (its [chargeAt]) that has already had its confirmation shown. */
    @Volatile var chargeFlashed = 0L
    /** Phone on its side: 0 = upright, 1 = turned so content rotates clockwise, -1 = anticlockwise. */
    val landscape = androidx.compose.runtime.mutableIntStateOf(0)

    var activity: WeakReference<AodActivity>? = null
    val showing get() = activity?.get() != null

    @Volatile var lastLaunch = 0L

    /** Pocket sleep: the screen was switched off on purpose because the phone is covered. Don't bring the AOD back until uncovered. */
    @Volatile var pocketSleeping = false
    @Volatile var pocketBlockedUntil = 0L
    @Volatile var lastPocketWake = 0L
    val sleepTimes = mutableListOf<Long>()

    /** True while pocket sleep is on, including after the app was restarted (remembered for up to 6 hours). */
    fun sleepingNow(): Boolean = pocketSleeping || (Prefs.pocketSleepAt > 0 && System.currentTimeMillis() - Prefs.pocketSleepAt < 6 * 3_600_000L)

    /** When an ordinary (non-call, non-alarm) notification last arrived, and when we last brought the AOD back. */
    @Volatile var lastNotifAt = 0L
    @Volatile var lastRelaunch = 0L

    /** Set when the user triple-taps to go into the phone: land on Home after unlocking, and don't bring the AOD back meanwhile. */
    @Volatile var wantHomeUntil = 0L
    @Volatile var suppressRelaunchUntil = 0L

    /** Last call/alarm/full-screen notification: never fight those for the screen. */
    @Volatile var lastFullScreenAt = 0L
    val relaunchTimes = mutableListOf<Long>()

    /** Plain-English result of the most recent screen-off, shown in the self-test. */
    @Volatile var lastEvent = "none yet"

    fun log(msg: String) {
        lastEvent = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()) + "  " + msg
        AodLog.add(msg)
    }

    /** Last pixel-shift move, for the status card. */
    @Volatile var shiftNote = "not moved yet"

    /** True while the PIN/biometric prompt is up, so the lock watchdog stays out of the way. */
    @Volatile var unlocking = false

    /** A message to open once the user unlocks (set by a triple-tap on its text). */
    @Volatile var pendingOpen: NotifItem? = null

    /** A calendar appointment to open once the user unlocks. */
    @Volatile var pendingIntent: Intent? = null
    @Volatile var pendingAt = 0L

    fun finish() {
        activity?.get()?.finish()
    }

    /**
     * The phone ended and restarted the app while the AOD was showing (the AOD window dies with it, so the normal
     * lock screen would show until the screen times out). Put the AOD straight back instead of waiting for that.
     */
    fun resumeAfterDeath(ctx: Context) {
        val hb = Prefs.aodHeartbeat
        val now = System.currentTimeMillis()
        if (hb == 0L || now - hb > 30_000 || showing || now < suppressRelaunchUntil) return
        val km = ctx.getSystemService(KeyguardManager::class.java)
        val awake = ctx.getSystemService(PowerManager::class.java).isInteractive
        if (!km.isKeyguardLocked || !awake || !android.provider.Settings.canDrawOverlays(ctx)) return
        log("The phone restarted the app while the AOD was showing; brought the AOD straight back.")
        ctx.startActivity(
            Intent(ctx, AodActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        )
    }

    /**
     * Brings the AOD back to the front if it was pushed aside or closed by the system while the phone is still
     * locked and awake. Never during calls, alarms or other full-screen notifications, and never more than
     * 6 times in 30 seconds.
     */
    fun maybeRelaunch(ctx: Context, why: String) {
        val km = ctx.getSystemService(KeyguardManager::class.java)
        val awake = ctx.getSystemService(PowerManager::class.java).isInteractive
        val idle = ctx.getSystemService(AudioManager::class.java).mode == AudioManager.MODE_NORMAL
        val now = System.currentTimeMillis()
        if (!km.isKeyguardLocked || !awake || !idle) return
        if (now < suppressRelaunchUntil) return
        if (now - lastFullScreenAt < 120_000 || now - lastRelaunch < 1500) return
        relaunchTimes.removeAll { now - it > 30_000 }
        if (relaunchTimes.size >= 6) return
        relaunchTimes.add(now)
        lastRelaunch = now
        log("AOD $why; brought it back.")
        ctx.startActivity(
            Intent(ctx, AodActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        )
    }
}

class AodActivity : ComponentActivity(), SensorEventListener {
    // Starts true: black and untouchable until the proximity sensor confirms the screen is uncovered.
    private var covered by mutableStateOf(true)
    private var near = false
    private var down = false
    private var proxSeen = false
    private var nearSince = 0L
    private var accZ = 0f
    private var accX = 0f
    private var accY = 0f
    private val applyAccel = Runnable {
        // Hysteresis: once face-down, only count as face-up again past -5.5, so a phone resting near the edge doesn't flicker.
        down = if (down) accZ < -5.5f else accZ < -7f
        upright = Math.abs(accZ) < 6.5f
        // On its side (not flat, not upright): x carries gravity. Hysteresis so it doesn't flick at the edge.
        val was = AodState.landscape.intValue
        val limit = if (was != 0) 5.5f else 7f
        AodState.landscape.intValue = if (!preview && Prefs.landscapeClock && Math.abs(accX) > limit && Math.abs(accY) < 5f && Math.abs(accZ) < 6.5f) (if (accX > 0) 1 else -1) else 0
        if (AodState.landscape.intValue != was) AodLog.add("turned ${if (AodState.landscape.intValue == 0) "upright: normal AOD" else "on its side: big clock"}")
        updateCovered()
    }
    private var lux = -1f
    private var darkSince = 0L
    private var upright = false
    private var hasProx = false
    private lateinit var sm: SensorManager
    private lateinit var km: KeyguardManager
    private val handler = Handler(Looper.getMainLooper())
    private val preview by lazy { intent.getBooleanExtra("preview", false) }

    private val dndReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = applyBrightness()
    }

    /** Watchdog: if the phone is ever found unlocked while the AOD is up, lock it again. */
    private var lastNight = false
    private val guard = object : Runnable {
        private var beats = 0

        override fun run() {
            ensureLocked()
            // Night starts or ends by the clock (the hours setting) without any Do Not Disturb change: follow it.
            if ((Prefs.nightDim && isNightNow(this@AodActivity)) != lastNight) applyBrightness()
            if (++beats % 5 == 1) Prefs.aodHeartbeat = System.currentTimeMillis()
            if (beats % 15 == 1 && !preview) AodMeter.sample(this@AodActivity) // battery meter, about every 30 s
            maybePocketSleep()
            // Battery and temperature: 1 minute after the AOD appears (the first seconds are a power spike from the screen turning on), then every 5 minutes.
            if ((beats == 30 || beats % 150 == 0) && !preview) logBattery()
            handler.postDelayed(this, 2000)
        }
    }

    /**
     * If anything pushes the AOD aside while the phone is still locked and awake (a Home or edge swipe, the system
     * lock screen coming forward after a notification), bring it back. Leaving is only by triple-tapping the clock.
     * Never during calls, alarms or other full-screen notifications, and never more than 6 times in 30 seconds.
     */
    private val relaunch = Runnable {
        if (isFinishing || isDestroyed || preview) return@Runnable
        AodState.maybeRelaunch(this, "was pushed aside (Home/edge swipe or system lock screen)")
    }

    /** True once our own code asked the AOD to close (clock triple-tap, notification open, power button, ...). */
    private var selfFinished = false

    private var notedUnlocked = false
    private var notedGone = false
    /** The phone has been seen locked while this AOD showed (so an unlock now is a fresh face or fingerprint unlock, not Smart Lock). */
    private var sawLocked = false

    /** With "Go straight into the phone" on, the unlock is looked for every half second rather than every 2. */
    private val unlockWatch = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            if (Prefs.unlockThrough) ensureLocked()
            handler.postDelayed(this, 500)
        }
    }

    /** When an unlock under the AOD was first noticed (0 = none being looked at). */
    private var unlockSeenAt = 0L

    /** Your fingerprint has unlocked the phone underneath: close the AOD and let the lock screen go, so you land in the phone. */
    private fun goStraightIn(how: String) {
        AodState.log("Phone unlocked under the AOD ($how); going straight in (setting on).")
        AodState.suppressRelaunchUntil = System.currentTimeMillis() + 30_000
        try {
            if (km.isKeyguardLocked) km.requestDismissKeyguard(this, null) // unlocked already, so this asks for nothing
        } catch (e: Exception) { AodLog.add("Could not dismiss the lock screen: ${e.message}") }
        finish()
    }

    /**
     * Safety check, every 2 seconds.
     * - Phone locked: fine.
     * - Unlocked by face or fingerprint but the lock screen is still showing (open padlock): leave the AOD alone.
     * - Lock screen gone altogether: the AOD would be covering an open phone, so close it.
     */
    private fun ensureLocked() {
        if (AodState.unlocking || preview || isFinishing) return
        if (km.isDeviceLocked) {
            notedUnlocked = false
            notedGone = false
            sawLocked = true
            return
        }
        // Unlocked while the AOD was up (not already unlocked when it appeared, which is Smart Lock or similar), and not in a pocket.
        if (Prefs.unlockThrough && sawLocked && !covered) {
            // Only a fingerprint counts: face unlock happens just by looking at the AOD. The phone says when a "strong"
            // biometric (a fingerprint sensor; camera face unlock is not strong) was last used: if that is this unlock, go in.
            val now = SystemClock.elapsedRealtime()
            if (unlockSeenAt == 0L) unlockSeenAt = now
            when (val ago = strongBiometricAgo(this)) {
                null -> { sawLocked = false; unlockSeenAt = 0L; goStraightIn("this phone cannot say whether it was a fingerprint") }
                in 0L..8_000L -> { sawLocked = false; unlockSeenAt = 0L; goStraightIn("fingerprint ${ago} ms ago") }
                else -> if (now - unlockSeenAt > 1_500L) { // give the phone a moment to record the fingerprint first
                    sawLocked = false
                    unlockSeenAt = 0L
                    AodState.log("Phone unlocked under the AOD without a fingerprint (face unlock, most likely); the AOD stays.")
                }
            }
            return
        }
        if (km.isKeyguardLocked) {
            notedGone = false
            if (!notedUnlocked) {
                notedUnlocked = true
                AodState.log("Phone unlocked (face or trust) while the AOD was showing; AOD left in place.")
            }
            return
        }
        // Lock screen gone altogether (face/trust unlocked straight to the home screen). Never throw the user
        // onto the home screen from here. Leaving the AOD now asks for face, fingerprint or PIN first.
        if (!notedGone) {
            notedGone = true
            AodState.log("Lock screen was gone (unlocked straight to home) while the AOD showed; AOD kept in front. Leaving it now asks for face, fingerprint or PIN.")
        }
    }

    /** One line in the event log: level, temperature, charging state and current, so heat and drain can be traced afterwards. */
    private fun logBattery() {
        try {
            val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val temp = (i?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
            val plug = when (i?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) {
                0 -> "on battery"
                android.os.BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless charger"
                android.os.BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                else -> "AC charger"
            }
            val b = batteryInfo(this)
            AodLog.add("battery: $level% ${"%.1f".format(temp)}\u00B0C $plug ${b.ma?.let { "%+d mA".format(it) } ?: ""} covered=$covered night=${isNightNow(this)}")
        } catch (e: Exception) {
        }
    }

    /**
     * Pocket sleep: covered (proximity sensor) for 8 s means a pocket or bag, so switch the screen fully off. A black screen
     * still keeps the display and touch panel running (and in a pocket the touch panel is being pressed all the time).
     */
    private fun maybePocketSleep() {
        if (preview) return
        val now = System.currentTimeMillis()
        // Two ways to know it's in a pocket or bag: the proximity sensor covered for 8 s, or (when the sensor misses it)
        // dark for 15 s, held upright and not charging.
        val nearOk = near && nearSince != 0L && now - nearSince >= 8_000
        val darkOk = Prefs.darkPocket && !Prefs.noWakeLight && lux in 0f..3f && darkSince != 0L && now - darkSince >= 15_000 && upright && !isCharging()
        if (!nearOk && !darkOk) return
        // Say why it isn't going to sleep, if it isn't (once a minute at most).
        fun why(r: String) = AodLog.limited("pocketwhy", 60_000, "Pocket sleep: looks like a pocket (${if (nearOk) "sensor covered" else "dark and upright"}) but not sleeping: $r")
        if (!Prefs.pocketSleep) return why("the setting is off")
        if (!Prefs.hideCovered) return why("'Go black when face-down or in pocket' is off")
        if (now - AodState.lastFullScreenAt < 20_000) return why("a call or alarm notification arrived in the last 20 seconds")
        // Only a ringing phone blocks it. During a call (on a headset, say) with the phone in a pocket, the screen should be off too.
        val mode = getSystemService(android.media.AudioManager::class.java).mode
        if (mode == android.media.AudioManager.MODE_RINGTONE) return why("the phone is ringing")
        val svc = AodService.instance ?: return why("the AOD service isn't ready")
        if (svc.beginPocketSleep(byLight = !nearOk)) {
            nearSince = 0L
            darkSince = 0L
        }
    }

    private fun isCharging(): Boolean = try {
        getSystemService(android.os.BatteryManager::class.java).isCharging
    } catch (e: Exception) {
        false
    }

    private fun updateCovered() {
        // Pocket or bag without the proximity sensor noticing: dark for 5 s, held upright (not lying flat), and not charging.
        // (Flat on a bedside table, or standing on a charger, stays as the night clock.)
        val darkPocket = Prefs.darkPocket && lux in 0f..3f && darkSince != 0L && System.currentTimeMillis() - darkSince >= 5_000 &&
            upright && !isCharging()
        val c = Prefs.hideCovered && ((hasProx && !proxSeen) || near || down || darkPocket)
        if (c != covered) {
            AodLog.limited("covered", 3000, "covered=$c near=$near faceDown=$down darkPocket=$darkPocket lux=$lux upright=$upright proxSeen=$proxSeen")
            if (!c) uncoveredAt = System.currentTimeMillis()
        }
        covered = c
    }

    /** The AOD only changes once a minute, so ask the screen for its lowest refresh rate (same resolution) to save power. */
    @Suppress("DEPRECATION")
    private fun lowRefreshRate() {
        if (!Prefs.lowRefresh) return
        try {
            val d = windowManager.defaultDisplay
            val cur = d.mode
            val low = d.supportedModes
                .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                .minByOrNull { it.refreshRate } ?: return
            val lp = window.attributes
            lp.preferredDisplayModeId = low.modeId
            window.attributes = lp
            AodLog.add("AOD asked for the lowest refresh rate: ${low.refreshRate} Hz (screen was at ${cur.refreshRate} Hz)")
        } catch (e: Exception) {
            AodLog.add("low refresh rate not available: ${e.message}")
        }
    }

    /** By day the idle AOD is drawn dimmer (see AodScreen); a touch brightens it for 15 seconds. */
    private val dimAgain = Runnable { AodState.brightTouch.value = false }

    private fun brightenForTouch() {
        if (Prefs.dayDim >= 0.98f || preview) return
        handler.removeCallbacks(dimAgain)
        handler.postDelayed(dimAgain, 15_000)
        AodState.brightTouch.value = true
    }

    private fun isDnd(): Boolean {
        val f = getSystemService(NotificationManager::class.java).currentInterruptionFilter
        return f != NotificationManager.INTERRUPTION_FILTER_ALL && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    /** Day: follow the system brightness (auto or manual). Do Not Disturb: night level. */
    private fun applyBrightness() {
        val lp = window.attributes
        // Never 0: on some phones "lowest" is dark enough to look switched off. 0.02 is dim but still a readable clock.
        val night = Prefs.nightDim && isNightNow(this)
        lastNight = night
        // Night is very dim, so walking into a bright room makes it look switched off: while it's bright around you, light up properly.
        lp.screenBrightness = when {
            night && AodState.ambientBright.value -> 1f
            night -> Prefs.nightBrightness.coerceAtLeast(0.02f)
            else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        AodLog.add("brightness night=$night value=${lp.screenBrightness}")
        window.attributes = lp
        if (!preview) NightBrightness.apply(applicationContext, night)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        AodLog.add("AOD created preview=$preview")
        // A Back swipe (or an edge-gesture app) must never close the AOD. Only triple-tapping the clock does.
        onBackPressedDispatcher.addCallback(this) { AodLog.add("Back gesture ignored") }
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        applyBrightness()
        lowRefreshRate()
        ContextCompat.registerReceiver(
            this, dndReceiver, IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        AodState.activity = WeakReference(this)
        sm = getSystemService(SENSOR_SERVICE) as SensorManager
        km = getSystemService(KeyguardManager::class.java)
        hasProx = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) != null
        updateCovered()
        setContent { AodScreen(covered = covered, onWake = { AodLog.add("Triple-tap on the clock"); unlock(this) }) }
    }

    override fun onResume() {
        super.onResume()
        AodState.unlocking = false
        AodLog.add("AOD resumed deviceLocked=${km.isDeviceLocked} keyguard=${km.isKeyguardLocked}")
        handler.removeCallbacks(relaunch)
        if (!preview) { handler.post(guard); handler.removeCallbacks(unlockWatch); handler.postDelayed(unlockWatch, 500) }
        if (!Prefs.hideCovered && !preview) sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { sm.registerListener(this, it, 1_000_000, 2_000_000) }
        if (Prefs.hideCovered) {
            sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
            // Once a second, delivered in batches of up to 10 s, so the sensor doesn't keep the processor busy.
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, 1_000_000, 10_000_000) }
            sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { sm.registerListener(this, it, 1_000_000, 2_000_000) }
        }
    }

    override fun onPause() {
        super.onPause()
        AodLog.add("AOD paused finishing=$isFinishing deviceLocked=${km.isDeviceLocked} keyguard=${km.isKeyguardLocked}")
        handler.removeCallbacks(guard)
        handler.removeCallbacks(unlockWatch)
        if (!isFinishing) handler.postDelayed(relaunch, 400)
        sm.unregisterListener(this)
    }

    override fun finish() {
        selfFinished = true
        Prefs.aodHeartbeat = 0 // closed on purpose: do not resume it after a restart
        if (!preview) NightBrightness.restore(applicationContext) // back to the phone's own brightness
        AodLog.add("AOD finish() called from: " + Throwable().stackTrace.drop(1).take(5).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName })
        super.finish()
    }

    override fun onUserLeaveHint() {
        AodLog.add("User left the AOD (Home or recents gesture)")
        super.onUserLeaveHint()
    }

    // Pocket guard: touches are ignored while the phone is covered or face-down, for 1.2 seconds after it is uncovered
    // (the moment it comes out of a pocket), in a "touch storm" (fabric or a palm rubbing the screen), and when more
    // than one finger is down. This runs before anything on screen sees the touch.
    private var uncoveredAt = 0L
    private var touchLockUntil = 0L
    private var gestureBlocked = false
    private var gestureReachedContent = false
    private val downTimes = ArrayDeque<Long>()

    private var tDown = 0L
    private var x0 = 0f
    private var y0 = 0f

    /** Logs each touch as one line (distance, duration, and whether it began at a screen edge). */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tDown = e.eventTime
                x0 = e.rawX
                y0 = e.rawY
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dm = resources.displayMetrics
                val m = 24 * dm.density
                val edge = when {
                    x0 < m -> "left-edge"
                    x0 > dm.widthPixels - m -> "right-edge"
                    y0 < m * 2 -> "top-edge"
                    y0 > dm.heightPixels - m * 2 -> "bottom-edge"
                    else -> ""
                }
                AodLog.limited("touch", 3000, "touch ${if (e.actionMasked == MotionEvent.ACTION_UP) "up" else "cancel"} dx=${(e.rawX - x0).toInt()} dy=${(e.rawY - y0).toInt()} ${e.eventTime - tDown}ms $edge")
            }
        }
        if (Prefs.pocketGuard) {
            val now = System.currentTimeMillis()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    gestureBlocked = false
                    gestureReachedContent = false
                    var reason: String? = null
                    if (covered) reason = "the phone is covered"
                    else if (now < uncoveredAt + 1200) reason = "it was only just uncovered"
                    else if (now < touchLockUntil) reason = "touch storm lock"
                    else {
                        downTimes.addLast(now)
                        while (downTimes.isNotEmpty() && now - downTimes.first() > 3000) downTimes.removeFirst()
                        if (downTimes.size >= 6) {
                            touchLockUntil = now + 5000
                            downTimes.clear()
                            reason = "touch storm (fabric or a palm?), ignoring touches for 5 seconds"
                        }
                    }
                    if (reason != null) {
                        gestureBlocked = true
                        AodLog.limited("ignored", 10_000, "touch ignored: $reason")
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN -> if (!gestureBlocked) {
                    gestureBlocked = true
                    AodLog.limited("ignored", 10_000, "touch ignored: more than one finger")
                    if (gestureReachedContent) {
                        // Tell the screen content the gesture is cancelled, so nothing is left half-done.
                        val cancel = MotionEvent.obtain(e)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                    }
                }
            }
            if (gestureBlocked) {
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) gestureBlocked = false
                return true
            }
            if (e.actionMasked == MotionEvent.ACTION_DOWN) gestureReachedContent = true
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) brightenForTouch()
        return super.dispatchTouchEvent(e)
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        AodLog.add("AOD top-resumed=$isTopResumedActivity")
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        AodLog.add("AOD trimMemory level=$level")
    }

    override fun onStop() {        AodLog.add("AOD stopped finishing=$isFinishing")
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        AodLog.add("AOD window focus=$hasFocus")
    }

    override fun onDestroy() {
        AodLog.add("AOD destroyed finishing=$isFinishing selfFinished=$selfFinished")
        // Closed by the system although nobody here asked: put it back (e.g. it was closed by a swipe or the lock screen).
        if (isFinishing && !selfFinished && !preview) {
            val app = applicationContext
            Handler(Looper.getMainLooper()).postDelayed({ AodState.maybeRelaunch(app, "was closed by the system (nobody asked it to close)") }, 300)
        }
        unregisterReceiver(dndReceiver)
        handler.removeCallbacksAndMessages(null)
        if (AodState.activity?.get() === this) AodState.activity = null
        super.onDestroy()
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_PROXIMITY -> {
                val nowNear = e.values[0] < minOf(5f, e.sensor.maximumRange)
                if (nowNear && !near) nearSince = System.currentTimeMillis()
                if (!nowNear) nearSince = 0L
                near = nowNear
                proxSeen = true
            }
            Sensor.TYPE_ACCELEROMETER -> {
                // The sensor delivers its readings in batches, so a burst arrives at once. Act on the last one only (after 150 ms)
                // instead of flicking covered/uncovered for every reading in the burst.
                accZ = e.values[2]
                accX = e.values[0]
                accY = e.values[1]
                handler.removeCallbacks(applyAccel)
                handler.postDelayed(applyAccel, 150)
                return
            }
            Sensor.TYPE_LIGHT -> {
                lux = e.values[0]
                // Bright around you (about a lit room or more) lifts the night dimming; it drops back once it's clearly dimmer again.
                val was = AodState.ambientBright.value
                val brightNow = if (was) lux >= 60f else lux >= 150f
                if (brightNow != was) {
                    AodState.ambientBright.value = brightNow
                    AodLog.add("ambient light ${lux.toInt()} lux: night dimming ${if (brightNow) "lifted" else "back"}")
                    if (lastNight) applyBrightness()
                }
                darkSince = if (lux <= 3f) (if (darkSince == 0L) System.currentTimeMillis() else darkSince) else 0L
            }
        }
        updateCovered()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

/**
 * How long ago (ms) the phone last accepted a "strong" biometric, i.e. a fingerprint (camera face unlock is not strong).
 * Null when the phone cannot say (Android 14 and older). Long.MAX_VALUE when there has been none since the phone started.
 */
fun strongBiometricAgo(ctx: Context): Long? {
    if (android.os.Build.VERSION.SDK_INT < 35) return null
    return try {
        val bm = ctx.getSystemService(android.hardware.biometrics.BiometricManager::class.java) ?: return null
        val t = bm.javaClass.getMethod("getLastAuthenticationTime", Int::class.javaPrimitiveType)
            .invoke(bm, android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG) as Long
        if (t < 0) Long.MAX_VALUE else (SystemClock.elapsedRealtime() - t).coerceAtLeast(0L)
    } catch (e: Exception) {
        AodLog.limited("strongbio", 3_600_000L, "fingerprint check unavailable: ${e.javaClass.simpleName} ${e.message}")
        null
    }
}
