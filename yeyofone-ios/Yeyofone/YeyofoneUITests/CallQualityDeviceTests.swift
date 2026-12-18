//
//  CallQualityDeviceTests.swift
//  YeyofoneUITests
//
//  Calls another extension from a physical iPhone and reads the call-quality signal icon's label (round trip, jitter,
//  loss). Runs only when YF_QUALITY names the number to call; the callee must answer on its own
//  (Auto Answer). Prints "QUALITY <text>" lines.
//

import XCTest

final class CallQualityDeviceTests: XCTestCase {
    func testQualityChipShowsDuringCall() throws {
        guard let number = ProcessInfo.processInfo.environment["YF_QUALITY"] else {
            throw XCTSkip("Set YF_QUALITY=<extension> to run this device check.")
        }
        continueAfterFailure = true
        let app = XCUIApplication()
        app.launch()
        XCTAssertTrue(app.buttons["Keypad"].waitForExistence(timeout: 20), "App ready")
        Thread.sleep(forTimeInterval: 6) // registered
        app.buttons["Keypad"].tap()
        for key in number { app.buttons[String(key)].tap() }
        app.buttons["Call"].tap()
        XCTAssertTrue(app.buttons["Hang up"].waitForExistence(timeout: 25), "Call connected")
        // The chip appears after the first sample, about two seconds in, and needs an RTCP report for the round trip.
        let chip = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS ' · ' AND label CONTAINS 'ms'")).firstMatch
        var seen = false
        for _ in 0..<30 {
            if chip.exists, chip.label.contains("ms") { seen = true; break }
            Thread.sleep(forTimeInterval: 1)
        }
        print("QUALITY \(seen ? chip.label : "NO_CHIP")")
        // The encryption chip shows as soon as the stream is known; a plain UDP account should read "Not encrypted".
        let protection = app.staticTexts.matching(NSPredicate(format: "label IN %@", ["Encrypted", "Not encrypted", "Call setup encrypted, audio not", "Audio encrypted, but its keys are not protected"])).firstMatch
        print("PROTECTION \(protection.waitForExistence(timeout: 10) ? protection.label : "NO_CHIP")")
        // The first RTCP sample can be off; read it again as the call goes on.
        for _ in 0..<5 {
            Thread.sleep(forTimeInterval: 4)
            if chip.exists { print("QUALITY later \(chip.label)") }
        }
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = "call-quality"
        shot.lifetime = .keepAlways
        add(shot)
        app.buttons["Hang up"].tap()
    }
}
