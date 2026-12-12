//
//  NetworkChangeDeviceTests.swift
//  YeyofoneUITests
//
//  Drives the M08 network-change checks on a physical iPhone connected by USB (turning Wi-Fi off
//  would otherwise cut Xcode's connection). Wi-Fi is switched from Control Center; the engine log
//  (-YFEngineLog, Documents/pjsip.log) is pulled afterwards to see the re-registration and
//  re-INVITE. Each test runs only when TEST_RUNNER_YF_M08 names it, and prints "M08 <STEP>" lines.
//

import XCTest

final class NetworkChangeDeviceTests: XCTestCase {
    private var app: XCUIApplication!
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    private func start(_ scenario: String) throws {
        guard ProcessInfo.processInfo.environment["YF_M08"] == scenario else {
            throw XCTSkip("Set YF_M08=\(scenario) to run this device check.")
        }
        continueAfterFailure = true
        app = XCUIApplication()
        app.launchArguments += ["-YFEngineLog"]
        app.launch()
        XCTAssertTrue(app.buttons["Calls"].waitForExistence(timeout: 20), "App ready")
        Thread.sleep(forTimeInterval: 5) // registered on Wi-Fi
        setWiFi(on: true)
        Thread.sleep(forTimeInterval: 5)
    }

    /// Idle: Wi-Fi off (cellular takes over), then back on. The log shows whether the account
    /// re-registers each time.
    func testIdleWiFiOffThenOn() throws {
        try start("idle")
        step("WIFI_OFF"); setWiFi(on: false)
        Thread.sleep(forTimeInterval: 40)
        step("WIFI_ON"); setWiFi(on: true)
        Thread.sleep(forTimeInterval: 30)
        step("DONE")
    }

    /// During a call to the echo test: Wi-Fi drops for 12 s and comes back. The call should be
    /// re-INVITEd and stay up.
    func testCallSurvivesWiFiDropAndReturn() throws {
        try start("call")
        app.activate()
        app.buttons["Keypad"].tap()
        for key in "*9196" { app.buttons[String(key)].tap() }
        app.buttons["Call"].tap()
        XCTAssertTrue(app.buttons["Hang up"].waitForExistence(timeout: 20), "Echo call connected")
        Thread.sleep(forTimeInterval: 5)
        step("CALL_UP")
        step("WIFI_OFF"); setWiFi(on: false)
        Thread.sleep(forTimeInterval: 12)
        step("WIFI_ON"); setWiFi(on: true)
        Thread.sleep(forTimeInterval: 20)
        app.activate()
        let alive = app.buttons["Hang up"].exists
        step(alive ? "CALL_STILL_UP" : "CALL_DROPPED")
        attach("after-wifi-return")
        if alive {
            Thread.sleep(forTimeInterval: 5)
            app.buttons["Hang up"].tap()
            step("HUNG_UP")
        }
    }

    // MARK: Helpers

    private func step(_ name: String) { print("M08 \(name) \(Date())") }

    /// Sets Wi-Fi in the Settings app (Control Center's tile doesn't expose its state), then returns
    /// to YeyoFone. Turning it off there really turns Wi-Fi off rather than only disconnecting.
    private func setWiFi(on: Bool) {
        let settings = XCUIApplication(bundleIdentifier: "com.apple.Preferences")
        settings.launch()
        let entry = settings.staticTexts["Wi-Fi"].firstMatch
        XCTAssertTrue(entry.waitForExistence(timeout: 10), "Settings › Wi-Fi")
        entry.tap()
        let toggle = settings.switches["Wi-Fi"].firstMatch
        XCTAssertTrue(toggle.waitForExistence(timeout: 10), "Wi-Fi switch")
        let isOn = (toggle.value as? String) == "1"
        print("M08 WIFI_SWITCH was=\(isOn ? "on" : "off") want=\(on ? "on" : "off")")
        // The switch element spans the row; its centre is the label, so tap the toggle at the right edge.
        if isOn != on { toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap() }
        Thread.sleep(forTimeInterval: 1)
        print("M08 WIFI_SWITCH now=\((toggle.value as? String) == "1" ? "on" : "off")")
        attach(on ? "wifi-on" : "wifi-off")
        app.activate()
    }

    private func attach(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
