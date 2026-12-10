package no.nordicsemi.android.toolbox.profile.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import no.nordicsemi.android.toolbox.profile.manager.SMPManager

@HiltViewModel(assistedFactory = SMPViewModel.Factory::class)
internal class SMPViewModel @AssistedInject constructor(
    @Assisted private val manager: SMPManager,
) : ViewModel() {

    @AssistedFactory
    interface Factory { fun create(manager: SMPManager): SMPViewModel }

    val state = manager.repository.data

    fun checkForUpdate() {
        viewModelScope.launch { manager.checkForUpdate() }
    }

    fun update() = manager.update()

    fun restore() = manager.restore()

    fun cancel() = manager.cancel()
}
