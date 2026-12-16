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

    /** The alarm service also insists on this one (checked as a real permission, so the usage-access switch alone is not enough). */
    fun usageGranted(ctx: Context): Boolean = ctx.checkSelfPermission("android.permission.PACKAGE_USAGE_STATS") == android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * Reads `dumpsys alarm` and finds the earliest alarm clock that belongs to a real app (not the system's fake midnight one).
     * Runs on its own thread; the screen picks the answer up on its next minute tick.
     */
    fun refreshFromDump(ctx: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        // A look that hangs (some phones never answer) must not block the next one.
        if (dumping && now - dumpAt < 25_000L) return
        if (!force && now - dumpAt < 5 * 60_000L) return
        dumping = true
        dumpAt = now
        status = "Looking\u2026"
        Thread {
            try {
                if (!dumpGranted(ctx)) { status = "Permission missing (DUMP)"; AodLog.limited("alarmdump", 3_600_000L, "alarm list: not allowed (run: adb shell pm grant com.aod.personal android.permission.DUMP)"); fromDump = 0L; return@Thread }
                val head = Regex("""Alarm\{\w+ type \d+ origWhen (\d+) flags \d+ .*procName=(\S+) (\S+)\}""")
                var cur = 0L; var pkg = ""; var best = 0L; var owner = ""; var denied = ""; var lineCount = 0
                fun scan(lines: Sequence<String>) {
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
                var how = "dumpsys"
                var exit = ""
                try {
                    val p = ProcessBuilder("dumpsys", "alarm").redirectErrorStream(true).start()
                    val killer = Thread { try { Thread.sleep(10_000); p.destroy() } catch (e: InterruptedException) {} }.also { it.start() }
                    p.inputStream.bufferedReader().useLines { scan(it) }
                    exit = try { "exit ${p.waitFor()}" } catch (e: Exception) { "" }
                    killer.interrupt()
                } catch (e: Exception) { exit = "dumpsys failed: ${e.message}" }
                // The dumpsys program may be blocked from an app: ask the alarm service directly instead.
                if (lineCount == 0) {
                    how = "direct"
                    try {
                        val sm = Class.forName("android.os.ServiceManager")
                        val binder = sm.getMethod("getService", String::class.java).invoke(null, "alarm") as android.os.IBinder
                        val pipe = android.os.ParcelFileDescriptor.createPipe()
                        val reader = Thread { try { android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe[0]).bufferedReader().useLines { scan(it) } } catch (e: Exception) { } }
                        reader.start()
                        val caller = Thread { try { binder.dump(pipe[1].fileDescriptor, arrayOf<String>()) } catch (e: Exception) { } finally { try { pipe[1].close() } catch (e: Exception) { } } }
                        caller.start()
                        caller.join(8_000)
                        reader.join(2_000)
                    } catch (e: Exception) { exit += " | direct failed: ${e.javaClass.simpleName} ${e.message}" }
                }
                var probe = ""
                if (best == 0L && lineCount == 0) {
                    // Does this phone let the app dump anything at all? (tells "alarm list blocked" from "dumps blocked")
                    probe = try {
                        val q = ProcessBuilder("dumpsys", "battery").redirectErrorStream(true).start()
                        val kq = Thread { try { Thread.sleep(6_000); q.destroy() } catch (e: InterruptedException) {} }.also { it.start() }
                        val n = q.inputStream.bufferedReader().useLines { it.count() }
                        kq.interrupt()
                        "; test dump of the battery service gave $n lines"
                    } catch (e: Exception) { "; test dump failed: ${e.message}" }
                }
                fromDump = best
                val hm = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault())
                status = if (best > 0) "Found your real alarm: ${hm.format(java.util.Date(best))} ($owner)"
                else if (denied.isNotEmpty()) "The phone refused to list alarms: $denied"
                else "Read the alarm list via $how ($lineCount lines${if (exit.isNotBlank()) "; $exit" else ""}) but found no real alarm clock in it$probe"
                AodLog.limited("alarmdump", 10 * 60_000L, "alarm list: " + status)
                UiTick.n++
            } catch (e: Exception) {
                status = "Couldn't read the alarm list: ${e.message}"
                AodLog.limited("alarmdump", 3_600_000L, "alarm list failed: ${e.message}")
            } finally { dumping = false }
        }.start()
    }

    private var watching = false

    /** Notices the moment the phone's next alarm changes (just after midnight the real one appears), so it is remembered even with the screen off. */
    fun watch(ctx: Context) {
        if (watching) return
        watching = true
        val app = ctx.applicationContext
        app.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) { read(app) }
        }, android.content.IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
        read(app)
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
        if (Prefs.alarmFix < 2) { Prefs.lastRealAlarm = 0L; cached = 0L; Prefs.alarmPkg = ""; Prefs.alarmFix = 2 } // an earlier version could remember a system alarm
        AodLog.limited("nextalarm", 15 * 60_000L, "next alarm clock: " + (info?.let {
            "${java.text.SimpleDateFormat("EEE HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(it.triggerTime))} owner=${it.showIntent?.creatorPackage} bogus=${isBogus(it)}"
        } ?: "none") + " | from notification: ${if (fromNotif > now) java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(fromNotif)) else "none"} | last real: ${if (Prefs.lastRealAlarm > 0) java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(Prefs.lastRealAlarm)) else "none"}")
        if (info != null && !isBogus(info)) {
            cached = info.triggerTime
            Prefs.lastRealAlarm = cached
            info.showIntent?.creatorPackage?.let { if (it != "android") Prefs.alarmPkg = it }
            status = "The phone reports an alarm for " + java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(info.triggerTime)) + " from " + (info.showIntent?.creatorPackage ?: "an unknown app")
            return info.triggerTime
        }
        if (info == null) { status = "The phone says no alarm is set"; return null }
        // The phone's first alarm is the fake midnight one: read the alarm list for the real one.
        refreshFromDump(ctx)
        if (fromDump > now) return fromDump
        if (fromNotif > now) return fromNotif
        // The alarm list can't be read: use the real alarm the phone showed once the fake one was out of the way. That is a
        // time the phone really reported (not a guess); it only goes stale if you change that alarm afterwards.
        if (Prefs.lastRealAlarm > now) return Prefs.lastRealAlarm
        return null
    }

    /** The phone's own housekeeping alarms (the vivo midnight flush and similar): registered as alarm clocks by the system, with no app to open. */
    private fun isBogus(info: AlarmManager.AlarmClockInfo): Boolean {
        val owner = info.showIntent?.creatorPackage
        return owner == null || owner == "android"
    }
}
