package no.nordicsemi.android.toolbox.profile.parser.prx

/**
 * The Alert Level of the Link Loss, and the Immediate Alert services.
 *
 * @property value The value of the Alert Level characteristic.
 */
enum class AlarmLevel(val value: Byte) {
    NONE(0x00),
    MILD(0x01),
    HIGH(0x02);

    companion object {
        /** Returns the alert level for the characteristic value, or `null` if it is not valid. */
        fun of(value: Byte): AlarmLevel? = entries.firstOrNull { it.value == value }
    }
}
