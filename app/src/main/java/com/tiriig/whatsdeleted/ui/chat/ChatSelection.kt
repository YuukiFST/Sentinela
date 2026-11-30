package com.tiriig.whatsdeleted.ui.chat

import com.tiriig.whatsdeleted.data.model.Chat

/** One conversation of the list: the (user, app) pair every setting is keyed by. */
data class ChatKey(val user: String, val app: String)

/**
 * Multi-select state of the chat list. [active] stays on with nothing
 * selected, so locks can still be toggled when every row is locked.
 */
data class Selection(
    val active: Boolean = false,
    val keys: Set<ChatKey> = emptySet()
)

/** A chat list row: the conversation's newest message plus its list state. */
data class ChatRow(
    val chat: Chat,
    /** Locked rows are never selected, so "select all" and bulk actions skip them. */
    val locked: Boolean,
    val selected: Boolean,
    val selectionMode: Boolean
) {
    val key: ChatKey get() = ChatKey(chat.user, chat.app)
}
