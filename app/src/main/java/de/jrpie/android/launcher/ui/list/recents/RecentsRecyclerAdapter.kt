package de.jrpie.android.launcher.ui.list.recents

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import de.jrpie.android.launcher.R
import de.jrpie.android.launcher.apps.AppInfo
import de.jrpie.android.launcher.apps.RecentsHelper
import de.jrpie.android.launcher.preferences.LauncherPreferences
import de.jrpie.android.launcher.ui.list.apps.AppContextMenu
import de.jrpie.android.launcher.ui.transformMonochrome

/**
 * A [RecyclerView] adapter showing the list of recent windows / apps,
 * cf. [de.jrpie.android.launcher.ui.list.apps.AppsRecyclerAdapter].
 */
class RecentsRecyclerAdapter(val activity: AppCompatActivity) :
    RecyclerView.Adapter<RecentsRecyclerAdapter.ViewHolder>() {

    private var entries: List<RecentsHelper.RecentEntry> = emptyList()

    /* true while a click is being processed, prevents launching twice */
    private var launching = false

    private val colorTheme = LauncherPreferences.theme().colorTheme()
    private val grayscale = colorTheme.monochromeIcons()

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView),
        View.OnClickListener {
        var textView: TextView = itemView.findViewById(R.id.list_apps_row_name)
        var secondaryView: TextView = itemView.findViewById(R.id.list_recents_row_secondary)
        var img: ImageView = itemView.findViewById(R.id.list_apps_row_icon)

        /* the entry is stored at bind time, resolving it by position at click time
           is unreliable while the list is being updated */
        var entry: RecentsHelper.RecentEntry? = null

        override fun onClick(v: View) {
            val currentEntry = entry ?: return
            if (launching) {
                return
            }
            launching = true
            if (RecentsHelper.launchRecentsEntry(activity, currentEntry)) {
                activity.finish()
            } else {
                launching = false
            }
        }

        init {
            itemView.setOnClickListener(this)
        }
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, i: Int) {
        val entry = entries[i]
        viewHolder.entry = entry
        val app = entry.appInfo

        val appIcon = app.getIcon(activity)
        viewHolder.img.transformMonochrome(grayscale, colorTheme)
        viewHolder.img.setImageDrawable(appIcon?.constantState?.newDrawable() ?: appIcon)

        viewHolder.textView.text = app.getCustomLabel(activity)

        val secondary = secondaryLabel(i)
        viewHolder.secondaryView.text = secondary
        viewHolder.secondaryView.visibility =
            if (secondary == null) View.GONE else View.VISIBLE

        viewHolder.textView.setOnLongClickListener {
            AppContextMenu(app, activity).show(viewHolder.textView)
            true
        }
        viewHolder.img.setOnLongClickListener {
            AppContextMenu(app, activity).show(viewHolder.img)
            true
        }
    }

    /**
     * A short label identifying the window, e.g. the name of the activity.
     * Hidden for the main activity of an app.
     */
    private fun secondaryLabel(position: Int): String? {
        val entry = entries[position]
        val className = entry.className ?: return null
        val mainActivity = (entry.appInfo.getRawInfo() as? AppInfo)?.activityName
        if (className == mainActivity) {
            return null
        }
        val base = className.substringAfterLast('.')
        /* distinguish multiple windows of the same app (e.g. freeform windows) */
        val duplicates =
            entries.count { it.packageName == entry.packageName && it.className == className }
        return if (duplicates > 1 && entry.taskId != null) {
            "$base · task ${entry.taskId}"
        } else {
            base
        }
    }

    override fun getItemCount(): Int {
        return entries.size
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val view: View = inflater.inflate(R.layout.list_recents_row, parent, false)
        return ViewHolder(view)
    }

    fun setEntries(entries: List<RecentsHelper.RecentEntry>) {
        if (this.entries == entries) {
            /* nothing changed, do not interrupt ongoing interactions */
            return
        }
        this.entries = entries
        notifyDataSetChanged()
    }
}
