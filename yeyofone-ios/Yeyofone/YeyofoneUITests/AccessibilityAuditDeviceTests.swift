//
//  AccessibilityAuditDeviceTests.swift
//  YeyofoneUITests
//
//  Runs Xcode's accessibility audit (missing labels, tap targets that are too small, text that
//  doesn't scale, low contrast and so on) on the main screens of a physical iPhone, including a live
//  call, and prints every issue as "A11Y <screen> | <type> | <element> | <description>". Issues are
//  recorded, not failed, so one run lists them all. Runs only when YF_A11Y=1.
//

import XCTest

final class AccessibilityAuditDeviceTests: XCTestCase {
    private var app: XCUIApplication!

    func testAuditMainScreens() throws {
        guard ProcessInfo.processInfo.environment["YF_A11Y"] == "1" else { throw XCTSkip("Set YF_A11Y=1 to run this device check.") }
        continueAfterFailure = true
        app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        XCTAssertTrue(app.buttons["Settings"].waitForExistence(timeout: 20), "App ready")
        Thread.sleep(forTimeInterval: 6) // registered

        audit("Home", tab: "Home")
        audit("Keypad", tab: "Keypad")
        audit("Contacts", tab: "Contacts")
        audit("Calls", tab: "Calls")
        audit("Chat", tab: "Chat")
        audit("Settings", tab: "Settings")

        // Settings › Advanced.
        let advanced = app.staticTexts["Advanced"].firstMatch
        scrollTo(advanced)
        advanced.tap()
        _ = app.staticTexts["MICROPHONE"].waitForExistence(timeout: 10)
        audit("Advanced")
        back()

        // Settings › Accounts › account › Test your setup.
        app.staticTexts["Accounts"].tap()
        audit("Accounts")
        app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'sip:'")).firstMatch.tap()
        audit("Account details")
        let test = app.buttons["Test your setup"]
        scrollTo(test)
        test.tap()
        _ = app.staticTexts["CHECKS"].waitForExistence(timeout: 10)
        audit("Test your setup")

        // A live call to the echo test: the in-call screen, its keypad and options.
        app.buttons["Call the echo test"].tap()
        if app.buttons["Hang up"].waitForExistence(timeout: 25) {
            Thread.sleep(forTimeInterval: 8)
            audit("In call")
            app.buttons["Keypad"].firstMatch.tap()
            Thread.sleep(forTimeInterval: 1)
            audit("In-call keypad")
            let cancel = app.buttons.matching(NSPredicate(format: "label ==[c] 'Cancel' OR label ==[c] 'Back' OR label ==[c] 'Close'")).firstMatch
            if cancel.exists { cancel.tap() }
            let more = app.buttons.matching(NSPredicate(format: "label ==[c] 'More'")).firstMatch
            if more.exists { more.tap(); Thread.sleep(forTimeInterval: 1); audit("In-call options") }
            if let hang = [app.buttons["Hang up"], app.buttons.matching(NSPredicate(format: "label ==[c] 'Hang up'")).firstMatch].first(where: { $0.exists }) { hang.tap() }
        }
    }

    // MARK: Helpers

    private func audit(_ screen: String, tab: String? = nil) {
        if let tab {
            // The keypad hides the tab bar; leave it first.
            if !app.buttons[tab].exists, let leave = app.buttons.matching(NSPredicate(format: "label ==[c] 'Back' OR label ==[c] 'Close'")).allElementsBoundByIndex.first { leave.tap() }
            app.buttons[tab].tap()
            Thread.sleep(forTimeInterval: 1)
        }
        var count = 0
        do {
            try app.performAccessibilityAudit(for: .all) { issue in
                count += 1
                let element = issue.element.map { "\($0.elementType.rawValue):\($0.label) \($0.frame.integral)" } ?? "-"
                let detail = issue.detailedDescription
                print("A11Y \(screen) | \(issue.auditType) | \(element) | \(issue.compactDescription) | \(detail)")
                return true // recorded; keep going
            }
        } catch {
            print("A11Y \(screen) | audit error | \(error)")
        }
        print("A11Y \(screen) | \(count) issue(s)")
    }

    private func back() {
        let back = app.buttons.matching(NSPredicate(format: "label == 'Back'")).firstMatch
        if back.waitForExistence(timeout: 5) { back.tap() } else { app.buttons["Settings"].tap() }
    }

    private func scrollTo(_ element: XCUIElement) {
        var tries = 0
        while !element.isHittable && tries < 8 { app.swipeUp(); tries += 1 }
    }
}
