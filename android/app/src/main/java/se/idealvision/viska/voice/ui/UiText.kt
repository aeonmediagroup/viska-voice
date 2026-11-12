package se.idealvision.viska.voice.ui

import android.content.Context
import androidx.annotation.StringRes

/** A user-facing message that can be produced without an Android Context. */
sealed interface UiText {
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText
    /** Only external values; embed them in a localized Res before presenting them. */
    data class Raw(val value: String) : UiText
}

fun UiText.resolve(context: Context): String = when (this) {
    is UiText.Res -> context.getString(id, *args.map { if (it is UiText) it.resolve(context) else it }.toTypedArray())
    is UiText.Raw -> value
}
