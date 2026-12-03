package no.nordicsemi.android.toolbox.profile.parser.prx

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlarmLevelParserTest {

    @Test
    fun `test parse no alert`() {
        assertEquals(AlarmLevel.NONE, AlarmLevelParser.parse(byteArrayOf(0x00)))
    }

    @Test
    fun `test parse mild alert`() {
        assertEquals(AlarmLevel.MILD, AlarmLevelParser.parse(byteArrayOf(0x01)))
    }

    @Test
    fun `test parse high alert`() {
        assertEquals(AlarmLevel.HIGH, AlarmLevelParser.parse(byteArrayOf(0x02)))
    }

    @Test
    fun `test parse value that is not an alert level`() {
        assertNull(AlarmLevelParser.parse(byteArrayOf(0x03)))
        assertNull(AlarmLevelParser.parse(byteArrayOf(0xFF.toByte())))
    }

    @Test
    fun `test parse value of a wrong length`() {
        assertNull(AlarmLevelParser.parse(byteArrayOf()))
        assertNull(AlarmLevelParser.parse(byteArrayOf(0x01, 0x00)))
    }

    @Test
    fun `test encode alert levels`() {
        assertArrayEquals(byteArrayOf(0x00), AlertLevelInputParser.parse(AlarmLevel.NONE))
        assertArrayEquals(byteArrayOf(0x01), AlertLevelInputParser.parse(AlarmLevel.MILD))
        assertArrayEquals(byteArrayOf(0x02), AlertLevelInputParser.parse(AlarmLevel.HIGH))
    }
}
