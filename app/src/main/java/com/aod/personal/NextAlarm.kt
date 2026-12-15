package com.aod.personal

import android.app.AlarmManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.util.Calendar

/**
 * The next alarm clock, working around a vivo/OriginOS bug: a system job registers a fake alarm clock at 00:00 every night
 * (DNS_DAILY_FLUSH), which hides the real alarm whenever that is later than the coming midnight.
 */
object NextAlarm {
    /** What the last look found, for the Settings screen. */
    var status by androidx.compose.runtime.mutableStateOf("not checked yet")

    private var cached = 0L // last genuine alarm seen
    /** True when the time shown is a guess from the last real alarm's time of day (the phone only reports the fake midnight one). */
    @Volatile var estimated = false
    @Volatile private var fromNotif = 0L // alarm time read from the alarm app's "upcoming alarm" notification

    @Volatile private var fromDump = 0L // the real next alarm clock, read from the phone's alarm list
    @Volatile private var dumpAt = 0L
    @Volatile private var dumping = false

    /** Whether the app may read the phone's alarm list (needs a one-off adb grant). */
    fun dumpGranted(ctx: Context) = ctx.checkSelfPermission("android.permission.DUMP") == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** The alarm service also insists on "Usage access" before it will list its alarms. */
    fun usageGranted(ctx: Context): Boolean = try {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        ops.checkOpNoThrow("android:get_usage_stats", android.os.Process.myUid(), ctx.packageName) == android.app.AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { false }

    /**
     * Reads `dumpsys alarm` and finds the earliest alarm clock that belongs to a real app (not the system's fake midnight one).
     * Runs on its own thread; the screen picks the answer up on its next minute tick.
     */
    fun refreshFromDump(ctx: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (dumping || (!force && now - dumpAt < 5 * 60_000L)) return
        dumping = true
        dumpAt = now
        Thread {
            try {
                if (!dumpGranted(ctx)) { status = "Permission missing (DUMP)"; AodLog.limited("alarmdump", 3_600_000L, "alarm list: not allowed (run: adb shell pm grant com.aod.personal android.permission.DUMP)"); fromDump = 0L; return@Thread }
                val head = Regex("""Alarm\{\w+ type \d+ origWhen (\d+) flags \d+ .*procName=(\S+) (\S+)\}""")
                val p = ProcessBuilder("dumpsys", "alarm").redirectErrorStream(true).start()
                val killer = Thread { try { Thread.sleep(10_000); p.destroy() } catch (e: InterruptedException) {} }.also { it.start() }
                var cur = 0L; var pkg = ""; var best = 0L; var owner = ""; var denied = ""; var lineCount = 0
                p.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        lineCount++
                        if (denied.isEmpty() && line.contains("Permission Denial", ignoreCase = true)) denied = line.take(200)
                        val m = head.find(line)
                        if (m != null) { cur = m.groupValues[1].toLong(); pkg = m.groupValues[3]; continue }
                        if (cur > 0 && line.trim() == "Alarm clock:") {
                            if (pkg != "android" && cur > now && (best == 0L || cur < best)) { best = cur; owner = pkg }
                            cur = 0
                        }
                    }
                }
                killer.interrupt()
                fromDump = best
                val hm = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault())
                status = if (best > 0) "Found your real alarm: ${hm.format(java.util.Date(best))} ($owner)"
                else if (denied.isNotEmpty()) "The phone refused to list alarms: $denied"
                else "Read the alarm list ($lineCount lines) but found no real alarm clock in it"
                AodLog.limited("alarmdump", 10 * 60_000L, "alarm list: real next alarm " + (if (best > 0) "${java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(best))} ($owner)" else "none found ($lineCount lines read${if (denied.isNotEmpty()) "; refused: $denied" else ""}; usage access ${usageGranted(ctx)})"))
                UiTick.n++
            } catch (e: Exception) {
                status = "Couldn't read the alarm list: ${e.message}"
                AodLog.limited("alarmdump", 3_600_000L, "alarm list failed: ${e.message}")
            } finally { dumping = false }
        }.start()
    }

    private val timeRx = Regex("""(?<!\d)(\d{1,2})[:.](\d{2})\s*([AaPp])?\.?[Mm]?\.?(?!\d)""")

    /** Called with whatever text the alarm app's notifications carry; picks out the time. Null/blank clears it. */
    fun setFromNotification(text: String?) {
        if (text.isNullOrBlank()) { fromNotif = 0L; return }
        val m = timeRx.find(text) ?: run { fromNotif = 0L; return }
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        val ap = m.groupValues[3].lowercase()
        if (min > 59 || h > 23) { fromNotif = 0L; return }
        if (ap == "p" && h < 12) h += 12
        if (ap == "a" && h == 12) h = 0
        val now = System.currentTimeMillis()
        val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, min); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
        fromNotif = c.timeInMillis
    }

    /** Time of the next real alarm, or null if none can be determined. */
    fun read(ctx: Context): Long? {
        val info = (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).nextAlarmClock
        val now = System.currentTimeMillis()
        estimated = false
        AodLog.limited("nextalarm", 15 * 60_000L, "next alarm clock: " + (info?.let {
            "${java.text.SimpleDateFormat("EEE HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(it.triggerTime))} owner=${it.showIntent?.creatorPackage} bogus=${isBogus(it)}"
        } ?: "none") + " | from notification: ${if (fromNotif > now) java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(fromNotif)) else "none"} | last real: ${if (Prefs.lastRealAlarm > 0) java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(Prefs.lastRealAlarm)) else "none"}")
        if (info != null && !isBogus(info)) {
            cached = info.triggerTime
            Prefs.lastRealAlarm = cached
            status = "The phone reports your real alarm: " + java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(info.triggerTime))
            return info.triggerTime
        }
        if (info == null) { status = "The phone says no alarm is set"; return null }
        // The phone's first alarm is the fake midnight one: read the alarm list for the real one.
        refreshFromDump(ctx)
        if (fromDump > now) return fromDump
        // Only the fake midnight alarm (or nothing) is visible: say nothing rather than guess.
        return null
    }

    private fun isBogus(info: AlarmManager.AlarmClockInfo): Boolean {
        val c = Calendar.getInstance().apply { timeInMillis = info.triggerTime }
        val midnight = c.get(Calendar.HOUR_OF_DAY) == 0 && c.get(Calendar.MINUTE) == 0 && c.get(Calendar.SECOND) == 0
        if (!midnight) return false
        // A real alarm has a "show" screen from its own app; the system job has none or belongs to "android".
        val owner = info.showIntent?.creatorPackage
        return owner == null || owner == "android"
    }
}
