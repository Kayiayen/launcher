package de.jrpie.android.launcher.ui.list

import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import de.jrpie.android.launcher.Application
import de.jrpie.android.launcher.R
import de.jrpie.android.launcher.apps.RecentsHelper
import de.jrpie.android.launcher.databinding.ActivityRecentsBinding
import de.jrpie.android.launcher.shizuku.RecentsShizuku
import de.jrpie.android.launcher.ui.UIObjectActivity
import de.jrpie.android.launcher.ui.list.recents.RecentsRecyclerAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/**
 * The [RecentsActivity] shows a list of recent windows / apps, similar to the recents screen
 * ("Quickstep") of AOSP, which can not be used by third party launchers.
 *
 * With root access the actual task list is used and tapping an entry brings back the exact
 * window (cf. [RecentsHelper]), otherwise the app usage statistics are used.
 */
class RecentsActivity : UIObjectActivity() {

    private lateinit var binding: ActivityRecentsBinding
    private lateinit var recyclerAdapter: RecentsRecyclerAdapter

    private var recents: RecentsHelper.RecentsResult? = null

    /* what the currently visible grant button does */
    private enum class GrantMode { SHIZUKU, USAGE_ACCESS }
    private var grantMode: GrantMode = GrantMode.USAGE_ACCESS

    /* the permission is granted once via Shizuku / Sui, refresh when that happens */
    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == RecentsShizuku.REQUEST_CODE &&
                grantResult == PackageManager.PERMISSION_GRANTED
            ) {
                refresh()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityRecentsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.recentsClose.setOnClickListener { finish() }

        recyclerAdapter = RecentsRecyclerAdapter(this)
        binding.recentsRview.layoutManager = LinearLayoutManager(this)
        binding.recentsRview.adapter = recyclerAdapter

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)

        /* icons and labels may still be loading when the recents are queried */
        (applicationContext as Application).apps.observe(this) {
            if (recents != null) {
                render()
            }
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = RecentsHelper.getRecents(this@RecentsActivity)
            withContext(Dispatchers.Main) {
                recents = result
                render()
            }
        }
    }

    private fun render() {
        val result = recents ?: return

        if (result.entries.isNotEmpty()) {
            binding.recentsRview.visibility = View.VISIBLE
            binding.recentsMessage.visibility = View.GONE
            binding.recentsGrant.visibility = View.GONE
            recyclerAdapter.setEntries(result.entries)
            return
        }

        binding.recentsRview.visibility = View.GONE
        binding.recentsMessage.visibility = View.VISIBLE
        if (!result.usageAccessGranted && !result.usedRootTasks) {
            /* without a privileged task list and without usage access,
               no recents can be determined at all */
            binding.recentsGrant.visibility = View.VISIBLE
            if (RecentsShizuku.isShizukuAvailable() && !RecentsShizuku.isPermissionGranted()) {
                grantMode = GrantMode.SHIZUKU
                binding.recentsMessage.setText(R.string.recents_shizuku_required)
                binding.recentsGrant.setText(R.string.recents_grant_shizuku)
            } else {
                grantMode = GrantMode.USAGE_ACCESS
                binding.recentsMessage.setText(R.string.recents_usage_access_required)
                binding.recentsGrant.setText(R.string.recents_grant_usage_access)
            }
        } else {
            binding.recentsGrant.visibility = View.GONE
            binding.recentsMessage.setText(R.string.recents_empty)
        }
    }

    override fun setOnClicks() {
        binding.recentsGrant.setOnClickListener {
            when (grantMode) {
                GrantMode.SHIZUKU -> RecentsShizuku.requestPermission()
                GrantMode.USAGE_ACCESS -> grantUsageAccess()
            }
        }
    }

    private fun grantUsageAccess() {
        /* run on a background thread, granting may involve a su call
           which can block while a superuser prompt is shown */
        binding.recentsGrant.isEnabled = false
        lifecycleScope.launch(Dispatchers.IO) {
            val granted = RecentsHelper.grantUsageAccess(this@RecentsActivity)
            withContext(Dispatchers.Main) {
                binding.recentsGrant.isEnabled = true
                if (granted) {
                    refresh()
                }
            }
        }
    }

    override fun adjustLayout() {
        binding.recentsHeading.setText(R.string.recents_title)
    }
}
