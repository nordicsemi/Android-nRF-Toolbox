package no.nordicsemi.android.toolbox.profile.manager

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import no.nordicsemi.android.toolbox.lib.utils.spec.IMMEDIATE_ALERT_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.LINK_LOSS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.TX_POWER_SERVICE_UUID
import no.nordicsemi.android.toolbox.profile.parser.prx.AlarmLevel
import no.nordicsemi.android.toolbox.profile.parser.prx.AlarmLevelParser
import no.nordicsemi.android.toolbox.profile.parser.prx.AlertLevelInputParser
import no.nordicsemi.kotlin.ble.core.CharacteristicProperty
import no.nordicsemi.kotlin.ble.core.OperationStatus
import no.nordicsemi.kotlin.ble.core.Permission
import no.nordicsemi.kotlin.ble.core.and
import no.nordicsemi.kotlin.ble.server.LocalServer
import no.nordicsemi.kotlin.ble.server.WriteResponse
import kotlin.uuid.Uuid

/** The UUID of the Alert Level characteristic of the Link Loss and Immediate Alert services. */
internal val ALERT_LEVEL_CHARACTERISTIC_UUID = Uuid.parse("00002A06-0000-1000-8000-00805f9b34fb")

/** The UUID of the TX Power Level characteristic of the TX Power Service. */
internal val TX_POWER_LEVEL_CHARACTERISTIC_UUID = Uuid.parse("00002A07-0000-1000-8000-00805f9b34fb")

/**
 * The GATT services of this phone, which are used by the Proximity profile.
 *
 * Both devices of a Proximity connection have the Link Loss Service, where the alert level
 * signalled by the device when the link is lost is set, and may have the Immediate Alert Service,
 * which is written to make the device alert, and the TX Power Service. The phone declares all
 * of them, so the connected device can use them. They are defined once, in the local server of
 * the central manager, see [setupProximityServices].
 */
object ProximityLocalServices {

    /** The UUIDs of the local services needed by the Proximity profile. */
    val UUIDS = listOf(LINK_LOSS_SERVICE_UUID, IMMEDIATE_ALERT_SERVICE_UUID, TX_POWER_SERVICE_UUID)

    /** The TX power of the phone, in dBm. Android does not tell it, so 0 dBm is assumed. */
    private const val TX_POWER_DBM: Byte = 0

    private val lock = Mutex()

    /**
     * Defines the services of the Proximity profile in the local server, unless it already has
     * them.
     *
     * The services are shared by all the connected devices, while the profile uses the views of
     * them for a single device. The writes of a device are validated here.
     */
    suspend fun setup(server: LocalServer<*>) = lock.withLock {
        if (server.services.value.any { it.uuid == LINK_LOSS_SERVICE_UUID }) return@withLock

        val services = server.setup {
            // The alert level signalled by this phone when the link to the device is lost.
            Service(LINK_LOSS_SERVICE_UUID) {
                Characteristic(
                    uuid = ALERT_LEVEL_CHARACTERISTIC_UUID,
                    properties = CharacteristicProperty.READ and CharacteristicProperty.WRITE,
                    permissions = Permission.READ and Permission.WRITE,
                )
            }
            // The alert signalled by this phone immediately.
            Service(IMMEDIATE_ALERT_SERVICE_UUID) {
                Characteristic(
                    uuid = ALERT_LEVEL_CHARACTERISTIC_UUID,
                    property = CharacteristicProperty.WRITE_WITHOUT_RESPONSE,
                    permission = Permission.WRITE,
                )
            }
            Service(TX_POWER_SERVICE_UUID) {
                Characteristic(
                    uuid = TX_POWER_LEVEL_CHARACTERISTIC_UUID,
                    property = CharacteristicProperty.READ,
                    permission = Permission.READ,
                )
            }
        }

        fun alertLevel(serviceUuid: Uuid) = services.first { it.uuid == serviceUuid }
            .characteristics.first { it.uuid == ALERT_LEVEL_CHARACTERISTIC_UUID }

        // An alert level must be one of the three values. Anything else is rejected.
        val linkLoss = alertLevel(LINK_LOSS_SERVICE_UUID)
        val immediateAlert = alertLevel(IMMEDIATE_ALERT_SERVICE_UUID)
        listOf(linkLoss, immediateAlert).forEach { characteristic ->
            characteristic.onWrite {
                if (AlarmLevelParser.parse(value) != null) {
                    WriteResponse.Success
                } else {
                    WriteResponse.Failure(OperationStatus.ValueNotAllowed)
                }
            }
        }
        // By default, there is no alert.
        linkLoss.setValue(AlertLevelInputParser.parse(AlarmLevel.NONE))
        immediateAlert.setValue(AlertLevelInputParser.parse(AlarmLevel.NONE))
        services.first { it.uuid == TX_POWER_SERVICE_UUID }
            .characteristics.first { it.uuid == TX_POWER_LEVEL_CHARACTERISTIC_UUID }
            .setValue(byteArrayOf(TX_POWER_DBM))
    }
}

/** Defines the services of the Proximity profile, see [ProximityLocalServices.setup]. */
suspend fun LocalServer<*>.setupProximityServices() = ProximityLocalServices.setup(this)
