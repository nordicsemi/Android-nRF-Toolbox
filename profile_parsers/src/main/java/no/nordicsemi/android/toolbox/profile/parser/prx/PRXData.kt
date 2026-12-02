package no.nordicsemi.android.toolbox.profile.parser.prx

import kotlin.math.pow

/**
 * The state of the Proximity profile.
 *
 * Both devices have the Link Loss Service, and may have the Immediate Alert Service and
 * the TX Power Service. The *remote* values are those of the connected device, and the *local*
 * ones those of this phone, which are changed by the remote device.
 */
data class PRXData(
    /** The alert level the remote device signals when the link is lost (Link Loss Service). */
    val linkLossAlarmLevel: AlarmLevel = AlarmLevel.HIGH,
    /** Whether the remote device has the Immediate Alert Service. */
    val isImmediateAlertSupported: Boolean = false,
    /** The alert level the remote device was asked to signal (Immediate Alert Service). */
    val remoteAlarmLevel: AlarmLevel = AlarmLevel.NONE,
    /** The TX power of the remote device in dBm, if it has the TX Power Service. */
    val txPower: Int? = null,
    /** The last RSSI of the connection in dBm. */
    val rssi: Int? = null,
    /** The recent RSSI samples, the newest last. */
    val rssiHistory: List<RssiSample> = emptyList(),
    /** The alert level the remote device asked this phone to signal (Immediate Alert Service). */
    val localAlarmLevel: AlarmLevel = AlarmLevel.NONE,
    /** Whether this phone plays the sound and vibrates when asked to alert. The alert is shown anyway. */
    val isSoundEnabled: Boolean = true,
    /** The alert level the remote device asked this phone to signal when the link is lost. */
    val localLinkLossAlarmLevel: AlarmLevel = AlarmLevel.NONE,
) {
    /** The estimated distance to the remote device in meters, if both the TX power and the RSSI are known. */
    val distance: Float? get() = txPower?.let { tx -> rssi?.let { estimateDistance(tx, it) } }

    /** The estimated distances in meters for [rssiHistory], or an empty list if the TX power is not known. */
    val distanceHistory: List<RssiSample>
        get() = txPower?.let { tx -> rssiHistory.map { it.copy(value = estimateDistance(tx, it.rssi)) } } ?: emptyList()

    companion object {
        /** The RSSI Android reports when the value is not available. */
        private const val RSSI_NOT_AVAILABLE = 127

        /** The lowest RSSI that is a measurement. Lower values are reported when there is none. */
        private const val RSSI_MIN = -126

        /** Returns whether the value is an RSSI measurement, as opposed to the "not available" markers. */
        fun isValidRssi(rssi: Int): Boolean = rssi != RSSI_NOT_AVAILABLE && rssi >= RSSI_MIN

        /**
         * The loss of the signal at 1 m in dB. The RSSI at 1 m is the TX power reduced by this value.
         *
         * In the free space at 2.4 GHz it would be 41 dB, but the antennas of the phone and of
         * the device, and their orientation, add losses. This value was measured on a desk with
         * the devices 1 m apart.
         */
        private const val PATH_LOSS_AT_1_M = 57

        /** The path loss exponent. It is 2 in the free space, and bigger indoors. */
        private const val PATH_LOSS_EXPONENT = 2.0

        /**
         * Estimates the distance in meters using the log-distance path loss model.
         *
         * This is only a rough estimate, as the RSSI depends on the environment, the antennas
         * and the orientation of the devices.
         *
         * @param txPower The TX power of the remote device in dBm.
         * @param rssi The RSSI in dBm.
         */
        fun estimateDistance(txPower: Int, rssi: Int): Float =
            10.0.pow((txPower - PATH_LOSS_AT_1_M - rssi) / (10.0 * PATH_LOSS_EXPONENT)).toFloat()
    }
}

/**
 * A signal strength sample.
 *
 * @property time The time the sample was taken, in milliseconds since epoch.
 * @property rssi The RSSI in dBm.
 * @property value The value shown on the graph. By default, the RSSI.
 */
data class RssiSample(
    val time: Long,
    val rssi: Int,
    val value: Float = rssi.toFloat(),
)
