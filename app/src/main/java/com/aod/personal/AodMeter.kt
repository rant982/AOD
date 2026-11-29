package com.aod.personal

import android.content.Context
import android.os.BatteryManager
import android.os.SystemClock

/**
 * Measures what the AOD costs: while it's showing and the phone is on battery, it samples the battery's charge counter
 * (in microamp-hours) about every 30 seconds and adds up the time and the charge used.
 */
object AodMeter {
    private var lastT = 0L
    private var lastC = -1L

    fun sample(ctx: Context) {
        try {
            val bm = ctx.getSystemService(BatteryManager::class.java)
            val c = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            val t = SystemClock.elapsedRealtime()
            if (bm.isCharging || c <= 0L) {
                lastT = 0L
                return
            }
            if (lastT != 0L && t - lastT in 20_000..300_000 && lastC > 0) {
                val used = lastC - c
                if (used >= 0) {
                    Prefs.meterMs += t - lastT
                    Prefs.meterUah += used
                }
            }
            lastT = t
            lastC = c
        } catch (e: Exception) {
        }
    }

    /** e.g. "AOD cost while showing: about 85 mA (1.7% of the battery per hour), measured over 3.2 h on battery". */
    fun summary(ctx: Context): String {
        val hours = Prefs.meterMs / 3_600_000.0
        if (hours < 0.1) return "AOD battery cost: measuring (needs about 10 minutes of the AOD showing while unplugged)"
        val mA = Prefs.meterUah / hours / 1000.0
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val counter = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val pct = if (level in 1..100 && counter > 0) mA * 1000.0 / (counter * 100.0 / level) * 100.0 else null
        return "AOD battery cost: about %.0f mA".format(mA) + (if (pct != null) " (%.1f%% of the battery per hour)".format(pct) else "") +
            ", measured over %.1f h on battery".format(hours)
    }
}
