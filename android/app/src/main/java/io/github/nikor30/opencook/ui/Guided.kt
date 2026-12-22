package io.github.nikor30.opencook.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.nikor30.opencook.Guide
import io.github.nikor30.opencook.Item
import io.github.nikor30.opencook.Stage
import io.github.nikor30.opencook.driver.Phase
import io.github.nikor30.opencook.driver.SPEED_LEVELS
import kotlin.math.roundToInt

private val quietTouch = MutableInteractionSource()

/** The colour of the dish: the average of the photo's most vivid points. */
private fun dishColor(picture: ImageBitmap?): Color? {
    val bitmap = picture?.asAndroidBitmap() ?: return null
    val small = Bitmap.createScaledBitmap(bitmap.copy(Bitmap.Config.ARGB_8888, false), 24, 24, true)
    val points = IntArray(24 * 24).also { small.getPixels(it, 0, 24, 0, 0, 24, 24) }
    val vivid = points.sortedByDescending { p ->
        val r = p shr 16 and 255
        val g = p shr 8 and 255
        val b = p and 255
        (maxOf(r, g, b) - minOf(r, g, b)).toFloat() // saturation × brightness
    }.take(60)
    fun avg(shift: Int) = vivid.sumOf { it shr shift and 255 } / vivid.size / 255f
    return Color(avg(16), avg(8), avg(0))
}

/** The room in the colours of the dish, painted once: dark rooms get a dark tint, light ones a pale one. */
private fun dishRoom(dish: Color?, dark: Boolean): ImageBitmap = painted(200, 320) {
    val c = dish ?: C.theme.glows[0].copy(alpha = 1f)
    fun shade(f: Float) = if (dark) Color(c.red * f, c.green * f, c.blue * f) else lerp(Color.White, c, f * 0.6f)
    drawRect(Brush.verticalGradient(listOf(shade(0.34f), shade(0.12f))))
    drawRect(Brush.radialGradient(listOf(shade(0.56f), Color.Transparent), Offset(size.width * 0.2f, 0f), size.width * 1.2f))
}

@Composable
fun GuideScreen(panel: Panel, g: Guide) {
    val picture = panel.pictures[g.id]
    val dark = C.dark
    val room = remember(g.id, picture != null, dark) { dishRoom(dishColor(picture), dark) }
    CompositionLocalProvider(LocalLayer provides "guide") {
        Box(
            Modifier.fillMaxSize()
                .drawBehind { drawImage(room, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low) }
                .clickable(quietTouch, null) {}, // nothing behind reacts
        ) {
            Column(Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, top = 28.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                val stage = panel.stage
                when {
                    panel.at < 0 -> Overview(panel, g, picture)
                    stage == null -> Finish(panel, g, picture)
                    panel.stagePhase == "running" -> Running(panel, g, stage)
                    else -> Prepare(panel, g, stage)
                }
            }
        }
    }
    if (panel.aborting) Abort(panel)
}

// ---------------------------------------------------------------- pieces

private fun runsBefore(g: Guide, at: Int) = g.stages.take(at).count { it.job != null }
private fun runs(g: Guide) = g.stages.count { it.job != null }

@Composable
private fun Head(panel: Panel, g: Guide, line: String, x: Boolean = true) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(g.title, 20, color = C.dim)
            Label(line, 28, weight = FontWeight.SemiBold)
        }
        if (x) {
            Target("guide-x", { panel.aborting = true }, Modifier.size(64.dp), shape = CircleShape) { Icon("x", color = C.text, size = 28.dp) }
        }
    }
}

