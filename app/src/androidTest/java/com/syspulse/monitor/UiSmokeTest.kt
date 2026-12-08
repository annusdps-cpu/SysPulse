package com.syspulse.monitor

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end smoke tests that run on a real/emulated device via
 * `gradle connectedDebugAndroidTest` (see .github/workflows/ui-tests.yml).
 */
@RunWith(AndroidJUnit4::class)
class UiSmokeTest {

    private lateinit var device: UiDevice
    private val timeout = 15_000L

    @Before
    fun launchApp() {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.pressHome()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: throw AssertionError("No launch intent for ${context.packageName}")
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)

        // First run shows onboarding; continue in native mode (no Shizuku needed).
        if (device.wait(Until.hasObject(By.text("Continue in Native Mode")), timeout)) {
            device.findObject(By.text("Continue in Native Mode")).click()
        }

        assertTrue(
            "Main shell did not render",
            device.wait(Until.hasObject(By.text("SysPulse")), timeout)
        )
    }

    @Test
    fun all_tabs_render_without_crash() {
        val tabs = listOf("Dashboard", "Processes", "Cleanup", "Battery", "Network", "Device")
        for (tab in tabs) {
            val item = device.wait(Until.findObject(By.text(tab)), timeout)
                ?: throw AssertionError("Tab '$tab' not found")
            item.click()
            device.waitForIdle()

            assertTrue(
                "App shell disappeared after opening '$tab'",
                device.wait(Until.hasObject(By.text("SysPulse")), timeout)
            )
            assertFalse(
                "App crashed on tab '$tab'",
                device.hasObject(By.textContains("has stopped"))
            )
        }
    }

    @Test
    fun settings_screen_opens_and_returns() {
        val settings = device.wait(Until.findObject(By.desc("Settings")), timeout)
            ?: throw AssertionError("Settings button not found")
        settings.click()

        assertTrue(
            "Settings screen did not render",
            device.wait(Until.hasObject(By.text("Settings & Permissions Hub")), timeout)
        )
        device.pressBack()
        assertTrue(
            "Did not return to main shell",
            device.wait(Until.hasObject(By.text("SysPulse")), timeout)
        )
    }
}
