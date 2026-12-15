package no.nordicsemi.android.toolbox.profile.manager

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import no.nordicsemi.android.toolbox.lib.utils.spec.IMMEDIATE_ALERT_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.LINK_LOSS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.TX_POWER_SERVICE_UUID
import no.nordicsemi.android.toolbox.profile.parser.prx.AlarmLevel
import no.nordicsemi.kotlin.ble.client.Peripheral
import no.nordicsemi.kotlin.ble.client.RemoteCharacteristic
import no.nordicsemi.kotlin.ble.client.RemoteServices
import no.nordicsemi.kotlin.ble.client.android.CentralManager
import no.nordicsemi.kotlin.ble.client.android.mock.MockCentralManager
import no.nordicsemi.kotlin.ble.client.android.mock.mock
import no.nordicsemi.kotlin.ble.client.exception.OperationFailedException
import no.nordicsemi.kotlin.ble.client.mock.MockPeripheralServer
import no.nordicsemi.kotlin.ble.client.mock.PeripheralSpec
import no.nordicsemi.kotlin.ble.client.mock.Proximity
import no.nordicsemi.kotlin.ble.core.CharacteristicProperty
import no.nordicsemi.kotlin.ble.core.OperationStatus
import no.nordicsemi.kotlin.ble.core.Permission
import no.nordicsemi.kotlin.ble.core.WriteType
import no.nordicsemi.kotlin.ble.core.and
import no.nordicsemi.kotlin.ble.environment.android.mock.MockAndroidEnvironment
import no.nordicsemi.kotlin.ble.server.LocalCharacteristic
import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Tests of the Proximity profile, running against a simulated Proximity Reporter.
 *
 * The simulated device has a GATT server with the Link Loss Service and, optionally, the Immediate
 * Alert and TX Power services. It is also a client of the GATT server of the phone, which has all
 * of them, defined by [setupProximityServices].
 */
class PRXManagerTest {

    /** The alarm of the phone, which records what was signalled. */
    private class FakeAlarm : Alarm {
        override var onMuteRequested: (() -> Unit)? = null
        override var isSoundEnabled: Boolean = true
        var soundStopped = 0
            private set
        val played = mutableListOf<Pair<AlarmLevel, Duration?>>()
        var stopped = 0
            private set

        override fun play(level: AlarmLevel, duration: Duration?) {
            played += level to duration
        }

        override fun stop() {
            stopped++
        }

        override fun stopSound() {
            soundStopped++
        }
    }

    /** A request of the simulated device to the GATT server of the phone. */
    private class Request(
        val serviceUuid: kotlin.uuid.Uuid,
        val value: ByteArray,
        val writeType: WriteType,
    )

