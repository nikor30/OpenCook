package io.github.nikor30.opencook.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nikor30.opencook.App
import io.github.nikor30.opencook.RecipeStep
import io.github.nikor30.opencook.Tile
import io.github.nikor30.opencook.driver.Control
import io.github.nikor30.opencook.driver.HOT_TEMP_C
import io.github.nikor30.opencook.driver.MAX_SPEED_WHEN_HOT
import io.github.nikor30.opencook.driver.Pending
import io.github.nikor30.opencook.driver.Phase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val FAULTS = mapOf(
    1 to "Der Deckel ist nicht richtig geschlossen",
    2 to "Der Topf fehlt oder sitzt nicht richtig",
    3 to "Die Netzspannung ist zu niedrig",
    4 to "Die Netzspannung ist zu hoch",
    5 to "Der Topfboden ist zu heiß",
    13 to "Der Deckel lässt sich nicht verriegeln",
    14 to "Der Deckel lässt sich nicht verriegeln",
    29 to "Die Waage meldet einen Fehler",
)
private val TOGGLES = setOf("light", "switch", "fan", "input_boolean", "humidifier")
private val quiet = MutableInteractionSource()

@Composable
fun PanelScreen(panel: Panel) {
    val cook = remember { Animatable(1f) }
    val settings = remember { Animatable(1f) }
    val tools = remember { Animatable(1f) }
    val confirm = remember { Animatable(1f) }
    val alarm = remember { Animatable(1f) }
    val door = remember { Animatable(1f) }
    CompositionLocalProvider(LocalPanel provides panel) {
        // The room warms with the pot.
        val heat by animateFloatAsState(panel.heat, tween(1200), label = "heat")
        Box(Modifier.fillMaxSize().drawBehind { backdrop(heat) }) {
            // The home screen steps back and fades as a sheet comes up, 1:1 with the sheet.
            val covered by remember { derivedStateOf { minOf(cook.value, settings.value, tools.value) < 0.001f } }
            CompositionLocalProvider(LocalLive provides (!covered && !panel.asleep)) {
                Home(
                    panel,
                    Modifier.fillMaxSize().graphicsLayer {
                        val p = (1f - minOf(cook.value, settings.value, tools.value)).coerceIn(0f, 1f)
                        scaleX = 1f - 0.07f * p
                        scaleY = 1f - 0.07f * p
                        alpha = 1f - p
                        // While a sheet moves over it, it is one finished picture and nothing here is drawn again.
                        // At rest it is drawn directly: this graphics chip pays dearly for every change to a picture.
                        compositingStrategy = if (p > 0.001f && p < 0.999f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                    },
                )
            }
            val tall = Modifier.align(Alignment.BottomCenter).padding(top = 28.dp).fillMaxHeight()
            Sheet("cook", panel.cookOpen, cook, tall, { panel.cookOpen = false }) { Cook(panel, it) }
            Sheet("settings", panel.settingsOpen, settings, tall, { panel.settingsOpen = false }) { SettingsSheet(panel, it) }
            var tool by remember { mutableStateOf("timer") } // stays while the sheet leaves
            panel.tool?.let { tool = it }
            Sheet(tool, panel.tool != null, tools, tall, { panel.open(null) }) {
                when (tool) {
                    "scale" -> ScaleSheet(panel, it)
                    "music" -> MusicSheet(panel, it)
                    "radio" -> RadioSheet(panel, it)
                    "recipes" -> RecipesSheet(panel, it)
                    else -> TimerSheet(panel, it)
                }
            }
            // What asks for an answer covers everything else: the door, a timer that rings, a request from elsewhere.
            val asked = panel.pending != null
            val modal = asked || panel.alarm != null || panel.doorOpen
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { alpha = 0.6f * (1f - minOf(confirm.value, alarm.value, door.value)).coerceIn(0f, 1f) }
                    .background(Color.Black)
                    .then(if (modal) Modifier.clickable(quiet, null) {} else Modifier),
            )
            val low = Modifier.align(Alignment.BottomCenter)
            Sheet("door", panel.doorOpen, door, low, solid = true) { DoorSheet(panel) }
            Sheet("alarm", panel.alarm != null, alarm, low, solid = true) { AlarmSheet(panel) }
            Sheet("confirm", asked, confirm, low, solid = true) { Confirm(panel) }
            Toast(panel, Modifier.align(Alignment.TopCenter))
            Rest(panel)
        }
    }
}

