package no.nordicsemi.android.toolbox.profile.parser.prx

object AlarmLevelParser {

    /** Parses the value of the Alert Level characteristic, or returns `null` if it is not valid. */
    fun parse(data: ByteArray): AlarmLevel? =
        if (data.size == 1) AlarmLevel.of(data[0]) else null
}
