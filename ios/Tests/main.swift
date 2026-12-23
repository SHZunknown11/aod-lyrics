import Foundation

// LRCLIB entries whose timings can't be real, run on GitHub's Mac before every iPhone build (see
// .github/workflows/ios.yml). All lyrics here are made-up placeholders.

/// Answers LRCLIB requests: `exact` for the exact match, `found` for every search.
final class FakeLrclib: URLProtocol {
    static var exact: String?
    static var found: [String] = []
    static var offline = false

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        if Self.offline {
            client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
            return
        }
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
var l = await Lrclib.find(song())
check("bad exact match moves on to the next good entry", l?.lines.count == 40 && l?.lines.first?.timeMs == 13_480)

FakeLrclib.found = [bad]
l = await Lrclib.find(song())
check("only bad entries give plain lyrics", l?.isSynced == false && l?.plain == "plain words")

let np = song()
Lrclib.Cache.save(np.id, Lyrics(lines: squeezed, plain: "saved words", source: "LRCLIB"))
FakeLrclib.offline = true
l = await Lrclib.find(np)
check("bad saved copy offline shows its words", l?.isSynced == false && l?.plain == "saved words")
FakeLrclib.offline = false
FakeLrclib.found = [good]
l = await Lrclib.find(np)
check("bad saved copy is fetched again", l?.lines.count == 40)
FakeLrclib.offline = true
l = await Lrclib.find(np)
check("good saved copy is kept", l?.lines.count == 40)

exit(failures == 0 ? 0 : 1)
