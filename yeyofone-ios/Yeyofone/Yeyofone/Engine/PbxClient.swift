//
//  PbxClient.swift
//  Yeyofone
//
//  Client for the FusionPBX add-on (`/app/yeyofone/api.php`, see yeyofone-desktop/pbx): voicemail,
//  ring groups, call queues and fax. The user's FusionPBX API key lives in the Keychain; the
//  add-on's address is a plain preference. Mirrors Android's PbxClient.
//

import Foundation
import Security

struct PbxMe: Equatable {
    var domain = ""
    var voicemail = false, voicemailDelete = false
    var ringGroups = false, ringGroupEdit = false
    var queues = false, fax = false, hotDesk = false
}

struct PbxVoicemail: Identifiable, Equatable {
    let id: String
    let mailbox: String
    let epoch: Double
    let callerName: String
    let callerNumber: String
    let seconds: Int
    let heard: Bool
}

struct PbxDestination: Equatable { let number: String; let delay: Int; let timeout: Int; let enabled: Bool }
struct PbxRingGroup: Identifiable, Equatable {
    let id: String
    let name: String, ext: String, strategy: String
    let enabled: Bool
    let destinations: [PbxDestination]
}
struct PbxAgent: Identifiable, Equatable { let id: String; let name: String; let number: String; let status: String; let mine: Bool }
struct PbxQueue: Identifiable, Equatable {
    let id: String
    let name: String, ext: String, strategy: String
    let waiting: Int?
    let agents: [PbxAgent]
}
/// One of the user's extensions and the desk its calls also ring.
struct PbxHotDesk: Identifiable, Equatable { var id: String { extension_ }; let extension_: String; let signedIn: Bool; let desks: [String] }
struct PbxFaxFile: Identifiable, Equatable { let id: String; let sent: Bool; let type: String; let remote: String; let epoch: Double; let read: Bool }
struct PbxFaxBox: Identifiable, Equatable { let id: String; let name: String; let ext: String; let files: [PbxFaxFile] }

let pbxAgentStatuses = ["Available", "On Break", "Logged Out"]

enum PbxError: Error, Equatable {
    case notConfigured, keyRejected, notInstalled, permission, notFound, switchDown, unreachable, meetingsOff, failed

    var message: LocalizedStringResource {
        switch self {
        case .notConfigured: "Enter your PBX's HTTPS address."
        case .keyRejected: "The PBX didn't accept the API key."
        case .notInstalled: "The YeyoFone add-on isn't installed on the PBX."
        case .permission: "Your FusionPBX user doesn't have permission for this."
        case .notFound: "That item is no longer on the PBX."
        case .switchDown: "The PBX's switch isn't responding."
        case .unreachable: "Couldn't reach the PBX."
        case .meetingsOff: "Video meetings aren't set up on your PBX yet."
        case .failed: "The PBX request failed."
        }
    }
}

// MARK: Parsing (no network; checked by the standalone test in docs)

enum PbxParse {
    static let apiPath = "/app/yeyofone/api.php"

    /// `https://<pbx>/app/yeyofone/api.php` from the PBX's address or that page's URL; HTTPS only.
    static func endpoint(_ input: String) -> URL? {
        guard let c = URLComponents(string: input.trimmingCharacters(in: .whitespacesAndNewlines)),
              c.scheme?.lowercased() == "https", let host = c.host, !host.isEmpty,
              c.user == nil, c.password == nil, c.query == nil, c.fragment == nil,
              ["", "/", apiPath].contains(c.path) else { return nil }
        var out = URLComponents()
        out.scheme = "https"; out.host = host; out.port = c.port; out.path = apiPath
        return out.url
    }

    /// FusionPBX ignores API keys of 30 characters or fewer.
    static func validKey(_ key: String) -> Bool {
        let k = key.trimmingCharacters(in: .whitespacesAndNewlines)
        return (31...128).contains(k.count) && k.unicodeScalars.allSatisfy {
            $0.isASCII && (CharacterSet.alphanumerics.contains($0) || $0 == "-" || $0 == "_")
        }
    }

    static func isUUID(_ s: String) -> Bool {
        s.range(of: "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$", options: .regularExpression) != nil
    }

    /// Reads the add-on's `{ "version": 1, "data": … }` reply; a rejected key gets FusionPBX's HTML login page.
    static func reply(status: Int, body: Data) -> Result<Any, PbxError> {
        guard let json = try? JSONSerialization.jsonObject(with: body) as? [String: Any] else {
            return .failure(status == 404 ? .notInstalled : .keyRejected)
        }
        guard (json["version"] as? Int) == 1 else { return .failure(.failed) }
        let data = json["data"] ?? NSNull()
        let error = (data as? [String: Any])?["error"] as? String
        switch (status, error) {
        case (200, nil): return .success(data)
        case (_, "permission"?): return .failure(.permission)
        case (_, "not_found"?), (_, "audio_missing"?): return .failure(.notFound)
        case (_, "switch_unavailable"?): return .failure(.switchDown)
        case (_, "meetings_not_set_up"?): return .failure(.meetingsOff)
        default: return .failure(.failed)
        }
    }

