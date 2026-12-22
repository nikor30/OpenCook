package io.github.nikor30.opencook.ui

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import io.github.nikor30.opencook.RecipeCard
import io.github.nikor30.opencook.RecipeStep
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import io.github.nikor30.opencook.Dish
import io.github.nikor30.opencook.Fridge
import io.github.nikor30.opencook.Tile
import io.github.nikor30.opencook.driver.Control
import io.github.nikor30.opencook.driver.HOT_TEMP_C
import io.github.nikor30.opencook.driver.INSERT_MAX_SPEED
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
fun faultText(fault: Int) = FAULTS[fault] ?: "Das Gerät meldet Fehler $fault"
private val TOGGLES = setOf("light", "switch", "fan", "input_boolean", "humidifier")
private val quiet = MutableInteractionSource()
private val LIT = Color(0xFFE07A00) // amber that still reads on a lit tile

@Composable
fun PanelScreen(panel: Panel) {
    val cook = remember { Animatable(1f) }
    val settings = remember { Animatable(1f) }
    val tools = remember { Animatable(1f) }
    val confirm = remember { Animatable(1f) }
    val alarm = remember { Animatable(1f) }
    val door = remember { Animatable(1f) }
    val pinShown = remember { Animatable(1f) }
    CompositionLocalProvider(LocalPanel provides panel) {
        // The room warms with the pot.
        val heat by animateFloatAsState(panel.heat, tween(1200), label = "heat")
        Box(Modifier.fillMaxSize().drawBehind { backdrop(heat) }) {
            // The home screen steps back and fades as a sheet comes up, 1:1 with the sheet.
            val covered by remember { derivedStateOf { minOf(cook.value, settings.value, tools.value) < 0.001f || panel.guide != null } }
            CompositionLocalProvider(LocalLive provides (!covered && !panel.asleep)) {
                Icing(panel)
                Sky(panel)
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
            Sheet(tool, panel.tool != null, tools, tall, { panel.open(null) }, own = if (tool == "hoto") SLATE else null) {
                when (tool) {
                    "scale" -> ScaleSheet(panel, it)
                    "hoto" -> HotoSheet(panel, it)
                    "music" -> MusicSheet(panel, it)
                    "radio" -> RadioSheet(panel, it)
                    "sony" -> SonySheet(panel, it)
                    "recipes" -> RecipesSheet(panel, it)
                    "smart" -> SmartSheet(panel, it)
                    "dish" -> DishSheet(panel, it)
                    "fridge" -> FridgeSheet(panel, it)
                    else -> TimerSheet(panel, it)
                }
            }
            // Guided cooking takes the whole screen; only what asks for an answer comes over it.
            panel.guide?.let { GuideScreen(panel, it) }
            // What asks for an answer covers everything else: the door, a timer that rings, a request from elsewhere.
            val asked = panel.pending != null
            val pin = panel.pinAsk != null
            val modal = asked || pin || panel.alarm != null || panel.doorOpen
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { alpha = 0.6f * (1f - minOf(confirm.value, alarm.value, door.value, pinShown.value)).coerceIn(0f, 1f) }
                    .background(Color.Black)
                    .then(if (modal) Modifier.clickable(quiet, null) {} else Modifier),
            )
            val low = Modifier.align(Alignment.BottomCenter)
            Sheet("door", panel.doorOpen, door, low, solid = true) { DoorSheet(panel) }
            Sheet("alarm", panel.alarm != null, alarm, low, solid = true) { AlarmSheet(panel) }
            Sheet("confirm", asked, confirm, low, solid = true) { Confirm(panel) }
            Sheet("pin", pin, pinShown, low, solid = true) { PinPad(panel) }
            Alerts(panel, Modifier.align(Alignment.TopCenter))
            Toast(panel, Modifier.align(Alignment.TopCenter))
            Rest(panel)
        }
    }
}

// ---------------------------------------------------------------- standby

