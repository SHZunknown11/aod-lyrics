import SwiftUI

@main
struct AodLyricsApp: App {
    @StateObject private var model = LyricsModel()
    @Environment(\.scenePhase) private var phase

    #if DEBUG
    init() { Demo.prepare() }
    #endif

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                .preferredColorScheme(.dark)
        }
        .onChange(of: phase) { _, p in model.scenePhaseChanged(p) }
    }
}

struct RootView: View {
    @EnvironmentObject private var model: LyricsModel
    @State private var accepted = Terms.accepted

    var body: some View {
        if accepted {
            PlayerAndLyrics(youtube: model.youtube)
        } else {
            TermsView(readOnly: false) {
                accepted = true
                model.termsAccepted()
            }
        }
    }
}

// MARK: - Lyrics and the YouTube Music page

/// The lyrics page, with the YouTube Music page behind it once it's been opened (it has to stay on
/// screen, even covered, for its music to keep playing).
struct PlayerAndLyrics: View {
    @EnvironmentObject private var model: LyricsModel
    @ObservedObject var youtube: YouTubeMusicSource

    var body: some View {
        ZStack {
            if youtube.isOpen {
                YouTubePage(youtube: youtube)
                    .accessibilityHidden(!model.showYouTube)
            }
            if !model.showYouTube {
                LyricsPage().transition(.opacity)
            }
        }
        .animation(.easeOut(duration: 0.2), value: model.showYouTube)
    }
}

struct YouTubePage: View {
    @EnvironmentObject private var model: LyricsModel
    @ObservedObject var youtube: YouTubeMusicSource

    var body: some View {
        VStack(spacing: 0) {
            ZStack {
                WebPage(web: youtube.web)
                if youtube.loading {
                    ProgressView("Opening YouTube Music…").tint(.white).allowsHitTesting(false)
                }
                if let problem = youtube.problem {
                    VStack(spacing: 14) {
                        Text(problem).multilineTextAlignment(.center)
                        Button("Try again") { youtube.reload() }.buttonStyle(.borderedProminent)
                    }
                    .padding(30)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(.black)
                }
            }
            // The current line, and the way back to the lyrics.
            Button {
                model.showYouTube = false
            } label: {
                HStack(spacing: 12) {
                    Text(line).lineLimit(2).multilineTextAlignment(.leading)
                        .foregroundStyle(.white)
                    Spacer(minLength: 0)
                    Label("Lyrics", systemImage: "text.quote").font(.subheadline.weight(.semibold))
                }
                .padding(.horizontal, 18)
                .frame(minHeight: 60)
                .contentShape(Rectangle())
            }
            .accessibilityIdentifier("backToLyrics")
            #if DEBUG
            .accessibilityValue(youtube.lastMessage)
            #endif
            .background(Color(red: 0.1, green: 0.1, blue: 0.13))
        }
        .background(Color.black.ignoresSafeArea())
    }

    private var line: String {
        guard model.nowPlaying?.source == "YouTube Music" else { return "Play a song and its lyrics follow" }
        if let l = model.lyrics?.lines, model.index >= 0, model.index < l.count, !l[model.index].text.isEmpty { return l[model.index].text }
        return model.status.isEmpty ? "♪" : model.status
    }
}

// MARK: - Terms

struct TermsView: View {
    let readOnly: Bool
    var onAgree: (() -> Void)? = nil

