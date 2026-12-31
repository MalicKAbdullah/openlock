package dev.abdullah.openlock

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

/**
 * The `openlock/lend` MethodChannel. Starting is open to the app; ending takes
 * an [OwnerProof], given for the PIN in a call or for a biometric prompt shown
 * and answered here, so no screen's own idea of being unlocked can end it.
 *
 * Calls arrive on the main thread and are handled there, like every other
 * change to Lend mode.
 */
class LendPlugin(private val activity: FragmentActivity) :
    MethodChannel.MethodCallHandler, DefaultLifecycleObserver {

    private var channel: MethodChannel? = null
    private val proof = OwnerProof()

    /** The biometric prompt up, and the call waiting for it. */
    private var pending: Pair<LockPrompt, MethodChannel.Result>? = null

    private val onChanged: () -> Unit = { channel?.invokeMethod("changed", null) }

    fun register(messenger: BinaryMessenger) {
        channel = MethodChannel(messenger, CHANNEL).also { it.setMethodCallHandler(this) }
        LendMode.listeners += onChanged
        activity.lifecycle.addObserver(this)
        activity.lifecycle.addObserver(proof)
    }

    fun dispose() {
        cancelPrompt()
        activity.lifecycle.removeObserver(this)
        activity.lifecycle.removeObserver(proof)
        LendMode.listeners -= onChanged
        channel?.setMethodCallHandler(null)
        channel = null
    }

    /** Out of sight, the prompt is over: it may never report it. */
    override fun onStop(owner: LifecycleOwner) = cancelPrompt()

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        try {
            val engine = checkNotNull(LendMode.engine(activity, proof)) {
                "The enforcement store cannot be read"
            }
            when (call.method) {
                "getState" -> {
                    engine.reconcile()
                    result.success(
                        mapOf(
                            "active" to engine.state.active,
                            "chosen" to engine.state.chosen?.keys?.toList(),
                            "phoneApp" to EssentialApps.phoneApp(activity),
                        ),
                    )
                }
                "start" -> {
                    val packages = call.argument<List<String>>("packages")!!.toSet()
                    val missing = engine.start(packages).map { it.id }
                    if (missing.isEmpty()) {
                        OpenLockMonitorService.state.whenRunning(true) { result.success(missing) }
                    } else {
                        result.success(missing)
                    }
                }
                "prove" -> result.success(engine.provePin(call.argument<String>("pin")!!))
                "proveWithFingerprint" -> proveWithFingerprint(engine, result)
                "end" -> result.success(engine.end())
                else -> result.notImplemented()
            }
        } catch (e: Exception) {
            result.error("native_error", e.message, null)
        }
    }

    /** Replies true once proven, false if the prompt closes without success. */
    private fun proveWithFingerprint(engine: LendEngine, result: MethodChannel.Result) {
        check(ConfigStore.get(activity).biometricEnabled()) { "Fingerprint unlock is off" }
        cancelPrompt()
        val prompt = LockPrompt(
            activity,
            "Unlock OpenLock",
            onSucceeded = {
                pending = null
                engine.proveByBiometric()
                result.success(true)
            },
            onEnded = {
                pending = null
                result.success(false)
            },
        )
        // Its callbacks come on a later turn of this thread.
        prompt.open()
        pending = prompt to result
    }

    private fun cancelPrompt() {
        val (prompt, result) = pending ?: return
        pending = null
        prompt.cancel()
        result.success(false)
    }

    private companion object {
        const val CHANNEL = "openlock/lend"
    }
}
