package se.idealvision.viska.voice.lang

import android.content.Context
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype

/**
 * Reads the language signals from Android for [LanguageResolver].
 *
 * Why getLastInputMethodSubtype(): FUTO Keyboard switches to the FIRST voice subtype of our IME
 * (RichInputMethodManager.updateShortcutIme takes subtypes.get(0)), so our own current subtype never
 * says which language FUTO was in. Once we are active, getCurrentInputMethodSubtype() returns OUR
 * subtype, and getEnabledInputMethodSubtypeList(FUTO) only lists what is enabled, not what was last
 * used, so neither can tell sv from en. getLastInputMethodSubtype() (API 3+, deprecated but still
 * working on API 28-35) returns the subtype that was active in the previous IME, which is FUTO's
 * language at the moment of the mic press.
 *
 * Known limits: it is best-effort. It can be null (first use, after reboot) or stale, and some
 * builds may return our own voice subtype, which is ignored here (mode "voice" or equal to our current
 * subtype). Then we fall back to EditorInfo.hintLocales, then the last used language, then the default.
 * FUTO Keyboard in practice ends up on "last used".
 */
object AndroidLanguageSource {
    @Suppress("DEPRECATION")
    fun previousImeTag(ctx: Context): String? = try {
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val last = imm.lastInputMethodSubtype
        if (last == null) null
        else LanguageResolver.usableSubtypeTag(tagOf(last), last.mode, isOwnSubtype = last == imm.currentInputMethodSubtype)
    } catch (e: Exception) {
        null
    }

    private fun tagOf(st: InputMethodSubtype): String? =
        st.languageTag.takeIf { it.isNotEmpty() } ?: st.locale.takeIf { it.isNotEmpty() }

    fun hintTags(info: EditorInfo?): List<String> {
        val l = info?.hintLocales ?: return emptyList()
        return (0 until l.size()).map { l.get(it).toLanguageTag() }
    }
}
