package app.hida.vault.disguise

import app.hida.vault.core.Vault

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

/**
 * Registers a single process-private [Intent.ACTION_SCREEN_OFF] receiver ([RECEIVER_NOT_EXPORTED]),
 * avoiding polling-only lifecycle heuristics while staying compatible with OEM power keys.
 *
 * Idle timeout is keyed off persisted session timeout preference; the UI keeps an accurate
 * vault-route flag ([Vault.setVaultUnlockedRouteActive]) so the calculator and onboarding do not
 * get spurious locks.
 *
 * Installed once from `HidaApplication.onCreate`. The receiver is registered on the Application
 * context for the life of the process and is deliberately never unregistered; it goes away with
 * the process. RECEIVER_NOT_EXPORTED: on API 33+ the platform flag, below 33 androidx guards it
 * with the signature permission `<package>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. Either
 * way other apps cannot send to it, and the system's protected SCREEN_OFF broadcast still arrives.
 */
internal object ScreenOffLockInstaller {

    private val lock = Any()
    private var receiver: BroadcastReceiver? = null

    fun install(application: Application) {
        synchronized(lock) {
            if (receiver != null) return
            val vault = Vault.get(application)
            val r = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action != Intent.ACTION_SCREEN_OFF) return
                    vault.markScreenOffLockPendingIfApplicable()
                    // "Lock when the phone locks" means the key goes now, not when Hida is next
                    // opened: until then it would sit in memory behind a dark screen. The UI
                    // sees the pending mark on its way back and returns to the lock screen.
                    if (vault.isLockPendingScreenOff()) vault.lock()
                }
            }
            ContextCompat.registerReceiver(
                application,
                r,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiver = r
        }
    }
}
