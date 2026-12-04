package no.nordicsemi.android.toolbox.profile.manager.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import no.nordicsemi.android.toolbox.profile.data.HRSServiceData
import no.nordicsemi.android.toolbox.profile.data.TimedValue
import no.nordicsemi.android.toolbox.profile.parser.hrs.BodySensorLocation
import no.nordicsemi.android.toolbox.profile.parser.hrs.HRSData

/** How long the heart rates are kept, for the graph. */
private const val HISTORY_MILLIS = 60_000L

class HRSRepository {
    private val _data = MutableStateFlow(HRSServiceData())
    val data: StateFlow<HRSServiceData> = _data.asStateFlow()

    fun updateHRSData(data: HRSData, time: Long = System.currentTimeMillis()) {
        _data.update {
            it.copy(
                heartRate = data.heartRate,
                heartRateHistory = (it.heartRateHistory + TimedValue(time, data.heartRate.toFloat()))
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
}
