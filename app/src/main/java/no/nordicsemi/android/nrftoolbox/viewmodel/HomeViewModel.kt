package no.nordicsemi.android.nrftoolbox.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import no.nordicsemi.android.analytics.AppAnalytics
import no.nordicsemi.android.analytics.Link
import no.nordicsemi.android.analytics.LinkOpenEvent
import no.nordicsemi.android.service.profile.ProfileServiceManager
import no.nordicsemi.android.service.profile.ServiceApi
import javax.inject.Inject

internal data class HomeViewState(
    val connectedDevices: Map<String, ServiceApi.DeviceData> = emptyMap(),
)

internal const val GITHUB_REPO_URL = "https://github.com/nordicsemi/Android-nRF-Toolbox"
internal const val NORDIC_DEV_ZONE_URL = "https://devzone.nordicsemi.com/"

@HiltViewModel
internal class HomeViewModel @Inject constructor(
    private val profileServiceManager: ProfileServiceManager,
    private val analytics: AppAnalytics,
) : ViewModel() {
    private val _state = MutableStateFlow(HomeViewState())
    val state = _state.asStateFlow()
    private var api: ServiceApi? = null

    init {
        viewModelScope.launch {
            val api = profileServiceManager.bindService().also { this@HomeViewModel.api = it }

            // Observe connected devices from the repository
            api.devices
                .onEach { devices ->
                    _state.update { currentState ->
                        currentState.copy(connectedDevices = devices)
                    }
                }
                .launchIn(viewModelScope)
        }
    }

    /**
     * Handles the events that are not navigation. Navigation and opening links is done by the view.
     */
    fun onClickEvent(event: UiEvent) {
        when (event) {
            is UiEvent.OnDisconnectClick -> api?.disconnect(event.deviceAddress)

            // Log the events for analytics.
            UiEvent.OnGitHubClick -> analytics.logEvent(LinkOpenEvent(Link.GITHUB))
            UiEvent.OnNordicDevZoneClick -> analytics.logEvent(LinkOpenEvent(Link.DEV_ZONE))

            UiEvent.OnConnectDeviceClick,
            is UiEvent.OnDeviceClick -> {}
        }
    }

    override fun onCleared() {
        profileServiceManager.unbindService()
    }

}