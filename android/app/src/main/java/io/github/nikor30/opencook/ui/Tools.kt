package io.github.nikor30.opencook.ui

import androidx.compose.runtime.MutableState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import java.io.File
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.nikor30.opencook.span
import io.github.nikor30.opencook.RecipeCard
import io.github.nikor30.opencook.Sony
import io.github.nikor30.opencook.RecipeDetail
import kotlin.math.abs
import kotlin.math.roundToInt

// The small sheets around cooking: the kitchen timer, eggs in the pot, the scale, music, radio, the door, the recipes.

// ---------------------------------------------------------------- timer and eggs

@Composable
fun ColumnScope.TimerSheet(panel: Panel, grab: Modifier) {
    var eggs by remember { mutableStateOf(false) }
    Header(if (eggs) "Eier kochen" else "Timer", "close-tool", grab) { panel.open(null) }
    Segments(listOf("Kurzzeitwecker", "Eier im Topf kochen"), if (eggs) 1 else 0, listOf("tab-timer", "tab-eggs")) { eggs = it == 1 }
    if (eggs) Eggs(panel) else Timer(panel)
}

@Composable
private fun ColumnScope.Timer(panel: Panel) {
    val left = panel.timerLeft
    val running = left != null
    val set = panel.timerSet
    val at = TIMER_STEPS.indices.minBy { abs(TIMER_STEPS[it] - set) } / (TIMER_STEPS.size - 1f)
    val lifted = panel.adjusting
    Box(Modifier.weight(1f).fillMaxWidth().then(spot("timer-dial", !running)).ringed("timer-dial", RoundedCornerShape(40.dp)), Alignment.Center) {
        Dial(
            Reading(
                label = panel.timerName.ifEmpty { if (running) "Noch" else "Zeit" },
                value = clock(left ?: set),
                sub = if (running) "von ${clock(set)}" else "",
                color = C.accent,
                fraction = if (left != null) left / set.toFloat() else at,
                at = at,
                turnable = !running,
                thumb = !running,
                lifted = lifted,
            ),
            Modifier.sizeIn(maxWidth = 520.dp, maxHeight = 520.dp),
            panel::timerFraction,
        )
    }
    How(panel, "stellt die Zeit", !running)
    Row(Modifier.fillMaxWidth().height(84.dp), Arrangement.spacedBy(12.dp)) {
        PRESETS.forEach { (name, seconds) ->
            val on = set == seconds && panel.timerName == name
            Choice("preset:$name", name, "${seconds / 60} min", on, !running || on, Modifier.weight(1f).fillMaxHeight()) { panel.timerPick(name, seconds) }
        }
    }
    val wide = Modifier.padding(top = 20.dp, bottom = 28.dp).fillMaxWidth().height(88.dp)
    if (running) {
        Action("timer-go", "Stopp", C.danger, Color.White, wide, onClick = panel::timerStop)
    } else {
        Action("timer-go", "Start", C.ok, C.ink, wide, onClick = panel::timerStart)
    }
}

/** One of a few options, with a second line that says what it means. */
@Composable
private fun Choice(id: String, name: String, detail: String, on: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Target(id, onClick, modifier.then(if (on) Modifier.border(2.dp, C.accent, shape) else Modifier), enabled, if (on) C.high else C.raised, shape) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Label(name, 18, weight = FontWeight.Medium)
            Label(detail, 14, color = C.dim)
        }
    }
}

@Composable
private fun ColumnScope.Eggs(panel: Panel) {
    Row(Modifier.padding(top = 20.dp).fillMaxWidth().height(84.dp), Arrangement.spacedBy(12.dp)) {
        EGGS.forEachIndexed { i, egg ->
            Choice("egg:$i", egg.name, "${egg.seconds / 60} min", panel.egg == i, true, Modifier.weight(1f).fillMaxHeight()) { panel.egg = i }
        }
    }
    val water = panel.weight
    val enough = water >= EGG_WATER_MIN_G
    Todo(1, "Wasser einfüllen", "Leeren Topf einsetzen und die Waage auf 0 stellen. Dann $EGG_WATER_G g Wasser einfüllen.", enough) {
        Bar(water / EGG_WATER_G.toFloat(), if (enough) C.ok else C.accent, Modifier.padding(top = 12.dp))
        Row(Modifier.padding(top = 12.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Label("${number(water)} von $EGG_WATER_G g", 24, Modifier.weight(1f), weight = FontWeight.Medium)
            Target("eggs-zero", panel::tare, Modifier.height(52.dp), panel.reachable && !panel.busy, shape = CircleShape) {
                Label("Waage auf 0", 16, Modifier.padding(horizontal = 20.dp), weight = FontWeight.Medium)
            }
        }
    }
    Todo(2, "Eier in den Garkorb legen", "Den Garkorb in den Topf hängen und den Deckel schließen.", false) {}
    Todo(3, "Starten", "Der Topf kocht das Wasser und meldet sich, wenn die Eier fertig sind. Danach kalt abschrecken.", false) {}
    Spacer(Modifier.weight(1f))
    val problem = panel.eggProblem
    Label(problem, 16, Modifier.fillMaxWidth().padding(bottom = 12.dp), C.dim, align = TextAlign.Center)
    val egg = EGGS[panel.egg]
    Action(
        "eggs-go", "Eier kochen  ·  ${egg.seconds / 60} min", C.ok, C.ink,
        Modifier.padding(bottom = 28.dp).fillMaxWidth().height(88.dp), problem.isEmpty() && !panel.busy, panel::startEggs,
    )
}

/** One thing to do by hand, with its number; the number turns into a tick once it is done. */
@Composable
private fun Todo(number: Int, title: String, text: String, done: Boolean, more: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.padding(top = 12.dp).fillMaxWidth().glass(C.low, RoundedCornerShape(28.dp)).padding(20.dp), Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(40.dp).background(if (done) C.ok else C.raised, CircleShape), Alignment.Center) {
            if (done) Icon("check", color = C.ink) else Label(number.toString(), 20, weight = FontWeight.SemiBold)
        }
        Column(Modifier.weight(1f)) {
            Label(title, 24, weight = FontWeight.Medium)
            Label(text, 16, color = C.dim, lines = 3)
            more()
        }
    }
}

