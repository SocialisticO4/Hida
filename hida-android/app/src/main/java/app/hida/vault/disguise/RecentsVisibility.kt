package app.hida.vault.disguise

import android.app.ActivityManager
import android.content.Context

/**
 * The optional "Hide from recent apps" setting: takes Hida's task off the Recents screen, so not
 * even its disguised, blank card (no snapshot) is left there to be noticed. Off by
 * default.
 *
 * The flag belongs to the task, not to the app, and a new task starts visible: after Hida's task
 * has finished or its process was killed, the next launch needs it again. So MainActivity applies
 * the stored choice when it is created, and the Settings switch applies it to the running task as
 * soon as it changes. While Hida is itself the app in front, Android may keep its card until
 * another app is opened.
 *
 * Unlike the manifest attribute `android:excludeFromRecents`, this can be switched at run time.
 */
internal object RecentsVisibility {

    /** Hides ([hidden] = true) or shows Hida's task in Recents. */
    fun apply(context: Context, hidden: Boolean) {
        val tasks = context.getSystemService(ActivityManager::class.java)?.appTasks ?: return
        for (task in tasks) {
            try {
                task.setExcludeFromRecents(hidden)
            } catch (_: IllegalArgumentException) {
                // The task finished between listing and the call: nothing left to hide.
            }
        }
    }
}
