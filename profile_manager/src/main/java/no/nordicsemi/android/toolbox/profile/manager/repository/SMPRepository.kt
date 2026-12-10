package no.nordicsemi.android.toolbox.profile.manager.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import no.nordicsemi.android.toolbox.profile.data.FirmwareUpdateState
import no.nordicsemi.android.toolbox.profile.data.SMPServiceData

class SMPRepository {
    private val _data = MutableStateFlow(SMPServiceData())
    val data: StateFlow<SMPServiceData> = _data.asStateFlow()

    fun setDeviceInfo(currentVersion: String?, updatesSupported: Boolean) {
        _data.update { it.copy(currentVersion = currentVersion, updatesSupported = updatesSupported) }
    }

    fun setPreviousVersion(version: String?) {
        _data.update { it.copy(previousVersion = version) }
    }

    fun setState(state: FirmwareUpdateState) {
        _data.update { it.copy(state = state) }
    }

    fun clear() {
        _data.value = SMPServiceData()
    }
}
