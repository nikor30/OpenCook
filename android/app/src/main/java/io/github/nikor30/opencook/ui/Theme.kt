package io.github.nikor30.opencook.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/**
 * The colours of one time of day. The screen follows the light outside: bright glass on a pale
 * wall while the sun is up, the lamp-lit kitchen in the evening, and little light at night.
 */
class Theme(private val c: List<Color>) {
    val top get() = c[0] // the wall behind everything, from top …
    val bottom get() = c[1] // … to bottom
    val glows get() = c.subList(2, 6) // lamp, far corner, stove side, herbs
    val text get() = c[6]
    val raised get() = c[7] // glass you can press
    val low get() = c[8] // glass that only shows something
    val high get() = c[9] // what is selected
    val light get() = c[10] // a lamp that is on
    val veil get() = c[11] // what a sheet lays over the room
    val solid get() = c[12] // a notice that must be readable on anything
    val sheen get() = c[13] // light on the upper edge of glass
    val rim get() = c[14] // the line around it
    val accent get() = c[15] // amber: heat, and the way to the stove
    val hot get() = c[16]
    val speed get() = c[17]
    val ok get() = c[18] // fresh green: go
    val danger get() = c[19] // tomato: stop

    /** The same hour in the colours of a feast or a season: each light keeps its strength, the stove's stays the stove's. */
    fun lit(lamp: Color, corner: Color, herbs: Color, wall: List<Color>? = null) = Theme(c.toMutableList().also {
        if (wall != null) {
            // Its own wall: top and bottom for a dark room, then for a bright one; in between as dark as the hour's.
            val dark = (1f - c[0].luminance() / 0.75f).coerceIn(0f, 1f)
            it[0] = lerp(wall[2], wall[0], dark)
            it[1] = lerp(wall[3], wall[1], dark)
        }
        it[2] = lamp.copy(alpha = c[2].alpha)
        it[3] = corner.copy(alpha = c[3].alpha)
        it[5] = herbs.copy(alpha = c[5].alpha)
    })

    /** Walls and glass blend; text and signal colours switch sides in the middle, so they never go grey. */
    fun mix(other: Theme, t: Float) = Theme(c.indices.map { if (it in SNAP) (if (t < 0.5f) c[it] else other.c[it]) else lerp(c[it], other.c[it], t) })

    private companion object {
        val SNAP = setOf(6, 10, 12, 15, 16, 17, 18, 19)
    }
}

private fun theme(vararg argb: Long) = Theme(argb.map { Color(it) })

val DUSK = theme(
    0xFF3B1E15, 0xFF170C09, 0x66FF9F2E, 0x577A2F5A, 0x4DE8472B, 0x425E8C4A,
    0xFFFFF8EE, 0x29FFFFFF, 0x1AFFFFFF, 0x4DFFFFFF, 0xF0FFF1DC, 0x70170C09, 0xFF4A2A1E, 0x24FFFFFF, 0x8CFFFFFF,
    0xFFFFAA3C, 0xFFFF6F4A, 0xFF86DCF7, 0xFF7BD67F, 0xFFFF5F4A,
)
val NIGHT = theme(
    0xFF15111D, 0xFF07060A, 0x38C8742A, 0x662E2A5C, 0x2E6B2A22, 0x401F3A36,
    0xFFF0E8DC, 0x20FFFFFF, 0x14FFFFFF, 0x40FFFFFF, 0xD0E8D8B8, 0x8007060A, 0xFF241C22, 0x14FFFFFF, 0x66FFFFFF,
    0xFFE8973A, 0xFFF0623F, 0xFF78C6E0, 0xFF6CC474, 0xFFF0553F,
)
val LOW_SUN = theme( // the hour after sunrise and before sunset
    0xFFF7D6B2, 0xFFEFE2D0, 0xB3FFB870, 0xCCBFE0F2, 0x80FFCF9C, 0x99CDE5B8,
    0xFF22170F, 0xBFFFFFFF, 0x8CFFFFFF, 0xF2FFFFFF, 0xFFFFE2A8, 0xB3FFF7EC, 0xFFFFFBF5, 0x66FFFFFF, 0x33000000,
    0xFFE07B0C, 0xFFD9441E, 0xFF137BA3, 0xFF2E9A48, 0xFFD13A24,
)
val DAY = theme(
    0xFFEAE3D6, 0xFFDCD3C3, 0x8CFFE2A0, 0xB3CFE8F5, 0x59FFD0B0, 0x8CD3E8C0,
    0xFF17120E, 0xCCFFFFFF, 0x99FFFFFF, 0xF7FFFFFF, 0xFFFFDF99, 0xBFFAF6EE, 0xFFFFFFFF, 0x73FFFFFF, 0x33000000,
    0xFFE07B0C, 0xFFD9441E, 0xFF137BA3, 0xFF2E9A48, 0xFFD13A24,
)

