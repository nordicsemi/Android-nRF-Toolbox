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
import no.nordicsemi.android.toolbox.lib.utils.spec.CGMS_SERVICE_UUID
import no.nordicsemi.android.toolbox.profile.data.CGMRecordWithSequenceNumber
import no.nordicsemi.android.toolbox.profile.manager.repository.CGMRepository
import no.nordicsemi.android.toolbox.profile.parser.cgms.CGMFeatureParser
import no.nordicsemi.android.toolbox.profile.parser.cgms.CGMMeasurementParser
import no.nordicsemi.android.toolbox.profile.parser.cgms.CGMSpecificOpsControlPointDataParser
import no.nordicsemi.android.toolbox.profile.parser.cgms.CGMSpecificOpsControlPointParser
import no.nordicsemi.android.toolbox.profile.parser.cgms.CGMStatusParser
import no.nordicsemi.android.toolbox.profile.parser.cgms.data.CGMErrorCode
import no.nordicsemi.android.toolbox.profile.parser.cgms.data.CGMOpCode
import no.nordicsemi.android.toolbox.profile.parser.common.WorkingMode
import no.nordicsemi.android.toolbox.profile.parser.gls.RecordAccessControlPointInputParser
import no.nordicsemi.android.toolbox.profile.parser.gls.RecordAccessControlPointParser
import no.nordicsemi.android.toolbox.profile.parser.gls.data.NumberOfRecordsData
import no.nordicsemi.android.toolbox.profile.parser.gls.data.RecordAccessControlPointData
import no.nordicsemi.android.toolbox.profile.parser.gls.data.RequestStatus
import no.nordicsemi.android.toolbox.profile.parser.gls.data.ResponseData
import no.nordicsemi.android.toolbox.profile.parser.racp.RACPOpCode
import no.nordicsemi.android.toolbox.profile.parser.racp.RACPResponseCode
import no.nordicsemi.kotlin.ble.client.Peripheral
import no.nordicsemi.kotlin.ble.client.RemoteCharacteristic
import no.nordicsemi.kotlin.ble.client.RemoteService
import timber.log.Timber
import kotlin.uuid.Uuid
import no.nordicsemi.android.toolbox.lib.utils.Profile as ServiceType

private val CGM_MEASUREMENT_UUID = Uuid.parse("00002AA7-0000-1000-8000-00805f9b34fb")
private val CGM_FEATURE_UUID = Uuid.parse("00002AA8-0000-1000-8000-00805f9b34fb")
private val CGM_STATUS_UUID = Uuid.parse("00002AA9-0000-1000-8000-00805f9b34fb")
private val CGM_OPS_CONTROL_POINT_UUID = Uuid.parse("00002AAC-0000-1000-8000-00805f9b34fb")
private val RACP_UUID = Uuid.parse("00002A52-0000-1000-8000-00805f9b34fb")

