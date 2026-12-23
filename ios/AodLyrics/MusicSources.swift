import AuthenticationServices
import Foundation
import MediaPlayer
import Security
import UIKit

/// Follows Spotify through its Web API. The person signs in once (about every 6 months, Spotify's
/// limit); after that the app asks every few seconds what's playing, on any of their devices.
@MainActor
final class SpotifySource: NSObject, ASWebAuthenticationPresentationContextProviding {
    var onUpdate: (() -> Void)?
    var onStatus: ((String) -> Void)?
    private(set) var nowPlaying: NowPlaying?
    private(set) var clientID = ""
    private(set) var isConnected = false

    private var tokens: SpotifyAPI.Tokens?
    private var loop: Task<Void, Never>?
    private var signIn: ASWebAuthenticationSession?

    var isSignedIn: Bool { tokens != nil }

    static var isInstalled: Bool { UIApplication.shared.canOpenURL(URL(string: "spotify:")!) }

    /// Uses the Spotify Client ID the person made (developer.spotify.com) and any saved sign-in.
    func configure(clientID raw: String) {
        var id = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        #if DEBUG
        if let t = Demo.spotifyTokens { id = t.clientID }
        #endif
        guard id != clientID else { return }
        stop()
        clientID = id
        if tokens == nil { tokens = TokenStore.load() }
        if tokens?.clientID != id { tokens = nil }
        #if DEBUG
        if let t = Demo.spotifyTokens { tokens = t }
        #endif
        status(id.isEmpty ? "Not set up" : isSignedIn ? "Connecting…" : "Not connected")
    }

    /// Opens Spotify's sign-in page.
    func authorize() {
        guard !clientID.isEmpty else { status("Add your Spotify Client ID first"); return }
        let verifier = SpotifyAPI.randomString(), state = SpotifyAPI.randomString(), id = clientID
        let s = ASWebAuthenticationSession(
            url: SpotifyAPI.signInURL(clientID: id, verifier: verifier, state: state),
            callbackURLScheme: "aodlyrics"
        ) { [weak self] url, _ in
            Task { @MainActor in
                guard let self, let url else { self?.status("Not connected"); return }
                self.status("Connecting…")
                do {
                    let code = try SpotifyAPI.code(from: url, state: state)
                    self.keep(try await SpotifyAPI.exchange(code: code, verifier: verifier, clientID: id))
                    self.start()
                } catch { self.explain(error) }
            }
        }
        s.presentationContextProvider = self
        signIn = s
        s.start()
    }

    func signOut() {
        stop()
        tokens = nil
        TokenStore.save(nil)
        set(nil)
        status("Not connected")
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first ?? ASPresentationAnchor()
    }

    /// Starts following Spotify, or asks again straight away if it already is.
    func start() {
        guard isSignedIn else { return }
        loop?.cancel()
        loop = Task { [weak self] in
            while !Task.isCancelled {
                guard let wait = await self?.ask() else { return }
                try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000))
            }
        }
    }

    private func stop() {
        loop?.cancel()
        loop = nil
        isConnected = false
    }

    /// Asks Spotify once. Returns how long to wait before the next time, or nil to stop asking.
    private func ask() async -> Double? {
        guard var t = tokens else { return nil }
        do {
            if t.expires < Date() { t = try await SpotifyAPI.refresh(t); keep(t) }
            var np: NowPlaying?
            do { np = try await SpotifyAPI.currentlyPlaying(access: t.access) }
            catch SpotifyAPI.Failure.signInAgain {
                // The access part can end early: renew it once before giving up.
                t = try await SpotifyAPI.refresh(t)
                keep(t)
                np = try await SpotifyAPI.currentlyPlaying(access: t.access)
            }
            guard !Task.isCancelled else { return nil }
            isConnected = true
            status("Connected")
            set(np)
            guard let np, np.isPlaying else { return 6 }
            // Every 5 seconds, or right after the song ends so the next one shows quickly.
            let left = Double(np.durationMs - np.currentPositionMs()) / 1000 + 0.7
            return left > 0 ? min(5, max(1, left)) : 5
        } catch is CancellationError {
            return nil
        } catch {
            guard !Task.isCancelled else { return nil }
            isConnected = false
            explain(error)
            switch error as? SpotifyAPI.Failure {
            case .signInAgain:
                tokens = nil
                TokenStore.save(nil)
                set(nil)
                return nil
            case .notAllowed: set(nil); return 60
            case .slowDown(let s): return min(max(s, 5), 600)
            default: return 10
            }
        }
    }

    private func explain(_ error: Error) {
        switch error as? SpotifyAPI.Failure {
        case .offline: status("Can't reach Spotify. Trying again…")
        case .signInAgain: status("Connect Spotify again")
        case .notAllowed: status("Spotify says no: add this account under User Management in your Spotify app")
        case .slowDown: status("Spotify asked us to wait a moment")
        case .spotify(let m): status(m)
        case nil: status("Something went wrong. Try again.")
        }
    }

    private func status(_ s: String) { onStatus?(s) }

    private func keep(_ t: SpotifyAPI.Tokens) {
        tokens = t
        TokenStore.save(t)
    }

    private func set(_ np: NowPlaying?) {
        // Small differences are just the network: moving the lyrics for them would make them jitter.
        if let old = nowPlaying, let np, old.isSamePlayback(as: np, within: 800) { return }
        if np == nil, nowPlaying == nil { return }
        nowPlaying = np
        onUpdate?()
    }
}

