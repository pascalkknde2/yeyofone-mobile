//
//  DiagnosticsDeviceTests.swift
//  YeyofoneUITests
//
//  Walks Settings › Advanced on a physical iPhone and reads the Diagnostics rows: microphone, audio
//  output, the account's registration cause, and the Share diagnostics sheet. A throwaway account
//  with a made-up server name is added to see "Server name not found", then deleted. It never
//  sends a wrong password to the PBX. Runs only when YF_DIAG=1; keeps the phone's own data.
//

import XCTest

final class DiagnosticsDeviceTests: XCTestCase {
    private var app: XCUIApplication!

    func testAdvancedDiagnosticsRows() throws {
        guard ProcessInfo.processInfo.environment["YF_DIAG"] == "1" else { throw XCTSkip("Set YF_DIAG=1 to run this device check.") }
        continueAfterFailure = true
        app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        XCTAssertTrue(app.buttons["Settings"].waitForExistence(timeout: 20), "App ready")
        Thread.sleep(forTimeInterval: 6) // registered

        openAdvanced()
        report("ADVANCED_BEFORE")
        attach("advanced-before")

        // The share sheet.
        let share = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Share diagnostics")).firstMatch
        scrollTo(share)
        print("DIAG SHARE_ROW \(share.exists)")
        if share.exists {
            share.tap()
            let sheet = app.otherElements["ActivityListView"]
            print("DIAG SHARE_SHEET \(sheet.waitForExistence(timeout: 8))")
            attach("share-sheet")
            if app.buttons["Close"].exists { app.buttons["Close"].tap() } else { app.swipeDown(velocity: .fast) }
            Thread.sleep(forTimeInterval: 1)
        }

        // A made-up server name: the cause row should say the name wasn't found.
        goBack()
        app.staticTexts["Accounts"].tap()
        app.buttons["Add account"].tap()
        type("Fault DNS", into: app.textFields["Display name"])
        type("1099", into: app.textFields["SIP username"])
        type("pw12345", into: app.secureTextFields["Password"])
        type("nosuch.sysinfos.co.uk", into: app.textFields["Domain"])
        app.buttons["Save"].tap()
        Thread.sleep(forTimeInterval: 12)
        openAdvanced()
        let found = app.staticTexts["Server name not found"].waitForExistence(timeout: 20)
        print("DIAG DNS_CAUSE_SHOWN \(found)")
        report("ADVANCED_WITH_FAULT")
        attach("advanced-with-fault")

        // Remove the throwaway account, leaving the phone's own account untouched.
        goBack()
        app.staticTexts["Accounts"].tap()
        removeFaultAccounts()
    }

    /// Settings › Accounts › the account › Test your setup, then the echo call (YF_DIAG=setup). The
    /// echo number answers by itself and plays the caller's voice back.
    func testSetupTestEchoCall() throws {
        guard ProcessInfo.processInfo.environment["YF_DIAG"] == "setup" else { throw XCTSkip("Set YF_DIAG=setup to run this device check.") }
        continueAfterFailure = true
        app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        XCTAssertTrue(app.buttons["Settings"].waitForExistence(timeout: 20), "App ready")
        Thread.sleep(forTimeInterval: 6) // registered
        app.buttons["Settings"].tap()
        app.staticTexts["Accounts"].tap()
        // The first account row.
        let row = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'sip:'")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 10), "Account row")
        row.tap()
        let test = app.buttons["Test your setup"]
        scrollTo(test)
        test.tap()
        XCTAssertTrue(app.staticTexts["CHECKS"].waitForExistence(timeout: 10), "Setup test page")
        report("SETUP_PAGE")
        attach("setup-test")
        let call = app.buttons["Call the echo test"]
        print("DIAG ECHO_BUTTON_ENABLED \(call.isEnabled)")
        call.tap()
        let connected = app.buttons["Hang up"].waitForExistence(timeout: 25)
        print("DIAG ECHO_CALL_CONNECTED \(connected)")
        Thread.sleep(forTimeInterval: 8)
        report("ECHO_CALL")
        attach("echo-call")
        if connected { app.buttons["Hang up"].tap() }
    }

