package no.nordicsemi.android.toolbox.profile.manager

import android.content.Context
import no.nordicsemi.android.toolbox.lib.utils.spec.BATTERY_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.BPS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.CGMS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.RANGING_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.CSC_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.DFU_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.DDF_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.DIS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.EXPERIMENTAL_BUTTONLESS_DFU_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.GLS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.HRS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.HTS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.LINK_LOSS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.LBS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.LEGACY_DFU_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.MDS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.QUICK_START_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.RSCS_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.SMP_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.THROUGHPUT_SERVICE_UUID
import no.nordicsemi.android.toolbox.lib.utils.spec.UART_SERVICE_UUID
import no.nordicsemi.kotlin.ble.client.android.CentralManager
import kotlin.uuid.Uuid

object ServiceManagerFactory {

    private val knownServiceUuids: Set<Uuid> = setOf(
        BATTERY_SERVICE_UUID,
        BPS_SERVICE_UUID,
        CSC_SERVICE_UUID,
        CGMS_SERVICE_UUID,
        DDF_SERVICE_UUID,
        GLS_SERVICE_UUID,
        HTS_SERVICE_UUID,
        HRS_SERVICE_UUID,
        RSCS_SERVICE_UUID,
        LINK_LOSS_SERVICE_UUID,
        THROUGHPUT_SERVICE_UUID,
        UART_SERVICE_UUID,
        RANGING_SERVICE_UUID,
        LBS_SERVICE_UUID,
        DFU_SERVICE_UUID,
        SMP_SERVICE_UUID,
        MDS_SERVICE_UUID,
        LEGACY_DFU_SERVICE_UUID,
        EXPERIMENTAL_BUTTONLESS_DFU_SERVICE_UUID,
        QUICK_START_SERVICE_UUID,
        DIS_SERVICE_UUID,
    )

    fun isKnownService(uuid: Uuid): Boolean = uuid in knownServiceUuids

    fun createAllManagers(
        context: Context,
        centralManager: CentralManager,
        deviceId: String,
        onReady: (ServiceManager) -> Unit,
    ): List<ServiceManager> = listOf(
        BatteryManager(deviceId, onReady),
        BPSManager(deviceId, onReady),
        CSCManager(deviceId, onReady),
        CGMManager(deviceId, onReady),
        DDFSManager(deviceId, onReady),
        GLSManager(deviceId, onReady),
        HTSManager(deviceId, onReady),
        HRSManager(deviceId, onReady),
        RSCSManager(deviceId, onReady),
        PRXManager(AlarmPlayer(context), deviceId, onReady),
        ThroughputManager(deviceId, onReady),
        UARTManager(deviceId, onReady),
        ChannelSoundingManager(context, deviceId, onReady),
        LBSManager(deviceId, onReady),
        DFUManager(DFU_SERVICE_UUID, deviceId, onReady),
        SMPManager(centralManager, deviceId, onReady),
        DFUManager(LEGACY_DFU_SERVICE_UUID, deviceId, onReady),
        DFUManager(EXPERIMENTAL_BUTTONLESS_DFU_SERVICE_UUID, deviceId, onReady),
        MDSManager(context, deviceId, onReady),
        QuickStartManager(deviceId, onReady),
        DISManager(deviceId, onReady),
    )
}
