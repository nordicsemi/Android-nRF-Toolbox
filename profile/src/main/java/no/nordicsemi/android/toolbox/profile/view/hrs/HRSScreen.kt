package no.nordicsemi.android.toolbox.profile.view.hrs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import no.nordicsemi.android.common.ui.view.SectionTitle
import no.nordicsemi.android.toolbox.profile.R
import no.nordicsemi.android.toolbox.profile.manager.HRSManager
import no.nordicsemi.android.toolbox.profile.view.graph.TimeGraph
import no.nordicsemi.android.toolbox.profile.viewmodel.HRSViewModel
import no.nordicsemi.android.ui.view.KeyValueColumn
import no.nordicsemi.android.ui.view.ScreenSection
import no.nordicsemi.android.ui.view.animate.AnimatedHeart

/** The color of the heart rate line, the same in both themes, like the heart. */
private val HEART_RATE_COLOR = Color(0xFFE53935)

@Composable
internal fun HRSScreen(manager: HRSManager) {
    val hrsViewModel = hiltViewModel<HRSViewModel, HRSViewModel.Factory>(
        key = manager.instanceId,
        creationCallback = { factory -> factory.create(manager) }
    )
    val hrsServiceData by hrsViewModel.state.collectAsStateWithLifecycle()

    ScreenSection {
        SectionTitle(
            painter = painterResource(R.drawable.ic_hrs),
            title = stringResource(id = R.string.hrs_section_data),
        )

        // Always shown, so that the card doesn't change its size when the data arrives.
        Text(
            text = stringResource(R.string.hrs_graph_bpm),
            style = MaterialTheme.typography.labelMedium,
        )
        TimeGraph(
            samples = hrsServiceData.heartRateHistory,
            range = 50f..120f,
            minSpan = 20f,
            color = HEART_RATE_COLOR,
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp),
        )

        hrsServiceData.heartRate?.let {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedHeart()
                Spacer(modifier = Modifier.width(16.dp))
                Text(
                    text = hrsServiceData.displayHeartRate(),
                    style = MaterialTheme.typography.displaySmall,
                )
            }
        }

        hrsServiceData.bodySensorLocation?.let {
            HorizontalDivider()

            KeyValueColumn(
                key = stringResource(id = R.string.body_sensor_location),
                value = it.toString(),
            )
        }
    }
}
