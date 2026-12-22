package io.github.nikor30.opencook.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The home screen dresses for the time of year: the colours of the room's light ([Theme.lit]), four
 * [motifs] beside the clock (from [PICTURES]) and what [falls] behind the glass. A feast comes before
 * the season, and the weather outside before both for what falls.
 */
class Look(
    val lamp: Long,
    val corner: Long,
    val herbs: Long,
    val motifs: List<String>,
    val falls: Falling? = null,
    val wall: List<Long>? = null, // its own wall instead of the hour's, see [Theme.lit]
    val icing: Boolean = false, // piped sugar around the screen
)

/** [count] [pictures] of about [size] dp fall [speed] px a second, swaying [sway] px and turning [spin]° a second. */
class Falling(val pictures: List<String>, val count: Int, val size: Int, val speed: Float, val sway: Float, val spin: Float, val alpha: Float = 1f)

val SNOW = Falling(listOf("flake"), 26, 10, 55f, 16f, 0f, 0.9f)
val RAIN = Falling(listOf("drop"), 16, 22, 560f, 0f, 0f, 0.55f)
private val LEAVES = Falling(listOf("leaf", "leaf-gold"), 7, 28, 60f, 36f, 40f)
private val PETALS = Falling(listOf("petal"), 9, 16, 45f, 30f, 50f)
private val CONFETTI = Falling(listOf("confetti-red", "confetti-blue", "confetti-gold", "confetti-green"), 22, 12, 90f, 20f, 160f)

private val COOKIES = Falling(listOf("zimtstern", "kipferl", "heart", "cane"), 6, 22, 32f, 24f, 25f)

/** Advent, the Christmas bakery: the room is gingerbread, with sugar piped around it. */
val BAKERY = Look(
    0xFFFFB347, 0xFFE8A23D, 0xFFC8323C, listOf("gingerbread", "heart", "house", "zimtstern"), COOKIES,
    wall = listOf(0xFF5A3219, 0xFF24120A, 0xFFEDCB98, 0xFFE0B57C), icing = true,
)
val CHRISTMAS = Look(0xFFFFC65C, 0xFFC8323C, 0xFF2F8D4F, listOf("fir", "star", "gift", "bauble"))
val NEW_YEAR = Look(0xFFFFD36B, 0xFF3D5FD9, 0xFF9A58D0, listOf("rocket", "star", "clover", "balloon"), CONFETTI)
val CARNIVAL = Look(0xFFFF7EB6, 0xFF3D8FD9, 0xFFF5C542, listOf("mask", "balloon", "krapfen", "star"), CONFETTI)
val EASTER = Look(0xFFFFE27A, 0xFFC9A3F2, 0xFF8FD08A, listOf("bunny", "egg", "tulip", "egg-blue"))
val HALLOWEEN = Look(0xFFFF8A1F, 0xFF7B3FC9, 0xFF6BBF3A, listOf("jack", "bat", "ghost", "bat"))
val SPRING = Look(0xFFFFE9A0, 0xFFF7B5C8, 0xFF8FD08A, listOf("tulip", "butterfly", "blossom", "clover"), PETALS)
val SUMMER = Look(0xFFFFD84A, 0xFF6FC3F7, 0xFF7BC96A, listOf("sun", "strawberry", "ice", "melon"))
val AUTUMN = Look(0xFFFFA63D, 0xFFB5352B, 0xFFD9792B, listOf("leaf", "mushroom", "apple", "pumpkin"), LEAVES)
val WINTER = Look(0xFFFFE2B8, 0xFF8CC4EC, 0xFF6FA8DC, listOf("snowman", "snowflake", "cocoa", "snowflake"))

/** What a day wears, and what it says instead of "Guten Tag" when it is the feast itself. */
class Occasion(val look: Look, val greeting: String? = null)

/** Easter Sunday (Gregorian computus, Meeus/Jones/Butcher). */
fun easter(year: Int): LocalDate {
    val a = year % 19
    val b = year / 100
    val c = year % 100
    val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
    val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
    val m = (a + 11 * h + 22 * l) / 451
    val n = h + l - 7 * m + 114
    return LocalDate.of(year, n / 31, n % 31 + 1)
}

fun occasion(day: LocalDate): Occasion {
    val md = day.monthValue * 100 + day.dayOfMonth
    val easter = ChronoUnit.DAYS.between(easter(day.year), day).toInt()
    val advent = LocalDate.of(day.year, 12, 25).with(TemporalAdjusters.previous(DayOfWeek.SUNDAY)).minusWeeks(3) // the first of four Sundays
    val season = when (day.monthValue) {
        in 3..5 -> SPRING
        in 6..8 -> SUMMER
        in 9..11 -> AUTUMN
        else -> WINTER
    }
    return when {
        md == 1231 -> Occasion(NEW_YEAR, "Guten Rutsch")
        md == 101 -> Occasion(NEW_YEAR, "Frohes neues Jahr")
        md in 1224..1226 -> Occasion(CHRISTMAS, "Frohe Weihnachten")
        md >= 1227 || md <= 106 -> Occasion(CHRISTMAS) // until Epiphany
        !day.isBefore(advent) -> Occasion(
            BAKERY,
            when {
                md == 1206 -> "Frohen Nikolaus"
                day.dayOfWeek == DayOfWeek.SUNDAY -> "Schönen ${ChronoUnit.WEEKS.between(advent, day) + 1}. Advent"
                else -> "In der Weihnachtsbäckerei"
            },
        )
        easter in -52..-47 -> Occasion(CARNIVAL) // Weiberfastnacht to Shrove Tuesday
        easter == -2 -> Occasion(season) // Good Friday is a quiet day
        easter in -7..1 -> Occasion(EASTER, "Frohe Ostern".takeIf { easter >= 0 })
        easter in 49..50 -> Occasion(season, "Frohe Pfingsten")
        md in 1024..1031 -> Occasion(HALLOWEEN, "Happy Halloween".takeIf { md == 1031 })
        md == 1111 -> Occasion(season, "Laterne, Laterne") // St. Martin
        else -> Occasion(season)
    }
}

