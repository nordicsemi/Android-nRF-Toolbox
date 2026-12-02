package no.nordicsemi.android.toolbox.profile.manager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import no.nordicsemi.android.log.LogContract.Log
import no.nordicsemi.android.toolbox.lib.utils.Profile as ServiceType
import no.nordicsemi.android.toolbox.lib.utils.spec.IMMEDIATE_ALERT_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.LINK_LOSS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.TX_POWER_SERVICE_UUID
import no.nordicsemi.android.toolbox.profile.manager.repository.PRXRepository
import no.nordicsemi.android.toolbox.profile.parser.prx.AlarmLevel
import no.nordicsemi.android.toolbox.profile.parser.prx.AlarmLevelParser
import no.nordicsemi.android.toolbox.profile.parser.prx.AlertLevelInputParser
import no.nordicsemi.android.toolbox.profile.parser.prx.PRXData
import no.nordicsemi.kotlin.ble.client.Peripheral
import no.nordicsemi.kotlin.ble.client.RemoteCharacteristic
import no.nordicsemi.kotlin.ble.client.RemoteService
import no.nordicsemi.kotlin.ble.core.ConnectionState
import no.nordicsemi.kotlin.ble.core.WriteType
import no.nordicsemi.kotlin.ble.server.LocalCharacteristic
import no.nordicsemi.kotlin.ble.server.LocalService
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

/**
 * The Proximity profile.
 *
 * Both devices have the Link Loss Service, and may have the Immediate Alert Service and the TX
 * Power Service. The services of the connected device are the *remote* ones, and the services of
 * this phone, defined in its local server (see [ProximityLocalServices]), the *local* ones.
 *
 * * The phone sets the alert level the remote device signals when the link is lost
 *   (remote Link Loss Service), and may ask it to alert immediately (remote Immediate Alert
 *   Service). It also reads the TX power of the remote device.
 * * The remote device sets the alert level this phone signals when the link is lost (local Link
 *   Loss Service), and may ask it to alert immediately (local Immediate Alert Service).
 *
 * Only the Link Loss Service is required of the remote device.
 *
 * @param alarm Signals the alerts requested by the remote device.
 */
