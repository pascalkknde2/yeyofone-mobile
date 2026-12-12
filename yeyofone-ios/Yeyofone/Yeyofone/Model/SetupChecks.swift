//
//  SetupChecks.swift
//  Yeyofone
//
//  What must be true before an echo call is worth placing ("Test your setup"): the account is
//  registered and the microphone is allowed. A registration that is still connecting is waiting, not
//  a failure. The same rules as Android's SetupChecks.kt.
//

import Foundation

enum CheckState: Equatable { case pass, fail, waiting }

struct SetupCheck: Equatable {
    enum Kind: Equatable { case registration, microphone }
    var kind: Kind
    var state: CheckState
    /// Explains a failed registration.
    var cause: DiagnosisCause?
}

enum SetupChecks {
    static func make(enabled: Bool, online: Bool, state: RegistrationState, failureKind: Int32, sipCode: Int32,
                     micAllowed: Bool) -> [SetupCheck] {
        let diagnosis = AccountDiagnosis.make(enabled: enabled, online: online, state: state, failureKind: failureKind, sipCode: sipCode)
        let registration: SetupCheck
        switch diagnosis.cause {
        case .working: registration = SetupCheck(kind: .registration, state: .pass)
        case .connecting: registration = SetupCheck(kind: .registration, state: .waiting)
        default: registration = SetupCheck(kind: .registration, state: .fail, cause: diagnosis.cause)
        }
        return [registration, SetupCheck(kind: .microphone, state: micAllowed ? .pass : .fail)]
    }

    static func readyForEchoCall(_ checks: [SetupCheck]) -> Bool { checks.allSatisfy { $0.state == .pass } }
}