// ---------------------------------------------------------------- standby

@Composable
private fun Home(panel: Panel, modifier: Modifier) {
    val home = panel.home
    val tiles = home?.tiles.orEmpty()
    val step = panel.step?.takeIf { !it.finished }
    // The cooker's own tiles come first: the scale, the timer and, with a camera, the door.
    val cells = buildList<@Composable (Modifier) -> Unit> {
        add { ScaleTile(panel, it) }
        add { TimerTile(panel, it) }
        add { RadioTile(panel, it) }
        if (panel.serverSet) add { RecipesTile(panel, it) }
        home?.door?.let { door -> add { DoorTile(panel, door.name, it) } }
        tiles.forEach { tile -> add { TileCard(panel, tile, it) } }
    }
    val rows = (cells.size + 2) / 3
    val compact = rows + (if (step != null) 1 else 0) > 4

    Column(
        modifier.padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 24.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Status(panel)
            home?.weather?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(it.icon)
                    Spacer(Modifier.width(8.dp))
                    Label(it.value, 20, weight = FontWeight.Medium)
                    Spacer(Modifier.width(8.dp))
                    Label(it.detail ?: "", 20, color = C.dim)
                }
            }
        }
        Clock(panel, compact)
        if (step != null) StepCard(panel, step)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp)) {
            // All of the tiles fit: the more there are, the flatter they get.
            val high = minOf(128.dp, (maxHeight - 12.dp * (rows - 1)) / rows)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                cells.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().height(high), Arrangement.spacedBy(12.dp)) {
                        row.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                if (home == null) {
                    val text = if (panel.serverSet) "Der OpenCook-Server antwortet nicht" else "Mit einem OpenCook-Server stehen hier Licht, Musik und Rezepte"
                    Label(text, 16, Modifier.fillMaxWidth().padding(top = 8.dp), C.faint, lines = 2, align = TextAlign.Center)
                }
            }
        }
        Row(
            Modifier.padding(vertical = 20.dp).fillMaxWidth().glass(C.low, RoundedCornerShape(44.dp)).padding(8.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            Target("cook", { panel.cookOpen = true }, Modifier.weight(1f).height(76.dp), color = C.accent, shape = RoundedCornerShape(36.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon("cook", color = C.ink)
                    Spacer(Modifier.width(12.dp))
                    Label(if (panel.job != null) "Zum Kochen" else "Kochen", 22, color = C.ink, weight = FontWeight.SemiBold)
                }
            }
            Target("settings", { panel.settingsOpen = true }, Modifier.size(76.dp), color = C.raised, shape = CircleShape) {
                Icon("settings", color = C.dim)
            }
        }
    }
}

/** What the cooker is doing, in the corner; a touch leads to it. */
@Composable
private fun Status(panel: Panel) {
    val live = LocalLive.current
    val (text, dot) = when (panel.phase) {
        Phase.OFFLINE -> "Nicht verbunden" to C.faint
        Phase.ERROR -> "Fehler" to C.danger
        Phase.DONE -> "Fertig" to C.ok
        Phase.LOCKING -> "Deckel wird verriegelt" to C.accent
        Phase.PAUSED -> "Pausiert" to C.accent
        Phase.RUNNING -> if (!live) "Kocht" to C.accent else {
            val state = panel.state
            val left = state.remainingS?.let(::clock) ?: ""
            val temp = if (panel.job?.tempC != null) "  ·  ${state.tempC} °C" else ""
            "Kocht  $left$temp".trim() to C.accent
        }
        else -> "Bereit" to C.ok
    }
    Target("pill", { panel.cookOpen = true }, Modifier.height(44.dp), shape = CircleShape) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(dot, CircleShape))
            Spacer(Modifier.width(8.dp))
            Label(text, 16, weight = FontWeight.Medium)
        }
    }
}

