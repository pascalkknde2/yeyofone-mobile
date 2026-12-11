package com.yeyofone.app

import android.content.Context
import android.util.Log
import com.yeyofone.core.voip.nexacore.NexaCorePort
import com.yeyofone.core.voip.nexacore.android.AndroidNexaCorePort
import com.yeyofone.core.voip.nexacore.android.describeFailure

/**
 * Built only with -PvoipBackend=nexacore: the port over the NexaCore SDK. The SDK Engine, and so the JNI library, is created when
 * the engine starts (inside NexaCoreEngine.start, which turns a LinkageError into "unavailable on this device"), never here.
 */
internal object NexaCoreBackend {
    private const val TAG = "NexaCore"
    const val included = true
    fun portFactory(context: Context?): (() -> NexaCorePort)? {
        val app = context?.applicationContext ?: return null
        // Failures of the SDK's network observer and audio session go to the app log (the Debug log screen shares it): class and status only.
        return {
            AndroidNexaCorePort(
                app,
                audioFailure = { Log.w(TAG, "Call audio: ${describeFailure(it)}") },
                networkFailure = { Log.w(TAG, "Network observer: ${describeFailure(it)}") },
            )
        }
    }
}
