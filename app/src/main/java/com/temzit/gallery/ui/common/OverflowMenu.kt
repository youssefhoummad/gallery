package com.temzit.gallery.ui.common

import android.content.Context
import android.content.Intent
import android.view.View
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.temzit.gallery.R
import com.temzit.gallery.ui.folders.TrashActivity

/** Three-dots menu: recycle bin, settings, about. */
object OverflowMenu {
    fun show(context: Context, anchor: View) {
        val api30 = android.os.Build.VERSION.SDK_INT >= 30
        val entries = mutableListOf<IconMenu.Entry>()
        if (api30) entries += IconMenu.Entry(1, R.drawable.ic_delete, context.getString(R.string.menu_trash))
        if (com.temzit.gallery.faces.FaceFeature.ENABLED) entries += IconMenu.Entry(6, R.drawable.ic_people, context.getString(R.string.menu_people))
        entries += IconMenu.Entry(2, R.drawable.ic_settings, context.getString(R.string.menu_settings))
        entries += IconMenu.Entry(3, R.drawable.ic_info, context.getString(R.string.menu_about))
        entries += IconMenu.Entry(4, R.drawable.ic_language, context.getString(R.string.menu_language))
        entries += IconMenu.Entry(5, R.drawable.ic_guide, context.getString(R.string.intro_replay))
        IconMenu.show(anchor, entries) { id ->
            when (id) {
                1 -> context.startActivity(Intent(context, TrashActivity::class.java))
                2 -> context.startActivity(Intent(context, com.temzit.gallery.ui.settings.SettingsActivity::class.java))
                6 -> context.startActivity(Intent(context, com.temzit.gallery.faces.ui.PeopleActivity::class.java))
                3 -> about(context)
                4 -> language(context)
                5 -> context.startActivity(Intent(context, com.temzit.gallery.ui.main.WelcomeActivity::class.java))
            }
        }
    }

    /** Shared with the settings page, which has its own About row. */
    fun showAbout(context: Context) = about(context)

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
