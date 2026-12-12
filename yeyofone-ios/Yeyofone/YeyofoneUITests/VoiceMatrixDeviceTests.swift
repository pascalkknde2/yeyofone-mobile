//
//  VoiceMatrixDeviceTests.swift
//  YeyofoneUITests
//
//  Drives the M19 voice smoke matrix on a physical iPhone while another phone calls it. Each test
//  runs only when TEST_RUNNER_YF_M19 names it (otherwise it skips), and prints "M19 <STEP>" lines
//  so a script driving the caller can act at the right moment:
//
//    TEST_RUNNER_YF_M19=answer xcodebuild test-without-building -scheme Yeyofone \
//      -only-testing:YeyofoneUITests/VoiceMatrixDeviceTests/testAnswerFromBackgroundThenRemoteHangup ...
//

import XCTest

final class VoiceMatrixDeviceTests: XCTestCase {
    private var app: XCUIApplication!
    private var environment: [String: String] { ProcessInfo.processInfo.environment }

    private func start(_ scenario: String) throws {
        guard environment["YF_M19"] == scenario else { throw XCTSkip("Set YF_M19=\(scenario) to run this device check.") }
        continueAfterFailure = true
        app = XCUIApplication()
        // Extra launch arguments, e.g. YF_LAUNCH_ARGS="-YFEngineLog" to capture the engine log.
        if let extra = environment["YF_LAUNCH_ARGS"] { app.launchArguments += extra.split(separator: " ").map(String.init) }
        app.launch()
        XCTAssertTrue(app.buttons["Calls"].waitForExistence(timeout: 20), "App ready")
        Thread.sleep(forTimeInterval: 3) // let the account register
    }

    /// Incoming call while the app is in the background: answer from the CallKit UI; the caller hangs up.
    func testAnswerFromBackgroundThenRemoteHangup() throws {
        try start("answer")
        XCUIDevice.shared.press(.home)
        step("READY")
        guard waitForCallUI(timeout: 30) else { return step("NO_RING") }
        step("RANG")
        attach("ringing")
        tapCallButton(["Accept", "Answer"])
        step("ACCEPTED")
        attach("answered")
        // The caller hangs up after ACCEPTED; give it time, then read the result.
        Thread.sleep(forTimeInterval: 15)
        reportRecents()
    }

    /// Incoming call declined from the CallKit UI.
    func testDecline() throws {
        try start("decline")
        XCUIDevice.shared.press(.home)
        step("READY")
        guard waitForCallUI(timeout: 30) else { return step("NO_RING") }
        step("RANG")
        Thread.sleep(forTimeInterval: 3)
        tapCallButton(["Decline"])
        step("DECLINED")
        Thread.sleep(forTimeInterval: 3)
        step(callUIShown() ? "STILL_RINGING" : "RING_STOPPED")
        reportRecents()
    }

    /// The caller hangs up while the iPhone rings: the CallKit UI must go away and the call show as missed.
    func testCallerCancels() throws {
        try start("cancel")
        // Foreground: without PushKit (M04) a suspended app may not receive the INVITE at all.
        step("READY")
        guard waitForCallUI(timeout: 30) else { return step("NO_RING") }
        step("RANG")
        let deadline = Date().addingTimeInterval(25)
        while Date() < deadline, callUIShown() { Thread.sleep(forTimeInterval: 0.5) }
        step(callUIShown() ? "STILL_RINGING" : "RING_STOPPED")
        reportRecents()
    }

