//
//  HotDeskDeviceTests.swift
//  YeyofoneUITests
//
//  Connects Settings › Phone system to the PBX add-on, opens the Hot desk tab, signs the user's
//  extension in at a desk and back out. Runs only when YF_PBX=1 and YF_PBX_KEY are set (pass them as
//  TEST_RUNNER_YF_PBX / TEST_RUNNER_YF_PBX_KEY). Signs out and disconnects at the end.
//

import XCTest

final class HotDeskDeviceTests: XCTestCase {
    func testHotDeskAgainstPbx() throws {
        let env = ProcessInfo.processInfo.environment
        guard env["YF_PBX"] == "1", let key = env["YF_PBX_KEY"], !key.isEmpty else { throw XCTSkip("Set YF_PBX=1 and YF_PBX_KEY to run this device check.") }
        let desk = env["YF_PBX_DESK"] ?? "1001"
        continueAfterFailure = true
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        XCTAssertTrue(app.buttons["Settings"].waitForExistence(timeout: 20), "App ready")
        app.buttons["Settings"].tap()

        let entry = app.staticTexts["Phone system"].firstMatch
        var tries = 0
        while !entry.isHittable && tries < 8 { app.swipeUp(); tries += 1 }
        entry.tap()

        if app.buttons["Disconnect"].waitForExistence(timeout: 3) { app.buttons["Disconnect"].tap() }
        let address = app.textFields["PBX address (https://…)"]
        XCTAssertTrue(address.waitForExistence(timeout: 5), "address field")
        if let current = address.value as? String, !current.isEmpty, current != "PBX address (https://…)" {
            address.tap(); address.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count))
        }
        address.tap(); address.typeText("https://sysinfos.co.uk")
        let keyField = app.secureTextFields["FusionPBX API key"]
        keyField.tap(); keyField.typeText(key)
        app.buttons["Connect"].tap()
        let connected = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Connected to'")).firstMatch.waitForExistence(timeout: 20)
        print("HD CONNECTED \(connected)")
        guard connected else { attach("connect-failed"); XCTFail("did not connect"); return }
        Thread.sleep(forTimeInterval: 3)
        attach("tabs")

        let tab = app.buttons["Hot desk"]
        print("HD TAB_EXISTS \(tab.exists) HITTABLE \(tab.isHittable) FRAME \(tab.frame)")
        tab.tap()
        Thread.sleep(forTimeInterval: 3)
        attach("hot-desk-before")
        print("HD BEFORE \(app.staticTexts.allElementsBoundByIndex.map(\.label).filter { $0.hasPrefix("Extension") || $0.contains("signed in") || $0.contains("ringing") })")

        let field = app.textFields["Desk number"]
        XCTAssertTrue(field.waitForExistence(timeout: 5), "desk field")
        let signIn = app.buttons["Sign in"]
        print("HD SIGNIN_ENABLED_EMPTY \(signIn.isEnabled)")
        field.tap(); field.typeText(desk)
        app.staticTexts["Hot desk"].firstMatch.exists ? app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Extension'")).firstMatch.tap() : ()
        print("HD SIGNIN_ENABLED_FILLED \(signIn.isEnabled)")
        signIn.tap()
        let ringing = app.staticTexts["Also ringing \(desk)"].waitForExistence(timeout: 15)
        print("HD SIGNED_IN \(ringing)")
        attach("hot-desk-signed-in")

        let signOut = app.buttons["Sign out"]
        if signOut.waitForExistence(timeout: 5) {
            signOut.tap()
            print("HD SIGNED_OUT \(app.staticTexts["Not signed in at a desk"].waitForExistence(timeout: 15))")
            attach("hot-desk-signed-out")
        }

        app.buttons["Disconnect"].tap()
        print("HD DISCONNECTED \(app.buttons["Connect"].waitForExistence(timeout: 10))")
    }

    private func attach(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
