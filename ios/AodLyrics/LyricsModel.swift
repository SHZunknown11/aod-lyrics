import SwiftUI
import UIKit

/// Settings, kept on the phone.
enum AppSettings {
    private static let d = UserDefaults.standard

    static var spotifyClientID: String {
        get { d.string(forKey: "spotify_client_id") ?? "" }
        set { d.set(newValue, forKey: "spotify_client_id") }
    }
    /// Lyrics on the lock screen, always-on display and Dynamic Island.
    static var liveActivity: Bool {
        get { d.object(forKey: "live_activity") as? Bool ?? true }
        set { d.set(newValue, forKey: "live_activity") }
    }
    /// Keep the lock-screen lyrics moving while the app is in the background.
    static var keepAlive: Bool {
        get { d.object(forKey: "keep_alive") as? Bool ?? true }
        set { d.set(newValue, forKey: "keep_alive") }
    }
    /// Keep the screen on while the lyrics page is open and music plays.
    static var keepScreenOn: Bool {
        get { d.object(forKey: "keep_screen_on") as? Bool ?? true }
        set { d.set(newValue, forKey: "keep_screen_on") }
    }
    /// Turn the brightness down on the lyrics page (it goes back when you leave).
    static var dimPage: Bool {
        get { d.object(forKey: "dim_page") as? Bool ?? true }
        set { d.set(newValue, forKey: "dim_page") }
    }
    static var textSize: Double {
        get { d.object(forKey: "text_size") as? Double ?? 30 }
        set { d.set(newValue, forKey: "text_size") }
    }
    /// Per-song timing correction in ms (+ = lyrics later).
    static func offset(_ songId: String) -> Int { d.integer(forKey: "offset_" + songId) }
    static func setOffset(_ songId: String, _ ms: Int) { d.set(ms, forKey: "offset_" + songId) }
}

/// Follows Spotify or Apple Music, finds the lyrics, keeps the current line in time and puts it
/// on the lock screen.
@MainActor
final class LyricsModel: ObservableObject {
    @Published private(set) var nowPlaying: NowPlaying?
    @Published private(set) var lyrics: Lyrics?
    @Published private(set) var index = -1
    @Published private(set) var status = ""
    @Published private(set) var spotifyStatus = "Not connected"
    @Published private(set) var appleMusicAllowed = false
    @Published private(set) var loading = false

    let spotify = SpotifySource()
    let apple = AppleMusicSource()
    let youtube = YouTubeMusicSource()
    /// The YouTube Music page is in front of the lyrics.
    @Published var showYouTube = false
    private let live = LiveLyrics()
    private let keepAlive = KeepAlive()
    let location = LocationReporter()

    private var tick: DispatchWorkItem?
    private var poll: Timer?
    private var loadTask: Task<Void, Never>?
    private var isForeground = true
    private var pageVisible = false
    private var savedBrightness: CGFloat?
    private var pausedSince: Date?
    private var nowPlayingEver = false
    private var lastSource = ""
    /// Playing, or stopped less than 10 minutes ago. A gap between songs or an ad isn't the end.
    private var recentlyPlaying: Bool { nowPlayingEver && (pausedSince.map { Date().timeIntervalSince($0) < 600 } ?? true) }
    private var started = false
    /// Which player started playing last: it wins when two say they're playing.
    private var lastStarted = ""
    private var wasPlaying: Set<String> = []
    private var retry: Task<Void, Never>?
    private var dimAgain: DispatchWorkItem?

    init() {
        spotify.onUpdate = { [weak self] in self?.sourcesChanged() }
        spotify.onStatus = { [weak self] s in self?.spotifyStatus = s }
        apple.onUpdate = { [weak self] in self?.sourcesChanged() }
        youtube.onUpdate = { [weak self] in self?.sourcesChanged() }
        if Terms.accepted { start() }
    }

