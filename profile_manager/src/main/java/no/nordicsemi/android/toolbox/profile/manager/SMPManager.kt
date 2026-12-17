package no.nordicsemi.android.toolbox.profile.manager

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.suspendCancellableCoroutine
import no.nordicsemi.android.log.LogContract.Log.Level
import no.nordicsemi.android.mcumgr.McuMgrCallback
import no.nordicsemi.android.mcumgr.ble.McuMgrBleTransport
import no.nordicsemi.android.mcumgr.ble.exception.McuMgrDisconnectedException
import no.nordicsemi.android.mcumgr.dfu.FirmwareUpgradeCallback
import no.nordicsemi.android.mcumgr.dfu.ZipPackage
import no.nordicsemi.android.mcumgr.dfu.mcuboot.FirmwareUpgradeManager
import no.nordicsemi.android.mcumgr.exception.McuMgrException
import no.nordicsemi.android.mcumgr.managers.DefaultManager
import no.nordicsemi.android.mcumgr.managers.ImageManager
import no.nordicsemi.android.mcumgr.response.dflt.McuMgrBootloaderInfoResponse
import no.nordicsemi.android.mcumgr.response.dflt.McuMgrOsResponse
import no.nordicsemi.android.mcumgr.response.dflt.McuMgrParamsResponse
import no.nordicsemi.android.mcumgr.response.img.McuMgrImageStateResponse
import no.nordicsemi.android.ota.DeviceInfo
import no.nordicsemi.android.ota.OtaManager
import no.nordicsemi.android.ota.ReleaseData
import no.nordicsemi.android.ota.ReleaseInformation
import no.nordicsemi.android.ota.mcumgr.MemfaultDeviceInfoResponse
import no.nordicsemi.android.ota.mcumgr.MemfaultManager
import no.nordicsemi.android.ota.mcumgr.MemfaultProjectKeyResponse
import no.nordicsemi.android.toolbox.lib.utils.spec.SMP_SERVICE_UUID
import no.nordicsemi.android.toolbox.profile.data.FirmwareRelease
import no.nordicsemi.android.toolbox.profile.data.FirmwareUpdateError
import no.nordicsemi.android.toolbox.profile.data.FirmwareUpdateState
import no.nordicsemi.android.toolbox.profile.manager.repository.SMPRepository
import no.nordicsemi.kotlin.ble.client.Peripheral
import no.nordicsemi.kotlin.ble.client.RemoteService
import no.nordicsemi.kotlin.ble.client.android.CentralManager
import no.nordicsemi.kotlin.log.Log
import no.nordicsemi.kotlin.log.timber.Timber
import timber.log.Timber
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import no.nordicsemi.android.toolbox.lib.utils.Profile as ServiceType
import no.nordicsemi.kotlin.ble.client.android.Peripheral as AndroidPeripheral

/**
 * Manages the firmware of a device with the SMP service, using nRF Cloud.
 *
 * The current version is read from the device using the nRF Cloud OTA group of the Mcu Manager.
 * The latest release is requested from nRF Cloud, downloaded, and sent to the device.
 */
