package com.temzit.gallery.util

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

private fun systemBarsAndCutout() =
    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()

/** Adds the status-bar/cutout height to this view's existing top padding. */
fun View.applyTopInset() {
    val base = paddingTop
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val t = insets.getInsets(systemBarsAndCutout())
        v.updatePadding(top = base + t.top)
        insets
    }
}

/** Adds the navigation-bar height to this view's existing bottom padding. */
fun View.applyBottomInset() {
    val base = paddingBottom
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val t = insets.getInsets(systemBarsAndCutout())
        v.updatePadding(bottom = base + t.bottom)
        insets
    }
}
