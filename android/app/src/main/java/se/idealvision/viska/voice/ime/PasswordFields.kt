package se.idealvision.viska.voice.ime

import android.text.InputType

/** Classifies an [android.view.inputmethod.EditorInfo.inputType]. Pure, so it is unit tested without a device. */
object PasswordFields {
    /**
     * True for every password variation: text password, visible password, web password and numeric password.
     * Viska Voice never records for such a field.
     */
    fun isPassword(inputType: Int): Boolean {
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }
}