/// The Spotify sign-in, in the iPhone's keychain (this iPhone only, never in backups).
private enum TokenStore {
    private static let q: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "dev.aodlyrics.spotify",
        kSecAttrAccount as String: "tokens",
    ]

    static func load() -> SpotifyAPI.Tokens? {
        var out: AnyObject?
        let get = q.merging([kSecReturnData as String: true]) { $1 }
        guard SecItemCopyMatching(get as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return try? JSONDecoder().decode(SpotifyAPI.Tokens.self, from: d)
    }

    static func save(_ t: SpotifyAPI.Tokens?) {
        SecItemDelete(q as CFDictionary)
        guard let t, let d = try? JSONEncoder().encode(t) else { return }
        // Readable while locked (after the first unlock), so the lock-screen lyrics keep going.
        SecItemAdd(q.merging([
            kSecValueData as String: d,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]) { $1 } as CFDictionary, nil)
    }
}

/// Follows the Music app (Apple Music and songs on the phone). Needs the person's permission to
/// read the music library, asked only when they choose Apple Music.
@MainActor
final class AppleMusicSource {
    var onUpdate: (() -> Void)?
    private(set) var nowPlaying: NowPlaying?
    private let player = MPMusicPlayerController.systemMusicPlayer
    private var started = false

    var isAllowed: Bool { MPMediaLibrary.authorizationStatus() == .authorized }
    /// Refused before: iPhone won't ask again, only its Settings can change it.
    var isRefused: Bool { [.denied, .restricted].contains(MPMediaLibrary.authorizationStatus()) }

    /// Starts following the Music app if allowed. `ask` shows iPhone's permission prompt first.
    func start(ask: Bool, done: @escaping (Bool) -> Void) {
        if isAllowed { begin(); done(true); return }
        guard ask else { done(false); return }
        MPMediaLibrary.requestAuthorization { status in
            Task { @MainActor in
                if status == .authorized { self.begin() }
                done(status == .authorized)
            }
        }
    }

    private func begin() {
        guard !started else { refresh(); return }
        started = true
        player.beginGeneratingPlaybackNotifications()
        for name in [Notification.Name.MPMusicPlayerControllerNowPlayingItemDidChange, .MPMusicPlayerControllerPlaybackStateDidChange] {
            NotificationCenter.default.addObserver(forName: name, object: player, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.refresh() }
            }
        }
        refresh()
    }

    /// Reads the Music app's state. Reports only real changes (song, play/pause, or a seek).
    func refresh() {
        guard started else { return }
        guard let item = player.nowPlayingItem, let title = item.title, !title.isEmpty else {
            if nowPlaying != nil { nowPlaying = nil; onUpdate?() }
            return
        }
        let pos = player.currentPlaybackTime
        // Streamed songs that aren't in the library can all have the number 0, so the name decides too.
        let id = item.persistentID != 0 ? "\(item.persistentID)" : "\(item.playbackStoreID)|\(title)|\(item.artist ?? "")"
        let np = NowPlaying(
            id: "am:" + id,
            title: title,
            artist: item.artist ?? "",
            album: item.albumTitle ?? "",
            durationMs: Int(item.playbackDuration * 1000),
            positionMs: pos.isFinite ? Int(pos * 1000) : 0,
            positionAt: Date(),
            isPlaying: player.playbackState == .playing,
            source: "Apple Music")
        if let old = nowPlaying, old.isSamePlayback(as: np, within: 700) { return }
        nowPlaying = np
        onUpdate?()
    }
}