    /// Call waiting during a call to the echo test: hold & accept, swap both ways, the waiting caller hangs
    /// up (the held call carries on), then a second waiting call is declined.
    func testCallWaiting() throws {
        try start("waiting")
        app.buttons["Keypad"].tap()
        for key in "*9196" { app.buttons[String(key)].tap() }
        app.buttons["Call"].tap()
        XCTAssertTrue(app.buttons["Hang up"].waitForExistence(timeout: 20), "Echo call connected")
        Thread.sleep(forTimeInterval: 3)
        step("READY")

        guard waitForCallUI(timeout: 30) else { return step("NO_WAITING_UI") }
        step("WAITING_SHOWN")
        attach("waiting")
        tapCallButton(["Hold & Accept", "Accept", "Answer"])
        step("HELD_ACCEPTED")
        app.activate()
        let swap = app.buttons["Swap"]
        step(swap.waitForExistence(timeout: 10) ? "HOLD_BANNER_SHOWN" : "NO_HOLD_BANNER")
        attach("held")
        if swap.exists {
            swap.tap(); Thread.sleep(forTimeInterval: 3); step("SWAPPED"); attach("swapped")
            swap.tap(); Thread.sleep(forTimeInterval: 3); step("SWAPPED_BACK")
        }
        // The caller (now the active call) hangs up; the held echo call should come back.
        step("READY_REMOTE_HANGUP")
        let deadline = Date().addingTimeInterval(20)
        while Date() < deadline, swap.exists { Thread.sleep(forTimeInterval: 0.5) }
        let echoStillUp = app.buttons["Hang up"].exists
        step(!swap.exists && echoStillUp ? "REMOTE_HANGUP_HELD_CALL_REMAINS" : "REMOTE_HANGUP_UNEXPECTED")
        attach("after-remote-hangup")
        // Resume the echo call if it came back on hold.
        if app.buttons["Resume"].exists { app.buttons["Resume"].tap() }

        step("READY_SECOND_WAITING")
        guard waitForCallUI(timeout: 30) else { return step("NO_SECOND_WAITING_UI") }
        tapCallButton(["Decline"])
        step("WAITING_DECLINED")
        Thread.sleep(forTimeInterval: 3)
        app.activate()
        step(app.buttons["Hang up"].exists ? "ECHO_CONTINUES" : "ECHO_LOST")
        attach("after-decline")
        if app.buttons["Hang up"].exists { app.buttons["Hang up"].tap() }
        reportRecents()
    }

    /// Incoming call on a locked iPhone: answer on the lock screen; the caller hangs up.
    func testLockedAnswer() throws {
        try start("locked")
        XCUIDevice.shared.press(.home)
        XCUIDevice.shared.perform(NSSelectorFromString("pressLockButton"))
        Thread.sleep(forTimeInterval: 2)
        step("READY")
        guard waitForCallUI(timeout: 30) else { return step("NO_RING") }
        step("RANG")
        attach("locked-ringing")
        guard answerOnLockScreen() else { attach("locked-not-answered"); return step("ANSWER_FAILED") }
        step("ACCEPTED")
        attach("locked-answered")
        Thread.sleep(forTimeInterval: 15)
        step("DONE")
    }

    /// Bluetooth headset (connect it to the iPhone first): the call routes to it, the in-call picker
    /// switches outputs, and when the headset goes away mid-call the route falls back with the call up.
    func testHeadsetRouting() throws {
        try start("headset")
        app.buttons["Keypad"].tap()
        for key in "*9196" { app.buttons[String(key)].tap() }
        app.buttons["Call"].tap()
        XCTAssertTrue(app.buttons["Hang up"].waitForExistence(timeout: 20), "Echo call connected")
        Thread.sleep(forTimeInterval: 4)
        app.buttons["More"].tap()
        step("ROUTE_AT_START \(outputRoute())")
        attach("options")
        guard app.staticTexts["Output device"].exists else { return step("NO_OUTPUT_PICKER (one route only)") }
        for choice in ["Speaker", "Earpiece", "Bluetooth"] {
            app.staticTexts["Output device"].tap()
            let sheet = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", choice)).firstMatch
            guard sheet.waitForExistence(timeout: 5) else { step("NO_CHOICE \(choice)"); continue }
            if choice == "Speaker" {
                let options = app.buttons.allElementsBoundByIndex.map(\.label)
                    .filter { label in ["Earpiece", "Speaker", "Bluetooth"].contains { label.hasPrefix($0) } }
                step("PICKER_OPTIONS \(options.joined(separator: " | "))")
            }
            sheet.tap()
            Thread.sleep(forTimeInterval: 3)
            step("CHOSE \(choice) -> \(outputRoute())")
        }
        step("READY_DISCONNECT")
        let deadline = Date().addingTimeInterval(180)
        var route = outputRoute()
        while Date() < deadline, route.hasPrefix("Bluetooth") {
            Thread.sleep(forTimeInterval: 1)
            route = outputRoute()
        }
        step("ROUTE_AFTER_DISCONNECT \(route)")
        attach("after-disconnect")
        if app.buttons["Back"].exists { app.buttons["Back"].tap() }
        step(app.buttons["Hang up"].waitForExistence(timeout: 3) ? "CALL_STILL_UP" : "CALL_DROPPED")
        Thread.sleep(forTimeInterval: 3)
        if app.buttons["Hang up"].exists { app.buttons["Hang up"].tap() }
    }

