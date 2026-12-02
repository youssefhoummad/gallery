package com.temzit.gallery.util

import android.app.Activity
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import com.google.android.material.color.MaterialColors

/** Keep system icons readable over the surface each screen actually draws. */
object SystemBarAppearance {
    fun apply(activity: Activity) {
        val mediaCanvas = activity is com.temzit.gallery.ui.viewer.ViewerActivity ||
            activity is com.temzit.gallery.ui.editor.EditorActivity
        val surface = if (mediaCanvas) android.graphics.Color.BLACK else
            MaterialColors.getColor(activity, com.google.android.material.R.attr.colorSurface, "System bars")
        val lightSurface = ColorUtils.calculateLuminance(surface) > 0.5
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = lightSurface
            isAppearanceLightNavigationBars = lightSurface
        }
        if (!mediaCanvas) {
            // Navigation bar area uses the app background colour, with no system scrim.
            @Suppress("DEPRECATION")
            activity.window.navigationBarColor = surface
            if (android.os.Build.VERSION.SDK_INT >= 29) activity.window.isNavigationBarContrastEnforced = false
        }
    }
}
