package de.jrpie.android.launcher.shizuku

import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import de.jrpie.android.launcher.LOG_TAG
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku

/**
 * Shell command execution through Shizuku / Sui.
 *
 * Shizuku (started via adb) runs commands with shell privileges,
 * Sui (a Magisk module) runs them with root privileges.
 * In both cases the permission is granted once and never asked again,
 * unlike `su` which may show a prompt on every use.
 *
 * Everything is a no-op returning null if Shizuku / Sui is not available.
 */
object RecentsShizuku {

    const val REQUEST_CODE = 10001

    private const val COMMAND_TIMEOUT_MS = 4000L
    private const val MAX_OUTPUT_LENGTH = 2_000_000

    /* Shizuku requires API 23+, Sui requires API 26+ */
    fun isShizukuAvailable(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return false
        }
        return try {
            Shizuku.pingBinder()
        } catch (_: Exception) {
            false
        }
    }

    fun isPermissionGranted(): Boolean {
        if (!isShizukuAvailable()) {
            return false
        }
        return try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    fun requestPermission() {
        try {
            Shizuku.requestPermission(REQUEST_CODE)
        } catch (e: Exception) {
            Log.w(LOG_TAG, "unable to request shizuku permission", e)
        }
    }

    /**
     * Run a command through Shizuku / Sui and return its stdout
     * ("" if the command produced no output, null if unavailable or failed).
     *
     * The output is read on a daemon thread, so that a hung command
     * can not block forever.
     */
    fun runCommand(command: Array<String>): String? {
        if (!isPermissionGranted()) {
            return null
        }
        return try {
            val binder = Shizuku.getBinder() ?: return null
            val service = IShizukuService.Stub.asInterface(binder)
            val process = service.newProcess(command, null, null)

            val output = StringBuilder()
            val reader = Thread {
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(process.inputStream).use { fis ->
                        fis.bufferedReader().forEachLine { line ->
                            if (output.length < MAX_OUTPUT_LENGTH) {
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

            val deadline = System.currentTimeMillis() + COMMAND_TIMEOUT_MS
            while (reader.isAlive && System.currentTimeMillis() < deadline) {
                reader.join(100)
            }
            if (reader.isAlive) {
                try {
                    process.destroy()
                } catch (_: Exception) {
                    /* ignore */
                }
                reader.join(500)
                return null
            }

            output.toString().trim()
        } catch (e: Exception) {
            Log.w(LOG_TAG, "unable to run command through shizuku", e)
            null
        }
    }
}
