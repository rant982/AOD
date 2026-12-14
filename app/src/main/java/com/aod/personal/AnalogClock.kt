package com.aod.personal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.sin

/** The analog clock faces to choose from. */
val ANALOG_FACES = listOf("Classic", "Minimal", "Bars", "Roman", "Dots", "Plain")

/** An analog clock (hour and minute hands only, so it only changes once a minute). [face] indexes [ANALOG_FACES]. */
@Composable
fun AnalogClock(nowMs: Long, face: Int, hourC: Color, minC: Color, markC: Color, size: Dp, tz: java.util.TimeZone = java.util.TimeZone.getDefault(), modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val c = center
        val r = this.size.minDimension / 2f
        val cal = Calendar.getInstance(tz).apply { timeInMillis = nowMs }
        val min = cal.get(Calendar.MINUTE) + cal.get(Calendar.SECOND) / 60f
        val hr = (cal.get(Calendar.HOUR) % 12) + min / 60f
        fun pt(deg: Float, rad: Float): Offset {
            val a = Math.toRadians(deg.toDouble())
            return Offset(c.x + rad * sin(a).toFloat(), c.y - rad * cos(a).toFloat())
        }
        fun tick(deg: Float, from: Float, to: Float, w: Float, col: Color = markC) =
            drawLine(col, pt(deg, r * from), pt(deg, r * to), strokeWidth = r * w, cap = StrokeCap.Round)

        // The rim.
        if (face != 4) drawCircle(markC.copy(alpha = 0.45f), r * 0.98f, c, style = Stroke(r * 0.012f))

        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = markC.toArgb()
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = r * (if (face == 3) 0.17f else 0.2f)
            typeface = if (face == 3) android.graphics.Typeface.SERIF else android.graphics.Typeface.DEFAULT
        }
        fun label(text: String, deg: Float) {
            val p = pt(deg, r * 0.8f)
            drawContext.canvas.nativeCanvas.drawText(text, p.x, p.y + paint.textSize * 0.35f, paint)
        }
        val roman = listOf("XII", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X", "XI")
        when (face) {
            0 -> { // Classic: all the numbers, with a minute track
                for (i in 0 until 60) if (i % 5 != 0) tick(i * 6f, 0.94f, 0.97f, 0.008f, markC.copy(alpha = 0.5f))
                for (i in 0 until 12) label(if (i == 0) "12" else "$i", i * 30f)
            }
            1 -> for (i in 0 until 12) tick(i * 30f, 0.84f, 0.94f, if (i % 3 == 0) 0.03f else 0.016f) // Minimal: hour ticks
            2 -> for (i in 0 until 12) { // Bars: thick bars at 12, 3, 6 and 9
                if (i % 3 == 0) tick(i * 30f, 0.74f, 0.94f, 0.06f) else tick(i * 30f, 0.86f, 0.94f, 0.015f)
            }
            3 -> for (i in 0 until 12) label(roman[i], i * 30f) // Roman numerals
            4 -> for (i in 0 until 12) drawCircle(markC, r * (if (i % 3 == 0) 0.05f else 0.027f), pt(i * 30f, r * 0.9f)) // Dots
            else -> Unit // Plain
        }
        val numbered = face == 0 || face == 3
        val hourLen = if (numbered) 0.45f else 0.5f
        val minLen = if (numbered) 0.68f else 0.78f
        drawLine(hourC, c, pt(hr / 12f * 360f, r * hourLen), strokeWidth = r * 0.07f, cap = StrokeCap.Round)
        drawLine(minC, c, pt(min / 60f * 360f, r * minLen), strokeWidth = r * 0.045f, cap = StrokeCap.Round)
        drawCircle(hourC, r * 0.05f, c)
    }
}
