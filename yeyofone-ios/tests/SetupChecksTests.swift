import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/AccountDiagnosis.swift Yeyofone/Yeyofone/Model/SetupChecks.swift tests/SetupChecksTests.swift -o /tmp/yf-setup-tests

/// Stands in for the app's `RegistrationState` (Models.swift pulls in SwiftUI); keep the cases in step.
enum RegistrationState: Equatable { case notRegistered, registering, registered, failed, unregistering }

@main enum SetupChecksTests {
    static func main() {
        func checks(_ state: RegistrationState, kind: Int32 = 0, code: Int32 = 0, enabled: Bool = true, online: Bool = true, mic: Bool = true) -> [SetupCheck] {
            SetupChecks.make(enabled: enabled, online: online, state: state, failureKind: kind, sipCode: code, micAllowed: mic)
        }

        // A registered account with the microphone allowed is ready for the echo call.
        let ready = checks(.registered)
        precondition(ready.map(\.state) == [.pass, .pass] && SetupChecks.readyForEchoCall(ready))

        // A failed registration carries its cause and blocks the call.
        let failed = checks(.failed, kind: 2)
        precondition(failed[0].state == .fail && failed[0].cause == .serverNotFound && !SetupChecks.readyForEchoCall(failed))

        // Still connecting waits rather than fails.
        let waiting = checks(.registering)
        precondition(waiting[0].state == .waiting && !SetupChecks.readyForEchoCall(waiting))

        // A refused microphone blocks the call even when registered.
        let noMic = checks(.registered, mic: false)
        precondition(noMic[1].state == .fail && !SetupChecks.readyForEchoCall(noMic))

        // Offline and turned off are failures with their cause.
        precondition(checks(.registering, online: false)[0].cause == .noInternet)
        precondition(checks(.registered, enabled: false)[0].cause == .turnedOff)

        print("SetupChecksTests passed")
    }
}
