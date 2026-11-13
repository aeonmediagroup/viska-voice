package se.idealvision.viska.voice.ui

import android.app.Activity
import android.view.WindowManager

/**
 * Give a dialog-themed dictation activity the width of the keyboard panel it
 * reuses. The platform's default dialog width squeezed the status text into
 * one letter per line next to the language and mode buttons.
 */
fun Activity.useDictationDialogWidth() {
    val metrics = resources.displayMetrics
    val maxWidth = (560 * metrics.density).toInt()
    val width = minOf((metrics.widthPixels * 0.94f).toInt(), maxWidth)
    window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
}
