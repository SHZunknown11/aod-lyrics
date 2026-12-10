import ActivityKit
import SwiftUI
import WidgetKit

@main
struct AodLyricsWidgetBundle: WidgetBundle {
    var body: some Widget {
        LyricsLiveActivity()
    }
}

/// The lyrics on the lock screen, the always-on display and the Dynamic Island.
struct LyricsLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: LyricsActivityAttributes.self) { context in
            LockScreenLyrics(state: context.state)
                .activityBackgroundTint(Color.black)
                .activitySystemActionForegroundColor(Color.white)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Image(systemName: context.state.isPlaying ? "music.note" : "pause.fill")
                        .foregroundStyle(.secondary)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text(context.state.title)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(context.state.line)
                            .font(.headline)
                            .lineLimit(2)
                            .minimumScaleFactor(0.8)
                        if !context.state.next.isEmpty {
                            Text(context.state.next)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            } compactLeading: {
                Image(systemName: "music.note")
            } compactTrailing: {
                Text(context.state.line)
                    .font(.caption2)
                    .lineLimit(1)
                    .frame(maxWidth: 90)
            } minimal: {
                Image(systemName: "music.note")
            }
        }
    }
}

struct LockScreenLyrics: View {
    let state: LyricsActivityAttributes.ContentState
    /// True on the always-on display: iOS dims it, so keep it simple and high-contrast.
    @Environment(\.isLuminanceReduced) private var dimmed

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(state.line)
                .font(.system(size: 22, weight: .semibold))
                .foregroundStyle(.white)
                .lineLimit(3)
                .minimumScaleFactor(0.7)
            if !state.next.isEmpty {
                Text(state.next)
                    .font(.system(size: 15))
                    .foregroundStyle(.white.opacity(dimmed ? 0.45 : 0.55))
                    .lineLimit(1)
            }
            HStack(spacing: 6) {
                Image(systemName: state.isPlaying ? "music.note" : "pause.fill")
                Text(state.artist.isEmpty ? state.title : "\(state.title) · \(state.artist)")
                    .lineLimit(1)
            }
            .font(.system(size: 12))
            .foregroundStyle(.white.opacity(0.45))
            .padding(.top, 2)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
    }
}
