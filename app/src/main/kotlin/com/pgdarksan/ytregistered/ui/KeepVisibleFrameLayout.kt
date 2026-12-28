package com.pgdarksan.ytregistered.ui

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout

/**
 * Hosts the player WebView (and its fullscreen view). A WebView stops its video as soon as it is
 * told that the window is hidden, which also happens when the screen turns off. While
 * [keepVisible] is true that notice is held back; clearing it delivers the held notice.
 */
class KeepVisibleFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private var actualWindowVisibility = View.VISIBLE

    var keepVisible: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!value && actualWindowVisibility != View.VISIBLE) {
                super.dispatchWindowVisibilityChanged(actualWindowVisibility)
            }
        }

    override fun dispatchWindowVisibilityChanged(visibility: Int) {
        actualWindowVisibility = visibility
        if (keepVisible && visibility != View.VISIBLE) return
        super.dispatchWindowVisibilityChanged(visibility)
    }
}
