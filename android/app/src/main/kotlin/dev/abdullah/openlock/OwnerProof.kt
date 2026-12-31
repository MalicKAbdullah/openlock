package dev.abdullah.openlock

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * That the owner proved, on the screen now in front, who they are. It is what
 * ending Lend mode takes. It lives in memory only and goes when that screen
 * stops, so a screen come back to has to ask again.
 */
class OwnerProof : DefaultLifecycleObserver {
    var held = false
        private set

    fun grant() {
        held = true
    }

    fun drop() {
        held = false
    }

    override fun onStop(owner: LifecycleOwner) = drop()
}