    @Environment(\.dismiss) private var dismiss
    @State private var readToEnd = false
    @State private var reportsOK = false
    @State private var showDecline = false

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 8) {
                    Text(readOnly ? "Terms and Privacy" : "Welcome to AOD Lyrics")
                        .font(.title.bold())
                    Text(readOnly ? "Version \(Terms.version), effective \(Terms.effective)."
                         : "Please read the Terms of Use and Privacy Policy to the end, then tick the box to continue.")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .padding(.bottom, 8)
                    ForEach(Terms.sections, id: \.0) { section in
                        Text(section.0)
                            .font(.headline)
                            .padding(.top, 12)
                        Text(section.1)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineSpacing(3)
                    }
                    Text("Version \(Terms.version), effective \(Terms.effective)")
                        .font(.caption)
                        .foregroundStyle(.tertiary)
                        .padding(.top, 16)
                        // Lazy: only appears once the person has scrolled to the end.
                        .onAppear { readToEnd = true }
                }
                .padding(22)
            }
            footer
        }
        .background(Color(red: 0.055, green: 0.055, blue: 0.07).ignoresSafeArea())
    }

    @ViewBuilder private var footer: some View {
        VStack(spacing: 12) {
            if readOnly {
                Button("Close") { dismiss() }
                    .buttonStyle(.borderedProminent)
                    .frame(maxWidth: .infinity)
            } else {
                Button {
                    reportsOK.toggle()
                } label: {
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: reportsOK ? "checkmark.square.fill" : "square")
                            .font(.title3)
                            .foregroundStyle(reportsOK ? Color.accentColor : .secondary)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Send feedback and app crash reports (required)")
                                .foregroundStyle(.primary)
                            Text("Never includes lyrics, song names or anything that identifies you.")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Spacer(minLength: 0)
                    }
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("reportsBox")

                HStack(spacing: 10) {
                    Button("Decline") { showDecline = true }
                        .buttonStyle(.bordered)
                    Button {
                        Terms.acceptedVersion = Terms.version
                        onAgree?()
                    } label: {
                        Text("Agree and continue").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(!(readToEnd && reportsOK))
                }
                if !readToEnd {
                    Text("Scroll to the end to continue")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
        .padding(18)
        .background(Color(red: 0.1, green: 0.1, blue: 0.13))
        .alert("Can't continue without agreeing", isPresented: $showDecline) {
            Button("Read again", role: .cancel) {}
        } message: {
            Text("AOD Lyrics can only be used after accepting the Terms and Privacy Policy, including sending feedback and app crash reports. Nothing has been collected or sent.")
        }
    }
}

// MARK: - Lyrics page

struct LyricsPage: View {
    @EnvironmentObject private var model: LyricsModel
    @State private var showSettings = false
    @State private var showSpotify = false
    @AppStorage("text_size") private var textSize = 30.0

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 0) {
                header
                Spacer(minLength: 20)
                lyricsArea
                Spacer(minLength: 20)
                footer
            }
            .padding(.horizontal, 26)
            .padding(.vertical, 18)
        }
        .contentShape(Rectangle())
        .onTapGesture { model.pageTouched() }
        .onAppear { model.setPageVisible(true) }
        .onChange(of: showSettings) { _, open in model.setPageVisible(!open) } // Settings at full brightness
        .onDisappear { model.setPageVisible(false) }
        .sheet(isPresented: $showSettings, onDismiss: { model.settingsChanged() }) {
            SettingsView().environmentObject(model)
        }
        .sheet(isPresented: $showSpotify) { SpotifySetup().environmentObject(model) }
        .statusBarHidden(true)
        .persistentSystemOverlays(.hidden)
    }

    private var header: some View {
        TimelineView(.everyMinute) { ctx in
            VStack(alignment: .leading, spacing: 2) {
                Text(ctx.date, format: .dateTime.hour().minute())
                    .font(.system(size: 44, weight: .light))
                Text(ctx.date, format: .dateTime.weekday(.wide).day().month(.wide))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
        }
        .foregroundStyle(.white)
    }

    @ViewBuilder private var lyricsArea: some View {
        if let lyrics = model.lyrics, lyrics.isSynced {
            let lines = lyrics.lines
            let i = model.index
            VStack(alignment: .leading, spacing: 14) {
                Text(i >= 1 ? lines[i - 1].text : " ")
                    .font(.system(size: textSize * 0.6))
                    .foregroundStyle(.white.opacity(0.3))
                    .lineLimit(2)
                Text(i >= 0 ? (lines[i].text.isEmpty ? "♪" : lines[i].text) : "♪")
                    .font(.system(size: textSize, weight: .semibold))
                    .foregroundStyle(.white)
                    .lineLimit(4)
                    .minimumScaleFactor(0.6)
                    .accessibilityIdentifier("currentLine")
                    .id(i)
                    .transition(.opacity)
                ForEach(1...2, id: \.self) { k in
                    Text(i + k < lines.count ? lines[i + k].text : " ")
                        .font(.system(size: textSize * 0.6))
                        .foregroundStyle(.white.opacity(k == 1 ? 0.45 : 0.25))
                        .lineLimit(2)
                }
            }
            .animation(.easeOut(duration: 0.25), value: i)
            .frame(maxWidth: .infinity, alignment: .leading)
        } else if let lyrics = model.lyrics, !lyrics.plain.isEmpty {
            ScrollView {
                Text(lyrics.plain)
                    .font(.system(size: textSize * 0.6))
                    .foregroundStyle(.white.opacity(0.85))
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        } else {
            emptyState
        }
    }

    @ViewBuilder private var emptyState: some View {
        if model.nowPlaying != nil {
            Text(model.status.isEmpty ? "♪" : model.status)
                .font(.title3.weight(.semibold))
                .foregroundStyle(.white)
        } else {
            VStack(alignment: .leading, spacing: 12) {
                Text(anyConnected ? "Play a song" : "Where do you listen?")
                    .font(.title2.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.bottom, 4)
                PlayerRow(name: "YouTube Music", detail: "Plays right here in the app", action: "Open") { model.openYouTube() }
                PlayerRow(name: "Apple Music", detail: model.appleMusicAllowed ? "Connected. Play something in Music" : "And songs on this iPhone",
                          action: model.appleMusicAllowed ? nil : "Allow") { model.allowAppleMusic() }
                PlayerRow(name: "Spotify", detail: model.spotify.isSignedIn ? model.spotifyStatus : "Needs a short setup and Premium",
                          action: model.spotify.isSignedIn ? nil : AppSettings.spotifyClientID.isEmpty ? "Set up" : "Connect") {
                    if AppSettings.spotifyClientID.isEmpty { showSpotify = true } else { model.connectSpotify() }
                }
                Text("Then lock your iPhone: the lyrics follow on the lock screen and always-on display.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .padding(.top, 4)
            }
        }
    }

    private var anyConnected: Bool { model.appleMusicAllowed || model.spotify.isSignedIn }

    private var footer: some View {
        HStack(alignment: .bottom) {
            if let np = model.nowPlaying {
                VStack(alignment: .leading, spacing: 2) {
                    Text(np.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                    Text("\(np.artist)  ·  \(np.source)").font(.caption).foregroundStyle(.secondary).lineLimit(1)
                }
                .foregroundStyle(.white.opacity(0.8))
            }
            Spacer()
            if model.youtube.isOpen {
                Button {
                    model.showYouTube = true
                } label: {
                    Image(systemName: "play.square.stack")
                        .font(.title3)
                        .foregroundStyle(.white.opacity(0.5))
                        .padding(10)
                }
                .accessibilityLabel("YouTube Music")
            }
            Button {
                showSettings = true
            } label: {
                Image(systemName: "gearshape")
                    .font(.title3)
                    .foregroundStyle(.white.opacity(0.5))
                    .padding(10)
            }
            .accessibilityLabel("Settings")
        }
    }
}

/// One music player to choose on the empty page.
struct PlayerRow: View {
    let name: String
    let detail: String
    let action: String?
    let run: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(name).font(.headline).foregroundStyle(.white)
                Text(detail).font(.footnote).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            if let action {
                Button(action, action: run)
                    .buttonStyle(.borderedProminent)
                    .buttonBorderShape(.capsule)
                    .accessibilityLabel("\(action) \(name)")
            } else {
                Image(systemName: "checkmark").foregroundStyle(Color.accentColor)
            }
        }
        .padding(14)
        .background(Color.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 16))
    }
}