/** One tile on the home screen: [wide] of three columns and [high] rows. */
private class Cell(val id: String, val wide: Int = 1, val high: Int = 1, val content: @Composable (Modifier) -> Unit)

@Composable
private fun Home(panel: Panel, modifier: Modifier) {
    val home = panel.home
    val tiles = home?.tiles.orEmpty()
    val step = panel.step?.takeIf { !it.finished }
    val off = panel.hidden // switched off in the settings
    val recipes = panel.serverSet && "recipes" !in off
    val planned = panel.planned?.second
    val all = panel.recipes
    // What there is to eat: today's plan first, then every recipe with a photo.
    val food = remember(all, planned, recipes) {
        val shown = all.orEmpty().filter { it.image && it !== planned }
        if (recipes && shown.isNotEmpty()) listOfNotNull(planned) + shown else emptyList()
    }
    val dish = home?.dish?.takeIf { "dish" !in off }
    val cells = buildList {
        // Food first and large, then what the cooker does itself, then the house.
        if (food.isNotEmpty()) add(Cell("recipes", 3, 2) { FoodTile(panel, food, it) })
        // The dishwasher at work is news and gets a row of its own; at rest it is one of the appliances below.
        if (dish?.busy == true) add(Cell("dish", 3) { DishTile(panel, dish, it) })
        if ("radio" !in off) add(Cell("radio", 2) { RadioTile(panel, it) })
        if ("timer" !in off) add(Cell("timer") { TimerTile(panel, it) })
        if ("scale" !in off) add(Cell("scale") { ScaleTile(panel, it) })
        if ("hoto" !in off && panel.hoto.known) add(Cell("hoto") { HotoTile(panel, it) })
        if (recipes && food.isEmpty()) add(Cell("recipes") { RecipesTile(panel, it) })
        if ("smart" !in off) add(Cell("smart") { SmartTile(panel, it) })
        if ("door" !in off) home?.door?.let { door -> add(Cell("door") { DoorTile(panel, door.name, it) }) }
        if ("fridge" !in off) home?.fridge?.let { fridge -> add(Cell("fridge") { FridgeTile(panel, fridge, it) }) }
        tiles.forEach { tile -> add(Cell(tile.id) { TileCard(panel, tile, it) }) }
        if (dish?.busy == false) add(Cell("dish") { DishTile(panel, dish, it) })
    }
    val places = pack(cells.map { it.wide to it.high })
    val rows = cells.indices.maxOfOrNull { places[it].second + cells[it].high } ?: 0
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
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp)) {
            Layout({ cells.forEach { cell -> key(cell.id) { Box(Modifier.glide(), propagateMinConstraints = true) { cell.content(Modifier) } } } }) { boxes, limits ->
                val gap = 12.dp.roundToPx()
                val wide = (limits.maxWidth - 2 * gap) / 3
                // All of the tiles fit: the more there are, the flatter they get; a few grow a little to fill the screen.
                val high = minOf(152.dp.roundToPx(), (limits.maxHeight - gap * (rows - 1)) / maxOf(rows, 1))
                val sized = boxes.mapIndexed { i, box -> box.measure(Constraints.fixed(cells[i].wide * (wide + gap) - gap, cells[i].high * (high + gap) - gap)) }
                layout(limits.maxWidth, limits.maxHeight) {
                    sized.forEachIndexed { i, it -> it.place(places[i].first * (wide + gap), places[i].second * (high + gap)) }
                }
            }
            if (home == null) {
                val text = if (panel.serverSet) "Der OpenCook-Server antwortet nicht" else "Mit einem OpenCook-Server stehen hier Licht, Musik und Rezepte"
                Label(text, 16, Modifier.align(Alignment.BottomCenter).fillMaxWidth(), C.faint, lines = 2, align = TextAlign.Center)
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

private const val FOOD_TURN_MS = 5 * 60_000L // left alone, the photo on the home screen changes this often

/**
 * Food first: the household's recipes as photos to leaf through. The pages follow the finger, a
 * flick throws them one on, a touch opens the recipe. The next page shows a sliver at the edge.
 */
@Composable
private fun FoodTile(panel: Panel, cards: List<RecipeCard>, modifier: Modifier) {
    val live = LocalLive.current
    val scope = rememberCoroutineScope()
    val x = remember { Animatable(0f) } // where the pages are, in pages; at 0 the middle one fills the tile
    var at by remember { mutableIntStateOf(0) } // the page in the middle
    var raw by remember { mutableFloatStateOf(0f) } // where the finger has the pages
    var pitch by remember { mutableFloatStateOf(1f) } // one page and the gap to the next, in pixels
    val gap = with(LocalDensity.current) { 12.dp.toPx() }
    val many = cards.size > 1
    val planned = panel.planned?.second

    suspend fun turn(by: Int, speed: Float = 0f) {
        x.animateTo(-by.toFloat(), springOf(1f, 0.45f), speed) // from wherever they are, at the finger's speed
        at += by
        x.snapTo(x.value + by)
    }
    // A meal planned for today stays in front; otherwise a page turns by itself now and then.
    LaunchedEffect(live, many, planned) {
        while (live && many && planned == null) {
            delay(FOOD_TURN_MS)
            if (!x.isRunning) turn(1)
        }
    }
    val drag = rememberDraggableState { delta ->
        raw += delta / pitch
        // Past half a page the neighbour becomes the middle one, so there is always a page on either side.
        if (raw > 0.5f) { raw -= 1f; at -= 1 } else if (raw < -0.5f) { raw += 1f; at += 1 }
        val to = raw
        scope.launch { x.snapTo(to) }
    }
    Box(
        modifier.onSizeChanged { pitch = it.width + gap }.draggable(
            drag, Orientation.Horizontal, enabled = many,
            onDragStarted = { raw = x.value },
            onDragStopped = { velocity ->
                val speed = velocity / pitch
                turn(-(raw + project(speed)).roundToInt().coerceIn(-1, 1), speed) // where the flick was heading, one page at most
            },
        ),
    ) {
        for (slot in if (many) -1..1 else 0..0) {
            val page = at + slot
            key(page) {
                FoodPage(
                    panel, cards[Math.floorMod(page, cards.size)], slot,
                    Modifier.fillMaxSize().graphicsLayer { translationX = ((slot + x.value) * pitch).roundToInt().toFloat() },
                ) { scope.launch { turn(slot) } }
            }
        }
    }
}

@Composable
private fun FoodPage(panel: Panel, card: RecipeCard, slot: Int, modifier: Modifier, turn: () -> Unit) {
    LaunchedEffect(card.id) { panel.want(card) }
    val picture = panel.pictures[card.id]
    val middle = slot == 0
    val text = if (picture != null) Color.White else C.text // on the photo's shaded foot, or on plain glass until it is there
    val today = card === panel.planned?.second
    // A page at the edge turns to itself; only the middle one is a place for the knob.
    Target(if (middle) "tile:recipes" else "food:$slot", { if (middle) panel.openCard(card) else turn() }, modifier, knob = middle, align = Alignment.BottomStart) {
        Photo(picture, Modifier.matchParentSize(), 28.dp, shade = true)
        Row(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(16.dp), Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                val start = panel.startAt(card).coerceAtLeast(0)
                val plan = if (today) "Heute geplant  ·  ab ${start / 60}:${"%02d".format(start % 60)}  ·  " else ""
                Label(plan + about(card), 16, color = text.copy(alpha = 0.82f), weight = FontWeight.Medium)
                Label(card.title, 32, color = text, weight = FontWeight.Medium, lines = 2)
            }
            Target("food-all", panel::openRecipes, Modifier.height(48.dp), color = if (picture != null) Color.White.copy(alpha = 0.24f) else C.raised, shape = CircleShape, knob = middle, host = "tile:recipes") {
                Label("Alle Rezepte", 16, Modifier.padding(horizontal = 20.dp), text, FontWeight.Medium)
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
    val occasion = panel.occasion
    Row(Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Motifs(occasion?.look?.motifs?.take(2), false, compact)
        Label(time.format(now), if (compact) 120 else 216, weight = FontWeight.Light)
        Motifs(occasion?.look?.motifs?.drop(2), true, compact)
    }
    Label("${occasion?.greeting ?: greeting}  ·  ${date.format(now)}", 20, Modifier.padding(bottom = if (compact) 8.dp else 40.dp), C.dim)
}

/** A tile's frame: glass you can press, glass that only shows, or a lamp that is on. */
@Composable
private fun TileFrame(
    id: String, modifier: Modifier, onClick: (() -> Unit)?, available: Boolean = true, lit: Boolean = false, glass: Color? = null,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(28.dp)
    if (onClick != null) {
        Target(id, onClick, modifier, available, glass ?: if (lit) C.light else C.raised, shape) { content() }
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
            TileText("timer", LIT, panel.timerName.ifEmpty { "Timer" }, clock(left), reading = true, lit = true)
        } else {
            TileText("timer", C.dim, "Timer", "Eier, Tee, Nudeln …", reading = false)
        }
    }
}

/** The radio from the home screen: on and off and the next station without opening anything; a touch beside the buttons opens the stations. */
@Composable
private fun RadioTile(panel: Panel, modifier: Modifier) {
    val radio = panel.radio
    val on = radio.station
    val station = on ?: radio.last // what the button would switch on
    val ink = if (on != null) C.ink else C.text
    val soft = if (on != null) C.ink.copy(alpha = 0.64f) else C.dim
    TileFrame("tile:radio", modifier, { panel.open("radio") }, lit = on != null) {
        Row(Modifier.fillMaxSize().padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.fillMaxHeight().aspectRatio(1f).background(C.low, RoundedCornerShape(16.dp)), Alignment.Center) {
                Icon("speaker", color = C.faint)
                // The station's logo, and over it the cover of the song once it is found.
                Photo(radio.cover ?: station?.let { radio.logos[it.name] }, Modifier.matchParentSize(), 16.dp)
            }
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (radio.sounding) Playing(LIT)
                    Label(if (on != null) on.name else "Radio", 14, color = soft)
                }
                val line = if (on == null) station?.name ?: "Kein Sender" else radio.title ?: if (radio.sounding) "läuft" else "verbindet …"
                Label(line, 18, color = ink, weight = FontWeight.Medium, lines = 2)
            }
            if (on != null) {
                Target("radio-next", { radio.skip(1) }, Modifier.size(56.dp), color = C.ink.copy(alpha = 0.08f), shape = CircleShape, host = "tile:radio") {
                    Icon("skip", color = C.ink)
                }
            }
            Target("radio-toggle", { if (on != null) radio.stop() else radio.resume() }, Modifier.size(64.dp), station != null, if (on != null) C.ink else C.accent, CircleShape, host = "tile:radio") {
                Icon(if (on != null) "pause" else "play", color = if (on != null) C.light else C.ink, size = 28.dp)
            }
        }
    }
}

