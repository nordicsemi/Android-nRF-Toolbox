package no.nordicsemi.android.toolbox.profile.view.channelSounding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.AndroidUiModes.UI_MODE_NIGHT_YES
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import no.nordicsemi.android.common.theme.NordicTheme
import no.nordicsemi.android.toolbox.profile.R
import no.nordicsemi.android.toolbox.profile.data.TimedValue
import no.nordicsemi.android.toolbox.profile.view.graph.TimeGraph

/**
 * A graph of the recent distances. The missing measurements are shown as a dashed line.
 *
 * @param previousData The recent distances in meters, the newest last. A `null` value means that
 * the distance was not available.
 */
@Composable
internal fun RecentMeasurementChart(
    modifier: Modifier = Modifier,
    previousData: List<TimedValue>,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TimeGraph(
            samples = previousData,
            range = 0f..2f,
            bridgeGaps = true,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LegendItem(
                color = MaterialTheme.colorScheme.primary,
                text = stringResource(R.string.ranging_legend_distance),
                dashed = false,
            )
            LegendItem(
                color = MaterialTheme.colorScheme.outline,
                text = stringResource(R.string.ranging_legend_no_signal),
                dashed = true,
            )
        }
    }
}

@Composable
private fun LegendItem(color: Color, text: String, dashed: Boolean) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(width = 24.dp, height = 8.dp)) {
            drawLine(
                color = color,
                start = Offset(0f, size.height / 2),
                end = Offset(size.width, size.height / 2),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Butt,
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null,
            )
        }
        Text(text = text, style = MaterialTheme.typography.labelMedium)
    }
}

@Preview(showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun RecentMeasurementChart_Preview() {
    val now = System.currentTimeMillis()
    val distances = listOf(
        3.2f, 3.5f, 3.3f, 3.8f, 3.6f, null, null, null, null, 3.9f, 3.8f, 3.5f, 3.3f,
        3.4f, 3.7f, 3.6f, 3.4f, 3.2f, 3.0f, null, null, null, null, 3.0f, 3.3f, 3.4f,
    )
    NordicTheme {
        RecentMeasurementChart(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp),
            previousData = distances.mapIndexed { i, d ->
                TimedValue(now - (distances.size - i) * 1000L, d)
            },
        )
    }
}
