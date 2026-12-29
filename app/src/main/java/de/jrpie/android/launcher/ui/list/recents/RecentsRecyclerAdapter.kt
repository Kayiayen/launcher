package de.jrpie.android.launcher.ui.list.recents

import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import de.jrpie.android.launcher.R
import de.jrpie.android.launcher.apps.AbstractDetailedAppInfo
import de.jrpie.android.launcher.preferences.LauncherPreferences
import de.jrpie.android.launcher.ui.list.apps.AppContextMenu
import de.jrpie.android.launcher.ui.transformMonochrome

/**
 * A [RecyclerView] adapter showing the list of recently used apps,
 * cf. [de.jrpie.android.launcher.ui.list.apps.AppsRecyclerAdapter].
 */
class RecentsRecyclerAdapter(val activity: AppCompatActivity) :
    RecyclerView.Adapter<RecentsRecyclerAdapter.ViewHolder>() {

    private var apps: List<AbstractDetailedAppInfo> = emptyList()

    private val colorTheme = LauncherPreferences.theme().colorTheme()
    private val grayscale = colorTheme.monochromeIcons()

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView),
        View.OnClickListener {
        var textView: TextView = itemView.findViewById(R.id.list_apps_row_name)
        var img: ImageView = itemView.findViewById(R.id.list_apps_row_icon)

        override fun onClick(v: View) {
            val app = apps.getOrNull(bindingAdapterPosition) ?: return
            val rect = Rect()
            img.getGlobalVisibleRect(rect)
            app.getAction().invoke(activity, rect)
            activity.finish()
        }

        init {
            itemView.setOnClickListener(this)
        }
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, i: Int) {
        val app = apps[i]

        val appIcon = app.getIcon(activity)
        viewHolder.img.transformMonochrome(grayscale, colorTheme)
        viewHolder.img.setImageDrawable(appIcon?.constantState?.newDrawable() ?: appIcon)

        viewHolder.textView.text = app.getCustomLabel(activity)

        viewHolder.textView.setOnLongClickListener {
            AppContextMenu(app, activity).show(viewHolder.textView)
            true
        }
        viewHolder.img.setOnLongClickListener {
            AppContextMenu(app, activity).show(viewHolder.img)
            true
        }
    }

    override fun getItemCount(): Int {
        return apps.size
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val view: View = inflater.inflate(R.layout.list_apps_row, parent, false)
        return ViewHolder(view)
    }

    fun setApps(apps: List<AbstractDetailedAppInfo>) {
        this.apps = apps
        notifyDataSetChanged()
    }
}
