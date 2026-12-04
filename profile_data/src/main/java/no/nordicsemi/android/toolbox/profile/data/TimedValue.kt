package no.nordicsemi.android.toolbox.profile.data

/**
 * A value measured at a given time, shown on a graph.
 *
 * @property time The time the value was measured, in milliseconds since epoch.
 * @property value The value, or `null` if there was no valid value at that time (for example,
 * when the signal was lost).
 */
data class TimedValue(
    val time: Long,
    val value: Float?,
)
