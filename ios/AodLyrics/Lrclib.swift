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

    /// Best lyrics for the song, preferring synced ones. nil = nothing found (or offline).
    static func find(_ np: NowPlaying) async -> Lyrics? {
        // A saved copy with impossible timings is fetched again.
        let saved = Cache.load(np.id)
        if let saved, !LRC.hasBrokenTiming(saved.lines) { return saved }
        let dur = Double(np.durationMs) / 1000
        let title = TitleCleaner.clean(np.title)
        let artist = TitleCleaner.primaryArtist(np.artist)

        var best: Hit?
        // 1. Exact match with the player's own names, then with cleaned names.
        for (t, a) in [(np.title, np.artist), (title, artist)] {
            if let h = await get(title: t, artist: a, album: np.album, duration: dur) {
                best = h
                if !h.timed.isEmpty { break }
            }
        }
        // 2. Search, closest length first.
        if best?.timed.isEmpty != false {
            let hits = await search(title: title, artist: artist)
            let ranked = hits.sorted { lengthDiff($0, dur) < lengthDiff($1, dur) }
            if let synced = ranked.first(where: { !$0.timed.isEmpty && lengthDiff($0, dur) < 4 }) {
                best = synced
            } else if best == nil {
                best = ranked.first(where: { lengthDiff($0, dur) < 4 })
            }
        }
        guard let hit = best else {
            // Offline or nothing better yet: keep the saved words, and look again next time.
            guard let saved, !saved.plain.isEmpty else { return nil }
            return Lyrics(lines: [], plain: saved.plain, source: saved.source)
        }
        let lyrics: Lyrics
        if hit.instrumental == true {
            lyrics = Lyrics(lines: [], plain: "♪ Instrumental", source: "LRCLIB")
        } else {
            lyrics = Lyrics(lines: hit.timed, plain: hit.plainLyrics ?? "", source: "LRCLIB")
        }
        if !lyrics.isEmpty { Cache.save(np.id, lyrics) }
        return lyrics
    }

    private static func lengthDiff(_ h: Hit, _ dur: Double) -> Double {
        guard dur > 0, let d = h.duration, d > 0 else { return 0 }
        return abs(d - dur)
    }

    private static func get(title: String, artist: String, album: String, duration: Double) async -> Hit? {
        var c = URLComponents(string: base + "/get")!
        var q = [URLQueryItem(name: "track_name", value: title), URLQueryItem(name: "artist_name", value: artist)]
        if !album.isEmpty { q.append(URLQueryItem(name: "album_name", value: album)) }
        if duration > 0 { q.append(URLQueryItem(name: "duration", value: String(Int(duration.rounded())))) }
        c.queryItems = q
        guard let url = c.url, let r = try? await session.data(from: url),
              (r.1 as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return try? JSONDecoder().decode(Hit.self, from: r.0)
    }

    private static func search(title: String, artist: String) async -> [Hit] {
        var c = URLComponents(string: base + "/search")!
        c.queryItems = [URLQueryItem(name: "track_name", value: title), URLQueryItem(name: "artist_name", value: artist)]
        guard let url = c.url, let r = try? await session.data(from: url),
              (r.1 as? HTTPURLResponse)?.statusCode == 200 else { return [] }
        return (try? JSONDecoder().decode([Hit].self, from: r.0)) ?? []
    }

    /// Saved lyrics, one small JSON file per song.
    enum Cache {
        private static var dir: URL {
            let d = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("lyrics")
            try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
            return d
        }
        private static func file(_ id: String) -> URL {
            let safe = id.unicodeScalars.map { CharacterSet.alphanumerics.contains($0) ? String($0) : "_" }.joined()
            return dir.appendingPathComponent(String(safe.prefix(120)) + ".json")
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
