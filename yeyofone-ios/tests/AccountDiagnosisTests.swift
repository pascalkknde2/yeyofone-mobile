import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/AccountDiagnosis.swift tests/AccountDiagnosisTests.swift -o /tmp/yf-diagnosis-tests
/// Stands in for the app's `RegistrationState` (Models.swift pulls in SwiftUI); keep the cases in step.
enum RegistrationState: Equatable { case notRegistered, registering, registered, failed, unregistering }

@main enum AccountDiagnosisTests {
    static func main() {
        func diagnose(_ state: RegistrationState, kind: Int32 = 0, code: Int32 = 0, enabled: Bool = true, online: Bool = true) -> AccountDiagnosis {
            AccountDiagnosis.make(enabled: enabled, online: online, state: state, failureKind: kind, sipCode: code)
        }

        // The faults met in testing are each named.
        precondition(diagnose(.failed, kind: 1, code: 403) == AccountDiagnosis(cause: .wrongCredentials, code: 403))
        precondition(diagnose(.failed, kind: 1, code: 401).cause == .wrongCredentials)
        precondition(diagnose(.failed, kind: 5).cause == .serverNotAnswering)      // wrong or blocked port
        precondition(diagnose(.failed, kind: 1, code: 408).cause == .serverNotAnswering)
        precondition(diagnose(.failed, kind: 2).cause == .serverNotFound)          // wrong host name
        precondition(diagnose(.failed, kind: 3).cause == .secureConnectionFailed)  // TLS certificate or port
        precondition(diagnose(.failed, kind: 5, online: false).cause == .noInternet) // airplane mode
        precondition(diagnose(.failed, kind: 4).cause == .noInternet)

        // Healthy, connecting and disabled accounts.
        precondition(diagnose(.registered).cause == .working)
        precondition(diagnose(.registered, online: false).cause == .working)       // a brief network blip
        precondition(diagnose(.registering).cause == .connecting)
        precondition(diagnose(.failed, kind: 2, enabled: false).cause == .turnedOff)

        // Server answers are told apart.
        precondition(diagnose(.failed, kind: 1, code: 404).cause == .unknownExtension)
        precondition(diagnose(.failed, kind: 1, code: 488) == AccountDiagnosis(cause: .serverRefused, code: 488))
        precondition(diagnose(.notRegistered).cause == .notRegistered)
        precondition(DiagnosisCause.wrongCredentials.fix != nil && DiagnosisCause.working.fix == nil)

        print("AccountDiagnosisTests passed")
    }
}