@Composable
private fun Clock(panel: Panel, compact: Boolean) {
    val now = Date(panel.now / 60_000 * 60_000) // changes once a minute
    val time = remember { SimpleDateFormat("H:mm", Locale.GERMANY) }
    val date = remember { SimpleDateFormat("EEEE, d. MMMM", Locale.GERMANY) }
    val greeting = when (now.hours) {
        in 5..10 -> "Guten Morgen"
        in 11..13 -> "Mahlzeit"
        in 14..17 -> "Guten Tag"
        in 18..22 -> "Guten Abend"
        else -> "Gute Nacht"
    }
    Label(time.format(now), if (compact) 120 else 216, Modifier.padding(top = if (compact) 0.dp else 16.dp), weight = FontWeight.Light)
    Label("$greeting  ·  ${date.format(now)}", 20, Modifier.padding(bottom = if (compact) 8.dp else 40.dp), C.dim)
}

/** A tile's frame: glass you can press, glass that only shows, or a lamp that is on. */
@Composable
private fun TileFrame(id: String, modifier: Modifier, onClick: (() -> Unit)?, available: Boolean = true, lit: Boolean = false, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    if (onClick != null) {
        Target(id, onClick, modifier, available, if (lit) C.light else C.raised, shape) { content() }
    } else {
        Box(modifier.graphicsLayer { alpha = if (available) 1f else 0.4f }.glass(C.low, shape)) { content() }
    }
}

/** [reading]: the number is the content (a sensor); otherwise the name is (a switch). */
@Composable
private fun TileText(icon: String, tint: Color, name: String, value: String, reading: Boolean, lit: Boolean = false, corner: String? = null) {
    val ink = if (lit) C.ink else C.text
    val soft = if (lit) C.ink.copy(alpha = 0.64f) else C.dim
    Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Icon(icon, color = tint, size = 28.dp)
            if (corner != null) Label(corner, 14, color = soft, weight = FontWeight.Medium)
        }
        Column {
            Label(name, if (reading) 14 else 16, color = if (reading) soft else ink, weight = if (reading) FontWeight.Normal else FontWeight.Medium)
            Label(value, if (reading) 24 else 14, color = if (reading) ink else soft, weight = if (reading) FontWeight.Medium else FontWeight.Normal)
        }
    }
}

@Composable
private fun ScaleTile(panel: Panel, modifier: Modifier) {
    TileFrame("tile:scale", modifier, { panel.open("scale") }, panel.reachable) {
        TileText("scale", C.dim, "Waage", if (LocalLive.current) "${number(panel.weight)} g" else "", reading = true)
    }
}

@Composable
private fun TimerTile(panel: Panel, modifier: Modifier) {
    val left = if (LocalLive.current) panel.timerLeft else panel.timerEnd?.let { 0 }
    TileFrame("tile:timer", modifier, { panel.open("timer") }, lit = left != null) {
        if (left != null) {
            TileText("timer", Color(0xFFE07A00), panel.timerName.ifEmpty { "Timer" }, clock(left), reading = true, lit = true)
        } else {
            TileText("timer", C.dim, "Timer", "Eier, Tee, Nudeln …", reading = false)
        }
    }
}

@Composable
private fun RadioTile(panel: Panel, modifier: Modifier) {
    val radio = panel.radio
    val station = radio.station
    if (station == null) {
        TileFrame("tile:radio", modifier, { panel.open("radio") }) { TileText("speaker", C.dim, "Radio", "Sender wählen", reading = false) }
        return
    }
    TileFrame("tile:radio", modifier, { panel.open("radio") }, lit = true) {
        Row(Modifier.fillMaxSize().padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Art(radio.cover ?: radio.logos[station.name], Modifier.fillMaxHeight().aspectRatio(1f), 14.dp)
            Column(Modifier.weight(1f)) {
                Label(station.name, 14, color = C.ink.copy(alpha = 0.64f))
                Label(radio.title ?: if (radio.sounding) "läuft" else "verbindet …", 16, color = C.ink, weight = FontWeight.Medium, lines = 3)
            }
        }
    }
}