/** Snow and rain fall on the screen as they do outside ([weather] is the weather tile's icon); in dry weather the look decides. */
fun falling(weather: String?, look: Look): Falling? = when (weather) {
    "snow" -> SNOW
    "rain", "storm" -> RAIN
    else -> look.falls
}

private fun part(x: Float) = x - x.toInt()

/**
 * What falls, behind the glass and only while the home screen is in view. Every piece keeps its own lane, pace and phase.
 * shortcut: 15 pictures a second like [Playing] (every picture redraws the whole screen on this chip);
 * go faster only if fast rain should look smooth.
 */
@Composable
fun Sky(panel: Panel) {
    val falls = panel.falls ?: return
    if (!LocalLive.current) return
    val t = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(66)
            t.floatValue += 0.066f
        }
    }
    val day = !C.dark
    Canvas(Modifier.fillMaxSize()) {
        val now = t.floatValue
        for (i in 0 until falls.count) {
            val name = falls.pictures[i % falls.pictures.size].let { if (it == "flake" && day) "flake-day" else it } // white snow is lost on a bright wall
            val px = (falls.size * (0.7f + 0.3f * (i % 3))).dp.toPx().roundToInt()
            val span = size.height + px
            val x = part(i * 0.618f) * size.width + falls.sway * sin(now * 0.9f + i * 1.7f) - px / 2
            val y = (part(i * 0.754f) * span + now * falls.speed * (0.75f + 0.5f * part(i * 0.29f))) % span - px
            rotate(if (falls.spin == 0f) 0f else now * falls.spin * (if (i % 2 == 0) 1 else -1) + i * 40f, Offset(x + px / 2, y + px / 2)) {
                drawImage(pictured(name, px), Offset(x, y), alpha = falls.alpha)
            }
        }
    }
}

/**
 * Sugar piped around the screen as on a gingerbread heart: a garland of bows with a pearl where two meet.
 * Painted once, as four narrow strips, so nothing but the edges is drawn again.
 */
@Composable
fun Icing(panel: Panel) {
    if (panel.occasion?.look?.icing != true) return
    Spacer(
        Modifier.fillMaxSize().drawWithCache {
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            val band = 20.dp.roundToPx()
            val inset = 7.dp.toPx()
            val bow = Path()
            val pearls = ArrayList<Offset>()
            // Along each side, bulging into the screen.
            fun side(from: Offset, to: Offset, inX: Float, inY: Float) {
                val n = ((to - from).getDistance() / 26.dp.toPx()).roundToInt().coerceAtLeast(1)
                val step = (to - from) / n.toFloat()
                bow.moveTo(from.x, from.y)
                for (i in 1..n) {
                    val mid = from + step * (i - 0.5f)
                    val end = from + step * i.toFloat()
                    bow.quadraticBezierTo(mid.x + inX * 14.dp.toPx(), mid.y + inY * 14.dp.toPx(), end.x, end.y)
                    pearls += end
                }
            }
            side(Offset(inset, inset), Offset(w - inset, inset), 0f, 1f)
            side(Offset(w - inset, inset), Offset(w - inset, h - inset), -1f, 0f)
            side(Offset(w - inset, h - inset), Offset(inset, h - inset), 0f, -1f)
            side(Offset(inset, h - inset), Offset(inset, inset), 1f, 0f)
            val strips = listOf(IntRect(0, 0, w, band), IntRect(0, h - band, w, h), IntRect(0, band, band, h - band), IntRect(w - band, band, w, h - band))
            val images = strips.map { r ->
                painted(r.width, r.height) {
                    translate(-r.left.toFloat(), -r.top.toFloat()) {
                        drawPath(bow, Color(0xF2FFF8EE), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        pearls.forEachIndexed { i, at -> drawCircle(if (i % 2 == 0) Color(0xFFD9483B) else Color(0xFFFFF8EE), 3.5.dp.toPx(), at) }
                    }
                }
            }
            onDrawBehind { strips.forEachIndexed { i, r -> drawImage(images[i], Offset(r.left.toFloat(), r.top.toFloat())) } }
        },
    )
}

/**
 * Two pictures on one side of the clock, a large one above and a small one below it towards the clock; an empty
 * place of the same size keeps the clock in the middle. [roomy]: the small clock leaves more room beside it.
 */
@Composable
fun Motifs(names: List<String>?, right: Boolean, roomy: Boolean) = Box(Modifier.size(if (roomy) 140.dp else 76.dp, if (roomy) 132.dp else 112.dp)) {
    if (names == null || names.size < 2) return@Box
    val big = if (roomy) 96.dp else 68.dp
    Picture(names[0], Modifier.align(if (right) Alignment.TopEnd else Alignment.TopStart).rotate(if (right) 9f else -9f), big)
    Picture(names[1], Modifier.align(if (right) Alignment.BottomStart else Alignment.BottomEnd).rotate(if (right) -12f else 12f), big * 0.56f)
}
