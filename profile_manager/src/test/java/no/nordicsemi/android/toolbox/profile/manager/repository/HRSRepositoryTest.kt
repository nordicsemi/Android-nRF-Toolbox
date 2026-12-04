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
        repository.updateHRSData(heartRate(70), time = 41_000L)

        assertEquals(listOf(TimedValue(41_000L, 70f)), repository.data.value.heartRateHistory)
    }

    @Test
    fun `a delayed heart rate delivered with the next one is moved back by one period`() {
        val repository = HRSRepository()
        // The notifications are sent every second, but the 4th one is delivered together with the 5th.
        listOf(0L, 1_000L, 2_000L, 3_000L, 5_000L, 5_004L).forEachIndexed { i, time ->
            repository.updateHRSData(heartRate(60 + i), time = time)
        }

        assertEquals(
            listOf(0L, 1_000L, 2_000L, 3_000L, 4_004L, 5_004L),
            repository.data.value.heartRateHistory.map { it.time },
        )
    }

    @Test
    fun `heart rates delivered on time are not moved`() {
        val repository = HRSRepository()
        listOf(0L, 960L, 1_920L, 2_880L).forEach { repository.updateHRSData(heartRate(60), time = it) }

        assertEquals(listOf(0L, 960L, 1_920L, 2_880L), repository.data.value.heartRateHistory.map { it.time })
    }
}
