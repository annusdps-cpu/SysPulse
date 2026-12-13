package com.syspulse.monitor

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end smoke tests for the WebView shell.
 *
 * The launcher is [com.syspulse.monitor.web.SysmainWebActivity]; the SYSMAIN v2 UI
 * is served from the APK assets and its DOM is visible to UiAutomator.
 *
 * Run with `gradle connectedDebugAndroidTest` (see .github/workflows/ui-tests.yml).
 */
@RunWith(AndroidJUnit4::class)
class UiSmokeTest {

    private lateinit var device: UiDevice
    private val timeout = 30_000L

    private val packageName: String
        get() = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    @Before
    fun launchApp() {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.pressHome()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: throw AssertionError("No launch intent for ${context.packageName}")
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)

        // First run renders the welcome screen; continue into the dashboard.
        if (device.wait(Until.hasObject(By.text("Let's Go")), timeout)) {
            device.findObject(By.text("Let's Go")).click()
        }

        assertTrue(
            "SYSMAIN web UI did not render",
            device.wait(Until.hasObject(By.text("SYSMAIN")), timeout)
        )
    }

    @Test
    fun web_ui_renders_without_crash() {
        assertFalse(
            "The app reported a crash",
            device.hasObject(By.textContains("has stopped"))
        )
        assertFalse(
            "The native load-error screen is showing",
            device.hasObject(By.text("SYSMAIN couldn't load"))
        )
    }

    @Test
    fun all_tabs_render_without_crash() {
        val tabs = listOf("Summary", "Processes", "Storage", "Battery", "Network", "Device Info")
        for (tab in tabs) {
            val item = findTab(tab) ?: throw AssertionError("Tab '$tab' not found")
            item.click()
            device.waitForIdle()

            assertTrue(
                "Shell disappeared after opening '$tab'",
                device.wait(Until.hasObject(By.text("SYSMAIN")), timeout)
            )
            assertFalse(
                "App crashed on tab '$tab'",
                device.hasObject(By.textContains("has stopped"))
            )
            assertFalse(
                "Tab '$tab' hit the native load-error screen",
                device.hasObject(By.text("SYSMAIN couldn't load"))
            )
        }
    }

    /**
     * The 6-tab strip scrolls horizontally; "Device Info" starts off-screen on a
     * phone-width viewport, so swipe the strip when a label is not in the tree.
     */
    private fun findTab(label: String): UiObject2? {
        device.wait(Until.findObject(By.text(label)), 3_000)?.let { return it }
        val y = (device.displayHeight * 0.12f).toInt()
        repeat(2) {
            device.swipe(
                (device.displayWidth * 0.85f).toInt(), y,
                (device.displayWidth * 0.15f).toInt(), y,
                15
            )
            device.waitForIdle()
            device.wait(Until.findObject(By.text(label)), 3_000)?.let { return it }
        }
        return null
    }

    @Test
    fun settings_screen_opens_and_returns() {
        val settings = device.wait(Until.findObject(By.desc("Open Settings")), timeout)
            ?: throw AssertionError("Settings button not found")
        settings.click()

        assertTrue(
            "Settings screen did not render",
            device.wait(Until.hasObject(By.text("Settings & Permissions Hub")), timeout)
        )
        device.pressBack()
        assertTrue(
            "Did not return to main shell",
            device.wait(Until.hasObject(By.text("SYSMAIN")), timeout) &&
                device.currentPackageName == packageName
        )
    }

    @Test
    fun hardware_back_returns_to_summary_instead_of_closing() {
        val processes = device.wait(Until.findObject(By.text("Processes")), timeout)
            ?: throw AssertionError("Processes tab not found")
        processes.click()
        device.waitForIdle()

        device.pressBack()
        device.waitForIdle()
        // The launcher icon is now labelled SYSMAIN, so text alone would pass even
        // if the activity closed. Assert the app is still the foreground package.
        assertTrue(
            "Hardware Back closed the app instead of returning to Summary",
            device.wait(Until.hasObject(By.text("Summary")), timeout) &&
                device.currentPackageName == packageName
        )
    }
}
