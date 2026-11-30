package com.tiriig.whatsdeleted.data.repository

import android.content.Context
import android.util.Log
import androidx.lifecycle.LiveData
import androidx.room.withTransaction
import com.tiriig.whatsdeleted.data.database.Database
import com.tiriig.whatsdeleted.data.model.AllowedContact
import com.tiriig.whatsdeleted.data.model.Chat
import com.tiriig.whatsdeleted.data.model.DeletedMessage
import com.tiriig.whatsdeleted.data.model.KnownConversation
import com.tiriig.whatsdeleted.services.TempMediaStore
import com.tiriig.whatsdeleted.utility.CleanupPrefs
import com.tiriig.whatsdeleted.utility.PlaceholderKind
import com.tiriig.whatsdeleted.utility.isValidTitle
import com.tiriig.whatsdeleted.utility.placeholderKind
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ChatRepository @Inject constructor(
    private val database: Database,
    @ApplicationContext private val appContext: Context,
    private val tempStore: TempMediaStore
) {

    companion object {
        private const val TAG = "ChatRepository"
        private const val CLEANUP_INTERVAL_MS = 24L * 60 * 60 * 1000 // 1x/dia
        /** Re-posts of one notification arrive within seconds; the same text sent
         * minutes later is a new message and must be kept. */
        const val DEDUP_WINDOW_MS = 10_000L
    }

    // WhatsApp/Telegram often re-post the same notification for one message within
    // milliseconds of each other, so the dedup check below needs to run atomically -
    // otherwise two overlapping saves both read "no duplicate yet" and both insert.
    private val saveMutex = Mutex()

    /** Stores [chat] unless it repeats a stored message; true when inserted. */
    suspend fun saveMessage(chat: Chat): Boolean {
        return withContext(Dispatchers.IO) {
            if (!chat.message.isValidTitle()) return@withContext false

            saveMutex.withLock {
                // A re-post repeats text and send time: comparing with the last
                // message only let any re-post of an older message in again.
                if (database.userDao().hasMessage(chat.user, chat.app, chat.message, chat.dateTime)) {
                    return@withLock false
                }
                // Scope to this conversation (user + app): the same contact name
                // can exist in two apps, and comparing across apps both hides
                // real messages and lets re-posts slip through.
                val lastMessage = try {
                    database.userDao().getLastMessageForChat(chat.user, chat.app)
                        ?: database.userDao().getLastMessage(chat.user)
                } catch (_: Exception) {
                    null
                }
                val isDuplicate = lastMessage != null &&
                    chat.message == lastMessage.message &&
                    kotlin.math.abs(chat.dateTime - lastMessage.dateTime) < DEDUP_WINDOW_MS

                if (!isDuplicate) database.userDao().save(chat)
                !isDuplicate
            }
        }
    }

    /** Newest [limit] texts of the chat, oldest first (digest overlap check). */
    suspend fun recentTexts(user: String, app: String, limit: Int): List<String> {
        return withContext(Dispatchers.IO) {
            database.userDao().getRecentTexts(user, app, limit).asReversed()
        }
    }

    /** The chat's message sent at [dateTime] (MessagingStyle timestamp), if stored. */
    suspend fun messageAt(user: String, app: String, dateTime: Long): DeletedMessage? {
        return withContext(Dispatchers.IO) {
            database.userDao().getMessageAt(user, app, dateTime)
        }
    }

    suspend fun setFavorite(id: String, favorite: Boolean) {
        withContext(Dispatchers.IO) {
            database.userDao().setFavorite(id, favorite)
        }
    }

    suspend fun fetchChats(): LiveData<List<Chat>> {
        return withContext(Dispatchers.IO) {
            database.userDao().getChats()
        }
    }

    suspend fun fetchMessagesByUser(user: String,app: String): LiveData<List<Chat>> {
        return withContext(Dispatchers.IO) {
            database.userDao().getMessagesByUser(user,app)
        }
    }

    suspend fun lastMessage(user: String): DeletedMessage? {
        return withContext(Dispatchers.IO) {
            database.userDao().getLastMessage(user)
        }
    }

    suspend fun lastMessageForChat(user: String, app: String): DeletedMessage? {
        return withContext(Dispatchers.IO) {
            database.userDao().getLastMessageForChat(user, app)
                ?: database.userDao().getLastMessage(user)
        }
    }

    /** Most recent message overall since [since] — media attribution heuristic. */
    suspend fun mostRecentSince(since: Long): Chat? {
        return withContext(Dispatchers.IO) {
            database.userDao().getMostRecentSince(since)
        }
    }

    suspend fun messageIsDeleted(id: String) {
        withContext(Dispatchers.IO) {
            database.userDao().messageIsDeleted(id)
        }
    }

    suspend fun setMediaPath(id: String, path: String?) {
        withContext(Dispatchers.IO) {
            database.userDao().setMediaPath(id, path)
        }
    }

    /** Links a notification preview unless a real file got there first (the watcher can win the race). */
    suspend fun linkPreview(id: String, path: String) {
        withContext(Dispatchers.IO) {
            database.userDao().setMediaPathIfEmpty(id, path)
        }
    }

    /**
     * Links the real file [path] to message [id] unless it already has one;
     * a notification preview there is replaced and its copy deleted.
     */
    suspend fun linkFile(id: String, path: String) {
        withContext(Dispatchers.IO) {
            val current = database.userDao().getMediaPath(id)
            if (current == path) return@withContext
            if (current != null && !TempMediaStore.isPreview(current)) return@withContext
            database.userDao().setMediaPath(id, path)
            current?.let { tempStore.delete(listOf(it)) }
        }
    }

    /**
     * Links a fresh media copy of [kind] to the newest message of (user, app)
     * since [since] with that placeholder ("📷 Foto" takes a photo, "Figurinha"
     * a sticker), replacing a notification preview. Plain text after the photo
     * no longer steals it. No such message: the copy stays ownerless.
     */
    suspend fun linkMediaToRecentMessage(
        user: String,
        app: String,
        since: Long,
        path: String,
        kind: PlaceholderKind
    ) {
        withContext(Dispatchers.IO) {
            val target = database.userDao().getMessagesAwaitingMedia(user, app, since)
                .firstOrNull { placeholderKind(it.message) == kind }
                ?: return@withContext
            database.userDao().setMediaPath(target.id, path)
            target.mediaPath?.let { tempStore.delete(listOf(it)) }
        }
    }

    suspend fun linkedMediaPaths(): Set<String> {
        return withContext(Dispatchers.IO) {
            database.userDao().getAllMediaPaths().toSet()
        }
    }

    /** Removes the conversation's messages and media copies, except favorites. */
    suspend fun deleteConversation(user: String, app: String) {
        withContext(Dispatchers.IO) {
            val paths = database.userDao().getMediaPathsForChat(user, app)
            database.userDao().deleteChat(user, app)
            tempStore.delete(paths)
        }
    }

    // ---- Allowlist (opt-out: missing row == allowed) ----

    suspend fun isAllowed(user: String, app: String): Boolean {
        return withContext(Dispatchers.IO) {
            database.allowedContactDao().isAllowedRaw(user, app) ?: true
        }
    }

    suspend fun setAllowed(user: String, app: String, allowed: Boolean) {
        updateContact(user, app) { it.copy(allowed = allowed) }
    }

    suspend fun shouldSaveMessages(user: String, app: String): Boolean {
        return withContext(Dispatchers.IO) {
            database.allowedContactDao().get(user, app)?.saveMessages ?: true
        }
    }

    suspend fun setSaveMessages(user: String, app: String, save: Boolean) {
        updateContact(user, app) { it.copy(saveMessages = save) }
    }

    suspend fun isLocked(user: String, app: String): Boolean {
        return withContext(Dispatchers.IO) {
            database.allowedContactDao().get(user, app)?.locked ?: false
        }
    }

    suspend fun setLocked(user: String, app: String, locked: Boolean) {
        updateContact(user, app) { it.copy(locked = locked) }
    }

    // Read-modify-write so flipping one switch keeps the other one's value.
    private suspend fun updateContact(user: String, app: String, change: (AllowedContact) -> AllowedContact) {
        withContext(Dispatchers.IO) {
            database.withTransaction {
                val dao = database.allowedContactDao()
                dao.upsert(change(dao.get(user, app) ?: AllowedContact(user, app)))
            }
        }
    }

    fun knownConversations(): LiveData<List<KnownConversation>> =
        database.userDao().getKnownConversations()

    fun allowlist(): LiveData<List<AllowedContact>> =
        database.allowedContactDao().listAll()

    // ---- Tarefa 4: automatic cleanup (Room + staged media), throttled to 1x/day ----

    suspend fun runCleanupIfDue() {
        withContext(Dispatchers.IO) {
            try {
                val now = System.currentTimeMillis()
                if (now - CleanupPrefs.lastCleanup(appContext) < CLEANUP_INTERVAL_MS) return@withContext
                val cutoff = CleanupPrefs.retentionCutoff(appContext, now)
                database.userDao().deleteOlderThan(cutoff)
                // Every copy still linked to a stored message stays: deletion detection is
                // best-effort, so keeping only isDeleted media let the size cap erase the
                // photo of a message the sender deleted without WhatsApp re-notifying.
                val keep = database.userDao().getAllMediaPaths().toSet()
                tempStore.cleanup(cutoff, CleanupPrefs.maxMediaBytes(appContext), keep)
                CleanupPrefs.setLastCleanup(appContext, now)
            } catch (e: Exception) {
                Log.w(TAG, "cleanup failed: $e")
            }
        }
    }
}