    private static func text(_ o: [String: Any], _ k: String, _ max: Int = 200) -> String {
        String(((o[k] as? String) ?? "").unicodeScalars.filter { !CharacterSet.controlCharacters.contains($0) }.prefix(max))
    }
    private static func list(_ v: Any?, _ limit: Int) -> [[String: Any]] {
        Array(((v as? [Any]) ?? []).compactMap { $0 as? [String: Any] }.prefix(limit))
    }
    private static func int(_ o: [String: Any], _ k: String) -> Int { (o[k] as? NSNumber)?.intValue ?? 0 }
    private static func bool(_ o: [String: Any], _ k: String, _ fallback: Bool = false) -> Bool { (o[k] as? Bool) ?? fallback }

    static func me(_ v: Any?) -> PbxMe {
        guard let o = v as? [String: Any] else { return PbxMe() }
        return PbxMe(domain: text(o, "domain", 255), voicemail: bool(o, "voicemail"), voicemailDelete: bool(o, "voicemailDelete"),
                     ringGroups: bool(o, "ringGroups"), ringGroupEdit: bool(o, "ringGroupEdit"), queues: bool(o, "queues"), fax: bool(o, "fax"), hotDesk: bool(o, "hotDesk"))
    }

    static func voicemails(_ v: Any?) -> [PbxVoicemail] {
        list(v, 200).compactMap { o in
            let id = text(o, "uuid", 36)
            guard isUUID(id) else { return nil }
            return PbxVoicemail(id: id, mailbox: text(o, "mailbox", 32), epoch: (o["createdEpoch"] as? NSNumber)?.doubleValue ?? 0,
                                callerName: text(o, "callerName", 80), callerNumber: text(o, "callerNumber", 40),
                                seconds: int(o, "seconds"), heard: text(o, "status", 20) == "saved")
        }
    }

    static func ringGroups(_ v: Any?) -> [PbxRingGroup] {
        list(v, 200).map { g in
            PbxRingGroup(id: text(g, "uuid", 36), name: text(g, "name", 80), ext: text(g, "extension", 32), strategy: text(g, "strategy", 40),
                         enabled: bool(g, "enabled", true),
                         destinations: list(g["destinations"], 100).map {
                             PbxDestination(number: text($0, "number", 40), delay: int($0, "delay"), timeout: int($0, "timeout"), enabled: bool($0, "enabled", true))
                         })
        }
    }

    static func queues(_ v: Any?) -> [PbxQueue] {
        list(v, 100).map { q in
            PbxQueue(id: text(q, "uuid", 36), name: text(q, "name", 80), ext: text(q, "extension", 32), strategy: text(q, "strategy", 40),
                     waiting: (q["waiting"] as? NSNumber)?.intValue,
                     agents: list(q["agents"], 200).map {
                         PbxAgent(id: text($0, "uuid", 36), name: text($0, "name", 80), number: text($0, "id", 32), status: text($0, "status", 24), mine: bool($0, "mine"))
                     })
        }
    }

    /// A desk is an extension or phone number: digits, and * for feature codes.
    /// The same rule the PBX applies: starts with a letter or number, up to 40 characters.
    static func validRoom(_ room: String) -> Bool {
        room.trimmingCharacters(in: .whitespaces)
            .range(of: "^[\\p{L}\\p{N}][\\p{L}\\p{N} _-]{0,39}$", options: .regularExpression) != nil
    }

    /// The name without its extension: "Sam · 1005" is shown as "Sam".
    static func meetingBaseName(_ name: String) -> String {
        (name.components(separatedBy: " · ").first ?? name).trimmingCharacters(in: .whitespaces)
    }

    /// Up to two capital letters for an avatar: "Sarah Ndion" is SN, "meet1005" is ME.
    static func meetingInitials(_ name: String) -> String {
        let words = meetingBaseName(name).split(whereSeparator: \.isWhitespace)
        let letters = words.count > 1 ? String(words[0].prefix(1)) + String(words[1].prefix(1)) : String((words.first ?? "").prefix(2))
        return letters.isEmpty ? "?" : letters.uppercased()
    }

    /// The longest chat message, in characters.
    static let chatMax = 500

    /// A message ready to send: trimmed and cut to the limit, or nil when there is nothing to say.
    static func chatText(_ raw: String) -> String? {
        let text = String(raw.trimmingCharacters(in: .whitespacesAndNewlines).prefix(chatMax))
        return text.isEmpty ? nil : text
    }

