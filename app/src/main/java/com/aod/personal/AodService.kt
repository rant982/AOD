package com.aod.personal

import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * When the screen turns off (power button or timeout): lock the phone, then show the AOD over the lock screen.
 * Safety rule: the AOD is only ever shown while Android reports the device as PIN/pattern/password-locked.
 */
class AodService : Service() {
    private val handler = Handler(Looper.getMainLooper())

    companion object {
        @Volatile var running = false
        @Volatile var instance: AodService? = null
    }

    // ---- Pocket sleep ----------------------------------------------------------------------------------------------
    private val lightListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            if (!Prefs.pocketByLight) return
            handler.removeCallbacks(uncoveredRun)
            // Out of the pocket: clearly bright (30 lux or more) for 3 s in a row, so the phone's own screen light can't wake it.
            if (e.values[0] >= 30f) handler.postDelayed(uncoveredRun, 3000)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val proxListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            if (Prefs.pocketByLight) return // sleeping because of darkness: wake on light, not on the proximity sensor
            val near = e.values[0] < minOf(5f, e.sensor.maximumRange)
            handler.removeCallbacks(uncoveredRun)
            // Uncovered for 1.5 s in a row (so a flicker in a pocket doesn't wake it).
            if (!near) handler.postDelayed(uncoveredRun, 1500)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }
    private val uncoveredRun = Runnable { endPocketSleep("it was uncovered", relaunch = true) }
    private var watchingProx = false

    private fun watchProximity(on: Boolean) {
        val sm = getSystemService(SensorManager::class.java)
        if (on && !watchingProx) {
            if (Prefs.pocketByLight) {
                // The wake-up version of the light sensor keeps reporting while the screen and processor sleep.
                sm.getDefaultSensor(Sensor.TYPE_LIGHT, true)?.let { sm.registerListener(lightListener, it, SensorManager.SENSOR_DELAY_NORMAL) }
            } else {
                sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sm.registerListener(proxListener, it, SensorManager.SENSOR_DELAY_NORMAL) }
            }
            watchingProx = true
        } else if (!on && watchingProx) {
            sm.unregisterListener(proxListener)
            sm.unregisterListener(lightListener)
            watchingProx = false
            handler.removeCallbacks(uncoveredRun)
        }
    }

    /** Called by the AOD when the phone has been covered for a while. Switches the screen off and starts watching for it to be uncovered. */
    fun beginPocketSleep(byLight: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        if (!Prefs.pocketSleep) return false
        if (AodState.pocketSleeping) return false
        if (now - AodState.lastPocketWake < 45_000) return false // just woken: give it 45 s before sleeping again
        if (now < AodState.pocketBlockedUntil) {
            AodLog.limited("pocketblocked", 60_000, "Pocket sleep paused for another ${(AodState.pocketBlockedUntil - now) / 1000} s")
            return false
        }
        if (LockHelperService.instance == null) {
            AodState.pocketBlockedUntil = now + 30 * 60_000L
            AodState.log("Pocket sleep not possible: the Lock helper (accessibility) isn't running.")
            return false
        }
        // Loop guard: never more than 3 pocket sleeps in two minutes; after that, back to a black screen for 10 minutes.
        AodState.sleepTimes.removeAll { now - it > 120_000 }
        AodState.sleepTimes.add(now)
        if (AodState.sleepTimes.size > 3) {
            AodState.pocketBlockedUntil = now + 10 * 60_000L
            AodState.sleepTimes.clear()
            AodState.log("Pocket sleep paused for 10 minutes: it kept switching on and off.")
            return false
        }
        val sm = getSystemService(SensorManager::class.java)
        if (byLight && sm.getDefaultSensor(Sensor.TYPE_LIGHT, true) == null) {
            // Only the darkness route is impossible here; the proximity sensor route keeps working.
            Prefs.noWakeLight = true
            AodState.log("Pocket sleep by darkness is not possible on this phone (no wake-up light sensor); using the proximity sensor only.")
            return false
        }
        if (!byLight && sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) == null) return false
        Prefs.pocketByLight = byLight
        AodState.pocketSleeping = true
        Prefs.pocketSleepAt = now
        Prefs.aodHeartbeat = 0
        watchProximity(true)
        AodState.log("Pocket sleep: ${if (byLight) "dark and upright" else "covered"} for a while, so the screen is being switched off. It comes back when ${if (byLight) "it is light again" else "uncovered"}.")
        lockPhone(this)
        // If the screen didn't actually go off, give up on this (and don't try again for 30 minutes).
        handler.postDelayed({
            if (AodState.pocketSleeping && getSystemService(PowerManager::class.java).isInteractive) {
                AodState.pocketBlockedUntil = System.currentTimeMillis() + 30 * 60_000L
                endPocketSleep("the screen would not switch off", relaunch = false)
            }
        }, 3000)
        return true
    }

    /** Pocket sleep is over. [relaunch] = bring the AOD back (when uncovered); not when the user woke the phone themselves. */
    fun endPocketSleep(why: String, relaunch: Boolean) {
        if (!AodState.pocketSleeping && Prefs.pocketSleepAt == 0L) return
        AodState.pocketSleeping = false
        Prefs.pocketSleepAt = 0L
        AodState.lastPocketWake = System.currentTimeMillis()
        watchProximity(false)
        AodState.log("Pocket sleep over ($why)." + if (relaunch) " Bringing the AOD back." else "")
        if (relaunch && !AodState.showing) handler.post { launch(true) }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val kmx = getSystemService(KeyguardManager::class.java)
            val state = "showing=${AodState.showing} deviceLocked=${kmx.isDeviceLocked} keyguard=${kmx.isKeyguardLocked}"
            if (i.action == Intent.ACTION_SCREEN_ON) {
                AodLog.add("SCREEN_ON $state")
                // The phone was woken by the user (power button) or a notification, not by being uncovered: leave pocket sleep.
                if (AodState.pocketSleeping && Prefs.pocketSleepAt > 0 && System.currentTimeMillis() - Prefs.pocketSleepAt > 2000) {
                    endPocketSleep("the screen was switched on", relaunch = false)
                }
                return
            }
            if (i.action != Intent.ACTION_SCREEN_OFF) return
            AodLog.add("SCREEN_OFF $state")
            if (AodState.pocketSleeping) {
                // We switched the screen off on purpose (pocket sleep). Close the AOD and leave the screen off.
                AodState.finish()
                AodLog.add("SCREEN_OFF: pocket sleep, so the AOD was not relaunched")
                return
            }
            if (System.currentTimeMillis() < AodState.suppressRelaunchUntil) {
                // The user was on the way into the phone (lock screen timed out first): don't throw the AOD back up.
                AodState.suppressRelaunchUntil = 0
                AodState.wantHomeUntil = 0
                AodState.pendingOpen = null
                AodState.pendingIntent = null
                AodLog.add("SCREEN_OFF: the user was heading into the phone, so the AOD was not relaunched")
                return
            }
            AodState.pendingOpen = null // never open a stale message after the screen has gone off
            AodState.pendingIntent = null
            if (System.currentTimeMillis() - AodState.lastLaunch < 1500) return
            val missing = Requirements.missingForService(this@AodService)
            if (missing.isNotEmpty()) {
                AodState.log("Screen off: AOD NOT shown. Setup incomplete (${missing.joinToString { it.title }}).")
                return
            }
            if (AodState.showing && Prefs.powerOff) {
                AodState.finish() // power button = fully off
                lockPhone(this@AodService)
                return
            }
            AodState.finish()
            handler.removeCallbacksAndMessages(null)
            handler.post {
                if (!getSystemService(KeyguardManager::class.java).isDeviceLocked) lockPhone(this@AodService)
                handler.postDelayed({ launch(true) }, 250)
            }
        }
    }

    private var openWake: PowerManager.WakeLock? = null

    /**
     * After you deliberately open something from the AOD (a message, the weather, the calendar, the clock to Home) the screen
     * must stay on while it appears. Otherwise the phone can switch the screen off again within a few seconds (it counts
     * from your last touch on the AOD), which looks like the app opening and then closing, with the AOD coming back.
     */
    fun holdScreenAwake(ms: Long = 20_000) {
        try {
            openWake?.let { if (it.isHeld) it.release() }
            @Suppress("DEPRECATION")
            val w = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE, "aod:open")
            w.acquire(ms)
            openWake = w
            AodLog.add("Screen held on for ${ms / 1000} s while the thing you opened appears")
        } catch (e: Exception) {
            AodLog.add("Could not hold the screen on: ${e.message}")
        }
    }

    /** A charger was connected or taken away: the AOD confirms a connection boldly for a few seconds. */
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val on = i.action == Intent.ACTION_POWER_CONNECTED
            AodState.chargeAt.longValue = if (on) System.currentTimeMillis() else 0L
            AodLog.add(if (on) "charger connected" else "charger disconnected")
        }
    }

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            AodLog.add("USER_PRESENT (phone unlocked)")
            val now = System.currentTimeMillis()
            val n = AodState.pendingOpen
            AodState.pendingOpen = null
            val pi = AodState.pendingIntent
            AodState.pendingIntent = null
            AodState.suppressRelaunchUntil = 0
            if (n != null) {
                // Triple-tapped an icon or its text: take the user to that app.
                if (now - AodState.pendingAt < 60_000) {
                    holdScreenAwake()
                    // Open it straight away: waiting only left the app you were in on screen for longer before it was replaced.
                    AodLog.add("Opening the message you chose (${n.pkg}) at the unlock")
                    openNotificationNow(this@AodService, n)
                }
            } else if (pi != null) {
                // Triple-tapped the calendar line: take the user to that appointment.
                if (now - AodState.pendingAt < 60_000) {
                    holdScreenAwake()
                    AodLog.add("Opening the appointment you chose at the unlock")
                    try {
                        startActivity(pi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) {
                        AodLog.add("Could not open the calendar: ${e.message}")
                    }
                }
            } else {
                // Triple-tapped the clock: nothing is opened. You land in the app you were in, never in the AOD.
                AodLog.add("Back to the app you were in (nothing was chosen to open)")
                holdScreenAwake()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        running = true
        instance = this
        AodLog.add("service created")
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        registerReceiver(unlockReceiver, IntentFilter(Intent.ACTION_USER_PRESENT))
        registerReceiver(powerReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        })
        NextAlarm.watch(this)
        // The app was restarted while the screen was switched off for pocket sleep: keep watching for it to be uncovered.
        if (Prefs.pocketSleepAt > 0) {
            if (System.currentTimeMillis() - Prefs.pocketSleepAt < 6 * 3_600_000L && !getSystemService(PowerManager::class.java).isInteractive) {
                AodState.pocketSleeping = true
                watchProximity(true)
                AodLog.add("Pocket sleep resumed after the app restarted.")
            } else Prefs.pocketSleepAt = 0L
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("aod", "AOD running", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel("aod_alert", "AOD can't run", NotificationManager.IMPORTANCE_DEFAULT))
        val missing = Requirements.missingForService(this)
        if (missing.isNotEmpty()) {
            // Refuse to run half-configured: say so, switch off, stop.
            val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val alert = NotificationCompat.Builder(this, "aod_alert")
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("My AOD can't run")
                .setContentText("Missing: " + missing.joinToString { it.title })
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            ServiceCompat.startForeground(
                this, 1, alert,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            )
            stopForeground(STOP_FOREGROUND_DETACH)
            AodState.log("Not started. Missing: " + missing.joinToString { it.title })
            stopSelf()
            return START_NOT_STICKY
        }
        val n: Notification = NotificationCompat.Builder(this, "aod")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Always-on display is active")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
        ServiceCompat.startForeground(
            this, 1, n,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        )
        val why = when (intent?.getStringExtra("reason")) {
            "boot" -> "after restart"
            "update" -> "after app update"
            "keeper" -> "restarted by watchdog"
            else -> "from the app"
        }
        Prefs.lastStart = java.text.SimpleDateFormat("EEE d MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date()) + " ($why)"
        AodLog.add("service started $why (${if (intent == null) "system restart, no intent" else "explicit start"})")
        IdleTimeout.apply(this, true)
        WatchdogReceiver.schedule(this)
        AodState.resumeAfterDeath(this)
        return START_STICKY
    }

    private fun launch(retry: Boolean) {
        if (!Settings.canDrawOverlays(this)) {
            AodState.log("AOD NOT shown: no 'Draw over other apps' permission.")
            return
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isDeviceLocked) {
            // Never show the AOD over an unlocked phone. Try once more, then give up (screen stays off).
            if (retry) {
                lockPhone(this)
                handler.postDelayed({ launch(false) }, 400)
            } else {
                AodState.log("AOD NOT shown: Android says the phone isn't locked yet (set 'Automatically lock' to Immediately or enable the lock helper; or Smart Lock is keeping it open). Screen left off.")
            }
            return
        }
        AodState.lastLaunch = System.currentTimeMillis()
        AodState.log("Screen off: phone locked, AOD shown.")
        startActivity(
            Intent(this, AodActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        )
    }

    override fun onDestroy() {
        running = false
        if (instance === this) instance = null
        watchProximity(false)
        try { openWake?.let { if (it.isHeld) it.release() } } catch (e: Exception) {}
        AodState.pocketSleeping = false
        Prefs.pocketSleepAt = 0L
        AodLog.add("service destroyed")
        IdleTimeout.apply(this, false) // give the phone its own screen timeout back
        NightBrightness.restore(this)
        unregisterReceiver(screenReceiver)
        unregisterReceiver(unlockReceiver)
        try { unregisterReceiver(powerReceiver) } catch (e: Exception) { }
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
