package no.nordicsemi.android.toolbox.profile.parser.prx

object AlertLevelInputParser {

    /** Returns the value of the Alert Level characteristic for the alert level. */
    fun parse(alarmLevel: AlarmLevel): ByteArray = byteArrayOf(alarmLevel.value)
}
