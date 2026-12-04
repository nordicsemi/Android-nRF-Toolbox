package no.nordicsemi.android.toolbox.profile

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * The navigation key of the profile screen of a device.
 *
 * @param address The address of the device.
 * @param name The name of the device, if known.
 */
@Serializable
data class ProfileKey(val address: String, val name: String?) : NavKey
