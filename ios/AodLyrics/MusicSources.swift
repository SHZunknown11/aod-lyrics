import Foundation
import MediaPlayer
import SpotifyiOS
import UIKit

/// Follows Spotify through Spotify's own App Remote kit: song, position, pause, seek.
///
/// iPhone apps can't see what other apps are playing, so this needs Spotify's permission once:
/// "Connect Spotify" opens the Spotify app, which asks the person and comes back with a token.
/// Spotify's tokens last about an hour; after that the app asks Spotify again when it's opened.
final class SpotifySource: NSObject, SPTAppRemoteDelegate, SPTAppRemotePlayerStateDelegate {
    static let redirectURL = URL(string: "aodlyrics://spotify-callback")!

    var onUpdate: (() -> Void)?
    var onStatus: ((String) -> Void)?
    private(set) var nowPlaying: NowPlaying?

    private var remote: SPTAppRemote?
    private var clientID = ""

    private var token: String? {
        get { UserDefaults.standard.string(forKey: "spotify_token") }
        set { UserDefaults.standard.set(newValue, forKey: "spotify_token") }
    }

    var isConnected: Bool { remote?.isConnected ?? false }
    var isConfigured: Bool { remote != nil }
    var hasToken: Bool { token != nil }

    static var isInstalled: Bool {
        guard let url = URL(string: "spotify:") else { return false }
        return UIApplication.shared.canOpenURL(url)
    }

    /// Sets up the connection for a Spotify Client ID (from developer.spotify.com).
    func configure(clientID: String) {
        let id = clientID.trimmingCharacters(in: .whitespacesAndNewlines)
        guard id != self.clientID else { return }
        disconnect()
        self.clientID = id
        guard !id.isEmpty else {
            remote = nil
            onStatus?("Add your Spotify Client ID in Settings")
            return
        }
        let config = SPTConfiguration(clientID: id, redirectURL: Self.redirectURL)
        let r = SPTAppRemote(configuration: config, logLevel: .error)
        r.delegate = self
        remote = r
        onStatus?(hasToken ? "Not connected" : "Tap Connect Spotify")
    }

    /// Opens Spotify to ask for permission. Spotify keeps playing what it was playing.
    func authorize() {
        guard let r = remote else { onStatus?("Add your Spotify Client ID in Settings"); return }
        guard Self.isInstalled else { onStatus?("Spotify isn't installed"); return }
        r.authorizeAndPlayURI("", completionHandler: nil)
    }

    /// The URL Spotify sends back after asking for permission.
    @discardableResult
    func handle(url: URL) -> Bool {
        guard let r = remote, let params = r.authorizationParametersFromURL(url) else { return false }
        if let t = params[SPTAppRemoteAccessTokenKey] {
            token = t
            connect()
        } else if let e = params[SPTAppRemoteErrorDescriptionKey] {
            onStatus?("Spotify said: \(e)")
        }
        return true
    }

    func connect() {
        guard let r = remote, !r.isConnected, let t = token else { return }
        r.connectionParameters.accessToken = t
        onStatus?("Connecting…")
        r.connect()
    }

    func disconnect() {
        if remote?.isConnected == true { remote?.disconnect() }
    }

    // MARK: SPTAppRemoteDelegate

    func appRemoteDidEstablishConnection(_ appRemote: SPTAppRemote) {
        onStatus?("Connected")
        appRemote.playerAPI?.delegate = self
        appRemote.playerAPI?.subscribe(toPlayerState: { _, _ in })
        refresh()
    }

    func appRemote(_ appRemote: SPTAppRemote, didFailConnectionAttemptWithError error: Error?) {
        // Usually an expired token, or Spotify isn't playing anything yet.
        let msg = (error as NSError?)?.localizedDescription ?? ""
        if msg.localizedCaseInsensitiveContains("token") || msg.localizedCaseInsensitiveContains("auth") {
            token = nil
            onStatus?("Spotify needs to be connected again")
        } else {
            onStatus?("Play something in Spotify, then tap Connect Spotify")
        }
    }

    func appRemote(_ appRemote: SPTAppRemote, didDisconnectWithError error: Error?) {
        onStatus?("Not connected")
        // Keep the last known song: its position keeps moving with the clock until we reconnect.
    }

    /// Asks Spotify for the current state (corrects any drift).
    func refresh() {
        remote?.playerAPI?.getPlayerState { [weak self] result, _ in
            if let s = result as? SPTAppRemotePlayerState { self?.update(s) }
        }
    }

    // MARK: SPTAppRemotePlayerStateDelegate

    func playerStateDidChange(_ playerState: SPTAppRemotePlayerState) {
        update(playerState)
    }

    private func update(_ s: SPTAppRemotePlayerState) {
        let t = s.track
        if t.isAdvertisement || t.isPodcast || t.isEpisode || t.name.isEmpty {
            nowPlaying = nil
        } else {
            nowPlaying = NowPlaying(
                id: "sp:" + t.uri,
                title: t.name,
                artist: t.artist.name,
                album: t.album.name,
                durationMs: Int(t.duration),
                positionMs: s.playbackPosition,
                positionAt: Date(),
                isPlaying: !s.isPaused,
                source: "Spotify")
        }
        DispatchQueue.main.async { self.onUpdate?() }
    }
}

/// Follows the Music app (Apple Music and songs on the phone). Needs the person's permission to
/// read the music library, asked only when they choose Apple Music.
final class AppleMusicSource {
    var onUpdate: (() -> Void)?
    private(set) var nowPlaying: NowPlaying?
    private let player = MPMusicPlayerController.systemMusicPlayer
    private var started = false

    var isAllowed: Bool { MPMediaLibrary.authorizationStatus() == .authorized }

    /// Starts following the Music app if allowed. `ask` shows iPhone's permission prompt first.
    func start(ask: Bool, done: ((Bool) -> Void)? = nil) {
        if isAllowed { begin(); done?(true); return }
        guard ask else { done?(false); return }
        MPMediaLibrary.requestAuthorization { status in
            DispatchQueue.main.async {
                if status == .authorized { self.begin() }
                done?(status == .authorized)
            }
        }
    }

    private func begin() {
        guard !started else { refresh(); return }
        started = true
        player.beginGeneratingPlaybackNotifications()
        let nc = NotificationCenter.default
        nc.addObserver(forName: .MPMusicPlayerControllerNowPlayingItemDidChange, object: player, queue: .main) { [weak self] _ in
            self?.refresh()
        }
        nc.addObserver(forName: .MPMusicPlayerControllerPlaybackStateDidChange, object: player, queue: .main) { [weak self] _ in
            self?.refresh()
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
        let np = NowPlaying(
            id: "am:\(item.persistentID)",
            title: title,
            artist: item.artist ?? "",
            album: item.albumTitle ?? "",
            durationMs: Int(item.playbackDuration * 1000),
            positionMs: pos.isFinite ? Int(pos * 1000) : 0,
            positionAt: Date(),
            isPlaying: player.playbackState == .playing,
            source: "Apple Music")
        if let old = nowPlaying, old.id == np.id, old.isPlaying == np.isPlaying,
           abs(old.currentPositionMs() - np.positionMs) < 1500 { return }
        nowPlaying = np
        onUpdate?()
    }
}
