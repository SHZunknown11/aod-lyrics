import Foundation

/// One timed lyric line.
struct LyricLine: Codable, Hashable {
    let timeMs: Int
    let text: String
}

struct Lyrics: Codable {
    /// Timed lines; empty when only plain text was found.
    let lines: [LyricLine]
    let plain: String
    let source: String
    var isSynced: Bool { !lines.isEmpty }
    var isEmpty: Bool { lines.isEmpty && plain.isEmpty }
}

/// The song a player app is playing.
struct NowPlaying: Equatable {
    /// Stable per song and player, e.g. "sp:spotify:track:…" or "am:123456".
    let id: String
    let title: String
    let artist: String
    let album: String
    let durationMs: Int
    /// Position at `positionAt`. While playing, the current position is worked out from the clock.
    let positionMs: Int
    let positionAt: Date
    let isPlaying: Bool
    /// "Spotify", "Apple Music" or "YouTube Music".
    let source: String

    func currentPositionMs(at now: Date = Date()) -> Int {
        guard isPlaying else { return positionMs }
        return positionMs + Int(now.timeIntervalSince(positionAt) * 1000)
    }

    /// The same song still going as expected: nothing new to show.
    func isSamePlayback(as o: NowPlaying, within ms: Int) -> Bool {
        id == o.id && isPlaying == o.isPlaying && abs(durationMs - o.durationMs) < 1000 &&
            abs(currentPositionMs(at: o.positionAt) - o.positionMs) < ms
    }

    /// Still "playing" well past the end: the player has stopped telling us.
    var hasRunOut: Bool { isPlaying && durationMs > 0 && currentPositionMs() > durationMs + 10_000 }

    func stopped() -> NowPlaying {
        NowPlaying(id: id, title: title, artist: artist, album: album, durationMs: durationMs,
                   positionMs: durationMs, positionAt: Date(), isPlaying: false, source: source)
    }
}

/// Reads LRC text ("[01:23.45] line") into timed lines.
enum LRC {
    private static let stamp = try! NSRegularExpression(pattern: #"\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]"#)

    static func parse(_ text: String) -> [LyricLine] {
        var out: [LyricLine] = []
        for raw in text.components(separatedBy: .newlines) {
            let ns = raw as NSString
            let matches = stamp.matches(in: raw, range: NSRange(location: 0, length: ns.length))
            guard let last = matches.last else { continue }
            let words = ns.substring(from: last.range.location + last.range.length)
                .trimmingCharacters(in: .whitespaces)
            for m in matches {
                let min = Int(ns.substring(with: m.range(at: 1))) ?? 0
                let sec = Int(ns.substring(with: m.range(at: 2))) ?? 0
                var ms = 0
                if m.range(at: 3).location != NSNotFound {
                    let frac = ns.substring(with: m.range(at: 3))
                    ms = Int(frac.padding(toLength: 3, withPad: "0", startingAt: 0)) ?? 0
                }
                out.append(LyricLine(timeMs: (min * 60 + sec) * 1000 + ms, text: words))
            }
        }
        return out.sorted { $0.timeMs < $1.timeMs }
    }

    /// True for lyrics nobody could sing: 10 or more lines averaging under half a second each, like
    /// a whole song squeezed into a few seconds. Same rule as the Android app (LrcParser.kt).
    static func hasBrokenTiming(_ lines: [LyricLine]) -> Bool {
        let sung = lines.filter { !$0.text.trimmingCharacters(in: .whitespaces).isEmpty }
        guard sung.count >= 10 else { return false }
        return sung[sung.count - 1].timeMs - sung[0].timeMs < (sung.count - 1) * 500
    }
}

/// Turns player titles like "Song (Remastered 2011) [feat. X]" into a clean title for the search.
enum TitleCleaner {
    private static let bracketJunk = try! NSRegularExpression(
        pattern: #"\s*[(\[][^)\]]*\b(official|video|audio|lyrics?|lyrical|visuali[sz]er|remaster(ed)?|live|explicit|from|version|mono|stereo|deluxe)\b[^)\]]*[)\]]"#,
        options: .caseInsensitive)
    private static let feat = try! NSRegularExpression(
        pattern: #"\s*[(\[]?\s*\b(feat\.?|ft\.?|featuring|with)\s[^)\]]*[)\]]?"#, options: .caseInsensitive)
    /// Spotify style: "Song - Remastered 2009", "Song - Live at …", "Song - Radio Edit".
    private static let dashSuffix = try! NSRegularExpression(
        pattern: #"\s[-–—]\s.*\b(remaster(ed)?|live|edit|version|mix|mono|stereo|acoustic|demo|from)\b.*$"#,
        options: .caseInsensitive)

    static func clean(_ title: String) -> String {
        var t = title
        for re in [dashSuffix, bracketJunk, feat] {
            t = re.stringByReplacingMatches(in: t, range: NSRange(t.startIndex..., in: t), withTemplate: "")
        }
        t = t.trimmingCharacters(in: CharacterSet.whitespaces.union(CharacterSet(charactersIn: "\"'“”")))
        return t.isEmpty ? title : t
    }

    /// "A, B & C" -> "A"
    static func primaryArtist(_ artist: String) -> String {
        let seps = [",", " & ", " x ", " feat. ", " ft. ", " and "]
        var a = artist
        for s in seps { if let r = a.range(of: s, options: .caseInsensitive) { a = String(a[..<r.lowerBound]) } }
        return a.trimmingCharacters(in: .whitespaces)
    }
}
