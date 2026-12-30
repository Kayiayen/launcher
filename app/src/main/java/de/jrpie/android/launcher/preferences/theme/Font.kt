package de.jrpie.android.launcher.preferences.theme

import android.content.Context
import android.content.res.Resources
import android.graphics.Typeface
import android.util.Log
import androidx.core.content.res.ResourcesCompat
import de.jrpie.android.launcher.LOG_TAG
import de.jrpie.android.launcher.R
import java.io.File

/**
 * Changes here must also be added to @array/settings_theme_font_values
 */

@Suppress("unused")
enum class Font(val id: Int, val getTypeface: (Context) -> Typeface?) {
    HACK(
        R.style.fontHack,
        { c -> ResourcesCompat.getFont(c, R.font.hack) }),
    SYSTEM_DEFAULT(
        R.style.fontSystemDefault,
        { _ -> Typeface.DEFAULT }),
    SANS_SERIF(
        R.style.fontSansSerif,
        { _ -> Typeface.SANS_SERIF }),
    SERIF(
        R.style.fontSerif,
        { _ -> Typeface.SERIF }),
    MONOSPACE(
        R.style.fontMonospace,
        { _ -> Typeface.MONOSPACE }),
    SERIF_MONOSPACE(
        R.style.fontSerifMonospace,
        { _ -> Typeface.create("serif-monospace", Typeface.NORMAL) }),
    CUSTOM(
        R.style.fontCustom,
        { c -> loadCustomTypeface(c) }),
    ;

    fun applyToTheme(theme: Resources.Theme) {
        theme.applyStyle(id, true)
    }

    companion object {
        /**
         * The location of the font file imported by the user.
         * Both ttf and otf files are supported, the file extension does not matter.
         */
        fun customFontFile(context: Context): File =
            File(context.filesDir, "fonts/custom_font.ttf")

        fun isCustomFontImported(context: Context): Boolean =
            customFontFile(context).isFile

        @Volatile
        private var cachedCustomTypeface: Typeface? = null

        @Volatile
        private var cachedFontFileModified: Long = -1

        private fun loadCustomTypeface(context: Context): Typeface? {
            val file = customFontFile(context)
            if (!file.isFile) {
                return null
            }
            val modified = file.lastModified()
            if (modified != cachedFontFileModified) {
                cachedCustomTypeface = try {
                    Typeface.createFromFile(file)
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "unable to load custom font", e)
                    null
                }
                cachedFontFileModified = modified
            }
            return cachedCustomTypeface
        }
    }
}