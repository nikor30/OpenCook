package io.github.nikor30.opencook.ui

import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import io.github.nikor30.opencook.R
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.round
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.delay
import kotlin.math.sin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs

/**
 * Warm light behind, and everything you touch is a piece of glass in front of it. The colours
 * come from the [Theme] of the hour; glass is a thin tint with light on its upper edge.
 */
object C {
    var theme by mutableStateOf(DUSK)
    val dark get() = theme.text.luminance() > 0.5f // light text: the room is dark
    val text get() = theme.text
    val dim get() = theme.text.copy(alpha = 0.82f)
    val faint get() = theme.text.copy(alpha = 0.62f)
    val ink = Color(0xFF2B1A12) // on bright glass and on the coloured buttons
    val raised get() = theme.raised
    val low get() = theme.low
    val high get() = theme.high
    val light get() = theme.light
    val accent get() = theme.accent
    val hot get() = theme.hot
    val speed get() = theme.speed
    val ok get() = theme.ok
    val danger get() = theme.danger
    val water = Color(0xFF5BA8E6) // the dishwasher: another trade than the stove's amber
    val frost = Color(0xFF52B5B8) // the fridge: cold air, not water
    val ice = Color(0xFFD9EBFB) // its tile while it works, as [light] is a lamp's
}

private fun radius(shape: Shape, size: Size, density: Density) = (shape as? RoundedCornerShape)?.topStart?.toPx(size, density) ?: 0f

/**
 * A piece of glass: a tint, light on its upper edge and a faint line around it.
 *
 * The cooker redraws the whole screen for every change, and gradients are what its graphics chip
 * is slow at. So each piece is painted once into a picture and that picture is drawn from then
 * on; tiles of one size and colour share theirs.
 */
fun Modifier.glass(color: Color, shape: Shape, own: Theme? = null) = if (color.alpha == 0f) this else drawWithCache {
    val theme = own ?: C.theme
    val lift = Glass.lift(size, theme)
    val image = Glass.image(size, radius(shape, size, this), color, theme, 1.dp.toPx())
    onDrawBehind { drawImage(image, Offset(-lift, -lift)) }
}

/** Keeps the most recently used pictures; a screen shows a few dozen different ones. */
private fun <K> recent() = object : LinkedHashMap<K, ImageBitmap>(96, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, ImageBitmap>) = size > 96
}

private object Glass {
    private data class Key(val width: Int, val height: Int, val radius: Int, val color: Color, val sheen: Color, val rim: Color, val lift: Int)

    private val made = recent<Key>()

    /**
     * How far a piece floats above a bright wall, in pixels of soft shadow around it: the bigger the
     * piece, the thicker it reads. In a dark room there is no shadow to cast; there the edges carry it.
     */
    fun lift(size: Size, theme: Theme): Float =
        if (theme.text.luminance() > 0.5f) 0f else (minOf(size.width, size.height) / 8f).roundToInt().coerceIn(0, 12).toFloat()

    /** The picture is larger than the piece by [lift] on every side. */
    fun image(size: Size, r: Float, color: Color, theme: Theme, line: Float): ImageBitmap {
        val lift = lift(size, theme)
        val key = Key(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1), r.roundToInt(), color, theme.sheen, theme.rim, lift.toInt())
        return made.getOrPut(key) {
            val box = Size(key.width.toFloat(), key.height.toFloat())
            painted(key.width + 2 * key.lift, key.height + 2 * key.lift) {
                translate(lift, lift) {
                    if (lift > 0f) drawIntoCanvas {
                        val soft = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                            this.color = 0x2E2B1A12
                            maskFilter = android.graphics.BlurMaskFilter(lift * 0.66f, android.graphics.BlurMaskFilter.Blur.NORMAL)
                        }
                        it.nativeCanvas.drawRoundRect(0f, lift / 3, box.width, box.height + lift / 3, r, r, soft)
                    }
                    // The shadow lies around the glass, not behind it: what shines through stays the wall.
                    drawRoundRect(Color.Black, size = box, cornerRadius = CornerRadius(r), blendMode = BlendMode.Clear)
                    val sheen = Brush.verticalGradient(0f to theme.sheen, 0.6f to Color.Transparent, endY = box.height)
                    val rim = Brush.linearGradient(listOf(theme.rim, theme.rim.copy(alpha = theme.rim.alpha * 0.13f), theme.rim.copy(alpha = theme.rim.alpha * 0.5f)), end = Offset(box.width, box.height))
                    drawRoundRect(color, size = box, cornerRadius = CornerRadius(r))
                    drawRoundRect(sheen, size = box, cornerRadius = CornerRadius(r))
                    drawRoundRect(rim, Offset(line / 2, line / 2), Size(box.width - line, box.height - line), CornerRadius(r - line / 2), style = Stroke(line))
                    if (lift > 0f) {
                        // Light caught on the inner edge, strongest where the lamp is: upper left, and again lower right.
                        val glint = Brush.linearGradient(listOf(Color.White, Color.Transparent, Color.White.copy(alpha = 0.5f)), end = Offset(box.width, box.height))
                        drawRoundRect(glint, Offset(line * 1.5f, line * 1.5f), Size(box.width - line * 3, box.height - line * 3), CornerRadius((r - line * 1.5f).coerceAtLeast(0f)), style = Stroke(line))
                    }
                }
            }
        }
    }
}

