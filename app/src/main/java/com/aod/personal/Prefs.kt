package com.aod.personal

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Goes up by one whenever any setting changes, so a screen that reads it redraws at once (used by the settings preview). */
object UiTick {
    var n by mutableIntStateOf(0)
}

object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(c: Context) {
        AodLog.init(c)
        if (!::sp.isInitialized) sp = c.applicationContext.getSharedPreferences("aod", Context.MODE_PRIVATE)
    }

    private class B(val k: String, val d: Boolean) : ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getBoolean(k, d)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
            sp.edit().putBoolean(k, value).apply()
            UiTick.n++
        }
    }
    private class I(val k: String, val d: Int) : ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getInt(k, d)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
            sp.edit().putInt(k, value).apply()
            UiTick.n++
        }
    }
    private class F(val k: String, val d: Float) : ReadWriteProperty<Any?, Float> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getFloat(k, d)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Float) {
            sp.edit().putFloat(k, value).apply()
            UiTick.n++
        }
    }
    private class L(val k: String, val d: Long) : ReadWriteProperty<Any?, Long> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getLong(k, d)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Long) {
            sp.edit().putLong(k, value).apply()
            UiTick.n++
        }
    }
    private class S(val k: String, val d: String) : ReadWriteProperty<Any?, String> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getString(k, d) ?: d
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) {
            sp.edit().putString(k, value).apply()
            UiTick.n++
        }
    }

    val ALL_BLOCKS = listOf("LOGO", "CLOCK", "DATE", "BATTERY", "WEATHER", "CALENDAR", "MUSIC", "NOTIFS")

    /** Top-to-bottom order of everything on the AOD. Unknown entries are dropped and missing ones appended. */
    var order by S("order", ALL_BLOCKS.joinToString(","))

    fun orderList(): List<String> {
        val saved = order.split(",").filter { it in ALL_BLOCKS }.distinct()
        return saved + ALL_BLOCKS.filter { it !in saved }
    }

    var enabled by B("enabled", false)
    /** The Christmas and Hanukkah theme: snow, lights and a greeting, through December. */
    var holiday by B("holiday", false)
    var holidayOff by I("holidayOff", 0) // 1 once the festive theme has been switched off on this phone (build 189)

    /** Setup steps the app cannot detect, which the user has confirmed doing ("autostart", "bgpower", "recentslock"). */
    var confirmedSteps: Set<String>
        get() = sp.getStringSet("confirmedSteps", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("confirmedSteps", v).apply()

    /** Written every ~10 seconds while the AOD is showing; 0 when it was closed on purpose. Lets a restarted app resume at once. */
    var aodHeartbeat by L("aodHeartbeat", 0L)
    var lastStart by S("lastStart", "")

    // Appearance
    var clockStyle by I("clockStyle", 0) // 0 single line, 1 stacked, 2 bold + light, 3 analog
    /** Which analog face (see ANALOG_FACES). */
    var analogFace by I("analogFace", 0)
    var layoutStyle by I("layoutStyle", 1) // 0 Classic, 1 Modern (info row on top, clock in the middle, cards below)
    var tz2On by B("tz2On", false)
    var tz2Id by S("tz2Id", "Europe/London")
    var tz2Name by S("tz2Name", "London")
    var tz2Layout by I("tz2Layout", 0) // 0 small below, 1 same size below, 2 side by side, 3 small, same line
    /** Phone turned on its side: the whole screen becomes a big bedside clock. */
    var landscapeClock by B("landscapeClock", true)
    var font by I("font", 0)
    var use24h by B("use24h", true)
    var hue by F("hue", 0f)
    var sat by F("sat", 0f)
    var clockScale by F("clockScale", 1f)
    var nightDim by B("nightDim", true)
    /** Night mode (dark) only applies between these hours, so Do Not Disturb in the daytime (an interview, say) stays bright. */
    var nightHoursOnly by B("nightHoursOnly", true)
    /** Night = after sunset and before sunrise where the phone is (falls back to the fixed hours if its location is unknown). */
    var nightBySun by B("nightBySun", true)
    var sunLat by S("sunLat", "")
    var sunLon by S("sunLon", "")
    var nightFrom by I("nightFrom", 21)
    var nightTo by I("nightTo", 7)
    var nightBrightness by F("nightBrightness", 0.03f)

    /** At night (Do Not Disturb on) the clock, icons and text themselves are drawn at this fraction of full brightness. */
    var nightContent by F("nightContent", 0.35f)
    var logoMode by I("logoMode", 0) // 0 none, 1 image, 2 text
    var logoText by S("logoText", "")

    // Info lines
    var showDate by B("showDate", true)
    var showBattery by B("showBattery", true)
    var showAlarm by B("showAlarm", true)
    var lastRealAlarm by L("lastRealAlarm", 0L)
    var alarmFix by I("alarmFix", 0)
    var alarmPkg by S("alarmPkg", "") // the app that owns the real alarm (learned when the phone reports it)
    var lastRealAt by L("lastRealAt", 0L) // when the phone last reported that real alarm
    var alarmRows by S("alarmRows", "") // the alarm app's own list of alarms, as read off its screen
    var alarmRowsAt by L("alarmRowsAt", 0L)
    var alarmListSig by S("alarmListSig", "") // what the alarm app's list screen looks like: list id, newline, selected tab label
    var showMilliamps by B("showMilliamps", true)
    var showWeather by B("showWeather", true)
    var fahrenheit by B("fahrenheit", false)
    var lat by S("lat", "")
    var lon by S("lon", "")
    var showCalendar by B("showCalendar", true)
    var showMusic by B("showMusic", true)

    // Notifications
    var showNotifs by B("showNotifs", true)
    var iconStyle by I("iconStyle", 0) // 0 mono, 1 brand colour, 2 app icon
    var showPreview by B("alwaysPreview", false)
    var edgeLight by B("edgeLight", true)
    var flashIcon by B("flashIcon", true)
    /** Show a Reply button on notifications that accept replies (sending needs a long press). */
    var allowReply by B("allowReply", true)
    /** Battery meter totals: time and charge used while the AOD was showing on battery. */
    var meterMs by L("meterMs", 0L)
    var meterUah by L("meterUah", 0L)
    /** Ask the screen for its lowest refresh rate while the AOD is up (the clock changes once a minute). */
    var lowRefresh by B("lowRefresh", true)
    /** By day the idle AOD is drawn at this share of full brightness; 1 = no dimming. A touch brightens it for a while. */
    var dayDim by F("dayDim", 0.35f)
    /** The build whose release notes were last shown, so they pop up once after an update. */
    var lastSeenBuild by I("lastSeenBuild", 0)
    /** Your own one-tap reply starters, comma separated; shown beside the phone's suggested replies. */
    var quickReplies by S("quickReplies", "Yes,No,OK,Thanks,On my way")
    /** How long a new notification's icon keeps flashing, in seconds. */
    var flashSeconds by I("flashSeconds", 3)
    var showBadge by B("showBadge", true)
    var blocked: Set<String>
        get() = sp.getStringSet("blocked", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("blocked", v).apply()

    /** Alerts muted for a while: "pkg|title<SOH>untilMillis". */
    var timedMutes: Set<String>
        get() = sp.getStringSet("timedMutes", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("timedMutes", v).apply()

    fun muteFor(pkg: String, title: String, ms: Long) {
        val now = System.currentTimeMillis()
        val id = "$pkg|$title\u0001"
        timedMutes = timedMutes.filter { (it.substringAfter('\u0001').toLongOrNull() ?: 0L) > now && !it.startsWith(id) }.toSet() + (id + (now + ms))
    }

    fun unmute(pkg: String, title: String) {
        val id = "$pkg|$title\u0001"
        timedMutes = timedMutes.filterNot { it.startsWith(id) }.toSet()
    }

    fun mutedNow(pkg: String, title: String): Boolean {
        val id = "$pkg|$title\u0001"
        val now = System.currentTimeMillis()
        return timedMutes.any { it.startsWith(id) && (it.substringAfter('\u0001').toLongOrNull() ?: 0L) > now }
    }

    /** Calendar events swiped away on the AOD, as "eventId|beginMillis". Old ones are pruned automatically. */
    /** One-off: cleared the removed/snoozed appointment lists (they had grown to hide nearly everything). */
    var calResetDone by B("calResetDone", false)

    /** The diary panel shows only this diary (its name); empty = all of them. */
    var diaryFilter by S("diaryFilter", "")

    /** The chosen diaries (empty = all), stored as names separated by a line break. */
    var diaryPicks: Set<String>
        get() = diaryFilter.split('\n').filter { it.isNotBlank() }.toSet()
        set(v) { diaryFilter = v.joinToString("\n") }

    /** Diary colours you chose, stored as "diary name<SOH>argb". A diary without one uses its colour from the calendar app. */
    var diaryColors: Set<String>
        get() = sp.getStringSet("diaryColors", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("diaryColors", v).apply().also { UiTick.n++ }

    fun setDiaryColor(name: String, argb: Int?) {
        val id = "$name\u0001"
        diaryColors = diaryColors.filterNot { it.startsWith(id) }.toSet() + (if (argb != null) setOf(id + argb) else emptySet())
    }

    var dismissedEvents: Set<String>
        get() = sp.getStringSet("dismissedEvents", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("dismissedEvents", v).apply()

    /** Snoozed appointments, as "eventId|begin|snoozedUntilMillis". */
    var snoozedEvents: Set<String>
        get() = sp.getStringSet("snoozedEvents", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("snoozedEvents", v).apply()

    /** Notifications hidden for good, stored as "package|title". */
    var muted: Set<String>
        get() = sp.getStringSet("muted", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("muted", v).apply()

    // Colours: ARGB, 0 = automatic (follows the main colour)
    var clockColor by I("clockColor", 0)
    var clockMinColor by I("clockMinColor", 0)
    var logoColor by I("logoColor", 0)
    var infoColor by I("infoColor", 0)

    // 0 short, 1 with description, 2 full (feels like, high and low)
    var weatherStyle by I("weatherStyle", 0)
    /** Package of the weather app opened by a triple-tap on the weather ("" = Google weather in the browser). */
    var weatherApp by S("weatherApp", "")
    var wFeels by F("wFeels", -999f)
    var wHi by F("wHi", -999f)
    var wLo by F("wLo", -999f)
    /** The place name for the forecast (from the phone's location) and where it was looked up, "lat,lon". */
    var wPlace by S("wPlace", "")
    var wPlaceAt by S("wPlaceAt", "")

    var blockGap by F("blockGap", 8f) // dp between items on the AOD
    var shiftAmount by I("shiftAmount", 1) // 0 small, 1 medium, 2 large

    // Behaviour
    var pixelShift by B("pixelShift", true)

    /** Taps needed on the clock / an icon / a calendar line to leave the AOD: 2 or 3. */
    var openTaps by I("openTaps", 2)
    /** Leave the AOD with one swipe up on the clock / an icon / a calendar line, instead of tapping several times. */
    var openSwipe by B("openSwipe", false)
    var unlockThrough by B("unlockThrough", false) // face or fingerprint unlocking the phone under the AOD takes you straight in
    /** A fingerprint marker on the AOD, over an in-screen sensor: touching it goes to the lock screen, where the sensor works. */
    var fpMarker by B("fpMarker", false)
    /** Centre of the marker, as a fraction of the screen height from the top. */
    var fpMarkerY by F("fpMarkerY", 0.8f)
    /** Press and hold a notification icon or its message to open its app. */
    var longPressOpen by B("longPressOpen", true)
    /** With swipe mode on, a long swipe up anywhere on the screen (while no alert is open) also leaves the AOD. */
    var swipeAnywhere by B("swipeAnywhere", false)
    var powerOff by B("powerOff", false)

    /** At night, also lower the phone's own brightness so a lock-screen flash between AOD runs is dim. */
    var nightSystem by B("nightSystem", true)
    /** The phone's brightness mode/level saved while dimmed for the night (-1 = not dimmed). */
    var nbMode by I("nbMode", -1)
    var nbValue by I("nbValue", -1)

    /** Minutes of no use before the AOD takes over from the normal screen (0 = leave the phone's own screen timeout alone). */
    var idleMinutes by I("idleMinutes", 0)
    /** The phone's own screen timeout (ms) saved while we override it, -1 when not overriding. */
    var origTimeout by I("origTimeout", -1)
    /** Calendar line: 0 = just "Appointment" (tap for whose diary, the times and the title), 1 = always the full detail. */
    var calendarStyle by I("calendarStyle", 0)
    var hideCovered by B("hideCovered", true)
    /** Also treat "dark, held upright and not charging" as being in a pocket or bag (black screen). */
    var darkPocket by B("darkPocket", true)
    /** Pocket sleep: when the proximity sensor has been covered for about 8 s, switch the screen fully off; it comes back when uncovered. */
    var pocketSleep by B("pocketSleep", true)
    /** When pocket sleep began (0 = not sleeping), so a restarted app still knows the screen was switched off on purpose. */
    var pocketSleepAt by L("pocketSleepAt", 0L)
    /** The current pocket sleep was triggered by darkness (not the proximity sensor), so it wakes on light instead. */
    var pocketByLight by B("pocketByLight", false)
    /** This phone has no light sensor that works while it sleeps, so darkness can't be used to wake it: only the proximity sensor is used. */
    var noWakeLight by B("noWakeLight", false)

    /** Ignore every touch while covered, just after being uncovered, when rubbed by fabric, or with more than one finger. */
    var pocketGuard by B("pocketGuard", true)

    // Weather cache
    var wTemp by F("wTemp", 0f)
    var wCode by I("wCode", -1)
    var wTime by L("wTime", 0L)
}
