package no.nordicsemi.android.toolbox.profile.view.graph

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import no.nordicsemi.android.toolbox.profile.data.TimedValue
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** If there is no value for this time, the line is broken. */
private val TIMEOUT = 4.seconds

private val STEPS = listOf(0.5f, 1f, 2f, 5f, 10f, 20f, 50f, 100f)

/**
 * A graph of values in time.
 *
 * The graph moves to the left with a constant speed, and the right edge is "now". It shows the last
 * [window] and doesn't scroll or zoom.
 *
 * By default, the vertical axis always contains [range] and is extended to fit the values. When
 * [minSpan] is set, the axis fits the visible values instead, so even small changes are visible,
 * and [range] is shown only when there are no values.
 *
 * The line is broken when the value is `null` or when there was no value for a few seconds.
 *
 * It is modeled on the RSSI graph of the Kotlin BLE Library sample app.
 *
 * @param samples The samples, the newest last.
 * @param range The minimum range of the vertical axis, or the default one if [minSpan] is set.
 * @param minSpan If set, the vertical axis fits the visible values, but is never smaller than this.
 * @param modifier The modifier.
 * @param color The color of the line.
 * @param showDots Whether to draw a dot for each sample. Useful for rare samples.
 * @param bridgeGaps Whether to connect the parts of the line with a dashed line when the value
 * was not available.
 * @param window The time shown on the graph.
 */
