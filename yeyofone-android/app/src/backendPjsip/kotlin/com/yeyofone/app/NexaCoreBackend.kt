package com.yeyofone.app

import android.content.Context
import com.yeyofone.core.voip.nexacore.NexaCorePort

/** The default build: no NexaCore module, no NexaCore AAR, so the SIP stack is always PJSIP. See app/build.gradle.kts. */
internal object NexaCoreBackend {
    const val included = false
    fun portFactory(context: Context?): (() -> NexaCorePort)? = null
}