/** The kitchen scale at any hour: matt anthracite like the appliances around it, [Theme.top] its tile and [Theme.bottom] its page. */
val SLATE = theme(
    0xFF565A5E, 0xFF3A3D41, 0x00000000, 0x00000000, 0x00000000, 0x00000000,
    0xFFF7F7F6, 0x24FFFFFF, 0x14FFFFFF, 0x42FFFFFF, 0xFFF7F7F6, 0x00000000, 0xFF3A3D41, 0x1FFFFFFF, 0x59FFFFFF,
    0xFFFFAA3C, 0xFFFF6F4A, 0xFF86DCF7, 0xFF7BD67F, 0xFFFF6B57,
)

/**
 * Sunrise and sunset as hours of the local day.
 * shortcut: the middle of Germany stands in for where the cooker is (about ±20 minutes within the
 * country); take the place from Home Assistant when the screen is used elsewhere.
 */
fun sun(dayOfYear: Int, utcOffsetHours: Float, latitude: Double = 51.0, longitude: Double = 10.0): Pair<Float, Float> {
    fun rad(deg: Double) = deg * PI / 180
    val declination = rad(-23.44) * cos(rad(360.0 / 365 * (dayOfYear + 10)))
    val b = rad(360.0 / 365 * (dayOfYear - 81))
    val equation = 9.87 * sin(2 * b) - 7.53 * cos(b) - 1.5 * sin(b) // minutes the sun runs ahead of the clock
    val half = acos(((sin(rad(-0.83)) - sin(rad(latitude)) * sin(declination)) / (cos(rad(latitude)) * cos(declination))).coerceIn(-1.0, 1.0)) * 12 / PI
    val noon = 12 - longitude / 15 - equation / 60 + utcOffsetHours
    return (noon - half).toFloat() to (noon + half).toFloat()
}

/** The theme for an hour of the day (0–24), fading from one to the next around sunrise and sunset. */
fun themeAt(hour: Float, rise: Float, set: Float): Theme {
    val keys = ArrayList<Pair<Float, Theme>>()
    if (rise - 0.5f > 6f) {
        // A dark winter morning: the lamps are on long before the sun is up.
        keys += 5.25f to NIGHT
        keys += 6f to DUSK
        keys += rise - 0.5f to DUSK
    } else {
        keys += rise - 0.5f to NIGHT
    }
    keys += rise + 0.25f to LOW_SUN
    keys += rise + 1.25f to LOW_SUN
    keys += rise + 2.25f to DAY
    keys += set - 2f to DAY
    keys += set - 1f to LOW_SUN
    keys += set - 0.25f to LOW_SUN
    keys += set + 0.5f to DUSK
    keys += maxOf(22f, set + 1f) to DUSK
    keys += maxOf(23f, set + 2f) to NIGHT
    val next = keys.indexOfFirst { it.first > hour }
    if (next <= 0) return NIGHT
    val (from, a) = keys[next - 1]
    val (to, b) = keys[next]
    return if (a === b) a else a.mix(b, (hour - from) / (to - from))
}

/**
 * How bright the screen should be for the light in the room, as on the household's tablets: 60, 75, 90
 * and 100 % from 30, 150, 400 and 1000 lx. Going down waits for 30 % less light, so a passing cloud
 * does not make it flicker. [now] is the current level.
 */
fun lightFor(lux: Float, now: Float): Float {
    val steps = listOf(30f to 0.6f, 150f to 0.75f, 400f to 0.9f, 1000f to 1f)
    val up = steps.lastOrNull { lux >= it.first }?.second ?: 0f
    val down = steps.lastOrNull { lux >= it.first * 0.7f }?.second ?: 0f
    return when {
        up > now -> up
        down < now -> down
        else -> now
    }
}