@Composable
internal fun TimeGraph(
    samples: List<TimedValue>,
    range: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    minSpan: Float? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    showDots: Boolean = false,
    bridgeGaps: Boolean = false,
    window: Duration = 30.seconds,
) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val labels = remember(textMeasurer, labelStyle) { HashMap<String, TextLayoutResult>() }
    fun label(text: String) = labels.getOrPut(text) { textMeasurer.measure(text, labelStyle) }

    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val gapColor = MaterialTheme.colorScheme.outline

    // The time of the right edge of the graph, updated on every frame.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameMillis { now = System.currentTimeMillis() }
        }
    }

    // The vertical axis. It changes when the values leave it, and is animated to avoid jumps.
    val axis by remember(samples, range, minSpan, window) {
        derivedStateOf {
            val from = now - window.inWholeMilliseconds
            val values = samples.filter { it.time >= from }.mapNotNull { it.value }
            axisFor(values, range, minSpan)
        }
    }
    val animatedBottom = remember { Animatable(axis.bottom) }
    val animatedTop = remember { Animatable(axis.top) }
    LaunchedEffect(axis) {
        launch { animatedBottom.animateTo(axis.bottom) }
        launch { animatedTop.animateTo(axis.top) }
    }

    Canvas(modifier = modifier) {
        val now = now
        // Kept as Long: a Float can't represent the current time in milliseconds precisely
        // (the step is over a minute), which would drop the older samples.
        val windowMillis = window.inWholeMilliseconds
        val timeout = TIMEOUT.inWholeMilliseconds
        val visible = samples.filter { it.time >= now - windowMillis - timeout }

        val bottom = animatedBottom.value
        val top = animatedTop.value
        val step = axis.step
        val format = if (step < 1f) "%.1f" else "%.0f"

        // The plot area, leaving space for the labels.
        val labelPadding = 4.dp.toPx()
        val yLabelWidth = label("-100").size.width
        val xLabelHeight = label("0").size.height
        val left = yLabelWidth + labelPadding
        val right = size.width - 1.dp.toPx()
        val plotTop = xLabelHeight / 2f
        val plotBottom = size.height - xLabelHeight - labelPadding
        fun x(time: Long) = right - (now - time).toFloat() / windowMillis * (right - left)
        fun y(value: Float) = plotBottom - (value - bottom) / (top - bottom) * (plotBottom - plotTop)

        // Horizontal grid lines (dashed) with the values.
        val gridWidth = 1.dp.toPx()
        val dashed = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        var gridValue = ceil(bottom / step) * step
        while (gridValue <= top + step / 1000f) {
            val gy = y(gridValue)
            drawLine(gridColor, Offset(left, gy), Offset(right, gy), strokeWidth = gridWidth, pathEffect = dashed)
            val text = label(String.format(Locale.getDefault(), format, gridValue))
            drawText(text, topLeft = Offset(left - labelPadding - text.size.width, gy - text.size.height / 2f))
            gridValue += step
        }

        // Vertical grid lines with the time, in seconds from now.
        var t = 0L
        while (t <= windowMillis) {
            val gx = x(now - t)
            drawLine(gridColor, Offset(gx, plotTop), Offset(gx, plotBottom), strokeWidth = gridWidth)
            val text = label(if (t == 0L) "now" else "-${t / 1000}s")
            val lx = (gx - text.size.width / 2f).coerceIn(left, size.width - text.size.width)
            drawText(text, topLeft = Offset(lx, plotBottom + labelPadding))
            t += 10_000L
        }

        // Split the samples to continuous parts. The line is broken by a missing value or a timeout.
        val parts = mutableListOf<MutableList<TimedValue>>()
        var previous: TimedValue? = null
        visible.forEach { sample ->
            if (sample.value == null) {
                previous = null
                return@forEach
            }
            val last = previous
            if (last == null || sample.time - last.time >= timeout) {
                parts += mutableListOf(sample)
            } else {
                parts.last() += sample
            }
            previous = sample
        }
        fun TimedValue.point() = Offset(x(time), y(this.value!!))

        val lineWidth = 2.dp.toPx()
        val dotRadius = 2.dp.toPx()
        clipRect(left = left, top = 0f, right = size.width, bottom = plotBottom + dotRadius) {
            // The dashed lines in place of the missing values.
            if (bridgeGaps) {
                val gapEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))
                parts.zipWithNext { a, b ->
                    drawLine(
                        color = gapColor,
                        start = a.last().point(),
                        end = b.first().point(),
                        strokeWidth = lineWidth,
                        pathEffect = gapEffect,
                    )
                }
            }
            // The parts, with the area below the line.
            parts.forEach { part ->
                val points = part.map { it.point() }
                if (points.size > 1) {
                    // The gradient starts at the highest point of the part, so it stays visible
                    // also when the line is close to the bottom of the plot.
                    val fill = Brush.verticalGradient(
                        colors = listOf(color.copy(alpha = 0.45f), color.copy(alpha = 0.12f)),
                        startY = points.minOf { it.y },
                        endY = plotBottom,
                    )
                    val line = Path().apply {
                        moveTo(points.first().x, points.first().y)
                        points.drop(1).forEach { lineTo(it.x, it.y) }
                    }
                    val area = Path().apply {
                        moveTo(points.first().x, plotBottom)
                        points.forEach { lineTo(it.x, it.y) }
                        lineTo(points.last().x, plotBottom)
                        close()
                    }
                    drawPath(area, fill)
                    drawPath(line, color, style = Stroke(lineWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                if (showDots || points.size == 1) {
                    points.forEach { drawCircle(color, radius = dotRadius, center = it) }
                }
            }
            // The latest value, if it's still current.
            visible.lastOrNull()
                ?.takeIf { it.value != null && now - it.time < timeout }
                ?.let {
                    val point = it.point()
                    drawCircle(color.copy(alpha = 0.25f), radius = dotRadius * 3.5f, center = point)
                    drawCircle(color, radius = dotRadius * 1.75f, center = point)
                }
        }
    }
}

private data class Axis(val bottom: Float, val top: Float, val step: Float)

/** Returns the vertical axis for the given [values], rounded to the nearest step. */
private fun axisFor(values: List<Float>, range: ClosedFloatingPointRange<Float>, minSpan: Float?): Axis {
    var low = range.start
    var high = range.endInclusive
    if (minSpan == null) {
        low = min(low, values.minOrNull() ?: low)
        high = max(high, values.maxOrNull() ?: high)
    } else if (values.isNotEmpty()) {
        low = values.min()
        high = values.max()
        if (high - low < minSpan) {
            val center = (low + high) / 2f
            low = center - minSpan / 2f
            high = center + minSpan / 2f
        }
    }
    val step = STEPS.firstOrNull { (high - low) / it <= 5f } ?: STEPS.last()
    return Axis(floor(low / step) * step, ceil(high / step) * step, step)
}
