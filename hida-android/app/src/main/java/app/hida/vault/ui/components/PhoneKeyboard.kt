package app.hida.vault.ui.components

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.CancellationSignal
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets as ViewInsets
import android.view.WindowInsetsAnimationControlListener
import android.view.WindowInsetsAnimationController
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** The app's window: its size and the height of the navigation bar in it, in pixels, and the phone's density. */
@Immutable
data class AppWindow(val width: Int, val height: Int, val dpi: Int, val navigationBar: Int) {
    /** What a keyboard's height depends on, as it is stored. */
    internal val shape: String get() = "${width}x$height@$dpi"

    internal fun toDp(px: Int): Dp = (px * 160f / dpi).dp
}

/**
 * How tall the phone's own keyboard is, so that Hida's can be just as tall. Android tells an app only by laying its
 * window out around the keyboard, so Hida asks for the keyboard with a field nobody sees, reads the height it would
 * have, and sends it away before a pixel of it is drawn ([keyboardHeightUnseen]). Nothing is typed there. That works
 * from Android 11; before it, and until the first answer, [suggestedKeyboardHeight] fits the screen. A keyboard that
 * the calculator's unit search has brought up is measured too, on every version.
 *
 * The heights are kept per window shape (upright, sideways, unfolded), in pixels from the window's bottom edge, the
 * navigation bar included.
 */
class PhoneKeyboard(stored: String? = null, private val store: (String) -> Unit = {}) {
    private val heights = LinkedHashMap<String, Int>()

    /** The window shapes and keyboards asked for since the app started, and how many tries each has left. */
    private val questions = HashMap<String, Int>()

    /** The window shapes whose keyboard has been measured since the app started. */
    private val seen = HashSet<String>()

    init {
        for (entry in stored.orEmpty().split(';')) {
            val height = entry.substringAfter('=', "").toIntOrNull() ?: continue
            heights[entry.substringBefore('=')] = height
        }
    }

    /** How tall Hida's keyboard is to be in [window], the navigation bar included. */
    fun height(window: AppWindow): Dp {
        val page = window.toDp(window.height)
        val known = heights[window.shape]?.let(window::toDp)
            ?: suggestedKeyboardHeight(window.toDp(window.width), page, window.toDp(window.navigationBar))
        // What is being typed needs room too.
        return known.coerceAtMost(page * 0.6f)
    }

    /**
     * Takes note of a keyboard [height] pixels tall. One that floats, or that is only a strip because a real keyboard
     * is attached, covers little or nothing of the window: that is not the size of a keyboard to type on.
     */
    fun learn(window: AppWindow, height: Int) {
        if (window.toDp(height) < 120.dp || height < window.height * 0.15f || height > window.height * 0.75f) return
        seen += window.shape
        if (heights[window.shape] == height) return
        heights.remove(window.shape)
        heights[window.shape] = height
        while (heights.size > KEPT) heights.remove(heights.keys.first())
        store(heights.entries.joinToString(";") { "${it.key}=${it.value}" })
    }

    /** Asks the phone for the height in [window]: once for each shape and keyboard while the app runs, since a height can be changed. */
    suspend fun ask(activity: Activity, window: AppWindow) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !canAsk(activity)) return
        val keyboard = Settings.Secure.getString(activity.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val question = "${window.shape} $keyboard"
        val tries = questions.getOrDefault(question, TRIES)
        if (tries == 0) return
        questions[question] = tries - 1
        seen -= window.shape
        val height = keyboardHeightUnseen(activity)
        if (height != null) learn(window, height)
        // Or it was measured another way meanwhile.
        if (height != null || window.shape in seen) questions[question] = 0
    }

    private fun canAsk(activity: Activity): Boolean {
        // Half a screen has half a keyboard; a real keyboard may keep the other one away; TalkBack would announce it.
        if (!activity.hasWindowFocus() || activity.isInMultiWindowMode || activity.isInPictureInPictureMode) return false
        if (activity.resources.configuration.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO) return false
        return activity.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true
    }

    private companion object {
        /** Window shapes kept: a foldable has four, and more come from changing the display size. */
        const val KEPT = 8

        /** Tries for a phone that gives no answer, before it is left in peace. */
        const val TRIES = 3
    }
}

/** A keyboard's height for a phone that has not told its own: near what the common keyboards take, [navigationBar] included. */
internal fun suggestedKeyboardHeight(width: Dp, height: Dp, navigationBar: Dp): Dp =
    navigationBar + if (height > width) (height * 0.36f).coerceIn(220.dp, 320.dp) else (height * 0.5f).coerceIn(150.dp, 320.dp)

val LocalPhoneKeyboard = staticCompositionLocalOf { PhoneKeyboard() }

