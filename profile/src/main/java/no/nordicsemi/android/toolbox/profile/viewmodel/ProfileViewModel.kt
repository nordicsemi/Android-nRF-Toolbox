package no.nordicsemi.android.toolbox.profile.viewmodel

import android.content.Context
import android.content.Intent
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.ViewModel
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import no.nordicsemi.android.analytics.AppAnalytics
import no.nordicsemi.android.analytics.Link
import no.nordicsemi.android.analytics.LinkOpenEvent
import no.nordicsemi.android.common.logger.LoggerLauncher
import no.nordicsemi.android.log.ILogSession
import no.nordicsemi.android.service.profile.ProfileServiceManager
import no.nordicsemi.android.service.profile.ServiceApi
import no.nordicsemi.android.toolbox.profile.ProfileKey
import no.nordicsemi.android.toolbox.profile.manager.ChannelSoundingManager
import no.nordicsemi.kotlin.ble.client.android.Peripheral
import no.nordicsemi.kotlin.ble.core.ConnectionState

private const val LOGGER_PACKAGE_NAME = "no.nordicsemi.android.log"

@HiltViewModel(assistedFactory = ProfileViewModel.Factory::class)
internal class ProfileViewModel @AssistedInject constructor(
    private val profileServiceManager: ProfileServiceManager,
    private val analytics: AppAnalytics,
    @param:ApplicationContext private val context: Context,
    @Assisted key: ProfileKey,
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(key: ProfileKey): ProfileViewModel
    }

    val address: String = key.address
    val name: String? = key.name

    private lateinit var peripheral: Peripheral
    private lateinit var serviceApi: ServiceApi
    private var logSession: ILogSession? = null

    private val _uiState = MutableStateFlow<ProfileUiState>(ProfileUiState.Loading)
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            serviceApi = profileServiceManager.bindService()
            peripheral = serviceApi.getPeripheral(address)
            connectToPeripheral()
            observeConnectedDevices()
            observerDisconnection()
        }
    }

    override fun onCleared() {
        profileServiceManager.unbindService()
    }

    private fun observeConnectedDevices() {
        serviceApi.devices
            .mapNotNull { devices -> devices[address] }
            .onEach { deviceData ->
                logSession = serviceApi.getLogSession(address)

                // The device may be in Connecting or Connected state.
                // When in Connecting, the ProfileUiState is Loading.
                when (deviceData.connectionState) {
                    ConnectionState.Connecting -> {
                        _uiState.value = ProfileUiState.Loading
                    }
                    ConnectionState.Connected -> {
                        _uiState.value = ProfileUiState.Connected(deviceData)
                    }
                    else -> {}
                }
            }
            .launchIn(viewModelScope)
    }

    private fun observerDisconnection() {
        serviceApi.disconnectionEvent
            .filter { it.address == address }
            .onEach { event ->
                // Close the active channel sounding session, if any, before dropping the state.
                closeActiveChannelSoundingSession()
                _uiState.value = ProfileUiState.Disconnected(event.reason)
            }
            .launchIn(viewModelScope)
    }

    /**
     * Closes the ranging session of the connected device's [ChannelSoundingManager], if present.
     */
    private fun closeActiveChannelSoundingSession() {
        (_uiState.value as? ProfileUiState.Connected)?.deviceData?.services
            ?.filterIsInstance<ChannelSoundingManager>()
            ?.firstOrNull()
            ?.closeSession()
    }

    /**
     * Connect to the peripheral with the given address.
     *
     * Before connecting, the service must be bound.
     * The service will be started if not already running.
     */
    private fun connectToPeripheral() {
        if (peripheral.isDisconnected) {
            profileServiceManager.connectToPeripheral(address, name)
        }
    }

    fun onEvent(event: ConnectionEvent) {
        when (event) {
            ConnectionEvent.DisconnectEvent -> {
                // If the profile is channel sounding, stop the ranging session before disconnecting.
                closeActiveChannelSoundingSession()
                serviceApi.disconnect(address)
            }

            ConnectionEvent.NavigateUp -> {
                // The navigation itself is done by the screen.
                // Disconnect only if services are missing, otherwise leave connected
                if ((_uiState.value as? ProfileUiState.Connected)?.deviceData?.notSupported == true) {
                    serviceApi.disconnect(address)
                }
            }

            ConnectionEvent.OnRetryClicked -> {
                _uiState.value = ProfileUiState.Loading
                connectToPeripheral()
            }

            ConnectionEvent.OnForgetClicked -> {
                viewModelScope.launch {
                    serviceApi.forget(address)
                    connectToPeripheral()
                }
            }

            ConnectionEvent.OpenLoggerEvent -> openLogger()
        }
    }

    private fun openLogger() {
        analytics.logEvent(LinkOpenEvent(Link.LOGGER))
        // The session is null when nRF Logger refused to create it, for example when the app
        // was not granted the LOG permission (it was installed before nRF Logger). In that case
        // LoggerLauncher would open Google Play, even if nRF Logger is installed.
        val launchIntent = context.packageManager.getLaunchIntentForPackage(LOGGER_PACKAGE_NAME)
        if (logSession == null && launchIntent != null) {
            context.startActivity(launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            LoggerLauncher.launch(context, logSession)
        }
    }
}