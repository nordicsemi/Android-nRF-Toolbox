package no.nordicsemi.android.toolbox.profile.manager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import no.nordicsemi.android.log.LogContract.Log
import no.nordicsemi.android.toolbox.lib.utils.spec.UART_SERVICE_UUID
import no.nordicsemi.android.toolbox.profile.manager.repository.UartRepository
import no.nordicsemi.kotlin.ble.client.Peripheral
import no.nordicsemi.kotlin.ble.client.RemoteCharacteristic
import no.nordicsemi.kotlin.ble.client.RemoteService
import no.nordicsemi.kotlin.ble.core.util.chunked
import timber.log.Timber
import kotlin.uuid.Uuid
import no.nordicsemi.android.toolbox.lib.utils.Profile as ServiceType

private val UART_RX_CHARACTERISTIC_UUID = Uuid.parse("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
private val UART_TX_CHARACTERISTIC_UUID = Uuid.parse("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")

class UARTManager(
    deviceId: String,
    onFound: (ServiceManager) -> Unit,
    onReady: (ServiceManager) -> Unit,
) : SimpleServiceManager(UART_SERVICE_UUID, deviceId, "UART", onFound, onReady) {
    override val profile: ServiceType = ServiceType.UART
    private val tag = "UART ($deviceId)"

    val repository = UartRepository()

    private lateinit var txCharacteristic: RemoteCharacteristic
    private lateinit var rxCharacteristic: RemoteCharacteristic

    override fun prepare(peripheral: Peripheral<*, *>, service: RemoteService) {
        txCharacteristic = service.characteristics.first { it.uuid == UART_TX_CHARACTERISTIC_UUID }
        rxCharacteristic = service.characteristics.first { it.uuid == UART_RX_CHARACTERISTIC_UUID }
        require(txCharacteristic.isSubscribable()) { "UART TX characteristic must have NOTIFY or INDICATE" }
        require(rxCharacteristic.isWritable()) { "UART RX characteristic must be writable" }
    }

    override suspend fun CoroutineScope.initialize(peripheral: Peripheral<*, *>) {
        txCharacteristic.subscribe()
            .map { String(it) to it }
            .onEach { (text, bytes) ->
                Timber.tag(tag).log(Log.Level.APPLICATION, "<- \"$text\" (${bytes.size} bytes)")
                repository.onNewMessageReceived(text)
            }
            .catch { Timber.tag(tag).e(it) }
            .onCompletion { repository.clear() }
            .launchIn(this)

        ready()
    }

    suspend fun sendText(message: String, maxWriteLength: Int) {
        try {
            message.toByteArray().chunked(maxWriteLength).forEach {
                rxCharacteristic.write(it)
                Timber.tag(tag).log(Log.Level.APPLICATION, "-> \"${String(it)}\" (${it.size} bytes)")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(tag).e("Sending text failed: ${e.message}")
        } finally {
            repository.onNewMessageSent(message)
        }
    }
}
