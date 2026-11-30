package com.tiriig.whatsdeleted.ui.chat

import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.liveData
import androidx.lifecycle.viewModelScope
import com.tiriig.whatsdeleted.data.model.Chat
import com.tiriig.whatsdeleted.data.repository.ChatRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One known conversation + its effective switches (default ON). */
data class AllowedUi(
    val user: String,
    val app: String,
    val allowed: Boolean,
    val saveMessages: Boolean
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val repository: ChatRepository,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {

    val getChatList: LiveData<List<Chat>> = liveData {
        val response = repository.fetchChats()
        emitSource(response)
    }

    private val selection = MutableLiveData(Selection())

    val isSelecting: Boolean get() = selection.value?.active == true

    /** Chat list merged with the per-conversation locks and the selection. */
    val chatRows: LiveData<List<ChatRow>> = MediatorLiveData<List<ChatRow>>().apply {
        var chats: List<Chat>? = null
        var locked: Set<ChatKey> = emptySet()
        fun merge() {
            val list = chats ?: return
            val current = selection.value ?: Selection()
            value = list.map { chat ->
                val key = ChatKey(chat.user, chat.app)
                val isLocked = key in locked
                ChatRow(chat, isLocked, !isLocked && key in current.keys, current.active)
            }
        }
        addSource(getChatList) { chats = it.orEmpty(); merge() }
        addSource(repository.allowlist()) { rows ->
            locked = rows.orEmpty().filter { it.locked }.mapTo(HashSet()) { ChatKey(it.user, it.app) }
            merge()
        }
        addSource(selection) { merge() }
    }

    val getChatByUser: LiveData<List<Chat>> = liveData {
        val user = savedStateHandle.get<String>("user") ?: ""
        val app = savedStateHandle.get<String>("app") ?: ""
        val response = repository.fetchMessagesByUser(user,app)
        emitSource(response)
    }

    /** Known conversations merged with the opt-out allowlist (missing row = ON). */
    val allowedUi: LiveData<List<AllowedUi>> = MediatorLiveData<List<AllowedUi>>().apply {
        var known: List<com.tiriig.whatsdeleted.data.model.KnownConversation> = emptyList()
        var allow: List<com.tiriig.whatsdeleted.data.model.AllowedContact> = emptyList()
        fun merge() {
            value = known.map { k ->
                val row = allow.find { it.user == k.user && it.app == k.app }
                AllowedUi(k.user, k.app, row?.allowed ?: true, row?.saveMessages ?: true)
            }
        }
        addSource(repository.knownConversations()) { known = it ?: emptyList(); merge() }
        addSource(repository.allowlist()) { allow = it ?: emptyList(); merge() }
    }

    // ---- Chat list selection ----

    /** Long-press: enters selection with [row] selected, unless it is locked. */
    fun startSelection(row: ChatRow) {
        val current = selection.value ?: Selection()
        selection.value = Selection(true, if (row.locked) current.keys else current.keys + row.key)
    }

    fun toggleSelected(row: ChatRow) {
        if (row.locked) return
        val current = selection.value ?: return
        val keys = if (row.key in current.keys) current.keys - row.key else current.keys + row.key
        selection.value = current.copy(keys = keys)
    }

    /** Selects every unlocked conversation; when all already are, clears the selection. */
    fun toggleSelectAll() {
        val current = selection.value ?: return
        val selectable = chatRows.value.orEmpty().filterNot { it.locked }.mapTo(HashSet()) { it.key }
        val allSelected = selectable.isNotEmpty() && current.keys.containsAll(selectable)
        selection.value = current.copy(keys = if (allSelected) emptySet() else selectable)
    }

    fun exitSelection() {
        selection.value = Selection()
    }

    fun selectedKeys(): List<ChatKey> =
        chatRows.value.orEmpty().filter { it.selected }.map { it.key }

    fun toggleLock(row: ChatRow) {
        setLocked(listOf(row.key), !row.locked)
    }

    fun lockSelected() {
        setLocked(selectedKeys(), true)
    }

    private fun setLocked(keys: List<ChatKey>, locked: Boolean) {
        if (locked) {
            val current = selection.value ?: Selection()
            selection.value = current.copy(keys = current.keys - keys.toSet())
        }
        viewModelScope.launch {
            keys.forEach { repository.setLocked(it.user, it.app, locked) }
        }
    }

    /**
     * Deletes [keys] and, with [ignore], stops saving them too ("Bloquear").
     * A conversation locked since it was selected is skipped.
     */
    fun deleteConversations(keys: List<ChatKey>, ignore: Boolean) {
        exitSelection()
        viewModelScope.launch {
            for (key in keys) {
                if (repository.isLocked(key.user, key.app)) continue
                if (ignore) repository.setSaveMessages(key.user, key.app, false)
                repository.deleteConversation(key.user, key.app)
            }
        }
    }

    /** Undo of "Bloquear": new messages are saved again; deleted ones stay deleted. */
    fun stopIgnoring(keys: List<ChatKey>) {
        viewModelScope.launch {
            keys.forEach { repository.setSaveMessages(it.user, it.app, true) }
        }
    }

    fun setAllowed(user: String, app: String, allowed: Boolean) {
        viewModelScope.launch {
            repository.setAllowed(user, app, allowed)
        }
    }

    fun setSaveMessages(user: String, app: String, save: Boolean) {
        viewModelScope.launch {
            repository.setSaveMessages(user, app, save)
        }
    }

    fun setFavorite(id: String, favorite: Boolean) {
        viewModelScope.launch {
            repository.setFavorite(id, favorite)
        }
    }

    /** [ignore] also stops saving anything new from this contact. Favorites stay. */
    fun deleteConversation(user: String, app: String, ignore: Boolean) {
        viewModelScope.launch {
            if (ignore) repository.setSaveMessages(user, app, false)
            repository.deleteConversation(user, app)
        }
    }
}