@Composable
private fun RecipesTile(panel: Panel, modifier: Modifier) {
    TileFrame("tile:recipes", modifier, panel::openRecipes) {
        TileText("recipes", C.dim, "Rezepte", panel.step?.takeIf { !it.finished }?.recipe ?: "Aussuchen und kochen", reading = false)
    }
}

@Composable
private fun DoorTile(panel: Panel, name: String, modifier: Modifier) {
    TileFrame("tile:door", modifier, panel::showDoor) { TileText("camera", C.dim, name, "Ansehen", reading = false) }
}

@Composable
private fun TileCard(panel: Panel, tile: Tile, modifier: Modifier) {
    val active = panel.flipped[tile.id] ?: tile.active
    val music = tile.domain == "media_player"
    val reading = !tile.pressable && !music // the number is the content
    val lit = active && !reading // something that is on looks lit, as in a room
    val inName = tile.domain == "calendar" || tile.domain == "climate" // long details go on the small line
    var value = if (tile.detail != null && !inName && !music) "${tile.value} · ${tile.detail}" else tile.value
    if (tile.id in panel.flipped) value = if (active) (if (music) "Läuft" else "An") else (if (music) "Pausiert" else "Aus")
    if (LocalLive.current) tile.untilMs?.let { value = clock(maxOf(0L, (it - panel.now) / 1000).toInt()) }
    if (music && tile.detail != null) value = tile.detail
    val name = if (inName && tile.detail != null) "${tile.name} · ${tile.detail}" else tile.name
    val press: (() -> Unit)? = when {
        music -> { { panel.openMusic(tile.id) } } // a speaker opens its controls
        tile.pressable -> { { panel.press(tile.id, active, tile.domain in TOGGLES) } }
        else -> null
    }
    TileFrame("tile:${tile.id}", modifier, press, tile.available, lit) {
        TileText(tile.icon, if (lit) Color(0xFFE07A00) else if (active) C.accent else C.dim, name, value, reading, lit)
    }
}

