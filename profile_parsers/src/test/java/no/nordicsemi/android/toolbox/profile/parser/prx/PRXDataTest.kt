package no.nordicsemi.android.toolbox.profile.parser.prx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PRXDataTest {

    @Test
    fun `the distance is 1 m when the RSSI is the TX power reduced by the loss at 1 m`() {
        val data = PRXData(txPower = -8, rssi = -65)

        assertEquals(1f, data.distance!!, 0.01f)
    }

    @Test
    fun `the distance doubles with every 6 dB of weaker signal`() {
        val data = PRXData(txPower = 0, rssi = -63)

        assertEquals(2f, data.distance!!, 0.05f)
    }

    @Test
    fun `the distance is not known without the TX power or the RSSI`() {
        assertNull(PRXData(txPower = null, rssi = -50).distance)
        assertNull(PRXData(txPower = 0, rssi = null).distance)
    }

    @Test
    fun `the values reported when the RSSI is not available are not valid`() {
        assertEquals(false, PRXData.isValidRssi(127))
        assertEquals(false, PRXData.isValidRssi(-127))
        assertEquals(true, PRXData.isValidRssi(-126))
        assertEquals(true, PRXData.isValidRssi(-65))
        assertEquals(true, PRXData.isValidRssi(0))
    }

    @Test
    fun `the distance history follows the RSSI history`() {
        val data = PRXData(txPower = -8, rssiHistory = listOf(RssiSample(0, -65), RssiSample(1000, -71)))

        assertEquals(2, data.distanceHistory.size)
        assertEquals(1f, data.distanceHistory[0].value, 0.01f)
        assertEquals(2f, data.distanceHistory[1].value, 0.05f)
        assertEquals(1000L, data.distanceHistory[1].time)
    }
}
