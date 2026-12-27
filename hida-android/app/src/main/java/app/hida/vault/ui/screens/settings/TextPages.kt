package app.hida.vault.ui.screens.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.hida.vault.ui.components.SegmentCard

/*
 * Hida's own help and privacy texts. They are here, in the vault, because the calculator's menu opens the
 * same pages as Google Calculator's.
 */

internal val CalculatorHelp = listOf(
    "Basic sums" to "Type a sum and the answer appears as you go. Press = to keep it. Press AC to start again, or ⌫ to remove the last thing you typed.",
    "Brackets" to "The ( ) key opens a bracket, or closes one when a bracket is open and the last thing typed is a number.",
    "Percent" to "50 + 10% adds 10% of 50. On its own, 10% is 0.1.",
    "Scientific functions" to "Tap fx above the keys for √, π, powers, factorials, sin, cos, tan, ln and log. Inv shows the inverse functions. Rad and Deg switch the angle unit.",
    "Units and currency" to "Tap the arrows above the keys and choose a category. Tap a unit to change it, or ⇅ to swap the two. Tap the category above the keys to choose another.",
    "History" to "Pull the display down, or tap the history button, to see earlier calculations. Tap one to use it again.",
    "Memory" to "Touch and hold an answer to store it (MS), add to memory (M+) or subtract from it (M−), or to copy it. Touch and hold the formula to recall memory (MR) or paste.",
    "Long answers" to "Swipe an answer sideways to see more digits.",
)

internal val PrivacyText = listOf(
    "Your files" to "Files in the vault are encrypted on this phone and stay there. Hida never uploads them and has no accounts.",
    "Your calculations" to "Calculations, amounts, history and memory stay on this phone. History and memory last until you clear them or the app is closed.",
    "Currency rates" to "Hida uses the internet for one thing: when you open Currency it downloads a public list of exchange rates, the same list for everyone. The request says nothing about you or what you type. Like any website, the server that has the list can see your internet address. You can turn this off under Internet.",
    "The calculator’s menu" to "Privacy Policy and Help there open Google’s pages in your browser, as in Google’s own calculator. They are Google’s texts, not Hida’s.",
    "No data collection" to "Hida collects no personal information and contains no ads or analytics.",
)

/** A page of short texts, one card to a topic. */
@Composable
internal fun TextPage(title: String, sections: List<Pair<String, String>>, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    SettingsPage(title, onBack = onBack) {
        for ((topic, body) in sections) {
            SegmentCard {
                Text(
                    topic, style = MaterialTheme.typography.titleMediumEmphasized, color = scheme.onSurface,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp).semantics { heading() },
                )
                Text(
                    body, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 16.dp),
                )
            }
        }
    }
}