/** The recipe that the OpenCook server is walking through, one step at a time. */
@Composable
private fun StepCard(panel: Panel, step: RecipeStep) {
    val detail = when {
        step.kind == "weigh" && step.targetG != null -> "${number(panel.weight)} von ${number(step.targetG)} g"
        step.kind == "wait" && step.waitRemainingS != null -> "noch ${clock(step.waitRemainingS)}"
        step.phase == "running" -> "läuft"
        step.phase == "stopped" -> "am Gerät gestoppt"
        else -> ""
    }
    val action = when {
        step.kind == "machine" && step.phase != "running" && step.phase != "done" && step.job != null && panel.job == null -> "Einstellen"
        step.phase == "running" || (step.kind == "wait" && (step.waitRemainingS ?: 0) > 0) -> null
        else -> "Weiter"
    }
    Row(
        Modifier.fillMaxWidth().glass(C.raised, RoundedCornerShape(28.dp)).padding(16.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        Icon("recipes", color = C.dim, size = 28.dp)
        Column(Modifier.weight(1f)) {
            Label("${step.recipe}  ·  Schritt ${step.index + 1} von ${step.count}", 14, color = C.dim)
            Label(step.title + if (detail.isEmpty()) "" else "  ·  $detail", 20, weight = FontWeight.Medium)
            if (step.text.isNotBlank()) Label(step.text, 16, color = C.dim, lines = 2)
        }
        if (action != null) {
            val load = action == "Einstellen"
            Target("step", { if (load) panel.load(step) else panel.nextStep() }, Modifier.height(56.dp), color = if (load) C.accent else C.raised, shape = CircleShape) {
                Label(action, 16, Modifier.padding(horizontal = 24.dp), if (load) C.ink else C.text, FontWeight.Medium)
            }
        }
    }
}

// ---------------------------------------------------------------- cooking

private fun shown(panel: Panel, p: Param): String = when (p) {
    Param.TIME -> clock(if (panel.countsDown) panel.state.remainingS ?: 0 else panel.value(p))
    Param.TEMP -> if (panel.values(p) != null) degrees(panel.value(p)) else "aus"
    Param.SPEED -> if (panel.runMode == "knead") "Kneten" else if (panel.values(p) != null) level(panel.value(p)) else "aus"
}

private fun tint(panel: Panel, p: Param) = when (p) {
    Param.TIME -> C.text
    Param.TEMP -> if (panel.value(p) > 100) C.hot else C.accent
    Param.SPEED -> C.speed
}

private fun reading(panel: Panel, sel: Param): Reading {
    val s = panel.state
    val job = panel.job
    val counting = sel == Param.TIME && panel.countsDown
    var label = sel.label
    var big = shown(panel, sel)
    var color = tint(panel, sel)
    var fraction = panel.fraction(sel)
    if (counting && job != null) {
        label = if (s.phase == Phase.PAUSED) "Pausiert" else "Restzeit"
        fraction = if (job.durationS > 0) (s.remainingS ?: 0) / job.durationS.toFloat() else 0f
    }
    var sub = when {
        sel == Param.TIME && job != null -> listOfNotNull(
            job.tempC?.let { "${s.tempC} → $it °C" },
            s.motorRpm.takeIf { it > 0 }?.let { "${number(it)} U/min" },
        ).joinToString("  ·  ")
        sel == Param.TEMP && job != null -> "im Topf ${s.tempC} °C"
        sel == Param.SPEED && job != null -> "${number(s.motorRpm)} U/min"
        sel == Param.SPEED && panel.value(Param.TEMP) > HOT_TEMP_C -> "über $HOT_TEMP_C °C höchstens ${level(MAX_SPEED_WHEN_HOT)}"
        job == null && s.reachable && s.tempC >= 45 -> "Topf noch ${s.tempC} °C warm"
        else -> ""
    }
    when (s.phase) {
        Phase.LOCKING -> {
            label = "Einen Moment"
            big = "Deckel"
            sub = "wird verriegelt …"
        }
        Phase.DONE -> {
            label = ""
            big = "Fertig"
            sub = "Guten Appetit  ·  ${s.tempC} °C im Topf"
            fraction = 1f
            color = C.ok
        }
        Phase.ERROR -> {
            label = "Fehler"
            big = if (s.fault != 0) s.fault.toString() else "!"
            color = C.danger
            fraction = 0f
        }
        else -> {}
    }
    val steady = s.phase != Phase.DONE && s.phase != Phase.ERROR && s.phase != Phase.LOCKING
    val temps = panel.values(Param.TEMP)
    return Reading(
        label, big, sub, color, fraction,
        at = panel.fraction(sel),
        turnable = steady && panel.values(sel) != null,
        thumb = steady && !counting,
        marker = if (sel == Param.TEMP && job != null && temps != null) temps.indices.minBy { abs(temps[it] - s.tempC) } / (temps.size - 1f) else null,
        waiting = s.phase == Phase.LOCKING,
        lifted = panel.ring && panel.adjusting,
    )
}

@Composable
private fun ColumnScope.Cook(panel: Panel, grab: Modifier) {
    val job = panel.job
    val sel = panel.sel.takeIf { panel.values(it) != null } ?: Param.TIME
    val title = job?.let { it.name ?: "Kochen" } ?: MODES.first { it.first == panel.mode }.second.replace("Manuell", "Kochen")

    Header(title, "close", grab) { panel.cookOpen = false }
    Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { CookDial(panel, sel) }
    How(panel, "stellt ${sel.label}", panel.phase == Phase.IDLE || panel.phase == Phase.RUNNING || panel.phase == Phase.PAUSED)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Param.entries.forEach { ParamTile(panel, it, it == sel, Modifier.weight(1f).height(108.dp)) }
    }
    Segments(MODES.map { it.second }, MODES.indexOfFirst { it.first == panel.runMode }, MODES.map { it.first }, job == null, Modifier.padding(top = 12.dp)) {
        panel.choose(MODES[it].first)
    }
    Row(Modifier.padding(top = 12.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        val manual = panel.runMode == "manual"
        val left = manual && panel.reverse
        Target("reverse", panel::toggleReverse, Modifier.weight(1f).height(56.dp), manual, if (left) C.high else C.raised, CircleShape, Alignment.CenterStart) {
            Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon("reverse", color = if (left) C.speed else C.dim)
                Label("Linkslauf", 16, weight = FontWeight.Medium)
            }
        }
        Zero(panel, "tare", Modifier.weight(1f).height(56.dp))
    }
    CookHint(panel)
    CookActions(panel)
}

