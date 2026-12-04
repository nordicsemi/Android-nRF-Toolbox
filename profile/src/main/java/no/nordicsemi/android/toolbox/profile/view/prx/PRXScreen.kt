package no.nordicsemi.android.toolbox.profile.view.prx

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import no.nordicsemi.android.common.ui.view.SectionTitle
import no.nordicsemi.android.toolbox.profile.R
import no.nordicsemi.android.toolbox.profile.data.TimedValue
import no.nordicsemi.android.toolbox.profile.manager.PRXManager
import no.nordicsemi.android.toolbox.profile.parser.prx.AlarmLevel
import no.nordicsemi.android.toolbox.profile.parser.prx.PRXData
import no.nordicsemi.android.toolbox.profile.parser.prx.RssiSample
import no.nordicsemi.android.toolbox.profile.view.graph.TimeGraph
import no.nordicsemi.android.toolbox.profile.viewmodel.PRXEvent
import no.nordicsemi.android.toolbox.profile.viewmodel.PRXViewModel
import no.nordicsemi.android.ui.view.KeyValueColumn
import no.nordicsemi.android.ui.view.ScreenSection
import no.nordicsemi.android.ui.view.SectionRow

@Composable
internal fun PRXScreen(manager: PRXManager) {
    val prxViewModel = hiltViewModel<PRXViewModel, PRXViewModel.Factory>(
        key = manager.instanceId,
        creationCallback = { factory -> factory.create(manager) }
    )
    val onClickEvent: (PRXEvent) -> Unit = { prxViewModel.onEvent(it) }
    val state by prxViewModel.state.collectAsStateWithLifecycle()

    PRXContent(state, onClickEvent)
}

@Composable
private fun PRXContent(
    state: PRXData,
    onClickEvent: (PRXEvent) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LinkLossSection(state, onClickEvent)
        // The Immediate Alert Service is optional.
        if (state.isImmediateAlertSupported) {
            FindDeviceSection(state, onClickEvent)
        }
        PhoneSection(state, onClickEvent)
        SignalSection(state)
    }
}

/** The alert signalled by the device when the link is lost. */
@Composable
private fun LinkLossSection(
    state: PRXData,
    onClickEvent: (PRXEvent) -> Unit,
) {
    ScreenSection {
        SectionTitle(
            painter = painterResource(R.drawable.ic_prx),
            title = stringResource(R.string.prx_link_loss),
        )
        Text(
            text = stringResource(R.string.prx_link_loss_guide),
            style = MaterialTheme.typography.bodyLarge,
        )
        Column(modifier = Modifier.selectableGroup()) {
            AlarmLevel.entries.forEach { level ->
                AlarmLevelOption(
                    title = level.displayName(),
                    description = level.linkLossDescription(),
                    selected = level == state.linkLossAlarmLevel,
                    onClick = { onClickEvent(PRXEvent.OnLinkLossAlarmLevelChanged(level)) },
                )
            }
        }
    }
}

/** A radio button with a title and a description. */
@Composable
private fun AlarmLevelOption(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // The whole row is selectable.
        RadioButton(selected = selected, onClick = null)
    }
}

/** Asks the device to alert. */
@Composable
private fun FindDeviceSection(
    state: PRXData,
    onClickEvent: (PRXEvent) -> Unit,
) {
    val alerting = state.remoteAlarmLevel != AlarmLevel.NONE
    ScreenSection {
        SectionTitle(
            painter = rememberVectorPainter(Icons.Default.NotificationsActive),
            title = stringResource(R.string.prx_find),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(AlarmLevel.MILD, AlarmLevel.HIGH).forEach { level ->
                val onClick = { onClickEvent(PRXEvent.OnRemoteAlarmLevelChanged(level)) }
                val modifier = Modifier.weight(1f)
                if (level == state.remoteAlarmLevel) {
                    Button(onClick = onClick, modifier = modifier) { Text(level.displayName()) }
                } else {
                    OutlinedButton(onClick = onClick, modifier = modifier) { Text(level.displayName()) }
                }
            }
            FilledTonalIconButton(
                onClick = { onClickEvent(PRXEvent.OnRemoteAlarmLevelChanged(AlarmLevel.NONE)) },
                enabled = alerting,
            ) {
                Icon(
                    imageVector = Icons.Default.NotificationsOff,
                    contentDescription = stringResource(R.string.prx_find_stop),
                )
            }
        }
    }
}

