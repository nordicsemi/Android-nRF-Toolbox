package no.nordicsemi.android.toolbox.profile.manager

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import no.nordicsemi.android.toolbox.lib.utils.Profile as ServiceType
import no.nordicsemi.kotlin.ble.client.Peripheral
import no.nordicsemi.kotlin.ble.client.Profile
import no.nordicsemi.kotlin.ble.client.RemoteService
import no.nordicsemi.kotlin.ble.server.LocalService
import kotlin.uuid.Uuid

/**
 * Base class for all service managers.
 *
 * Each manager implements a BLE GATT profile and is registered on the
 * [no.nordicsemi.kotlin.ble.client.android.Peripheral] with `required = false`.
 * The `prepare` method validates required characteristics using [first] and [require].
 * If validation fails, the profile silently does not activate for that device.
 * The [initialize] method sets up subscriptions and reads initial values.
 *
 * Most profiles are based on a single service of the peripheral and extend [SimpleServiceManager].
 * Any other profile, e.g. one based on multiple services of the peripheral, some of which may be
 * optional, or one that also uses the services of this device, which are defined in the local
 * server of the central manager, extends this class directly and implements
 * `prepare(peripheral, remoteServices, localServices)`.
 *
 * @param requiredServiceUuids The UUIDs of the GATT services of the peripheral required by
 * the profile.
 * @param optionalServiceUuids The UUIDs of the GATT services of the peripheral that are used if
 * present.
 * @param localServiceUuids The UUIDs of the local GATT services the profile needs.
 * @param deviceId The address of the connected peripheral.
 * @param name A human-readable name for logging.
 * @param onFound Callback invoked when the service has been found and validated, before
 * [initialize] is called. The UI of the profile is shown then, so it should handle the state
 * in which the profile has not been initialized yet, e.g. show a loading indicator until
 * [isReady] is `true`.
 * @param onReady Callback invoked when the profile has been initialized, that is when the manager
 * calls [ready]. For profiles that wait until the end of their life in [initialize] this has to be
 * called explicitly, as soon as the initial values are read.
 */
abstract class ServiceManager(
    requiredServiceUuids: List<Uuid>,
    optionalServiceUuids: List<Uuid> = emptyList(),
    localServiceUuids: List<Uuid> = emptyList(),
    protected val deviceId: String,
    name: String? = null,
    private val onFound: (ServiceManager) -> Unit,
    private val onReady: (ServiceManager) -> Unit,
) : Profile(requiredServiceUuids, optionalServiceUuids, localServiceUuids, name) {

    private val _isReady = MutableStateFlow(false)

    /**
     * Whether the profile has been initialized, that is the initial values have been read and
     * the notifications enabled.
     *
     * It is `false` between the service being found and the manager calling [ready].
     */
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    final override fun prepare(
        peripheral: Peripheral<*, *>,
        remoteServices: List<RemoteService>,
        localServices: List<LocalService>,
    ) {
        prepareServices(peripheral, remoteServices, localServices)
        // Validation passed, the profile will be initialized. Show it.
        _isReady.value = false
        onFound(this)
    }

    /**
     * Validates the services and stores the references to their characteristics.
     *
     * Throws if the services do not match the profile, in which case it does not activate.
     */
    protected abstract fun prepareServices(
        peripheral: Peripheral<*, *>,
        remoteServices: List<RemoteService>,
        localServices: List<LocalService>,
    )

    /** Marks the profile as initialized. To be called when [initialize] has done its job. */
    protected fun ready() {
        _isReady.value = true
        onReady(this)
    }

    /** Stable identity for this manager instance, used as the Compose/ViewModel key. */
    val instanceId: String = "${deviceId}_${requiredServiceUuids.joinToString("_")}_${java.util.UUID.randomUUID()}"

    /** Returns the profile type enum used by the UI to select the correct screen. */
    abstract val profile: ServiceType

    /**
     * Whether the device is about to disconnect on purpose and will be back, for example
     * to restart after a firmware update.
     *
     * The service then keeps the device on the list, reconnects to it, and does not report
     * a disconnection. The managers are initialized again after the device is back.
     */
    open val isDisconnectExpected: Boolean
        get() = false
}

/**
 * Base class for the service managers based on a single GATT service.
 *
 * This works like [Profile.Simple].
 *
 * @param serviceUuid The UUID of the GATT service this manager handles.
 */
abstract class SimpleServiceManager(
    serviceUuid: Uuid,
    deviceId: String,
    name: String? = null,
    onFound: (ServiceManager) -> Unit,
    onReady: (ServiceManager) -> Unit,
) : ServiceManager(listOf(serviceUuid), emptyList(), emptyList(), deviceId, name, onFound, onReady) {

    final override fun prepareServices(
        peripheral: Peripheral<*, *>,
        remoteServices: List<RemoteService>,
        localServices: List<LocalService>,
    ) = prepare(peripheral, instance(remoteServices))

    /** Selects a single instance of the service. By default, the first one is used. */
    protected open fun instance(services: List<RemoteService>): RemoteService = services.first()

    /** Validates the [service] and stores the references to its characteristics. */
    protected abstract fun prepare(peripheral: Peripheral<*, *>, service: RemoteService)
}