/** The dial follows every reading of the cooker; nothing else on the sheet has to. */
@Composable
private fun CookDial(panel: Panel, sel: Param) {
    Dial(reading(panel, sel), Modifier.sizeIn(maxWidth = 560.dp, maxHeight = 560.dp)) { panel.setFraction(sel, it) }
}

/** One line that says how to use what is above it, for the finger and for the knob. */
@Composable
fun How(panel: Panel, knobDoes: String, show: Boolean = true) {
    val text = when {
        !show -> ""
        panel.adjusting -> "Knopf drehen $knobDoes  ·  drücken geht weiter"
        panel.ring -> "Knopf drehen wählt  ·  drücken bestätigt"
        else -> "Am Ring ziehen oder den Knopf drehen"
    }
    Label(text, 16, Modifier.fillMaxWidth().padding(bottom = 12.dp), C.faint, align = TextAlign.Center)
}

@Composable
private fun ParamTile(panel: Panel, p: Param, on: Boolean, modifier: Modifier) {
    val free = panel.values(p) != null
    val shape = RoundedCornerShape(28.dp)
    val part by animateFloatAsState(panel.fraction(p), springOf(1f, 0.3f), label = "bar")
    Target(p.id, { panel.sel = p }, modifier.then(if (on) Modifier.border(2.dp, tint(panel, p), shape) else Modifier), free, if (on) C.high else C.raised, shape) {
        Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.SpaceBetween) {
            Label(p.label, 14, color = C.dim)
            Label(shown(panel, p), 32, weight = FontWeight.Medium)
            Bar(if (free) part else 0f, tint(panel, p))
        }
    }
}

/** A row of choices of which one is taken. */
@Composable
fun Segments(names: List<String>, chosen: Int, ids: List<String>, free: Boolean = true, modifier: Modifier = Modifier, onChoose: (Int) -> Unit) {
    Row(modifier.fillMaxWidth().glass(C.low, CircleShape).padding(4.dp)) {
        names.forEachIndexed { i, name ->
            val on = i == chosen
            Target(ids[i], { onChoose(i) }, Modifier.weight(1f).height(48.dp), free || on, if (on) C.high else Color.Transparent, CircleShape) {
                Label(name, 16, color = if (on) C.text else C.dim, weight = FontWeight.Medium)
            }
        }
    }
}

/** The scale in one line; a touch sets it to zero. */
@Composable
fun Zero(panel: Panel, id: String, modifier: Modifier) {
    Target(id, panel::tare, modifier, panel.reachable && !panel.busy, C.raised, CircleShape) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon("scale", color = C.dim)
            Label("${number(panel.weight)} g", 16, Modifier.weight(1f), weight = FontWeight.Medium)
            Label("auf 0 stellen", 14, color = C.dim, weight = FontWeight.Medium)
        }
    }
}

// One line below: what went wrong first, then what is missing.
@Composable
private fun CookHint(panel: Panel) {
    val phase = panel.phase
    val bad = panel.error.isNotEmpty() || phase == Phase.ERROR
    val hint = when {
        panel.error.isNotEmpty() -> panel.error.trimEnd('.')
        phase == Phase.ERROR -> FAULTS[panel.state.fault] ?: "Das Gerät meldet Fehler ${panel.state.fault}"
        panel.job == null && phase != Phase.DONE -> panel.startProblem
        else -> ""
    }
    Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) {
        Label(hint, 16, color = if (bad) C.danger else C.dim, lines = 2, align = TextAlign.Center)
    }
}

