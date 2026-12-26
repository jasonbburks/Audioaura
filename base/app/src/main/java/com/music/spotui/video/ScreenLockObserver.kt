package com.music.spotui.video

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Observes screen lock/unlock (`ACTION_SCREEN_OFF`, `ACTION_SCREEN_ON`, `ACTION_USER_PRESENT`)
 * so behind-screen video detaches cleanly on lock without dropping audio, and resumes seamlessly
 * once the user unlocks the device.
 */
object ScreenLockObserver {
    private val _isUnlocked = MutableStateFlow(true)
    val isUnlockedFlow: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    var isUnlocked by mutableStateOf(true)
        private set

    var isInteractive by mutableStateOf(true)
        private set

    /** True only when the display is on AND not behind the lock screen. */
    val canRenderVideo: Boolean
        get() = isUnlocked && isInteractive

    private var receiver: BroadcastReceiver? = null
    private var appContext: Context? = null
    private var onLockCb: (() -> Unit)? = null
    private var onUnlockCb: (() -> Unit)? = null

    fun start(
        context: Context,
        onLock: () -> Unit,
        onUnlock: () -> Unit,
    ) {
        val appCtx = context.applicationContext
        appContext = appCtx
        onLockCb = onLock
        onUnlockCb = onUnlock
        evaluateState(appCtx, emitTransition = false)
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> update(unlocked = false, interactive = false, emitTransition = true)
                    Intent.ACTION_SCREEN_ON -> evaluateState(appCtx, emitTransition = true)
                    Intent.ACTION_USER_PRESENT -> update(
                        unlocked = true,
                        interactive = isScreenInteractive(appCtx),
                        emitTransition = true,
                    )
                }
            }
        }
        receiver = r
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(appCtx, r, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun refresh(context: Context) {
        evaluateState(context.applicationContext, emitTransition = true)
    }

    fun stop(context: Context) {
        val r = receiver ?: return
        receiver = null
        onLockCb = null
        onUnlockCb = null
        runCatching { context.applicationContext.unregisterReceiver(r) }
    }

    private fun evaluateState(context: Context, emitTransition: Boolean) {
        val interactive = isScreenInteractive(context)
        val unlocked = !isKeyguardLocked(context)
        update(unlocked = unlocked, interactive = interactive, emitTransition = emitTransition)
    }

    private fun update(unlocked: Boolean, interactive: Boolean, emitTransition: Boolean) {
        val wasAllowed = canRenderVideo
        isUnlocked = unlocked
        isInteractive = interactive
        val nowAllowed = canRenderVideo
        _isUnlocked.value = nowAllowed
        if (!emitTransition || wasAllowed == nowAllowed) return
        if (nowAllowed) onUnlockCb?.invoke() else onLockCb?.invoke()
    }

    private fun isKeyguardLocked(context: Context): Boolean = runCatching {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        km?.isKeyguardLocked == true
    }.getOrDefault(false)

    private fun isScreenInteractive(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isInteractive != false
    }.getOrDefault(true)
}
