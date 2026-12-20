package io.github.nikor30.opencook.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.nikor30.opencook.Weighing
import io.github.nikor30.opencook.Weighing.Mode
import java.util.Locale
import kotlin.math.abs

// The kitchen scale on the worktop (Hoto.kt). Anthracite at any hour, like the appliances around it.

private val S = SLATE
private val DIM = S.text.copy(alpha = 0.82f)
private val FAINT = S.text.copy(alpha = 0.68f)

@Composable
fun HotoTile(panel: Panel, modifier: Modifier) {
    val scale = panel.hoto
    val live = LocalLive.current
    Target("tile:hoto", { panel.open("hoto") }, modifier, color = S.top, own = S) {
        Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.SpaceBetween) {
            Icon("scale", color = if (scale.linked) S.accent else DIM, size = 28.dp)
            Column {
                val now = scale.weighing.shown.takeIf { live }
                val value = (now ?: scale.weighing.last)?.let { Weighing.text(it, scale.unit) }
                Label(if (scale.linked) "Küchenwaage" else if (value != null) "Zuletzt gewogen" else "Küchenwaage", 14, color = DIM)
                Label(value?.let { "${it.first} ${it.second}" } ?: "Aus", 24, color = if (scale.linked) S.text else DIM, weight = FontWeight.Medium)
            }
        }
    }
}

@Composable
fun ColumnScope.HotoSheet(panel: Panel, grab: Modifier) {
    val scale = panel.hoto
    val w = scale.weighing
    Box(grab.fillMaxWidth().height(92.dp)) {
        Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(44.dp, 4.dp).background(FAINT, CircleShape))
        Label("Küchenwaage", 32, Modifier.align(Alignment.CenterStart), S.text, FontWeight.Medium)
        Target("close-tool", { panel.open(null) }, Modifier.align(Alignment.CenterEnd).size(52.dp), color = S.raised, shape = CircleShape, own = S) { Icon("down", color = DIM) }
    }
    Row(Modifier.fillMaxWidth().glass(S.low, CircleShape, S).padding(4.dp)) {
        listOf(Mode.WEIGH to "Wiegen", Mode.COFFEE to "Kaffee", Mode.COUNT to "Stückzahl").forEach { (mode, name) ->
            val on = w.mode == mode
            Target("hoto-tab-$name", { w.mode = mode }, Modifier.weight(1f).height(48.dp), color = if (on) S.high else Color.Transparent, shape = CircleShape, own = S) {
                Label(name, 16, color = if (on) S.text else DIM, weight = FontWeight.Medium)
            }
        }
    }
    Plate(panel)
    Hint(panel)
    when (w.mode) {
        Mode.WEIGH -> Adding(panel)
        Mode.COFFEE -> Coffee(panel)
        Mode.COUNT -> Counting(panel)
    }
}

/** The scale's plate, seen from above, with the goal as a ring around it. */
@Composable
private fun Plate(panel: Panel) {
    val scale = panel.hoto
    val w = scale.weighing
    val shown = w.shown
    val goal = when (w.mode) {
        Mode.WEIGH -> w.target * 10
        Mode.COFFEE -> w.water
        Mode.COUNT -> 0
    }
    val fit = if (goal > 0 && shown != null) w.fits(shown, goal) else -1
    val color = if (goal == 0) S.text else when (fit) { 0 -> S.ok; 1 -> S.danger; else -> S.accent }
    val part by animateFloatAsState(((shown ?: 0) / (if (goal > 0) goal else 30_000).toFloat()).coerceIn(0f, 1f), springOf(1f, 0.3f), label = "weight")
    Box(Modifier.padding(top = 16.dp).fillMaxWidth().height(400.dp), Alignment.Center) {
        Canvas(Modifier.size(400.dp)) {
            val line = 10.dp.toPx()
            val at = Offset(line / 2, line / 2)
            val box = Size(size.width - line, size.height - line)
            drawArc(S.text.copy(alpha = 0.1f), 0f, 360f, false, at, box, style = Stroke(line))
            if (part > 0.001f) drawArc(color, -90f, 360f * part, false, at, box, style = Stroke(line, cap = StrokeCap.Round))
        }
        Box(Modifier.size(356.dp).glass(S.low, CircleShape, S))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val count = if (w.mode == Mode.COUNT) w.pieces else null
            val value = (shown ?: w.last.takeIf { !scale.linked })?.let { Weighing.text(it, scale.unit) }
            val above = when {
                !scale.linked -> if (panel.hoto.problem != null) "Nicht angemeldet" else if (value != null) "Zuletzt gewogen" else "Waage aus"
                shown == null -> "Verbindet …"
                fit == 1 -> "${Weighing.text(shown - goal, scale.unit).first} zu viel"
                fit == 0 -> "Passt"
                goal > 0 -> "noch ${Weighing.text(goal - shown, scale.unit).first}"
                else -> if (w.stable) "Gewogen" else "Misst …"
            }
            Label(above, 20, color = if (fit >= 0) color else DIM, weight = FontWeight.Medium)
            val digits = count?.toString() ?: value?.first ?: "–"
            Label(digits, if (digits.length < 6) 120 else if (digits.length < 8) 88 else 72, color = if (scale.linked) S.text else DIM, weight = FontWeight.Light)
            val unit = value?.second.orEmpty()
            Label(if (count != null) "Stück  ·  ${value?.first} $unit" else if (goal > 0) "$unit  von ${Weighing.text(goal, scale.unit).first}" else unit, 20, color = DIM)
        }
    }
}

