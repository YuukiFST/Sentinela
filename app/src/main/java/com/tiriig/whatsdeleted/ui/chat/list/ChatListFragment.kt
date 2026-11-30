package com.tiriig.whatsdeleted.ui.chat.list

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.navigation.fragment.findNavController
import com.google.android.material.snackbar.Snackbar
import com.tiriig.whatsdeleted.R
import com.tiriig.whatsdeleted.databinding.FragmentChatListBinding
import com.tiriig.whatsdeleted.services.MediaObserverService
import com.tiriig.whatsdeleted.ui.chat.ChatKey
import com.tiriig.whatsdeleted.ui.chat.ChatRow
import com.tiriig.whatsdeleted.ui.chat.ChatViewModel
import com.tiriig.whatsdeleted.utility.canReadWhatsAppFolders
import com.tiriig.whatsdeleted.utility.hasFullMediaAccess
import com.tiriig.whatsdeleted.utility.hasMediaPermissions
import com.tiriig.whatsdeleted.utility.hide
import com.tiriig.whatsdeleted.utility.mediaPermissions
import com.tiriig.whatsdeleted.utility.openAllFilesAccessSettings
import com.tiriig.whatsdeleted.utility.show
import com.tiriig.whatsdeleted.utility.toast
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class ChatListFragment : Fragment() {

    private val adapter = ChatListAdapter(
        onClick = { onRowClick(it) },
        onLongClick = { onRowLongClick(it) },
        onLockClick = { viewModel.toggleLock(it) }
    )
    private val viewModel: ChatViewModel by viewModels()

    private var _binding: FragmentChatListBinding? = null
    private val binding get() = _binding!!

    // Back leaves selection mode before it leaves the screen.
    private val exitSelectionOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = viewModel.exitSelection()
    }

    // Whether the toolbar currently shows the selection title, close button and actions.
    private var selectionBarShown = false

    private val mediaPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshMediaBanner()
        }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentChatListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupMenu()
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, exitSelectionOnBack)
        binding.recyclerView.adapter = adapter
        fetchChat()
        binding.mediaBannerBtn.setOnClickListener {
            if (!requireContext().hasMediaPermissions()) {
                mediaPermissionLauncher.launch(mediaPermissions())
            } else {
                requireContext().openAllFilesAccessSettings()
            }
        }
        refreshMediaBanner()
        setVersionLabel()
    }

    override fun onResume() {
        super.onResume()
        // Permission can be revoked in system Settings while we are away.
        if (_binding != null) refreshMediaBanner()
    }

    /**
     * Media capture needs the runtime permissions, then "All files access" for
     * stickers/GIFs/voice notes; text backup works without either. One step at
     * a time: the banner asks for whichever is still missing.
     */
    private fun refreshMediaBanner() {
        val context = requireContext()
        val runtimeGranted = context.hasMediaPermissions()
        binding.mediaBanner.isVisible = !runtimeGranted || !context.canReadWhatsAppFolders()
        binding.mediaBannerText.setText(
            if (runtimeGranted) R.string.media_perm_files_notice else R.string.media_perm_notice
        )
        binding.mediaBannerBtn.setText(
            if (runtimeGranted) R.string.media_perm_files_allow else R.string.media_perm_allow
        )
        // Watchers only attach to folders readable at start; restart after a grant.
        if (context.hasFullMediaAccess()) {
            try {
                context.startService(Intent(context, MediaObserverService::class.java))
            } catch (_: Exception) { }
        }
    }

    private fun setVersionLabel() {
        val version = try {
            val pm = requireContext().packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    requireContext().packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(requireContext().packageName, 0)
            }
            info.versionName ?: ""
        } catch (_: Exception) {
            ""
        }
        binding.versionTv.text = if (version.isNotEmpty()) "v$version" else ""
    }

    private fun setupMenu() {
        (requireActivity() as MenuHost).addMenuProvider(
            object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    menuInflater.inflate(R.menu.chat_list_menu, menu)
                }

                override fun onPrepareMenu(menu: Menu) {
                    val selecting = viewModel.isSelecting
                    menu.setGroupVisible(R.id.group_browse, !selecting)
                    menu.setGroupVisible(R.id.group_selection, selecting)
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                    return when (menuItem.itemId) {
                        R.id.action_allowlist -> {
                            findNavController().navigate(R.id.allowedContactsFragment)
                            true
                        }
                        R.id.action_ignored -> {
                            findNavController().navigate(R.id.ignoredContactsFragment)
                            true
                        }
                        R.id.action_select_all -> {
                            viewModel.toggleSelectAll()
                            true
                        }
                        R.id.action_lock_selected -> {
                            if (viewModel.selectedKeys().isEmpty()) toast(getString(R.string.nothing_selected))
                            else viewModel.lockSelected()
                            true
                        }
                        R.id.action_delete_selected -> {
                            confirmBulk(block = false)
                            true
                        }
                        R.id.action_block_selected -> {
                            confirmBulk(block = true)
                            true
                        }
                        // The close button of selection mode.
                        android.R.id.home -> if (viewModel.isSelecting) {
                            viewModel.exitSelection()
                            true
                        } else false
                        else -> false
                    }
                }
            },
            viewLifecycleOwner,
            Lifecycle.State.RESUMED
        )
    }

    private fun onRowClick(row: ChatRow) {
        when {
            !viewModel.isSelecting -> findNavController().navigate(
                R.id.chatDetailFragment,
                bundleOf("user" to row.chat.user, "app" to row.chat.app)
            )
            row.locked -> toast(getString(R.string.chat_locked_hint))
            else -> viewModel.toggleSelected(row)
        }
    }

    private fun onRowLongClick(row: ChatRow) {
        when {
            !viewModel.isSelecting -> {
                viewModel.startSelection(row)
                if (row.locked) toast(getString(R.string.chat_locked_hint))
            }
            row.locked -> toast(getString(R.string.chat_locked_hint))
            else -> viewModel.toggleSelected(row)
        }
    }

    /** Delete, or with [block] delete and stop saving, every selected conversation. */
    private fun confirmBulk(block: Boolean) {
        val targets = viewModel.selectedKeys()
        if (targets.isEmpty()) {
            toast(getString(R.string.nothing_selected))
            return
        }
        val count = targets.size
        val title = if (block) R.plurals.block_selected_title else R.plurals.delete_selected_title
        AlertDialog.Builder(requireContext())
            .setTitle(resources.getQuantityString(title, count, count))
            .setMessage(if (block) R.string.block_selected_body else R.string.delete_selected_body)
            .setPositiveButton(if (block) R.string.block else R.string.delete_chat) { _, _ ->
                viewModel.deleteConversations(targets, ignore = block)
                if (block) showBlockedUndo(targets)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // Blocking used to be a dead end: say where it is undone, and offer it now.
    private fun showBlockedUndo(keys: List<ChatKey>) {
        val root = _binding?.root ?: return
        val text = resources.getQuantityString(R.plurals.blocked_count, keys.size, keys.size)
        Snackbar.make(root, text, Snackbar.LENGTH_LONG)
            .setAction(R.string.stop_ignoring) { viewModel.stopIgnoring(keys) }
            .show()
    }

    private fun fetchChat() {
        viewModel.chatRows.observe(viewLifecycleOwner) { rows ->
            if (rows.isEmpty()) {
                binding.emptyIcon.show()
                binding.emptyTv.show()
                if (viewModel.isSelecting) viewModel.exitSelection()
            } else {
                binding.emptyIcon.hide()
                binding.emptyTv.hide()
            }
            adapter.submitList(rows)
            binding.loading.hide()
            renderSelectionBar(rows)
        }
    }

    /** Selection mode borrows the activity toolbar: count as title, X to close, bulk actions. */
    private fun renderSelectionBar(rows: List<ChatRow>) {
        val selecting = viewModel.isSelecting
        exitSelectionOnBack.isEnabled = selecting
        val bar = (requireActivity() as AppCompatActivity).supportActionBar
        if (selecting) {
            val count = rows.count { it.selected }
            bar?.title = resources.getQuantityString(R.plurals.selection_count, count, count)
            if (!selectionBarShown) {
                bar?.setDisplayHomeAsUpEnabled(true)
                bar?.setHomeAsUpIndicator(R.drawable.ic_close_24)
                bar?.setHomeActionContentDescription(R.string.cancel_selection)
            }
        } else if (selectionBarShown) {
            restoreToolbar(bar)
        }
        if (selecting != selectionBarShown) requireActivity().invalidateMenu()
        selectionBarShown = selecting
    }

    private fun restoreToolbar(bar: ActionBar?) {
        bar?.title = getString(R.string.app_name)
        bar?.setDisplayHomeAsUpEnabled(false)
        bar?.setHomeAsUpIndicator(null)
        bar?.setHomeActionContentDescription(0)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        if (selectionBarShown) {
            restoreToolbar((requireActivity() as AppCompatActivity).supportActionBar)
            selectionBarShown = false
        }
        binding.recyclerView.adapter = null
        _binding = null
    }
}