/** The runs of the recipe as segments; hand steps belong to the run they lead to. */
@Composable
private fun Rail(g: Guide, at: Int, part: Float = 0f) {
    val now = runsBefore(g, at)
    val names = g.stages.filter { it.job != null }.map { it.title } + "Fertig"
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        names.forEachIndexed { i, name ->
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                    val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                    val track = C.text.copy(alpha = 0.16f)
                    when {
                        i < now || at >= g.stages.size -> drawRoundRect(C.ok, cornerRadius = r)
                        i == now -> {
                            drawRoundRect(track, cornerRadius = r)
                            drawRoundRect(C.accent, size = Size(maxOf(size.height, size.width * (if (part > 0f) part else 1f)), size.height), cornerRadius = r)
                        }
                        else -> drawRoundRect(track, cornerRadius = r)
                    }
                }
                Label(name, 18, color = if (i == now) C.text else C.dim, weight = if (i == now) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun Warn(title: String, text: String?) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C.hot.copy(alpha = 0.22f)).border(2.dp, C.hot.copy(alpha = 0.75f), RoundedCornerShape(24.dp)).padding(horizontal = 22.dp, vertical = 18.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Icon("flame", color = C.hot, size = 40.dp)
        Column {
            Label(title, 26, weight = FontWeight.Bold)
            if (text != null) Label(text, 22, lines = 3)
        }
    }
}

@Composable
private fun Note(icon: String, text: String, tint: Color = C.accent) {
    Row(
        Modifier.fillMaxWidth().glass(C.low, RoundedCornerShape(24.dp)).padding(horizontal = 22.dp, vertical = 16.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Icon(icon, color = tint, size = 32.dp)
        Label(text, 22, Modifier.weight(1f), lines = 3)
    }
}

@Composable
private fun Chips(stage: Stage) {
    val job = stage.job ?: return
    val parts = listOfNotNull(
        clock(job.durationS),
        job.tempC?.let { "$it °C" },
        if (job.mode == "knead") "Kneten ↺ ${job.dough.label}" else job.speedLevel?.let { "Stufe ${step(it)}" + if (job.reverse) " ↺" else "" },
        "ohne Messbecher".takeIf { stage.text.contains("ohne Messbecher", true) },
    )
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Label("Danach", 20, color = C.dim)
        parts.forEach { Label(it, 20, Modifier.glass(C.raised, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 8.dp)) }
    }
}

private fun hotHint(panel: Panel, stage: Stage?): String? {
    val t = panel.state.tempC
    if (t < HOT_WARN_C) return null
    val fast = (stage?.job?.speedLevel ?: 0) >= 10
    return when {
        stage?.job != null && fast -> "Gleich auf Stufe ${step(stage.job.speedLevel!!)}: erst Messbecher einsetzen, Deckel zu lassen."
        else -> "Deckel langsam öffnen – heißer Dampf."
    }
}

@Composable
private fun ItemRow(panel: Panel, i: Int, item: Item, current: Boolean, inPot: Boolean) {
    Row(
        Modifier.fillMaxWidth().then(spot("guide-item:$i") { panel.toggleItem(i) }).ringed("guide-item:$i", RoundedCornerShape(20.dp)).clickable(quietTouch, null) { panel.toggleItem(i) }.padding(vertical = 12.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(if (inPot) C.ok else if (current) Color.Transparent else C.raised)
                .then(if (current) Modifier.border(3.dp, C.accent, CircleShape) else Modifier),
            Alignment.Center,
        ) { if (inPot) Icon("check", color = C.ink, size = 22.dp) }
        Label(item.name + if (item.grams == null && item.note.isNotEmpty()) " · ${item.note}" else "", 22, Modifier.weight(1f), lines = 2)
        Label(item.amount, 22, color = C.dim)
        if (item.grams != null && item.note.isNotEmpty()) Label(item.note, 18, color = C.faint)
    }
}

@Composable
private fun Items(panel: Panel, stage: Stage, modifier: Modifier = Modifier) {
    if (stage.items.isEmpty()) return
    Scroll(modifier.fillMaxWidth().glass(C.low, RoundedCornerShape(28.dp)).padding(horizontal = 22.dp, vertical = 4.dp)) {
        stage.items.forEachIndexed { i, item -> ItemRow(panel, i, item, i == panel.weighing, i in panel.itemsIn) }
    }
}

