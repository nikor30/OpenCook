package io.github.nikor30.opencook.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.nikor30.opencook.Radio
import io.github.nikor30.opencook.nowPlaying
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** How far the cover steps back while nothing sounds. */
private const val REST = 0.86f
private val COVER = 32.dp // its corners
private val CARD = 112.dp // a station on the shelf

/**
 * The radio: what is on as a large cover in the colours it throws on the sheet, the stations to
 * either side of it within a swipe, and below it play, volume, where it sounds and all stations.
 */
@Composable
fun ColumnScope.RadioSheet(panel: Panel, grab: Modifier) {
    val radio = panel.radio
    val playing = radio.station
    val shown = playing ?: radio.last
    val speaker = radio.speaker
    val density = LocalDensity.current
    val edge = with(density) { 28.dp.roundToPx() } // the sheet's own margin, see [Sheet]

    // The colours of what is on lie over the head of the sheet, out to its edges.
    val art = shown?.let { if (it === playing) radio.cover ?: radio.logos[it.name] else radio.logos[it.name] }
    var wide by remember { mutableIntStateOf(0) }
    val dark = C.dark
    val wash = remember(art, wide, dark) {
        if (art == null || wide == 0) null else with(density) { wash(art, wide + 2 * edge, 780.dp.roundToPx(), 40.dp.toPx(), dark) }
    }
    Fading(wash, Modifier.fillMaxWidth().height(0.dp).onSizeChanged { wide = it.width }, Offset(-edge.toFloat(), 0f))

    Box(grab.fillMaxWidth().height(72.dp)) {
        Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(44.dp, 4.dp).background(C.faint, CircleShape))
        Label("Radio", 20, Modifier.align(Alignment.CenterStart), C.dim, FontWeight.Medium)
        Target("close-tool", { panel.open(null) }, Modifier.align(Alignment.CenterEnd).size(52.dp), color = C.raised, shape = CircleShape) {
            Icon("down", color = C.dim)
        }
    }
    // The cover takes the room that is left; pulling it down closes the sheet like its head does.
    BoxWithConstraints(grab.weight(1f).fillMaxWidth(), Alignment.Center) {
        Covers(radio, minOf(maxHeight - 48.dp, maxWidth * 0.6f, 440.dp))
    }

    val (song, artist) = nowPlaying(radio.title, playing?.name ?: "")
    val line = when {
        playing == null -> "Aus"
        radio.waking -> "$speaker wird eingeschaltet …"
        !radio.sounding -> "verbindet …"
        song == null -> "läuft"
        else -> listOfNotNull(artist, playing.name).joinToString("  ·  ")
    }
    Column(Modifier.fillMaxWidth().height(84.dp), Arrangement.Center) {
        Label(song?.takeIf { playing != null } ?: shown?.name ?: "Kein Sender", 30, weight = FontWeight.SemiBold)
        Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (radio.sounding) Playing(C.accent)
            Label(line, 20, color = C.dim)
        }
    }

    Row(Modifier.padding(top = 8.dp).fillMaxWidth().height(104.dp), Arrangement.spacedBy(40.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        val many = radio.stations.size > 1
        Target("radio-before", { radio.skip(-1) }, Modifier.size(80.dp), many, Color.Transparent, CircleShape) { Icon("prev", size = 36.dp) }
        Target("radio-go", { if (playing != null) radio.stop() else radio.resume() }, Modifier.size(104.dp), shown != null, if (playing != null) C.raised else C.accent, CircleShape) {
            Icon(if (playing != null) "pause" else "play", color = if (playing != null) C.text else C.ink, size = 44.dp)
        }
        Target("radio-after", { radio.skip(1) }, Modifier.size(80.dp), many, Color.Transparent, CircleShape) { Icon("skip", size = 36.dp) }
    }
    Volume(panel, "radio")

    // Where it sounds: one touch, like choosing a speaker on a phone.
    if (speaker != null) {
        Row(Modifier.padding(top = 12.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Segments(listOf("Im Gerät", speaker), Radio.OUTPUTS.indexOf(radio.output), listOf("radio-out-local", "radio-out-bluetooth"), modifier = Modifier.weight(1f)) {
                radio.outputTo(Radio.OUTPUTS[it])
            }
            // Once the speaker takes commands, this leads to them: its sources, stations and sound.
            if (panel.sony.linked) {
                Target("radio-speaker", { panel.open("sony") }, Modifier.height(56.dp), color = C.raised, shape = CircleShape) {
                    Label("$speaker steuern", 16, Modifier.padding(horizontal = 24.dp), weight = FontWeight.Medium)
                }
            }
        }
    }

    Shelf(panel, edge)
    Label(
        if (panel.adjusting) "Knopf drehen stellt die Lautstärke  ·  drücken geht weiter" else "",
        16, Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp), C.faint, align = TextAlign.Center,
    )
}

