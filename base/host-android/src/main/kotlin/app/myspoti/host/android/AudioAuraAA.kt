package app.myspoti.host.android

import android.util.Log

/**
 * Dedicated tag-filtered logger for Android Auto head unit events, browse tree queries,
 * voice search, and playback state transitions (`AudioAuraAA`).
 */
object AudioAuraAA {
    private const val TAG = "AudioAuraAA"

    fun d(message: String) {
        Log.d(TAG, message)
    }

    fun i(message: String) {
        Log.i(TAG, message)
    }

    fun w(message: String) {
        Log.w(TAG, message)
    }

    fun e(message: String, throwable: Throwable? = null) {
        if (throwable != null) {
            Log.e(TAG, message, throwable)
        } else {
            Log.e(TAG, message)
        }
    }
}
