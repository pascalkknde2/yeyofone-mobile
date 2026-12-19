//
//  EncryptionDeviceTests.swift
//  YeyofoneUITests
//
//  Moves the registered account to TLS + required SRTP, then calls YF_ENC_PEER and reads the
//  call screen's encryption label. Skips unless YF_ENC_PEER is set. Prints "ENC " lines.
//

import XCTest

final class EncryptionDeviceTests: XCTestCase {
    private var environment: [String: String] { ProcessInfo.processInfo.environment }

    func testTlsSrtpCall() throws {
        let peer = try XCTUnwrap(environment["YF_ENC_PEER"], "Set YF_ENC_PEER.")
        continueAfterFailure = false
        let app = XCUIApplication()
        if let extra = environment["YF_LAUNCH_ARGS"] { app.launchArguments += extra.split(separator: " ").map(String.init) }
        app.launch()
        XCTAssertTrue(app.buttons["Settings"].waitForExistence(timeout: 20))
        app.buttons["Settings"].tap()
        let accounts = app.staticTexts["Accounts"]
        XCTAssertTrue(accounts.waitForExistence(timeout: 5))
        accounts.tap()
        sleep(1)
        let row = app.staticTexts.matching(NSPredicate(format: "label CONTAINS '1008'")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 5), "account row")
        row.tap()
        XCTAssertTrue(app.buttons["Edit account"].waitForExistence(timeout: 5))
        app.buttons["Edit account"].tap()
        let tls = app.segmentedControls.buttons["TLS"]
        for _ in 0..<6 where !tls.isHittable { app.swipeUp() }
        XCTAssertTrue(tls.waitForExistence(timeout: 5), "TLS segment")
        tls.tap()
        for _ in 0..<6 where !app.buttons["Save"].isHittable { app.swipeUp() }
        attach("editor-tls")
        app.buttons["Save"].tap()
        sleep(1)
        print("ENC SAVED \(Date())")
        // Wait for the account details to show Registered.
        app.terminate(); app.launch()
        XCTAssertTrue(app.buttons["Calls"].waitForExistence(timeout: 20))
        sleep(8)
        attach("home-after-tls")
        app.buttons["Keypad"].tap()
        sleep(2) // let the keypad finish appearing, or the first key is lost
        for key in peer { app.buttons[String(key)].tap(); usleep(250_000) }
        attach("keypad-typed")
        print("ENC READY \(Date())")
        app.buttons["Call"].tap()
        let hangUp = app.buttons["Hang up"]
        XCTAssertTrue(hangUp.waitForExistence(timeout: 20), "call screen")
        // Samsung answers during this window.
        let enc = app.staticTexts.matching(NSPredicate(format: "label == 'Encrypted' OR label == 'Not encrypted' OR label BEGINSWITH 'Call setup encrypted' OR label BEGINSWITH 'Audio encrypted'")).firstMatch
        _ = enc.waitForExistence(timeout: 40)
        sleep(4)
        print("ENC LABEL \(enc.exists ? enc.label : "none")")
        print("ENC TEXTS \(app.staticTexts.allElementsBoundByIndex.map { $0.label })")
        attach("call-screen")
        sleep(6)
        hangUp.tap()
        print("ENC DONE \(Date())")
    }

    /// Turns Auto Answer on for the account, waits for a call (YF_ENC_WAIT seconds), reads the label, hangs up,
    /// turns Auto Answer off again. Prints "ENC IN READY" when waiting.
    func testReceiveTlsSrtpCall() throws {
        _ = try XCTUnwrap(environment["YF_ENC_INCOMING"], "Set YF_ENC_INCOMING=1.")
        continueAfterFailure = false
        let wait = TimeInterval(environment["YF_ENC_WAIT"] ?? "90") ?? 90
        let app = XCUIApplication()
        if let extra = environment["YF_LAUNCH_ARGS"] { app.launchArguments += extra.split(separator: " ").map(String.init) }
        app.launch()
        XCTAssertTrue(app.buttons["Settings"].waitForExistence(timeout: 20))
        app.buttons["Settings"].tap()
        app.staticTexts["Accounts"].tap()
        let row = app.staticTexts.matching(NSPredicate(format: "label CONTAINS '1008'")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        row.tap()
        let autoAnswer = app.switches["Auto Answer"]
        for _ in 0..<4 where !autoAnswer.exists { app.swipeUp() }
        XCTAssertTrue(autoAnswer.waitForExistence(timeout: 5), "Auto Answer switch")
        if (autoAnswer.value as? String) != "1" { autoAnswer.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.5)).tap() }
        XCTAssertEqual(autoAnswer.value as? String, "1")
        defer {
            if autoAnswer.exists, (autoAnswer.value as? String) == "1" {
                autoAnswer.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.5)).tap()
            }
        }
        sleep(8)
        print("ENC IN READY \(Date())")
        let hangUp = app.buttons["Hang up"]
        guard hangUp.waitForExistence(timeout: wait) else { print("ENC IN NO_CALL"); XCTFail("no incoming call"); return }
        let enc = app.staticTexts.matching(NSPredicate(format: "label == 'Encrypted' OR label == 'Not encrypted' OR label BEGINSWITH 'Call setup encrypted' OR label BEGINSWITH 'Audio encrypted'")).firstMatch
        _ = enc.waitForExistence(timeout: 20)
        sleep(4)
        print("ENC IN LABEL \(enc.exists ? enc.label : "none")")
        attach("incoming-call")
        sleep(6)
        if hangUp.exists { hangUp.tap() }
        print("ENC IN DONE \(Date())")
    }

    private func attach(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a)
    }
}