/**
 * The stations as a row of covers that goes round and round, the one that is on in the middle.
 * It follows the finger, a flick throws it one station on, and whoever else changes the station
 * (a button, the knob, the network) makes it turn the short way there.
 */
@Composable
private fun Covers(radio: Radio, side: Dp) {
    val stations = radio.stations
    val n = stations.size
    val shown = radio.station ?: radio.last
    if (shown == null || side <= 0.dp) return
    val scope = rememberCoroutineScope()
    val pos = remember { Animatable(stations.indexOf(shown).coerceAtLeast(0).toFloat()) } // in covers, without end: cover p shows station p mod n
    val pitch = with(LocalDensity.current) { (side + 24.dp).toPx() }
    // Like a record put down: the cover steps back while nothing sounds and comes forward with the music.
    val grow by animateFloatAsState(if (radio.sounding) 1f else REST, springOf(0.8f, 0.5f), label = "cover")
    LaunchedEffect(shown, stations) {
        val i = stations.indexOf(shown)
        if (i < 0) return@LaunchedEffect
        val here = pos.value.roundToInt()
        val to = (here + Math.floorMod(i - here + n / 2, n) - n / 2).toFloat()
        if (pos.targetValue != to) pos.animateTo(to, springOf(1f, 0.5f)) // from wherever it is, at the speed it has
    }
    var from by remember { mutableIntStateOf(0) }
    val drag = rememberDraggableState { delta -> scope.launch { pos.snapTo(pos.value - delta / pitch) } }
    val mid by remember { derivedStateOf { pos.value.roundToInt() } }
    Box(
        Modifier.fillMaxWidth().height(side).draggable(
            drag, Orientation.Horizontal, enabled = n > 1,
            onDragStarted = { from = pos.value.roundToInt() },
            onDragStopped = { velocity ->
                val speed = -velocity / pitch
                val to = (pos.value + project(speed)).roundToInt().coerceIn(from - 1, from + 1) // where the flick was heading, one station at most
                val next = stations[Math.floorMod(to, n)]
                if (next !== (radio.station ?: radio.last)) radio.play(next)
                pos.animateTo(to.toFloat(), springOf(if (to == from) 1f else 0.86f, 0.45f), speed)
            },
        ),
        Alignment.Center,
    ) {
        for (slot in if (n > 1) -1..1 else 0..0) {
            val page = mid + slot
            key(page) {
                val station = stations[Math.floorMod(page, n)]
                val logo = radio.logos[station.name]
                Cover(
                    if (station === radio.station) radio.cover ?: logo else logo,
                    Modifier.size(side).graphicsLayer {
                        val off = page - pos.value
                        val far = abs(off).coerceAtMost(1f)
                        translationX = (off * pitch).roundToInt().toFloat()
                        scaleX = grow * (1f - 0.22f * far)
                        scaleY = scaleX
                        alpha = 1f - 0.6f * far
                        compositingStrategy = CompositingStrategy.ModulateAlpha // shadow and cover do not overlap: no off-screen picture
                    },
                    // A cover at the side turns to itself.
                    if (slot == 0) null else { { radio.play(station) } },
                )
            }
        }
    }
}

@Composable
private fun Cover(picture: ImageBitmap?, modifier: Modifier, onClick: (() -> Unit)?) {
    val dark = C.dark
    Box(
        modifier
            .drawWithCache {
                val r = COVER.toPx()
                val shadow = shadow(size.width.roundToInt(), r, dark)
                val out = (shadow.width - size.width) / 2
                onDrawBehind { drawImage(shadow, Offset(-out, -out)) }
            }
            .then(if (onClick == null) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)),
        Alignment.Center,
    ) {
        if (picture == null) {
            Box(Modifier.matchParentSize().background(C.low, RoundedCornerShape(COVER)), Alignment.Center) { Icon("speaker", color = C.faint, size = 72.dp) }
        }
        Photo(picture, Modifier.matchParentSize(), COVER)
    }
}