class CGMManager(
    deviceId: String,
    onFound: (ServiceManager) -> Unit,
    onReady: (ServiceManager) -> Unit,
) : SimpleServiceManager(CGMS_SERVICE_UUID, deviceId, "CGMS", onFound, onReady) {
    override val profile: ServiceType = ServiceType.CGM
    private val tag = "CGM ($deviceId)"

    val repository = CGMRepository()

    private lateinit var measurementCharacteristic: RemoteCharacteristic
    private lateinit var racpCharacteristic: RemoteCharacteristic
    private lateinit var opsControlPointCharacteristic: RemoteCharacteristic
    private var featureCharacteristic: RemoteCharacteristic? = null
    private var statusCharacteristic: RemoteCharacteristic? = null

    private var sessionStartTime: Long = 0
    private var recordAccessRequestInProgress = false
    private var secured = false

    override fun prepare(peripheral: Peripheral<*, *>, service: RemoteService) {
        measurementCharacteristic = service.characteristics.first { it.uuid == CGM_MEASUREMENT_UUID }
        require(measurementCharacteristic.isSubscribable()) { "CGM measurement characteristic must have NOTIFY or INDICATE" }
        racpCharacteristic = service.characteristics.first { it.uuid == RACP_UUID }
        require(racpCharacteristic.isWritable()) { "RACP characteristic must be writable" }
        require(racpCharacteristic.isSubscribable()) { "RACP characteristic must be subscribable" }
        opsControlPointCharacteristic = service.characteristics.first { it.uuid == CGM_OPS_CONTROL_POINT_UUID }
        require(opsControlPointCharacteristic.isWritable()) { "CGM Ops Control Point characteristic must be writable" }
        require(opsControlPointCharacteristic.isSubscribable()) { "CGM Ops Control Point characteristic must be subscribable" }
        featureCharacteristic = service.characteristics.firstOrNull { it.uuid == CGM_FEATURE_UUID }
        statusCharacteristic = service.characteristics.firstOrNull { it.uuid == CGM_STATUS_UUID }
    }

    override suspend fun CoroutineScope.initialize(peripheral: Peripheral<*, *>) {
        measurementCharacteristic.subscribe()
            .mapNotNull { CGMMeasurementParser.parse(it) }
            .onEach { cgmRecords ->
                Timber.tag(tag).log(Log.Level.APPLICATION, cgmRecords.toString())
                if (sessionStartTime == 0L && !recordAccessRequestInProgress) {
                    val timeOffset = cgmRecords.minOf { it.timeOffset }
                    sessionStartTime = System.currentTimeMillis() - timeOffset * 60000L
                }
                cgmRecords.map {
                    val timestamp = sessionStartTime + it.timeOffset * 60000L
                    CGMRecordWithSequenceNumber(it.timeOffset, it, timestamp)
                }.also { repository.onMeasurementDataReceived(it) }
            }
            .onCompletion { repository.clear() }
            .catch { Timber.tag(tag).e(it) }
            .launchIn(this)

        racpCharacteristic.subscribe()
            .mapNotNull { RecordAccessControlPointParser.parse(it) }
            .onEach { onAccessControlPointDataReceived(it, this) }
            .catch { Timber.tag(tag).e(it) }
            .launchIn(this)

        opsControlPointCharacteristic.subscribe()
            .mapNotNull { CGMSpecificOpsControlPointParser.parse(it) }
            .onEach { result ->
                Timber.tag(tag).log(Log.Level.APPLICATION, result.toString())
                when {
                    result.isOperationCompleted &&
                            result.requestCode == CGMOpCode.START_SESSION ->
                        sessionStartTime = System.currentTimeMillis()

                    result.requestCode == CGMOpCode.START_SESSION &&
                            result.errorCode == CGMErrorCode.CGM_ERROR_PROCEDURE_NOT_COMPLETED ->
                        sessionStartTime = 0

                    result.requestCode == CGMOpCode.STOP_SESSION ->
                        sessionStartTime = 0
                }
            }
            .onCompletion { repository.clear() }
            .catch { Timber.tag(tag).e(it) }
            .launchIn(this)

        launch {
            featureCharacteristic
                ?.takeIf { it.isReadable() }
                ?.let {
                    try {
                        Timber.tag(tag).v("Reading CGM feature...")
                        val envelope = CGMFeatureParser.parse(it.read())
                        Timber.tag(tag).log(Log.Level.APPLICATION, "Features: $envelope")
                        val e2eCrcSupported = envelope?.features?.e2eCrcSupported ?: false
                        secured = e2eCrcSupported
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.tag(tag).e("Error reading CGM feature: ${e.message}")
                    }
                }

            statusCharacteristic
                ?.takeIf { it.isReadable() }
                ?.let { statusData ->
                    try {
                        Timber.tag(tag).v("Reading CGM status...")
                        CGMStatusParser.parse(statusData.read())?.let {
                            Timber.tag(tag).log(Log.Level.APPLICATION, "Status: $it")
                            if (!it.status.sessionStopped) {
                                sessionStartTime =
                                    System.currentTimeMillis() - it.timeOffset * 60000L
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.tag(tag).e("Error reading CGM status: ${e.message}")
                    }
                }

            if (sessionStartTime == 0L) {
                try {
                    Timber.tag(tag).v("Starting CGM session...")
                    opsControlPointCharacteristic.write(
                        data = CGMSpecificOpsControlPointDataParser.startSession(secured),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.tag(tag).e("Error starting CGM session: ${e.message}")
                }
            }
        }

        ready()
    }

    private fun onAccessControlPointDataReceived(
        data: RecordAccessControlPointData,
        scope: CoroutineScope,
    ) {
        scope.launch {
            when (data) {
                is NumberOfRecordsData -> onNumberOfRecordsReceived(data.numberOfRecords)
                is ResponseData -> when (data.responseCode) {
                    RACPResponseCode.RACP_RESPONSE_SUCCESS ->
                        onRecordAccessOperationCompleted(data.requestCode)
                    RACPResponseCode.RACP_ERROR_NO_RECORDS_FOUND ->
                        onRecordAccessOperationCompletedWithNoRecordsFound()
                    else -> onRecordAccessOperationError(data.responseCode)
                }
            }
        }
    }

    private fun onRecordAccessOperationError(responseCode: RACPResponseCode) {
        repository.updateNewRequestStatus(
            when (responseCode) {
                RACPResponseCode.RACP_ERROR_OP_CODE_NOT_SUPPORTED -> RequestStatus.NOT_SUPPORTED
                else -> RequestStatus.FAILED
            },
        )
    }

    private fun onRecordAccessOperationCompletedWithNoRecordsFound() {
        repository.updateNewRequestStatus(RequestStatus.SUCCESS)
    }

    private fun onRecordAccessOperationCompleted(requestCode: RACPOpCode) {
        repository.updateNewRequestStatus(
            when (requestCode) {
                RACPOpCode.RACP_OP_CODE_ABORT_OPERATION -> RequestStatus.ABORTED
                else -> RequestStatus.SUCCESS
            },
        )
    }

    private suspend fun onNumberOfRecordsReceived(numberOfRecords: Int) {
        val state = repository.data
        val highestSequenceNumber = state.value.records
            .maxByOrNull { it.sequenceNumber }?.sequenceNumber ?: -1

        if (numberOfRecords > 0) {
            try {
                racpCharacteristic.write(
                    data = if (state.value.records.isNotEmpty())
                        RecordAccessControlPointInputParser.reportStoredRecordsGreaterThenOrEqualTo(
                            highestSequenceNumber.toShort()
                        )
                    else
                        RecordAccessControlPointInputParser.reportAllStoredRecords(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(tag).e(e)
                repository.updateNewRequestStatus(RequestStatus.FAILED)
                return
            }
        }
        repository.updateNewRequestStatus(RequestStatus.SUCCESS)
    }

    suspend fun requestRecord(workingMode: WorkingMode) {
        repository.clearState()
        repository.updateNewRequestStatus(RequestStatus.PENDING)
        repository.updateWorkingMode(workingMode)
        try {
            racpCharacteristic.write(
                data = when (workingMode) {
                    WorkingMode.ALL -> RecordAccessControlPointInputParser.reportNumberOfAllStoredRecords()
                    WorkingMode.LAST -> RecordAccessControlPointInputParser.reportLastStoredRecord()
                    WorkingMode.FIRST -> RecordAccessControlPointInputParser.reportFirstStoredRecord()
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(tag).e(e)
            repository.updateNewRequestStatus(RequestStatus.FAILED)
        }
    }
}
