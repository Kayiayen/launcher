package de.jrpie.android.launcher.apps

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import de.jrpie.android.launcher.Application
import de.jrpie.android.launcher.BuildConfig
import de.jrpie.android.launcher.LOG_TAG
import de.jrpie.android.launcher.R
import de.jrpie.android.launcher.preferences.LauncherPreferences

/**
 * Provides a list of recently used apps.
 *
 * The actual Quickstep implementation (i.e. the recents screen known from AOSP) is part of
 * SystemUI / Launcher3 and can not be used by third party launchers.
 * Instead, the app usage statistics are used to approximate the list of recent tasks.
 */
object RecentsHelper {

    /* time window in which app usage is considered "recent" */
    private const val RECENTS_WINDOW_MS = 24L * 60 * 60 * 1000

    fun isUsageAccessGranted(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.checkOpNoThrow(
            "android:get_usage_stats",
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Try to grant usage access using root privileges (e.g. via Magisk).
     * If that fails, open the usage access settings page.
     *
     * @return whether usage access is (now) granted.
     */
    fun grantUsageAccess(context: Context): Boolean {
        if (isUsageAccessGranted(context)) {
            return true
        }
        try {
            val process = Runtime.getRuntime().exec(
                arrayOf(
                    "su", "-c",
                    "appops set ${BuildConfig.APPLICATION_ID} GET_USAGE_STATS allow"
                )
            )
            process.waitFor()
            process.destroy()
        } catch (e: Exception) {
            Log.w(LOG_TAG, "unable to grant usage access using root", e)
        }
        if (isUsageAccessGranted(context)) {
            return true
        }
        try {
            context.startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            Toast.makeText(context, R.string.toast_usage_access_failed, Toast.LENGTH_LONG).show()
        }
        return false
    }

    /**
     * Returns the apps that have been used within the last [RECENTS_WINDOW_MS],
     * ordered by the time of their last use (most recent first).
     *
     * Hidden apps and the launcher itself are not included.
     */
    fun getRecentApps(context: Context): List<AbstractDetailedAppInfo> {
        if (!isUsageAccessGranted(context)) {
            return emptyList()
        }

        val usageStatsManager =
            context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = usageStatsManager.queryEvents(now - RECENTS_WINDOW_MS, now)

        /* map packageName -> time of last foreground event, ordered by event time */
        val lastUsed = LinkedHashMap<String, Long>()
        val event = UsageEvents.Event()
        /* UsageEvents.Event.ACTIVITY_RESUMED replaced MOVE_TO_FOREGROUND in API 29,
           both have the same value. */
        val foregroundEventType: Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                @Suppress("DEPRECATION")
                UsageEvents.Event.MOVE_TO_FOREGROUND
            }
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == foregroundEventType) {
                lastUsed[event.packageName] = event.timeStamp
            }
        }

        val apps = (context.applicationContext as? Application)?.apps?.value ?: return emptyList()
        val currentUser = Process.myUserHandle().hashCode()

        /* only apps (and not shortcuts) can appear in the recents list */
        val installedApps = apps.mapNotNull { app ->
            (app.getRawInfo() as? AppInfo)?.let { Pair(app, it) }
        }

        return lastUsed.entries
            .sortedByDescending { it.value }
            .mapNotNull { (recentPackage, _) ->
                /* the usage events can only be queried for the current user,
                   but the same package may be installed in multiple profiles */
                installedApps.firstOrNull { (_, info) ->
                    info.packageName == recentPackage &&
                            (info.user == currentUser
                                    || info.user == AbstractAppInfo.INVALID_USER)
                }?.first ?: installedApps.firstOrNull { (_, info) ->
                    info.packageName == recentPackage
                }?.first
            }
            .filter { (it.getRawInfo() as? AppInfo)?.packageName != BuildConfig.APPLICATION_ID }
            .let { recentApps ->
                /* remove hidden apps */
                val hidden = LauncherPreferences.apps().hidden() ?: setOf()
                recentApps.filter { !hidden.contains(it.getRawInfo()) }
            }
    }
}