/// Connecting Spotify, step by step. Spotify only lets small apps in through an app the person
/// makes on its developer site.
struct SpotifySetup: View {
    @EnvironmentObject private var model: LyricsModel
    @Environment(\.dismiss) private var dismiss
    @State private var clientID = AppSettings.spotifyClientID
    @State private var copied = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Link("Open Spotify's developer site", destination: URL(string: "https://developer.spotify.com/dashboard")!)
                } header: { Text("1. Create an app") } footer: {
                    Text("Sign in with your Spotify Premium account and tap Create app. Any name works. Under APIs, tick Web API.")
                }
                Section {
                    HStack {
                        Text(SpotifyAPI.redirect).font(.footnote.monospaced())
                        Spacer()
                        Button(copied ? "Copied" : "Copy") { UIPasteboard.general.string = SpotifyAPI.redirect; copied = true }
                    }
                } header: { Text("2. Paste this as the Redirect URI") }
                Section {
                    TextField("Client ID", text: $clientID)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                } header: { Text("3. Paste the Client ID here") } footer: {
                    Text("It's on the app's Settings page. To let someone else use it, add their Spotify email under User Management (up to 5 people).")
                }
                Section {
                    Button("Connect Spotify") {
                        AppSettings.spotifyClientID = clientID.trimmingCharacters(in: .whitespacesAndNewlines)
                        model.connectSpotify()
                    }
                    .disabled(clientID.trimmingCharacters(in: .whitespaces).isEmpty)
                    LabeledContent("Status", value: model.spotifyStatus)
                } footer: { Text("You'll sign in on Spotify's own page. It lasts about 6 months.") }
            }
            .navigationTitle("Set up Spotify")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
    }
}

