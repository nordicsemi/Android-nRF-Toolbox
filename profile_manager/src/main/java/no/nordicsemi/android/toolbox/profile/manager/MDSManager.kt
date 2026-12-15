package no.nordicsemi.android.toolbox.profile.manager

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import no.nordicsemi.android.log.LogContract
import no.nordicsemi.android.observability.ObservabilityManager
import no.nordicsemi.android.observability.bluetooth.MonitoringAndDiagnosticsProfile
import no.nordicsemi.android.observability.data.ChunksEmitter
import no.nordicsemi.android.toolbox.lib.utils.spec.MDS_SERVICE_UUID
import no.nordicsemi.kotlin.ble.client.Peripheral
import no.nordicsemi.kotlin.ble.client.RemoteService
import no.nordicsemi.kotlin.log.Log
import timber.log.Timber
import no.nordicsemi.android.toolbox.lib.utils.Profile as ServiceType

class MDSManager(
    context: Context,
    deviceId: String,
    onFound: (ServiceManager) -> Unit,
    onReady: (ServiceManager) -> Unit,
) : SimpleServiceManager(MDS_SERVICE_UUID, deviceId, "MDS", onFound, onReady) {
    override val profile: ServiceType = ServiceType.MDS
    private val tag = "MDS ($deviceId)"

    val manager: ObservabilityManager = ObservabilityManager.create(context)
        .apply {
            logger = Log.Sink { _, l, _, t, messageBuilder ->
                when (l) {
                    Log.Level.WARN -> Timber.tag(tag).w(messageBuilder())
                    Log.Level.ERROR -> Timber.tag(tag).e(messageBuilder())
                    Log.Level.ASSERT -> Timber.tag(tag).wtf(messageBuilder())
                    else -> Timber.tag(tag).log(LogContract.Log.Level.APPLICATION, t, messageBuilder())
                }
            }
        }

    // MonitoringAndDiagnosticsProfile is a class, so MDSManager can't extend it.
    // Instead, let's just all  `prepare` and `initialize` protected methods from this profile.
    // We must override the class to make them visible from outside.
    private val impl = object : MonitoringAndDiagnosticsProfile() {
        public override fun prepare(peripheral: Peripheral<*, *>, service: RemoteService) = super.prepare(peripheral, service)
        suspend fun run(peripheral: Peripheral<*, *>, scope: CoroutineScope) = scope.initialize(peripheral)
    }

    override fun prepare(peripheral: Peripheral<*, *>, service: RemoteService) {
        impl.prepare(peripheral, service)
        manager.disconnect()
        manager.connect(impl)
    }

    override suspend fun CoroutineScope.initialize(peripheral: Peripheral<*, *>) {
        // The MDS view shows the state of the service. It is ready when it has been set up,
        // and the device can stream the data. The initialization runs until the service is closed.
        launch {
            manager.state.first { it.state is ChunksEmitter.State.Ready }
            ready()
        }
        impl.run(peripheral, this)
    }
}