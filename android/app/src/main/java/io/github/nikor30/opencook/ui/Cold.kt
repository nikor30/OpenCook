package io.github.nikor30.opencook.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.nikor30.opencook.Coils
import io.github.nikor30.opencook.Fridge
import io.github.nikor30.opencook.span
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// The fridge's page.

/** "5°" or "−18°", with a real minus sign. */
fun frost(degrees: Int?) = if (degrees == null) "–" else "$degrees°".replace('-', '−')

/** "2027-06-20" as "20.6.2027". */
fun dayText(iso: String) = iso.split('-').reversed().joinToString(".") { it.trimStart('0') }

/** The one thing about the fridge that wants a look, or null: an open door, coils that are due, express cooling at work. */
fun fridgeNews(panel: Panel, fridge: Fridge): String? = when {
    fridge.doorOpen -> {
        val minutes = fridge.openSince?.let { ((panel.now - it) / 60_000).toInt() } ?: 0
        if (minutes > 0) "Offen seit $minutes min" else "Tür offen"
    }
    (fridge.coils?.dueIn ?: 1) <= 0 -> "Kühlrippen reinigen"
    fridge.switches["express_freeze"] == true -> "Gefriert express"
    fridge.switches["express_cool"] == true -> "Kühlt express"
    else -> null
}

private val AIR = listOf("Auto" to "Automatisch", "Power" to "Stark", "Off" to "Aus")
private const val ANSWER_MS = 15_000L // it usually answers within three seconds

/**
 * The fridge as it stands in the kitchen: freezer left, fridge right, each with its thermometer
 * beside its door. Below that what it can do, when its coils want cleaning, and whether it is well.
 */