    /** The simulated Proximity Reporter. */
    private inner class Reporter(
        scope: CoroutineScope,
        immediateAlert: Boolean = true,
        txPower: Boolean = true,
        linkLoss: Boolean = true,
    ) {
        val server = MockPeripheralServer(scope) {
            if (linkLoss) {
                Service(LINK_LOSS_SERVICE_UUID) {
                    Characteristic(
                        uuid = ALERT_LEVEL_CHARACTERISTIC_UUID,
                        properties = CharacteristicProperty.READ and CharacteristicProperty.WRITE,
                        permissions = Permission.READ and Permission.WRITE,
                    )
                }
            }
            if (immediateAlert) {
                Service(IMMEDIATE_ALERT_SERVICE_UUID) {
                    Characteristic(
                        uuid = ALERT_LEVEL_CHARACTERISTIC_UUID,
                        property = CharacteristicProperty.WRITE_WITHOUT_RESPONSE,
                        permission = Permission.WRITE,
                    )
                }
            }
            if (txPower) {
                Service(TX_POWER_SERVICE_UUID) {
                    Characteristic(
                        uuid = TX_POWER_LEVEL_CHARACTERISTIC_UUID,
                        property = CharacteristicProperty.READ,
                        permission = Permission.READ,
                    )
                }
            }
        }

        private fun characteristic(serviceUuid: kotlin.uuid.Uuid, uuid: kotlin.uuid.Uuid): LocalCharacteristic =
            server.services.value.first { it.uuid == serviceUuid }.characteristics.first { it.uuid == uuid }

        val linkLossAlert get() = characteristic(LINK_LOSS_SERVICE_UUID, ALERT_LEVEL_CHARACTERISTIC_UUID)
        val immediateAlert get() = characteristic(IMMEDIATE_ALERT_SERVICE_UUID, ALERT_LEVEL_CHARACTERISTIC_UUID)
        val txPower get() = characteristic(TX_POWER_SERVICE_UUID, TX_POWER_LEVEL_CHARACTERISTIC_UUID)

        /** The requests the device sends to the GATT server of the phone, when it is connected. */
        val requests = Channel<Request>(Channel.UNLIMITED)

        /** The results of the requests: `null` if it succeeded, or the error. */
        val results = Channel<Throwable?>(Channel.UNLIMITED)

        val spec = PeripheralSpec.simulatePeripheral(identifier = ADDRESS) {
            advertising { CompleteLocalName("Reporter") }
            connectable(name = "Reporter", server = server)
            client { phone ->
                val services = phone
                    .services(listOf(LINK_LOSS_SERVICE_UUID, IMMEDIATE_ALERT_SERVICE_UUID, TX_POWER_SERVICE_UUID))
                    .filterIsInstance<RemoteServices.Discovered>()
                    .first { it.services.isNotEmpty() }
                    .services
                for (request in requests) {
                    results.send(
                        runCatching {
                            val alertLevel: RemoteCharacteristic = services.first { it.uuid == request.serviceUuid }
                                .characteristics.first { it.uuid == ALERT_LEVEL_CHARACTERISTIC_UUID }
                            alertLevel.write(request.value, request.writeType)
                        }.exceptionOrNull()
                    )
                }
            }
        }

        /** Sends a request to the GATT server of the phone, and returns the error, if it failed. */
        suspend fun write(serviceUuid: kotlin.uuid.Uuid, level: Byte, writeType: WriteType): Throwable? {
            requests.send(Request(serviceUuid, byteArrayOf(level), writeType))
            return results.receive()
        }
    }

    /** The phone with the Proximity profile running. */
    private class Phone(
        val central: MockCentralManager,
        val peripheral: no.nordicsemi.kotlin.ble.client.android.Peripheral,
        val manager: PRXManager,
        val alarm: FakeAlarm,
    )

    private suspend fun TestScope.connect(reporter: Reporter): Phone {
        val alarm = FakeAlarm()
        val central = CentralManager.mock(
            environment = MockAndroidEnvironment.Api31(
                isBluetoothEnabled = true,
                isBluetoothConnectPermissionGranted = true,
                isBluetoothScanPermissionGranted = true,
                isNeverForLocationFlagSet = true,
            ),
            scope = backgroundScope,
        ).apply { simulatePeripherals(listOf(reporter.spec)) }
        // The services of the phone are defined once, before the devices connect.
        central.server.setupProximityServices()

        val peripheral = central.scan(timeout = 10.seconds)
            .first { it.peripheral.identifier == ADDRESS }
            .peripheral
        val ready = CompletableDeferred<ServiceManager>()
        val manager = PRXManager(alarm, ADDRESS, onFound = {}) { ready.complete(it) }
        peripheral.profile(backgroundScope, manager, required = false)
        central.connect(peripheral)
        withTimeout(10.seconds) { ready.await() }
        return Phone(central, peripheral, manager, alarm)
    }

