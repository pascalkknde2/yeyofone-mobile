package com.yeyofone.app

import com.yeyofone.core.voip.EngineState
import com.yeyofone.core.voip.SipCallGateway
import com.yeyofone.core.voip.SipEngine
import com.yeyofone.core.voip.SipHandoffGateway
import com.yeyofone.core.voip.SipPeerMessageGateway
import com.yeyofone.core.voip.SipRegistrationGateway
import com.yeyofone.core.voip.VoipBackend
import com.yeyofone.core.voip.VoipBackendSelection
import com.yeyofone.core.voip.nexacore.NexaCoreEngine
import com.yeyofone.core.voip.nexacore.NexaCorePort
import com.yeyofone.core.voip.nexacore.UnsupportedPeerMessages
import com.yeyofone.core.voip.pjsip.AudioCodecInfo
import com.yeyofone.core.voip.pjsip.PjsipEngine
import com.yeyofone.core.voip.pjsip.PjsipEngineConfiguration

/** The one SIP stack of this process, seen through the existing gateways. Chosen once; never swapped while the process lives. */
internal class VoipStack(
    val backend: VoipBackend,
    val engine: SipEngine,
    val registration: SipRegistrationGateway,
    val calls: SipCallGateway,
    val handoff: SipHandoffGateway,
    val peers: SipPeerMessageGateway,
    val audioCodecs: suspend () -> List<AudioCodecInfo>,
    private val nativeLibraryMessage: String,
    val close: () -> Unit,
) {
    /** True when the chosen stack has no native library for this device's ABI. */
    val nativeLibraryMissing: Boolean
        get() = (engine.state.value as? EngineState.Failed)?.error?.safeMessage == nativeLibraryMessage

    companion object {
        /**
         * Builds the stack the flags ask for. PJSIP is the default. NexaCore is used only when [nexaCorePort] exists in this build and
         * [VoipBackendSelection] picks it; with no port (today's builds) every value resolves to PJSIP.
         */
        fun create(
            buildDefault: String?,
            remoteValue: String?,
            pjsip: PjsipEngineConfiguration,
            nexaCorePort: (() -> NexaCorePort)?,
        ): VoipStack = when (VoipBackendSelection.resolve(buildDefault, remoteValue, nexaCoreIncluded = nexaCorePort != null)) {
            VoipBackend.NEXACORE -> nexaCore(checkNotNull(nexaCorePort))
            VoipBackend.PJSIP -> pjsip(pjsip)
        }

        private fun pjsip(configuration: PjsipEngineConfiguration): VoipStack {
            val engine = PjsipEngine.create(configuration)
            return VoipStack(
                VoipBackend.PJSIP, engine, engine, engine, engine, engine, engine::audioCodecs,
                PjsipEngine.NATIVE_LIBRARY_UNAVAILABLE, engine::close,
            )
        }

        private fun nexaCore(port: () -> NexaCorePort): VoipStack {
            val engine = NexaCoreEngine.create(portFactory = port)
            return VoipStack(
                VoipBackend.NEXACORE, engine, engine, engine, engine, UnsupportedPeerMessages, { emptyList() },
                NexaCoreEngine.NATIVE_LIBRARY_UNAVAILABLE, engine::close,
            )
        }
    }
}

/** Where the production NexaCore port comes from. Null until the Android port over `com.nexacore.Engine` is added, so builds run PJSIP. */
internal object NexaCoreBackend {
    val portFactory: (() -> NexaCorePort)? = null
}
