#if DEBUG
import Foundation

/// Pretend players for the simulator tests (ios/UITests), where Spotify and Apple Music can't run.
/// Only in debug builds. While it's on, nothing is sent to the developer's server.
///
/// Launch arguments: -demoReset forgets everything;
/// -demoSong placeholder | paused | untimed | offline | real | gap | spotify | youtube | youtubeReal | none.
enum Demo {
    private static let args = ProcessInfo.processInfo.arguments
    static let song: String? = args.firstIndex(of: "-demoSong").flatMap { args.indices.contains($0 + 1) ? args[$0 + 1] : nil }
    static var on: Bool { song != nil }
    private static let startedAt = Date()

    static func prepare() {
        guard on else { return }
        if args.contains("-demoReset"), let id = Bundle.main.bundleIdentifier {
            UserDefaults.standard.removePersistentDomain(forName: id)
        }
        let lines = (0..<200).map { LyricLine(timeMs: $0 * 3000 + 1000, text: "Placeholder line number \($0 + 1)") }
        let timed = Lyrics(lines: lines, plain: "", source: "Demo")
        for id in ["demo:placeholder", "sp:spotify:track:demo", "yt:Placeholder Song|Placeholder Artist|300"] { Lrclib.Cache.save(id, timed) }
        Lrclib.Cache.save("demo:untimed", Lyrics(lines: [], plain: (1...40).map { "Untimed line \($0)" }.joined(separator: "\n"), source: "Demo"))
        if song == "offline" { Lrclib.session = FakeWeb.session }
        if song == "spotify" { SpotifyAPI.session = FakeWeb.session }
    }

    /// Stands in for Spotify's sign-in page.
    static var spotifyTokens: SpotifyAPI.Tokens? {
        song == "spotify" ? .init(access: "old", refresh: "r1", expires: .distantPast, clientID: "demo") : nil
    }

    /// When the app last left the screen. The song "gap" disappears from 8 to 20 seconds after that,
    /// like an ad or a slow start of the next song while the phone is locked.
    static var lockedAt: Date?

    static var nowPlaying: NowPlaying? {
        switch song {
        case "gap":
            if let t = lockedAt, (8...20).contains(Date().timeIntervalSince(t)) { return nil }
            return make("placeholder", "Placeholder Song", "Placeholder Artist", 600_000)
        case "placeholder": return make("placeholder", "Placeholder Song", "Placeholder Artist", 600_000)
        case "paused":
            return make("placeholder", "Placeholder Song", "Placeholder Artist", 600_000, at: 10_500, playing: false) // line 4
        case "untimed": return make("untimed", "Untimed Song", "Placeholder Artist", 200_000)
        case "offline": return make(UUID.run, "Offline Song", "Placeholder Artist", 200_000)
        // A song whose first LRCLIB match has broken timings; looked up for real, a new id each run.
        case "real": return make(UUID.run, "Blinding Lights", "The Weeknd", 201_600)
        default: return nil
        }
    }

    private static func make(_ id: String, _ title: String, _ artist: String, _ ms: Int,
                             at pos: Int = 0, playing: Bool = true) -> NowPlaying {
        NowPlaying(id: "demo:" + id, title: title, artist: artist, album: "", durationMs: ms,
                   positionMs: pos, positionAt: startedAt, isPlaying: playing, source: "Spotify")
    }

    /// A page that plays silence and names its song the way music.youtube.com does.
    static var youtubePage: String? {
        guard song == "youtube" || song == "gap" else { return nil }
        return """
        <!doctype html><meta name=viewport content="width=device-width"><body style="background:#111;color:#eee;font:20px -apple-system;padding:30px">
        <h2>Pretend player page</h2><button id=b style="font-size:24px;padding:14px">Play</button><audio id=a loop></audio><script>
        const rate = 8000, n = rate * 300, b = new DataView(new ArrayBuffer(44 + n));
        const s = (o, t) => [...t].forEach((c, i) => b.setUint8(o + i, c.charCodeAt(0)));
        s(0, 'RIFF'); b.setUint32(4, 36 + n, true); s(8, 'WAVEfmt '); b.setUint32(16, 16, true); b.setUint16(20, 1, true);
        b.setUint16(22, 1, true); b.setUint32(24, rate, true); b.setUint32(28, rate, true); b.setUint16(32, 1, true);
        b.setUint16(34, 8, true); s(36, 'data'); b.setUint32(40, n, true); for (let i = 44; i < 44 + n; i++) b.setUint8(i, 128);
        const a = document.getElementById('a'), k = document.getElementById('b');
        a.src = URL.createObjectURL(new Blob([b.buffer], { type: 'audio/wav' }));
        k.onclick = () => { if (a.paused) { a.play(); k.textContent = 'Pause'; } else { a.pause(); k.textContent = 'Play'; } };
        navigator.mediaSession.metadata = new MediaMetadata({ title: 'Placeholder Song', artist: 'Placeholder Artist', album: 'Demo' });
        </script>
        """
    }
}

/// Answers as Spotify would; every other address looks like there's no internet.
private final class FakeWeb: URLProtocol {
    static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.protocolClasses = [FakeWeb.self]
        return URLSession(configuration: c)
    }()
    private static let start = Date()

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        let body: [String: Any]
        switch request.url?.host {
        case "accounts.spotify.com": body = ["access_token": "new", "refresh_token": "r2", "expires_in": 3600]
        case "api.spotify.com" where request.value(forHTTPHeaderField: "Authorization") == "Bearer new":
            body = ["is_playing": true, "currently_playing_type": "track",
                    "progress_ms": Int(Date().timeIntervalSince(Self.start) * 1000),
                    "item": ["name": "Placeholder Song", "uri": "spotify:track:demo", "duration_ms": 600_000,
                             "artists": [["name": "Placeholder Artist"]], "album": ["name": "Demo"]] as [String: Any]]
        default:
            client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
            return
        }
        let r = HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!
        client?.urlProtocol(self, didReceive: r, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: try! JSONSerialization.data(withJSONObject: body))
        client?.urlProtocolDidFinishLoading(self)
    }
}

private extension UUID { static let run = UUID().uuidString }
#endif
