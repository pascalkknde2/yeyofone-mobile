//
//  DeviceStorage.swift
//  Yeyofone
//
//  On-device persistence: SIP and TURN passwords in the Keychain, everything else as JSON files.
//  The iOS counterparts of Android's Keystore-backed secret store and Room tables.
//

import Foundation
import Security

enum PasswordStore {
    enum Kind: Equatable {
        case sip
        case turn(server: String, user: String)
        /// The relay device credential (JSON) an operator issued for the account; see `RelayCredential`.
        case relayCredential

        static func relay(for account: SipAccount) -> Kind {
            .turn(server: account.turnServer.trimmingCharacters(in: .whitespaces).lowercased(),
                  user: account.turnUsername.trimmingCharacters(in: .whitespaces))
        }
    }

    static func password(for account: UUID, kind: Kind = .sip) -> String? {
        var query = baseQuery(account, kind)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess, let data = result as? Data else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }

    @discardableResult
    static func setPassword(_ password: String, for account: UUID, kind: Kind = .sip) -> Bool {
        let data = Data(password.utf8)
        let update = [kSecValueData as String: data]
        let status = SecItemUpdate(baseQuery(account, kind) as CFDictionary, update as CFDictionary)
        if status == errSecItemNotFound {
            var insert = baseQuery(account, kind)
            insert[kSecValueData as String] = data
            // Needed for re-registering in the background after the first unlock; never synced off the device.
            insert[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            return SecItemAdd(insert as CFDictionary, nil) == errSecSuccess
        }
        return status == errSecSuccess
    }

    static func deletePassword(for account: UUID, kind: Kind = .sip) {
        SecItemDelete(baseQuery(account, kind) as CFDictionary)
    }

    private static func baseQuery(_ account: UUID, _ kind: Kind) -> [String: Any] {
        switch kind {
        case .sip:
            return [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "com.yeyofone.app.sip-password",
                    kSecAttrAccount as String: account.uuidString]
        case .relayCredential:
            return [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "com.yeyofone.app.relay-credential",
                    kSecAttrAccount as String: account.uuidString]
        case let .turn(server, user):
            // Keep an interrupted server change from lending its new secret to the previous server.
            return [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "com.yeyofone.app.turn-password",
                    kSecAttrAccount as String: account.uuidString + "|" + server + "|" + user]
        }
    }
}

enum LocalStore {
    static func load<Value: Decodable>(_ type: Value.Type, from name: String) -> Value? {
        guard let data = try? Data(contentsOf: url(name)) else { return nil }
        return try? JSONDecoder().decode(type, from: data)
    }

    static func save<Value: Encodable>(_ value: Value, to name: String) {
        guard let data = try? JSONEncoder().encode(value) else { return }
        try? data.write(to: url(name), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    #if DEBUG
    /// Deletes all saved data and stored passwords, so UI tests start from a clean install.
    static func resetForTesting() {
        for account in load([SipAccount].self, from: "accounts") ?? [] {
            PasswordStore.deletePassword(for: account.id)
            PasswordStore.deletePassword(for: account.id, kind: .relay(for: account))
            PasswordStore.deletePassword(for: account.id, kind: .relayCredential)
        }
        for name in ["accounts", "preferences", "contacts", "history", "forwarding", "chat"] {
            try? FileManager.default.removeItem(at: url(name))
        }
    }
    #endif

    private static func url(_ name: String) -> URL {
        let directory = URL.applicationSupportDirectory.appending(path: "YeyoFone", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return directory.appending(path: name + ".json")
    }
}

/// One local SIP port per account, chosen once and kept, so each launch registers the same Contact.
enum SipPortStore {
    private static let key = "sipLocalPorts"
    static let range: ClosedRange<UInt16> = 20000...59999

    static func port(for account: UUID, defaults: UserDefaults = .standard) -> UInt16 {
        var ports = defaults.dictionary(forKey: key) as? [String: Int] ?? [:]
        if let saved = ports[account.uuidString], let port = UInt16(exactly: saved), range.contains(port) { return port }
        let used = Set(ports.values)
        var port = UInt16.random(in: range)
        while used.contains(Int(port)) { port = UInt16.random(in: range) }
        ports[account.uuidString] = Int(port)
        defaults.set(ports, forKey: key)
        return port
    }

    static func forget(_ account: UUID, defaults: UserDefaults = .standard) {
        var ports = defaults.dictionary(forKey: key) as? [String: Int] ?? [:]
        ports[account.uuidString] = nil
        defaults.set(ports, forKey: key)
    }
}
