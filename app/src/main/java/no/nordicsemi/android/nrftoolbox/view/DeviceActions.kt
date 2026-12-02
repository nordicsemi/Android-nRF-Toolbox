package no.nordicsemi.android.nrftoolbox.view

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import no.nordicsemi.android.nrftoolbox.R
import no.nordicsemi.android.service.profile.ServiceApi
import no.nordicsemi.android.toolbox.profile.manager.PRXManager
import no.nordicsemi.android.toolbox.profile.parser.prx.AlarmLevel

/**
 * Returns the quick actions of the services of the device, shown in the footer of the device card,
 * or `null` if there are none at the moment.
 */
@Composable
internal fun ServiceApi.DeviceData.actions(): (@Composable RowScope.() -> Unit)? {
    val manager = services.filterIsInstance<PRXManager>().firstOrNull() ?: return null
    val data by manager.repository.data.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val canFind = data.isImmediateAlertSupported
    val isFinding = data.remoteAlarmLevel != AlarmLevel.NONE
    val isPhoneAlerting = data.localAlarmLevel != AlarmLevel.NONE
    if (!canFind && !isPhoneAlerting) return null

    return {
        // Asks the device to alert (High), or to stop.
        if (canFind) {
            val level = if (isFinding) AlarmLevel.NONE else AlarmLevel.HIGH
            val onClick: () -> Unit = { scope.launch { manager.alert(level) } }
            val label = stringResource(if (isFinding) R.string.prx_action_stop else R.string.prx_action_find)
            val icon = if (isFinding) Icons.Default.NotificationsOff else Icons.Default.NotificationsActive
            if (isFinding) {
                Button(onClick = onClick) { ActionContent(icon, label) }
            } else {
                OutlinedButton(onClick = onClick) { ActionContent(icon, label) }
            }
        }
        // Stops the alert of the phone, requested by the device.
        if (isPhoneAlerting) {
            Button(onClick = { manager.muteAlarm() }) {
                ActionContent(Icons.Default.NotificationsOff, stringResource(R.string.prx_action_mute))
            }
        }
    }
}

@Composable
private fun ActionContent(icon: ImageVector, text: String) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Text(text = text, modifier = Modifier.padding(start = 8.dp))
}