    @Test
    fun `the profile sets the link loss alert of the device when it connects`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)

        reporter.linkLossAlert.value.first { it.contentEquals(byteArrayOf(AlarmLevel.HIGH.value)) }

        assertEquals(AlarmLevel.HIGH, phone.manager.repository.data.value.linkLossAlarmLevel)
    }

    @Test
    fun `the link loss alert of the device can be changed`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)

        phone.manager.setLinkLossAlarmLevel(AlarmLevel.MILD)

        assertContentEquals(byteArrayOf(AlarmLevel.MILD.value), reporter.linkLossAlert.value.value)
        assertEquals(AlarmLevel.MILD, phone.manager.repository.data.value.linkLossAlarmLevel)
    }

    @Test
    fun `the TX power of the device is read`() = runTest {
        val reporter = Reporter(backgroundScope)
        // A signed value: -4 dBm.
        reporter.txPower.setValue(byteArrayOf(-4))
        val phone = connect(reporter)

        phone.manager.repository.data.first { it.txPower != null }

        assertEquals(-4, phone.manager.repository.data.value.txPower)
    }

    @Test
    fun `the RSSI of the connection is read periodically`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)

        withTimeout(10.seconds) { phone.manager.repository.data.first { it.rssiHistory.size >= 2 } }

        assertNotNull(phone.manager.repository.data.value.rssi)
    }

    @Test
    fun `the muting of the alert is requested from the alarm`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)
        assertNull(reporter.write(IMMEDIATE_ALERT_SERVICE_UUID, AlarmLevel.HIGH.value, WriteType.WITHOUT_RESPONSE))
        phone.manager.repository.data.first { it.localAlarmLevel == AlarmLevel.HIGH }

        // For example, the Mute action of the notification.
        phone.alarm.onMuteRequested!!.invoke()

        assertEquals(AlarmLevel.NONE, phone.manager.repository.data.value.localAlarmLevel)
    }

    @Test
    fun `the sound of the alerts can be disabled`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)
        assertTrue(phone.manager.repository.data.value.isSoundEnabled)

        phone.manager.setSoundEnabled(false)

        assertFalse(phone.alarm.isSoundEnabled)
        assertFalse(phone.manager.repository.data.value.isSoundEnabled)
        assertEquals(1, phone.alarm.soundStopped)
    }

    @Test
    fun `the device is asked to alert immediately`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)
        assertTrue(phone.manager.repository.data.value.isImmediateAlertSupported)

        phone.manager.alert(AlarmLevel.HIGH)

        reporter.immediateAlert.value.first { it.contentEquals(byteArrayOf(AlarmLevel.HIGH.value)) }
        assertEquals(AlarmLevel.HIGH, phone.manager.repository.data.value.remoteAlarmLevel)

        phone.manager.alert(AlarmLevel.NONE)

        reporter.immediateAlert.value.first { it.contentEquals(byteArrayOf(AlarmLevel.NONE.value)) }
        assertEquals(AlarmLevel.NONE, phone.manager.repository.data.value.remoteAlarmLevel)
    }

    @Test
    fun `a device with the Link Loss Service only is supported`() = runTest {
        val reporter = Reporter(backgroundScope, immediateAlert = false, txPower = false)
        val phone = connect(reporter)

        // Asking such a device to alert does nothing.
        phone.manager.alert(AlarmLevel.HIGH)

        assertFalse(phone.manager.repository.data.value.isImmediateAlertSupported)
        assertEquals(AlarmLevel.NONE, phone.manager.repository.data.value.remoteAlarmLevel)
        assertNull(phone.manager.repository.data.value.txPower)
        reporter.linkLossAlert.value.first { it.contentEquals(byteArrayOf(AlarmLevel.HIGH.value)) }
    }

    @Test
    fun `a device without the Link Loss Service is not used`() = runTest {
        val reporter = Reporter(backgroundScope, linkLoss = false)
        val alarm = FakeAlarm()
        val central = CentralManager.mock(
            environment = MockAndroidEnvironment.Api31(
                isBluetoothEnabled = true,
                isBluetoothConnectPermissionGranted = true,
                isBluetoothScanPermissionGranted = true,
                isNeverForLocationFlagSet = true,
            ),
            scope = backgroundScope,
        ).apply { simulatePeripherals(listOf(reporter.spec)) }
        central.server.setupProximityServices()
        val peripheral = central.scan(timeout = 10.seconds).first { it.peripheral.identifier == ADDRESS }.peripheral
        var ready = false
        peripheral.profile(backgroundScope, PRXManager(alarm, ADDRESS, onFound = {}) { ready = true }, required = false)

        central.connect(peripheral)
        peripheral.services().filterIsInstance<RemoteServices.Discovered>().first()
        testScheduler.advanceUntilIdle()

        assertFalse(ready)
    }

    @Test
    fun `the phone alerts when the device asks for it`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)

        assertNull(reporter.write(IMMEDIATE_ALERT_SERVICE_UUID, AlarmLevel.HIGH.value, WriteType.WITHOUT_RESPONSE))
        phone.manager.repository.data.first { it.localAlarmLevel == AlarmLevel.HIGH }

        assertEquals(listOf<Pair<AlarmLevel, Duration?>>(AlarmLevel.HIGH to null), phone.alarm.played)

        // The device stops the alert.
        assertNull(reporter.write(IMMEDIATE_ALERT_SERVICE_UUID, AlarmLevel.NONE.value, WriteType.WITHOUT_RESPONSE))
        phone.manager.repository.data.first { it.localAlarmLevel == AlarmLevel.NONE }

        assertEquals(AlarmLevel.NONE, phone.alarm.played.last().first)
    }

    @Test
    fun `the alarm of the phone can be muted and requested again`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)
        assertNull(reporter.write(IMMEDIATE_ALERT_SERVICE_UUID, AlarmLevel.MILD.value, WriteType.WITHOUT_RESPONSE))
        phone.manager.repository.data.first { it.localAlarmLevel == AlarmLevel.MILD }
        val stopped = phone.alarm.stopped

        phone.manager.muteAlarm()

        assertEquals(AlarmLevel.NONE, phone.manager.repository.data.value.localAlarmLevel)
        assertEquals(stopped + 1, phone.alarm.stopped)
        // The device can ask for the alert again.
        assertNull(reporter.write(IMMEDIATE_ALERT_SERVICE_UUID, AlarmLevel.MILD.value, WriteType.WITHOUT_RESPONSE))
        phone.manager.repository.data.first { it.localAlarmLevel == AlarmLevel.MILD }
        assertEquals(AlarmLevel.MILD, phone.alarm.played.last().first)
    }

    @Test
    fun `the device sets the link loss alert of the phone`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)

        assertNull(reporter.write(LINK_LOSS_SERVICE_UUID, AlarmLevel.MILD.value, WriteType.WITH_RESPONSE))

        phone.manager.repository.data.first { it.localLinkLossAlarmLevel == AlarmLevel.MILD }
    }

    @Test
    fun `a value that is not an alert level is rejected by the phone`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)

        val error = reporter.write(LINK_LOSS_SERVICE_UUID, 7, WriteType.WITH_RESPONSE)

        assertEquals(OperationStatus.ValueNotAllowed, assertFailsWith<OperationFailedException> { throw error!! }.reason)
        assertEquals(AlarmLevel.NONE, phone.manager.repository.data.value.localLinkLossAlarmLevel)
    }

    @Test
    fun `the phone alerts when the link is lost`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)
        assertNull(reporter.write(LINK_LOSS_SERVICE_UUID, AlarmLevel.HIGH.value, WriteType.WITH_RESPONSE))
        phone.manager.repository.data.first { it.localLinkLossAlarmLevel == AlarmLevel.HIGH }

        reporter.spec.simulateProximityChange(Proximity.OUT_OF_RANGE)
        phone.peripheral.awaitDisconnection()
        // The profile is stopped when the services are invalidated.
        testScheduler.runCurrent()

        assertEquals(listOf<Pair<AlarmLevel, Duration?>>(AlarmLevel.HIGH to 10.seconds), phone.alarm.played)
    }

    @Test
    fun `the alert of the link loss ends when the device is connected again`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)

        // Nothing was playing, but the alarm is stopped each time the profile starts.
        assertTrue(phone.alarm.stopped >= 1)
    }

    @Test
    fun `the phone does not alert when the user disconnects`() = runTest {
        val reporter = Reporter(backgroundScope)
        val phone = connect(reporter)
        assertNull(reporter.write(LINK_LOSS_SERVICE_UUID, AlarmLevel.HIGH.value, WriteType.WITH_RESPONSE))
        phone.manager.repository.data.first { it.localLinkLossAlarmLevel == AlarmLevel.HIGH }

        phone.peripheral.disconnect()
        // The profile is stopped when the services are invalidated.
        testScheduler.runCurrent()

        assertTrue(phone.alarm.played.isEmpty())
    }

    private companion object {
        const val ADDRESS = "AA:BB:CC:DD:EE:01"
    }
}