    /// Starts everything once the terms are accepted.
    func start() {
        guard !started else { return }
        started = true
        apple.start(ask: false) { [weak self] ok in self?.appleMusicAllowed = ok }
        spotify.configure(clientID: AppSettings.spotifyClientID)
        spotify.start()
        location.captureIfDue()
        Task { await Api.checkIn() }
        #if DEBUG
        if Demo.on { sourcesChanged() }
        #endif
        poll = Timer.scheduledTimer(withTimeInterval: 3, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.pollTick() }
        }
    }

    func termsAccepted() {
        start()
        location.askPermission()
        Task { await Api.track("usage", ["first_run": true, "platform": "ios"]) }
    }

    // MARK: Player sources

    func connectSpotify() {
        spotify.configure(clientID: AppSettings.spotifyClientID)
        if spotify.isSignedIn { spotify.start() } else { spotify.authorize() }
    }

    func allowAppleMusic() {
        // Refused before: iPhone never asks twice, so go to where it can be turned on.
        if apple.isRefused, let url = URL(string: UIApplication.openSettingsURLString) {
            UIApplication.shared.open(url)
            return
        }
        apple.start(ask: true) { [weak self] ok in self?.appleMusicAllowed = ok }
    }

    func openYouTube() {
        youtube.open()
        showYouTube = true
    }

    private func pollTick() {
        apple.refresh()
        // The player went quiet (no internet, closed): don't sit on the last line for ever.
        if let np = nowPlaying, np.hasRunOut { sourcesChanged() }
        #if DEBUG
        if Demo.song == "gap" { sourcesChanged() }
        #endif
        updateKeepAlive()
    }

    private func sourcesChanged() {
        var all = [spotify.nowPlaying, apple.nowPlaying, youtube.nowPlaying].compactMap { $0 }
        #if DEBUG
        if let demo = Demo.nowPlaying { all.append(demo) }
        #endif
        all = all.map { $0.hasRunOut ? $0.stopped() : $0 }
        let playing = Set(all.filter(\.isPlaying).map(\.source))
        if let new = playing.subtracting(wasPlaying).first { lastStarted = new }
        wasPlaying = playing
        let np = all.first { $0.isPlaying && $0.source == lastStarted } ?? all.first(where: \.isPlaying)
            ?? all.max(by: { $0.positionAt < $1.positionAt })
        let changed = np?.id != nowPlaying?.id
        nowPlaying = np
        if np?.isPlaying == true { pausedSince = nil } else if pausedSince == nil, np != nil || nowPlayingEver { pausedSince = Date() }
        if let np { nowPlayingEver = true; lastSource = np.source }
        if changed {
            index = -1
            lyrics = nil
            load(np)
        }
        updateIdleTimer()
        updateKeepAlive()
        sync()
    }

    private func load(_ np: NowPlaying?, again: Bool = false) {
        loadTask?.cancel()
        retry?.cancel()
        guard let np else {
            status = ""
            loading = false
            return
        }
        loading = true
        if !again { status = "Looking for lyrics…" }
        loadTask = Task { [weak self] in
            var found: Lyrics?, offline = false
            do { found = try await Lrclib.find(np) } catch { offline = true }
            guard let self, !Task.isCancelled, self.nowPlaying?.id == np.id else { return }
            self.loading = false
            self.lyrics = found
            if offline {
                self.status = "Can't reach the lyrics server. Trying again…"
                self.retry = Task { [weak self] in
                    try? await Task.sleep(nanoseconds: 10_000_000_000)
                    guard let self, !Task.isCancelled, self.nowPlaying?.id == np.id else { return }
                    self.load(self.nowPlaying, again: true)
                }
            } else if found == nil {
                self.status = "No lyrics found for this song"
            } else if found?.isSynced == false {
                self.status = "These lyrics aren't timed"
            } else {
                self.status = ""
            }
            self.sync()
        }
    }

    // MARK: Timing

    /// Works out the current line and wakes up exactly when the next one starts.
    private func sync() {
        tick?.cancel()
        tick = nil
        guard let np = nowPlaying, let lines = lyrics?.lines, !lines.isEmpty else {
            pushLive()
            return
        }
        let pos = np.currentPositionMs() - AppSettings.offset(np.id)
        let idx = lines.lastIndex(where: { $0.timeMs <= pos }) ?? -1
        if idx != index { index = idx }
        pushLive()
        guard np.isPlaying, idx + 1 < lines.count else { return }
        let delay = max(0.03, Double(lines[idx + 1].timeMs - pos) / 1000) + 0.015
        let work = DispatchWorkItem { [weak self] in MainActor.assumeIsolated { self?.sync() } }
        tick = work
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
    }

    func nudge(_ ms: Int) {
        guard let np = nowPlaying else { return }
        objectWillChange.send() // the number in Settings, also while paused
        AppSettings.setOffset(np.id, ms == 0 ? 0 : AppSettings.offset(np.id) + ms)
        sync()
    }

    var currentOffset: Int { nowPlaying.map { AppSettings.offset($0.id) } ?? 0 }

    // MARK: Lock screen

    private func pushLive() {
        guard AppSettings.liveActivity, Terms.accepted, nowPlaying != nil || recentlyPlaying else {
            Task { await live.end() }
            return
        }
        guard let np = nowPlaying else {
            // Between songs. iOS can't bring the lock-screen lyrics back while the phone is locked, so
            // they stay up, waiting for the next one.
            if !isForeground {
                let wait = LyricsActivityAttributes.ContentState(title: "", artist: "", line: "♪", next: "", isPlaying: false, source: "")
                Task { await live.show(wait, canStart: false) }
            }
            return
        }
        let lines = lyrics?.lines ?? []
        var line: String
        var next = ""
        if !lines.isEmpty {
            line = index >= 0 ? lines[index].text : "♪"
            if line.trimmingCharacters(in: .whitespaces).isEmpty { line = "♪" }
            if index + 1 < lines.count { next = lines[index + 1].text }
        } else {
            line = loading ? "…" : (status.isEmpty ? np.title : status)
        }
        let state = LyricsActivityAttributes.ContentState(
            title: np.title, artist: np.artist, line: line, next: next,
            isPlaying: np.isPlaying, source: np.source)
        let canStart = isForeground
        Task { await live.show(state, canStart: canStart) }
    }

    func liveActivitySettingChanged() {
        if AppSettings.liveActivity { pushLive() } else { Task { await live.end() } }
        updateKeepAlive()
    }

    // MARK: Staying alive in the background

    /// Runs while a song is playing (and up to 10 minutes after it's paused), only if the person
    /// wants the lock-screen lyrics to keep moving.
    private func updateKeepAlive() {
        // Not for YouTube Music: it plays inside the app, so its own sound keeps the app going, and the
        // silence would take away the lock screen's play and pause buttons.
        if AppSettings.keepAlive && AppSettings.liveActivity && recentlyPlaying && lastSource != "YouTube Music" {
            keepAlive.start()
        } else {
            keepAlive.stop()
        }
        if !recentlyPlaying { Task { await live.end() } }
    }

    // MARK: App and page

    func scenePhaseChanged(_ phase: ScenePhase) {
        switch phase {
        case .active:
            isForeground = true
            if started {
                spotify.configure(clientID: AppSettings.spotifyClientID)
                spotify.start()
                apple.start(ask: false) { [weak self] ok in self?.appleMusicAllowed = ok } // maybe just allowed in Settings
                location.captureIfDue()
                Task { await Api.checkIn() }
            }
            sync() // timers may have slept
            updateIdleTimer()
        case .background:
            isForeground = false
            restoreBrightness()
            #if DEBUG
            Demo.lockedAt = Date()
            #endif
        default:
            break
        }
    }

    func setPageVisible(_ visible: Bool) {
        pageVisible = visible
        updateIdleTimer()
    }

    /// Screen stays on and dims while the lyrics page is open and music plays.
    private func updateIdleTimer() {
        let on = pageVisible && isForeground && nowPlaying?.isPlaying == true
        UIApplication.shared.isIdleTimerDisabled = on && AppSettings.keepScreenOn
        if on && AppSettings.dimPage {
            if savedBrightness == nil {
                savedBrightness = UIScreen.main.brightness
                UIScreen.main.brightness = min(UIScreen.main.brightness, 0.25)
            }
        } else {
            restoreBrightness()
        }
    }

    /// Full brightness while the person is touching the page; dims again after a few seconds.
    func pageTouched() {
        guard savedBrightness != nil else { return }
        restoreBrightness()
        dimAgain?.cancel() // count from the last touch
        let work = DispatchWorkItem { [weak self] in MainActor.assumeIsolated { self?.updateIdleTimer() } }
        dimAgain = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 8, execute: work)
    }

    private func restoreBrightness() {
        if let b = savedBrightness {
            UIScreen.main.brightness = b
            savedBrightness = nil
        }
    }

    func settingsChanged() {
        updateIdleTimer()
        updateKeepAlive()
        pushLive()
    }
}
