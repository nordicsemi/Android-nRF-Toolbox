package no.nordicsemi.android.toolbox.profile.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import no.nordicsemi.android.toolbox.profile.manager.PRXManager
import no.nordicsemi.android.toolbox.profile.parser.prx.AlarmLevel

internal sealed interface PRXEvent {
    /** Sets the alert level the device signals when the link is lost. */
    data class OnLinkLossAlarmLevelChanged(val level: AlarmLevel) : PRXEvent
    /** Asks the device to alert, or to stop. */
    data class OnRemoteAlarmLevelChanged(val level: AlarmLevel) : PRXEvent
    /** Stops the alarm of this phone, which was requested by the device. */
    data object OnMuteAlarm : PRXEvent
    /** Enables or disables the sound and the vibration of the alerts of this phone. */
    data class OnSoundEnabledChanged(val enabled: Boolean) : PRXEvent
}

@HiltViewModel(assistedFactory = PRXViewModel.Factory::class)
internal class PRXViewModel @AssistedInject constructor(
    @Assisted private val manager: PRXManager,
) : ViewModel() {

    @AssistedFactory
    interface Factory { fun create(manager: PRXManager): PRXViewModel }

    val state = manager.repository.data

    fun onEvent(event: PRXEvent) {
        when (event) {
            is PRXEvent.OnLinkLossAlarmLevelChanged -> viewModelScope.launch {
                manager.setLinkLossAlarmLevel(event.level)
            }

            is PRXEvent.OnRemoteAlarmLevelChanged -> viewModelScope.launch {
                manager.alert(event.level)
            }

            PRXEvent.OnMuteAlarm -> manager.muteAlarm()

            is PRXEvent.OnSoundEnabledChanged -> manager.setSoundEnabled(event.enabled)
        }
    }
}
