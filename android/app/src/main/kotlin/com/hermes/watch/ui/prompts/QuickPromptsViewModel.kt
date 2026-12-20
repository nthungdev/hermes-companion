package com.hermes.watch.ui.prompts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.watch.data.QuickPromptsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class QuickPromptsViewModel(private val repository: QuickPromptsRepository) : ViewModel() {
    val prompts: StateFlow<List<String>> =
        repository.prompts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun add(text: String) = edit { it + text }

    fun replace(index: Int, text: String) = edit { list ->
        list.mapIndexed { i, p -> if (i == index) text else p }
    }

    fun remove(index: Int) = edit { list -> list.filterIndexed { i, _ -> i != index } }

    fun resetDefaults() = edit { QuickPromptsRepository.DEFAULTS }

    private fun edit(transform: (List<String>) -> List<String>) {
        viewModelScope.launch { repository.setPrompts(transform(repository.prompts.first())) }
    }
}
