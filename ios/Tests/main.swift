import Foundation

// LRCLIB entries whose timings can't be real, run on GitHub's Mac before every iPhone build (see
// .github/workflows/ios.yml). All lyrics here are made-up placeholders.

/// Answers LRCLIB requests: `exact` for the exact match, `found` for every search.
final class FakeLrclib: URLProtocol {
    static var exact: String?
    static var found: [String] = []
    static var offline = false
    static var asked: [String] = []

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        if Self.offline {
            client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
            return
        }
        Self.asked.append(request.url!.absoluteString)
        let search = request.url!.path.hasSuffix("/search")
        let body = search ? "[" + Self.found.joined(separator: ",") + "]" : Self.exact
        let r = HTTPURLResponse(url: request.url!, statusCode: body == nil ? 404 : 200, httpVersion: nil, headerFields: nil)!
        client?.urlProtocol(self, didReceive: r, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data((body ?? "").utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}

var failures = 0
func check(_ name: String, _ ok: Bool) {
    print(ok ? "ok    " : "FAILED", name)
    if !ok { failures += 1 }
}

/// `count` placeholder lines spread evenly between two times.
func lines(_ count: Int, _ from: Int, _ to: Int) -> [LyricLine] {
    (0..<count).map { LyricLine(timeMs: from + (to - from) * $0 / (count - 1), text: "line \($0 + 1)") }
}

func entry(_ l: [LyricLine], plain: String) -> String {
    let lrc = l.map { String(format: "[%02d:%02d.%02d]%@", $0.timeMs / 60000, $0.timeMs / 1000 % 60, $0.timeMs / 10 % 100, $0.text) }
    let o: [String: Any] = ["trackName": "Test Song", "artistName": "Test Artist", "duration": 200.0,
                            "plainLyrics": plain, "syncedLyrics": lrc.joined(separator: "\n")]
    return String(data: try! JSONSerialization.data(withJSONObject: o), encoding: .utf8)!
}

/// A song nothing is saved for yet.
func song() -> NowPlaying {
    NowPlaying(id: "check:" + UUID().uuidString, title: "Test Song", artist: "Test Artist", album: "", durationMs: 201_600,
               positionMs: 0, positionAt: Date(), isPlaying: true, source: "Spotify")
}

let squeezed = lines(35, 61_560, 67_260)
let normal = lines(40, 13_480, 193_940)

check("squeezed song is broken", LRC.hasBrokenTiming(squeezed))
check("blank line at the end doesn't hide it", LRC.hasBrokenTiming(squeezed + [LyricLine(timeMs: 199_000, text: "")]))
check("normal song is fine", !LRC.hasBrokenTiming(normal))
check("fast rap is fine", !LRC.hasBrokenTiming(lines(150, 10_000, 100_000)))
check("short song is fine", !LRC.hasBrokenTiming(lines(12, 1_000, 20_000)))
check("long intro and outro are fine", !LRC.hasBrokenTiming(lines(20, 240_000, 270_000)))
check("short lyric is fine", !LRC.hasBrokenTiming(lines(9, 5_000, 6_000)))

let config = URLSessionConfiguration.ephemeral
config.protocolClasses = [FakeLrclib.self]
Lrclib.session = URLSession(configuration: config)
let bad = entry(squeezed, plain: "plain words"), good = entry(normal, plain: "good")

FakeLrclib.exact = bad
FakeLrclib.found = [bad, good]
var l = try? await Lrclib.find(song())
check("bad exact match moves on to the next good entry", l?.lines.count == 40 && l?.lines.first?.timeMs == 13_480)

FakeLrclib.found = [bad]
l = try? await Lrclib.find(song())
check("only bad entries give plain lyrics", l?.isSynced == false && l?.plain == "plain words")

let np = song()
Lrclib.Cache.save(np.id, Lyrics(lines: squeezed, plain: "saved words", source: "LRCLIB"))
FakeLrclib.offline = true
l = try? await Lrclib.find(np)
check("bad saved copy offline shows its words", l?.isSynced == false && l?.plain == "saved words")
FakeLrclib.offline = false
FakeLrclib.found = [good]
l = try? await Lrclib.find(np)
check("bad saved copy is fetched again", l?.lines.count == 40)
FakeLrclib.offline = true
l = try? await Lrclib.find(np)
check("good saved copy is kept", l?.lines.count == 40)

var threw = false
do { _ = try await Lrclib.find(song()) } catch is Lrclib.Unreachable { threw = true }
check("no internet isn't the same as no lyrics", threw)
FakeLrclib.offline = false
FakeLrclib.exact = nil
FakeLrclib.found = []
let nothing = try await Lrclib.find(song())
check("a song LRCLIB doesn't have gives nothing", nothing == nil)
FakeLrclib.asked = []
_ = try await Lrclib.find(NowPlaying(id: "check:plus", title: "Song", artist: "One + Two", album: "", durationMs: 200_000,
                                     positionMs: 0, positionAt: Date(), isPlaying: true, source: "Spotify"))
check("a plus sign in a name stays a plus", FakeLrclib.asked.allSatisfy { !$0.contains("+") } && FakeLrclib.asked.contains { $0.contains("%2B") })

// Spotify (SpotifyAPI.swift). The first check is the example in the PKCE standard, RFC 7636.
check("sign-in proof", SpotifyAPI.challenge(for: "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk") == "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")
let back = { (q: String) in URL(string: "aodlyrics://spotify-callback?" + q)! }
check("sign-in answer", (try? SpotifyAPI.code(from: back("code=abc&state=s"), state: "s")) == "abc")
check("someone else's answer is refused", (try? SpotifyAPI.code(from: back("code=abc&state=x"), state: "s")) == nil)

func playing(_ extra: [String: Any]) -> NowPlaying? {
    var o: [String: Any] = ["is_playing": true, "progress_ms": 10_000, "currently_playing_type": "track",
                            "item": ["name": "Song", "uri": "spotify:track:1", "duration_ms": 200_000,
                                     "artists": [["name": "A"], ["name": "B"]], "album": ["name": "C"]] as [String: Any]]
    o.merge(extra) { $1 }
    return SpotifyAPI.parse(try! JSONSerialization.data(withJSONObject: o), at: Date(), delay: 0.2)
}
let s = playing([:])
check("Spotify song", s?.title == "Song" && s?.artist == "A, B" && s?.positionMs == 10_200 && s?.isPlaying == true)
check("Spotify paused", playing(["is_playing": false])?.positionMs == 10_000)
check("Spotify podcast is skipped", playing(["currently_playing_type": "episode"]) == nil)
check("Spotify private session is skipped", playing(["item": NSNull()]) == nil)
check("same playback a moment later is not news", s!.isSamePlayback(as: s!, within: 100))
let old = NowPlaying(id: "x", title: "t", artist: "a", album: "", durationMs: 200_000, positionMs: 195_000,
                     positionAt: Date().addingTimeInterval(-20), isPlaying: true, source: "Spotify")
check("a player that went quiet has run out", old.hasRunOut && !s!.hasRunOut && !old.stopped().isPlaying)

exit(failures == 0 ? 0 : 1)
