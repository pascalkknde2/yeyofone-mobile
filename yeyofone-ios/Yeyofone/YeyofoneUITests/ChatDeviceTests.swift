//
//  ChatDeviceTests.swift
//  YeyofoneUITests
//
//  Drives the M11 text chat checks on a physical iPhone while another phone (driven over adb)
//  sends or receives. Each test runs only when YF_M11 names it, and prints "M11 <STEP>" lines.
//  The Chat tab only exists in Debug builds until chat is released, so build Debug.
//
//    TEST_RUNNER_YF_M11=send TEST_RUNNER_YF_M11_PEER="Pascal kankonde" TEST_RUNNER_YF_M11_TEXT="Hello" ...
//

import XCTest

final class ChatDeviceTests: XCTestCase {
    private var app: XCUIApplication!
    private var environment: [String: String] { ProcessInfo.processInfo.environment }
    private var peerName: String { environment["YF_M11_PEER"] ?? "Pascal kankonde" }
    private var text: String { environment["YF_M11_TEXT"] ?? "Hello from the iPhone" }

    private func start(_ scenario: String) throws {
        guard environment["YF_M11"] == scenario else { throw XCTSkip("Set YF_M11=\(scenario) to run this device check.") }
        continueAfterFailure = true
        app = XCUIApplication()
        app.launch()
        XCTAssertTrue(app.buttons["Chat"].waitForExistence(timeout: 20), "App ready")
        Thread.sleep(forTimeInterval: 6) // registered
        app.buttons["Chat"].tap()
    }

    /// The other phone sends a text; it appears as an unread row, then in the thread.
    func testReceive() throws {
        try start("receive")
        step("READY")
        let row = app.buttons.containing(NSPredicate(format: "label CONTAINS %@", peerName)).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 10), "Chat list row")
        let wanted = environment["YF_M11_EXPECT"] ?? "Ping from Samsung"
        let preview = app.staticTexts[wanted]
        var seen = false
        for _ in 0..<60 {
            if preview.exists { seen = true; break }
            Thread.sleep(forTimeInterval: 1)
        }
        step(seen ? "RECEIVED_IN_LIST" : "NOT_RECEIVED")
        attach("list-with-unread")
        row.tap()
        XCTAssertTrue(app.staticTexts[wanted].waitForExistence(timeout: 5), "Text in the thread")
        attach("thread")
        step("DONE")
    }

    /// Sends a text to the other phone and expects it to be confirmed delivered.
    func testSend() throws {
        try start("send")
        openThread()
        sendText(text)
        let delivered = app.images["Delivered"].firstMatch
        step(delivered.waitForExistence(timeout: 25) ? "DELIVERED" : "NOT_CONFIRMED")
        attach("after-send")
    }

    /// The other app is stopped: the text should end up "Not delivered", and after retry, delivered.
    func testOfflineThenRetry() throws {
        try start("offline")
        openThread()
        sendText(text)
        let retry = app.buttons["Not delivered, retry"].firstMatch
        let failed = retry.waitForExistence(timeout: 60)
        step(failed ? "NOT_DELIVERED" : "NO_FAILURE_SHOWN")
        attach("not-delivered")
        guard failed else { return }
        step("WAITING_FOR_PEER") // the script starts the other app now
        Thread.sleep(forTimeInterval: Double(environment["YF_M11_PEER_WAIT"] ?? "25") ?? 25)
        retry.tap()
        step(app.images["Delivered"].firstMatch.waitForExistence(timeout: 30) ? "DELIVERED_AFTER_RETRY" : "RETRY_NOT_CONFIRMED")
        attach("after-retry")
    }

    /// Texts and their status survive an app restart.
    func testPersistsAcrossRestart() throws {
        try start("persist")
        app.terminate()
        app.launch()
        XCTAssertTrue(app.buttons["Chat"].waitForExistence(timeout: 20))
        app.buttons["Chat"].tap()
        openThread()
        let wanted = environment["YF_M11_EXPECT"] ?? text
        step(app.staticTexts[wanted].waitForExistence(timeout: 5) ? "PERSISTED" : "MISSING_AFTER_RESTART")
        attach("after-restart")
    }

    // MARK: Helpers

    private func step(_ name: String) { print("M11 \(name) \(Date())") }

    private func openThread() {
        let row = app.buttons.containing(NSPredicate(format: "label CONTAINS %@", peerName)).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 10), "Chat list row for \(peerName)")
        row.tap()
    }

    private func sendText(_ value: String) {
        let field = app.textFields["Type a message…"]
        XCTAssertTrue(field.waitForExistence(timeout: 10), "Message field")
        field.tap()
        field.typeText(value)
        app.buttons["Send message"].tap()
        step("SENT_FROM_UI")
    }

    private func attach(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
