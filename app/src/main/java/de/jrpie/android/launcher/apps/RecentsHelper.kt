package de.jrpie.android.launcher.apps

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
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
import de.jrpie.android.launcher.shizuku.RecentsShizuku
import java.util.concurrent.TimeUnit

/**
 * Provides a list of recently used apps / windows.
 *
 * The actual Quickstep implementation (i.e. the recents screen known from AOSP) is part of
 * SystemUI / Launcher3 and can not be used by third party launchers.
 *
 * If the device has root access (e.g. via Magisk), the actual task list is read from
 * `dumpsys activity recents`. Every task corresponds to a window, including additional
 * windows spawned by an app, and can be brought back to the foreground using
 * [ActivityManager.moveTaskToFront], preserving its state.
 *
 * Without root, the app usage statistics are used, which provide (package, activity) pairs.
 * Starting such an activity explicitly brings the task containing it to the front
 * (if the activity is exported), otherwise the app itself is launched.
 */
object RecentsHelper {

    /* time window in which app usage is considered "recent" (usage statistics mode) */
    private const val RECENTS_WINDOW_MS = 24L * 60 * 60 * 1000

    private const val MAX_ENTRIES = 30
    private const val MAX_ENTRIES_PER_APP = 2
    private const val DUMPSYS_TIMEOUT_MS = 4000L
    private const val DUMPSYS_MAX_LENGTH = 2_000_000

    /* data class, so that the adapter can skip notifications for unchanged entries */
    data class RecentEntry(
        val appInfo: AbstractDetailedAppInfo,
        val packageName: String,
        /* the activity / window, null if unknown */
        val className: String?,
        /* the android task id (root mode), null otherwise */
        val taskId: Int?,
        val userId: Int?
    )

    class RecentsResult(
        val entries: List<RecentEntry>,
        /* true if the list was built from the actual task list (root mode) */
        val usedRootTasks: Boolean,
        val usageAccessGranted: Boolean
    )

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
        /* try Shizuku / Sui first: no superuser prompt, then fall back to su */
        if (RecentsShizuku.runCommand(
                arrayOf(
                    "appops", "set", BuildConfig.APPLICATION_ID,
                    "GET_USAGE_STATS", "allow"
                )
            ) != null
            && isUsageAccessGranted(context)
        ) {
            return true
        }
        try {
            val process = Runtime.getRuntime().exec(
                arrayOf(
                    "su", "-c",
                    "appops set ${BuildConfig.APPLICATION_ID} GET_USAGE_STATS allow"
                )
            )
            /* do not block forever, e.g. while a superuser confirmation prompt is shown */
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroy()
            }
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
     * Build the list of recent entries, cf. the class documentation.
     * Must be called on a background thread.
     */
    fun getRecents(context: Context): RecentsResult {
        val usageAccessGranted = isUsageAccessGranted(context)
        val apps = (context.applicationContext as? Application)?.apps?.value ?: emptyList()

        val rootEntries = getRecentTasksRoot(context, apps)
        if (!rootEntries.isNullOrEmpty()) {
            return RecentsResult(rootEntries, true, usageAccessGranted)
        }

        val usageEntries =
            if (usageAccessGranted) getRecentActivitiesFromUsageStats(context, apps)
            else emptyList()
        return RecentsResult(usageEntries, false, usageAccessGranted)
    }

    /**
     * Launch / resume the window represented by [entry].
     *
     * @return whether something was launched.
     */
    fun launchRecentsEntry(context: Context, entry: RecentEntry): Boolean {
        /* root: bring the actual task (i.e. the window) back to the front */
        entry.taskId?.let { taskId ->
            try {
                val activityManager =
                    context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                activityManager.moveTaskToFront(taskId, 0)
                return true
            } catch (e: Exception) {
                Log.w(LOG_TAG, "unable to move task $taskId to front", e)
            }
        }

        /* start the exact activity that was used last, this brings the task containing it
           (and thus the window) to the front without recreating it */
        entry.className?.let { className ->
            try {
                val info = context.packageManager.getActivityInfo(
                    ComponentName(entry.packageName, className), 0
                )
                if (info.exported) {
                    context.startActivity(
                        Intent()
                            .setClassName(entry.packageName, className)
                            .addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK
                                        or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                            )
                    )
                    return true
                }
            } catch (e: Exception) {
                Log.w(LOG_TAG, "unable to start $className directly", e)
            }
        }

