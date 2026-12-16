package se.idealvision.viska.voice.ime

import android.text.InputType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordFieldsTest {
    private val text = InputType.TYPE_CLASS_TEXT
    private val number = InputType.TYPE_CLASS_NUMBER

    @Test
    fun textPasswordVariationsAreBlocked() {
        assertTrue(PasswordFields.isPassword(text or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertTrue(PasswordFields.isPassword(text or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertTrue(PasswordFields.isPassword(text or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
    }

    @Test
    fun numericPasswordIsBlocked() {
        assertTrue(PasswordFields.isPassword(number or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
    }

    @Test
    fun passwordWithOtherFlagsIsStillBlocked() {
        val flags = InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        assertTrue(PasswordFields.isPassword(text or InputType.TYPE_TEXT_VARIATION_PASSWORD or flags))
        assertTrue(PasswordFields.isPassword(number or InputType.TYPE_NUMBER_VARIATION_PASSWORD or InputType.TYPE_NUMBER_FLAG_SIGNED))
    }

    @Test
    fun ordinaryFieldsAreNotBlocked() {
        assertFalse(PasswordFields.isPassword(0))
        assertFalse(PasswordFields.isPassword(text))
        assertFalse(PasswordFields.isPassword(text or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
        assertFalse(PasswordFields.isPassword(text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        assertFalse(PasswordFields.isPassword(text or InputType.TYPE_TEXT_VARIATION_URI))
        assertFalse(PasswordFields.isPassword(text or InputType.TYPE_TEXT_VARIATION_NORMAL))
        assertFalse(PasswordFields.isPassword(number))
        assertFalse(PasswordFields.isPassword(number or InputType.TYPE_NUMBER_VARIATION_NORMAL))
        assertFalse(PasswordFields.isPassword(InputType.TYPE_CLASS_PHONE))
    }

    @Test
    fun sameVariationBitsInAnotherClassAreNotPasswords() {
        // The text variation 0x80 means something else in the phone and datetime classes; the class decides.
        assertFalse(PasswordFields.isPassword(InputType.TYPE_CLASS_PHONE or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertFalse(PasswordFields.isPassword(InputType.TYPE_CLASS_DATETIME or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        // The numeric password variation (0x10) is the text "URI" variation in the text class.
        assertFalse(PasswordFields.isPassword(text or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
    }

    @Test
    fun noInputTypeIsNotBlocked() {
        assertFalse(PasswordFields.isPassword(InputType.TYPE_NULL))
    }
}