/** The TX power, the RSSI and the estimated distance. */
@Composable
private fun SignalSection(state: PRXData) {
    // Without the TX Power Service the distance is not known, so the RSSI is shown.
    if (state.txPower == null && state.rssi == null) return
    ScreenSection {
        SectionTitle(
            painter = rememberVectorPainter(Icons.Default.SignalCellularAlt),
            title = stringResource(R.string.prx_signal),
        )
        SectionRow {
            state.txPower?.let {
                KeyValueColumn(
                    key = stringResource(R.string.prx_tx_power),
                    value = stringResource(R.string.prx_dbm_value, it),
                )
            }
            state.rssi?.let {
                KeyValueColumn(
                    key = stringResource(R.string.prx_rssi),
                    value = stringResource(R.string.prx_dbm_value, it),
                )
            }
            state.distance?.let {
                KeyValueColumn(
                    key = stringResource(R.string.prx_distance),
                    value = stringResource(R.string.prx_distance_value, it),
                )
            }
        }
        // Without the TX power the distance is not known, so the RSSI is shown.
        val showDistance = state.txPower != null
        val history = if (showDistance) state.distanceHistory else state.rssiHistory
        if (history.size > 1) {
            Text(
                text = stringResource(if (showDistance) R.string.prx_graph_distance else R.string.prx_graph_rssi),
                style = MaterialTheme.typography.labelMedium,
            )
            TimeGraph(
                samples = remember(history) { history.map { TimedValue(it.time, it.value) } },
                showDots = true,
                range = if (showDistance) 0f..2f else -90f..-40f,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp),
            )
        }
        if (state.txPower != null) {
            Text(
                text = stringResource(R.string.prx_distance_guide),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The alerts this phone was asked by the device to signal. */
@Composable
private fun PhoneSection(
    state: PRXData,
    onClickEvent: (PRXEvent) -> Unit,
) {
    val alerting = state.localAlarmLevel != AlarmLevel.NONE
    ScreenSection {
        SectionTitle(
            painter = rememberVectorPainter(Icons.Default.PhoneAndroid),
            title = stringResource(R.string.prx_phone),
        )
        SectionRow {
            KeyValueColumn(
                key = stringResource(R.string.prx_phone_alert),
                value = state.localAlarmLevel.displayName(),
            )
            // Always shown, so that the card doesn't change its size when the alert starts or stops.
            Button(
                onClick = { onClickEvent(PRXEvent.OnMuteAlarm) },
                enabled = alerting,
            ) {
                Text(text = stringResource(R.string.prx_phone_mute))
            }
        }
        KeyValueColumn(
            key = stringResource(R.string.prx_phone_link_loss),
            value = state.localLinkLossAlarmLevel.displayName(),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.prx_phone_sound),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = state.isSoundEnabled,
                onCheckedChange = { onClickEvent(PRXEvent.OnSoundEnabledChanged(it)) },
            )
        }
    }
}

@Composable
private fun AlarmLevel.displayName(): String = when (this) {
    AlarmLevel.NONE -> stringResource(R.string.prx_alert_none)
    AlarmLevel.MILD -> stringResource(R.string.prx_alert_mild)
    AlarmLevel.HIGH -> stringResource(R.string.prx_alert_high)
}

@Composable
private fun AlarmLevel.linkLossDescription(): String = when (this) {
    AlarmLevel.NONE -> stringResource(R.string.prx_link_loss_none)
    AlarmLevel.MILD -> stringResource(R.string.prx_link_loss_mild)
    AlarmLevel.HIGH -> stringResource(R.string.prx_link_loss_high)
}

@Preview(showBackground = true)
@Composable
private fun PRXContentPreview() {
    PRXContent(
        state = PRXData(
            isImmediateAlertSupported = true,
            remoteAlarmLevel = AlarmLevel.MILD,
            txPower = -8,
            rssi = -50,
            rssiHistory = listOf(-52, -50, -51, -49, -50).mapIndexed { i, rssi ->
                RssiSample(System.currentTimeMillis() - (5 - i) * 1000L, rssi)
            },
            localAlarmLevel = AlarmLevel.HIGH,
            localLinkLossAlarmLevel = AlarmLevel.MILD,
        ),
        onClickEvent = {},
    )
}