class PRXManager(
    private val alarm: Alarm,
    deviceId: String,
    onReady: (ServiceManager) -> Unit,
) : ServiceManager(
    requiredServiceUuids = listOf(LINK_LOSS_SERVICE_UUID),
    optionalServiceUuids = listOf(IMMEDIATE_ALERT_SERVICE_UUID, TX_POWER_SERVICE_UUID),
    localServiceUuids = ProximityLocalServices.UUIDS,
    deviceId = deviceId,
    name = "Proximity",
    onReady = onReady,
) {
    override val profile: ServiceType = ServiceType.PRX
    private val tag = "PRX ($deviceId)"

    val repository = PRXRepository()

    private lateinit var linkLossCharacteristic: RemoteCharacteristic
    private var immediateAlertCharacteristic: RemoteCharacteristic? = null
    private var txPowerCharacteristic: RemoteCharacteristic? = null
    private lateinit var localLinkLossCharacteristic: LocalCharacteristic
    private lateinit var localImmediateAlertCharacteristic: LocalCharacteristic

    override fun prepare(
        peripheral: Peripheral<*, *>,
        remoteServices: List<RemoteService>,
        localServices: List<LocalService>,
    ) {
        // The Link Loss Service is required.
        linkLossCharacteristic = remoteServices.first { it.uuid == LINK_LOSS_SERVICE_UUID }
            .characteristics.first { it.uuid == ALERT_LEVEL_CHARACTERISTIC_UUID }
        require(linkLossCharacteristic.isWritable()) { "Link Loss Alert Level must be writable" }

        // The Immediate Alert and TX Power services are optional.
        immediateAlertCharacteristic = remoteServices.firstOrNull { it.uuid == IMMEDIATE_ALERT_SERVICE_UUID }
            ?.characteristics?.firstOrNull { it.uuid == ALERT_LEVEL_CHARACTERISTIC_UUID }
            ?.takeIf { it.isWritable() }
        txPowerCharacteristic = remoteServices.firstOrNull { it.uuid == TX_POWER_SERVICE_UUID }
            ?.characteristics?.firstOrNull { it.uuid == TX_POWER_LEVEL_CHARACTERISTIC_UUID }
            ?.takeIf { it.isReadable() }

        // The local services are views of the shared services for this device.
        localLinkLossCharacteristic = localServices.first { it.uuid == LINK_LOSS_SERVICE_UUID }
            .characteristics.first { it.uuid == ALERT_LEVEL_CHARACTERISTIC_UUID }
        localImmediateAlertCharacteristic = localServices.first { it.uuid == IMMEDIATE_ALERT_SERVICE_UUID }
            .characteristics.first { it.uuid == ALERT_LEVEL_CHARACTERISTIC_UUID }
    }

    override suspend fun CoroutineScope.initialize(peripheral: Peripheral<*, *>) {
        // The remote device asks this phone to alert. The writes are validated by the local server.
        localImmediateAlertCharacteristic.writes
            .map { AlarmLevelParser.parse(it.value) }
            .filterNotNull()
            .onEach { level ->
                Timber.tag(tag).log(Log.Level.APPLICATION, "The device asked to alert: $level")
                repository.updateLocalAlarmLevel(level)
                alarm.play(level)
            }
            .launchIn(this)
        // The remote device sets the alert level of this phone for the case the link is lost.
        localLinkLossCharacteristic.writes
            .map { AlarmLevelParser.parse(it.value) }
            .filterNotNull()
            .onEach { level ->
                Timber.tag(tag).log(Log.Level.APPLICATION, "The device set the link loss alert: $level")
                repository.updateLocalLinkLossAlarmLevel(level)
            }
            .launchIn(this)

        repository.updateImmediateAlertSupported(immediateAlertCharacteristic != null)
        onReady(this@PRXManager)

        // The alert of the link loss ends when the device is connected again.
        alarm.stop()
        alarm.onMuteRequested = ::muteAlarm
        repository.updateSoundEnabled(alarm.isSoundEnabled)

        try {
            // The remote device alerts when the link is lost.
            setLinkLossAlarmLevel(repository.data.value.linkLossAlarmLevel)
            readTxPower()
            // The signal strength is read periodically to estimate the distance.
            launch { pollRssi(peripheral) }
            awaitCancellation()
        } finally {
            onDisconnected(peripheral)
        }
    }

    /** Sets the alert level the remote device signals when the link is lost. */
    suspend fun setLinkLossAlarmLevel(level: AlarmLevel) {
        try {
            Timber.tag(tag).v("Setting the link loss alert to $level...")
            linkLossCharacteristic.write(AlertLevelInputParser.parse(level), WriteType.WITH_RESPONSE)
            Timber.tag(tag).log(Log.Level.APPLICATION, "Link loss alert set to $level")
            repository.updateLinkLossAlarmLevel(level)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(tag).e(e, "Error writing the link loss alert level")
        }
    }

    /**
     * Asks the remote device to alert, or to stop for [AlarmLevel.NONE].
     *
     * It does nothing if the remote device does not have the Immediate Alert Service.
     */
    suspend fun alert(level: AlarmLevel) {
        val characteristic = immediateAlertCharacteristic ?: return
        try {
            Timber.tag(tag).v("Asking the device to alert: $level...")
            characteristic.write(AlertLevelInputParser.parse(level), WriteType.WITHOUT_RESPONSE)
            Timber.tag(tag).log(Log.Level.APPLICATION, "Asked the device to alert: $level")
            repository.updateRemoteAlarmLevel(level)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(tag).e(e, "Error writing the immediate alert level")
        }
    }

    /** Stops the alarm of this phone, which was requested by the remote device. */
    fun muteAlarm() {
        alarm.stop()
        // The alert is over, until the device asks for it again.
        repository.updateLocalAlarmLevel(AlarmLevel.NONE)
    }

    /** Enables or disables the sound and the vibration of the alerts of this phone. */
    fun setSoundEnabled(enabled: Boolean) {
        alarm.isSoundEnabled = enabled
        repository.updateSoundEnabled(enabled)
        // Silence the alert that is playing.
        if (!enabled) alarm.stopSound()
    }

    private suspend fun pollRssi(peripheral: Peripheral<*, *>) {
        while (true) {
            try {
                val rssi = peripheral.readRssi()
                // 127 or -127 mean that the RSSI is not available. Such values would distort the graph.
                if (PRXData.isValidRssi(rssi)) {
                    repository.updateRssi(rssi)
                } else {
                    Timber.tag(tag).d("Ignoring invalid RSSI: $rssi")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(tag).d(e, "Error reading the RSSI")
            }
            delay(RSSI_INTERVAL)
        }
    }

    private suspend fun readTxPower() {
        val characteristic = txPowerCharacteristic ?: return
        try {
            Timber.tag(tag).v("Reading the TX power...")
            // The TX Power Level is a signed 8-bit value in dBm.
            val value = characteristic.read().firstOrNull()?.toInt() ?: return
            Timber.tag(tag).log(Log.Level.APPLICATION, "TX power: $value dBm")
            repository.updateTxPower(value)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(tag).e(e, "Error reading the TX power")
        }
    }

    /** Called when the profile stops: the alarm of this phone is stopped, or the link loss is signalled. */
    private fun onDisconnected(peripheral: Peripheral<*, *>) {
        alarm.stop()
        val state = peripheral.state.value
        Timber.tag(tag).d("Profile stopped, connection state: $state")
        // With AutoConnect the peripheral is already reconnecting when the profile stops, so the
        // reason of the disconnection is not available. The disconnect requested by the user is
        // reported as Disconnecting or Disconnected, so Connecting means that the link was lost.
        val isLinkLoss = state is ConnectionState.Connecting ||
            state is ConnectionState.Disconnected && (
                state.reason is ConnectionState.Disconnected.Reason.LinkLoss ||
                state.reason is ConnectionState.Disconnected.Reason.Timeout
            )
        val level = repository.data.value.localLinkLossAlarmLevel
        if (isLinkLoss && level != AlarmLevel.NONE) {
            Timber.tag(tag).log(Log.Level.APPLICATION, "The link was lost, signalling the alert: $level")
            alarm.play(level, LINK_LOSS_ALARM_DURATION)
        }
        repository.clear()
    }

    companion object {
        /** How long the phone signals the alert after the link was lost. */
        private val LINK_LOSS_ALARM_DURATION = 10.seconds

        /** How often the RSSI is read. */
        private val RSSI_INTERVAL = 1.seconds
    }
}