private var shadows: Triple<Int, Boolean, ImageBitmap>? = null // all covers are one size and share it

/** The soft shadow a cover of [side] pixels casts, around it and a little below; nothing lies behind the cover itself. */
private fun shadow(side: Int, r: Float, dark: Boolean): ImageBitmap {
    shadows?.takeIf { it.first == side && it.second == dark }?.let { return it.third }
    val soft = side * 0.08f
    val out = (soft * 2).roundToInt()
    return painted(side + 2 * out, side + 2 * out) {
        drawIntoCanvas {
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = if (dark) 0x8A000000.toInt() else 0x522B1A12
                maskFilter = android.graphics.BlurMaskFilter(soft, android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
            it.nativeCanvas.drawRoundRect(out + soft / 2, out + soft, out + side - soft / 2, out + side + soft * 0.8f, r, r, paint)
        }
        drawRoundRect(Color.Black, Offset(out.toFloat(), out.toFloat()), Size(side.toFloat(), side.toFloat()), CornerRadius(r), blendMode = BlendMode.Clear)
    }.also { shadows = Triple(side, dark, it) }
}

/**
 * The colours of [picture], far out of focus, as light on the head of a sheet: full at the top,
 * gone at the bottom, and drawn towards the theme so that its text stays readable. Painted once.
 */
private fun wash(picture: ImageBitmap, width: Int, height: Int, r: Float, dark: Boolean): ImageBitmap {
    // This chip cannot blur. Shrunk to a few pixels and stretched again in steps, a picture comes out the same.
    var small = picture.asAndroidBitmap()
    for (side in intArrayOf(48, 6, 24, 96)) small = Bitmap.createScaledBitmap(small, side, side, true)
    val soft = small.asImageBitmap()
    return painted(width, height) {
        clipPath(Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height + r, CornerRadius(r))) }) {
            drawImage(soft, dstSize = IntSize(width, height), colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.5f) }))
            drawRect(if (dark) Color.Black.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.5f))
            drawRect(Brush.verticalGradient(0f to Color.Black, 0.45f to Color.Black.copy(alpha = 0.8f), 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        }
    }
}

/** All stations in one row that runs out to the edges of the sheet; the knob walks along it and it follows. */
@Composable
private fun Shelf(panel: Panel, edge: Int) {
    val radio = panel.radio
    val playing = radio.station
    val scroll = rememberScrollState()
    val step = with(LocalDensity.current) { (CARD + 12.dp).roundToPx() }
    // What the knob stands on, or else what is on, is brought into view.
    val focus = panel.focus.takeIf { panel.ring }
    val want = radio.stations.indexOfFirst { "station:${it.name}" == focus }.takeIf { it >= 0 } ?: radio.stations.indexOf(playing)
    LaunchedEffect(want, scroll.viewportSize) { // again once the row knows how wide it is
        if (want >= 0) scroll.animateScrollTo((want * step - (scroll.viewportSize - step) / 2).coerceAtLeast(0), springOf(1f, 0.4f))
    }
    Row(
        Modifier.padding(top = 20.dp)
            .layout { measurable, limits ->
                val row = measurable.measure(limits.copy(minWidth = limits.maxWidth + 2 * edge, maxWidth = limits.maxWidth + 2 * edge))
                layout(limits.maxWidth, row.height) { row.place(-edge, 0) }
            }
            .horizontalScroll(scroll).padding(horizontal = 28.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        radio.stations.forEach { station ->
            val on = playing === station
            val shape = RoundedCornerShape(24.dp)
            val logo = radio.logos[station.name]
            Column(Modifier.width(CARD), horizontalAlignment = Alignment.CenterHorizontally) {
                Target(
                    "station:${station.name}", { if (on) radio.stop() else radio.play(station) },
                    Modifier.size(CARD).then(if (on) Modifier.border(3.dp, C.accent, shape) else Modifier), color = C.low, shape = shape,
                ) {
                    if (logo == null) Icon("speaker", color = C.faint)
                    Photo(logo, Modifier.matchParentSize(), 24.dp)
                }
                Label(station.name, 14, Modifier.padding(top = 6.dp), if (on) C.text else C.dim, FontWeight.Medium)
            }
        }
    }
}
