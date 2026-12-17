package io.github.nikor30.opencook.ui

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
import androidx.compose.runtime.mutableStateOf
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
}

private fun radius(shape: Shape, size: Size, density: Density) = (shape as? RoundedCornerShape)?.topStart?.toPx(size, density) ?: 0f

/**
 * A piece of glass: a tint, light on its upper edge and a faint line around it.
 *
 * The cooker redraws the whole screen for every change, and gradients are what its graphics chip
 * is slow at. So each piece is painted once into a picture and that picture is drawn from then
 * on; tiles of one size and colour share theirs.
 */
fun Modifier.glass(color: Color, shape: Shape) = if (color.alpha == 0f) this else drawWithCache {
    val image = Glass.image(size, radius(shape, size, this), color, C.theme, 1.dp.toPx())
    onDrawBehind { drawImage(image) }
}

/** Keeps the most recently used pictures; a screen shows a few dozen different ones. */
private fun <K> recent() = object : LinkedHashMap<K, ImageBitmap>(96, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, ImageBitmap>) = size > 96
}

private object Glass {
    private data class Key(val width: Int, val height: Int, val radius: Int, val color: Color, val sheen: Color, val rim: Color)

    private val made = recent<Key>()

    fun image(size: Size, r: Float, color: Color, theme: Theme, line: Float): ImageBitmap {
        val key = Key(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1), r.roundToInt(), color, theme.sheen, theme.rim)
        return made.getOrPut(key) {
            painted(key.width, key.height) {
                val sheen = Brush.verticalGradient(0f to theme.sheen, 0.6f to Color.Transparent)
                val rim = Brush.linearGradient(listOf(theme.rim, theme.rim.copy(alpha = theme.rim.alpha * 0.13f), theme.rim.copy(alpha = theme.rim.alpha * 0.5f)))
                drawRoundRect(color, cornerRadius = CornerRadius(r))
                drawRoundRect(sheen, cornerRadius = CornerRadius(r))
                drawRoundRect(rim, Offset(line / 2, line / 2), Size(this.size.width - line, this.size.height - line), CornerRadius(r - line / 2), style = Stroke(line))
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
@Composable
fun Picture(name: String, modifier: Modifier = Modifier, size: Dp = 56.dp) {
    Canvas(modifier.size(size)) {
        val px = this.size.width.roundToInt().coerceAtLeast(1)
        val image = pictures.getOrPut(name to px) {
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
        drawImage(image)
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

/** Makes a place the knob can land on; a press of the knob there calls [onClick]. */
@Composable
fun spot(id: String, enabled: Boolean = true, onClick: () -> Unit = {}): Modifier {
    val panel = LocalPanel.current
    val layer = LocalLayer.current
    val click by rememberUpdatedState(onClick)
    val spot = remember(id, layer) { Spot(layer) { click() } }
    DisposableEffect(spot, enabled) {
        if (enabled) panel.spots[id] = spot
        onDispose { panel.spots.remove(id, spot) }
    }
    return Modifier.onGloballyPositioned {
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
    content: @Composable BoxScope.() -> Unit,
) {
    val panel = LocalPanel.current
    val place = spot(id, enabled, onClick)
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
            .glass(color, shape)
            // A ring with a line of the opposite tone inside: it shows on any colour a button may have.
            .then(if (on) Modifier.border(4.dp, if (lifted) C.accent else C.text, shape).border(6.dp, if (C.dark) Color.Black else Color.White, shape) else Modifier)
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
                    val theme = C.theme
                    val rim = Brush.verticalGradient(0f to theme.rim, 1f to Color.Transparent, endY = 160.dp.toPx())
                    onDrawBehind {
                        if (solid) drawRoundRect(theme.bottom, size = tall, cornerRadius = r)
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