/** The dishwasher from the home screen: what runs and how long it still takes; a touch opens its page. */
@Composable
private fun DishTile(panel: Panel, dish: Dish, modifier: Modifier) {
    if (!dish.busy) {
        // What it is short of shows here, so nobody has to open the page to find out.
        val short = dish.supplies.filter { !it.ok }.joinToString(" · ") { "${it.name} ${it.text.lowercase()}" }
        TileFrame("tile:dish", modifier, { panel.open("dish") }, glass = lerp(C.raised, C.water, 0.14f)) {
            TileText("drop", C.water, "Geschirrspüler", short.ifEmpty { dish.text }, reading = false)
        }
        return
    }
    val soft = C.ink.copy(alpha = 0.64f)
    TileFrame("tile:dish", modifier, { panel.open("dish") }, glass = C.ice) {
        Row(Modifier.fillMaxSize().padding(12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            val photo = own("photo")
            if (photo != null) {
                Image(photo, null, Modifier.fillMaxHeight().aspectRatio(1f), contentScale = ContentScale.Fit)
            } else {
                Icon("drop", Modifier.padding(horizontal = 16.dp), C.water, 32.dp)
            }
            Column(Modifier.weight(1f)) {
                Label("Geschirrspüler · ${dish.text}", 14, color = soft)
                Label(listOfNotNull(dish.program, dish.phase).joinToString(" · ").ifEmpty { dish.text }, 20, color = C.ink, weight = FontWeight.Medium)
                dish.progress?.let { Bar(it, C.water, Modifier.padding(top = 8.dp)) }
            }
            // Faster can still be chosen once it runs. The machine takes it one way only, so one touch is all there is.
            var asked by remember { mutableStateOf(false) }
            val fast = dish.options.firstOrNull { it.id == "variospeedplus" && it.available && !it.on }
            if (fast != null && !asked) {
                Target("dish-fast", { asked = true; panel.wash("option", fast.id) }, Modifier.height(56.dp), color = C.water, shape = CircleShape, host = "tile:dish") {
                    Label(fast.name, 18, Modifier.padding(horizontal = 20.dp), C.ink, FontWeight.Medium)
                }
            }
            dish.left?.let { Label(it, 28, Modifier.padding(end = 8.dp), C.ink, FontWeight.Medium) }
        }
    }
}

/** The fridge from the home screen: both temperatures, or the one thing that wants a look; a touch opens its page. */
@Composable
private fun FridgeTile(panel: Panel, fridge: Fridge, modifier: Modifier) {
    val news = fridgeNews(panel, fridge)
    val open = fridge.doorOpen
    TileFrame("tile:fridge", modifier, { panel.open("fridge") }, lit = open, glass = if (open) null else lerp(C.raised, C.frost, 0.16f)) {
        val set = "${frost(fridge.fridge)} · ${frost(fridge.freezer)}"
        TileText("fridge", if (open) LIT else C.frost, "Kühlschrank", news ?: set, reading = news == null, lit = open)
    }
}

@Composable
private fun RecipesTile(panel: Panel, modifier: Modifier) {
    val planned = panel.planned
    if (planned != null) {
        // Today's meal plan: what, and when to start so it is ready at dinner.
        val at = panel.startAt(planned.second).coerceAtLeast(0)
        TileFrame("tile:recipes", modifier, { panel.openCard(planned.second) }) {
            TileText("calendar", C.accent, "Heute", "${planned.first.title} · ab ${at / 60}:${"%02d".format(at % 60)}", reading = false)
        }
        return
    }
    TileFrame("tile:recipes", modifier, panel::openRecipes) {
        TileText("recipes", C.dim, "Rezepte", panel.step?.takeIf { !it.finished }?.recipe ?: "Aussuchen und kochen", reading = false)
    }
}

private val DISHES = PROGRAMS.map { it.picture }.toSet() - "rinse"

/** The programs that weigh and work out the rest; the drawing changes now and then. */
@Composable
private fun SmartTile(panel: Panel, modifier: Modifier) {
    val dish by remember { derivedStateOf { DISHES.elementAt((panel.now / FOOD_TURN_MS % DISHES.size).toInt()) } }
    TileFrame("tile:smart", modifier, { panel.open("smart") }) {
        Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.SpaceBetween) {
            Picture(dish, size = 40.dp)
            Column {
                Label("AI-Cooking", 16, weight = FontWeight.Medium)
                Label("Nudeln, Teig, Joghurt …", 14, color = C.dim)
            }
        }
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
        TileText(tile.icon, if (lit) LIT else if (active) C.accent else C.dim, name, value, reading, lit)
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
    Param.TEMP -> if (panel.runMode == "knead") "aus" else degrees(panel.value(p))
    Param.SPEED -> panel.dough?.label ?: level(panel.value(p))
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
    var label = panel.label(sel)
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
        sel == Param.SPEED && panel.dough != null -> "Linkslauf stoßweise  ·  Stufe ${level(panel.dough!!.level)}"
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
    How(panel, "stellt ${panel.label(sel)}", panel.phase == Phase.IDLE || panel.phase == Phase.RUNNING || panel.phase == Phase.PAUSED)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Param.entries.forEach { ParamTile(panel, it, it == sel, Modifier.weight(1f).height(108.dp)) }
    }
    Segments(MODES.map { it.second }, MODES.indexOfFirst { it.first == panel.runMode }, MODES.map { it.first }, job == null, Modifier.padding(top = 12.dp)) {
        panel.choose(MODES[it].first)
    }
    Row(Modifier.padding(top = 12.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        val manual = panel.runMode == "manual" || panel.runMode in INSERT_MAX_SPEED
        val left = manual && panel.reverse || panel.dough != null // kneading always pushes with the blunt side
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
        panel.onValue -> "Knopf drücken, dann drehen $knobDoes  ·  weiterdrehen geht vorbei"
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
    Target(p.id, { panel.pick(p) }, modifier.then(if (on) Modifier.border(2.dp, tint(panel, p), shape) else Modifier), free, if (on) C.high else C.raised, shape) {
        Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.SpaceBetween) {
            Label(panel.label(p), 14, color = C.dim)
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
                // Around sunset the glass is still bright when the text already is: then the chosen one is written in ink.
                Label(name, 16, color = if (!on) C.dim else if (C.dark && C.high.alpha > 0.5f) C.ink else C.text, weight = FontWeight.Medium)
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
        phase == Phase.ERROR -> faultText(panel.state.fault)
        panel.job == null && phase != Phase.DONE -> panel.startProblem.ifEmpty { INSERT_HINTS[panel.mode] ?: "" }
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
            // Out of touch in the middle of a run: it may still be heating, so the way to stop it stays.
            Phase.OFFLINE -> if (panel.state.job != null) Action("stop", "Stopp", C.danger, Color.White, wide, onClick = panel::stop)
            else Action("start", "Start", C.ok, C.ink, wide, false, panel::start)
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
        if (job.mode != "manual") parts += MODES.firstOrNull { it.first == job.mode }?.second ?: "Reinigen"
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

/** Something left open, the fridge door say: it stays until it is shut. No sound: the fridge beeps itself. */
@Composable
private fun Alerts(panel: Panel, modifier: Modifier) {
    val alerts = panel.home?.alerts.orEmpty()
    var text by remember { mutableStateOf("") }
    if (alerts.isNotEmpty()) text = alerts.joinToString("\n")
    val shown by animateFloatAsState(if (alerts.isNotEmpty()) 1f else 0f, springOf(1f, 0.4f), label = "alerts")
    if (shown < 0.01f) return
    Row(
        modifier
            .padding(20.dp)
            .graphicsLayer {
                translationY = (shown - 1f) * 200f
                alpha = shown.coerceIn(0f, 1f)
            }
            .fillMaxWidth()
            .glass(LIT, RoundedCornerShape(32.dp))
            .padding(24.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        Icon("alert", color = C.ink, size = 32.dp)
        Label(text, 24, color = C.ink, weight = FontWeight.Medium, lines = 4)
    }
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
    val place = spot("toast", notice != null, on = panel.layer) { panel.dismiss() } // over whatever is open
    Row(
        modifier
            .padding(20.dp)
            .graphicsLayer {
                translationY = (shown - 1f) * 200f
                alpha = shown.coerceIn(0f, 1f)
            }
            .fillMaxWidth()
            .glass(C.theme.solid, RoundedCornerShape(32.dp))
            .then(place)
            .ringed("toast", RoundedCornerShape(32.dp))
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