/** The timer has run out: it rings until someone answers, by touch or with the knob. */
@Composable
fun AlarmSheet(panel: Panel) {
    var last by remember { mutableStateOf("") } // stays readable while the sheet leaves
    panel.alarm?.let { last = it }
    Label("Die Zeit ist um", 20, Modifier.padding(top = 32.dp), C.dim)
    Label(last, 56, Modifier.padding(top = 8.dp), weight = FontWeight.Medium)
    Action("alarm-ok", "OK", C.accent, C.ink, Modifier.padding(top = 24.dp, bottom = 28.dp).fillMaxWidth().height(92.dp), onClick = panel::timerStop)
}

// ---------------------------------------------------------------- scale

@Composable
fun ColumnScope.ScaleSheet(panel: Panel, grab: Modifier) {
    Header("Waage", "close-tool", grab) { panel.open(null) }
    Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
        // The digits show what was measured, as on any scale; the arc is the needle and moves between readings.
        val grams = panel.weight
        Dial(
            Reading(
                label = if (panel.reachable) "im Topf" else "Nicht verbunden",
                value = number(grams),
                sub = "Gramm",
                color = C.accent,
                fraction = (grams / 2000f).coerceIn(0f, 1f), // the arc is full at two kilos
                at = 0f,
                turnable = false,
                thumb = false,
            ),
            Modifier.sizeIn(maxWidth = 560.dp, maxHeight = 560.dp),
        ) {}
    }
    Label("Zutaten einfüllen – die Waage zählt mit", 16, Modifier.fillMaxWidth().padding(bottom = 20.dp), C.faint, align = TextAlign.Center)
    Action(
        "scale-zero", "Auf 0 stellen", C.accent, C.ink,
        Modifier.padding(bottom = 28.dp).fillMaxWidth().height(88.dp), panel.reachable && !panel.busy, panel::tare,
    )
}

// ---------------------------------------------------------------- music

@Composable
fun ColumnScope.MusicSheet(panel: Panel, grab: Modifier) {
    val player = panel.player
    Header(player?.name ?: "Musik", "close-tool", grab) { panel.open(null) }
    val playing = player != null && (panel.flipped[player.id] ?: player.active)
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon("speaker", color = if (playing) C.accent else C.dim, size = 72.dp)
        Label(player?.detail ?: if (player?.available == false) "Nicht erreichbar" else "Nichts läuft", 40, Modifier.padding(top = 24.dp), lines = 3, align = TextAlign.Center, weight = FontWeight.Medium)
        Label(if (playing) "läuft" else "Pause", 20, Modifier.padding(top = 8.dp), C.dim)
    }
    val can = player?.available == true
    Row(Modifier.fillMaxWidth().height(112.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Target("music-prev", { panel.media("previous") }, Modifier.weight(1f).height(88.dp), can, shape = CircleShape) { Icon("prev", size = 32.dp) }
        Target("music-play", { panel.media("play_pause") }, Modifier.weight(1.4f).fillMaxHeight(), can, C.accent, CircleShape) {
            Icon(if (playing) "pause" else "play", color = C.ink, size = 40.dp)
        }
        Target("music-next", { panel.media("next") }, Modifier.weight(1f).height(88.dp), can, shape = CircleShape) { Icon("skip", size = 32.dp) }
    }
    val volume = panel.volume
    val on = panel.ring && panel.focus == "music-volume"
    Row(
        Modifier.padding(top = 20.dp).fillMaxWidth().height(88.dp).then(spot("music-volume", volume != null))
            .glass(if (on) C.high else C.low, CircleShape).ringed("music-volume", CircleShape).padding(horizontal = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Target("music-quieter", { panel.volumeStep(-1) }, Modifier.size(64.dp), volume != null, shape = CircleShape) { Icon("minus") }
        Column(Modifier.weight(1f)) {
            Label(if (volume != null) "Lautstärke  ${(volume * 100).roundToInt()} %" else "Lautstärke hier nicht einstellbar", 16, color = C.dim)
            Bar(volume ?: 0f, C.accent, Modifier.padding(top = 8.dp))
        }
        Target("music-louder", { panel.volumeStep(1) }, Modifier.size(64.dp), volume != null, shape = CircleShape) { Icon("plus") }
    }
    Label(
        if (panel.adjusting) "Knopf drehen stellt die Lautstärke  ·  drücken geht weiter" else "",
        16, Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 28.dp), C.faint, align = TextAlign.Center,
    )
}

