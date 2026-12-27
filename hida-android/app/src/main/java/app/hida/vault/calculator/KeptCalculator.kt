package app.hida.vault.calculator

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * Carries the sum on screen over to the new activity when Android recreates it, as it does when
 * the wallpaper's colours change. In memory only, never in a saved state: a sum can be a
 * half-typed PIN. It is dropped as soon as the calculator leaves the screen for any other reason,
 * and never carried over once it has been tried as a PIN, unless it is known to be wrong.
 */
internal class KeptCalculator : ViewModel() {
    private var controller: CalcController? = null

    fun controller(): CalcController = controller ?: CalcController(viewModelScope).also { controller = it }

    /**
     * Stops carrying [leaving] over, unless a newer calculator has taken its place. One that is
     * still on screen goes on working.
     */
    fun forget(leaving: CalcController) {
        if (controller === leaving) controller = null
    }
}

/**
 * The calculator's state for this visit. [KeptCalculator.forget] it once its entry has been
 * tried and may be a PIN. [unlocking] says whether an entry is being checked: a recreate cuts that check
 * short before anyone knows the answer, so the entry must not come back.
 */
@Composable
internal fun rememberKeptCalculator(unlocking: () -> Boolean): Pair<KeptCalculator, CalcController> {
    val kept = viewModel { KeptCalculator() }
    val controller = remember(kept) { kept.controller() }
    val activity = LocalActivity.current
    DisposableEffect(kept, controller) {
        onDispose {
            if (activity?.isChangingConfigurations != true || unlocking()) {
                kept.forget(controller)
                controller.stop()
            }
        }
    }
    return kept to controller
}
