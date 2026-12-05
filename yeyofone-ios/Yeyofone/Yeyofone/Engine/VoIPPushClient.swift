import Foundation
@preconcurrency import PushKit

/// Push-enabled builds use a separate, account-scoped APNs binding on the relay.
@MainActor final class VoIPPushClient: NSObject, PKPushRegistryDelegate {
    private let registry = PKPushRegistry(queue: .main)
    let bindings: VoIPRelayBindings
    private let receive: ([AnyHashable: Any], Bool, @escaping () -> Void) -> Void

    init?(credentials: @escaping () -> [UUID: RelayCredential],
          receive: @escaping ([AnyHashable: Any], Bool, @escaping () -> Void) -> Void) {
        guard let environment = Bundle.main.object(forInfoDictionaryKey: "YFVoIPPushEnvironment") as? String,
              ["development", "production"].contains(environment),
              let url = URL(string: ForwardingRelay.configuredBaseURL), url.scheme == "https",
              url.host != nil, url.user == nil, url.password == nil, url.query == nil, url.fragment == nil else { return nil }
        bindings = VoIPRelayBindings(base: url, environment: environment, credentials: credentials)
        self.receive = receive
        super.init()
        registry.delegate = self
        registry.desiredPushTypes = [.voIP]
    }

    func pushRegistry(_ registry: PKPushRegistry, didUpdate credentials: PKPushCredentials, for type: PKPushType) {
        guard type == .voIP else { return }
        bindings.updateToken(credentials.token)
    }

    func pushRegistry(_ registry: PKPushRegistry, didInvalidatePushTokenFor type: PKPushType) {
        guard type == .voIP else { return }
        bindings.updateToken(nil)
    }

    func pushRegistry(_ registry: PKPushRegistry, didReceiveIncomingPushWith payload: PKPushPayload,
                      for type: PKPushType, completion: @escaping () -> Void) {
        guard type == .voIP else { completion(); return }
        receive(payload.dictionaryPayload, true, completion)
    }

    @available(iOS 26.4, *)
    func pushRegistry(_ registry: PKPushRegistry, didReceiveIncomingVoIPPushWith payload: PKPushPayload,
                      metadata: PKVoIPPushMetadata, withCompletionHandler completion: @escaping () -> Void) {
        receive(payload.dictionaryPayload, metadata.mustReport, completion)
    }

}
