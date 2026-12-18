package com.aod.personal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.util.Calendar
import kotlin.math.sin

/** The festive theme: Christmas time and Hanukkah. Switch off in Settings. */
object Holiday {
    fun active(now: Long): Boolean {
        // Switched off for everyone once (it can still be turned back on in Settings).
        if (Prefs.holidayOff < 1) { Prefs.holidayOff = 1; if (Prefs.holiday) Prefs.holiday = false }
        if (!Prefs.holiday) return false
        val c = Calendar.getInstance().apply { timeInMillis = now }
        // Christmas time only (18 December to New Year's Day), and on each day of Hanukkah. Back by itself every year.
        val christmasTime = c.get(Calendar.MONTH) == Calendar.DECEMBER && c.get(Calendar.DAY_OF_MONTH) >= 18 ||
            c.get(Calendar.MONTH) == Calendar.JANUARY && c.get(Calendar.DAY_OF_MONTH) <= 1
        return christmasTime || hanukkahDay(now) > 0
    }

    /** Which day of Hanukkah it is (1 to 8), or 0. Uses the Hebrew calendar, so it is right every year. */
    fun hanukkahDay(now: Long): Int = try {
        val h = android.icu.util.HebrewCalendar().apply { timeInMillis = now }
        val month = h.get(android.icu.util.Calendar.MONTH)
        val day = h.get(android.icu.util.Calendar.DAY_OF_MONTH)
        val n = when (month) {
            android.icu.util.HebrewCalendar.KISLEV -> day - 24
            android.icu.util.HebrewCalendar.TEVET -> {
                val k = android.icu.util.HebrewCalendar().apply {
                    set(android.icu.util.Calendar.YEAR, h.get(android.icu.util.Calendar.YEAR))
                    set(android.icu.util.Calendar.MONTH, android.icu.util.HebrewCalendar.KISLEV)
                    set(android.icu.util.Calendar.DAY_OF_MONTH, 1)
                }
                day + (k.getActualMaximum(android.icu.util.Calendar.DAY_OF_MONTH) - 24)
            }
            else -> 0
        }
        if (n in 1..8) n else 0
    } catch (e: Exception) {
        0
    }

    /** The festive line above the clock (and, during Hanukkah, a candle for each day). */
    fun greeting(now: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val m = c.get(Calendar.MONTH)
        val d = c.get(Calendar.DAY_OF_MONTH)
        val han = hanukkahDay(now)
        val xmas = when {
            m == Calendar.DECEMBER && d == 24 -> "🎄 Merry Christmas Eve"
            m == Calendar.DECEMBER && d == 25 -> "🎄 Merry Christmas 🎅"
            m == Calendar.DECEMBER && d == 31 -> "🎆 Happy New Year's Eve"
            m == Calendar.JANUARY && d == 1 -> "🎆 Happy New Year!"
            else -> null
        }
        val hanukkah = if (han > 0) "🕎 Happy Hanukkah · day $han\n" + "🕯️".repeat(han) else null
        return when {
            xmas != null && hanukkah != null -> "$xmas\n$hanukkah"
            xmas != null -> xmas
            hanukkah != null -> hanukkah
            else -> "🎄 Happy Holidays 🕎"
        }
    }
}

/**
 * Snow and a string of lights. Still while idle (the flakes simply move on each minute, which also helps against burn-in);
 * touch the screen and it drifts and the lights twinkle for as long as it is lit up.
 */
@Composable
fun HolidayLayer(nowMs: Long, animating: Boolean, tint: Color, modifier: Modifier = Modifier.fillMaxSize()) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(animating) {
        if (animating) {
            val start = androidx.compose.runtime.withFrameNanos { it }
            while (true) androidx.compose.runtime.withFrameNanos { t = (it - start) / 1e9f }
        }
    }
    val minute = (nowMs / 60_000L).toFloat()
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val dp = density
        // Snow
        for (i in 0 until 36) {
            val fx = (i * 0.6180339f) % 1f
            val fy = (i * 0.3819660f + 0.137f * i * i) % 1f
            val speed = 0.012f + (i % 5) * 0.006f
            val y = if (animating) (fy + t * speed) % 1f else (fy + minute * 0.05f * (0.6f + (i % 4) * 0.2f)) % 1f
            val sway = if (animating) sin(t * 0.8f + i) * 8f * dp else 0f
            drawCircle(tint.copy(alpha = 0.30f + (i % 3) * 0.08f), (1.4f + (i % 3) * 0.9f) * dp, Offset(fx * w + sway, y * h))
        }
        // A string of lights along the top, sagging between its hooks.
        val colours = listOf(Color(0xFFFF5252), Color(0xFF69F0AE), Color(0xFFFFD740), Color(0xFF40C4FF))
        val n = 14
        for (i in 0..n) {
            val x = w * i / n
            val seg = (i % 2 == 0)
            val sag = (if (seg) 0f else 9f) * dp
            val twinkle = if (animating) 0.55f + 0.45f * sin(t * 2.2f + i * 1.7f) else 0.8f
            drawCircle(colours[i % 4].copy(alpha = twinkle), 3.6f * dp, Offset(x, 14f * dp + sag))
        }
    }
}
