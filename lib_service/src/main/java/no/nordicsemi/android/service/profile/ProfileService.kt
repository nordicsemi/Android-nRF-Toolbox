package no.nordicsemi.android.service.profile

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import no.nordicsemi.android.analytics.AppAnalytics
import no.nordicsemi.android.analytics.DFUType
import no.nordicsemi.android.analytics.ProfileConnectedEvent
import no.nordicsemi.android.log.timber.nRFLoggerTree
import no.nordicsemi.android.service.NotificationService
import no.nordicsemi.android.toolbox.lib.utils.spec.LEGACY_DFU_SERVICE_UUID
import no.nordicsemi.android.toolbox.profile.manager.DFUManager
import no.nordicsemi.android.toolbox.profile.manager.SMPManager
import no.nordicsemi.android.toolbox.profile.manager.ServiceManager
import no.nordicsemi.android.toolbox.profile.manager.ServiceManagerFactory
import no.nordicsemi.android.toolbox.profile.manager.setupProximityServices
import no.nordicsemi.kotlin.ble.client.RemoteServices
import no.nordicsemi.kotlin.ble.client.android.BondState
import no.nordicsemi.kotlin.ble.client.android.CentralManager
import no.nordicsemi.kotlin.ble.client.android.CentralManager.ConnectionOptions
import no.nordicsemi.kotlin.ble.client.android.Peripheral
import no.nordicsemi.kotlin.ble.core.ConnectionState
import timber.log.Timber
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

@AndroidEntryPoint
internal class ProfileService : NotificationService() {
    companion object {
        const val DEVICE_ADDRESS = "deviceAddress"
        const val DEVICE_NAME = "deviceName"

        /** How long to wait for a device that restarts on purpose. */
        private val RESTART_TIMEOUT = 60.seconds
    }

    @Inject
    lateinit var centralManager: CentralManager
    @Inject
    lateinit var analytics: AppAnalytics

    private val binder = LocalBinder()
    private val managedConnections = mutableMapOf<String, Job>()
    private val loggers = mutableMapOf<String, nRFLoggerTree>()

    /** The devices that disconnected on purpose, e.g. to restart, and are being reconnected. */
    private val restarting = mutableSetOf<String>()

