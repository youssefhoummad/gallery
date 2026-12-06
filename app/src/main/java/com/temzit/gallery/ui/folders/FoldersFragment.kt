package com.temzit.gallery.ui.folders

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.temzit.gallery.R
import com.temzit.gallery.ui.common.PermissionHelper
import com.temzit.gallery.ui.common.SearchBarHost
import com.temzit.gallery.ui.common.SearchPill
import com.temzit.gallery.ui.common.SearchToggle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@AndroidEntryPoint
class FoldersFragment : Fragment(R.layout.fragment_folders), SearchToggle {

    private val viewModel: FoldersViewModel by viewModels()
    private var albums = false
    private var gridMode = false
    private var span = 2
    private lateinit var adapter: FoldersAdapter
    private lateinit var collectionsAdapter: CollectionsAdapter

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        albums = arguments?.getBoolean("albums") == true
        gridMode = albums || resources.configuration.screenWidthDp >= 600

        val recycler = view.findViewById<RecyclerView>(R.id.recycler)
        val empty = view.findViewById<TextView>(R.id.empty_view)
        val searchInput = view.findViewById<EditText>(R.id.search_input)

        collectionsAdapter = CollectionsAdapter { folder ->
            startActivity(Intent(requireContext(), FolderActivity::class.java).apply {
                putExtra(FolderActivity.EXTRA_SCOPE, folder.scope)
                putExtra(FolderActivity.EXTRA_NAME, getString(when (folder.scope) {
                    com.temzit.gallery.data.media.Scope.FAV -> R.string.col_favorites
                    com.temzit.gallery.data.media.Scope.SCREENS -> R.string.col_screenshots
                    com.temzit.gallery.data.media.Scope.SELFIES -> R.string.col_selfies
                    else -> R.string.col_people
                }))
            })
        }
        adapter = FoldersAdapter(
            onClick = { folder ->
                startActivity(Intent(requireContext(), FolderActivity::class.java).apply {
                    putExtra(FolderActivity.EXTRA_BUCKET_IDS, folder.bucketIds.toLongArray())
                    putExtra(FolderActivity.EXTRA_NAME, folder.name)
                })
            },
            onLongClick = { folder -> if (folder.scope == null) confirmExclude(folder) }
        )
        adapter.gridMode = gridMode
        applyLayoutManager(recycler)
        recycler.setHasFixedSize(true)
        recycler.adapter = ConcatAdapter(collectionsAdapter, adapter)
        empty.setOnClickListener { viewModel.refresh() }

        searchInput.doAfterTextChanged { viewModel.query.value = it?.toString().orEmpty() }
        view.findViewById<ImageButton>(R.id.btn_more).setOnClickListener {
            com.temzit.gallery.ui.common.OverflowMenu.show(requireContext(), it)
        }
        view.findViewById<ImageButton>(R.id.btn_search).visibility = View.GONE
        view.findViewById<ImageButton>(R.id.btn_search_close).setOnClickListener { toggleSearchUi() }
        view.findViewById<ImageButton>(R.id.btn_sort).setOnClickListener {
            val labels = arrayOf(getString(R.string.sort_count), getString(R.string.sort_name))
            val options = FolderSort.entries.toTypedArray()
            val checked = options.indexOf(viewModel.sort.value)
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.action_sort)
                .setSingleChoiceItems(labels, checked) { dialog, which ->
                    viewModel.sort.value = options[which]
                    dialog.dismiss()
                }
                .show()
        }
        view.findViewById<ImageButton>(R.id.btn_view).setOnClickListener {
            if (albums) {
                span = if (span == 2) 3 else 2
            } else {
                gridMode = !gridMode
            }
            adapter.gridMode = gridMode
            applyLayoutManager(recycler)
            adapter.notifyDataSetChanged()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.folders.collectLatest { list ->
                    val pinnedNow = viewModel.pinnedIds.value
                    val pinChanged = adapter.pinned != pinnedNow
                    adapter.pinned = pinnedNow
                    adapter.submitList(list) { if (pinChanged) adapter.notifyDataSetChanged() }
                    empty.visibility =
                        if (list.isEmpty() && PermissionHelper.hasPermission(requireContext()))
                            View.VISIBLE else View.GONE
                } }
                launch { kotlinx.coroutines.flow.combine(viewModel.collections, viewModel.query) { c, q -> if (q.isBlank()) c else emptyList() }
                    .collect { collectionsAdapter.items = it } }
                launch { viewModel.error.collectLatest { error ->
                    if (error != null) {
                        empty.visibility = View.VISIBLE
                        empty.text = getString(R.string.load_error) + "\n" + error.javaClass.simpleName + ": " + error.localizedMessage
                    } else empty.setText(R.string.empty_photos)
                } }
            }
        }
    }

    /** Long-press on a folder: pin it to the top, or hide it from the Photos tab. */
    private fun confirmExclude(folder: com.temzit.gallery.data.media.FolderInfo) {
        val pinned = viewModel.isPinned(folder)
        val excluded = viewModel.isExcluded(folder)
        val items = arrayOf(
            getString(if (pinned) R.string.folder_unpin_action else R.string.folder_pin_action),
            getString(if (excluded) R.string.folder_unhide_action else R.string.folder_hide_action)
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(folder.name)
            .setItems(items) { _, which ->
                if (which == 0) viewModel.setPinned(folder, !pinned)
                else confirmHide(folder, excluded)
            }
            .show()
    }

    private fun confirmHide(folder: com.temzit.gallery.data.media.FolderInfo, excluded: Boolean) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(folder.name)
            .setMessage(if (excluded) R.string.folder_unhide_message else R.string.folder_hide_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(if (excluded) R.string.folder_unhide_action else R.string.folder_hide_action) { _, _ ->
                viewModel.setExcluded(folder, !excluded)
            }
            .show()
    }

    override fun toggleSearchUi() {
        val pill = view?.findViewById<View>(R.id.search_pill) ?: return
        SearchPill.toggle(pill) { visible ->
            (activity as? SearchBarHost)?.setNavBarVisible(!visible)
        }
    }

    override fun isSearchOpen(): Boolean =
        view?.findViewById<View>(R.id.search_pill)?.visibility == View.VISIBLE

    private fun applyLayoutManager(recycler: RecyclerView) {
        if (gridMode) {
            val grid = GridLayoutManager(requireContext(), span)
            grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int =
                    if (collectionsAdapter.itemCount > 0 && position == 0) grid.spanCount else 1
            }
            recycler.layoutManager = grid
            com.temzit.gallery.ui.common.AdaptiveGrid.bind(recycler, grid, { 190 })
        } else recycler.layoutManager = LinearLayoutManager(requireContext())
    }

    companion object {
        fun newInstance(albums: Boolean) = FoldersFragment().apply {
            arguments = bundleOf("albums" to albums)
        }
    }
}