    /// The Output device row's subtitle on the call options page.
    private func outputRoute() -> String {
        let labels = app.staticTexts.allElementsBoundByIndex.map(\.label)
        guard let index = labels.firstIndex(of: "Output device"), index + 1 < labels.count else { return "unknown" }
        return labels[index + 1]
    }

    // MARK: Helpers

    private func step(_ name: String) { print("M19 \(name) \(Date())") }

    private var callUIApps: [XCUIApplication] {
        [XCUIApplication(bundleIdentifier: "com.apple.InCallService"), XCUIApplication(bundleIdentifier: "com.apple.springboard")]
    }

    private var running: [XCUIApplication] {
        callUIApps.filter { $0.state == .runningForeground || $0.state == .runningBackground }
    }

    private let callLabels = NSPredicate(format: "label IN {'Accept', 'Decline', 'Answer', 'slide to answer', 'Hold & Accept', 'End & Accept'}")

    private func callUIShown() -> Bool {
        running.contains { $0.buttons.matching(callLabels).firstMatch.exists || $0.sliders.matching(callLabels).firstMatch.exists }
    }

    private func waitForCallUI(timeout: TimeInterval) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if callUIShown() { return true }
            Thread.sleep(forTimeInterval: 0.5)
        }
        return false
    }

    private func tapCallButton(_ labels: [String]) {
        for label in labels {
            for target in running where target.buttons[label].exists {
                target.buttons[label].tap()
                return
            }
        }
        XCTFail("No call button among \(labels)")
    }

    /// The locked-screen CallKit UI answers with a "slide to answer" control that isn't exposed as a slider.
    private func answerOnLockScreen() -> Bool {
        let slide = NSPredicate(format: "label ==[c] 'slide to answer'")
        for target in running {
            let control = target.descendants(matching: .any).matching(slide).firstMatch
            if control.exists {
                control.coordinate(withNormalizedOffset: CGVector(dx: 0.05, dy: 0.5))
                    .press(forDuration: 0.2, thenDragTo: control.coordinate(withNormalizedOffset: CGVector(dx: 1.0, dy: 0.5)))
                return waitForCallUIToClose()
            }
        }
        // Fall back to the slider's position on the full-screen call UI.
        if let target = running.first {
            target.coordinate(withNormalizedOffset: CGVector(dx: 0.19, dy: 0.862))
                .press(forDuration: 0.2, thenDragTo: target.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.862)))
        }
        return waitForCallUIToClose()
    }

    private func waitForCallUIToClose(timeout: TimeInterval = 5) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if !callUIShown() { return true }
            Thread.sleep(forTimeInterval: 0.3)
        }
        return false
    }

    private func reportRecents() {
        app.activate()
        if app.buttons["Close"].waitForExistence(timeout: 2) { app.buttons["Close"].tap() }
        if app.buttons["Calls"].waitForExistence(timeout: 5) { app.buttons["Calls"].tap() }
        Thread.sleep(forTimeInterval: 1)
        for row in app.staticTexts.allElementsBoundByIndex.map(\.label).filter({ $0.contains("•") }).prefix(3) {
            print("M19 RECENT \(row)")
        }
        attach("recents")
    }

    private func attach(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