@Composable
private fun CookActions(panel: Panel) {
    Row(Modifier.padding(bottom = 28.dp).fillMaxWidth().height(88.dp), Arrangement.spacedBy(12.dp)) {
        val wide = Modifier.weight(1f).fillMaxHeight()
        when (panel.phase) {
            Phase.RUNNING, Phase.LOCKING -> {
                Action("pause", "Pause", C.raised, C.text, wide, !panel.busy, panel::pause)
                Action("stop", "Stopp", C.danger, Color.White, wide, onClick = panel::stop)
            }
            Phase.PAUSED -> {
                Action("resume", "Weiter", C.ok, C.ink, wide, !panel.busy, panel::resume)
                Action("stop", "Stopp", C.danger, Color.White, wide, onClick = panel::stop)
            }
            Phase.DONE, Phase.ERROR -> Action("ok", "OK", C.raised, C.text, wide, onClick = panel::stop)
            else -> Action("start", "Start", C.ok, C.ink, wide, !panel.busy && panel.startProblem.isEmpty(), panel::start)
        }
    }
}

@Composable
fun Header(title: String, closeId: String, grab: Modifier, onClose: () -> Unit) {
    // The whole head is the handle: it is where a hand reaches to pull a sheet down.
    Box(grab.fillMaxWidth().height(100.dp)) {
        Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(44.dp, 4.dp).background(C.faint, CircleShape))
        Label(title, 32, Modifier.align(Alignment.CenterStart).padding(end = 72.dp), weight = FontWeight.Medium)
        Target(closeId, onClose, Modifier.align(Alignment.CenterEnd).size(52.dp), color = C.raised, shape = CircleShape) {
            Icon("down", color = C.dim)
        }
    }
}

// ---------------------------------------------------------------- requests from elsewhere

private fun describe(p: Pending): String {
    val parts = ArrayList<String>()
    val job = p.job
    val change = p.change
    if (job != null) {
        parts += clock(job.durationS)
        if (job.mode != "manual") parts += MODES.first { it.first == job.mode }.second
        job.tempC?.let { parts += "$it °C" }
        job.speedLevel?.let { parts += "Stufe ${level(it)}" + if (job.reverse) " links" else "" }
    } else if (change != null) {
        change.durationS?.let { parts += clock(it) }
        change.tempC?.let { parts += if (it > 0) "$it °C" else "Heizung aus" }
        change.speedLevel?.let { parts += "Stufe ${level(it)}" }
        change.reverse?.let { parts += if (it) "Linkslauf" else "Rechtslauf" }
    }
    return parts.joinToString("  ·  ")
}

@Composable
private fun Confirm(panel: Panel) {
    var last by remember { mutableStateOf<Pending?>(null) } // stays readable while the sheet leaves
    panel.pending?.let { last = it }
    val p = last ?: return
    val verb = mapOf("start" to "möchte starten", "resume" to "möchte fortsetzen", "adjust" to "möchte ändern")
    val left by animateFloatAsState(((p.expiresAt - panel.now) / Control.PENDING_MS.toFloat()).coerceIn(0f, 1f), tween(1000, easing = LinearEasing), label = "left")
    Label("${p.source} ${verb[p.action]}", 20, Modifier.padding(top = 32.dp), C.dim)
    Label(describe(p).ifEmpty { "den pausierten Lauf" }, 40, Modifier.padding(top = 8.dp), lines = 2)
    Bar(left, C.dim, Modifier.padding(top = 24.dp))
    Row(Modifier.padding(top = 24.dp, bottom = 28.dp).fillMaxWidth().height(92.dp), Arrangement.spacedBy(12.dp)) {
        val yes = when (p.action) {
            "adjust" -> "Ändern"
            "resume" -> "Weiter"
            else -> "Starten"
        }
        Action("no", "Ablehnen", C.raised, C.text, Modifier.weight(1f).fillMaxHeight(), onClick = panel::reject)
        Action("yes", yes, C.ok, C.ink, Modifier.weight(1f).fillMaxHeight(), !panel.busy, panel::confirm)
    }
}

/** A notice sent from Home Assistant: it arrives from the top edge and leaves the same way. */
const val REST_FADE_MS = 1500

