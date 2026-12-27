package app.hida.vault.calculator

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.hida.vault.R
import app.hida.vault.ui.theme.HidaTheme
import app.hida.vault.core.ThemeMode
import app.hida.vault.ui.theme.ThemeSettings
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The colour the system paints before the first frame against the calculator's page, with the
 * phone's own palette, so opening the app doesn't flash another tint.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WindowColourTest {
    private fun assertWindowIsThePage(dark: Boolean) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val page = calculatorColors(context, dark).surface.toArgb()
        val window = context.getColor(R.color.window_background)
        for (shift in intArrayOf(16, 8, 0)) {
            val apart = abs(((page shr shift) and 0xFF) - ((window shr shift) and 0xFF))
            assertTrue("page #%06X, window #%06X".format(page and 0xFFFFFF, window and 0xFFFFFF), apart <= 4)
        }
    }

    @Test
    fun light_window_is_the_calculators_page() = assertWindowIsThePage(dark = false)

    @Test
    @Config(qualifiers = "night")
    fun dark_window_is_the_calculators_page() = assertWindowIsThePage(dark = true)

    @Test
    @Config(sdk = [33])
    fun light_window_is_the_page_where_roles_are_worked_out() = assertWindowIsThePage(dark = false)

    @Test
    @Config(sdk = [33], qualifiers = "night")
    fun dark_window_is_the_page_where_roles_are_worked_out() = assertWindowIsThePage(dark = true)

    /** The parts Google's calculator takes from Android 14's own role colours, unchanged. */
    @Test
    fun from_android_14_the_phones_ready_made_colours_are_used() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dark = calculatorColors(context, dark = true)
        val light = calculatorColors(context, dark = false)
        fun same(role: String, id: Int, colour: Color) = assertEquals(role, context.getColor(id), colour.toArgb())
        same("page", android.R.color.system_surface_dark, dark.surface)
        same("digits", android.R.color.system_surface_container_highest_dark, dark.surfaceContainerHighest)
        same("operators", android.R.color.system_secondary_container_dark, dark.secondaryContainer)
        same("AC", android.R.color.system_primary_container_dark, dark.primaryContainer)
        same("equals", android.R.color.system_tertiary_dark, dark.tertiary)
        same("chosen mode", android.R.color.system_secondary_dark, dark.secondary)
        same("page", android.R.color.system_surface_light, light.surface)
        same("digits", android.R.color.system_surface_container_highest_light, light.surfaceContainerHighest)
        same("operators", android.R.color.system_secondary_container_light, light.secondaryContainer)
        same("AC", android.R.color.system_primary_container_light, light.primaryContainer)
        same("equals", android.R.color.system_tertiary_light, light.tertiary)
    }

    /** The vault's "Pure black", on by default, is not for the calculator: its page would not be Google's. */
    @Test
    fun pure_black_does_not_reach_the_calculator() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(context.packageManager).addActivityIfNotPresent(ComponentName(context, ComponentActivity::class.java))
        var page: Color? = null
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    HidaTheme(ThemeSettings(ThemeMode.DARK, pureBlack = true)) { CalculatorTheme { page = MaterialTheme.colorScheme.surface } }
                }
            }
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(calculatorColors(context, dark = true).surface, page)
    }
}
