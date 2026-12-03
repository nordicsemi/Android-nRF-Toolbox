package no.nordicsemi.android.toolbox.profile.manager.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import no.nordicsemi.android.toolbox.profile.parser.prx.AlarmLevel
import no.nordicsemi.android.toolbox.profile.parser.prx.PRXData
import no.nordicsemi.android.toolbox.profile.parser.prx.RssiSample

class PRXRepository {
    private val _data = MutableStateFlow(PRXData())
    val data: StateFlow<PRXData> = _data.asStateFlow()

    fun updateLinkLossAlarmLevel(level: AlarmLevel) {
        _data.update { it.copy(linkLossAlarmLevel = level) }
    }

    fun updateImmediateAlertSupported(supported: Boolean) {
        _data.update { it.copy(isImmediateAlertSupported = supported) }
    }

    fun updateRemoteAlarmLevel(level: AlarmLevel) {
        _data.update { it.copy(remoteAlarmLevel = level) }
    }

    fun updateTxPower(txPower: Int) {
        _data.update { it.copy(txPower = txPower) }
    }

    fun updateRssi(rssi: Int, time: Long = System.currentTimeMillis()) {
        _data.update {
            it.copy(
                rssi = rssi,
                rssiHistory = (it.rssiHistory + RssiSample(time, rssi)).filter { s -> s.time > time - HISTORY_MILLIS },
            )
        }
    }

    fun updateSoundEnabled(enabled: Boolean) {
        _data.update { it.copy(isSoundEnabled = enabled) }
    }

    /** Sets the alert level requested by the remote device, or [AlarmLevel.NONE] when it is over or muted. */
    fun updateLocalAlarmLevel(level: AlarmLevel) {
        _data.update { it.copy(localAlarmLevel = level) }
    }

    fun updateLocalLinkLossAlarmLevel(level: AlarmLevel) {
        _data.update { it.copy(localLinkLossAlarmLevel = level) }
    }

    fun clear() {
        // The sound setting does not depend on the connection.
        _data.value = PRXData(isSoundEnabled = _data.value.isSoundEnabled)
    }

    private companion object {
        const val HISTORY_MILLIS = 40_000L
    }
}
