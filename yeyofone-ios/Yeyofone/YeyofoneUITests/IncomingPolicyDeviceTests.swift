//
//  IncomingPolicyDeviceTests.swift
//  YeyofoneUITests
//
//  Drives the M06 incoming-call checks on a physical iPhone while another phone calls it:
//  sets Settings › Incoming Calls switches, restarts the app, then watches for the system
//  incoming-call UI and reads Recents. It needs the device's registered account and a caller,
//  so it skips unless TEST_RUNNER_YF_M06_PREFS is set, e.g.
//
//    TEST_RUNNER_YF_M06_PREFS="Allow Incoming Calls=1,Do Not Disturb=1" TEST_RUNNER_YF_M06_WAIT=60 \
//    xcodebuild test -scheme Yeyofone -only-testing:YeyofoneUITests/IncomingPolicyDeviceTests ...
//
//  Progress lines start with "M06 " so a script can wait for "M06 READY" before calling.
//

import XCTest

final class IncomingPolicyDeviceTests: XCTestCase {
    private var app: XCUIApplication!
    private var environment: [String: String] { ProcessInfo.processInfo.environment }

    func testApplyPreferencesThenObserveIncomingCall() throws {
        guard let spec = environment["YF_M06_PREFS"] else {
            throw XCTSkip("Set YF_M06_PREFS to drive the M06 device checks.")
        }
        continueAfterFailure = true
        let wait = TimeInterval(environment["YF_M06_WAIT"] ?? "60") ?? 60
        let wanted = Self.parse(spec)
        app = XCUIApplication()
        // Extra launch arguments for every launch, e.g. YF_LAUNCH_ARGS="-YFEngineLog".
        if let extra = environment["YF_LAUNCH_ARGS"] { app.launchArguments += extra.split(separator: " ").map(String.init) }

        // Set the switches, then restart the app and read them back.
        app.launch()
        openIncomingSettings()
        for (title, on) in wanted { set(title, on) }
        app.terminate()
        app.launch()
        openIncomingSettings()
        for title in wanted.keys.sorted() {
            print("M06 PREF \(title)=\(value(title) ?? "missing")")
        }
        attach("settings-after-restart")
        // Restart once more so the app sits on its home screen, registered, when the call comes.
        app.terminate()
        app.launch()
        _ = app.buttons["Calls"].waitForExistence(timeout: 15)
        // Optional busy step (YF_M06_BUSY=1): be on a call to the echo test before the call comes.
        let busy = environment["YF_M06_BUSY"] == "1"
        if busy {
            app.buttons["Keypad"].tap()
            for key in "*9196" { app.buttons[String(key)].tap() }
            app.buttons["Call"].tap()
            XCTAssertTrue(app.buttons["Hang up"].waitForExistence(timeout: 20), "Echo call connected")
            Thread.sleep(forTimeInterval: 3)
            print("M06 BUSY on *9196 \(Date())")
        }
        print("M06 READY \(Date())")

        // Watch for the system incoming-call UI (CallKit) or the app's own call screen (Auto Answer).
        let deadline = Date().addingTimeInterval(wait)
        var rang = false, inCall = false
        while Date() < deadline {
            if systemIncomingCallShown() { rang = true; print("M06 RANG \(Date())"); attach("ringing"); break }
            if !busy, app.buttons["Hang up"].exists { inCall = true; print("M06 IN_CALL \(Date())"); attach("in-call"); break }
            Thread.sleep(forTimeInterval: 0.5)
        }
        if !rang && !inCall { print("M06 NO_RING_OR_CALL within \(Int(wait))s") }
        if rang {
            // Let it ring a few seconds so the caller can see it, then decline it from the system UI.
            Thread.sleep(forTimeInterval: 4)
            declineSystemCall()
        }
        if busy {
            // End the echo call.
            app.activate()
            if app.buttons["Hang up"].waitForExistence(timeout: 3) { app.buttons["Hang up"].tap() }
        }
        if inCall {
            // Auto Answer: stay connected briefly, then hang up.
            Thread.sleep(forTimeInterval: 6)
            if app.buttons["Hang up"].exists { app.buttons["Hang up"].tap() }
        }
        Thread.sleep(forTimeInterval: 3)

        // Report the newest Recents entries.
        app.activate()
        if app.buttons["Close"].waitForExistence(timeout: 2) { app.buttons["Close"].tap() }
        app.buttons["Calls"].tap()
        let rows = app.staticTexts.allElementsBoundByIndex.map(\.label)
            .filter { $0.contains("•") }.prefix(3)
        for row in rows { print("M06 RECENT \(row)") }
        attach("recents")
    }

    // MARK: Helpers

    private static func parse(_ spec: String) -> [String: Bool] {
        var result: [String: Bool] = [:]
        for pair in spec.split(separator: ",") {
            let parts = pair.split(separator: "=", maxSplits: 1).map { $0.trimmingCharacters(in: .whitespaces) }
            if parts.count == 2 { result[parts[0]] = parts[1] == "1" || parts[1].lowercased() == "on" }
        }
        return result
    }

    private func openIncomingSettings() {
        XCTAssertTrue(app.buttons["Settings"].waitForExistence(timeout: 15), "Settings tab")
        app.buttons["Settings"].tap()
        let entry = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Incoming Calls'")).firstMatch
        XCTAssertTrue(entry.waitForExistence(timeout: 5), "Incoming Calls entry")
        entry.tap()
        XCTAssertTrue(app.switches.firstMatch.waitForExistence(timeout: 5), "Incoming Calls switches")
    }

    private func toggle(_ title: String) -> XCUIElement {
        let element = app.switches[title]
        if !element.exists { app.swipeUp() }
        return element
    }

    private func value(_ title: String) -> String? {
        let element = toggle(title)
        guard element.exists else { return nil }
        return (element.value as? String) == "1" ? "on" : "off"
    }

    private func set(_ title: String, _ on: Bool) {
        let element = toggle(title)
        XCTAssertTrue(element.exists, "Switch \(title)")
        guard element.exists, ((element.value as? String) == "1") != on else { return }
        // Tap the switch itself; the row's centre is the label.
        element.switches.firstMatch.exists ? element.switches.firstMatch.tap() : element.tap()
        let now = (element.value as? String) == "1"
        if now != on { element.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.5)).tap() }
    }

    private var callUIApps: [XCUIApplication] {
        [XCUIApplication(bundleIdentifier: "com.apple.springboard"), XCUIApplication(bundleIdentifier: "com.apple.InCallService")]
    }

    private func systemIncomingCallShown() -> Bool {
        let labels = NSPredicate(format: "label IN {'Accept', 'Decline', 'Answer', 'slide to answer', 'Hold & Accept', 'End & Accept'}")
        // Query only apps that are running; asking a stopped one for its UI fails the test.
        return callUIApps.contains { target in
            guard target.state == .runningForeground || target.state == .runningBackground else { return false }
            return target.buttons.matching(labels).firstMatch.exists || target.sliders.matching(labels).firstMatch.exists
        }
    }

    private func declineSystemCall() {
        for target in callUIApps where target.state == .runningForeground || target.state == .runningBackground {
            let decline = target.buttons["Decline"]
            if decline.exists { decline.tap(); return }
        }
    }

    private func attach(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
