package com.temzit.gallery.ui.common

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.widget.PopupMenu
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.temzit.gallery.R
import com.temzit.gallery.ui.folders.TrashActivity

/** Three-dots menu: recycle bin, settings, about. */
object OverflowMenu {
    fun show(context: Context, anchor: View) {
        val menu = PopupMenu(context, anchor)
        val api30 = android.os.Build.VERSION.SDK_INT >= 30
        if (api30) menu.menu.add(0, 1, 0, R.string.menu_trash)
        if (com.temzit.gallery.faces.FaceFeature.ENABLED) menu.menu.add(0, 6, 0, R.string.menu_people)
        menu.menu.add(0, 2, 1, R.string.menu_settings)
        menu.menu.add(0, 3, 2, R.string.menu_about)
        menu.menu.add(0, 4, 3, R.string.menu_language)
        menu.menu.add(0, 5, 4, R.string.intro_replay)
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> context.startActivity(Intent(context, TrashActivity::class.java))
                // No in-app settings exist: open the system page for this app (permissions, storage).
                2 -> context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                )
                6 -> context.startActivity(Intent(context, com.temzit.gallery.faces.ui.PeopleActivity::class.java))
                3 -> about(context)
                4 -> language(context)
                5 -> context.startActivity(Intent(context, com.temzit.gallery.ui.main.WelcomeActivity::class.java))
            }
            true
        }
        menu.show()
    }

    private fun language(context: Context) {
        val tags = arrayOf("", "ar", "en")
        val selected = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales().toLanguageTags()
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.menu_language)
            .setSingleChoiceItems(arrayOf(context.getString(R.string.language_system), context.getString(R.string.language_arabic), context.getString(R.string.language_english)), tags.indexOf(selected).coerceAtLeast(0)) { dialog, which ->
                dialog.dismiss()
                androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags(tags[which]))
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun about(context: Context) {
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        } catch (_: Exception) { "" }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.about_name)
            .setMessage(context.getString(R.string.about_version, version) + "\n\n" + context.getString(R.string.about_body))
            .setPositiveButton(R.string.ok, null)
            .show()
    }
}
