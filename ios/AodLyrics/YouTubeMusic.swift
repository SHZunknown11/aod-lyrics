import AVFoundation
import SwiftUI
import WebKit

/// YouTube Music, played inside the app. iPhone apps can't see what the YouTube Music *app* plays,
/// so the app opens the music.youtube.com website itself and reads the song and position from it.
/// The website is used as it is: sign-in, ads and Premium work as they do in Safari.
@MainActor
final class YouTubeMusicSource: NSObject, ObservableObject, WKScriptMessageHandler, WKNavigationDelegate, WKUIDelegate {
    static let home = URL(string: "https://music.youtube.com/")!

    var onUpdate: (() -> Void)?
    private(set) var nowPlaying: NowPlaying?
    /// True once the person has opened it. The page then stays loaded so the music keeps playing.
    @Published private(set) var isOpen = false
    @Published private(set) var problem: String?
    @Published private(set) var loading = false
    /// A new song waiting to be sure of, and since when the page has had no song.
    private var candidate: (song: NowPlaying, since: Date)?
    private var emptySince: Date?
    #if DEBUG
    /// The page's last message, for the simulator tests.
    @Published private(set) var lastMessage = ""
    #endif

    private(set) lazy var web: WKWebView = {
        let c = WKWebViewConfiguration()
        c.allowsInlineMediaPlayback = true
        c.mediaTypesRequiringUserActionForPlayback = []
        c.userContentController.add(self, name: "aodlyrics")
        c.userContentController.addUserScript(WKUserScript(source: Self.script, injectionTime: .atDocumentEnd, forMainFrameOnly: true))
        let w = WKWebView(frame: .zero, configuration: c)
        w.navigationDelegate = self
        w.uiDelegate = self
        w.allowsBackForwardNavigationGestures = true
        w.isOpaque = false
        w.backgroundColor = .black
        return w
    }()

    func open() {
        guard !isOpen else { return }
        isOpen = true
        // Lets the page's sound play with the mute switch on and carry on in the background.
        try? AVAudioSession.sharedInstance().setCategory(.playback)
        #if DEBUG
        if let html = Demo.youtubePage { web.loadHTMLString(html, baseURL: Self.home); return }
        #endif
        web.load(URLRequest(url: Self.home))
    }

    func reload() {
        problem = nil
        if web.url == nil { web.load(URLRequest(url: Self.home)) } else { web.reload() }
    }

    /// Reports the song when something changes, and once a second in case a change was missed.
    private static let script = """
    (() => {
      const send = () => {
        try {
          const all = [...document.querySelectorAll('video, audio')].filter(m => m.readyState > 0);
          const m = all.find(m => !m.paused) || all[0];
          const meta = navigator.mediaSession && navigator.mediaSession.metadata;
          const p = document.getElementById('movie_player');
          const ad = !!(p && p.classList.contains('ad-showing'));
          let pos = m ? m.currentTime : 0, dur = m && isFinite(m.duration) ? m.duration : 0;
          // The page's own player knows the true length; the media element's can be wrong.
          if (p && p.getDuration && p.getDuration() > 0) dur = p.getDuration();
          window.webkit.messageHandlers.aodlyrics.postMessage({
            title: m && !ad && meta ? meta.title || '' : '', artist: meta ? meta.artist || '' : '',
            album: meta ? meta.album || '' : '', pos, dur, playing: !!m && !m.paused && !m.ended });
        } catch (e) {}
      };
      for (const e of ['play', 'playing', 'pause', 'seeked', 'ended', 'loadedmetadata', 'emptied', 'waiting'])
        document.addEventListener(e, () => setTimeout(send, 0), true);
      setInterval(send, 1000);
    })();
    """

    func userContentController(_ c: WKUserContentController, didReceive message: WKScriptMessage) {
        guard message.frameInfo.isMainFrame, message.frameInfo.securityOrigin.host == Self.home.host,
              let o = message.body as? [String: Any] else { return }
        #if DEBUG
        lastMessage = o.sorted { $0.key < $1.key }.map { "\($0.key)=\($0.value)" }.joined(separator: " ")
        #endif
        let title = o["title"] as? String ?? "", artist = o["artist"] as? String ?? ""
        guard !title.isEmpty else {
            // Between two songs the page has none for a moment: only believe it after 4 seconds.
            candidate = nil
            if emptySince == nil { emptySince = Date() }
            if let t = emptySince, Date().timeIntervalSince(t) > 4 { stopped() }
            return
        }
        emptySince = nil
        func seconds(_ k: String) -> Double {
            let v = (o[k] as? NSNumber)?.doubleValue ?? 0
            return v.isFinite ? max(0, v) : 0
        }
        let np = NowPlaying(
            // With the length, so a video and the album version get their own lyrics.
            id: "yt:\(title)|\(artist)|\(Int(seconds("dur").rounded()))", title: title, artist: artist, album: o["album"] as? String ?? "",
            durationMs: Int(seconds("dur") * 1000), positionMs: Int(seconds("pos") * 1000), positionAt: Date(),
            isPlaying: o["playing"] as? Bool ?? false, source: "YouTube Music")
        if let old = nowPlaying, old.isSamePlayback(as: np, within: 500) { candidate = nil; return }
        if nowPlaying?.id != np.id {
            // While it changes songs, the page can show the new title with the old song's length, which
            // would find (and save) the wrong lyrics. Take it once it has said the same for a second.
            guard np.durationMs > 0 else { return }
            guard let c = candidate, c.song.id == np.id else { candidate = (np, Date()); return }
            guard Date().timeIntervalSince(c.since) > 0.9 else { return }
        }
        candidate = nil
        nowPlaying = np
        onUpdate?()
    }

    private func stopped() {
        if nowPlaying != nil { nowPlaying = nil; onUpdate?() }
    }

    // MARK: The page

    func webView(_ w: WKWebView, didStartProvisionalNavigation n: WKNavigation!) {
        problem = nil
        loading = true
    }

    func webView(_ w: WKWebView, didFinish n: WKNavigation!) { loading = false }

    func webView(_ w: WKWebView, didFail n: WKNavigation!, withError e: Error) { loading = false }

    func webView(_ w: WKWebView, didFailProvisionalNavigation n: WKNavigation!, withError e: Error) {
        loading = false
        if (e as NSError).code != NSURLErrorCancelled { problem = "Couldn't open YouTube Music. Check your internet." }
    }

    func webViewWebContentProcessDidTerminate(_ w: WKWebView) {
        // iPhone closed the page to free memory.
        stopped()
        w.reload()
    }

    /// Links that want a new window open in the same one.
    func webView(_ w: WKWebView, createWebViewWith c: WKWebViewConfiguration, for a: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        if a.targetFrame == nil { w.load(a.request) }
        return nil
    }

    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        // Only web pages: "Open the app" links would leave for an app we can't follow.
        let scheme = a.request.url?.scheme ?? ""
        decisionHandler(["https", "http", "about", "blob", "data"].contains(scheme) ? .allow : .cancel)
    }
}

struct WebPage: UIViewRepresentable {
    let web: WKWebView
    func makeUIView(context: Context) -> WKWebView { web }
    func updateUIView(_ v: WKWebView, context: Context) {}
}
