package app.diala.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.diala.data.repo.Cache
import app.diala.ui.components.UiState
import app.diala.ui.components.userMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import java.io.IOException

/** Loads a screen with the offline cache; keeps showing old data while refreshing. */
abstract class LoadVm<T>(private val cache: Cache, private val ser: KSerializer<T>) : ViewModel() {
    protected val _state = MutableStateFlow<UiState<T>>(UiState.Loading)
    val state: StateFlow<UiState<T>> = _state

    protected abstract val cacheKey: String
    protected abstract suspend fun fetch(): T

    fun load() = viewModelScope.launch {
        val cur = _state.value
        if (cur is UiState.Ready) _state.value = cur.copy(refreshing = true)
        try {
            val l = cache.load(cacheKey, ser) { fetch() }
            _state.value = UiState.Ready(l.data, offline = l.offline)
        } catch (e: Exception) {
            _state.value = if (cur is UiState.Ready) cur.copy(refreshing = false, offline = e is IOException)
            else UiState.Failed(e.userMessage(), e is IOException)
        }
    }
}
