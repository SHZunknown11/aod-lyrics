import CryptoKit
import Foundation

/// Lyrics from LRCLIB (lrclib.net), the same free database the Android app uses.
/// Saved lyrics are kept in the app's caches folder, so a song works offline the second time.
enum Lrclib {
    static let base = "https://lrclib.net/api"

    /// The checks in ios/Tests replace it with made-up answers.
    static var session: URLSession = {
        let c = URLSessionConfiguration.default
        c.timeoutIntervalForRequest = 15
        c.httpAdditionalHeaders = ["User-Agent": "AOD Lyrics iOS (https://github.com/SHZunknown11/aod-lyrics)"]
        return URLSession(configuration: c)
    }()

    struct Hit: Decodable {
        let trackName: String?
        let artistName: String?
        let duration: Double?
        let instrumental: Bool?
        let plainLyrics: String?
        let syncedLyrics: String?

        /// The timed lines, or none if the timings are impossible: then the search goes on.
        var timed: [LyricLine] {
            let lines = LRC.parse(syncedLyrics ?? "")
            return LRC.hasBrokenTiming(lines) ? [] : lines
        }
    }

    /// No internet, or LRCLIB is down: worth trying again soon.
    struct Unreachable: Error {}

    /// Best lyrics for the song, preferring synced ones. nil = LRCLIB doesn't have it.
    static func find(_ np: NowPlaying) async throws -> Lyrics? {
        // A saved copy with impossible timings is fetched again.
        let saved = Cache.load(np.id)
        if let saved, !LRC.hasBrokenTiming(saved.lines) { return saved }
        let dur = Double(np.durationMs) / 1000
        let title = TitleCleaner.clean(np.title)
        let artist = TitleCleaner.primaryArtist(np.artist)

        var best: Hit?
        var unreachable = false
        // 1. Exact match with the player's own names, then with cleaned names.
        for (t, a) in [(np.title, np.artist), (title, artist)] {
            do {
                if let h = try await get(title: t, artist: a, album: np.album, duration: dur) {
                    if best == nil || !h.timed.isEmpty { best = h }
                    if !h.timed.isEmpty { break }
                }
            } catch is Unreachable { unreachable = true; break }
            if t == title && a == artist { break } // the names were already clean
        }
        // 2. Search, closest length first.
        //    Then looser: any words, for artists written differently ("Florence + The Machine").
        for loose in [false, true] where !unreachable && best?.timed.isEmpty != false && best?.instrumental != true {
            var hits: [Hit] = []
            do {
                hits = try await search(loose ? ["q": "\(title) \(np.artist)"] : ["track_name": title, "artist_name": artist])
            } catch is Unreachable { unreachable = true }
            if loose {
                hits = hits.filter { dur > 0 && sameTitle($0.trackName ?? "", title) && shareWord($0.artistName ?? "", np.artist) }
            }
            let ranked = hits.sorted { lengthDiff($0, dur) < lengthDiff($1, dur) }
            if let synced = ranked.first(where: { !$0.timed.isEmpty && lengthDiff($0, dur) < 4 }) {
                best = synced
            } else if best == nil {
                best = ranked.first(where: { lengthDiff($0, dur) < 4 })
            }
        }
        guard let hit = best else {
            // Offline or nothing better yet: keep the saved words, and look again next time.
            guard let saved, !saved.plain.isEmpty else {
                if unreachable { throw Unreachable() }
                return nil
            }
            return Lyrics(lines: [], plain: saved.plain, source: saved.source)
        }
        let lyrics: Lyrics
        if hit.instrumental == true {
            lyrics = Lyrics(lines: [], plain: "♪ Instrumental", source: "LRCLIB")
        } else {
            lyrics = Lyrics(lines: hit.timed, plain: hit.plainLyrics ?? "", source: "LRCLIB")
        }
        // Half an answer because the internet went: show it, but look again next time.
        if !lyrics.isEmpty && !unreachable { Cache.save(np.id, lyrics) }
        return lyrics
    }

    private static func lengthDiff(_ h: Hit, _ dur: Double) -> Double {
        guard dur > 0, let d = h.duration, d > 0 else { return 0 }
        return abs(d - dur)
    }

    private static func sameTitle(_ a: String, _ b: String) -> Bool {
        func plain(_ s: String) -> String {
            TitleCleaner.clean(s).folding(options: [.caseInsensitive, .diacriticInsensitive, .widthInsensitive], locale: nil)
                .filter { $0.isLetter || $0.isNumber }
        }
        let x = plain(a), y = plain(b)
        return !x.isEmpty && !y.isEmpty && (x == y || (min(x.count, y.count) > 3 && (x.contains(y) || y.contains(x))))
    }

    /// Keeps a loose search from picking someone else's song with the same name.
    private static func shareWord(_ a: String, _ b: String) -> Bool {
        func words(_ s: String) -> Set<String> {
            Set(s.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: nil)
                .components(separatedBy: CharacterSet.alphanumerics.inverted).filter { $0.count > 1 && $0 != "the" && $0 != "and" })
        }
        return !words(a).isDisjoint(with: words(b))
    }

    /// The page's content, nil if LRCLIB doesn't have it.
    private static func fetch(_ path: String, _ q: [URLQueryItem]) async throws -> Data? {
        var c = URLComponents(string: base + path)!
        c.queryItems = q
        // A plus sign in a name must arrive as a plus, not a space.
        c.percentEncodedQuery = c.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        guard let url = c.url, let r = try? await session.data(from: url), let http = r.1 as? HTTPURLResponse,
              http.statusCode < 500, http.statusCode != 429 else { throw Unreachable() }
        return http.statusCode == 200 ? r.0 : nil
    }

    private static func get(title: String, artist: String, album: String, duration: Double) async throws -> Hit? {
        var q = [URLQueryItem(name: "track_name", value: title), URLQueryItem(name: "artist_name", value: artist)]
        if !album.isEmpty { q.append(URLQueryItem(name: "album_name", value: album)) }
        if duration > 0 { q.append(URLQueryItem(name: "duration", value: String(Int(duration.rounded())))) }
        guard let d = try await fetch("/get", q) else { return nil }
        return try? JSONDecoder().decode(Hit.self, from: d)
    }

    private static func search(_ q: [String: String]) async throws -> [Hit] {
        guard let d = try await fetch("/search", q.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }) else { return [] }
        return (try? JSONDecoder().decode([Hit].self, from: d)) ?? []
    }

    /// Saved lyrics, one small JSON file per song.
    enum Cache {
        private static var dir: URL {
            let d = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("lyrics")
            try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
            return d
        }
        private static func file(_ id: String) -> URL {
            // A hash: names can be long, and Persian or Hindi letters take several bytes each.
            let hash = SHA256.hash(data: Data(id.utf8)).map { String(format: "%02x", $0) }.joined()
            return dir.appendingPathComponent(hash + ".json")
        }
        static func load(_ id: String) -> Lyrics? {
            guard let d = try? Data(contentsOf: file(id)) else { return nil }
            return try? JSONDecoder().decode(Lyrics.self, from: d)
        }
        static func save(_ id: String, _ l: Lyrics) {
            if let d = try? JSONEncoder().encode(l) { try? d.write(to: file(id), options: .atomic) }
        }
    }
}
