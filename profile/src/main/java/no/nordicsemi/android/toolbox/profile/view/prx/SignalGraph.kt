package no.nordicsemi.android.toolbox.profile.view.prx

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import no.nordicsemi.android.toolbox.profile.parser.prx.RssiSample
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.seconds

private val TIME_WINDOW = 30.seconds

/** If there is no sample for this time, the line is broken. */
private val TIMEOUT = 4.seconds

private val STEPS = listOf(0.5f, 1f, 2f, 5f, 10f, 20f, 50f, 100f)

/**
 * A graph of signal samples in time.
 *
 * The graph moves to the left with a constant speed, and the right edge is "now". The vertical axis
 * shows [RssiSample.value], and its range is extended to fit the values.
 *
 * It is modeled on the RSSI graph of the Kotlin BLE Library sample app.
 *
 * @param samples The samples, the newest last.
 * @param range The minimum range of the vertical axis.
 * @param modifier The modifier.
 */
@Composable
internal fun SignalGraph(
    samples: List<RssiSample>,
    range: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val labels = remember(textMeasurer, labelStyle) { HashMap<String, TextLayoutResult>() }
    fun label(text: String) = labels.getOrPut(text) { textMeasurer.measure(text, labelStyle) }

    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val lineColor = MaterialTheme.colorScheme.primary

    // The time of the right edge of the graph, updated on every frame.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameMillis { now = System.currentTimeMillis() }
        }
    }

    Canvas(modifier = modifier) {
        val now = now
        val window = TIME_WINDOW.inWholeMilliseconds.toFloat()
        val visible = samples.filter { it.time >= now - window - TIMEOUT.inWholeMilliseconds }

        // The vertical range is extended to the nearest step.
        val dataMin = visible.minOfOrNull { it.value } ?: range.start
        val dataMax = visible.maxOfOrNull { it.value } ?: range.endInclusive
        val rawBottom = min(range.start, dataMin)
        val rawTop = max(range.endInclusive, dataMax)
        val step = STEPS.firstOrNull { (rawTop - rawBottom) / it <= 5f } ?: STEPS.last()
        val bottom = floor(rawBottom / step) * step
        val top = ceil(rawTop / step) * step
        val format = if (step < 1f) "%.1f" else "%.0f"

        // The plot area, leaving space for the labels.
        val labelPadding = 4.dp.toPx()
        val yLabelWidth = label("-100").size.width
        val xLabelHeight = label("0").size.height
        val left = yLabelWidth + labelPadding
        val right = size.width - 1.dp.toPx()
        val plotTop = xLabelHeight / 2f
        val plotBottom = size.height - xLabelHeight - labelPadding
        fun x(time: Long) = right - (now - time) / window * (right - left)
        fun y(value: Float) = plotBottom - (value - bottom) / (top - bottom) * (plotBottom - plotTop)

        // Horizontal grid lines with the values.
        val gridWidth = 1.dp.toPx()
        var value = bottom
        while (value <= top + step / 2f) {
            val gy = y(value)
            drawLine(gridColor, Offset(left, gy), Offset(right, gy), strokeWidth = gridWidth)
            val text = label(String.format(Locale.getDefault(), format, value))
            drawText(text, topLeft = Offset(left - labelPadding - text.size.width, gy - text.size.height / 2f))
            value += step
        }

        // Vertical grid lines with the time, in seconds from now.
        var t = 0L
        while (t <= window) {
            val gx = x(now - t)
            drawLine(gridColor, Offset(gx, plotTop), Offset(gx, plotBottom), strokeWidth = gridWidth)
            val text = label(if (t == 0L) "now" else "-${t / 1000}s")
            val lx = (gx - text.size.width / 2f).coerceIn(left, size.width - text.size.width)
            drawText(text, topLeft = Offset(lx, plotBottom + labelPadding))
            t += 10_000L
        }

        // The line and the dots.
        val lineWidth = 2.dp.toPx()
        val dotSize = 4.dp.toPx()
        clipRect(left = left, top = 0f, right = size.width, bottom = plotBottom + dotSize) {
            visible.forEachIndexed { i, sample ->
                val point = Offset(x(sample.time), y(sample.value))
                visible.getOrNull(i - 1)
                    ?.takeIf { sample.time - it.time < TIMEOUT.inWholeMilliseconds }
                    ?.let { drawLine(lineColor, Offset(x(it.time), y(it.value)), point, strokeWidth = lineWidth) }
                drawCircle(lineColor, radius = dotSize / 2f, center = point)
            }
        }
    }
}