/** Paints once into a picture that never changes again, so the graphics chip keeps it. */
fun painted(width: Int, height: Int, draw: DrawScope.() -> Unit): ImageBitmap {
    val canvas = ImageBitmap(width, height)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(canvas), Size(width.toFloat(), height.toFloat()), draw)
    return canvas.asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888, false).asImageBitmap()
}

/**
 * The light of the room. It is out of focus anyway, so it is painted once, small, and stretched
 * over the screen: one picture per frame instead of five gradients.
 */
object Backdrop {
    private const val W = 200
    private const val H = 320
    private var key: Pair<Theme, Int>? = null
    private var image: ImageBitmap? = null

    /** [heat] 0–1: the lamp and the stove side grow with the heat in the pot. */
    fun image(theme: Theme, heat: Float): ImageBitmap {
        val wanted = theme to (heat * 10).roundToInt()
        image?.takeIf { key == wanted }?.let { return it }
        val fresh = painted(W, H) { paint(theme, wanted.second / 10f) }
        key = wanted
        image = fresh
        return fresh
    }

    private fun DrawScope.paint(theme: Theme, heat: Float) {
        drawRect(Brush.verticalGradient(listOf(theme.top, theme.bottom)))
        fun glow(color: Color, more: Float, x: Float, y: Float, radius: Float) = drawRect(
            Brush.radialGradient(listOf(color.copy(alpha = (color.alpha + more * heat).coerceAtMost(1f)), Color.Transparent), Offset(size.width * x, size.height * y), size.width * radius),
        )
        val (lamp, corner, stove, herbs) = theme.glows
        glow(lamp, 0.30f, 0.05f, 0.04f, 1.0f)
        glow(corner, 0f, 1.0f, 0.02f, 0.7f)
        glow(stove, 0.25f, 1.0f, 0.62f, 0.9f)
        glow(herbs, 0f, 0.0f, 0.98f, 0.75f)
    }
}

fun DrawScope.backdrop(heat: Float) =
    drawImage(Backdrop.image(C.theme, heat), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)