// MARK: - Settings

struct SettingsView: View {
    @EnvironmentObject private var model: LyricsModel
    @Environment(\.dismiss) private var dismiss

    @State private var liveActivity = AppSettings.liveActivity
    @State private var keepAlive = AppSettings.keepAlive
    @State private var keepScreenOn = AppSettings.keepScreenOn
    @State private var dimPage = AppSettings.dimPage
    @AppStorage("text_size") private var textSize = 30.0
    @State private var showTerms = false
    @State private var showSpotify = false
    @State private var reportNote = ""
    @State private var message: String?

    var body: some View {
        NavigationStack {
            Form {
                Section("Music players") {
                    Button("Open YouTube Music") { model.openYouTube(); dismiss() }
                    if model.appleMusicAllowed {
                        LabeledContent("Apple Music", value: "Connected")
                    } else {
                        Button("Allow Apple Music") { model.allowAppleMusic() }
                    }
                    if model.spotify.isSignedIn {
                        LabeledContent("Spotify", value: model.spotifyStatus)
                        Button("Disconnect Spotify", role: .destructive) { model.spotify.signOut() }
                    } else {
                        Button("Set up Spotify") { showSpotify = true }
                    }
                }

                Section {
                    Toggle("Show lyrics on the lock screen and always-on display", isOn: $liveActivity)
                        .onChange(of: liveActivity) { _, v in AppSettings.liveActivity = v; model.liveActivitySettingChanged() }
                    Toggle("Keep them moving while the iPhone is locked", isOn: $keepAlive)
                        .onChange(of: keepAlive) { _, v in AppSettings.keepAlive = v; model.settingsChanged() }
                        .disabled(!liveActivity)
                } header: {
                    Text("Lock screen")
                } footer: {
                    Text("Without the second switch, the lock-screen lyrics only move while the app is open. It plays silence mixed with your music to stay running; it never changes what you hear.")
                }

                Section("Lyrics page") {
                    Toggle("Keep the screen on while music plays", isOn: $keepScreenOn)
                        .onChange(of: keepScreenOn) { _, v in AppSettings.keepScreenOn = v }
                    Toggle("Dim the screen", isOn: $dimPage)
                        .onChange(of: dimPage) { _, v in AppSettings.dimPage = v }
                    VStack(alignment: .leading) {
                        Text("Text size")
                        Slider(value: $textSize, in: 20...48, step: 2)
                    }
                }

                if model.nowPlaying != nil {
                    Section {
                        HStack {
                            Button("Earlier") { model.nudge(-250) }.buttonStyle(.bordered)
                            Spacer()
                            Text(String(format: "%+.2f s", Double(model.currentOffset) / 1000))
                                .monospacedDigit()
                            Spacer()
                            Button("Later") { model.nudge(250) }.buttonStyle(.bordered)
                        }
                        Button("Reset") { model.nudge(0) }
                    } header: {
                        Text("Timing for this song")
                    } footer: {
                        Text("If the lyrics run ahead of the singer, tap Later; if they lag behind, tap Earlier.")
                    }
                }

                Section("Privacy") {
                    Button("Read the terms and privacy policy") { showTerms = true }
                    Button("Request deletion of my data") {
                        Task {
                            let ok = await Api.requestDeletion()
                            message = ok ? "Request sent to the developer" : "Couldn't reach the server. Try again when online."
                        }
                    }
                    if let at = Terms.acceptedAt {
                        LabeledContent("Accepted", value: "Version \(Terms.acceptedVersion), \(at.formatted(date: .abbreviated, time: .omitted))")
                    }
                    LabeledContent("Install number", value: String(Api.installId.prefix(8)))
                }

                Section("Report a problem") {
                    TextField("What went wrong? (optional)", text: $reportNote, axis: .vertical)
                        .lineLimit(2...5)
                    Button("Send report") {
                        Task {
                            let ok = await Api.report(note: reportNote)
                            if ok { reportNote = "" }
                            message = ok ? "Report sent. Thank you." : "Couldn't reach the server. Try again when online."
                        }
                    }
                }

                Section {
                    LabeledContent("Version", value: Api.appVersion)
                }
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
            .sheet(isPresented: $showTerms) { TermsView(readOnly: true) }
            .sheet(isPresented: $showSpotify) { SpotifySetup().environmentObject(model) }
            .alert(message ?? "", isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
                Button("OK", role: .cancel) {}
            }
        }
    }
}
