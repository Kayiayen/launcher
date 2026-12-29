package de.jrpie.android.launcher.ui.list

import android.os.Bundle
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import de.jrpie.android.launcher.Application
import de.jrpie.android.launcher.R
import de.jrpie.android.launcher.apps.RecentsHelper
import de.jrpie.android.launcher.databinding.ActivityRecentsBinding
import de.jrpie.android.launcher.ui.UIObjectActivity
import de.jrpie.android.launcher.ui.list.recents.RecentsRecyclerAdapter

/**
 * The [RecentsActivity] shows a list of recently used apps, similar to the recents screen
 * ("Quickstep") of AOSP, which can not be used by third party launchers.
 *
 * The list is built from the app usage statistics (requires the special permission
 * "Usage access", which is requested when opening this activity).
 */
class RecentsActivity : UIObjectActivity() {

    private lateinit var binding: ActivityRecentsBinding
    private lateinit var recyclerAdapter: RecentsRecyclerAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityRecentsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.recentsClose.setOnClickListener { finish() }

        recyclerAdapter = RecentsRecyclerAdapter(this)
        binding.recentsRview.layoutManager = LinearLayoutManager(this)
        binding.recentsRview.adapter = recyclerAdapter

        (applicationContext as Application).apps.observe(this) {
            updateContent()
        }
    }

    override fun onResume() {
        super.onResume()
        updateContent()
    }

    private fun updateContent() {
        if (RecentsHelper.isUsageAccessGranted(this)) {
            binding.recentsRview.visibility = View.VISIBLE
            binding.recentsMessage.visibility = View.GONE
            binding.recentsGrant.visibility = View.GONE

            val recents = RecentsHelper.getRecentApps(this)
            recyclerAdapter.setApps(recents)
            binding.recentsMessage.setText(R.string.recents_empty)
            binding.recentsMessage.visibility =
                if (recents.isEmpty()) View.VISIBLE else View.GONE
        } else {
            binding.recentsRview.visibility = View.GONE
            binding.recentsMessage.visibility = View.VISIBLE
            binding.recentsGrant.visibility = View.VISIBLE
            binding.recentsMessage.setText(R.string.recents_usage_access_required)
        }
    }

    override fun setOnClicks() {
        binding.recentsGrant.setOnClickListener {
            if (RecentsHelper.grantUsageAccess(this)) {
                updateContent()
            }
        }
    }

    override fun adjustLayout() {
        binding.recentsHeading.setText(R.string.recents_title)
    }
}
