package com.pomocard.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pomocard.data.AppTheme
import com.pomocard.data.Card
import com.pomocard.data.CardDraft
import com.pomocard.data.DeckRepository
import com.pomocard.data.DeckSummary
import com.pomocard.data.SettingsStore
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The saved theme choice; [chosen] is null when the app should follow the phone. */
data class ThemeSetting(val chosen: AppTheme?, val welcomed: Boolean)

class LibraryViewModel(private val decksRepo: DeckRepository, private val settings: SettingsStore) : ViewModel() {
    /** Null while loading. */
    val decks: StateFlow<List<DeckSummary>?> = decksRepo.decks().stateIn(viewModelScope, WhileVisible, null)

    /** Null while loading. */
    val theme: StateFlow<ThemeSetting?> = combine(settings.theme, settings.welcomed, ::ThemeSetting).stateIn(viewModelScope, WhileVisible, null)

    fun cards(deckId: String): Flow<List<Card>> = decksRepo.cards(deckId)

    suspend fun card(id: String): Card? = decksRepo.card(id)

    fun setTheme(theme: AppTheme) = run { settings.setTheme(theme) }

    fun createDeck(name: String, onCreated: (String) -> Unit) = run { onCreated(decksRepo.createDeck(name)) }

    fun renameDeck(id: String, name: String) = run { decksRepo.renameDeck(id, name) }

    fun setWelcomed() = run { settings.setWelcomed() }

    fun setExamDay(id: String, day: LocalDate?) = run { decksRepo.setExamDay(id, day) }

    fun deleteDeck(id: String) = run { decksRepo.deleteDeck(id) }

    fun deleteCard(id: String) = run { decksRepo.deleteCard(id) }

    fun saveCard(deckId: String, existing: Card?, draft: CardDraft, onSaved: () -> Unit) = run {
        if (existing == null) decksRepo.addCard(deckId, draft) else decksRepo.updateCard(existing, draft)
        onSaved()
    }

    private fun run(action: suspend () -> Unit) {
        viewModelScope.launch { action() }
    }

    private companion object {
        val WhileVisible = SharingStarted.WhileSubscribed(5_000)
    }
}