@Composable
fun ColumnScope.FridgeSheet(panel: Panel, grab: Modifier) {
    val fridge = panel.home?.fridge
    Header("Kühlschrank", "close-tool", grab) { panel.open(null) }
    if (fridge == null) {
        Label("Er meldet sich nicht. Hat er Strom und WLAN?", 24, Modifier.weight(1f).fillMaxWidth().padding(top = 48.dp), C.dim, lines = 2, align = TextAlign.Center)
        return
    }
    // The check-up: ask, wait for the answer, then show what was found one by one.
    var asking by remember { mutableStateOf(false) }
    var silent by remember { mutableStateOf(false) }
    var before by remember { mutableStateOf<String?>(null) }
    var shown by remember { mutableIntStateOf(Int.MAX_VALUE) }
    val scroll = rememberScrollState()
    LaunchedEffect(asking) {
        if (!asking) return@LaunchedEffect
        scroll.animateScrollTo(scroll.maxValue, springOf(1f, 0.5f))
        delay(ANSWER_MS)
        silent = true
        asking = false
    }
    LaunchedEffect(fridge.checked) {
        if (!asking || fridge.checked == before) return@LaunchedEffect
        asking = false
        silent = false
        shown = 0
        repeat(fridge.checks.size) {
            delay(140)
            shown++
        }
        shown = Int.MAX_VALUE
    }

    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(328.dp).glass(C.low, RoundedCornerShape(28.dp)).padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Compartment(panel, "freezer", "Gefrieren", fridge.freezer, fridge.freezerRange, fridge.freezerRange.first..-18, "freezer" in fridge.doors, true)
            own("fridge")?.let { Image(it, "Kühlschrank", Modifier.fillMaxHeight().width(154.dp), contentScale = ContentScale.Fit) }
            Compartment(panel, "fridge", "Kühlen", fridge.fridge, fridge.fridgeRange, 2..5, "fridge" in fridge.doors, false)
        }
        if (fridge.locked) Label("Tastensperre an: aufheben geht nur am Kühlschrank.", 16, color = C.dim)

        val names = listOf(
            Triple("express_freeze", "flake", "Express gefrieren"), Triple("express_cool", "bolt", "Express kühlen"), Triple("learner", "leaf", "Smart Learner"),
        ).filter { it.first in fridge.switches }
        Grid(names.size, height = 92) { i, cell ->
            val (id, icon, name) = names[i]
            val on = panel.chilled(id, "${fridge.switches[id]}") == "true"
            FactCell("fridge-$id", Fact(icon, name, if (on) "An" else "Aus", on = on) { panel.chill("switch", id) }, 24, cell, C.frost)
        }
        val air = panel.chilled("air", fridge.air)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
            Label("Frischluftfilter", 16, color = C.dim)
            if (air == null) Label("stellt gerade der Smart Learner", 14, color = C.faint)
        }
        val modes = AIR.filter { it.first in fridge.airModes }
        Grid(modes.size, height = 60) { i, cell ->
            val (id, name) = modes[i]
            Choice("fridge-air$i", name, id == air, cell, tint = C.frost) { panel.chill("air", id) }
        }

        fridge.coils?.let { CoilCard(panel, it) }

        fridge.stats?.let { stats ->
            Label("Nutzung", 16, Modifier.padding(top = 8.dp), C.dim)
            val used = listOf(
                Fact("bolt", "Strom heute", energy(stats.todayWh)),
                Fact("bolt", "Ø am Tag", stats.dayWh?.let(::energy) ?: "–"),
                Fact("door", "Geöffnet heute", "${stats.todayOpenings}-mal"),
                Fact("timer", "Offen heute", if (stats.todayOpenS < 60) "${stats.todayOpenS} s" else span(stats.todayOpenS / 60)),
            )
            Grid(used.size, per = 4, height = 88) { i, cell -> FactCell("fridge-used$i", used[i], 20, cell) }
        }

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
            Label("Diagnose", 16, color = C.dim)
            Label("Fehlercodes zeigt er selbst am Display", 14, color = C.faint)
        }
        Grid(fridge.checks.size, height = 76) { i, cell ->
            val check = fridge.checks[i]
            val there by animateFloatAsState(if (asking) 0.35f else if (i < shown) 1f else 0f, springOf(1f, 0.35f), label = "check")
            val color = when (check.level) { "ok" -> C.ok; "bad" -> C.danger; else -> C.accent }
            Row(
                cell.graphicsLayer {
                    alpha = there
                    translationY = (1f - there) * 12.dp.toPx()
                }.glass(C.low, RoundedCornerShape(20.dp)).padding(horizontal = 14.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Icon(if (check.level == "ok") "check" else "alert", color = color)
                Column {
                    Label(check.name, 14, color = C.dim)
                    Label(check.text, 16, weight = FontWeight.Medium, lines = 2)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
    Target(
        "fridge-check", { before = fridge.checked; silent = false; asking = true; panel.chill("diagnose") },
        Modifier.padding(top = 12.dp, bottom = 28.dp).fillMaxWidth().height(88.dp), !asking, C.frost, CircleShape,
    ) {
        val text = if (asking) "Fragt den Kühlschrank …" else if (silent) "Keine Antwort – noch einmal" else "Diagnose starten"
        Label(text, 24, color = C.ink, weight = FontWeight.Medium)
    }
}

private fun energy(wh: Int) = if (wh < 1000) "$wh Wh" else "%.1f kWh".format(java.util.Locale.GERMANY, wh / 1000f)

/** One side of the fridge: what is set there and the thermometer that sets it, next to its door. */
@Composable
private fun RowScope.Compartment(panel: Panel, part: String, name: String, real: Int?, range: IntRange, good: IntRange, open: Boolean, left: Boolean) {
    val set = panel.chilled(part, real?.toString())?.toIntOrNull() ?: range.last
    var seen by remember { mutableIntStateOf(set) } // under the finger, before it is asked for
    LaunchedEffect(set) { seen = set }
    val fine = seen in good
    val text = @Composable {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Label(name, 18, color = C.dim, weight = FontWeight.Medium)
            Label(frost(seen), 56, weight = FontWeight.Medium)
            val (hint, color) = when {
                open -> "Tür offen" to C.danger
                fine -> "eingestellt" to C.faint
                part == "fridge" -> "besser 2 bis 5°" to C.accent
                else -> "besser −18°" to C.accent
            }
            Label(hint, 16, color = color)
        }
    }
    if (left) text()
    Column(Modifier.width(64.dp).fillMaxHeight(), Arrangement.spacedBy(8.dp)) {
        Target("$part-plus", { panel.chill(part, "${(set + 1).coerceIn(range)}") }, Modifier.size(64.dp), set < range.last, shape = CircleShape, knob = false) { Icon("plus") }
        Thermometer("$part-set", range, set, if (fine) C.frost else C.accent, Modifier.weight(1f).fillMaxWidth(), { seen = it }) { panel.chill(part, "$it") }
        Target("$part-minus", { panel.chill(part, "${(set - 1).coerceIn(range)}") }, Modifier.size(64.dp), set > range.first, shape = CircleShape, knob = false) { Icon("minus") }
    }
    if (!left) text()
}

/** Pulled up it gets warmer. The column stays under the finger, gives way past its ends and settles on a whole degree. */
@Composable
private fun Thermometer(id: String, range: IntRange, set: Int, color: Color, modifier: Modifier, onMove: (Int) -> Unit, onSet: (Int) -> Unit) {
    val panel = LocalPanel.current
    val scope = rememberCoroutineScope()
    val at = remember { Animatable(set.toFloat()) }
    var held by remember { mutableStateOf(false) }
    var raw by remember { mutableFloatStateOf(0f) }
    var high by remember { mutableFloatStateOf(1f) }
    val steps = range.last - range.first + 1
    LaunchedEffect(set) { if (!held) at.animateTo(set.toFloat(), springOf(1f, 0.35f)) }
    val drag = rememberDraggableState { delta ->
        raw -= delta / high * steps
        val inside = raw.coerceIn(range.first.toFloat(), range.last.toFloat())
        val to = inside + rubberband(raw - inside, steps.toFloat(), 0.3f)
        onMove(inside.roundToInt())
        scope.launch { at.snapTo(to) }
    }
    val lifted = panel.ring && panel.focus == id
    val shape = RoundedCornerShape(22.dp)
    val mark = C.text.copy(alpha = 0.28f)
    Box(
        modifier.then(spot(id)).glass(if (lifted) C.high else C.raised, shape).clip(shape).onSizeChanged { high = it.height.toFloat() }.draggable(
            drag, Orientation.Vertical,
            onDragStarted = { raw = at.value; held = true },
            onDragStopped = { velocity ->
                val speed = -velocity / high * steps
                val rest = (raw + project(speed, 0.99f)).roundToInt().coerceIn(range) // where the flick was heading
                held = false
                onMove(rest)
                if (rest != set) onSet(rest)
                at.animateTo(rest.toFloat(), springOf(0.8f, 0.35f), speed)
            },
        ),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val step = size.height / steps
            val top = size.height - (at.value - range.first + 1) * step
            drawRect(color, Offset(0f, top), Size(size.width, (size.height - top).coerceAtLeast(0f)))
            for (i in 1 until steps) drawRect(mark, Offset(size.width - 14.dp.toPx(), i * step), Size(14.dp.toPx(), 1.dp.toPx()))
            drawRoundRect(Color.White, Offset(size.width / 2 - 12.dp.toPx(), top + 6.dp.toPx()), Size(24.dp.toPx(), 4.dp.toPx()), CornerRadius(2.dp.toPx()))
        }
    }
}

/** The coils behind the fridge: how long until they want cleaning, how often, and that it has just been done. */
@Composable
private fun CoilCard(panel: Panel, coils: Coils) {
    val left = coils.dueIn
    val due = left != null && left <= 0
    var sure by remember { mutableStateOf(false) } // the old date is gone afterwards, so it asks once
    LaunchedEffect(sure) {
        delay(4000)
        sure = false
    }
    Column(Modifier.padding(top = 8.dp).fillMaxWidth().glass(C.low, RoundedCornerShape(28.dp)).padding(20.dp), Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            val share by animateFloatAsState(if (left == null) 0f else (left / (coils.total ?: 1).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f), springOf(1f, 0.9f), label = "coils")
            val track = if (due) C.danger else C.text.copy(alpha = 0.14f)
            Box(Modifier.size(112.dp), Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val line = 8.dp.toPx()
                    val at = Offset(line / 2, line / 2)
                    val box = Size(size.width - line, size.height - line)
                    drawArc(track, 0f, 360f, false, at, box, style = Stroke(line))
                    if (share > 0f) drawArc(C.frost, -90f, 360f * share, false, at, box, style = Stroke(line, cap = StrokeCap.Round))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (left == null) Icon("timer", color = C.dim, size = 32.dp) else {
                        Label("${if (due) -left else left}", 32, weight = FontWeight.Medium)
                        Label(if (due) "Tage drüber" else if (left == 1) "Tag" else "Tage", 14, color = C.dim)
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Label(if (due) "Kühlrippen jetzt reinigen" else "Kühlrippen reinigen", 24, weight = FontWeight.Medium)
                val last = coils.cleaned?.let { "zuletzt am ${dayText(it)}" }
                val next = coils.due?.let { "Fällig am ${dayText(it)}" } ?: "Abstand wählen, dann läuft der Timer"
                Label(listOfNotNull(next, last).joinToString(" · "), 16, color = if (due) C.danger else C.dim)
                Label("Stecker ziehen, Staub mit Bürste und Staubsauger entfernen, Stecker wieder rein.", 16, Modifier.padding(top = 6.dp), C.faint, lines = 2)
            }
        }
        Row(Modifier.fillMaxWidth().height(60.dp), Arrangement.spacedBy(12.dp)) {
            val months = panel.chilled("months", coils.months.takeIf { left != null }?.toString())
            listOf("3", "6", "12").forEach {
                Choice("fridge-m$it", "$it Monate", it == months, Modifier.weight(1f).fillMaxHeight(), tint = C.frost) { panel.chill("months", it) }
            }
            val shape = RoundedCornerShape(20.dp)
            Target(
                "fridge-cleaned", { if (sure) { panel.chill("cleaned"); sure = false } else sure = true },
                Modifier.weight(1.5f).fillMaxHeight(), color = if (sure || due) C.frost else C.raised, shape = shape,
            ) {
                Label(if (sure) "Wirklich heute?" else "Heute gereinigt", 18, color = if (sure || due) C.ink else C.text, weight = FontWeight.Medium)
            }
        }
        Label("LG rät zu ein- bis zweimal im Jahr; mit Haustieren alle 3 bis 6 Monate.", 14, color = C.faint)
    }
}
