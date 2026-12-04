package no.nordicsemi.android.toolbox.profile.manager.repository

import no.nordicsemi.android.toolbox.profile.data.TimedValue
import no.nordicsemi.android.toolbox.profile.parser.hrs.HRSData
import org.junit.Assert.assertEquals
import org.junit.Test

class HRSRepositoryTest {

    private fun heartRate(bpm: Int) = HRSData(bpm, sensorContact = null, energyExpanded = null, rrIntervals = emptyList())

    @Test
    fun `heart rates are added to the history with their time`() {
        val repository = HRSRepository()

        repository.updateHRSData(heartRate(60), time = 1_000L)
        repository.updateHRSData(heartRate(70), time = 2_000L)

        assertEquals(70, repository.data.value.heartRate)
        assertEquals(
            listOf(TimedValue(1_000L, 60f), TimedValue(2_000L, 70f)),
            repository.data.value.heartRateHistory,
        )
    }

    @Test
    fun `old heart rates are removed from the history`() {
        val repository = HRSRepository()

        repository.updateHRSData(heartRate(60), time = 1_000L)
        repository.updateHRSData(heartRate(70), time = 100_000L)

        assertEquals(listOf(TimedValue(100_000L, 70f)), repository.data.value.heartRateHistory)
    }
}
