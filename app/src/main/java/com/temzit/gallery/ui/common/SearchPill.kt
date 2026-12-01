package com.temzit.gallery.ui.common

import android.content.Context
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import com.temzit.gallery.R

/** Shared open/close behavior for the floating search pill. */
object SearchPill {

    fun toggle(pill: View, onVisibility: ((visible: Boolean) -> Unit)? = null) {
        val input = pill.findViewById<EditText>(R.id.search_input)
        val imm = input.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (pill.visibility == View.VISIBLE) {
            input.setText("")
            pill.visibility = View.GONE
            imm.hideSoftInputFromWindow(input.windowToken, 0)
            onVisibility?.invoke(false)
        } else {
            pill.visibility = View.VISIBLE
            input.requestFocus()
            input.post { imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }
            onVisibility?.invoke(true)
        }
    }
}