/** The volume between minus and plus; the knob turns it while it stands on "[sheet]-volume". */
@Composable
fun Volume(panel: Panel, sheet: String) {
    val radio = panel.radio
    val sony = panel.sony.takeIf { sheet == "sony" } // its page shows and sets its own volume, wherever the radio plays
    val step = { delta: Int -> if (sony != null) panel.sonyVolume(delta) else radio.volumeStep(delta) }
    val on = panel.ring && panel.focus == "$sheet-volume"
    Row(
        Modifier.padding(top = 20.dp).fillMaxWidth().height(88.dp).then(spot("$sheet-volume"))
            .glass(if (on) C.high else C.low, CircleShape).ringed("$sheet-volume", CircleShape).padding(horizontal = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Target("$sheet-quieter", { step(-1) }, Modifier.size(64.dp), shape = CircleShape) { Icon("minus") }
        Column(Modifier.weight(1f)) {
            Label("Lautstärke  ${if (sony != null) sony.volume ?: "–" else radio.levelText}", 16, color = C.dim)
            Bar(if (sony != null) (sony.volume ?: 0) / sony.volumeMax.toFloat() else radio.level, C.accent, Modifier.padding(top = 8.dp))
        }
        Target("$sheet-louder", { step(1) }, Modifier.size(64.dp), shape = CircleShape) { Icon("plus") }
    }
}

// ---------------------------------------------------------------- hi-fi

private val SOURCES = listOf(Sony.DAB to "DAB", Sony.FM to "FM", Sony.CD to "CD", Sony.USB to "USB", Sony.AUX to "AUX")

/** One of several to choose from; the chosen one is lit. */
@Composable
internal fun Choice(id: String, label: String, on: Boolean, modifier: Modifier, enabled: Boolean = true, tint: Color = C.accent, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Target(id, onClick, modifier.then(if (on) Modifier.border(2.dp, tint, shape) else Modifier), enabled, if (on) C.high else C.raised, shape) {
        Label(label, 18, Modifier.padding(horizontal = 8.dp), weight = FontWeight.Medium, lines = 2, align = TextAlign.Center)
    }
}

/**
 * A picture the owner put next to the app (files/dish/<name>.png, pushed there with adb): brand
 * marks and product photos do not belong in the repository.
 */
@Composable
fun own(name: String): ImageBitmap? {
    val context = LocalContext.current
    return remember(name) { BitmapFactory.decodeFile(File(context.filesDir, "dish/$name.png").path)?.asImageBitmap() }
}

private val PETROL = Color(0xFF009999) // the colour of the maker's name on the machine

/** When the next start may wait: seconds to what the button says. */
private val DELAYS = listOf(0 to "Sofort", 3600 to "in 1 h", 7200 to "2 h", 14400 to "4 h", 21600 to "6 h", 28800 to "8 h")

/** "heute", "gestern" or the date of [at]. */
private fun day(at: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val date = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    return when (java.time.temporal.ChronoUnit.DAYS.between(date, java.time.LocalDate.now(zone))) {
        0L -> "heute"
        1L -> "gestern"
        else -> "${date.dayOfMonth}.${date.monthValue}."
    }
}

/** One number about the machine; with [onClick] it is a button, and [on] marks it as chosen. */
internal class Fact(
    val icon: String, val caption: String, val value: String, val warn: Boolean = false, val share: Float? = null,
    val on: Boolean = false, val onClick: (() -> Unit)? = null,
)

@Composable
internal fun FactCell(id: String, fact: Fact, size: Int, modifier: Modifier, tint: Color = C.water) {
    val shape = RoundedCornerShape(20.dp)
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(fact.icon, color = if (fact.warn) C.danger else C.faint, size = 18.dp)
                Label(fact.caption, 14, color = C.dim)
            }
            Spacer(Modifier.weight(1f))
            Label(fact.value, size, color = if (fact.warn) C.danger else C.text, weight = FontWeight.Medium)
            fact.share?.let { Bar(it, tint, Modifier.padding(top = 6.dp)) }
        }
    }
    val click = fact.onClick
    if (click == null) {
        Box(modifier.glass(C.low, shape)) { content() }
    } else {
        Target(id, click, modifier.then(if (fact.on) Modifier.border(2.dp, tint, shape) else Modifier), color = if (fact.on) C.high else C.raised, shape = shape) { content() }
    }
}

/** [per] cells in a row, all of one size. */
@Composable
internal fun Grid(count: Int, per: Int = 3, height: Int = 72, cell: @Composable (Int, Modifier) -> Unit) {
    for (row in 0 until (count + per - 1) / per) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            for (i in row * per until (row + 1) * per) {
                if (i < count) cell(i, Modifier.weight(1f).height(height.dp)) else Box(Modifier.weight(1f))
            }
        }
    }
}

/**
 * The dishwasher: the machine and what it does, what it is short of, which program and extras
 * the next run gets and when it starts, and how the machine has been used. Its colour is blue,
 * so nobody takes its start button for the stove's.
 */
