package app.mgeko.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records the code run by a cold start, the tabs, a series page and the reader, so that it is compiled at install
 * time. Run with `./gradlew :app:generateBaselineProfile` on a connected device or emulator.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = "app.mgeko.reader", includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        device.wait(Until.hasObject(By.text("Latest updates")), 20_000)
        device.findObject(By.scrollable(true))?.fling(Direction.DOWN)
        for (tab in listOf("Browse", "Library", "History", "Saved", "Settings", "Home")) {
            device.findObject(By.text(tab))?.click()
            device.waitForIdle()
        }
        device.wait(Until.hasObject(By.textStartsWith("Chapter ")), 20_000)
        device.findObject(By.textStartsWith("Chapter "))?.click()
        if (device.wait(Until.hasObject(By.textContains("reading")), 20_000)) {
            device.findObject(By.textContains("reading")).click()
            Thread.sleep(8_000)
            repeat(6) {
                device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 4, 20)
                Thread.sleep(700)
            }
        }
    }
}