        /* fall back to launching the app itself */
        return try {
            entry.appInfo.getAction().invoke(context, null)
            true
        } catch (e: Exception) {
            Log.w(LOG_TAG, "unable to launch ${entry.packageName}", e)
            false
        }
    }

    /* ------------------------------------------------------------------
     * root mode: read the actual task list using dumpsys
     * ------------------------------------------------------------------ */

    private class ParsedTask(val taskId: Int) {
        /* index of the task within the "Recent #<index>" listing of dumpsys */
        var orderIndex: Int? = null
        var userId: Int? = null
        var pkg: String? = null
        var cls: String? = null
    }

    private val taskHeaderRegex = Regex("""(Task|TaskRecord|TaskEntry)\{[^{}]*?(?:#|id=|Id: )(\d+)""")
    private val recentIndexRegex = Regex("""Recent\s+#(\d+):""")
    private val componentRegex =
        Regex("""(?:realActivity|topActivity|baseActivity)=ComponentInfo\{([^/\s{}]+)/([^{}\s]+)\}""")
    private val cmpRegex = Regex("""cmp=ComponentInfo\{([^/\s{}]+)/([^{}\s]+)\}""")
    private val userIdRegex = Regex("""\bU(?:serId)?=(\d+)""")

    /**
     * Run `dumpsys <args>` through Shizuku / Sui.
     *
     * @return the output, or null if Shizuku / Sui is unavailable or denied.
     */
    private fun runShizukuDumpsys(args: String): String? {
        return RecentsShizuku.runCommand(arrayOf("dumpsys", *args.split(" ").toTypedArray()))
            ?.takeIf { it.isNotEmpty() }
    }

    /**
     * Run `su -c dumpsys <args>` and return its output.
     *
     * The output is read on a daemon thread, so that a pending superuser confirmation
     * prompt (or a hung su) can not block forever.
     *
     * @return the output, or null if root is unavailable / denied / timed out.
     */
    private fun runSuDumpsys(args: String): String? {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", args))
            val output = StringBuilder()
            val reader = Thread {
                try {
                    process.inputStream.bufferedReader().use { r ->
                        r.forEachLine { line ->
                            if (output.length < DUMPSYS_MAX_LENGTH) {
                                output.appendLine(line)
                            }
                        }
                    }
                } catch (_: Exception) {
                    /* the process was destroyed */
                }
            }
            reader.isDaemon = true
            reader.start()
            if (!process.waitFor(DUMPSYS_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                process.destroy()
            }
            reader.join(500)

            val text = output.toString().trim()
            if (text.isEmpty()) null else text
        } catch (e: Exception) {
            Log.w(LOG_TAG, "unable to run dumpsys using root", e)
            null
        }
    }

    private fun extractComponent(line: String): Pair<String, String>? {
        componentRegex.find(line)?.let {
            return Pair(it.groupValues[1], it.groupValues[2])
        }
        if (line.contains("realActivity") || line.contains("baseIntent")) {
            cmpRegex.find(line)?.let {
                return Pair(it.groupValues[1], it.groupValues[2])
            }
        }
        return null
    }

    /**
     * Parse the output of `dumpsys activity recents` / `dumpsys activity activities`.
     *
     * The dump format differs between Android versions, therefore this parser is
     * intentionally defensive: it scans for task headers (`Task{... #<id> ...}`,
     * `TaskRecord{...}`, `TaskEntry{...}`) and the component / user info in the
     * following lines. Tasks are returned in the order in which they appear in the
     * dump (most recent first, if possible).
     */
    private fun parseRecentTasks(dump: String): List<ParsedTask> {
        val tasks = LinkedHashMap<Int, ParsedTask>()
        var current: ParsedTask? = null

        for (line in dump.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.contains("Task{") &&
                !trimmed.contains("TaskRecord{") &&
                !trimmed.contains("TaskEntry{")
            ) {
                /* continue the current task block */
                val task = current ?: continue
                userIdRegex.find(trimmed)?.let {
                    if (task.userId == null) task.userId = it.groupValues[1].toIntOrNull()
                }
                extractComponent(trimmed)?.let { (pkg, cls) ->
                    if (task.pkg == null) {
                        task.pkg = pkg
                        task.cls = cls
                    }
                }
                continue
            }

            val header = taskHeaderRegex.find(trimmed)
            if (header == null) {
                /* a new task block starts here, but its id could not be parsed */
                current = null
                continue
            }

            val taskId = header.groupValues[2].toInt()
            val task = tasks.getOrPut(taskId) { ParsedTask(taskId) }
            recentIndexRegex.find(trimmed)?.let {
                if (task.orderIndex == null) task.orderIndex = it.groupValues[1].toIntOrNull()
            }
            userIdRegex.find(trimmed)?.let {
                if (task.userId == null) task.userId = it.groupValues[1].toIntOrNull()
            }
            extractComponent(trimmed)?.let { (pkg, cls) ->
                if (task.pkg == null) {
                    task.pkg = pkg
                    task.cls = cls
                }
            }
            current = task
        }

        val list = tasks.values.toList()
        return if (list.any { it.orderIndex != null }) {
            list.sortedBy { it.orderIndex ?: Int.MAX_VALUE }
        } else {
            list
        }
    }

    private fun getRecentTasksRoot(
        context: Context,
        apps: List<AbstractDetailedAppInfo>
    ): List<RecentEntry>? {
        /* prefer Shizuku / Sui (no superuser prompt per use), fall back to su */
        val dump = runShizukuDumpsys("activity recents")
            ?: runShizukuDumpsys("activity activities")
            ?: runSuDumpsys("activity recents")
            ?: runSuDumpsys("activity activities")
            ?: return null
        val parsedTasks = parseRecentTasks(dump)
        if (parsedTasks.isEmpty()) {
            return null
        }

        val currentUser = Process.myUserHandle().hashCode()
        val entries = ArrayList<RecentEntry>()
        for (task in parsedTasks) {
            val pkg = task.pkg ?: continue
            if (pkg == BuildConfig.APPLICATION_ID) {
                /* do not show the launcher itself */
                continue
            }
            val app = findApp(apps, pkg, task.userId ?: currentUser) ?: continue
            entries.add(RecentEntry(app, pkg, task.cls, task.taskId, task.userId))
            if (entries.size >= MAX_ENTRIES) {
                break
            }
        }
        return entries
    }

    /* ------------------------------------------------------------------
     * fallback: usage statistics (package + activity)
     * ------------------------------------------------------------------ */

    private fun getRecentActivitiesFromUsageStats(
        context: Context,
        apps: List<AbstractDetailedAppInfo>
    ): List<RecentEntry> {
        val usageStatsManager =
            context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = usageStatsManager.queryEvents(now - RECENTS_WINDOW_MS, now)

        /* map (packageName, activityClassName) -> time of last foreground event */
        val lastUsed = LinkedHashMap<Pair<String, String?>, Long>()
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
                lastUsed[Pair(event.packageName, event.className?.takeIf { it.isNotBlank() })] =
                    event.timeStamp
            }
        }

        val currentUser = Process.myUserHandle().hashCode()
        val perAppCount = HashMap<String, Int>()

        return lastUsed.entries
            .sortedByDescending { it.value }
            .mapNotNull { (key, _) ->
                val (packageName, className) = key
                if (packageName == BuildConfig.APPLICATION_ID) {
                    return@mapNotNull null
                }
                if ((perAppCount[packageName] ?: 0) >= MAX_ENTRIES_PER_APP) {
                    return@mapNotNull null
                }
                val app = findApp(apps, packageName, currentUser) ?: return@mapNotNull null
                perAppCount[packageName] = (perAppCount[packageName] ?: 0) + 1
                RecentEntry(app, packageName, className, null, currentUser)
            }
            .let { recentEntries ->
                /* remove hidden apps */
                val hidden = LauncherPreferences.apps().hidden() ?: setOf()
                recentEntries.filter { !hidden.contains(it.appInfo.getRawInfo()) }
                    .take(MAX_ENTRIES)
            }
    }

    /* ------------------------------------------------------------------ */

    private fun findApp(
        apps: List<AbstractDetailedAppInfo>,
        packageName: String,
        userId: Int
    ): AbstractDetailedAppInfo? {
        val matches = apps.mapNotNull { app ->
            (app.getRawInfo() as? AppInfo)?.let { Pair(app, it) }
        }.filter { it.second.packageName == packageName }
        return matches.firstOrNull { it.second.user == userId }?.first
            ?: matches.firstOrNull { it.second.user == AbstractAppInfo.INVALID_USER }?.first
            ?: matches.firstOrNull()?.first
    }
}
