package com.temzit.gallery.ui.settings

import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.temzit.gallery.R
import com.temzit.gallery.data.ExclusionStore
import com.temzit.gallery.data.MediaRepository
import com.temzit.gallery.data.media.FolderInfo
import com.temzit.gallery.ui.folders.FoldersAdapter
import com.temzit.gallery.util.applyBottomInset
import com.temzit.gallery.util.applyTopInset
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Lists the folders hidden from the Photos tab; tapping one offers to show it again. */
@AndroidEntryPoint
class ExcludedFoldersActivity : AppCompatActivity() {

    @Inject lateinit var repository: MediaRepository
    @Inject lateinit var exclusions: ExclusionStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_excluded_folders)
        findViewById<View>(R.id.excluded_toolbar_row).applyTopInset()
        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }

        val recycler = findViewById<RecyclerView>(R.id.recycler)
        val empty = findViewById<TextView>(R.id.empty_view)
        val adapter = FoldersAdapter(onClick = { folder -> confirmInclude(folder) })
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter
        recycler.applyBottomInset()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(repository.folders, exclusions.excluded) { folders, ex ->
                    folders.filter { f -> f.bucketIds.all { it in ex } }
                }.collectLatest { list ->
                    adapter.submitList(list)
                    empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
        lifecycleScope.launch { repository.refreshFolders() }
    }

    private fun confirmInclude(folder: FolderInfo) {
        MaterialAlertDialogBuilder(this)
            .setTitle(folder.name)
            .setMessage(R.string.folder_unhide_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.folder_unhide_action) { _, _ ->
                exclusions.setExcluded(folder.bucketIds, false)
            }
            .show()
    }
}