    /// What arrived on the chat channel, or nil when it is empty or not text.
    static func chatReceived(_ data: Data) -> String? {
        String(data: data, encoding: .utf8).flatMap(chatText)
    }

    /// The longest announced name, in characters.
    static let nameMax = 60

    /// A name ready to announce: trimmed and cut to the limit, or nil when it is empty.
    static func nameText(_ raw: String) -> String? {
        let text = String(raw.trimmingCharacters(in: .whitespacesAndNewlines).prefix(nameMax))
        return text.isEmpty ? nil : text
    }

    /// What arrived on the name channel, or nil when it is empty or not text.
    static func nameReceived(_ data: Data) -> String? {
        String(data: data, encoding: .utf8).flatMap(nameText)
    }

    /// The name to show: the announced one, else the participant's own, without its extension.
    static func shownName(_ announced: String?, own: String) -> String {
        let base = meetingBaseName(announced ?? "")
        return base.isEmpty ? meetingBaseName(own) : base
    }

    /// What arrived on the hand channel: true for a raised hand, false for a lowered one, nil for anything else.
    static func handReceived(_ data: Data) -> Bool? {
        guard data.count == 1 else { return nil }
        switch data[0] {
        case 0x31: return true
        case 0x30: return false
        default: return nil
        }
    }

    /// The longest private note, in characters.
    static let notesMax = 20000

    /// Where a room's private notes are kept: the same name rule the PBX uses for the room.
    static func notesKey(_ room: String) -> String {
        "yeyofone.meeting.notes." + room.trimmingCharacters(in: .whitespaces).lowercased()
    }

    /// Notes cut to the limit.
    static func clipNotes(_ text: String) -> String { String(text.prefix(notesMax)) }

    /// 04:25 for 265 seconds, 1:02:03 after an hour.
    static func meetingClock(_ seconds: Int) -> String {
        let s = max(seconds, 0)
        func two(_ n: Int) -> String { n < 10 ? "0\(n)" : "\(n)" }
        return s >= 3600 ? "\(s / 3600):\(two(s / 60 % 60)):\(two(s % 60))" : "\(two(s / 60 % 60)):\(two(s % 60))"
    }

    /// The add-on's meeting pass; the meeting server must be reached over TLS.
    static func meetingPass(_ v: Any?) -> (url: String, token: String)? {
        guard let o = v as? [String: Any], let url = o["url"] as? String, let token = o["token"] as? String,
              let parsed = URL(string: url), parsed.scheme == "wss", parsed.host != nil,
              token.count <= 4096, token.filter({ $0 == "." }).count == 2 else { return nil }
        return (url, token)
    }

    static func validDesk(_ desk: String, own: String = "") -> Bool {
        desk != own && desk.range(of: "^[*0-9]{2,32}$", options: .regularExpression) != nil
    }

    static func hotDesk(_ v: Any?) -> [PbxHotDesk] {
        list(v, 50).map { e in
            PbxHotDesk(extension_: text(e, "extension", 32), signedIn: bool(e, "signedIn"),
                       desks: list(e["destinations"], 10).map { text($0, "number", 40) }.filter { !$0.isEmpty })
        }
    }

    static func faxes(_ v: Any?) -> [PbxFaxBox] {
        list(v, 100).map { f in
            PbxFaxBox(id: text(f, "uuid", 36), name: text(f, "name", 80), ext: text(f, "extension", 32),
                      files: list(f["files"], 100).map {
                          PbxFaxFile(id: text($0, "uuid", 36), sent: text($0, "direction", 10) == "sent", type: text($0, "type", 8),
                                     remote: text($0, "remote", 80), epoch: ($0["epoch"] as? NSNumber)?.doubleValue ?? 0, read: bool($0, "read"))
                      })
        }
    }
}

// MARK: Client

enum PbxClient {
    private static let urlKey = "pbx.addon.url"
    private static let keychainService = "com.yeyofone.app.pbx-api-key"

    static var savedURL: String { UserDefaults.standard.string(forKey: urlKey) ?? "" }
    static var configured: Bool { !savedURL.isEmpty && storedKey() != nil }

    /// Checks the address and key against the PBX and keeps them only if it accepts them.
    static func connect(address: String, key: String) async -> Result<Any, PbxError> {
        guard let endpoint = PbxParse.endpoint(address) else { return .failure(.notConfigured) }
        let key = key.trimmingCharacters(in: .whitespacesAndNewlines)
        guard PbxParse.validKey(key) else { return .failure(.keyRejected) }
        let result = await send(endpoint, key: key, params: ["action": "me"])
        if case .success = result.reply {
            guard storeKey(key) else { return .failure(.failed) }
            UserDefaults.standard.set(endpoint.absoluteString, forKey: urlKey)
        }
        return result.reply
    }

