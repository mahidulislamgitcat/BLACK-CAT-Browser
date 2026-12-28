package app.blackcat.browser

import android.view.View
import android.view.ViewGroup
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
    fun freshInstallStartsBrowserWithAnAttachedGeckoView() {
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
            assertTrue(
                "A GeckoView must be attached to the browser view hierarchy",
                containsGeckoView(content)
            )
        }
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
