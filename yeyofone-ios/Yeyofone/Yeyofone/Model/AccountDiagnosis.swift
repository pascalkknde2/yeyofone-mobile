//
//  AccountDiagnosis.swift
//  Yeyofone
//
//  Why an account is, or isn't, registered, in terms a person can act on (Settings › Advanced).
//  Pure logic over what the engine reports; the same rules as Android's AccountDiagnosis.kt.
//

import Foundation

enum DiagnosisCause: Equatable {
    case working, turnedOff, connecting, noInternet
    case wrongCredentials, unknownExtension, serverNotFound, serverNotAnswering
    case secureConnectionFailed, serverRefused, settingsInvalid, notRegistered

    var title: String {
        switch self {
        case .working: String(localized: "Working")
        case .turnedOff: String(localized: "Turned off")
        case .connecting: String(localized: "Connecting…")
        case .noInternet: String(localized: "No internet")
        case .wrongCredentials: String(localized: "Wrong username or password")
        case .unknownExtension: String(localized: "Extension not found")
        case .serverNotFound: String(localized: "Server name not found")
        case .serverNotAnswering: String(localized: "Server not answering")
        case .secureConnectionFailed: String(localized: "Secure connection failed")
        case .serverRefused: String(localized: "Server refused the account")
        case .settingsInvalid: String(localized: "Settings not valid")
        case .notRegistered: String(localized: "Not registered")
        }
    }

    /// A fixed English word for support summaries, whatever language the app is shown in.
    var code: String {
        switch self {
        case .working: "working"
        case .turnedOff: "turned_off"
        case .connecting: "connecting"
        case .noInternet: "no_internet"
        case .wrongCredentials: "wrong_credentials"
        case .unknownExtension: "unknown_extension"
        case .serverNotFound: "server_not_found"
        case .serverNotAnswering: "server_not_answering"
        case .secureConnectionFailed: "secure_connection_failed"
        case .serverRefused: "server_refused"
        case .settingsInvalid: "settings_invalid"
        case .notRegistered: "not_registered"
        }
    }

    /// What to do about it; nil when nothing is wrong.
    var fix: String? {
        switch self {
        case .working, .connecting: nil
        case .turnedOff: String(localized: "Turn the account on in Accounts.")
        case .noInternet: String(localized: "Connect to Wi-Fi or mobile data.")
        case .wrongCredentials: String(localized: "Check the username and password with your administrator.")
        case .unknownExtension: String(localized: "The server doesn't know this username. Check it in the account.")
        case .serverNotFound: String(localized: "Check the server address for typing mistakes.")
        case .serverNotAnswering: String(localized: "Check the address and port, then try another network; some networks block calling.")
        case .secureConnectionFailed: String(localized: "The server's certificate or port may not suit TLS. Check the transport and port with your administrator.")
        case .serverRefused: String(localized: "The server answered with an error. Ask your administrator.")
        case .settingsInvalid: String(localized: "Open the account and check the server and port.")
        case .notRegistered: String(localized: "Wait a moment or turn the account off and on. If it stays, turn on the debug log.")
        }
    }
}

struct AccountDiagnosis: Equatable {
    var cause: DiagnosisCause
    /// The SIP status when the server refused, for display only.
    var code: Int?

    /// `failureKind` is the bridge's 0 none, 1 SIP, 2 DNS, 3 TLS, 4 offline, 5 transport.
    static func make(enabled: Bool, online: Bool, state: RegistrationState, failureKind: Int32, sipCode: Int32) -> AccountDiagnosis {
        if !enabled { return AccountDiagnosis(cause: .turnedOff) }
        if state == .registered { return AccountDiagnosis(cause: .working) }
        // Offline explains everything else, so it is reported before a failure the missing network caused.
        if !online { return AccountDiagnosis(cause: .noInternet) }
        switch state {
        case .registering: return AccountDiagnosis(cause: .connecting)
        case .failed:
            switch failureKind {
            case 1:
                let code = Int(sipCode)
                switch code {
                case 401, 403, 407: return AccountDiagnosis(cause: .wrongCredentials, code: code)
                case 404: return AccountDiagnosis(cause: .unknownExtension, code: code)
                case 408, 480, 503: return AccountDiagnosis(cause: .serverNotAnswering, code: code)
                default: return AccountDiagnosis(cause: .serverRefused, code: code)
                }
            case 2: return AccountDiagnosis(cause: .serverNotFound)
            case 3: return AccountDiagnosis(cause: .secureConnectionFailed)
            case 4: return AccountDiagnosis(cause: .noInternet)
            case 5: return AccountDiagnosis(cause: .serverNotAnswering)
            default: return AccountDiagnosis(cause: .notRegistered)
            }
        default: return AccountDiagnosis(cause: .notRegistered)
        }
    }
}