@Composable
fun ColumnScope.DishSheet(panel: Panel, grab: Modifier) {
    val dish = panel.home?.dish
    Header("Geschirrspüler", "close-tool", grab) { panel.open(null) }
    if (dish == null) {
        Label("Nicht erreichbar", 28, Modifier.weight(1f).fillMaxWidth().padding(top = 48.dp), C.dim, align = TextAlign.Center)
        return
    }
    val stats = dish.stats
    var pack by remember { mutableStateOf<Int?>(null) } // a new box of tabs is being counted in: how many
    Scroll(Modifier.weight(1f).fillMaxWidth(), arrange = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(216.dp).glass(C.low, RoundedCornerShape(28.dp)).padding(16.dp), Arrangement.spacedBy(20.dp)) {
            own("photo")?.let { Image(it, null, Modifier.fillMaxHeight().width(176.dp), contentScale = ContentScale.Fit) }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().height(24.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    val logo = own("logo")
                    if (logo != null) {
                        Image(logo, dish.brand, Modifier.fillMaxHeight(), contentScale = ContentScale.Fit)
                    } else {
                        Label(dish.brand?.uppercase() ?: "", 20, color = PETROL, weight = FontWeight.Bold)
                    }
                    dish.model?.let { Label(it, 14, color = C.faint) }
                }
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) {
                    Label(dish.text, 40, weight = FontWeight.Medium)
                    dish.left?.let { Label("noch $it", 24, Modifier.padding(bottom = 6.dp), weight = FontWeight.Medium) }
                }
                Label(listOfNotNull(dish.program, dish.phase, "Tür offen".takeIf { dish.doorOpen == true }).joinToString(" · "), 18, color = C.dim)
                dish.progress?.let { Bar(it, C.water, Modifier.padding(top = 12.dp)) }
            }
        }
        dish.notes.forEach { Label(it, 18, color = C.danger, weight = FontWeight.Medium) }

        // What it needs: salt, rinse aid, tabs, and its own care program, which is chosen right here.
        val care = dish.programs.firstOrNull { it.first.endsWith("machinecare") }
        val counted = pack
        if (counted != null) {
            Row(Modifier.fillMaxWidth().height(92.dp), Arrangement.spacedBy(12.dp)) {
                val small = Modifier.width(84.dp).fillMaxHeight()
                listOf(-10, -1).forEach { step ->
                    Target("dish-tabs$step", { pack = (counted + step).coerceAtLeast(1) }, small, shape = RoundedCornerShape(20.dp)) { Label("$step", 22, weight = FontWeight.Medium) }
                }
                Target("dish-tabs-set", { panel.wash("tabs", "$counted"); pack = null }, Modifier.weight(1f).fillMaxHeight(), color = C.water, shape = RoundedCornerShape(20.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Label("$counted Tabs", 24, color = C.ink, weight = FontWeight.Medium)
                        Label("Neue Packung eingefüllt", 14, color = C.ink.copy(alpha = 0.72f))
                    }
                }
                listOf(1, 10).forEach { step ->
                    Target("dish-tabs+$step", { pack = (counted + step).coerceAtMost(500) }, small, shape = RoundedCornerShape(20.dp)) { Label("+$step", 22, weight = FontWeight.Medium) }
                }
                Target("dish-tabs-no", { pack = null }, small, shape = RoundedCornerShape(20.dp)) { Icon("x", size = 24.dp) }
            }
        } else {
            val needs = dish.supplies.map { Fact(if (it.ok) "check" else "drop", it.name, it.text, warn = !it.ok) } + listOfNotNull(
                stats?.starts?.let {
                    val left = stats.tabsLeft
                    Fact("spark", "Tabs", if (left == null) "Zählen" else "noch $left", warn = left != null && left <= 5) { pack = stats.tabsPack ?: 60 }
                },
                dish.careIn?.let {
                    Fact("leaf", "Maschinenpflege", if (it > 0) "in $it Läufen" else "fällig", warn = it <= 0, on = care != null && care.first == dish.selected, onClick = care?.let { c -> { panel.wash("program", c.first) } })
                },
            )
            Grid(needs.size, per = 4, height = 92) { i, cell -> FactCell("dish-need$i", needs[i], 20, cell) }
        }

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
            Label("Programm", 16, color = C.dim)
            // What the chosen program will take, on the machine's own scale.
            Label(listOfNotNull(dish.energy?.let { "Energie $it %" }, dish.water?.let { "Wasser $it %" }).joinToString(" · "), 14, color = C.faint)
        }
        val programs = dish.programs - listOfNotNull(care).toSet()
        if (programs.isEmpty()) {
            Label(if (dish.running) "Läuft – wählen geht danach wieder." else "Am Gerät einschalten und Fernstart erlauben.", 18, color = C.faint)
        }
        Grid(programs.size) { i, cell ->
            val (id, name) = programs[i]
            Choice("dish-p$i", name, id == dish.selected, cell, tint = C.water) { panel.wash("program", id) }
        }
        Label("Extras", 16, Modifier.padding(top = 8.dp), C.dim)
        Grid(dish.options.size) { i, cell ->
            val option = dish.options[i]
            Choice("dish-o$i", option.name, option.on, cell, option.available, C.water) { panel.wash("option", option.id) }
        }
        dish.startIn?.let { wait ->
            Label("Start", 16, Modifier.padding(top = 8.dp), C.dim)
            Grid(DELAYS.size, per = DELAYS.size) { i, cell ->
                val (seconds, name) = DELAYS[i]
                Choice("dish-d$i", name, seconds == wait, cell, !dish.running, C.water) { panel.wash("delay", "$seconds") }
            }
        }

        if (stats != null) {
            Label("Statistik", 16, Modifier.padding(top = 8.dp), C.dim)
            val used = listOfNotNull(
                stats.starts?.let { Fact("check", "Starts gesamt", number(it)) },
                Fact("calendar", "Letzte 30 Tage", "${stats.monthRuns} ${if (stats.monthRuns == 1) "Lauf" else "Läufe"} · ${(stats.monthMin + 30) / 60} h"),
                Fact("star", "Meistens", stats.favourite ?: "–"),
                stats.energy?.let { Fact("bolt", "Ø Energie", "$it %", share = it / 100f) },
                stats.water?.let { Fact("drop", "Ø Wasser", "$it %", share = it / 100f) },
                stats.lastStart?.let { Fact("timer", "Letzter Lauf", listOfNotNull(day(it), stats.lastMin?.let(::span)).joinToString(" · ")) },
            )
            Grid(used.size, height = 92) { i, cell -> FactCell("dish-used$i", used[i], 22, cell) }
        }
    }
    // Stopping a run takes two touches: the first one only asks.
    var sure by remember { mutableStateOf(false) }
    LaunchedEffect(sure) {
        delay(4000)
        sure = false
    }
    Row(Modifier.padding(top = 12.dp, bottom = 28.dp).fillMaxWidth().height(88.dp), Arrangement.spacedBy(12.dp)) {
        Target("dish-power", { panel.wash("power") }, Modifier.weight(1f).fillMaxHeight(), dish.power != null && !dish.running, shape = CircleShape) {
            Label(if (dish.power == true) "Ausschalten" else "Einschalten", 20, weight = FontWeight.Medium)
        }
        if (dish.canAbort) {
            Target("dish-go", { if (sure) panel.wash("abort") else sure = true }, Modifier.weight(1.4f).fillMaxHeight(), shape = CircleShape) {
                Label(if (sure) "Wirklich abbrechen?" else "Abbrechen", 20, weight = FontWeight.Medium)
            }
        } else {
            val wait = dish.startIn ?: 0
            Target("dish-go", { panel.wash("start") }, Modifier.weight(1.4f).fillMaxHeight(), dish.canStart, C.water, CircleShape) {
                val go = when {
                    dish.doorOpen == true -> "Tür schließen" // the machine takes no start and reports no refill while it stands open
                    wait > 0 -> "In ${span(wait / 60)} starten"
                    else -> "Starten"
                }
                Label(go, 24, color = C.ink, weight = FontWeight.Medium)
            }
        }
    }
}

/**
 * The hi-fi the cooker plays on: its own sources next to the cooker's radio, the stored stations,
 * the disc, the sound and the way to switch it off.
 */
