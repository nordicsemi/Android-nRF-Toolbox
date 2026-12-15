package no.nordicsemi.android.toolbox.profile.data

import no.nordicsemi.android.toolbox.lib.utils.Profile

/**
 * The state of the firmware update of a device with the SMP service.
 *
 * @property currentVersion The version of the firmware running on the device.
 * @property updatesSupported Whether the device can be checked for updates. It is `null` until the
 * device has been read, and `false` when the device does not support the nRF Cloud OTA group
 * of the Mcu Manager.
 * @property previousVersion The version of the firmware in the other slot, which the device can be
 * restored to, or `null` when the device can't be restored.
 * @property state The state of the update.
 */
data class SMPServiceData(
    override val profile: Profile = Profile.DFU,
    val currentVersion: String? = null,
    val updatesSupported: Boolean? = null,
    val previousVersion: String? = null,
    val state: FirmwareUpdateState = FirmwareUpdateState.Idle,
) : ProfileServiceData()

/** A firmware release available in nRF Cloud. */
data class FirmwareRelease(
    val version: String,
    val releaseNotes: String,
    /** The size of the firmware image, in bytes. */
    val size: Long,
)

sealed interface FirmwareUpdateState {
    /** Nothing has been checked yet. */
    data object Idle : FirmwareUpdateState

    /** Looking for a new version. */
    data object Checking : FirmwareUpdateState

    /** The device runs the latest version. */
    data object UpToDate : FirmwareUpdateState

    /** A newer version is available. */
    data class UpdateAvailable(val release: FirmwareRelease) : FirmwareUpdateState

    /** The firmware is being downloaded from the cloud. */
    data class Downloading(val release: FirmwareRelease) : FirmwareUpdateState

    /**
     * The firmware is being sent to the device.
     *
     * @property progress The progress, from 0 to 1.
     * @property bytesSent The number of bytes sent so far.
     * @property totalBytes The size of the image.
     * @property throughput The average speed since the upload started, in bytes per second.
     * @property elapsedMillis The time since the upload started, in milliseconds.
     */
    data class Uploading(
        val release: FirmwareRelease,
        val progress: Float,
        val bytesSent: Int,
        val totalBytes: Int,
        val throughput: Int,
        val elapsedMillis: Long = 0,
    ) : FirmwareUpdateState {
        /** The estimated time left, or `null` when it can't be estimated yet. */
        val remainingSeconds: Int?
            get() = if (throughput > 0) (totalBytes - bytesSent) / throughput else null
    }

    /** The device is restoring the previous firmware and restarting. */
    data class Restoring(val version: String) : FirmwareUpdateState

    /** The previous firmware was restored. */
    data class Restored(val version: String) : FirmwareUpdateState

    /** The firmware has been sent and the device is installing it and restarting. */
    data class Installing(val release: FirmwareRelease) : FirmwareUpdateState

    /** The update is complete. */
    data class Completed(val release: FirmwareRelease) : FirmwareUpdateState

    /**
     * Checking or updating failed.
     *
     * @property release The release that was being installed, or `null` if the check failed.
     */
    data class Failed(
        val error: FirmwareUpdateError,
        val message: String? = null,
        val release: FirmwareRelease? = null,
    ) : FirmwareUpdateState
}


/** The reason why checking for an update or updating failed. */
enum class FirmwareUpdateError {
    /** nRF Cloud can't be reached, usually because the phone is offline. */
    NO_INTERNET,

    /** The device did not respond or rejected the request, or the connection was lost. */
    DEVICE,

    /** The previous firmware was not started, probably because downgrade prevention is enabled. */
    DOWNGRADE_PREVENTED,

    /** Anything else. */
    OTHER,
}
