package com.yeyofone.app

import android.content.Context
import com.yeyofone.core.voip.nexacore.NexaCorePort
import com.yeyofone.core.voip.nexacore.android.AndroidNexaCorePort

/**
 * Built only with -PvoipBackend=nexacore: the port over the NexaCore SDK. The SDK Engine, and so the JNI library, is created when
 * the engine starts (inside NexaCoreEngine.start, which turns a LinkageError into "unavailable on this device"), never here.
 */
internal object NexaCoreBackend {
    const val included = true
    fun portFactory(context: Context?): (() -> NexaCorePort)? {
        val app = context?.applicationContext ?: return null
        return { AndroidNexaCorePort(app) }
    }
}