    private val _devices = MutableStateFlow<Map<String, ServiceApi.DeviceData>>(emptyMap())
    private val _disconnectionEvent = MutableSharedFlow<ServiceApi.DisconnectionEvent>()

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        val address = intent?.getStringExtra(DEVICE_ADDRESS)
        val name = intent?.getStringExtra(DEVICE_NAME)
        address?.let { address ->
            initLogger(address, name)
            connect(address)
        }
        return START_REDELIVER_INTENT
    }

    override fun onDestroy() {
        managedConnections.values.forEach { it.cancel() }
        loggers.values.forEach {
            try {
                Timber.uproot(it)
            } catch (_: IllegalArgumentException) {
                // Already uprooted, ignore.
            }
        }
        super.onDestroy()
    }

    /**
     * Initiates a connection to the peripheral with the given address.
     */
    private fun connect(address: String) {
        if (managedConnections.containsKey(address)) return

        val peripheral = centralManager.getPeripheralById(address) ?: run {
            Timber.tag(address).w("Peripheral with address $address not found.")
            return
        }

        val job = lifecycleScope.launch {
            // Called when a profile's service is found and validated, before it is initialized —
            // add the manager to _devices.services, which shows its UI. The UI shows a loading
            // state until the manager is ready.
            val onFound: (ServiceManager) -> Unit = { manager ->
                _devices.update { currentMap ->
                    val existingData = currentMap[address] ?: return@update currentMap
                    currentMap + (address to existingData.copy(
                        services = (existingData.services.filter { it !== manager } + manager)
                            .sortedBy { it.profile.ordinal },
                        knownProfiles = (existingData.knownProfiles + manager.profile).distinct()
                            .sortedBy { it.ordinal },
                        notSupported = false,
                    ))
                }
            }

            // Called when a profile's initialize() has done its job.
            val onReady: (ServiceManager) -> Unit = { manager ->
                analytics.logEvent(
                    when (manager) {
                        is DFUManager -> ProfileConnectedEvent(
                            profile = manager.profile,
                            // The experimental buttonless DFU is a part of the Secure DFU.
                            dfuType = when (manager.serviceUuid) {
                                LEGACY_DFU_SERVICE_UUID -> DFUType.LEGACY_DFU
                                else -> DFUType.SECURE_DFU
                            },
                        )
                        is SMPManager -> ProfileConnectedEvent(
                            profile = manager.profile,
                            dfuType = DFUType.SMP,
                            otaSupported = manager.otaSupported,
                        )
                        else -> ProfileConnectedEvent(manager.profile)
                    }
                )
            }

            // Register all known profiles before connecting. Each activates when its service
            // is discovered; prepare() validates characteristics, initialize() sets up streams.
            ServiceManagerFactory.createAllManagers(this@ProfileService, centralManager, address, onFound, onReady)
                .forEach { peripheral.profile(this, it, required = false) }

            // Track whether any known service was found after discovery.
            peripheral.services()
                .onEach { services ->
                    when (services) {
                        is RemoteServices.Unknown -> {
                            _devices.update { currentMap ->
                                val existingData = currentMap[address] ?: return@update currentMap
                                // The services are lost when the link is, but the managers
                                // are needed to tell that the device is just restarting.
                                if (existingData.services.any { it.isDisconnectExpected }) {
                                    return@update currentMap
                                }
                                currentMap + (address to existingData.copy(
                                    services = emptyList(),
                                    notSupported = null,
                                ))
                            }
                        }
                        is RemoteServices.Discovered -> {
                            val list = services.services
                            if (list.none { ServiceManagerFactory.isKnownService(it.uuid) }) {
                                _devices.update { currentMap ->
                                    val existingData = currentMap[address] ?: return@update currentMap
                                    currentMap + (address to existingData.copy(notSupported = true))
                                }
                            }
                        }
                        else -> {}
                    }
                }
                .launchIn(this)

            observeConnectionState(peripheral)

            // The Proximity profile also uses the services of this phone, which are defined in
            // its local server. This has to be done before connecting, so that the device finds
            // them when it discovers the services of this phone (and caches them).
            try {
                centralManager.server.setupProximityServices()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(address).e(e, "Failed to define the services of the Proximity profile")
            }

            try {
                centralManager.connect(peripheral, options = ConnectionOptions.AutoConnect(
                    automaticallyRequestHighestValueLength = true,
                ))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(address).e(e, "Failed to connect to $address")
            }
        }

        managedConnections[address] = job
    }

    /**
     * Observes the connection state of the given peripheral and updates the service state accordingly.
     */
    private fun CoroutineScope.observeConnectionState(peripheral: Peripheral) {
        // The state flow starts with the current state, which for a peripheral that is not connected
        // yet is Disconnected. It must not be treated as a disconnection, as it would remove the
        // logger (and the log session) just created for this connection.
        var connectionStarted = false
        peripheral.state
            .onEach { state ->
                if (state is ConnectionState.Connecting || state is ConnectionState.Connected) {
                    connectionStarted = true
                }

                // A device that restarts on purpose, e.g. after a firmware update, stays on
                // the list with its last state, until it's back.
                val address = peripheral.address
                if (address in restarting) {
                    if (state is ConnectionState.Connected) {
                        restarting.remove(address)
                        // The managers are initialized again.
                        _devices.update {
                            it + (address to (it[address]?.copy(connectionState = state, services = emptyList())
                                ?: ServiceApi.DeviceData(peripheral, state)))
                        }
                    }
                    return@onEach
                }
                // The link loss may be reported as Connecting, as the library tries to reconnect.
                val restartExpected = state !is ConnectionState.Connected
                if (restartExpected && _devices.value[address]?.services?.any { it.isDisconnectExpected } == true) {
                    Timber.tag(address).i("The device is restarting (state: $state)")
                    restarting.add(address)
                    reconnect(peripheral)
                    return@onEach
                }
                when (state) {
                    is ConnectionState.Disconnecting,
                    is ConnectionState.Disconnected -> if (!connectionStarted) return@onEach
                    else -> {}
                }
                when (state) {
                    is ConnectionState.Disconnecting -> {
                        _disconnectionEvent.emit(ServiceApi.DisconnectionEvent(peripheral.address))
                        handleDisconnection(peripheral.address)
                    }

                    is ConnectionState.Disconnected -> {
                        val reason = state.reason ?: ConnectionState.Disconnected.Reason.Success
                        _disconnectionEvent.emit(ServiceApi.DisconnectionEvent(peripheral.address, reason))
                        handleDisconnection(peripheral.address)
                    }

                    is ConnectionState.Connecting -> {
                        _devices.update {
                            it + (peripheral.address to (it[peripheral.address]?.copy(connectionState = state, services = emptyList())
                                ?: ServiceApi.DeviceData(peripheral, state)))
                        }
                    }

                    is ConnectionState.Connected -> {
                        _devices.update {
                            it + (peripheral.address to (it[peripheral.address]?.copy(connectionState = state)
                                ?: ServiceApi.DeviceData(peripheral, state)))
                        }
                    }
                }
            }
            .launchIn(this)
    }

    /**
     * Reconnects to a device that has disconnected on purpose and should be back soon.
     *
     * If the device does not come back in time, it's reported as disconnected.
     */
    private fun CoroutineScope.reconnect(peripheral: Peripheral) {
        launch {
            val address = peripheral.address
            try {
                withTimeout(RESTART_TIMEOUT) {
                    // The previous connection may still be closing, so the first attempts may fail.
                    while (true) {
                        try {
                            centralManager.connect(
                                peripheral,
                                options = ConnectionOptions.AutoConnect(automaticallyRequestHighestValueLength = true),
                            )
                            break
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.tag(address).w("Reconnection failed: ${e.message}, retrying")
                            delay(1.seconds)
                        }
                    }
                }
            } catch (e: CancellationException) {
                // Disconnected by the user, or the service was stopped.
                if (address !in restarting) throw e
                restarting.remove(address)
                _disconnectionEvent.emit(
                    ServiceApi.DisconnectionEvent(address, ConnectionState.Disconnected.Reason.Timeout(RESTART_TIMEOUT))
                )
                handleDisconnection(address)
            } catch (e: Exception) {
                Timber.tag(address).e(e, "Failed to reconnect to $address")
                restarting.remove(address)
                _disconnectionEvent.emit(
                    ServiceApi.DisconnectionEvent(address, ConnectionState.Disconnected.Reason.Unknown(-1))
                )
                handleDisconnection(address)
            }
        }
    }

    /**
     * Disconnects from the peripheral with the given address.
     */
    @SuppressLint("TimberExceptionLogging")
    private fun disconnect(address: String) {
        centralManager.getPeripheralById(address)?.let { peripheral ->
            lifecycleScope.launch {
                try {
                    peripheral.disconnect()
                } catch (e: Exception) {
                    Timber.tag(address).e(e, "Failed to disconnect from $address")
                }
                handleDisconnection(address)
            }
        }
    }

    private fun handleDisconnection(address: String) {
        restarting.remove(address)
        _devices.update { it - address }
        managedConnections[address]?.cancel()
        managedConnections.remove(address)
        uprootLogger(address)
        stopServiceIfNoDevices()
    }

    private fun stopServiceIfNoDevices() {
        if (_devices.value.isEmpty()) {
            stopForegroundService()
            stopSelf()
        }
    }

    /**
     * Initializes the logger if not already initialized.
     */
    private fun initLogger(deviceAddress: String, deviceName: String?) {
        if (loggers.contains(deviceAddress)) return

        val logger = object : nRFLoggerTree(this, deviceAddress, deviceName) {
            init {
                // Disable logging tags in nRF Logger.
                setLoggingTagsEnabled(false)
            }

            override fun isLoggable(tag: String?, priority: Int): Boolean {
                // Log general events or sent by the device with given address.
                val hasSession = super.isLoggable(tag, priority)
                val genericTag = tag == null || !tag.contains(":")
                val thisDevice = tag?.contains(deviceAddress) ?: false
                return hasSession && (genericTag || thisDevice)
            }

            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                // Don't log the stack trace in nRF Logger.
                super.log(priority, tag, message, null)
            }
        }
        loggers[deviceAddress] = logger.also { Timber.plant(it) }
    }

    /**
     * Uproots and clears the logger for the given device.
     */
    private fun uprootLogger(deviceAddress: String) {
        loggers[deviceAddress]?.let {
            try {
                Timber.uproot(it)
            } catch (_: IllegalArgumentException) {
                // Already uprooted, ignore.
            }
        }
        loggers.remove(deviceAddress)
    }

    // The Binder providing the public API.
    inner class LocalBinder : Binder(), ServiceApi {
        override val devices: StateFlow<Map<String, ServiceApi.DeviceData>>
            get() = _devices.asStateFlow()

        override val disconnectionEvent: SharedFlow<ServiceApi.DisconnectionEvent>
            get() = _disconnectionEvent.asSharedFlow()

        override fun disconnect(address: String) = this@ProfileService.disconnect(address)

        override fun getPeripheral(address: String) = centralManager.getPeripheralById(address)!!

        override fun getLogSession(address: String) = loggers[address]?.session

        override suspend fun createBond(address: String) {
            getPeripheral(address).ensureBonded()
        }

        override suspend fun forget(address: String) {
            try {
                // This method may throw: OperationFailedException(reason=Request Failed)
                getPeripheral(address).removeBond()
            } catch (e: Exception) {
                Timber.tag(address).e("Failed to remove bond information: ${e.message}")
            }
        }
    }

    /**
     * Ensures the peripheral is bonded. If not, initiates bonding.
     */
    private suspend fun Peripheral.ensureBonded() {
        if (this.bondState.value == BondState.Bonded) return
        createBond()
    }
}
