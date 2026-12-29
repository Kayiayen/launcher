package de.jrpie.android.launcher.ui

import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import de.jrpie.android.launcher.preferences.LauncherPreferences
import de.jrpie.android.launcher.preferences.theme.Font

/**
 * Installs a custom [LayoutInflater.Factory2] which applies the imported custom font
 * (cf. [Font.CUSTOM]) to every [TextView] created by the given inflater.
 *
 * This must be called *after* AppCompat has installed its own view factory
 * (i.e. after `super.onCreate(...)` of an AppCompatActivity),
 * and before any view inflation happens.
 */
fun wrapLayoutInflaterForCustomFont(inflater: LayoutInflater) {
    if (LauncherPreferences.theme().font() != Font.CUSTOM) {
        return
    }
    val typeface = Font.CUSTOM.getTypeface(inflater.context) ?: return
    val delegate = inflater.factory2

    inflater.factory2 = object : LayoutInflater.Factory2 {
        private fun applyTypeface(view: View?): View? {
            if (view is TextView) {
                /* preserve bold / italic styles */
                view.typeface = Typeface.create(typeface, view.typeface?.style ?: Typeface.NORMAL)
            }
            return view
        }

        override fun onCreateView(
            parent: View?,
            name: String,
            context: Context,
            attrs: AttributeSet
        ): View? {
            return applyTypeface(delegate?.onCreateView(parent, name, context, attrs))
        }

        override fun onCreateView(name: String, context: Context, attrs: AttributeSet): View? {
            return applyTypeface(delegate?.onCreateView(name, context, attrs))
        }
    }
}

/**
 * Applies the custom font to all [TextView]s in the view hierarchy rooted at [view].
 *
 * Used for views that are not created through a wrapped inflater,
 * e.g. the home screen ([de.jrpie.android.launcher.ui.HomeActivity] extends a plain Activity).
 */
fun applyCustomFontToViewTree(view: View?) {
    if (view == null) {
        return
    }
    if (LauncherPreferences.theme().font() != Font.CUSTOM) {
        return
    }
    val typeface = Font.CUSTOM.getTypeface(view.context) ?: return
    applyTypefaceRecursively(view, typeface)
}

private fun applyTypefaceRecursively(view: View, typeface: Typeface) {
    if (view is TextView) {
        view.typeface = Typeface.create(typeface, view.typeface?.style ?: Typeface.NORMAL)
    }
    if (view is ViewGroup) {
        for (i in 0 until view.childCount) {
            applyTypefaceRecursively(view.getChildAt(i), typeface)
        }
    }
}
