package io.github.nikor30.opencook.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private const val START = 135f // degrees, clockwise from three o'clock
private const val SWEEP = 270f

/** What the dial says in its middle. */
data class Reading(
    val label: String,
    val value: String,
    val sub: String,
    val color: Color,
    val fraction: Float, // how much of the arc is drawn
    val at: Float, // where the value stands in its range (differs while a countdown is shown)
    val turnable: Boolean,
    val thumb: Boolean,
    val marker: Float? = null, // where the pot's temperature is on the way to the target
    val waiting: Boolean = false,
    val lifted: Boolean = false, // the knob is turning it
)

/**
 * The round control. Turning it moves the end of the arc exactly as far as the finger travels
 * around the centre; past either end the arc gives a little and no more.
 */
@Composable
fun Dial(reading: Reading, modifier: Modifier = Modifier, onTurn: (Float) -> Unit) {
    val scope = rememberCoroutineScope()
    val arc = remember { Animatable(reading.fraction) }
    var turning by remember { mutableStateOf(false) }
    var settle by remember { mutableStateOf(false) } // just let go: fall into the notch with a little life
    val current by rememberUpdatedState(reading)
    val turn by rememberUpdatedState(onTurn)
    LaunchedEffect(reading.fraction, turning) {
        if (turning) return@LaunchedEffect
        arc.animateTo(reading.fraction, springOf(if (settle) 0.8f else 1f, 0.3f))
        settle = false
    }
    val size by animateFloatAsState(if (reading.lifted) 1.045f else 1f, springOf(1f, 0.3f), label = "lift")
    val breath by rememberInfiniteTransition(label = "wait").animateFloat(1f, 0.35f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "wait")

    val ink = C.text
    Box(
        modifier
            .aspectRatio(1f)
            .graphicsLayer {
                scaleX = size
                scaleY = size
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!current.turnable) return@awaitEachGesture
                    val centre = Offset(this.size.width / 2f, this.size.height / 2f)
                    // On the figures in the middle a finger wipes, it does not turn: near the centre a hair's breadth is half a turn.
                    if ((down.position - centre).getDistance() < this.size.width * 0.2f) return@awaitEachGesture
                    fun angle(at: Offset) = Math.toDegrees(atan2((at.y - centre.y).toDouble(), (at.x - centre.x).toDouble())).toFloat()
                    var last = angle(down.position)
                    var f = current.at
                    turning = true
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        if (change.positionChange() == Offset.Zero) continue
                        change.consume()
                        val now = angle(change.position)
                        var delta = now - last
                        if (delta > 180f) delta -= 360f
                        if (delta < -180f) delta += 360f
                        last = now
                        f += delta / SWEEP
                        val over = if (f < 0f) f else if (f > 1f) f - 1f else 0f
                        val shown = if (over != 0f) (if (f < 0f) 0f else 1f) + rubberband(over, 0.12f) else f
                        scope.launch { arc.snapTo(shown) }
                        turn(f)
                    }
                    settle = true
                    turning = false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().padding(16.dp)) {
            val width = 20.dp.toPx()
            val inset = Offset(width / 2, width / 2)
            val box = Size(this.size.width - width, this.size.height - width)
            val radius = box.width / 2
            val shown = arc.value.coerceIn(-0.02f, 1.02f)
            fun point(f: Float): Offset {
                val a = Math.toRadians((START + SWEEP * f).toDouble())
                return Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat())
            }
            drawArc(ink, START, SWEEP, false, inset, box, alpha = 0.12f, style = Stroke(width, cap = StrokeCap.Round))
            drawArc(ink, START, SWEEP, false, inset, box, alpha = 0.2f, style = Stroke(1.dp.toPx())) // light along the groove
            val alpha = if (current.waiting) breath else 1f
            if (shown > 0.001f) {
                // The value glows a little into the glass around it.
                drawArc(current.color, START, SWEEP * shown, false, inset, box, alpha = 0.16f * alpha, style = Stroke(width * 1.8f, cap = StrokeCap.Round))
                drawArc(current.color, START, SWEEP * shown, false, inset, box, alpha = alpha, style = Stroke(width, cap = StrokeCap.Round))
            }
            current.marker?.let { drawCircle(ink, 4.dp.toPx(), point(it.coerceIn(0f, 1f)), alpha = 0.7f) }
            if (current.thumb) {
                // The handle: this is where a finger takes hold.
                drawCircle(Color.Black, 22.dp.toPx(), point(shown), alpha = 0.22f)
                drawCircle(Color.White, 18.dp.toPx(), point(shown))
                drawCircle(current.color, 7.dp.toPx(), point(shown))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(reading.label, 20, color = reading.color, weight = FontWeight.Medium)
            val word = reading.value.none { it.isDigit() }
            Label(reading.value, if (word) 64 else 112, weight = FontWeight.Light, align = TextAlign.Center)
            Label(reading.sub, 20, color = C.dim, align = TextAlign.Center)
        }
    }
}
