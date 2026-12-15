package no.nordicsemi.android.toolbox.profile.manager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import no.nordicsemi.android.log.LogContract.Log
import no.nordicsemi.android.toolbox.lib.utils.spec.BATTERY_SERVICE_UUID
import no.nordicsemi.android.toolbox.profile.manager.repository.BatteryRepository
import no.nordicsemi.android.toolbox.profile.parser.battery.BatteryLevelParser
import no.nordicsemi.kotlin.ble.client.Peripheral
import no.nordicsemi.kotlin.ble.client.RemoteCharacteristic
import no.nordicsemi.kotlin.ble.client.RemoteService
import timber.log.Timber
import kotlin.uuid.Uuid
import no.nordicsemi.android.toolbox.lib.utils.Profile as ServiceType

private val BATTERY_LEVEL_CHARACTERISTIC_UUID: Uuid = Uuid.parse("00002A19-0000-1000-8000-00805f9b34fb")

class BatteryManager(
    deviceId: String,
    onFound: (ServiceManager) -> Unit,
    onReady: (ServiceManager) -> Unit,
) : SimpleServiceManager(BATTERY_SERVICE_UUID, deviceId, "Battery", onFound, onReady) {
    override val profile: ServiceType = ServiceType.BATTERY
    private val tag = "Battery ($deviceId)"

    val repository = BatteryRepository()

    private lateinit var batteryLevelCharacteristic: RemoteCharacteristic

    override fun prepare(peripheral: Peripheral<*, *>, service: RemoteService) {
        batteryLevelCharacteristic = service.characteristics.first { it.uuid == BATTERY_LEVEL_CHARACTERISTIC_UUID }
    }

    override suspend fun CoroutineScope.initialize(peripheral: Peripheral<*, *>) {
        if (batteryLevelCharacteristic.isSubscribable()) {
            Timber.tag(tag).v("Enabling battery level notifications...")
            batteryLevelCharacteristic
                .subscribe { Timber.tag(tag).v("Battery level notifications enabled") }
                .mapNotNull { BatteryLevelParser.parse(it) }
                .onEach {
                    Timber.tag(tag).log(Log.Level.APPLICATION, "Battery level: $it%")
                    repository.updateBatteryLevel(it)
                }
                .onCompletion { repository.clear() }
                .catch { Timber.tag(tag).e(it) }
                .launchIn(this)
        }

        if (batteryLevelCharacteristic.isReadable()) {
            launch {
                try {
                    Timber.tag(tag).v("Reading battery level...")
                    BatteryLevelParser.parse(batteryLevelCharacteristic.read())?.let {
                        Timber.tag(tag).log(Log.Level.APPLICATION, "Battery level: $it%")
                        repository.updateBatteryLevel(it)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.tag(tag).e("Reading battery level failed: ${e.message}")
                }
            }
        }

        ready()
    }
}
