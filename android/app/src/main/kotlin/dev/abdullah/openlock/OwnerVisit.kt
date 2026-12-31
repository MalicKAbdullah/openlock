package dev.abdullah.openlock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Says when the owner has left OpenLock, which then asks for the PIN again.
 * A system screen OpenLock itself opened is part of the visit, until the
 * screen turns off.
 */
class OwnerVisit(private val context: Context, private val onOver: () -> Unit) :
    DefaultLifecycleObserver {

    private val visit = Visit(onOver)

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = visit.screenOff()
    }

    /** OpenLock has opened a system screen for the owner. */
    fun sentToSystemScreen() = visit.sentToSystemScreen()

    override fun onCreate(owner: LifecycleOwner) {
        ContextCompat.registerReceiver(
            context,
            screenOff,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onResume(owner: LifecycleOwner) = visit.resumed()

    override fun onStop(owner: LifecycleOwner) = visit.stopped()

    override fun onDestroy(owner: LifecycleOwner) = context.unregisterReceiver(screenOff)

    /** The rule, without Android. */
    class Visit(private val onOver: () -> Unit) {
        private var onSystemScreen = false

        fun sentToSystemScreen() {
            onSystemScreen = true
        }

        /** A system dialog that never hid OpenLock ends here too. */
        fun resumed() {
            onSystemScreen = false
        }

        fun stopped() {
            if (!onSystemScreen) onOver()
        }

        fun screenOff() {
            onSystemScreen = false
            onOver()
        }
    }
}