@Composable
fun ColumnScope.SonySheet(panel: Panel, grab: Modifier) {
    val sony = panel.sony
    val radio = panel.radio
    Header(radio.speaker ?: "Anlage", "close-tool", grab) { panel.open(null) }
    if (!sony.linked) {
        Label(
            if (radio.relinking) "Bluetooth startet neu, die Anlage meldet sich gleich." else "Die Anlage nimmt gerade keine Befehle an. Neu verbinden dauert etwa 20 Sekunden, das Radio setzt kurz aus.", 20,
            Modifier.weight(1f).fillMaxWidth().padding(top = 48.dp), C.dim, lines = 3, align = TextAlign.Center,
        )
        Row(Modifier.fillMaxWidth().padding(bottom = 28.dp).height(88.dp)) {
            Action("sony-reach", "Neu verbinden", C.accent, C.ink, Modifier.fillMaxSize(), !radio.relinking, radio::reach)
        }
        return
    }
    var view by remember { mutableStateOf("") } // "": what plays, "arrange": the places of the stations, "tone": the equalizer
    var picked by remember { mutableStateOf(0) } // the place a tap chose while arranging, from 1
    var full by remember { mutableStateOf(false) } // a swap found no free place to park a station on
    if (view == "arrange" && !sony.tuner || view == "tone" && sony.clearAudio == true) view = ""
    /** FM places carry a frequency until their station has played once and said its name. */
    fun called(station: String) = radio.fmNames[station] ?: station
    val wide = Modifier.fillMaxWidth().height(72.dp)
    Row(wide, Arrangement.spacedBy(8.dp)) {
        Choice("sony-source:radio", "Radio", sony.onBluetooth, Modifier.weight(1f).fillMaxHeight(), !sony.arranging) { if (!sony.onBluetooth) sony.bluetooth() }
        SOURCES.filter { it.first in sony.sources }.forEach { (id, name) ->
            Choice("sony-source:$name", name, sony.source == id, Modifier.weight(1f).fillMaxHeight(), !sony.arranging) {
                radio.stop() // the internet radio would play on unheard
                sony.source(id)
            }
        }
    }
    Row(Modifier.padding(vertical = 16.dp).fillMaxWidth().height(112.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        val name = SOURCES.firstOrNull { it.first == sony.source }?.second
        val art = if (sony.onBluetooth) radio.cover ?: radio.station?.let { radio.logos[it.name] } else sony.title?.let { radio.logos[it] }
        if (art != null) Art(art, Modifier.size(96.dp), 16.dp)
        Column(Modifier.weight(1f)) {
            Label(if (sony.onBluetooth) radio.station?.name ?: "Radio aus" else sony.title ?: name ?: "", 28, weight = FontWeight.Medium)
            Label(
                when {
                    sony.arranging -> "Speichert um – die Anlage springt dabei kurz durch die Sender."
                    view == "arrange" && full -> "Zum Tauschen braucht die Anlage einen freien Platz – alle sind belegt."
                    view == "arrange" -> "Zwei Sender antippen tauscht ihre Plätze. Einen Platz antippen und speichern legt den laufenden Sender dorthin."
                    sony.onBluetooth -> radio.title ?: ""
                    else -> listOfNotNull(sony.subtitle, sony.text).joinToString("  ·  ")
                },
                18, Modifier.padding(top = 4.dp), C.dim, lines = 2,
            )
        }
    }
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        when {
            view == "tone" -> Tone(sony, panel)
            sony.tuner -> {
                LaunchedEffect(sony.source) {
                    delay(3000) // it reads them itself once the tuner is on air; this is for a tuner that was on before the hi-fi dialled in
                    if (sony.presets.isEmpty()) sony.readPresets()
                }
                LaunchedEffect(sony.presets, sony.title, radio.fmNames.size) {
                    radio.wantLogos((sony.presets.filterNotNull().map(::called) + listOfNotNull(sony.title)).filterNot { it.endsWith("MHz") })
                }
                LaunchedEffect(sony.source, sony.preset, sony.title) {
                    val heard = sony.title ?: return@LaunchedEffect
                    if (sony.source != Sony.FM) return@LaunchedEffect
                    delay(4000) // a name still standing from the station before is gone by then
                    sony.presets.getOrNull(sony.preset - 1)?.let { radio.learn(it, heard) }
                }
                val places = sony.presets.withIndex().toList()
                val stored = places.filter { it.value != null }
                if (stored.isEmpty()) Label("Liest die gespeicherten Sender …", 16, Modifier.fillMaxWidth().padding(top = 32.dp), C.faint, align = TextAlign.Center)
                else if (view == "arrange") places.chunked(4).forEach { row ->
                    Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        row.forEach { (at, station) ->
                            val place = at + 1
                            Choice("sony-place:$place", "$place  ${station?.let(::called) ?: "frei"}", picked == place, Modifier.weight(1f).fillMaxHeight(), !sony.arranging) {
                                val first = sony.presets.getOrNull(picked - 1)
                                when {
                                    picked == place -> picked = 0
                                    first != null && station != null -> {
                                        full = !sony.swap(picked, place)
                                        picked = 0
                                    }
                                    else -> picked = place
                                }
                                if (picked != 0) full = false
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                else stored.chunked(3).forEach { row ->
                    Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        row.forEach { (at, station) ->
                            val on = sony.place == at + 1
                            val shape = RoundedCornerShape(24.dp)
                            Target(
                                "sony-preset:${at + 1}", { sony.preset(at + 1) },
                                Modifier.weight(1f).fillMaxHeight().then(if (on) Modifier.border(2.dp, C.accent, shape) else Modifier),
                                !sony.arranging, if (on) C.high else C.raised, shape,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    radio.logos[called(station!!)]?.let { Art(it, Modifier.weight(1f, fill = false).sizeIn(maxWidth = 56.dp, maxHeight = 56.dp).aspectRatio(1f), 12.dp) }
                                    Label(called(station), 16, Modifier.padding(top = 6.dp, start = 6.dp, end = 6.dp), weight = FontWeight.Medium)
                                }
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            sony.disc -> Row(Modifier.fillMaxWidth().height(120.dp), Arrangement.spacedBy(8.dp)) {
                val key = Modifier.weight(1f).fillMaxHeight()
                Target("sony-previous", { sony.key(Sony.Key.PREVIOUS) }, key) { Icon("prev", size = 40.dp) }
                if (sony.playing == true) Target("sony-pause", { sony.key(Sony.Key.PAUSE) }, key) { Icon("pause", size = 40.dp) }
                else Target("sony-play", { sony.key(Sony.Key.PLAY) }, key, color = C.high) { Icon("play", size = 40.dp) }
                Action("sony-stop", "Stopp", C.raised, C.text, key) { sony.key(Sony.Key.STOP) }
                Target("sony-next", { sony.key(Sony.Key.NEXT) }, key) { Icon("skip", size = 40.dp) }
            }
        }
    }
    if (sony.tuner && view != "tone") Row(wide.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
        val key = Modifier.weight(1f).fillMaxHeight()
        Target("sony-previous", { sony.key(Sony.Key.PREVIOUS) }, key, !sony.arranging) { Icon("prev") }
        Choice("sony-seek-down", "Suche −", false, key, !sony.arranging) { sony.key(Sony.Key.SEEK_DOWN) }
        Choice("sony-seek-up", "Suche +", false, key, !sony.arranging) { sony.key(Sony.Key.SEEK_UP) }
        Target("sony-next", { sony.key(Sony.Key.NEXT) }, key, !sony.arranging) { Icon("skip") }
        Choice("sony-arrange", "Ordnen", view == "arrange", key, !sony.arranging) {
            view = if (view == "arrange") "" else "arrange"
            picked = 0
        }
    }
    Row(wide.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
        val item = Modifier.weight(1f).fillMaxHeight()
        if (view == "arrange") {
            val playing = sony.title ?: sony.subtitle ?: "Laufenden Sender"
            Choice("sony-store", if (picked == 0) "Platz wählen, um $playing dort zu speichern" else "$playing auf Platz $picked speichern", false, Modifier.weight(3f).fillMaxHeight(), picked != 0 && !sony.arranging) {
                sony.store(picked)
                picked = 0
            }
            Choice("sony-arranged", "Fertig", false, item, !sony.arranging) { view = "" }
            return@Row
        }
        val auto = sony.clearAudio == true
        Choice("sony-clear", "ClearAudio+", auto, item) { sony.clearAudio(!auto) }
        // While the hi-fi picks the sound itself, its equalizer rests.
        Choice("sony-eq", sony.eq?.let { Sony.EQ[it] } ?: "Klang", view == "tone", item, !auto) {
            view = if (view == "tone") "" else "tone"
            panel.stand(if (view == "tone") "sony-band:0" else "sony-volume") // the knob sets the curve, band by band
        }
        Choice("sony-wide", "Weites Stereo", sony.wide == true, item) { sony.wide(sony.wide != true) }
        val sleep = sony.sleep ?: 0
        Choice("sony-sleep", if (sleep == 0) "Schlummern" else "Aus in $sleep min", sleep != 0, item) { sony.sleep(if (sleep == 0) 90 else sleep - 10) }
    }
    Volume(panel, "sony")
    Action("sony-off", "Anlage ausschalten", C.raised, C.text, Modifier.padding(top = 12.dp, bottom = 28.dp).fillMaxWidth().height(64.dp)) {
        radio.stop()
        sony.off()
        panel.open(null)
    }
}

/** The equalizer: its presets, and the five bands of the own curve, each one a value for the knob. */
@Composable
private fun ColumnScope.Tone(sony: Sony, panel: Panel) {
    Sony.EQ.withIndex().chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth().height(64.dp), Arrangement.spacedBy(8.dp)) {
            row.forEach { (at, name) -> Choice("sony-eq:$at", name, sony.eq == at, Modifier.weight(1f).fillMaxHeight()) { sony.eq(at) } }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    if (sony.eq != Sony.EQ.lastIndex || sony.curve.isEmpty()) {
        Label("„${Sony.EQ.last()}“ ist die Kurve zum Selbsteinstellen.", 16, Modifier.fillMaxWidth().padding(top = 24.dp), C.faint, align = TextAlign.Center)
        return
    }
    sony.curve.forEachIndexed { band, level ->
        val id = "sony-band:$band"
        val hz = Sony.BANDS.getOrNull(band)?.let { if (it >= 1000) "${it / 1000.0} kHz".replace(".0 ", " ").replace('.', ',') else "$it Hz" } ?: ""
        Row(
            Modifier.fillMaxWidth().weight(1f).then(spot(id)).glass(if (panel.ring && panel.focus == id) C.high else C.low, CircleShape).ringed(id, CircleShape).padding(horizontal = 8.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Target("sony-band-down:$band", { sony.curve(band, level - 1) }, Modifier.size(52.dp), shape = CircleShape) { Icon("minus") }
            Column(Modifier.weight(1f)) {
                Label("$hz  ${if (level > 0) "+$level" else "$level"}", 16, color = C.dim)
                Bar((level + Sony.CURVE_MAX) / (2f * Sony.CURVE_MAX), C.accent, Modifier.padding(top = 6.dp))
            }
            Target("sony-band-up:$band", { sony.curve(band, level + 1) }, Modifier.size(52.dp), shape = CircleShape) { Icon("plus") }
        }
    }
}

/** A cover or a logo; while there is none, a quiet speaker in its place. */
@Composable
fun Art(picture: ImageBitmap?, modifier: Modifier, corner: Dp) {
    val shape = RoundedCornerShape(corner)
    if (picture != null) {
        Image(picture, null, modifier.clip(shape), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium) // logos are kept large and shown small
    } else {
        Box(modifier.background(C.low, shape), Alignment.Center) { Icon("speaker", color = C.faint) }
    }
}

// ---------------------------------------------------------------- door

/** The camera at the door. It comes up by itself when the bell rings. */
@Composable
fun DoorSheet(panel: Panel) {
    val door = panel.home?.door
    Label(door?.name ?: "Tür", 20, Modifier.padding(top = 32.dp), C.dim)
    Label(if (door?.ringing == true) "Es hat geklingelt" else "Blick vor die Tür", 40, Modifier.padding(top = 8.dp), weight = FontWeight.Medium)
    val frame = Modifier.padding(top = 20.dp).fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(24.dp))
    val picture = panel.doorImage
    if (picture != null) {
        Image(picture, "Bild der Kamera", frame, contentScale = ContentScale.Crop)
    } else {
        Box(frame.background(C.raised), Alignment.Center) { Label("Das Bild wird geholt …", 20, color = C.dim) }
    }
    Action("door-close", "Schließen", C.raised, C.text, Modifier.padding(top = 24.dp, bottom = 28.dp).fillMaxWidth().height(88.dp), onClick = panel::closeDoor)
}

// ---------------------------------------------------------------- recipes

private val CARD_HEIGHT = 252.dp
private const val KNOB_SCROLL_PX = 220f // one notch of the knob while reading a recipe

fun about(card: RecipeCard) = listOfNotNull(
    if (card.minutes > 0) "${card.minutes} min" else null,
    card.servings?.let { if (it == 1) "1 Portion" else "$it Portionen" },
    if (card.steps == 1) "1 Schritt" else "${card.steps} Schritte",
).joinToString("  ·  ")

/** The household's own recipes from the OpenCook server: pick one, read it, cook it step by step. */
@Composable
fun ColumnScope.RecipesSheet(panel: Panel, grab: Modifier) {
    val open = panel.recipe
    Header(open?.card?.title ?: "Rezepte", "close-tool", grab) { panel.open(null) }
    // Kept here, so that the way back from a recipe leads to the same list.
    val query = remember { mutableStateOf("") }
    val shelf = remember { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    if (open != null) RecipePage(panel, open) else RecipeList(panel, query, shelf, scroll)
}

@Composable
private fun ColumnScope.RecipeList(panel: Panel, find: MutableState<String>, pick: MutableState<String?>, scroll: ScrollState) {
    val fav = panel.favorites.orEmpty()
    var query by find
    var shelf by pick // a category, "★" for favourites, null for all
    val all = panel.recipes
    val cards = all?.filter { c ->
        (shelf == null || (shelf == "★" && c.id in fav) || shelf in c.categories) &&
            (query.isBlank() || query.trim().split(" ").all { w -> c.title.contains(w, true) || (c.categories + c.tags).any { it.contains(w, true) } })
    }?.sortedByDescending { it.id in fav } // the person's favourites first
    if (all != null && all.size > 4) {
        BasicTextField(
            query, { query = it },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).glass(C.low, RoundedCornerShape(24.dp)).padding(20.dp),
            textStyle = TextStyle(color = C.text, fontSize = 20.sp, fontFamily = Figtree),
            singleLine = true,
            cursorBrush = SolidColor(C.accent),
            decorationBox = { inner -> Box { if (query.isEmpty()) Label("Suchen: Titel, Kategorie, Schlagwort", 20, color = C.faint); inner() } },
        )
        val shelves = listOf<String?>(null) + listOfNotNull("★".takeIf { fav.isNotEmpty() }) + all.flatMap { it.categories }.distinct().sorted()
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            shelves.forEach { name ->
                val on = shelf == name
                Target("shelf-${name ?: "all"}", { shelf = name }, Modifier.height(52.dp), color = if (on) C.high else C.raised, shape = CircleShape) {
                    Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        if (name == "★") Icon("star", color = C.accent, size = 20.dp)
                        Label(when (name) { null -> "Alle"; "★" -> "Favoriten"; else -> name }, 18, weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }
    }
    if (panel.profiles.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(12.dp)) {
            panel.profiles.forEach { p ->
                val on = p.user == panel.profile
                Target("profile-${p.user}", { panel.pickProfile(p.user) }, Modifier.weight(1f).height(60.dp), color = if (on) C.high else C.raised, shape = CircleShape) {
                    Label(p.name, 20, weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
    val running = panel.step?.takeIf { !it.finished }
    if (running != null) {
        Row(
            Modifier.padding(bottom = 12.dp).fillMaxWidth().glass(C.low, RoundedCornerShape(28.dp)).padding(16.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Label("Wird gerade gekocht", 14, color = C.dim)
                Label("${running.recipe}  ·  Schritt ${running.index + 1} von ${running.count}", 20, weight = FontWeight.Medium)
            }
            Target("recipe-end", panel::endRecipe, Modifier.height(56.dp), shape = CircleShape) {
                Label("Beenden", 16, Modifier.padding(horizontal = 24.dp), weight = FontWeight.Medium)
            }
        }
    }
    val problem = panel.recipeProblem
    when {
        cards == null -> Note("Die Rezepte werden geholt …")
        cards.isEmpty() && !all.isNullOrEmpty() -> Note("Nichts gefunden.")
        cards.isEmpty() -> Note(problem ?: "Noch keine Rezepte. Neue Rezepte legst du im Browser am OpenCook-Server an.")
        else -> {
            Scroll(Modifier.weight(1f).fillMaxWidth(), scroll, Arrangement.spacedBy(12.dp)) {
                cards.chunked(2).forEachIndexed { row, pair ->
                    Row(Modifier.fillMaxWidth().height(CARD_HEIGHT), Arrangement.spacedBy(12.dp)) {
                        pair.forEachIndexed { i, card -> Card(panel, "recipe:${row * 2 + i}", card, Modifier.weight(1f).fillMaxHeight()) }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            Label(
                if (panel.ring) "Knopf drehen wählt  ·  drücken öffnet das Rezept" else "Rezept antippen oder den Knopf drehen",
                16, Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 28.dp), C.faint, align = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ColumnScope.Note(text: String) {
    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 40.dp), Alignment.Center) {
        Label(text, 24, color = C.dim, lines = 4, align = TextAlign.Center)
    }
}

@Composable
private fun Card(panel: Panel, id: String, card: RecipeCard, modifier: Modifier) {
    val shape = RoundedCornerShape(28.dp)
    Target(id, { panel.showRecipe(card) }, modifier, shape = shape, align = Alignment.TopStart) {
        Column {
            val frame = Modifier.fillMaxWidth().height(156.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            val picture = panel.pictures[card.id]
            if (picture != null) {
                Image(picture, null, frame, contentScale = ContentScale.Crop)
            } else {
                Box(frame.background(C.low), Alignment.Center) { Icon("recipes", color = C.faint, size = 56.dp) }
            }
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), Arrangement.spacedBy(8.dp)) {
                if (panel.favorites?.contains(card.id) == true) Icon("star", Modifier.padding(top = 2.dp), C.accent, 20.dp)
                Label(card.title, 20, weight = FontWeight.Medium, lines = 2)
            }
            Label(about(card), 14, Modifier.padding(horizontal = 16.dp), C.dim)
        }
    }
}

@Composable
private fun ColumnScope.RecipePage(panel: Panel, recipe: RecipeDetail) {
    val scroll = rememberScrollState()
    var turned by remember { mutableIntStateOf(panel.recipeTurn) }
    LaunchedEffect(panel.recipeTurn) {
        val by = panel.recipeTurn - turned
        turned = panel.recipeTurn
        if (by != 0) scroll.animateScrollBy(by * KNOB_SCROLL_PX)
    }
    Scroll(Modifier.weight(1f).fillMaxWidth().then(spot("recipe-text")).ringed("recipe-text", RoundedCornerShape(28.dp)), scroll) {
        panel.pictures[recipe.card.id]?.let {
            Image(it, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(28.dp)), contentScale = ContentScale.Crop)
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(about(recipe.card), 16, Modifier.weight(1f), C.dim)
            val fav = panel.favorites
            if (fav != null) {
                val on = recipe.card.id in fav
                val who = panel.profiles.firstOrNull { it.user == panel.profile }?.name.orEmpty()
                Target("recipe-favorite", { panel.toggleFavorite(recipe.card.id) }, Modifier.height(56.dp), color = if (on) C.high else C.raised, shape = CircleShape) {
                    Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Icon("star", color = if (on) C.accent else C.faint, size = 20.dp)
                        Label(if (on) "Favorit von $who" else "Favorit für $who", 18)
                    }
                }
            }
        }
        panel.warnings(recipe.ingredients).forEach { w ->
            Label("Achtung – $w", 20, Modifier.padding(top = 12.dp).fillMaxWidth().glass(C.low, RoundedCornerShape(20.dp)).padding(16.dp), C.danger, FontWeight.SemiBold, lines = 2)
        }
        if (recipe.ingredients.isNotEmpty()) {
            Label("Zutaten", 24, Modifier.padding(top = 20.dp, start = 4.dp, bottom = 8.dp), weight = FontWeight.Medium)
            // With a shopping list in Home Assistant, a touch ticks what is missing at home.
            val shop = panel.home?.shopping == true
            val picked = remember(recipe) { mutableStateListOf<String>() }
            Column(Modifier.fillMaxWidth().glass(C.low, RoundedCornerShape(28.dp)).padding(horizontal = 20.dp, vertical = 12.dp)) {
                recipe.ingredients.forEach { item ->
                    if (!shop) return@forEach Label(item, 20, Modifier.padding(vertical = 4.dp), lines = 2)
                    val on = item in picked
                    Row(
                        Modifier.fillMaxWidth().clickable { if (on) picked.remove(item) else picked.add(item); panel.shopSaid = null }.padding(vertical = 6.dp),
                        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(32.dp).background(if (on) C.accent else C.raised, CircleShape), Alignment.Center) {
                            if (on) Icon("check", color = C.ink, size = 20.dp)
                        }
                        Label(item, 20, Modifier.weight(1f), lines = 2)
                    }
                }
            }
            if (shop) {
                val label = panel.shopSaid ?: if (picked.isEmpty()) "Alles auf die Einkaufsliste" else "${picked.size} auf die Einkaufsliste"
                Action("recipe-shop", label, C.raised, C.text, Modifier.padding(top = 12.dp).fillMaxWidth().height(76.dp), panel.shopSaid == null) {
                    panel.shop(picked.toList().ifEmpty { recipe.ingredients })
                    picked.clear()
                }
            }
        }
        Label("Zubereitung", 24, Modifier.padding(top = 20.dp, start = 4.dp, bottom = 8.dp), weight = FontWeight.Medium)
        recipe.steps.forEachIndexed { i, text ->
            Row(Modifier.padding(bottom = 12.dp).fillMaxWidth().glass(C.low, RoundedCornerShape(28.dp)).padding(20.dp), Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(40.dp).background(C.raised, CircleShape), Alignment.Center) { Label("${i + 1}", 20, weight = FontWeight.SemiBold) }
                Label(text, 20, Modifier.weight(1f), lines = 12)
            }
        }
    }
    val running = panel.step?.takeIf { !it.finished }
    val problem = panel.recipeProblem ?: running?.let { "Gerade wird „${it.recipe}“ gekocht." }
    Label(
        problem ?: if (panel.adjusting) "Knopf drehen blättert  ·  drücken geht zu „Kochen“" else "Der Topf führt dich Schritt für Schritt durch das Rezept",
        16, Modifier.fillMaxWidth().padding(vertical = 12.dp), if (problem != null) C.text else C.faint, lines = 3, align = TextAlign.Center,
    )
    Row(Modifier.padding(bottom = 28.dp).fillMaxWidth().height(88.dp), Arrangement.spacedBy(12.dp)) {
        Action("recipe-back", "Zurück", C.raised, C.text, Modifier.weight(1f).fillMaxHeight()) { panel.recipe = null }
        Action("recipe-cook", "Kochen", C.ok, C.ink, Modifier.weight(1.6f).fillMaxHeight(), running == null && recipe.problems.isEmpty(), panel::cookRecipe)
    }
}
