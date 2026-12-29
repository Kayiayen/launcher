package de.jrpie.android.launcher.ui.list

import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import de.jrpie.android.launcher.Application
import de.jrpie.android.launcher.R
import de.jrpie.android.launcher.apps.RecentsHelper
import de.jrpie.android.launcher.databinding.ActivityRecentsBinding
import de.jrpie.android.launcher.ui.UIObjectActivity
import de.jrpie.android.launcher.ui.list.recents.RecentsRecyclerAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityRecentsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.recentsClose.setOnClickListener { finish() }

        recyclerAdapter = RecentsRecyclerAdapter(this)
        binding.recentsRview.layoutManager = LinearLayoutManager(this)
        binding.recentsRview.adapter = recyclerAdapter

        /* icons and labels may still be loading when the recents are queried */
        (applicationContext as Application).apps.observe(this) {
            if (recents != null) {
                render()
            }
        }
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
            /* without root and without usage access, no recents can be determined at all */
            binding.recentsGrant.visibility = View.VISIBLE
            binding.recentsMessage.setText(R.string.recents_usage_access_required)
        } else {
            binding.recentsGrant.visibility = View.GONE
            binding.recentsMessage.setText(R.string.recents_empty)
        }
    }

    override fun setOnClicks() {
        binding.recentsGrant.setOnClickListener {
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
    }

    override fun adjustLayout() {
        binding.recentsHeading.setText(R.string.recents_title)
    }
}
