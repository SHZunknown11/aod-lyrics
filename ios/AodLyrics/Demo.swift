#if DEBUG
import Foundation

/// A pretend player for the simulator tests (ios/UITests), where Spotify and Apple Music can't run.
/// Only in debug builds. While it's on, nothing is sent to the developer's server.
///
/// Launch arguments: -demoReset forgets everything; -demoSong placeholder | paused | untimed | real | none.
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
        Lrclib.Cache.save("demo:placeholder", Lyrics(lines: lines, plain: "", source: "Demo"))
        Lrclib.Cache.save("demo:untimed", Lyrics(lines: [], plain: (1...40).map { "Untimed line \($0)" }.joined(separator: "\n"), source: "Demo"))
    }

    static var nowPlaying: NowPlaying? {
        switch song {
        case "placeholder": return make("placeholder", "Placeholder Song", "Placeholder Artist", 600_000)
        case "paused":
            return make("placeholder", "Placeholder Song", "Placeholder Artist", 600_000, at: 10_500, playing: false) // line 4
        case "untimed": return make("untimed", "Untimed Song", "Placeholder Artist", 200_000)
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
}

private extension UUID { static let run = UUID().uuidString }
#endif
