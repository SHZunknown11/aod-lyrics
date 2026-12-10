import ActivityKit
import Foundation

/// What the lock screen, always-on display and Dynamic Island show. Shared by the app and the
/// Live Activity extension. Everything that changes during a song lives in ContentState, so one
/// activity can follow a whole listening session without being restarted at every song.
struct LyricsActivityAttributes: ActivityAttributes {
    public struct ContentState: Codable, Hashable {
        var title: String
        var artist: String
        /// The line being sung now ("♪" between lines).
        var line: String
        /// The line after it, dimmed.
        var next: String
        var isPlaying: Bool
        /// "Spotify" or "Apple Music".
        var source: String
    }

    var appName: String
}
