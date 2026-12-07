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
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.temzit.gallery.data.ExclusionStore
import com.temzit.gallery.data.MediaRepository
import com.temzit.gallery.data.media.DiagReport
import com.temzit.gallery.data.media.MediaStoreSource
import com.temzit.gallery.ui.common.PermissionHelper
import com.temzit.gallery.util.toast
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
    @Inject lateinit var store: MediaStoreSource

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
        findViewById<View>(R.id.row_diagnostics).setOnClickListener { showDiagnostics() }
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

    private fun showDiagnostics() {
        lifecycleScope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try { store.diagnostics(exclusions.excluded.value) } catch (_: Throwable) { null }
            } ?: return@launch
            val pi = try { packageManager.getPackageInfo(packageName, 0) } catch (_: Exception) { null }
            val code = pi?.let {
                @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong()
            } ?: 0L
            fun n(v: Int) = if (v < 0) getString(R.string.diag_failed) else v.toString()
            val perm = when (PermissionHelper.state(this@SettingsActivity)) {
                PermissionHelper.State.FULL -> getString(R.string.diag_perm_full)
                PermissionHelper.State.PARTIAL -> getString(R.string.diag_perm_partial)
                PermissionHelper.State.NONE -> getString(R.string.diag_perm_none)
            }
            val sb = StringBuilder()
            fun line(label: Int, value: String) { sb.append(getString(label)).append(": ").append(value).append('\n') }
            line(R.string.diag_version, (pi?.versionName ?: "?") + " (" + code + ")")
            line(R.string.diag_permission, perm)
            line(R.string.diag_total, n(r.totalImages))
            line(R.string.diag_rule_name, n(r.nameRule))
            line(R.string.diag_rule_bucket, n(r.bucketRule))
            for ((name, count) in r.buckets) sb.append("    ").append(name).append(": ").append(count).append('\n')
            line(R.string.diag_screen, r.screenPairs.ifBlank { "-" })
            line(R.string.diag_rule_size, n(r.dimsRule))
            line(R.string.diag_manual, r.manual.toString())
            line(R.string.diag_final, n(r.finalCount))
            val screenCount = try { repository.collectionSnapshot(com.temzit.gallery.data.media.Scope.SCREENS).size } catch (_: Throwable) { -1 }
            line(R.string.diag_screen_count, n(screenCount))
            if (r.excludedNames.isNotEmpty())
                sb.append(getString(R.string.diag_excluded)).append(": ").append(r.excludedNames.joinToString(", ")).append('\n')
            line(R.string.diag_people, n(r.peopleTotal) + " (" + getString(R.string.diag_people_named) + " " + n(r.peopleNamed) + ")")
            sb.append(getString(R.string.diag_top_buckets)).append(":\n")
            for ((name, count) in r.topBuckets) sb.append("    ").append(name).append(": ").append(count).append('\n')
            val text = sb.toString().trim()
            MaterialAlertDialogBuilder(this@SettingsActivity)
                .setTitle(R.string.settings_diagnostics)
                .setMessage(text)
                .setPositiveButton(R.string.ok, null)
                .setNeutralButton(R.string.diag_copy) { _, _ ->
                    val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.settings_diagnostics), text))
                    toast(getString(R.string.diag_copied))
                }
                .show()
        }
    }
}
