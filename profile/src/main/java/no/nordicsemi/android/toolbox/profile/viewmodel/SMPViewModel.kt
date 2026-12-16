package no.nordicsemi.android.toolbox.profile.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import no.nordicsemi.android.analytics.AppAnalytics
import no.nordicsemi.android.analytics.OTACheckEvent
import no.nordicsemi.android.analytics.OTANotSetUpAction
import no.nordicsemi.android.analytics.OTANotSetUpActionEvent
import no.nordicsemi.android.analytics.OTARestoreEvent
import no.nordicsemi.android.analytics.OTAResult
import no.nordicsemi.android.analytics.OTAUpdateEvent
import no.nordicsemi.android.toolbox.profile.data.FirmwareUpdateState
import no.nordicsemi.android.toolbox.profile.manager.SMPManager

@HiltViewModel(assistedFactory = SMPViewModel.Factory::class)
internal class SMPViewModel @AssistedInject constructor(
    @Assisted private val manager: SMPManager,
    private val analytics: AppAnalytics,
) : ViewModel() {

    @AssistedFactory
    interface Factory { fun create(manager: SMPManager): SMPViewModel }

    val state = manager.repository.data

    /** The operation started by the user, which the failure is reported for. */
    private var restoring: Boolean? = null

    init {
        // The results are reported from the state, as the update continues in the manager.
        viewModelScope.launch {
            state.map { it.state }.distinctUntilChanged().collect { state ->
                val result = when (state) {
                    is FirmwareUpdateState.Completed, is FirmwareUpdateState.Restored -> OTAResult.SUCCESS
                    is FirmwareUpdateState.Failed -> OTAResult.FAILED
                    else -> return@collect
                }
                // A failed check is not reported.
                when (restoring) {
                    true -> analytics.logEvent(OTARestoreEvent(result))
                    false -> analytics.logEvent(OTAUpdateEvent(result))
                    null -> {}
                }
                restoring = null
            }
        }
    }

    fun checkForUpdate() {
        analytics.logEvent(OTACheckEvent(supported = true))
        viewModelScope.launch { manager.checkForUpdate() }
    }

    /** Called when the user tries to check for updates on a device without nRF Cloud OTA. */
    fun onNotSupported() = analytics.logEvent(OTACheckEvent(supported = false))

    fun onNotSetUpAction(action: OTANotSetUpAction) =
        analytics.logEvent(OTANotSetUpActionEvent(action))

    fun update() {
        restoring = false
        analytics.logEvent(OTAUpdateEvent(OTAResult.STARTED))
        manager.update()
    }

    fun restore() {
        restoring = true
        analytics.logEvent(OTARestoreEvent(OTAResult.STARTED))
        manager.restore()
    }

    fun cancel() = manager.cancel()
}
