package com.tiriig.whatsdeleted.ui.chat.list

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.tiriig.whatsdeleted.R
import com.tiriig.whatsdeleted.databinding.ItemChatBinding
import com.tiriig.whatsdeleted.ui.chat.ChatRow
import com.tiriig.whatsdeleted.utility.changeBackgroundColor
import com.tiriig.whatsdeleted.utility.getTime
import com.tiriig.whatsdeleted.utility.loadImage
import com.tiriig.whatsdeleted.utility.name

/**
 * Conversation list. A long-press starts selection; while selecting, a tap
 * toggles the row and the padlock locks or unlocks it. Outside selection the
 * padlock only marks locked rows and the tap falls through to the row.
 */
class ChatListAdapter(
    private val onClick: (ChatRow) -> Unit,
    private val onLongClick: (ChatRow) -> Unit,
    private val onLockClick: (ChatRow) -> Unit
) : ListAdapter<ChatRow, ChatListAdapter.ViewHolder>(ChatListDiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemChatBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemChatBinding) :
        RecyclerView.ViewHolder(binding.root) {
        //Used to store the clicked data
        private var current: ChatRow? = null

        init {
            binding.root.setOnClickListener { current?.let(onClick) }
            binding.root.setOnLongClickListener {
                current?.let(onLongClick)
                true
            }
            binding.lockBtn.setOnClickListener { current?.let(onLockClick) }
        }

        fun bind(row: ChatRow) {
            current = row
            val chat = row.chat
            binding.user.text = chat.user
            binding.fromApp.text = chat.app.name()
            //Change chip background color based on app
            binding.fromApp.changeBackgroundColor(chat.app)
            binding.lastMessage.text = chat.message
            binding.date.text = chat.dateTime.getTime()

            binding.root.isActivated = row.selected
            if (row.selected) {
                Glide.with(binding.image).clear(binding.image)
                binding.image.setImageResource(R.drawable.ic_check_circle_48)
            } else {
                binding.image.loadImage(if (chat.isGroup) R.drawable.chat_group else R.drawable.chat_user)
            }

            val lock = binding.lockBtn
            lock.visibility = if (row.selectionMode || row.locked) View.VISIBLE else View.INVISIBLE
            lock.isClickable = row.selectionMode
            lock.isFocusable = row.selectionMode
            lock.setImageResource(if (row.locked) R.drawable.ic_lock_24 else R.drawable.ic_lock_open_24)
            lock.contentDescription = lock.context.getString(
                if (row.locked) R.string.unlock_chat else R.string.lock_chat
            )
        }
    }

    class ChatListDiffCallback : DiffUtil.ItemCallback<ChatRow>() {
        override fun areItemsTheSame(oldItem: ChatRow, newItem: ChatRow): Boolean {
            return oldItem.chat.user == newItem.chat.user && oldItem.chat.app == newItem.chat.app
        }

        override fun areContentsTheSame(oldItem: ChatRow, newItem: ChatRow): Boolean {
            return oldItem == newItem
        }
    }

}
