package no.nordicsemi.android.toolbox.profile.data

import no.nordicsemi.android.toolbox.lib.utils.Profile
import no.nordicsemi.android.toolbox.profile.parser.hrs.BodySensorLocation

/**
 * Heart Rate Service data.
 *
 * @param profile the profile.
 * @param heartRate the last heart rate in beats per minute.
 * @param heartRateHistory the recent heart rates, the newest last.
 * @param bodySensorLocation the body sensor location.
 */
data class HRSServiceData(
    override val profile: Profile = Profile.HRS,
    val heartRate: Int? = null,
    val heartRateHistory: List<TimedValue> = emptyList(),
    val bodySensorLocation: BodySensorLocation? = null,
) : ProfileServiceData()