/** A ring that fills; [reverse] runs it against the clock. */
private fun DrawScope.ring(radius: Float, width: Float, color: Color, fraction: Float, reverse: Boolean = false, track: Color = color.copy(alpha = 0.18f)) {
    val at = Offset(center.x - radius, center.y - radius)
    val box = Size(radius * 2, radius * 2)
    drawArc(track, 0f, 360f, false, at, box, style = Stroke(width))
    if (fraction > 0f) drawArc(color, -90f, (if (reverse) -360f else 360f) * fraction.coerceIn(0.01f, 1f), false, at, box, style = Stroke(width, cap = StrokeCap.Round))
}

/** -1 too little, 0 fits, 1 too much: within 5 %, at least 2 g either way (the scale reads whole grams). */
fun fits(weight: Int, target: Int): Int {
    val band = maxOf(2, Math.round(target * 0.05f))
    return when {
        weight < target - band -> -1
        weight > target + band -> 1
        else -> 0
    }
}

@Composable
private fun Scale(panel: Panel, item: Item) {
    val target = item.grams ?: return
    val weight = panel.weight
    val fit = fits(weight, target)
    val color = when (fit) {
        0 -> C.ok
        1 -> C.danger
        else -> C.accent
    }
    Row(Modifier.fillMaxWidth().glass(C.low, RoundedCornerShape(32.dp)).padding(24.dp), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
        Box(Modifier.size(220.dp), Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) { ring(size.width / 2 - 14.dp.toPx(), 22.dp.toPx(), color, weight / target.toFloat()) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Label(number(weight), 60, weight = FontWeight.SemiBold)
                Label("von ${number(target)} g", 20, color = C.dim)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Label("Jetzt zugeben", 20, color = C.dim)
            Label(item.name, 34, weight = FontWeight.SemiBold, lines = 2)
            Label(
                when (fit) {
                    1 -> "${number(weight - target)} g zu viel – etwas herausnehmen"
                    0 -> "passt"
                    else -> "noch ${number(target - weight)} g"
                },
                22, color = color, weight = FontWeight.SemiBold, lines = 2,
            )
            if (item.note.isNotEmpty()) Label(item.note, 20, color = C.dim)
            Target("guide-tare", panel::guideTare, Modifier.padding(top = 6.dp).height(56.dp), shape = CircleShape) {
                Label("Auf 0 stellen", 20, Modifier.padding(horizontal = 22.dp))
            }
        }
    }
}

private val WAIT = Regex("(\\d+)\\s*(Min|Std)\\.?(?!/)")

/** "45 Min. backen" in a hand step: one tap starts the kitchen timer for it. */
@Composable
private fun TimerChip(panel: Panel, text: String) {
    val m = WAIT.find(text) ?: return
    val n = m.groupValues[1].toInt()
    val seconds = if (m.groupValues[2] == "Std") n * 3600 else n * 60
    val busy = panel.timerEnd != null
    Target("guide-timer:$text", { panel.timerPick(text.take(40), seconds); panel.timerStart() }, Modifier.height(60.dp), !busy, shape = CircleShape) {
        Label(if (busy) "Timer läuft" else "Timer ${m.value.trimEnd('.')}. starten", 20, Modifier.padding(horizontal = 22.dp))
    }
}