    static func disconnect() {
        SecItemDelete(keyQuery() as CFDictionary)
        UserDefaults.standard.removeObject(forKey: urlKey)
        clearCache()
    }

    static func call(_ action: String, _ params: [String: String] = [:]) async -> Result<Any, PbxError> {
        guard let endpoint = PbxParse.endpoint(savedURL), let key = storedKey() else { return .failure(.notConfigured) }
        return await send(endpoint, key: key, params: params.merging(["action": action]) { $1 }).reply
    }

    /// A voicemail's audio, saved to the caches folder; nil if it couldn't be fetched.
    static func voicemailAudio(_ uuid: String) async -> URL? {
        await binary(action: "voicemail_audio", uuid: uuid, folder: "pbx-voicemail") { bytes in
            if bytes.starts(with: Array("RIFF".utf8)) { return "wav" }
            if bytes.starts(with: Array("ID3".utf8)) || bytes.first == 0xFF { return "mp3" }
            return nil
        }
    }

    /// A fax as a PDF or TIFF, saved to the caches folder (for sharing); nil if it couldn't be fetched.
    static func faxFile(_ uuid: String) async -> URL? {
        await binary(action: "fax_file", uuid: uuid, folder: "pbx-fax") { bytes in
            if bytes.starts(with: Array("%PDF".utf8)) { return "pdf" }
            if bytes.starts(with: Array("II".utf8)) || bytes.starts(with: Array("MM".utf8)) { return "tif" }
            return nil
        }
    }

    static func clearCache() {
        for folder in ["pbx-voicemail", "pbx-fax"] { try? FileManager.default.removeItem(at: cacheFolder(folder)) }
    }

    // MARK: Plumbing

    private static func cacheFolder(_ name: String) -> URL {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent(name, isDirectory: true)
    }

    private static func binary(action: String, uuid: String, folder: String, kind: ([UInt8]) -> String?) async -> URL? {
        guard PbxParse.isUUID(uuid), let endpoint = PbxParse.endpoint(savedURL), let key = storedKey() else { return nil }
        let result = await send(endpoint, key: key, params: ["action": action, "uuid": uuid], maxBytes: 50 * 1024 * 1024)
        guard result.status == 200, result.data.count > 8, let ext = kind(Array(result.data.prefix(4))) else { return nil }
        let dir = cacheFolder(folder)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let file = dir.appendingPathComponent("\(uuid).\(ext)")
        return (try? result.data.write(to: file, options: [.atomic, .completeFileProtection])) == nil ? nil : file
    }

    private struct Sent { let status: Int; let data: Data; let reply: Result<Any, PbxError> }

    /// Never follows redirects: FusionPBX redirects to its login page when the key is wrong.
    private final class NoRedirect: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
    }

    private static func send(_ endpoint: URL, key: String, params: [String: String], maxBytes: Int = 2 * 1024 * 1024) async -> Sent {
        var request = URLRequest(url: endpoint, timeoutInterval: 15)
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        var allowed = CharacterSet.alphanumerics; allowed.insert(charactersIn: "-._~")
        request.httpBody = Data(params.merging(["key": key]) { $1 }
            .map { "\($0.key.addingPercentEncoding(withAllowedCharacters: allowed) ?? "")=\($0.value.addingPercentEncoding(withAllowedCharacters: allowed) ?? "")" }
            .joined(separator: "&").utf8)
        let session = URLSession(configuration: .ephemeral, delegate: NoRedirect(), delegateQueue: nil)
        defer { session.finishTasksAndInvalidate() }
        guard let (data, response) = try? await session.data(for: request), let http = response as? HTTPURLResponse else {
            return Sent(status: 0, data: Data(), reply: .failure(.unreachable))
        }
        if (300..<400).contains(http.statusCode) || data.count > maxBytes {
            return Sent(status: http.statusCode, data: Data(), reply: .failure((300..<400).contains(http.statusCode) ? .keyRejected : .failed))
        }
        return Sent(status: http.statusCode, data: data, reply: PbxParse.reply(status: http.statusCode, body: data))
    }

    private static func keyQuery() -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: keychainService, kSecAttrAccount as String: "api-key"]
    }

    private static func storedKey() -> String? {
        var query = keyQuery()
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess, let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    private static func storeKey(_ key: String) -> Bool {
        SecItemDelete(keyQuery() as CFDictionary)
        var insert = keyQuery()
        insert[kSecValueData as String] = Data(key.utf8)
        insert[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        return SecItemAdd(insert as CFDictionary, nil) == errSecSuccess
    }
}
