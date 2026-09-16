package uz.jarvis.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import uz.jarvis.domain.memory.MemoryEntry
import uz.jarvis.domain.repository.MemoryRepository

class MemoryViewModel(private val repository: MemoryRepository) : ViewModel() {

    val entries: StateFlow<List<MemoryEntry>> = repository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyList())

    fun forget(entry: MemoryEntry) {
        viewModelScope.launch { repository.forget(entry.id) }
    }

    fun forgetAll() {
        viewModelScope.launch { repository.forgetAll() }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