    /// Recents shows a Voicemail row for an account with a mailbox number set, and tapping it calls the
    /// mailbox (YF_DIAG=voicemail; the number is put in the account file before the run).
    func testVoicemailRowCallsMailbox() throws {
        guard ProcessInfo.processInfo.environment["YF_DIAG"] == "voicemail" else { throw XCTSkip("Set YF_DIAG=voicemail to run this device check.") }
        continueAfterFailure = true
        app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        XCTAssertTrue(app.buttons["Calls"].waitForExistence(timeout: 20), "App ready")
        Thread.sleep(forTimeInterval: 6) // registered
        app.buttons["Calls"].tap()
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Voicemail'")).firstMatch
        print("DIAG VOICEMAIL_ROW \(row.waitForExistence(timeout: 10)) label=\(row.exists ? row.label : "-")")
        print("DIAG FILTERS \(app.buttons.allElementsBoundByIndex.map(\.label))")
        attach("recents-with-voicemail")
        row.tap()
        let connected = app.buttons["Hang up"].waitForExistence(timeout: 25)
        print("DIAG VOICEMAIL_CALL_CONNECTED \(connected)")
        Thread.sleep(forTimeInterval: 5)
        report("VOICEMAIL_CALL")
        attach("voicemail-call")
        if connected { app.buttons["Hang up"].tap() }
    }

    /// Removes throwaway "Fault DNS" accounts left by an interrupted run (YF_DIAG=cleanup).
    func testRemoveFaultAccounts() throws {
        guard ProcessInfo.processInfo.environment["YF_DIAG"] == "cleanup" else { throw XCTSkip("Set YF_DIAG=cleanup to remove test accounts.") }
        continueAfterFailure = true
        app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        XCTAssertTrue(app.buttons["Settings"].waitForExistence(timeout: 20), "App ready")
        app.buttons["Settings"].tap()
        app.staticTexts["Accounts"].tap()
        removeFaultAccounts()
    }

    /// From the Accounts list: opens each "Fault DNS" account, then Edit › Delete › confirm.
    private func removeFaultAccounts() {
        for round in 1...3 {
            let row = app.staticTexts["Fault DNS"].firstMatch
            guard row.waitForExistence(timeout: 5) else { break }
            row.tap()
            app.buttons["Edit account"].firstMatch.tap()
            scrollTo(app.buttons["Delete"].firstMatch)
            app.buttons["Delete"].firstMatch.tap()
            attach("confirm-\(round)")
            // The confirmation page has its own Delete button.
            let confirm = app.buttons.matching(NSPredicate(format: "label == 'Delete'")).element(boundBy: 0)
            if confirm.waitForExistence(timeout: 5) { confirm.tap() }
            Thread.sleep(forTimeInterval: 2)
        }
        let remaining = app.staticTexts.matching(NSPredicate(format: "label == 'Fault DNS'")).count
        print("DIAG REMAINING_FAULT_ACCOUNTS \(remaining)")
        print("DIAG ACCOUNTS_LEFT \(app.staticTexts.allElementsBoundByIndex.map(\.label).filter { !$0.isEmpty })")
        attach("accounts-after-cleanup")
    }

    // MARK: Helpers

    private func openAdvanced() {
        app.buttons["Settings"].tap()
        let advanced = app.staticTexts["Advanced"].firstMatch
        scrollTo(advanced)
        advanced.tap()
        XCTAssertTrue(app.staticTexts["MICROPHONE"].waitForExistence(timeout: 10), "Advanced page")
    }

    private func goBack() {
        let back = app.buttons.matching(NSPredicate(format: "label == 'Back'")).firstMatch
        if back.waitForExistence(timeout: 5) { back.tap() } else { app.buttons["Settings"].tap() }
    }

    private func scrollTo(_ element: XCUIElement) {
        var tries = 0
        while !element.isHittable && tries < 8 { app.swipeUp(); tries += 1 }
    }

    private func report(_ name: String) {
        let texts = app.staticTexts.allElementsBoundByIndex.map(\.label).filter { !$0.isEmpty }
        print("DIAG \(name): \(texts.joined(separator: " | "))")
    }

    private func type(_ text: String, into field: XCUIElement) {
        XCTAssertTrue(field.waitForExistence(timeout: 5), "Missing field \(field)")
        field.tap()
        field.typeText(text)
    }

    private func attach(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
