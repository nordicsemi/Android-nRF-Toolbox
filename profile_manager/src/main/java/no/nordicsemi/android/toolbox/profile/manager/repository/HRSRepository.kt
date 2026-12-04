package no.nordicsemi.android.toolbox.profile.manager.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import no.nordicsemi.android.toolbox.profile.data.HRSServiceData
import no.nordicsemi.android.toolbox.profile.data.TimedValue
import no.nordicsemi.android.toolbox.profile.parser.hrs.BodySensorLocation
import no.nordicsemi.android.toolbox.profile.parser.hrs.HRSData

/** How long the heart rates are kept, for the graph. It has to be longer than the graph window. */
private const val HISTORY_MILLIS = 40_000L

/** The period of heart rate notifications assumed until it can be measured. */
private const val DEFAULT_PERIOD_MILLIS = 1_000L

class HRSRepository {
    private val _data = MutableStateFlow(HRSServiceData())
    val data: StateFlow<HRSServiceData> = _data.asStateFlow()

    fun updateHRSData(data: HRSData, time: Long = System.currentTimeMillis()) {
        _data.update {
            it.copy(
                heartRate = data.heartRate,
                heartRateHistory = it.heartRateHistory
                    .withSample(TimedValue(time, data.heartRate.toFloat()))
                    .filter { sample -> sample.time > time - HISTORY_MILLIS },
            )
        }
    }

    fun updateBodySensorLocation(location: BodySensorLocation) {
        _data.update { it.copy(bodySensorLocation = location) }
    }

    fun clear() {
        _data.value = HRSServiceData()
    }

    /**
     * Adds a sample to the history for the graph, correcting the delivery delays.
     *
     * The device sends the heart rate with a constant period, but the notifications are delivered
     * in connection events and sometimes a notification is delayed and delivered together with
     * the next one. That would show as a vertical step on the graph. When a sample arrives too
     * soon after the previous one, the previous one is moved back by one period.
     */
    private fun List<TimedValue>.withSample(sample: TimedValue): List<TimedValue> {
        val last = lastOrNull() ?: return listOf(sample)
        val period = estimatePeriod()
        if (sample.time - last.time >= period * 3 / 4) return this + sample

        val previous = getOrNull(lastIndex - 1)
        val moved = (sample.time - period).coerceAtLeast((previous?.time ?: Long.MIN_VALUE) + period / 4)
        return dropLast(1) + last.copy(time = minOf(moved, last.time)) + sample
    }

    /** The median of the intervals between the samples. */
    private fun List<TimedValue>.estimatePeriod(): Long {
        val intervals = zipWithNext { a, b -> b.time - a.time }.filter { it > 0 }
        if (intervals.size < 3) return DEFAULT_PERIOD_MILLIS
        return intervals.sorted()[intervals.size / 2]
    }
}