/** What is in the pot: a bar up to the most the bowl takes, what went in and what boiled away. */
@Composable
private fun Fill(panel: Panel, tare: Boolean = true) {
    val now = panel.potNow
    val color = if (now > POT_MAX_G) C.danger else if (now > POT_MAX_G * 0.9f) C.accent else C.ok
    Column(Modifier.fillMaxWidth().glass(C.low, RoundedCornerShape(24.dp)).padding(horizontal = 22.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Im Topf ≈ ${number(now)} g", 22, Modifier.weight(1f), weight = FontWeight.SemiBold)
            Label("max. ${number(POT_MAX_G)} g", 20, color = C.dim)
        }
        Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(C.text.copy(alpha = 0.12f))) {
            Box(Modifier.fillMaxWidth((now / POT_MAX_G.toFloat()).coerceIn(0f, 1f)).fillMaxHeight().background(color))
        }
        val parts = listOfNotNull(
            panel.startedG?.let { "Start ${number(it)} g" },
            panel.startedG?.let { panel.addedG - it }?.takeIf { it > 0 }?.let { "zugegeben ${number(it)} g" },
            "verdampft ${number(panel.lostG)} g".takeIf { panel.lostG > 0 },
        )
        if (parts.isNotEmpty()) Label(parts.joinToString("  ·  "), 18, color = C.dim)
        // The fixed zero keeps the pot's count, so zeroing here only resets what the scale shows.
        if (tare) Row(verticalAlignment = Alignment.CenterVertically) {
            Icon("scale", color = C.dim)
            Label("Waage ${number(panel.weight)} g", 20, Modifier.weight(1f).padding(start = 10.dp), color = C.dim)
            Target("guide-tare", panel::guideTare, Modifier.height(52.dp), shape = CircleShape) {
                Label("Auf 0 stellen", 20, Modifier.padding(horizontal = 22.dp))
            }
        }
    }
}

// ---------------------------------------------------------------- screens

@Composable
private fun ColumnScope.Overview(panel: Panel, g: Guide, picture: ImageBitmap?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Target("guide-recipes", panel::leaveGuide, Modifier.height(64.dp), shape = CircleShape) {
            Label(if (g.id.startsWith("ai-")) "‹ AI-Cooking" else "‹ Rezepte", 22, Modifier.padding(horizontal = 26.dp))
        }
        Spacer(Modifier.weight(1f))
        Label("Geführtes Kochen", 20, color = C.dim)
    }
    if (picture != null) Image(picture, null, Modifier.fillMaxWidth().height(250.dp).clip(RoundedCornerShape(28.dp)), contentScale = ContentScale.Crop)
    Column {
        Label(g.title, 40, weight = FontWeight.SemiBold, lines = 2)
        Label(listOfNotNull("ca. ${g.minutes} Min. am Gerät", "${runs(g)} Schritte").joinToString("  ·  "), 22, color = C.dim)
    }
    if (g.servings != null) People(panel, g)
    panel.warnings(g.ingredients.map { it.name }).forEach { Warn("Achtung – verträgt nicht", it) }
    Label("Zubehör am Gerät", 26, weight = FontWeight.SemiBold)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Tool("blade", "Messer", "sitzt", C.ok)
        g.accessories.take(3).forEach { name ->
            val first = g.stages.indexOfFirst { name in it.puts || it.text.contains(name, true) }
            Tool(TOOL_ICONS[name] ?: "dot", name, if (name == "Messbecher") "immer" else if (first >= 0) "ab Schritt ${maxOf(1, runsBefore(g, first + 1))}" else "bereitlegen", if (first >= 0 && name != "Messbecher") C.accent else null)
        }
    }
    if (g.extras.isNotEmpty()) Note("pan", "Außerdem: " + g.extras.joinToString(", "), C.dim)
    Label("Bereitstellen", 26, weight = FontWeight.SemiBold)
    val ready = remember(g.id) { androidx.compose.runtime.mutableStateListOf<Int>() }
    Scroll(Modifier.weight(1f).fillMaxWidth().glass(C.low, RoundedCornerShape(28.dp)).padding(horizontal = 22.dp, vertical = 4.dp)) {
        g.ingredients.forEachIndexed { i, item ->
            val tick = { if (i in ready) ready.remove(i) else ready.add(i); Unit }
            Row(
                Modifier.fillMaxWidth().then(spot("guide-ready:$i", onClick = tick)).ringed("guide-ready:$i", RoundedCornerShape(20.dp)).clickable(quietTouch, null, onClick = tick).padding(vertical = 10.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(if (i in ready) C.ok else C.raised), Alignment.Center) { if (i in ready) Icon("check", color = C.ink, size = 20.dp) }
                Label(item.name + if (item.note.isNotEmpty()) " · ${item.note}" else "", 22, Modifier.weight(1f), lines = 2)
                Label(item.amount, 22, color = C.dim)
            }
        }
    }
    val missing = g.ingredients.filterIndexed { i, _ -> i !in ready }
    if (panel.home?.shopping == true && missing.isNotEmpty() && ready.isNotEmpty()) {
        // What is not ticked as ready is not at home.
        val said = panel.shopSaid
        Action("guide-shop", said ?: "${missing.size} fehlen – auf die Einkaufsliste", C.raised, C.text, Modifier.fillMaxWidth().height(64.dp), said == null) {
            panel.shop(missing.map { "${it.amount} ${it.name}".trim() })
        }
    }
    Row(Modifier.fillMaxWidth().height(96.dp), Arrangement.spacedBy(12.dp)) {
        Action("guide-back", "Zurück", C.raised, C.text, Modifier.weight(1f).fillMaxSize()) { panel.leaveGuide() }
        Action("guide-go", "Los geht's – Schritt 1", C.ok, C.ink, Modifier.weight(1.8f).fillMaxSize(), onClick = panel::guideBegin)
    }
}

