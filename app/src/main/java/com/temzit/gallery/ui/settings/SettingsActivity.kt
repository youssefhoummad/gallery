package com.temzit.gallery.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.temzit.gallery.R
import com.temzit.gallery.data.ExclusionStore
import com.temzit.gallery.data.MediaRepository
import com.temzit.gallery.faces.FaceFeature
import com.temzit.gallery.faces.FaceScanner
import com.temzit.gallery.ui.common.OverflowMenu
import com.temzit.gallery.util.applyBottomInset
import com.temzit.gallery.util.applyTopInset
import com.temzit.gallery.util.toWesternDigits
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SettingsActivity : AppCompatActivity() {

    @Inject lateinit var exclusions: ExclusionStore
    @Inject lateinit var repository: MediaRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.settings_toolbar_row).applyTopInset()
        findViewById<View>(R.id.settings_scroll).applyBottomInset()
        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }

        findViewById<View>(R.id.row_excluded).setOnClickListener {
            startActivity(Intent(this, ExcludedFoldersActivity::class.java))
        }
        val scanRow = findViewById<View>(R.id.row_face_scan)
        if (FaceFeature.ENABLED) {
            // Scans photos added since the last scan; a scan already running is left alone.
            scanRow.setOnClickListener { FaceScanner.enable(this) }
        } else {
            scanRow.visibility = View.GONE
        }
        findViewById<View>(R.id.row_about).setOnClickListener { OverflowMenu.showAbout(this) }
        findViewById<View>(R.id.row_system).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        val excludedSubtitle = findViewById<TextView>(R.id.excluded_subtitle)
        val scanSubtitle = findViewById<TextView>(R.id.face_scan_subtitle)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(repository.folders, exclusions.excluded) { folders, ex ->
                        folders.count { f -> f.bucketIds.all { it in ex } }
                    }.collectLatest { n ->
                        excludedSubtitle.text = if (n == 0) getString(R.string.settings_excluded_none)
                            else getString(R.string.items_count, n).toWesternDigits()
                    }
                }
                launch {
                    FaceScanner.state.collectLatest { s ->
                        scanSubtitle.text = when {
                            s.running -> getString(R.string.people_scanning, s.done, s.total).toWesternDigits()
                            s.failed -> getString(R.string.settings_face_scan_error)
                            s.total > 0 -> getString(R.string.settings_face_scan_done)
                            else -> getString(R.string.settings_face_scan_idle)
                        }
                    }
                }
            }
        }
    }
}
