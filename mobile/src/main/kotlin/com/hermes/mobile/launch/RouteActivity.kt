package com.hermes.mobile.launch

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.hermes.mobile.HermesMobileApp
import com.hermes.mobile.MainActivity

/**
 * Non-exported entry for the widget, the Quick Settings tile, and shortcuts. It validates the route,
 * hands the request to the app process, and opens [MainActivity] with a plain intent.
 */
class RouteActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = LaunchRoutes.parse(intent) ?: LaunchRequest.OpenApp.takeIf { intent?.action == LaunchRoutes.ACTION }
        if (request != null && savedInstanceState == null) {
            val requests = (application as HermesMobileApp).container.launchRequests
            val launchId = requests.post(request)
            try {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .putExtra(LaunchRoutes.EXTRA_LAUNCH_ID, launchId)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            } catch (_: RuntimeException) {
                // Do not leave a prompt queued for a later, unrelated launch.
                requests.clear()
            }
        }
        finish()
    }
}
