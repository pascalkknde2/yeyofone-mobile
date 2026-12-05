import AVFoundation
import Foundation

/// A call recording saved in Documents/recordings. The calling engine writes both sides of the
/// call there as WAV (see `AppStore.setRecording`), and Settings › Recording Calls lists them.
struct SavedRecording: Identifiable, Equatable {
    let url: URL
    let bytes: Int64
    let date: Date
    let duration: TimeInterval

    static let folder = URL.documentsDirectory.appending(path: "recordings", directoryHint: .isDirectory)
    static let playableExtensions: Set<String> = ["wav", "m4a", "mp3"]
    /// The engine also writes each side on its own next to `<name>.wav` (for call notes):
    /// `<name>.you.wav` and `<name>.them.wav`. They belong to that recording and aren't listed.
    static let sideSuffixes = [".you.wav", ".them.wav"]

    static func isSideTrack(_ url: URL) -> Bool {
        let name = url.lastPathComponent.lowercased()
        return sideSuffixes.contains { name.hasSuffix($0) }
    }

    /// The per-side files of a recording, whether or not they exist.
    var sideTracks: [URL] {
        let base = url.deletingPathExtension().lastPathComponent
        return Self.sideSuffixes.map { url.deletingLastPathComponent().appending(path: base + $0) }
    }

    var id: URL { url }
    var title: String { Self.title(fromFileName: url.deletingPathExtension().lastPathComponent) }
    var durationText: String { String(format: "%02d:%02d", Int(duration) / 60, Int(duration) % 60) }

    /// "Noah-Anderson-20261205-171600" → "Noah Anderson"; the date is shown separately.
    static func title(fromFileName name: String) -> String {
        let who = name.replacingOccurrences(of: #"-\d{8}-\d{6}$"#, with: "", options: .regularExpression)
            .replacingOccurrences(of: "_", with: " ").replacingOccurrences(of: "-", with: " ")
            .trimmingCharacters(in: .whitespaces)
        return who.isEmpty ? name.replacingOccurrences(of: "-", with: " ") : who
    }

    /// A new file for recording a call with `remoteName`, named for them and the time.
    static func newFile(for remoteName: String, at date: Date = .now, in folder: URL = folder) -> URL {
        let who = remoteName.replacingOccurrences(of: "[^A-Za-z0-9._-]+", with: "-", options: .regularExpression)
            .trimmingCharacters(in: CharacterSet(charactersIn: "-"))
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyyMMdd-HHmmss"
        return folder.appending(path: "\(who.isEmpty ? "call" : who)-\(formatter.string(from: date)).wav")
    }

    /// Recordings in `folder`, newest first.
    static func all(in folder: URL = folder) -> [SavedRecording] {
        let files = (try? FileManager.default.contentsOfDirectory(
            at: folder, includingPropertiesForKeys: [.fileSizeKey, .contentModificationDateKey])) ?? []
        return files
            .filter { playableExtensions.contains($0.pathExtension.lowercased()) && !isSideTrack($0) }
            .map { url in
                let values = try? url.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey])
                let duration = (try? AVAudioPlayer(contentsOf: url))?.duration ?? 0
                var recording = SavedRecording(url: url, bytes: Int64(values?.fileSize ?? 0),
                                               date: values?.contentModificationDate ?? .distantPast, duration: duration)
                // Storage shown for a recording includes its per-side files.
                let sides = recording.sideTracks.compactMap { try? $0.resourceValues(forKeys: [.fileSizeKey]).fileSize }
                recording = SavedRecording(url: url, bytes: recording.bytes + Int64(sides.reduce(0, +)),
                                           date: recording.date, duration: duration)
                return recording
            }
            .sorted { $0.date > $1.date }
    }

    /// Deletes the recording and its per-side files; true when they are all gone afterwards.
    func delete() -> Bool {
        ([url] + sideTracks).allSatisfy { file in
            (try? FileManager.default.removeItem(at: file)) != nil || !FileManager.default.fileExists(atPath: file.path)
        }
    }
}
