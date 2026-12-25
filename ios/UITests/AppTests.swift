import XCTest

/// Walks through the app in the simulator like a person would, with a pretend player (Demo.swift).
final class AppTests: XCTestCase {
    private let app = XCUIApplication()
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    override func setUp() { continueAfterFailure = false }

    private func launch(_ song: String, reset: Bool = true) {
        app.launchArguments = ["-demoSong", song] + (reset ? ["-demoReset"] : [])
        app.launch()
    }

    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = name
        a.lifetime = .keepAlways
        add(a)
    }

    private func acceptTerms() {
        app.buttons["reportsBox"].tap()
        let agree = app.buttons["Agree and continue"]
        for _ in 0..<40 where !agree.isEnabled { app.scrollViews.firstMatch.swipeUp(velocity: .fast) }
        XCTAssertTrue(agree.isEnabled, "Agree should unlock at the end of the terms")
        agree.tap()
        XCTAssertFalse(springboard.alerts.firstMatch.waitForExistence(timeout: 3), "Nothing to allow at the start, and no location question")
    }

    private var line: XCUIElement { app.staticTexts["currentLine"] }

    /// Waits for the current line to become something other than `old` and returns it.
    private func nextLine(after old: String, timeout: TimeInterval) -> String {
        let end = Date().addingTimeInterval(timeout)
        while Date() < end {
            if line.exists, line.label != old, line.label != "♪" { return line.label }
            usleep(200_000)
        }
        XCTFail("The lyric line didn't change within \(Int(timeout)) s")
        return old
    }

    func test1TermsMustBeReadAndTicked() {
        launch("placeholder")
        let agree = app.buttons["Agree and continue"]
        XCTAssertTrue(agree.waitForExistence(timeout: 30))
        XCTAssertFalse(agree.isEnabled)
        shot("01-terms")
        app.buttons["reportsBox"].tap()
        XCTAssertFalse(agree.isEnabled, "Ticking alone must not be enough")
        app.buttons["Decline"].tap()
        XCTAssertTrue(app.alerts.firstMatch.waitForExistence(timeout: 5))
        shot("02-decline")
        app.alerts.buttons["Read again"].tap()
        app.buttons["reportsBox"].tap() // untick, acceptTerms ticks it again
        acceptTerms()
        XCTAssertTrue(line.waitForExistence(timeout: 15))
        app.terminate()
        launch("placeholder", reset: false)
        XCTAssertTrue(line.waitForExistence(timeout: 15), "Terms must only be asked once")
    }

    func test2LyricsMove() {
        launch("placeholder")
        acceptTerms()
        let a = nextLine(after: "", timeout: 15)
        shot("03-lyrics")
        let b = nextLine(after: a, timeout: 15)
        XCTAssertNotEqual(a, nextLine(after: b, timeout: 15))
    }

    func test3Settings() {
        launch("placeholder")
        acceptTerms()
        app.buttons["Settings"].tap()
        XCTAssertTrue(app.navigationBars["Settings"].waitForExistence(timeout: 10))
        shot("04-settings")
        let later = app.buttons["Later"]
        for _ in 0..<8 where !later.isHittable { app.swipeUp() }
        later.tap()
        XCTAssertTrue(app.staticTexts["+0.25 s"].waitForExistence(timeout: 5))
        shot("05-settings-timing")
        app.buttons["Reset"].tap()
        XCTAssertTrue(app.staticTexts["+0.00 s"].waitForExistence(timeout: 5))
        let terms = app.buttons["Read the terms and privacy policy"]
        for _ in 0..<8 where !terms.isHittable { app.swipeUp() }
        terms.tap()
        XCTAssertTrue(app.buttons["Close"].waitForExistence(timeout: 5))
        shot("06-terms-again")
        app.buttons["Close"].tap()
        app.buttons["Done"].tap()
        XCTAssertTrue(line.waitForExistence(timeout: 10))
    }

    func test4NothingPlayingAndUntimed() {
        launch("none")
        acceptTerms()
        XCTAssertTrue(app.buttons["Set up Spotify"].waitForExistence(timeout: 10) && app.buttons["Open YouTube Music"].exists && app.buttons["Allow Apple Music"].exists)
        shot("07-nothing-playing")
        app.terminate()
        launch("untimed", reset: false)
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Untimed line 1'")).firstMatch.waitForExistence(timeout: 15))
        shot("08-untimed")
    }

    /// Looks the song up on LRCLIB for real. With the broken entry nothing would show for a minute.
    func test5RealSongSkipsBrokenTimings() {
        launch("real")
        acceptTerms()
        let first = nextLine(after: "", timeout: 40)
        _ = nextLine(after: first, timeout: 20)
    }

    /// "Later" must delay the lyrics and "Earlier" must bring them forward.
    func test6TimingButtonsGoTheRightWay() {
        launch("placeholder")
        acceptTerms()
        let clock = startClock()
        func nudge(_ button: String, _ times: Int) {
            app.buttons["Settings"].tap()
            let b = app.buttons[button]
            for _ in 0..<8 where !b.isHittable { app.swipeUp() }
            for _ in 0..<times { b.tap() }
            app.buttons["Done"].tap()
            XCTAssertTrue(line.waitForExistence(timeout: 10))
            sleep(1)
        }
        nudge("Later", 24) // 6 s = two lines
        XCTAssertEqual(number(line.label), clock() - 2, accuracy: 1)
        XCTAssertLessThan(number(line.label), clock())
        nudge("Reset", 1)
        nudge("Earlier", 24)
        XCTAssertEqual(number(line.label), clock() + 2, accuracy: 1)
        XCTAssertGreaterThan(number(line.label), clock())
    }

    func test7PausedStaysPut() {
        launch("paused")
        acceptTerms()
        XCTAssertTrue(line.waitForExistence(timeout: 15))
        sleep(2)
        XCTAssertEqual(number(line.label), 4)
        sleep(8)
        XCTAssertEqual(number(line.label), 4)
        app.buttons["Settings"].tap()
        let slider = app.sliders.firstMatch
        for _ in 0..<8 where !slider.isHittable { app.swipeUp() }
        slider.adjust(toNormalizedSliderPosition: 1)
        app.buttons["Done"].tap()
        XCTAssertTrue(line.waitForExistence(timeout: 10))
        sleep(1)
        shot("09-largest-text")
    }

    /// Locked for a while, the lock screen must show the line the song has reached by then.
    func test8LockScreenKeepsMoving() {
        launch("placeholder")
        acceptTerms()
        let clock = startClock()
        XCUIDevice.shared.press(.home)
        sleep(3)
        shot("10-dynamic-island")
        checkLockScreen(clock, waits: [20, 45], shots: true)
    }

    /// Signed in to a pretend Spotify whose hour-long key has just run out: it must renew by itself.
    func test9Spotify() {
        launch("spotify")
        acceptTerms()
        let first = nextLine(after: "", timeout: 20)
        _ = nextLine(after: first, timeout: 15)
        XCTAssertTrue(app.staticTexts["Placeholder Artist  ·  Spotify"].exists)
        app.buttons["Settings"].tap()
        XCTAssertTrue(app.buttons["Disconnect Spotify"].waitForExistence(timeout: 10))
        sleep(2)
        shot("13-spotify-connected")
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Connected' OR value CONTAINS 'Connected'")).firstMatch.exists)
        app.buttons["Disconnect Spotify"].tap()
        app.buttons.matching(identifier: "Set up Spotify").allElementsBoundByIndex.last { $0.isHittable }?.tap() // the page behind has one too
        XCTAssertTrue(app.buttons["Copy"].waitForExistence(timeout: 5))
        shot("14-spotify-setup")
    }

    /// A page that behaves like music.youtube.com: play, follow, pause, go back and forth.
    func testAYouTubeMusic() {
        launch("youtube")
        acceptTerms()
        app.buttons["Open YouTube Music"].tap()
        let play = app.webViews.buttons["Play"]
        XCTAssertTrue(play.waitForExistence(timeout: 30))
        play.tap()
        let bar = app.buttons["backToLyrics"]
        let moving = NSPredicate(format: "label CONTAINS 'Placeholder line number'")
        expectation(for: moving, evaluatedWith: bar)
        waitForExpectations(timeout: 20)
        shot("15-youtube-player")
        bar.tap()
        XCTAssertTrue(line.waitForExistence(timeout: 10))
        let first = nextLine(after: "", timeout: 10)
        _ = nextLine(after: first, timeout: 15) // the covered page keeps playing
        shot("16-youtube-lyrics")
        app.buttons["YouTube Music"].tap()
        app.webViews.buttons["Pause"].tap()
        sleep(2)
        let still = bar.label
        sleep(7)
        XCTAssertEqual(still, bar.label, "Paused, so the line must stay")
    }

    /// The real website. It must open. Playing can't be checked here: YouTube asks GitHub's computers
    /// to sign in to prove they aren't bots, so what happened is only in the pictures and the log.
    func testBRealYouTubeMusic() {
        launch("youtubeReal")
        acceptTerms()
        app.buttons["Open YouTube Music"].tap()
        XCTAssertTrue(app.webViews.firstMatch.waitForExistence(timeout: 30))
        sleep(20)
        shot("17-real-youtube-music")
        XCTAssertFalse(app.buttons["Try again"].exists)
        let page = app.webViews.firstMatch, bar = app.buttons["backToLyrics"]
        // The page looks different every day, so try a few places until something plays.
        func playing() -> Bool { "\(bar.value ?? "")".contains("playing=1") }
        let spots: [(String, () -> XCUIElement?)] = [
            ("Play all", { page.descendants(matching: .any).matching(NSPredicate(format: "label ==[c] 'Play all'")).allElementsBoundByIndex.first { $0.isHittable } }),
            ("Play", { page.buttons.matching(NSPredicate(format: "label BEGINSWITH[c] 'Play '")).allElementsBoundByIndex.first { $0.isHittable } }),
        ]
        for (name, find) in spots where !playing() {
            let e = find()
            print("REALYT tapping \(name): \(e?.label ?? "not there")")
            e?.tap()
            sleep(12)
        }
        if !playing() { page.coordinate(withNormalizedOffset: CGVector(dx: 0.33, dy: 0.742)).tap() }
        for i in 1...5 {
            sleep(12)
            print("REALYT \(i * 12) s: \(bar.label) | \(bar.value ?? "")")
        }
        shot("19-real-song-player")
        bar.tap()
        sleep(3)
        shot("20-real-song-lyrics")
    }

    func testCNoInternet() {
        launch("offline")
        acceptTerms()
        XCTAssertTrue(app.staticTexts["Can't reach the lyrics server. Trying again…"].waitForExistence(timeout: 20))
        shot("18-offline")
    }

    /// Locks the phone, waits, wakes it, and compares the lock screen with where the song is.
    private func checkLockScreen(_ clock: () -> Int, waits: [Int], shots: Bool) {
        let lock = NSSelectorFromString("pressLockButton")
        XCUIDevice.shared.perform(lock)
        sleep(2)
        XCUIDevice.shared.press(.home) // wakes to the lock screen
        let allow = springboard.buttons["Allow"]
        if allow.waitForExistence(timeout: 5) { allow.tap() }
        for (i, wait) in waits.enumerated() {
            sleep(1)
            XCUIDevice.shared.perform(lock)
            sleep(UInt32(wait))
            XCUIDevice.shared.press(.home)
            sleep(2)
            if shots { shot("1\(i + 1)-lock-screen") }
            XCTAssertFalse(springboard.icons["Safari"].isHittable, "Should be on the lock screen")
            let lyric = springboard.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Placeholder line number'")).firstMatch
            XCTAssertTrue(lyric.waitForExistence(timeout: 10), "No lyrics on the lock screen")
            // A slow Mac redraws the lock screen a few seconds late after waking. It must catch up with the
            // song by itself: waking the phone doesn't wake the app, so a frozen one would stay behind.
            var inTime = false
            let end = Date().addingTimeInterval(30)
            repeat {
                let before = clock(), shown = number(lyric.label), after = clock()
                print("LOCKSCREEN shown \(shown) expected \(before) to \(after)")
                inTime = (before - 1...after + 1).contains(shown)
                if !inTime { sleep(1) }
            } while !inTime && Date() < end
            XCTAssertTrue(inTime, "The lock screen isn't in time with the song")
        }
    }

    /// The song disappears for 12 seconds while the phone is locked (an ad, a slow next song), after
    /// the YouTube Music page has been opened once. The lock-screen lyrics must survive both.
    func testDLockScreenSurvivesAGap() {
        launch("gap")
        acceptTerms()
        let clock = startClock()
        app.buttons["Settings"].tap()
        app.buttons.matching(identifier: "Open YouTube Music").allElementsBoundByIndex.last { $0.isHittable }?.tap()
        XCTAssertTrue(app.webViews.buttons["Play"].waitForExistence(timeout: 30))
        app.buttons["backToLyrics"].tap()
        XCTAssertTrue(line.waitForExistence(timeout: 10))
        XCUIDevice.shared.press(.home)
        checkLockScreen(clock, waits: [50], shots: false)
    }

    private func number(_ label: String) -> Int {
        let after = label.components(separatedBy: "Placeholder line number ").dropFirst().first ?? ""
        return Int(after.prefix(while: \.isNumber)) ?? -1
    }

    /// Waits for a line to change, then returns what line the song should be on at any later moment
    /// (Demo.swift: one line every 3 seconds).
    private func startClock() -> () -> Int {
        let first = nextLine(after: "", timeout: 15)
        let n = number(nextLine(after: first, timeout: 15)), at = Date()
        return { n + Int(Date().timeIntervalSince(at) / 3) }
    }
}
