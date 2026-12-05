import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/SavedRecording.swift tests/SavedRecordingTests.swift -o /tmp/yf-recording-tests
@main enum SavedRecordingTests {
    static func main() throws {
        // Titles drop the time stamp the app adds; the date is shown separately.
        precondition(SavedRecording.title(fromFileName: "Noah-Anderson-20261205-171600") == "Noah Anderson")
        precondition(SavedRecording.title(fromFileName: "1005-20261205-171600") == "1005")
        precondition(SavedRecording.title(fromFileName: "team_call") == "team call")
        precondition(SavedRecording.title(fromFileName: "20261205-171600") == "20261205 171600")

        // New files: safe characters only, and the title reads back the caller.
        let folder = FileManager.default.temporaryDirectory.appending(path: "yf-recordings-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let date = ISO8601DateFormatter().date(from: "2026-12-05T17:16:00Z")!
        let file = SavedRecording.newFile(for: "Noah Anderson / Sales", at: date, in: folder)
        precondition(file.pathExtension == "wav")
        precondition(file.lastPathComponent.hasPrefix("Noah-Anderson-Sales-20261205-"))
        precondition(SavedRecording.title(fromFileName: file.deletingPathExtension().lastPathComponent) == "Noah Anderson Sales")
        precondition(SavedRecording.newFile(for: "  ", at: date, in: folder).lastPathComponent.hasPrefix("call-"))

        // Listing: playable files only, newest first; survives a "relaunch" (fresh listing).
        let older = folder.appending(path: "A-20261204-100000.wav")
        let newer = folder.appending(path: "B-20261205-100000.wav")
        try Data(count: 44).write(to: older)
        try Data(count: 44).write(to: newer)
        try Data("notes".utf8).write(to: folder.appending(path: "notes.txt"))
        try FileManager.default.setAttributes([.modificationDate: date.addingTimeInterval(-86_400)], ofItemAtPath: older.path)
        try FileManager.default.setAttributes([.modificationDate: date], ofItemAtPath: newer.path)
        let listed = SavedRecording.all(in: folder)
        precondition(listed.map(\.title) == ["B", "A"], "\(listed.map(\.title))")
        precondition(listed.allSatisfy { $0.bytes == 44 })

        // The engine's per-side files are part of their recording: not listed, counted in its size.
        let mixed = folder.appending(path: "C-20261205-120000.wav")
        try Data(count: 100).write(to: mixed)
        try Data(count: 40).write(to: folder.appending(path: "C-20261205-120000.you.wav"))
        try Data(count: 60).write(to: folder.appending(path: "C-20261205-120000.them.wav"))
        try FileManager.default.setAttributes([.modificationDate: date.addingTimeInterval(60)], ofItemAtPath: mixed.path)
        let withSides = SavedRecording.all(in: folder)
        precondition(withSides.map(\.title) == ["C", "B", "A"], "\(withSides.map(\.title))")
        precondition(withSides[0].bytes == 200)
        // Deleting it removes the per-side files too.
        precondition(withSides[0].delete())
        let left = (try FileManager.default.contentsOfDirectory(atPath: folder.path)).filter { $0.hasPrefix("C-") }
        precondition(left.isEmpty, "\(left)")

        // Delete removes the file, and deleting a file that is already gone still counts as done.
        precondition(listed[0].delete())
        precondition(listed[0].delete())
        precondition(SavedRecording.all(in: folder).map(\.title) == ["A"])
        print("SavedRecordingTests passed")
    }
}