/** Nobody is in the kitchen: the picture goes dark slowly and comes back at once. */
@Composable
private fun Rest(panel: Panel) {
    val dark = animateFloatAsState(if (panel.asleep) 1f else 0f, tween(if (panel.asleep) REST_FADE_MS else 200, easing = LinearEasing), label = "rest")
    Box(Modifier.fillMaxSize().drawBehind { if (dark.value > 0f) drawRect(Color.Black, alpha = dark.value) })
}

@Composable
private fun Toast(panel: Panel, modifier: Modifier) {
    val notice = panel.notice
    var title by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    if (notice != null) {
        title = notice.title ?: "Home Assistant"
        text = notice.text
    }
    val shown by animateFloatAsState(if (notice != null) 1f else 0f, springOf(1f, 0.4f), label = "toast")
    if (shown < 0.01f) return
    Row(
        modifier
            .padding(20.dp)
            .graphicsLayer {
                translationY = (shown - 1f) * 200f
                alpha = shown.coerceIn(0f, 1f)
            }
            .fillMaxWidth()
            .glass(C.theme.solid, RoundedCornerShape(32.dp))
            .clickable(quiet, null) { panel.dismiss() }
            .padding(24.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.dp).background(C.accent, CircleShape))
        Column {
            Label(title, 16, color = C.dim, weight = FontWeight.Medium)
            Label(text, 24, lines = 4)
        }
    }
}

// ---------------------------------------------------------------- settings

@Composable
private fun ColumnScope.SettingsSheet(panel: Panel, grab: Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val focus = LocalFocusManager.current
    var core by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    LaunchedEffect(panel.settingsOpen) {
        core = app.core
        link = app.link
        focus.clearFocus() // puts the keyboard away with the sheet
    }
    val save = {
        app.configure(link, core)
        panel.refresh()
        panel.settingsOpen = false
    }
    Header("Einstellungen", "close-settings", grab) { panel.settingsOpen = false }
    Field("OpenCook-Server", core, "http://192.168.1.10:8080", "Bringt Rezepte und die Kacheln aus Home Assistant auf diesen Bildschirm") { core = it }
    Field("Anschluss zum Gerät", link, App.DEFAULT_LINK, "Die serielle Schnittstelle des Kochroboters") { link = it }
    Label(
        app.address()?.let { "Home Assistant erreicht den Kochroboter unter $it" } ?: "Kein Netzwerk",
        16, Modifier.padding(top = 24.dp), C.dim, lines = 2,
    )
    Action("save", "Speichern", C.accent, C.ink, Modifier.padding(top = 24.dp).fillMaxWidth().height(76.dp), onClick = save)
    Spacer(Modifier.weight(1f))
    Row(Modifier.padding(bottom = 28.dp).fillMaxWidth().height(64.dp), Arrangement.spacedBy(12.dp)) {
        val open = { intent: Intent -> runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        val small = Modifier.weight(1f).fillMaxHeight()
        // The way back: the maker's app, which takes over the serial port while it is in front.
        Target("stock", { open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(App.STOCK_APP)) }, small, color = C.raised) {
            Label("Original-App öffnen", 16, weight = FontWeight.Medium)
        }
        Target("system", { open(Intent(Settings.ACTION_SETTINGS)) }, small, color = C.raised) {
            Label("Android-Einstellungen", 16, weight = FontWeight.Medium)
        }
    }
}

@Composable
private fun Field(label: String, value: String, example: String, help: String, onChange: (String) -> Unit) {
    Label(label, 14, Modifier.padding(top = 20.dp, bottom = 8.dp), C.dim, FontWeight.Medium)
    BasicTextField(
        value,
        onChange,
        Modifier.fillMaxWidth().glass(C.low, RoundedCornerShape(24.dp)).padding(20.dp),
        textStyle = TextStyle(color = C.text, fontSize = 20.sp, fontFamily = Figtree),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        singleLine = true,
        cursorBrush = SolidColor(C.accent),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Label(example, 20, color = C.faint)
                inner()
            }
        },
    )
    Label(help, 14, Modifier.padding(top = 8.dp), C.faint, lines = 2)
}
