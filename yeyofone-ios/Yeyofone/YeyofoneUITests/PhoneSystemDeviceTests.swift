//
//  PhoneSystemDeviceTests.swift
//  YeyofoneUITests
//
//  Connects Settings › Phone system to the PBX add-on with an API key and walks voicemail (play,
//  mark heard/unheard), ring groups, queues and fax. Runs only when YF_PBX=1 and YF_PBX_KEY is set
//  (pass them as TEST_RUNNER_YF_PBX / TEST_RUNNER_YF_PBX_KEY). Restores each message's heard state
//  and disconnects at the end, so the key does not stay on the phone.
//

import XCTest

final class PhoneSystemDeviceTests: XCTestCase {
    private var app: XCUIApplication!

    func testPhoneSystemAgainstPbx() throws {
        let env = ProcessInfo.processInfo.environment
        guard env["YF_PBX"] == "1", let key = env["YF_PBX_KEY"], !key.isEmpty else { throw XCTSkip("Set YF_PBX=1 and YF_PBX_KEY to run this device check.") }
        continueAfterFailure = true
        app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        XCTAssertTrue(app.buttons["Settings"].waitForExistence(timeout: 20), "App ready")
        app.buttons["Settings"].tap()

        let entry = app.staticTexts["Phone system"].firstMatch
        var tries = 0
        while !entry.isHittable && tries < 8 { app.swipeUp(); tries += 1 }
        entry.tap()
        attach("connect-form")

        let address = app.textFields["PBX address (https://…)"]
        XCTAssertTrue(address.waitForExistence(timeout: 5), "address field")
        if let current = address.value as? String, !current.isEmpty, current != "PBX address (https://…)" {
            address.tap(); address.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count))
        }
        address.tap(); address.typeText("https://sysinfos.co.uk")
        let keyField = app.secureTextFields["FusionPBX API key"]
        keyField.tap(); keyField.typeText(key)
        attach("connect-filled")
        app.buttons["Connect"].tap()

        let connected = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Connected to'")).firstMatch.waitForExistence(timeout: 20)
        print("PBX CONNECTED \(connected)")
        guard connected else { attach("connect-failed"); XCTFail("did not connect"); return }
        Thread.sleep(forTimeInterval: 4)
        attach("voicemail")
        print("PBX VOICEMAIL_BUTTONS \(app.buttons.allElementsBoundByIndex.map(\.label).filter { ["Play", "Pause", "Mark heard", "Mark unheard", "Delete"].contains($0) })")

        // Play the first message, check it flips to Pause, then restore its heard state.
        let wasUnheard = app.buttons["Mark heard"].firstMatch.exists
        let play = app.buttons["Play"].firstMatch
        if play.exists {
            play.tap()
            let playing = app.buttons["Pause"].firstMatch.waitForExistence(timeout: 20)
            print("PBX PLAYING \(playing)")
            attach("playing")
            if playing { app.buttons["Pause"].firstMatch.tap() }
            Thread.sleep(forTimeInterval: 3)
            if wasUnheard, app.buttons["Mark unheard"].firstMatch.waitForExistence(timeout: 10) {
                app.buttons["Mark unheard"].firstMatch.tap()
                Thread.sleep(forTimeInterval: 3)
                print("PBX RESTORED \(app.buttons["Mark heard"].firstMatch.exists)")
            }
        }

        for tab in ["Ring groups", "Queues", "Fax"] {
            app.buttons[tab].tap()
            Thread.sleep(forTimeInterval: 3)
            print("PBX TAB \(tab): \(app.staticTexts.allElementsBoundByIndex.map(\.label).filter { !$0.isEmpty }.suffix(4))")
            attach(tab)
        }

        // The tab's label carries the message count.
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Voicemail'")).firstMatch.tap()
        app.buttons["Disconnect"].tap()
        print("PBX DISCONNECTED \(app.buttons["Connect"].waitForExistence(timeout: 10))")
    }

    private func attach(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