/** One line for what matters now: going on after a nap, or what is wrong. */
@Composable
private fun Hint(panel: Panel) {
    val scale = panel.hoto
    Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(60.dp), Alignment.Center) {
        val old = if (scale.linked) scale.weighing.resumable(panel.now) else null
        if (old != null) {
            val (value, unit) = Weighing.text(old, scale.unit)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Target("hoto-resume", scale.weighing::resume, Modifier.height(56.dp), color = S.accent, shape = CircleShape, own = S) {
                    Label("Gefäß steht noch da: weiter bei $value $unit", 18, Modifier.padding(horizontal = 24.dp), C.ink, FontWeight.SemiBold)
                }
                Target("hoto-fresh", scale.weighing::drop, Modifier.size(56.dp), color = S.raised, shape = CircleShape, own = S) { Icon("x", color = DIM) }
            }
        } else {
            val text = when {
                !scale.linked -> scale.problem ?: "Am Drehknopf der Waage drücken – sie verbindet sich von selbst"
                scale.weighing.mode == Mode.COFFEE && scale.weighing.dose == 0 -> "Kaffeepulver wiegen und übernehmen"
                scale.weighing.mode == Mode.COFFEE && scale.weighing.brewStart == null -> "Kanne und Filter aufstellen, auf 0 – die Zeit läuft mit dem ersten Wasser"
                scale.weighing.mode == Mode.COUNT && scale.weighing.piece == null -> "Ein paar gleiche Stücke auflegen und sagen, wie viele es sind"
                else -> ""
            }
            Label(text, 16, color = FAINT, lines = 2, align = TextAlign.Center)
        }
    }
}

@Composable
private fun Zero(panel: Panel, modifier: Modifier) {
    Target("hoto-zero", { panel.hoto.weighing.zero(panel.now) }, modifier, panel.hoto.linked, S.raised, CircleShape, own = S) {
        Label("Auf 0", 22, color = S.text, weight = FontWeight.SemiBold)
    }
}

/** A value between minus and plus; the knob turns it while it stands on [id]. */
@Composable
private fun Stepper(panel: Panel, id: String, name: String, value: String, modifier: Modifier = Modifier, step: (Int) -> Unit) {
    val on = panel.ring && panel.focus == id
    Row(
        modifier.fillMaxWidth().height(72.dp).then(spot(id)).glass(if (on) S.high else S.low, CircleShape, S).padding(horizontal = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Target("$id-less", { step(-1) }, Modifier.size(56.dp), color = S.raised, shape = CircleShape, knob = false, own = S) { Icon("minus", color = S.text) }
        Label(name, 18, Modifier.weight(1f), DIM)
        Label(value, 24, color = S.text, weight = FontWeight.Medium)
        Target("$id-more", { step(1) }, Modifier.size(56.dp), color = S.raised, shape = CircleShape, knob = false, own = S) { Icon("plus", color = S.text) }
    }
}

private val BOTTOM = Modifier.padding(top = 12.dp, bottom = 28.dp).fillMaxWidth().height(88.dp)

@Composable
private fun ColumnScope.Adding(panel: Panel) {
    val scale = panel.hoto
    val w = scale.weighing
    Stepper(panel, "hoto-target", "Zielgewicht", if (w.target == 0) "ohne" else "${number(w.target)} g") { w.targetStep(it) }
    Column(Modifier.padding(top = 12.dp).weight(1f).fillMaxWidth().glass(S.low, RoundedCornerShape(28.dp), S).padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Label("Summe", 18, color = DIM)
            val (value, unit) = Weighing.text(w.sum, scale.unit)
            Label("$value $unit", 32, Modifier.weight(1f), S.text, FontWeight.Medium)
            if (w.items.isNotEmpty() || w.cleared.isNotEmpty()) {
                Target("hoto-clear", w::clear, Modifier.height(48.dp), color = S.raised, shape = CircleShape, own = S) {
                    Label(if (w.items.isEmpty()) "Zurückholen" else "Leeren", 16, Modifier.padding(horizontal = 20.dp), DIM, FontWeight.Medium)
                }
            }
        }
        if (w.items.isEmpty()) {
            Label("„Dazu“ merkt sich das Gewicht und stellt auf 0 für das nächste. „Abziehen“ nimmt es von der Summe weg.", 16, Modifier.padding(top = 4.dp), FAINT, lines = 3)
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                for (i in w.items.indices.reversed()) { // the newest is the one that may be wrong
                    Row(Modifier.fillMaxWidth().height(52.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        Label("${i + 1}.", 16, color = FAINT)
                        val (value, unit) = Weighing.text(abs(w.items[i]), scale.unit)
                        val less = w.items[i] < 0
                        Label("${if (less) "−" else "+"} $value $unit", 20, Modifier.weight(1f), if (less) S.accent else S.text)
                        Target("hoto-drop$i", { w.remove(i) }, Modifier.size(48.dp), color = Color.Transparent, shape = CircleShape, own = S) { Icon("x", color = FAINT, size = 20.dp) }
                    }
                }
            }
        }
    }
    Row(BOTTOM, Arrangement.spacedBy(12.dp)) {
        val some = abs(w.shown ?: 0) >= 5
        val third = Modifier.weight(1f).fillMaxHeight()
        Target("hoto-less", { w.add(-1, panel.now) }, third, some, S.raised, CircleShape, own = S) { Label("Abziehen", 22, color = S.text, weight = FontWeight.SemiBold) }
        Zero(panel, third)
        Target("hoto-add", { w.add(1, panel.now) }, third, some, S.accent, CircleShape, own = S) { Label("Dazu", 22, color = C.ink, weight = FontWeight.SemiBold) }
    }
}