class SMPManager(
    private val centralManager: CentralManager,
    deviceId: String,
    onFound: (ServiceManager) -> Unit,
    onReady: (ServiceManager) -> Unit,
) : SimpleServiceManager(SMP_SERVICE_UUID, deviceId, "SMP", onFound, onReady) {
    override val profile: ServiceType = ServiceType.DFU
    private val tag = "SMP ($deviceId)"

    val repository = SMPRepository()

    /**
     * Whether the device is set up with nRF Cloud OTA, or `null` until the device info has
     * been read.
     */
    val otaSupported: Boolean?
        get() = repository.data.value.updatesSupported

    private val otaManager = OtaManager()

    private var scope: CoroutineScope? = null
    private var transport: McuMgrBleTransport? = null
    private var deviceInfo: DeviceInfo? = null
    private var projectKey: String? = null
    private var release: ReleaseData? = null
    private var upgradeManager: FirmwareUpgradeManager? = null
    private var updateJob: Job? = null

    /** The release being installed, set when the device is about to restart with it. */
    @Volatile
    private var installing: FirmwareRelease? = null

    @Volatile
    private var uploading: Boolean = false

    /** The version being restored, set when the device is about to restart with it. */
    @Volatile
    private var restoring: String? = null

    /** The version that was running before restoring started. */
    private var restoringFrom: String? = null

    /** The hashes of the images in the other slots, which restoring confirms. */
    private var restoreHashes: List<ByteArray> = emptyList()

    override val isDisconnectExpected: Boolean
        get() = installing != null || restoring != null

    override fun prepare(peripheral: Peripheral<*, *>, service: RemoteService) {
        // The service is detected by its presence only; the transport sets it up itself.
    }

    override suspend fun CoroutineScope.initialize(peripheral: Peripheral<*, *>) {
        scope = this

        // The transport shares the connection with the app. It is not released, as that
        // would disconnect the device; it is closed together with the scope.
        val transport = McuMgrBleTransport(
            centralManager = centralManager,
            peripheral = peripheral as AndroidPeripheral,
            // The profile scope runs on the main thread, which is busy with the UI during
            // an upload. The transport is a child of the same job, so it's still closed with it.
            scope = this + Dispatchers.Default,
        )
        transport.setLogger(Log.Sink.Timber { _, level ->
            // Don't log SMP packets during upload.
            !uploading || level >= Log.Level.WARN
        })
        this@SMPManager.transport = transport

        // The library logs every GATT operation, which slows the upload down. The logger of the
        // central manager stays the only place deciding what is logged; during the upload this
        // one just lets through only INFO and above for this device.
        val centralLogger = peripheral.logger
        peripheral.logger = Log.Sink { category, level, source, throwable, message ->
            if (!uploading || level >= Log.Level.INFO) {
                centralLogger?.log(category, level, source, throwable, message)
            }
        }
        coroutineContext.job.invokeOnCompletion { peripheral.logger = centralLogger }

        try {
            val otaGroup = MemfaultManager(transport)
                .apply { setLogger(Log.Sink.Timber()) }
            val info = otaGroup.readInfo()
            val key = otaGroup.readProjectKey()
            deviceInfo = info.toDeviceInfo()
            projectKey = key.projectKey
            Timber.tag(tag).log(Level.APPLICATION, "Firmware version: ${info.currentVersion}")
            repository.setDeviceInfo(info.currentVersion, updatesSupported = true)
            installing?.let { release ->
                // The device has just restarted after the update.
                installing = null
                repository.setState(
                    if (info.currentVersion == release.version) {
                        FirmwareUpdateState.Completed(release)
                    } else {
                        FirmwareUpdateState.Failed(
                            error = FirmwareUpdateError.OTHER,
                            message = "The device started with version ${info.currentVersion} instead of ${release.version}.",
                        )
                    }
                )
            }
            restoring?.let { version ->
                // The device has just restarted after restoring the previous firmware.
                restoring = null
                val from = restoringFrom
                restoringFrom = null
                // The image list does not contain the revision (+xxxxxx) of the version.
                repository.setState(
                    when {
                        info.currentVersion.substringBefore('+') == version.substringBefore('+') ->
                            FirmwareUpdateState.Restored(version)
                        // The same firmware has started again. The bootloader did not swap
                        // the images, which is what downgrade prevention does.
                        info.currentVersion == from -> FirmwareUpdateState.Failed(
                            error = FirmwareUpdateError.DOWNGRADE_PREVENTED,
                        )
                        else -> FirmwareUpdateState.Failed(
                            error = FirmwareUpdateError.OTHER,
                            message = "The device started with version ${info.currentVersion} instead of $version.",
                        )
                    }
                )
            }
            readPreviousVersion(transport)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(tag).log(Level.WARNING, "Reading the device info failed: ${e.message}")
            installing = null
            restoring = null
            repository.setDeviceInfo(currentVersion = readActiveVersion(transport), updatesSupported = false)
        }
        ready()
    }

    /**
     * Asks nRF Cloud for the latest release for the device.
     */
    suspend fun checkForUpdate() {
        val info = deviceInfo ?: return
        val key = projectKey ?: return
        repository.setState(FirmwareUpdateState.Checking)
        try {
            when (val result = otaManager.getLatestRelease(info, key)) {
                is ReleaseInformation.UpToDate -> {
                    release = null
                    repository.setState(FirmwareUpdateState.UpToDate)
                }
                is ReleaseInformation.UpdateAvailable -> {
                    release = result.release
                    Timber.tag(tag).log(Level.APPLICATION, "Update available: ${result.release.appVersion}")
                    repository.setState(FirmwareUpdateState.UpdateAvailable(result.release.toRelease()))
                }
            }
        } catch (e: CancellationException) {
            repository.setState(FirmwareUpdateState.Idle)
            throw e
        } catch (e: Exception) {
            Timber.tag(tag).log(Level.WARNING, "Checking for update failed: ${e.message}")
            repository.setState(FirmwareUpdateState.Failed(e.toUpdateError(), e.message))
        }
    }

    /**
     * Downloads the latest release and sends it to the device.
     *
     * The update continues when the user leaves the screen.
     */
    fun update() {
        val data = release ?: return
        val transport = transport ?: return
        val scope = scope ?: return
        if (updateJob?.isActive == true) return
        val release = data.toRelease()

        updateJob = scope.launch {
            try {
                repository.setState(FirmwareUpdateState.Downloading(release))
                val binary = otaManager.download(data.location)
                    ?: throw IllegalStateException("The release has no content")
                // The release is either a signed image or a ZIP package with a manifest.
                val images = ZipPackage.toImageSet(binary.bytes)

                // Uploading is much faster with a short connection interval.
                transport.requestConnectionPriority()

                // Read McuMgr params to get number of available buffers.
                // This will allow uploading several packets "in parallel", without waiting
                // each time for a response.
                val osManager = DefaultManager(transport)
                    .apply { setLogger(Log.Sink.Timber()) }
                val mcumgrParams = try {
                    osManager.readParams()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Not supported by the device: upload one packet at a time.
                    null
                }

                val manager = FirmwareUpgradeManager(transport)
                    .apply { setLogger(Log.Sink.Timber()) }
                upgradeManager = manager
                manager.setCallbackOnUiThread(false)
                // The device restarts after the image is confirmed. The connection is lost then,
                // so there's no reconnection and test.
                manager.setMode(FirmwareUpgradeManager.Mode.CONFIRM_ONLY)
                manager.setFirmwareUpgradeCallback(UpgradeCallback(release))
                val windowCapacity = maxOf(1, mcumgrParams?.bufCount?.minus(1) ?: 1)
                val settings = FirmwareUpgradeManager.Settings.Builder()
                    // Leave one buffer available for responses.
                    .setWindowCapacity(windowCapacity)
                    // Do not erase app settings. This is also false by default in the library.
                    .setEraseAppSettings(false)
                    .build()
                manager.start(images, settings)
            } catch (e: CancellationException) {
                repository.setState(FirmwareUpdateState.UpdateAvailable(release))
                throw e
            } catch (e: Exception) {
                Timber.tag(tag).log(Level.WARNING, "Update failed: ${e.message}")
                repository.setState(FirmwareUpdateState.Failed(e.toUpdateError(), e.message, release))
            }
        }
    }

    /**
     * Reads the images on the device and checks whether the previous firmware can be restored.
     *
     * It can when every image has a valid image in the other slot, which is not scheduled to
     * run. This is the previous firmware when the slots are swapped after an update, and also
     * when the device uses Direct XIP, when the active image may be in the second slot. An image
     * with one slot only (for example the network core of the nRF53 in the middle of an update)
     * can't be restored.
     */
    private suspend fun readPreviousVersion(transport: McuMgrBleTransport) {
        repository.setPreviousVersion(null)
        restoreHashes = emptyList()
        try {
            if (!canRevert(transport)) return
            val slots = ImageManager(transport)
                .apply { setLogger(Log.Sink.Timber()) }
                .readImages()
                .images
                .orEmpty()
            val others = slots.groupBy { it.image }.values.map { image ->
                image.singleOrNull { !it.active }?.takeIf { it.isRestorable() }
            }
            if (others.isEmpty() || others.any { it == null }) return
            val main = others.filterNotNull().first()
            restoreHashes = others.filterNotNull().map { it.hash }
            repository.setPreviousVersion(main.version)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(tag).log(Level.WARNING, "Reading the images failed: ${e.message}")
        }
    }

    /**
     * Reads the version of the image running on the device from the image list.
     *
     * This is used for devices that don't support the nRF Cloud OTA group.
     */
    private suspend fun readActiveVersion(transport: McuMgrBleTransport): String? = try {
        ImageManager(transport)
            .apply { setLogger(Log.Sink.Timber()) }
            .readImages()
            .images
            .orEmpty()
            .firstOrNull { it.image == 0 && it.slot == 0 }
            ?.version
            ?.takeIf { it.isNotBlank() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.tag(tag).log(Level.WARNING, "Reading the images failed: ${e.message}")
        null
    }

    /**
     * Checks if the bootloader allows reverting to the previous firmware.
     *
     * This is not possible with downgrade prevention, or in DirectXIP mode without revert, where
     * the Confirm command is not supported. Devices that don't answer the query are assumed
     * to support it.
     */
    private suspend fun canRevert(transport: McuMgrBleTransport): Boolean = try {
        val info = DefaultManager(transport)
            .apply { setLogger(Log.Sink.Timber()) }
            .readBootloaderMode()
        !info.noDowngrade && info.mode != McuMgrBootloaderInfoResponse.MODE_DIRECT_XIP
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.tag(tag).log(Level.WARNING, "Reading the bootloader mode failed: ${e.message}")
        true
    }

    private fun McuMgrImageStateResponse.ImageSlot.isRestorable() =
        !version.isNullOrBlank() && hash != null && bootable && !pending

    /**
     * Restores the previous firmware.
     *
     * The image in the other slot is confirmed and the device is reset, which makes the bootloader
     * swap the images. The device disconnects and, when it is back, the version is checked.
     */
    fun restore() {
        val version = repository.data.value.previousVersion ?: return
        val hashes = restoreHashes.takeIf { it.isNotEmpty() } ?: return
        val transport = transport ?: return
        val scope = scope ?: return
        if (updateJob?.isActive == true) return

        updateJob = scope.launch {
            try {
                repository.setState(FirmwareUpdateState.Restoring(version))
                val imageManager = ImageManager(transport).apply { setLogger(Log.Sink.Timber()) }
                hashes.forEach { imageManager.confirmImage(it) }
                // The device disconnects when it restarts, which may be reported as an error.
                restoringFrom = deviceInfo?.currentVersion
                restoring = version
                try {
                    DefaultManager(transport)
                        .apply { setLogger(Log.Sink.Timber()) }
                        .resetDevice()
                } catch (e: McuMgrDisconnectedException) {
                    // Expected.
                }
            } catch (e: CancellationException) {
                restoring = null
                throw e
            } catch (e: Exception) {
                Timber.tag(tag).log(Level.WARNING, "Restoring failed: ${e.message}")
                restoring = null
                repository.setState(FirmwareUpdateState.Failed(e.toUpdateError(), e.message))
            }
        }
    }

    /**
     * Cancels the update in progress.
     */
    fun cancel() {
        updateJob?.cancel()
        upgradeManager?.cancel()
    }

    private inner class UpgradeCallback(
        private val release: FirmwareRelease,
    ) : FirmwareUpgradeCallback<FirmwareUpgradeManager.State> {
        /**
         * The time when the first part of the image was acknowledged, not the whole update.
         * Before that the device may be erasing the slot, which can take several seconds.
         */
        private var uploadStartTimestamp = 0L

        /** The number of bytes sent at [uploadStartTimestamp]. */
        private var uploadStartBytes = 0

        override fun onUpgradeStarted(controller: no.nordicsemi.android.mcumgr.dfu.FirmwareUpgradeController?) {
            repository.setState(FirmwareUpdateState.Uploading(release, progress = 0f, bytesSent = 0, totalBytes = 0, throughput = 0))
        }

        override fun onStateChanged(
            prevState: FirmwareUpgradeManager.State?,
            newState: FirmwareUpgradeManager.State?,
        ) {
            Timber.tag(tag).log(Level.APPLICATION, "Update state: $prevState -> $newState")
            uploading = newState == FirmwareUpgradeManager.State.UPLOAD
            if (uploading) uploadStartTimestamp = 0L
            if (newState == FirmwareUpgradeManager.State.TEST ||
                newState == FirmwareUpgradeManager.State.CONFIRM ||
                newState == FirmwareUpgradeManager.State.RESET
            ) {
                // The device restarts after the image is confirmed.
                installing = release
                repository.setState(FirmwareUpdateState.Installing(release))
            }
        }

        override fun onUploadProgressChanged(bytesSent: Int, imageSize: Int, timestamp: Long) {
            if (bytesSent <= 0) {
                // The device is preparing: validating the image and erasing the slot.
                repository.setState(
                    FirmwareUpdateState.Uploading(release, progress = 0f, bytesSent = 0, totalBytes = imageSize, throughput = 0)
                )
                return
            }
            if (uploadStartTimestamp == 0L) {
                uploadStartTimestamp = timestamp
                uploadStartBytes = bytesSent
            }
            val elapsed = (timestamp - uploadStartTimestamp).coerceAtLeast(0)
            val throughput = if (elapsed > 0) ((bytesSent - uploadStartBytes) * 1000L / elapsed).toInt() else 0
            repository.setState(
                FirmwareUpdateState.Uploading(
                    release = release,
                    progress = bytesSent.toFloat() / imageSize,
                    bytesSent = bytesSent,
                    totalBytes = imageSize,
                    throughput = throughput,
                    elapsedMillis = elapsed,
                )
            )
        }

        override fun onUpgradeCompleted() {
            uploading = false
            // When the device restarts, it's completed when the new version is read from it.
            if (installing == null) {
                repository.setState(FirmwareUpdateState.Completed(release))
            }
        }

        override fun onUpgradeFailed(state: FirmwareUpgradeManager.State?, error: McuMgrException?) {
            Timber.tag(tag).log(Level.WARNING, "Update failed in $state: ${error?.message}")
            uploading = false
            // The device disconnects when it restarts, which may be reported as an error. That's
            // not a failure, as long as the image was confirmed. The version is checked
            // when the device is back.
            if (installing != null && (error is McuMgrDisconnectedException ||
                        state == FirmwareUpgradeManager.State.RESET)) {
                return
            }
            installing = null
            repository.setState(FirmwareUpdateState.Failed(FirmwareUpdateError.DEVICE, error?.message, release))
        }

        override fun onUpgradeCanceled(state: FirmwareUpgradeManager.State?) {
            uploading = false
            repository.setState(FirmwareUpdateState.UpdateAvailable(release))
        }
    }

    private suspend fun DefaultManager.readParams(): McuMgrParamsResponse =
        suspendCancellableCoroutine { continuation ->
            params(object : McuMgrCallback<McuMgrParamsResponse> {
                override fun onResponse(response: McuMgrParamsResponse) = continuation.resume(response)
                override fun onError(error: McuMgrException) = continuation.resumeWithException(error)
            })
        }

    private suspend fun ImageManager.readImages(): McuMgrImageStateResponse =
        suspendCancellableCoroutine { continuation ->
            list(object : McuMgrCallback<McuMgrImageStateResponse> {
                override fun onResponse(response: McuMgrImageStateResponse) = continuation.resume(response)
                override fun onError(error: McuMgrException) = continuation.resumeWithException(error)
            })
        }

    private suspend fun ImageManager.confirmImage(hash: ByteArray): McuMgrImageStateResponse =
        suspendCancellableCoroutine { continuation ->
            confirm(hash, object : McuMgrCallback<McuMgrImageStateResponse> {
                override fun onResponse(response: McuMgrImageStateResponse) = continuation.resume(response)
                override fun onError(error: McuMgrException) = continuation.resumeWithException(error)
            })
        }

    private suspend fun DefaultManager.readBootloaderMode(): McuMgrBootloaderInfoResponse =
        suspendCancellableCoroutine { continuation ->
            bootloaderInfo(
                DefaultManager.BOOTLOADER_INFO_MCUBOOT_QUERY_MODE,
                object : McuMgrCallback<McuMgrBootloaderInfoResponse> {
                    override fun onResponse(response: McuMgrBootloaderInfoResponse) = continuation.resume(response)
                    override fun onError(error: McuMgrException) = continuation.resumeWithException(error)
                },
            )
        }

    private suspend fun DefaultManager.resetDevice(): McuMgrOsResponse =
        suspendCancellableCoroutine { continuation ->
            reset(object : McuMgrCallback<McuMgrOsResponse> {
                override fun onResponse(response: McuMgrOsResponse) = continuation.resume(response)
                override fun onError(error: McuMgrException) = continuation.resumeWithException(error)
            })
        }

    private suspend fun MemfaultManager.readInfo(): MemfaultDeviceInfoResponse =
        suspendCancellableCoroutine { continuation ->
            info(object : McuMgrCallback<MemfaultDeviceInfoResponse> {
                override fun onResponse(response: MemfaultDeviceInfoResponse) = continuation.resume(response)
                override fun onError(error: McuMgrException) = continuation.resumeWithException(error)
            })
        }

    private suspend fun MemfaultManager.readProjectKey(): MemfaultProjectKeyResponse =
        suspendCancellableCoroutine { continuation ->
            projectKey(object : McuMgrCallback<MemfaultProjectKeyResponse> {
                override fun onResponse(response: MemfaultProjectKeyResponse) = continuation.resume(response)
                override fun onError(error: McuMgrException) = continuation.resumeWithException(error)
            })
        }

    /**
     * Tells the reason of the failure. An [IOException] means that the cloud can't be reached
     * (or the download was interrupted), and an [McuMgrException] that the device failed.
     */
    private fun Throwable.toUpdateError(): FirmwareUpdateError {
        val causes = generateSequence(this) { it.cause }
        return when {
            causes.any { it is McuMgrException } -> FirmwareUpdateError.DEVICE
            causes.any { it is IOException } -> FirmwareUpdateError.NO_INTERNET
            else -> FirmwareUpdateError.OTHER
        }
    }

    private fun ReleaseData.toRelease() = FirmwareRelease(
        version = appVersion,
        releaseNotes = releaseNotes,
        size = size,
    )
}