/** 1–4 people; more than the bowl takes cannot be chosen. */
@Composable
private fun People(panel: Panel, g: Guide) {
    val pots = remember(g.view) { (1..4).map { Guide.parse(g.view, it).potG } }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Label("Für", 24, color = C.dim)
        (1..4).forEach { n ->
            val fits = pots[n - 1] <= POT_MAX_G
            val on = g.people == n
            Target("guide-people-$n", { panel.setPeople(n) }, Modifier.weight(1f).height(72.dp), fits, if (on) C.high else C.raised, RoundedCornerShape(22.dp)) {
                Label(if (n == 1) "1 Person" else "$n Personen", 22, weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
    if (pots.any { it > POT_MAX_G }) Label("Mehr passt nicht in den Topf (max. ${number(POT_MAX_G)} g).", 18, color = C.dim)
    else if (g.people != g.servings) Label("Mengen umgerechnet, Garzeiten bleiben wie im Rezept.", 18, color = C.dim)
}

private val TOOL_ICONS = mapOf("Garkorb" to "basket", "Dampfgaraufsatz" to "steamer", "Schneebesen" to "whisk", "Klingenschutz" to "cover", "Messbecher" to "cup", "Spatel" to "spatula")

@Composable
private fun androidx.compose.foundation.layout.RowScope.Tool(icon: String, name: String, sub: String, mark: Color?) {
    Column(
        Modifier.weight(1f).glass(C.low, RoundedCornerShape(24.dp)).then(if (mark != null) Modifier.border(2.dp, mark, RoundedCornerShape(24.dp)) else Modifier).padding(vertical = 14.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, color = mark ?: C.text, size = 44.dp)
        Label(name, 20, lines = 1, align = TextAlign.Center)
        Label(sub, 18, color = C.dim, align = TextAlign.Center)
    }
}

@Composable
private fun ColumnScope.Prepare(panel: Panel, g: Guide, stage: Stage) {
    val number = runsBefore(g, panel.at) + if (stage.job != null) 1 else 0
    val line = if (stage.job != null) "Schritt $number von ${runs(g)}  ·  ${stage.title}" else if (number == 0) "Vorab  ·  Handgriff" else "Nach Schritt $number  ·  Handgriff"
    Head(panel, g, line)
    Rail(g, panel.at)
    if (panel.state.fault != 0) Warn(faultText(panel.state.fault), "Beheben, dann nochmal starten.")
    hotHint(panel, stage)?.let { Warn("Topf ist ${panel.state.tempC} °C heiß", it) }
    if (panel.stagePhase == "stopped" && panel.state.fault == 0) Note("alert", "Am Gerät gestoppt. Nochmal starten oder überspringen.")
    stage.puts.forEach { Note(TOOL_ICONS[it] ?: "dot", "Zubehör nötig: $it", C.accent) }
    stage.takes.forEach { Note(TOOL_ICONS[it] ?: "dot", "Zubehör abnehmen: $it", C.hot) }
    val big = stage.job == null && stage.items.isEmpty() && panel.stagePhase != "auto" && panel.stagePhase != "waiting"
    Column(Modifier.weight(1f).fillMaxWidth(), if (big) Arrangement.Center else Arrangement.spacedBy(20.dp)) {
        when (panel.stagePhase) {
            "auto", "waiting" -> AutoNext(panel, stage)
            else -> {
                val weighed = stage.items.getOrNull(panel.weighing)
                if (panel.potNow > POT_MAX_G) {
                    Warn("Topf zu voll", "Etwa ${number(panel.potNow)} g – mehr als ${number(POT_MAX_G)} g passen nicht.")
                } else if (weighed?.grams != null && panel.potNow - maxOf(0, panel.weight) + weighed.grams > POT_MAX_G) {
                    Warn("Passt nicht mehr ganz", "Mit ${weighed.name} wären es über ${number(POT_MAX_G)} g im Topf.")
                }
                if (weighed != null) Scale(panel, weighed)
                Fill(panel, tare = weighed == null)
                Label(stage.text, if (big) 36 else 24, Modifier.fillMaxWidth().glass(C.low, RoundedCornerShape(28.dp)).padding(24.dp), weight = if (big) FontWeight.SemiBold else FontWeight.Normal, lines = 6, align = if (big) TextAlign.Center else TextAlign.Start)
                Items(panel, stage, Modifier.weight(1f, fill = false))
                if (stage.job == null) TimerChip(panel, stage.text)
            }
        }
    }
    Chips(stage)
    val next = stage.items.indices.firstOrNull { stage.items[it].grams != null && it !in panel.itemsIn && it != panel.weighing }
    val fast = (stage.job?.speedLevel ?: 0) >= 10 && panel.state.tempC >= HOT_WARN_C
    val go = when {
        panel.stagePhase == "auto" -> null
        panel.stagePhase == "waiting" -> "Weiter – ${stage.title}"
        panel.weighing >= 0 && fits(panel.weight, stage.items[panel.weighing].grams ?: 0) > 0 -> "Zu viel – trotzdem weiter"
        panel.weighing >= 0 -> if (next != null) "OK – weiter mit ${stage.items[next].name}" else "OK – drin"
        stage.job == null -> "Erledigt"
        fast -> "Messbecher drin – Start"
        stage.puts.isNotEmpty() -> "Aufgesetzt – Start"
        else -> "Start"
    }
    Row(Modifier.fillMaxWidth().height(96.dp), Arrangement.spacedBy(12.dp)) {
        when {
            panel.stagePhase == "auto" -> Action("guide-go", "Anhalten", C.raised, C.text, Modifier.weight(1f).fillMaxSize(), onClick = panel::holdAuto)
            else -> {
                Action("guide-back", "Zurück", C.raised, C.text, Modifier.weight(1f).fillMaxSize(), onClick = panel::guideBack)
                if (stage.optional || stage.skippable) Action("guide-skip", "Überspringen", C.raised, C.text, Modifier.weight(1.3f).fillMaxSize(), onClick = panel::guideSkip)
            }
        }
        if (go != null) {
            val fit = if (panel.weighing >= 0) fits(panel.weight, stage.items[panel.weighing].grams ?: 0) else 0
            val color = when {
                fast -> C.hot
                fit > 0 -> C.danger
                fit < 0 -> C.accent
                stage.job == null || panel.weighing >= 0 -> C.ok
                else -> C.accent
            }
            Action("guide-go", go, color, C.ink, Modifier.weight(1.8f).fillMaxSize(), enabled = !panel.busy || panel.weighing >= 0, onClick = panel::guideGo)
        }
    }
}

@Composable
private fun AutoNext(panel: Panel, stage: Stage) {
    val waiting = panel.stagePhase == "waiting"
    if (!waiting) Note("person", "Du bist in der Küche", C.ok) else Note("person", "Niemand in der Küche erkannt", C.dim)
    Column(
        Modifier.fillMaxWidth().glass(C.low, RoundedCornerShape(32.dp)).then(if (waiting) Modifier.border(2.dp, C.accent, RoundedCornerShape(32.dp)) else Modifier).padding(vertical = 40.dp, horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (waiting) {
            Icon("bell", color = C.accent, size = 96.dp)
            Label("Wartet auf dich", 40, weight = FontWeight.SemiBold)
            Label("Als Nächstes: ${stage.title}. Das startet erst, wenn jemand am Gerät ist.", 24, color = C.dim, lines = 3, align = TextAlign.Center)
        } else {
            val left = ((panel.autoAt - panel.now + 999) / 1000).toInt().coerceIn(0, 5)
            Box(Modifier.size(200.dp), Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) { ring(size.width / 2 - 10.dp.toPx(), 18.dp.toPx(), C.accent, left / 5f) }
                Label("$left", 84, weight = FontWeight.SemiBold)
            }
            Label("Geht gleich weiter", 40, weight = FontWeight.SemiBold)
            Label("Nichts zu tun – ${stage.title} startet von selbst.", 24, color = C.dim, lines = 2, align = TextAlign.Center)
        }
    }
}

@Composable
private fun ColumnScope.Running(panel: Panel, g: Guide, stage: Stage) {
    val job = stage.job ?: return
    val s = panel.state
    val left = s.remainingS ?: job.durationS
    Head(panel, g, "Schritt ${runsBefore(g, panel.at) + 1} von ${runs(g)}  ·  ${stage.title}")
    Rail(g, panel.at, 1f - left / maxOf(1f, job.durationS.toFloat()))
    Note(TOOL_ICONS[stage.inUse.firstOrNull()] ?: "blade", "Im Einsatz: " + (stage.inUse + "Messer").joinToString(" + "), C.accent)
    if (s.phase == Phase.OFFLINE) Warn("Keine Verbindung zum Gerät", "Der Lauf kann weitergehen. Bei Zweifel am Gerät ausschalten.")
    if (s.fault != 0) Warn(faultText(s.fault), null)
    if (panel.lidOpen) Warn("Deckel offen? Topf ${s.tempC} °C", "Vorsicht, heißer Dampf und Spritzer.")
    val knead = job.mode == "knead"
    val clean = job.mode == "clean"
    val heat = job.tempC
    val speed = if (knead) job.dough.level else job.speedLevel ?: 0
    Column(Modifier.fillMaxWidth().glass(C.low, RoundedCornerShape(32.dp)).padding(vertical = 26.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.size(440.dp), Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val w = 32.dp.toPx()
                val outer = size.width / 2 - w / 2
                ring(outer, w, C.accent, left / maxOf(1f, job.durationS.toFloat()))
                if (heat != null) ring(outer - w - 6.dp.toPx(), w, C.hot, s.tempC / heat.toFloat()) else ring(outer - w - 6.dp.toPx(), w, C.dim, 0f, track = C.text.copy(alpha = 0.10f))
                ring(outer - 2 * (w + 6.dp.toPx()), w, C.speed, speed / SPEED_LEVELS.toFloat(), reverse = job.reverse)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Label(
                    when (s.phase) {
                        Phase.PAUSED -> "Pausiert"
                        Phase.LOCKING -> "Deckel verriegelt"
                        else -> "Restzeit"
                    },
                    22, color = C.dim,
                )
                Label(clock(left), 84, weight = FontWeight.SemiBold)
                Label("von ${clock(job.durationS)}", 22, color = C.dim)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Legend("Zeit", C.accent, clock(left), null)
            Legend("Temperatur", if (heat != null) C.hot else C.dim, if (heat != null) "${s.tempC} / $heat °C" else "aus", if (heat == null) "im Topf ${s.tempC} °C" else null)
            Legend(if (knead) "Kneten ↺" else "Stufe ${step(speed)}" + if (clean) " ↺↻" else if (job.reverse) " ↺" else " ↻", C.speed, "${number(s.motorRpm)} U/min", if (knead) "stoßweise, ${job.dough.label}" else if (clean) "wechselnd" else if (job.reverse) "Linkslauf" else null)
        }
    }
    stage.meanwhile?.let {
        Note("pan", it, C.accent)
        TimerChip(panel, it)
    }
    Fill(panel)
    Spacer(Modifier.weight(1f))
    g.stages.getOrNull(panel.at + 1)?.let { next ->
        Note("next", "Als Nächstes: " + if (next.job != null) next.title else next.text, C.dim)
    }
    Row(Modifier.fillMaxWidth().height(96.dp)) {
        if (s.phase == Phase.PAUSED) {
            Action("guide-go", "Fortsetzen", C.accent, C.ink, Modifier.fillMaxSize(), onClick = panel::resume)
        } else {
            Action("guide-go", "Pause", C.raised, C.text, Modifier.fillMaxSize(), s.phase == Phase.RUNNING, panel::pause)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Legend(name: String, color: Color, value: String, sub: String?) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Label("● $name", 20, color = color, weight = FontWeight.SemiBold)
        Label(value, 30, weight = FontWeight.SemiBold)
        if (sub != null) Label(sub, 20, color = C.dim)
    }
}

@Composable
private fun ColumnScope.Finish(panel: Panel, g: Guide, picture: ImageBitmap?) {
    Head(panel, g, "Fertig", x = false)
    Rail(g, g.stages.size)
    Box(Modifier.fillMaxWidth().height(420.dp).clip(RoundedCornerShape(32.dp)).background(C.raised)) {
        if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 28.dp, vertical = 20.dp)) {
            Label("Guten Appetit!", 52, color = Color.White, weight = FontWeight.SemiBold)
        }
    }
    if (g.finish.isNotEmpty()) {
        Label("Zum Schluss", 26, weight = FontWeight.SemiBold)
        Column(Modifier.fillMaxWidth().glass(C.low, RoundedCornerShape(28.dp)).padding(horizontal = 22.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            g.finish.forEach {
                Label(it, 22, lines = 4)
                TimerChip(panel, it)
            }
        }
    }
    if (panel.state.tempC >= HOT_WARN_C) Warn("Topf ist ${panel.state.tempC} °C heiß", "Nur am Griff herausnehmen.")
    if (panel.startedG != null) Fill(panel)
    panel.sentCooked?.let { Note("check", it, C.dim) }
    Spacer(Modifier.weight(1f))
    Action("guide-warm", "Warmhalten bei 70 °C", C.raised, C.text, Modifier.fillMaxWidth().height(96.dp), onClick = panel::keepWarm)
    Action("guide-go", "Fertig", C.ok, C.ink, Modifier.fillMaxWidth().height(96.dp), onClick = panel::endGuide)
}

@Composable
private fun Abort(panel: Panel) {
    CompositionLocalProvider(LocalLayer provides "guide-abort") {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(quietTouch, null) { panel.aborting = false }, Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 40.dp, topEnd = 40.dp)).background(C.theme.bottom).clickable(quietTouch, null) {}.padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Label("Kochen abbrechen?", 40, weight = FontWeight.SemiBold)
                Label("Motor und Heizung gehen sofort aus. Die Führung endet.", 24, lines = 3)
                if (panel.state.tempC >= HOT_WARN_C) Warn("Topf bleibt heiß (${panel.state.tempC} °C)", null)
                Action("guide-stop", "Abbrechen", C.danger, C.ink, Modifier.fillMaxWidth().height(96.dp), onClick = panel::abortGuide)
                Action("guide-keep", "Weiterkochen", C.raised, C.text, Modifier.fillMaxWidth().height(96.dp)) { panel.aborting = false }
            }
        }
    }
}

/** Recipe levels read like the recipe: "Stufe 5", not "Stufe 5,0". */
private fun step(l: Int) = level(l).removeSuffix(",0")
