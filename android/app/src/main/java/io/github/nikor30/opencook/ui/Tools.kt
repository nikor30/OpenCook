package io.github.nikor30.opencook.ui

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.nikor30.opencook.RecipeCard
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
    val lifted = panel.ring && panel.focus == "timer-dial"
    Box(Modifier.weight(1f).fillMaxWidth().then(spot("timer-dial", !running)), Alignment.Center) {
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
        Target("music-next", { panel.media("next") }, Modifier.weight(1f).height(88.dp), can, shape = CircleShape) { Icon("next", size = 32.dp) }
    }
    val volume = panel.volume
    val on = panel.ring && panel.focus == "music-volume"
    Row(
        Modifier.padding(top = 20.dp).fillMaxWidth().height(88.dp).then(spot("music-volume", volume != null))
            .glass(if (on) C.high else C.low, CircleShape).padding(horizontal = 12.dp),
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

// ---------------------------------------------------------------- radio

/** Internet radio from the cooker's own speaker: a station, play or stop, and the volume on the knob. */
@Composable
fun ColumnScope.RadioSheet(panel: Panel, grab: Modifier) {
    val radio = panel.radio
    val playing = radio.station
    Header("Radio", "close-tool", grab) { panel.open(null) }
    if (playing != null) {
        // What is on: the album cover when the song was found, otherwise the station's logo.
        Row(Modifier.padding(bottom = 16.dp).fillMaxWidth().height(128.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            Art(radio.cover ?: radio.logos[playing.name], Modifier.size(128.dp), 20.dp)
            Column(Modifier.weight(1f)) {
                Label(playing.name, 16, color = C.dim)
                Label(radio.title ?: if (radio.sounding) "läuft" else "verbindet …", 28, weight = FontWeight.Medium, lines = 3)
            }
        }
    }
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        radio.stations.chunked(3).forEach { row ->
            Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                row.forEach { station ->
                    val on = playing === station
                    val shape = RoundedCornerShape(24.dp)
                    Target(
                        "station:${station.name}", { if (on) radio.stop() else radio.play(station) },
                        Modifier.weight(1f).fillMaxHeight().then(if (on) Modifier.border(2.dp, C.accent, shape) else Modifier),
                        color = if (on) C.high else C.raised, shape = shape,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Art(radio.logos[station.name], Modifier.weight(1f, fill = false).sizeIn(maxWidth = 64.dp, maxHeight = 64.dp).aspectRatio(1f), 12.dp)
                            Label(station.name, 16, Modifier.padding(top = 8.dp), weight = FontWeight.Medium)
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    val wide = Modifier.padding(top = 20.dp).fillMaxWidth().height(88.dp)
    val speaker = radio.speaker
    if (playing == null && speaker == null) {
        Label("Sender antippen oder mit dem Knopf wählen", 16, wide.padding(top = 32.dp), C.faint, align = TextAlign.Center)
    } else {
        Row(wide, Arrangement.spacedBy(12.dp)) {
            if (speaker != null) {
                val on = radio.onSpeaker
                Action("radio-speaker", if (on) "Spielt auf $speaker" else "Auf $speaker abspielen", if (on) C.high else C.raised, C.text, Modifier.weight(1f).fillMaxHeight(), onClick = radio::toSpeaker)
            }
            if (playing != null) Action("radio-go", "Aus", C.raised, C.text, Modifier.weight(1f).fillMaxHeight(), onClick = radio::stop)
        }
    }
    val on = panel.ring && panel.focus == "radio-volume"
    Row(
        Modifier.padding(top = 20.dp).fillMaxWidth().height(88.dp).then(spot("radio-volume"))
            .glass(if (on) C.high else C.low, CircleShape).padding(horizontal = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Target("radio-quieter", { radio.volumeStep(-1) }, Modifier.size(64.dp), shape = CircleShape) { Icon("minus") }
        Column(Modifier.weight(1f)) {
            Label("Lautstärke  ${(radio.volume * 100).roundToInt()} %", 16, color = C.dim)
            Bar(radio.volume, C.accent, Modifier.padding(top = 8.dp))
        }
        Target("radio-louder", { radio.volumeStep(1) }, Modifier.size(64.dp), shape = CircleShape) { Icon("plus") }
    }
    Label(
        if (panel.adjusting) "Knopf drehen stellt die Lautstärke  ·  drücken geht zu den Sendern" else "",
        16, Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 28.dp), C.faint, align = TextAlign.Center,
    )
}

/** A cover or a logo; while there is none, a quiet speaker in its place. */
@Composable
fun Art(picture: ImageBitmap?, modifier: Modifier, corner: Dp) {
    val shape = RoundedCornerShape(corner)
    if (picture != null) {
        Image(picture, null, modifier.clip(shape), contentScale = ContentScale.Crop)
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

private fun about(card: RecipeCard) = listOfNotNull(
    if (card.minutes > 0) "${card.minutes} min" else null,
    card.servings?.let { if (it == 1) "1 Portion" else "$it Portionen" },
    if (card.steps == 1) "1 Schritt" else "${card.steps} Schritte",
).joinToString("  ·  ")

/** The household's own recipes from the OpenCook server: pick one, read it, cook it step by step. */
@Composable
fun ColumnScope.RecipesSheet(panel: Panel, grab: Modifier) {
    val open = panel.recipe
    Header(open?.card?.title ?: "Rezepte", "close-tool", grab) { panel.open(null) }
    if (open != null) RecipePage(panel, open) else RecipeList(panel)
}

@Composable
private fun ColumnScope.RecipeList(panel: Panel) {
    val fav = panel.favorites.orEmpty()
    var query by remember { mutableStateOf("") }
    var shelf by remember { mutableStateOf<String?>(null) } // a category, "★" for favourites, null for all
    val all = panel.recipes
    val cards = all?.filter { c ->
        (shelf == null || (shelf == "★" && c.id in fav) || shelf in c.categories) &&
            (query.isBlank() || query.trim().split(" ").all { w -> c.title.contains(w, true) || (c.categories + c.tags).any { it.contains(w, true) } })
    }?.sortedByDescending { it.id in fav } // the person's favourites first
    if (all != null && all.size > 4) {
        BasicTextField(
            query, { query = it },
            Modifier.fillMaxWidth().padding(bottom = 10.dp).glass(C.low, RoundedCornerShape(24.dp)).padding(18.dp),
            textStyle = TextStyle(color = C.text, fontSize = 20.sp, fontFamily = Figtree),
            singleLine = true,
            cursorBrush = SolidColor(C.accent),
            decorationBox = { inner -> Box { if (query.isEmpty()) Label("Suchen: Titel, Kategorie, Schlagwort", 20, color = C.faint); inner() } },
        )
        val shelves = listOfNotNull(null, "★".takeIf { fav.isNotEmpty() }) + all.flatMap { it.categories }.distinct().sorted()
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
            shelves.forEach { name ->
                val on = shelf == name
                Target("shelf-${name ?: "all"}", { shelf = name }, Modifier.height(52.dp), color = if (on) C.high else C.raised, shape = CircleShape) {
                    Label(when (name) { null -> "Alle"; "★" -> "★ Favoriten"; else -> name }, 18, Modifier.padding(horizontal = 20.dp), weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
    if (panel.profiles.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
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
            val scroll = rememberScrollState()
            // The knob walks from card to card; the list follows it.
            val at = cards.indices.firstOrNull { panel.ring && panel.focus == "recipe:$it" }
            val rowPx = with(LocalDensity.current) { (CARD_HEIGHT + 12.dp).roundToPx() }
            LaunchedEffect(at) { if (at != null) scroll.animateScrollTo(((at / 2 - 1) * rowPx).coerceAtLeast(0)) } // one row stays visible above
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), Arrangement.spacedBy(12.dp)) {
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
            val star = if (panel.favorites?.contains(card.id) == true) "★ " else ""
            Label(star + card.title, 20, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), weight = FontWeight.Medium, lines = 2)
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
    Column(Modifier.weight(1f).fillMaxWidth().then(spot("recipe-text")).verticalScroll(scroll)) {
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
                    Label(if (on) "★ Favorit von $who" else "☆ Favorit für $who", 18, Modifier.padding(horizontal = 20.dp))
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