/** The app's own window, also for what is shown in a dialog's. Null outside the app's root, in tests and previews. */
val LocalAppWindow = compositionLocalOf<AppWindow?> { null }

/** The window this is called in. The navigation bar counts while it is hidden too: a viewer that hides it changes nothing here. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun currentWindow(): AppWindow {
    val size = LocalWindowInfo.current.containerSize
    val dpi = LocalConfiguration.current.densityDpi
    return AppWindow(size.width, size.height, dpi, WindowInsets.navigationBarsIgnoringVisibility.getBottom(LocalDensity.current))
}

/**
 * Keeps [keyboard] up to date: asks once it is [wanted], a moment after the screen has come to rest, and listens for a
 * keyboard that comes up by itself.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MeasurePhoneKeyboard(keyboard: PhoneKeyboard, activity: Activity?, window: AppWindow, wanted: Boolean) {
    if (activity == null) return
    val latest by rememberUpdatedState(window)
    // While another window is in front (a dialog, the notification shade) the phone would not answer.
    val inFront = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(keyboard, activity, window.shape, wanted && inFront) {
        if (!wanted || !inFront) return@LaunchedEffect
        // A keyboard that has to be started first may be late, so a few tries, further and further apart.
        for (pause in longArrayOf(400, 2_000, 10_000)) {
            delay(pause)
            keyboard.ask(activity, latest)
        }
    }
    val shown = WindowInsets.imeAnimationTarget
    val density = LocalDensity.current
    val seen = remember(shown, density) { snapshotFlow { shown.getBottom(density) } }
    LaunchedEffect(keyboard, seen) {
        seen.collect { if (it > 0 && !activity.isInMultiWindowMode) keyboard.learn(latest, it) }
    }
}

/** How long the phone may take to bring its keyboard; one that has to be started first takes longest. */
private const val PATIENCE_MS = 10_000L

/** How often it is asked within that time. A phone that refuses does so at once, and then this ends the matter. */
private const val ASKS = 5

/**
 * The height the phone's keyboard would have in [activity]'s window, in pixels, or null if it doesn't say. The keyboard
 * is asked for with a field of one clear pixel, and `controlWindowInsetsAnimation` hands Hida its entrance: at that
 * moment it is ready but still below the edge, its full height is known, and it is sent away again.
 */
@RequiresApi(Build.VERSION_CODES.R)
private suspend fun keyboardHeightUnseen(activity: Activity): Int? {
    val page = activity.window.decorView.findViewById<ViewGroup>(android.R.id.content) ?: return null
    val insets = page.windowInsetsController ?: return null
    val cancel = CancellationSignal()
    var field: View? = null
    try {
        return withTimeoutOrNull(PATIENCE_MS) {
            suspendCancellableCoroutine { answer ->
                fun reply(height: Int?) {
                    if (answer.isActive) answer.resume(height)
                }
                var asked = 0
                val entrance = object : WindowInsetsAnimationControlListener {
                    fun ask() {
                        if (!answer.isActive) return
                        asked++
                        insets.controlWindowInsetsAnimation(ViewInsets.Type.ime(), -1, null, cancel, this)
                    }

                    override fun onReady(controller: WindowInsetsAnimationController, types: Int) {
                        val height = controller.shownStateInsets.bottom
                        controller.finish(false)
                        reply(height)
                    }

                    override fun onFinished(controller: WindowInsetsAnimationController) = Unit

                    // Android waits two seconds. On a slow phone the keyboard comes after that, and with nobody
                    // to hand its entrance to it would be drawn, so Hida keeps asking until it is there.
                    override fun onCancelled(controller: WindowInsetsAnimationController?) {
                        if (controller == null && asked < ASKS) page.post { ask() } else reply(null)
                    }
                }
                val unseen = UnseenField(activity) { entrance.ask() }
                field = unseen
                page.addView(unseen, ViewGroup.LayoutParams(1, 1))
                if (!unseen.requestFocus()) reply(null)
            }
        }
    } finally {
        cancel.cancel()
        field?.let {
            // Unless a real field has taken over meanwhile, whose keyboard must stay.
            if (it.isFocused) {
                insets.hide(ViewInsets.Type.ime())
                activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0)
            }
            page.removeView(it)
        }
    }
}

/** A text field that nobody sees, that takes no text, and that no service reads. Calls [onConnected] once the keyboard is listening to it. */
private class UnseenField(context: Context, private var onConnected: (() -> Unit)?) : View(context) {
    init {
        alpha = 0f
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(info: EditorInfo): InputConnection {
        // An ordinary field: for a password or a private one some keyboards leave a row out.
        info.inputType = EditorInfo.TYPE_CLASS_TEXT
        info.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        onConnected?.let { post(it) }
        onConnected = null
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int) = true
            override fun setComposingText(text: CharSequence?, newCursorPosition: Int) = true
        }
    }
}