@Composable
private fun ColumnScope.Coffee(panel: Panel) {
    val w = panel.hoto.weighing
    Stepper(panel, "hoto-ratio", "Wasser je Gramm Kaffee", "1 : ${w.ratio}") { w.ratioStep(it) }
    Row(Modifier.padding(top = 12.dp).fillMaxWidth().weight(1f), Arrangement.spacedBy(12.dp)) {
        val start = w.brewStart
        val seconds = if (start == null) 0 else (((w.brewEnd ?: panel.now) - start) / 1000).toInt().coerceAtLeast(0)
        Fact("Kaffee", if (w.dose == 0) "–" else Weighing.text(w.dose, 0).first + " g")
        Fact("Zeit", clock(seconds))
        Fact("Zufluss", "%.1f g/s".format(Locale.GERMANY, w.flow))
    }
    Row(BOTTOM, Arrangement.spacedBy(12.dp)) {
        val half = Modifier.weight(1f).fillMaxHeight()
        Zero(panel, half)
        if (w.dose == 0) {
            Target("hoto-dose", { w.takeDose(panel.now) }, half, (w.shown ?: 0) >= 10, S.accent, CircleShape, own = S) { Label("Kaffee übernehmen", 22, color = C.ink, weight = FontWeight.SemiBold) }
        } else {
            Target("hoto-again", w::newCoffee, half, color = S.raised, shape = CircleShape, own = S) { Label("Neuer Kaffee", 22, color = S.text, weight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun RowScope.Fact(name: String, value: String) {
    Column(Modifier.weight(1f).height(120.dp).glass(S.low, RoundedCornerShape(28.dp), S).padding(20.dp), Arrangement.SpaceBetween) {
        Label(name, 16, color = DIM)
        Label(value, 32, color = S.text, weight = FontWeight.Medium)
    }
}

@Composable
private fun ColumnScope.Counting(panel: Panel) {
    val w = panel.hoto.weighing
    Column(Modifier.weight(1f).fillMaxWidth()) {
        val one = w.piece
        if (one == null) {
            Label("So viele liegen gerade darauf", 18, Modifier.padding(bottom = 12.dp), DIM)
            Row(Modifier.fillMaxWidth().height(88.dp), Arrangement.spacedBy(12.dp)) {
                listOf(1, 2, 5, 10, 20).forEach { n ->
                    Target("hoto-pieces$n", { w.learn(n) }, Modifier.weight(1f).fillMaxHeight(), (w.shown ?: 0) >= 10, S.raised, own = S) { Label("$n", 28, color = S.text, weight = FontWeight.Medium) }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) { Fact("Ein Stück wiegt", "%.1f g".format(Locale.GERMANY, one / 10)) }
        }
    }
    Row(BOTTOM, Arrangement.spacedBy(12.dp)) {
        val half = Modifier.weight(1f).fillMaxHeight()
        Zero(panel, half)
        Target("hoto-recount", { w.learn(null) }, half, w.piece != null, S.raised, CircleShape, own = S) { Label("Andere Stücke", 22, color = S.text, weight = FontWeight.SemiBold) }
    }
}
