package no.nordicsemi.android.nrftoolbox

import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The home screen, with the list of connected devices. */
@Serializable
data object HomeKey : NavKey

/** The screen for scanning for new devices. */
@Serializable
data object ScannerKey : NavKey

/**
 * Shows the given key in the detail pane.
 *
 * Only one detail (a device or the scanner) is open at a time, on top of the home screen. On large
 * screens it is shown next to the list of devices, so the user can switch between them without
 * going back. On small screens, the home screen is the only one that can show the list of devices,
 * so there is nothing else to remove.
 */
internal fun NavBackStack<NavKey>.showDetail(key: NavKey) {
    if (lastOrNull() == key) return
    while (size > 1) {
        removeLastOrNull()
    }
    add(key)
}
