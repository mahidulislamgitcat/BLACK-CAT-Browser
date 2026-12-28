package app.blackcat.browser

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoView

@RunWith(AndroidJUnit4::class)
class MainActivityStartupTest {

    @Test
    fun freshInstallCompletesOnboardingAndStartsBrowserWithAnAttachedGeckoView() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertBrowserIsUsable(scenario)
        }
    }

    @Test
    fun browserCanRecreateItsActivityAndReattachGeckoView() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertBrowserIsUsable(scenario)
            scenario.recreate()
            assertBrowserIsUsable(scenario)
        }
    }

    private fun assertBrowserIsUsable(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { activity ->
            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            assertNotNull("Activity content must be created", content)
            assertFalse("MainActivity must remain alive", activity.isFinishing)

            // A clean install intentionally opens the three-step onboarding flow before
            // creating a browser tab. Complete that real first-run flow before asserting
            // that the GeckoView engine is attached to the browser hierarchy.
            if (!containsGeckoView(content)) {
                val skip = findTextView(content, "Skip")
                assertNotNull("Fresh install should show onboarding with a Skip action", skip)
                skip!!.performClick()
            }

            assertTrue(
                "A GeckoView must be attached after onboarding completes",
                containsGeckoView(content)
            )
        }
    }

    private fun findTextView(view: View, text: String): TextView? {
        if (view is TextView && view.text.toString() == text) return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) {
            findTextView(view.getChildAt(index), text)?.let { return it }
        }
        return null
    }

    private fun containsGeckoView(view: View): Boolean {
        if (view is GeckoView) return true
        if (view !is ViewGroup) return false
        for (index in 0 until view.childCount) {
            if (containsGeckoView(view.getChildAt(index))) return true
        }
        return false
    }
}