@OptIn(ExperimentalTextApi::class)
val Figtree = FontFamily(
    listOf(FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold).map {
        Font(R.font.figtree, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
)

val LocalPanel = staticCompositionLocalOf<Panel> { error("no panel") }
val LocalLayer = staticCompositionLocalOf { "home" }
val LocalPane = staticCompositionLocalOf<Pane?> { null }

/** False while the home screen is fully covered by a sheet: nothing on it needs to move then. */
val LocalLive = compositionLocalOf { true }

fun clock(seconds: Int) = if (seconds < 3600) "%d:%02d".format(seconds / 60, seconds % 60)
else "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
fun level(l: Int) = if (l == 0) "aus" else "%.1f".format(Locale.GERMANY, l / 2f)
fun degrees(t: Int) = if (t == 0) "aus" else "$t°"
fun number(n: Int) = "%,d".format(Locale.GERMANY, n)

/** A spring described the way a designer thinks: how much it overshoots and how quick it is. */
fun springOf(damping: Float = 1f, response: Float = 0.4f) = spring<Float>(
    dampingRatio = damping,
    stiffness = ((2 * PI / response) * (2 * PI / response)).toFloat(),
    visibilityThreshold = 0.0005f,
)

/** Where a flick would come to rest (the deceleration of a scroll view). */
fun project(velocity: Float, rate: Float = 0.998f) = velocity / 1000f * rate / (1f - rate)

/** Past an edge things follow less and less instead of stopping dead. */
fun rubberband(over: Float, dimension: Float, constant: Float = 0.55f) =
    over * dimension * constant / (dimension + constant * abs(over))

@Composable
fun Label(
    text: String,
    size: Int,
    modifier: Modifier = Modifier,
    color: Color = C.text,
    weight: FontWeight = FontWeight.Normal,
    lines: Int = 1,
    align: TextAlign = TextAlign.Start,
) {
    BasicText(
        text,
        modifier,
        TextStyle(
            color = color,
            fontSize = size.sp,
            fontWeight = weight,
            textAlign = align,
            fontFamily = Figtree,
            // Large type wants its letters closer, and figures that do not jump while counting.
            letterSpacing = if (size >= 28) (-0.02).em else 0.em,
            fontFeatureSettings = "tnum",
        ),
        overflow = TextOverflow.Ellipsis,
        maxLines = lines,
    )
}

private val pictures = recent<Pair<String, Int>>()

/** One of the coloured [PICTURES], painted once per size. */
fun pictured(name: String, px: Int): ImageBitmap = pictures.getOrPut(name to px) {
    painted(px, px) {
        scale(px / 48f, px / 48f, Offset.Zero) {
            for (l in PICTURES[name].orEmpty()) {
                val path = PathParser().parsePathString(l.path).toPath()
                if (l.stroke > 0f) drawPath(path, Color(l.color), style = Stroke(l.stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
                else drawPath(path, Color(l.color))
            }
        }
    }
}

@Composable
fun Picture(name: String, modifier: Modifier = Modifier, size: Dp = 56.dp) {
    Canvas(modifier.size(size)) {
        drawImage(pictured(name, this.size.width.roundToInt().coerceAtLeast(1)))
    }
}

// Stroked paths cost this graphics chip about half a millisecond each, every frame, and so does tinting
// a picture; a picture in its final colour costs next to nothing.
private val icons = recent<Triple<String, Int, Color>>()

@Composable
fun Icon(name: String, modifier: Modifier = Modifier, color: Color = C.text, size: Dp = 24.dp) {
    Canvas(modifier.size(size)) {
        val px = this.size.width.roundToInt().coerceAtLeast(1)
        val image = icons.getOrPut(Triple(name, px, color)) {
            val path = PathParser().parsePathString(ICONS[name] ?: ICONS.getValue("dot")).toPath()
            painted(px, px) {
                scale(px / 24f, px / 24f, Offset.Zero) { drawPath(path, color, style = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            }
        }
        drawImage(image)
    }
}

/** How far something has come: a thin line that fills. */
@Composable
fun Bar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val track = C.text.copy(alpha = 0.14f)
    Canvas(modifier.fillMaxWidth().height(4.dp)) {
        val round = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = round)
        if (fraction > 0f) drawRoundRect(color, size = Size(maxOf(size.height, size.width * fraction.coerceAtMost(1f)), size.height), cornerRadius = round)
    }
}

/** A column that scrolls. The knob takes what is in it as one block, and it follows the knob. */
@Composable
fun Scroll(modifier: Modifier = Modifier, state: ScrollState = rememberScrollState(), arrange: Arrangement.Vertical = Arrangement.Top, content: @Composable ColumnScope.() -> Unit) {
    val pane = remember { Pane() }
    CompositionLocalProvider(LocalPane provides pane) {
        Column(modifier.onGloballyPositioned { pane.y = it.positionInRoot().y }.verticalScroll(state), arrange, content = content)
    }
}

/** The ring of the knob around [id] while it stands there; in the accent colour while it holds a value. */
@Composable
fun Modifier.ringed(id: String, shape: Shape, own: Theme? = null): Modifier {
    val panel = LocalPanel.current
    if (!panel.ring || panel.focus != id) return this
    // A line of the opposite tone inside: it shows on any colour a button may have.
    return border(4.dp, if (panel.adjusting) C.accent else own?.text ?: C.text, shape).border(6.dp, if (C.dark || own != null) Color.Black else Color.White, shape)
}

/** Makes a place the knob can land on; a press of the knob there calls [onClick]. Whatever it lands on scrolls into view. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun spot(id: String, enabled: Boolean = true, host: String? = null, on: String = LocalLayer.current, onClick: () -> Unit = {}): Modifier {
    val panel = LocalPanel.current
    val layer = on
    val click by rememberUpdatedState(onClick)
    val pane = LocalPane.current
    val spot = remember(id, layer) { Spot(layer, pane) { click() } }
    val view = remember { BringIntoViewRequester() }
    val here = panel.ring && panel.focus == id
    LaunchedEffect(here) { if (here) view.bringIntoView() }
    spot.host = host
    DisposableEffect(spot, enabled) {
        if (enabled) panel.spots[id] = spot
        onDispose { panel.spots.remove(id, spot) }
    }
    return Modifier.bringIntoViewRequester(view).onGloballyPositioned {
        val at = it.positionInRoot()
        spot.x = at.x
        spot.y = at.y
    }
}

/**
 * Anything that can be pressed, by a finger or by the knob. It gives way the moment it is touched
 * and shows a ring while the knob stands on it.
 */
@Composable
fun Target(
    id: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = C.raised,
    shape: Shape = RoundedCornerShape(28.dp),
    align: Alignment = Alignment.Center,
    knob: Boolean = true, // false: only a finger reaches it
    host: String? = null, // the tile it sits in, see [Spot.host]
    own: Theme? = null, // on a surface that does not follow the time of day
    content: @Composable BoxScope.() -> Unit,
) {
    val panel = LocalPanel.current
    val place = spot(id, enabled && knob, host, onClick = onClick)
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val on = panel.ring && panel.focus == id
    val lifted = on && panel.adjusting
    val size by animateFloatAsState(if (down) 0.96f else if (lifted) 1.03f else 1f, springOf(1f, 0.25f), label = "press")
    Box(
        modifier
            .then(place)
            .graphicsLayer {
                scaleX = size
                scaleY = size
                alpha = if (enabled) 1f else 0.4f
                compositingStrategy = CompositingStrategy.ModulateAlpha // no off-screen picture for a faded button
            }
            .glass(color, shape, own)
            .ringed(id, shape, own)
            .clickable(source, indication = null, enabled = enabled, onClick = onClick),
        contentAlignment = align,
        content = content,
    )
}

/** A wide button with a word on it. */
@Composable
fun Action(id: String, label: String, color: Color, ink: Color, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Target(id, onClick, modifier, enabled, color, CircleShape) {
        Label(label, 24, color = ink, weight = FontWeight.SemiBold)
    }
}

/**
 * A sheet from the bottom edge. [y] runs from 0 (open) to 1 (below the screen) and is the single
 * truth for where it is: it follows the finger, keeps the finger's speed when let go, comes to
 * rest where the flick was heading, and can be caught again at any moment. It is a pane of tinted
 * glass over the room; the home screen fades away behind it as it comes up.
 */
@Composable
fun Sheet(
    layer: String,
    open: Boolean,
    y: Animatable<Float, *>,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    solid: Boolean = false, // a short sheet over the home screen: nothing may shine through
    own: Theme? = null, // its own colours at any time of day
    content: @Composable ColumnScope.(grab: Modifier) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val height = remember { mutableFloatStateOf(1f) }
    LaunchedEffect(open) {
        // From wherever it is and however fast it is moving.
        y.animateTo(if (open) 0f else 1f, springOf(if (abs(y.velocity) > 0.5f && open) 0.86f else 1f, if (open) 0.42f else 0.36f))
    }
    val raw = remember { mutableFloatStateOf(0f) } // where the finger is, before the edge gives way
    val drag = rememberDraggableState { delta ->
        raw.floatValue += delta / height.floatValue
        val at = raw.floatValue
        scope.launch { y.snapTo(if (at < 0f) -rubberband(-at, 0.3f) else at) }
    }
    val grab = if (onDismiss == null) {
        Modifier
    } else {
        Modifier.draggable(
            drag,
            Orientation.Vertical,
            onDragStarted = { raw.floatValue = y.value },
            onDragStopped = { velocity ->
                val v = velocity / height.floatValue
                val close = y.value + project(v) > 0.4f
                scope.launch { y.animateTo(if (close) 1f else 0f, springOf(if (close) 1f else 0.86f, 0.4f), v) }
                if (close) onDismiss()
            },
        )
    }
    val shown by remember { derivedStateOf { y.value < 0.999f } }
    CompositionLocalProvider(LocalLayer provides layer) {
        Box(
            modifier
                .fillMaxWidth()
                .onSizeChanged { height.floatValue = it.height + 40f }
                .graphicsLayer {
                    // Whole pixels, and while it moves one finished picture: moving the sheet redraws nothing on it.
                    translationY = (y.value * height.floatValue).roundToInt().toFloat()
                    alpha = if (y.value >= 0.999f) 0f else 1f
                    compositingStrategy = if (y.value > 0.001f && y.value < 0.999f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                }
                .drawWithCache {
                    // Rounded at the top only: the lower corners of this rectangle lie below the screen.
                    val r = CornerRadius(40.dp.toPx())
                    val tall = Size(size.width, size.height + r.y)
                    val line = 1.dp.toPx()
                    val theme = own ?: C.theme
                    val rim = Brush.verticalGradient(0f to theme.rim, 1f to Color.Transparent, endY = 160.dp.toPx())
                    onDrawBehind {
                        if (solid || own != null) drawRoundRect(theme.bottom, size = tall, cornerRadius = r)
                        drawRoundRect(theme.veil, size = tall, cornerRadius = r)
                        drawRoundRect(rim, Offset(line / 2, line / 2), Size(tall.width - line, tall.height), r, style = Stroke(line))
                    }
                }
                // Nothing behind an open sheet reacts to a touch that lands on it.
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
        ) {
            // A closed sheet costs nothing: its content exists only while it can be seen.
            Column(Modifier.padding(horizontal = 28.dp)) { if (open || shown) content(grab) }
        }
    }
}

/** Where tiles of different sizes go on [columns] columns: each takes the first free place, in reading order. */
fun pack(sizes: List<Pair<Int, Int>>, columns: Int = 3): List<Pair<Int, Int>> {
    val taken = HashSet<Pair<Int, Int>>()
    return sizes.map { (wide, high) ->
        val w = wide.coerceIn(1, columns)
        var at = 0
        fun free() = (0 until w).all { dx -> at % columns + dx < columns && (0 until high).none { dy -> (at % columns + dx to at / columns + dy) in taken } }
        while (!free()) at++
        for (dx in 0 until w) for (dy in 0 until high) taken += at % columns + dx to at / columns + dy
        at % columns to at / columns
    }
}

/** A tile that got a new place glides there instead of jumping. Only its position is animated: nothing is measured or painted again. */
@Composable
fun Modifier.glide(): Modifier {
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf<IntOffset?>(null) }
    val at = remember { Animatable(IntOffset.Zero, IntOffset.VectorConverter) }
    return onPlaced {
        val to = it.positionInParent().round()
        val from = target
        target = to
        // From wherever it is right now, and however fast it is moving.
        if (from != null && from != to) scope.launch { at.snapTo(at.value + (from - to)); at.animateTo(IntOffset.Zero, spring(1f, 250f)) }
    }.offset { at.value }
}

/**
 * A photo cut to rounded corners, painted once at the size it is shown; a new photo fades in over
 * the old one. [shade] darkens the lower part so that light text can stand on it.
 */
@Composable
fun Photo(picture: ImageBitmap?, modifier: Modifier, corner: Dp, shade: Boolean = false) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val r = with(LocalDensity.current) { corner.toPx() }
    val now = remember(picture, size, r, shade) { if (picture == null || size.width == 0 || size.height == 0) null else cut(picture, size, r, shade) }
    Fading(now, modifier.onSizeChanged { size = it })
}

/** Draws the finished picture [now] at [at]; a new one fades in over the one before. */
@Composable
fun Fading(now: ImageBitmap?, modifier: Modifier, at: Offset = Offset.Zero) {
    var before by remember { mutableStateOf<ImageBitmap?>(null) }
    var fading by remember { mutableStateOf<ImageBitmap?>(null) } // the picture [fade] belongs to
    val fade = remember { Animatable(1f) }
    LaunchedEffect(now) {
        fade.snapTo(0f)
        fading = now
        fade.animateTo(1f, tween(450))
        before = now
    }
    Canvas(modifier) {
        before?.let { drawImage(it, at) }
        if (now != null && fading === now && now !== before) drawImage(now, at, alpha = fade.value)
    }
}

private fun cut(picture: ImageBitmap, px: IntSize, r: Float, shade: Boolean) = painted(px.width, px.height) {
    val zoom = maxOf(px.width / picture.width.toFloat(), px.height / picture.height.toFloat())
    val part = IntSize((px.width / zoom).roundToInt().coerceAtMost(picture.width), (px.height / zoom).roundToInt().coerceAtMost(picture.height))
    clipPath(Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r))) }) {
        drawImage(picture, IntOffset((picture.width - part.width) / 2, (picture.height - part.height) / 2), part, dstSize = px, filterQuality = FilterQuality.Medium)
        if (shade) drawRect(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color(0xE6170C09)))
    }
}

/**
 * Three bars that move while sound comes out.
 * shortcut: they do not follow the music (the cooker's player gives no levels), and they move at 15
 * pictures a second: every picture redraws the whole screen on this chip.
 */
@Composable
fun Playing(color: Color, modifier: Modifier = Modifier) {
    val live = LocalLive.current
    val t = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(live) {
        while (live) {
            delay(66)
            t.floatValue += 0.066f
        }
    }
    Canvas(modifier.size(16.dp)) {
        val wide = size.width / 4
        for (i in 0..2) {
            val high = size.height * (0.3f + 0.7f * abs(sin(t.floatValue * (4.3f + i * 1.9f) + i * 2f)))
            drawRoundRect(color, Offset(i * wide * 1.5f, size.height - high), Size(wide, high), CornerRadius(wide / 2))
        }
    }
}
