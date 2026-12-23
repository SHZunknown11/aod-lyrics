import CryptoKit
import Foundation

/// Spotify's Web API: signing in (Authorization Code with PKCE, no secret in the app) and asking
/// what's playing. No screens here, so ios/Tests can check it with made-up answers.
enum SpotifyAPI {
    static let redirect = "aodlyrics://spotify-callback"
    static let scope = "user-read-currently-playing"

    /// The checks replace it with made-up answers.
    static var session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 10
        return URLSession(configuration: c)
    }()

    struct Tokens: Codable, Equatable {
        var access: String
        var refresh: String
        var expires: Date
        var clientID: String
    }

    enum Failure: Error, Equatable {
        case offline
        /// The sign-in is no longer valid (it lasts 6 months at most): sign in again.
        case signInAgain
        /// The account isn't on the Spotify app's user list, or its owner has no Premium.
        case notAllowed
        case slowDown(seconds: Double)
        case spotify(String)
    }

    // MARK: Signing in

    static func randomString() -> String {
        base64URL(Data((0..<48).map { _ in UInt8.random(in: 0...255) }))
    }

    static func challenge(for verifier: String) -> String {
        base64URL(Data(SHA256.hash(data: Data(verifier.utf8))))
    }

    private static func base64URL(_ d: Data) -> String {
        d.base64EncodedString().replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }

    static func signInURL(clientID: String, verifier: String, state: String) -> URL {
        var c = URLComponents(string: "https://accounts.spotify.com/authorize")!
        c.queryItems = [
            .init(name: "client_id", value: clientID), .init(name: "response_type", value: "code"),
            .init(name: "redirect_uri", value: redirect), .init(name: "scope", value: scope),
            .init(name: "state", value: state), .init(name: "code_challenge_method", value: "S256"),
            .init(name: "code_challenge", value: challenge(for: verifier)),
        ]
        return c.url!
    }

    /// The code in the address Spotify sends back, if it answers the question we asked.
    static func code(from url: URL, state: String) throws -> String {
        let q = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        func v(_ n: String) -> String? { q.first { $0.name == n }?.value }
        guard v("state") == state else { throw Failure.spotify("The answer didn't match. Try again.") }
        if let code = v("code") { return code }
        throw Failure.spotify(v("error") == "access_denied" ? "You didn't allow it in Spotify" : (v("error") ?? "No answer"))
    }

    static func exchange(code: String, verifier: String, clientID: String) async throws -> Tokens {
        try await token(["grant_type": "authorization_code", "code": code, "redirect_uri": redirect,
                         "client_id": clientID, "code_verifier": verifier], clientID: clientID, old: nil)
    }

    static func refresh(_ t: Tokens) async throws -> Tokens {
        try await token(["grant_type": "refresh_token", "refresh_token": t.refresh, "client_id": t.clientID],
                        clientID: t.clientID, old: t.refresh)
    }

    private static func token(_ form: [String: String], clientID: String, old: String?) async throws -> Tokens {
        var req = URLRequest(url: URL(string: "https://accounts.spotify.com/api/token")!)
        req.httpMethod = "POST"
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        var safe = CharacterSet.alphanumerics
        safe.insert(charactersIn: "-._~")
        req.httpBody = form.map { "\($0)=\($1.addingPercentEncoding(withAllowedCharacters: safe) ?? "")" }
            .joined(separator: "&").data(using: .utf8)
        let (data, http) = try await send(req)
        let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
        guard http.statusCode == 200, let access = o["access_token"] as? String else {
            if o["error"] as? String == "invalid_grant" { throw Failure.signInAgain }
            if http.statusCode >= 500 { throw Failure.offline }
            throw Failure.spotify(o["error_description"] as? String ?? "Spotify refused (\(http.statusCode))")
        }
        guard let refresh = o["refresh_token"] as? String ?? old else { throw Failure.signInAgain }
        let life = (o["expires_in"] as? NSNumber)?.doubleValue ?? 3600
        return Tokens(access: access, refresh: refresh, expires: Date().addingTimeInterval(life - 60), clientID: clientID)
    }

    // MARK: What's playing

    /// The song Spotify is playing on any of the person's devices, or nil for nothing (or a podcast or ad).
    static func currentlyPlaying(access: String) async throws -> NowPlaying? {
        var req = URLRequest(url: URL(string: "https://api.spotify.com/v1/me/player/currently-playing")!)
        req.setValue("Bearer " + access, forHTTPHeaderField: "Authorization")
        req.cachePolicy = .reloadIgnoringLocalCacheData
        let asked = Date()
        let (data, http) = try await send(req)
        let got = Date()
        switch http.statusCode {
        case 200: return parse(data, at: got, delay: got.timeIntervalSince(asked) / 2)
        case 204, 202: return nil
        case 401: throw Failure.signInAgain
        case 403: throw Failure.notAllowed
        case 429:
            throw Failure.slowDown(seconds: Double(http.value(forHTTPHeaderField: "Retry-After") ?? "") ?? 30)
        default: throw Failure.offline
        }
    }

    static func parse(_ data: Data, at: Date, delay: TimeInterval) -> NowPlaying? {
        guard let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              (o["currently_playing_type"] as? String ?? "track") == "track",
              let item = o["item"] as? [String: Any],
              let title = item["name"] as? String, !title.isEmpty else { return nil }
        let playing = o["is_playing"] as? Bool ?? false
        let artists = (item["artists"] as? [[String: Any]] ?? []).compactMap { $0["name"] as? String }
        let progress = (o["progress_ms"] as? NSNumber)?.intValue ?? 0
        return NowPlaying(
            id: "sp:" + (item["uri"] as? String ?? title),
            title: title,
            artist: artists.joined(separator: ", "),
            album: (item["album"] as? [String: Any])?["name"] as? String ?? "",
            durationMs: (item["duration_ms"] as? NSNumber)?.intValue ?? 0,
            // Spotify measured it before the answer travelled back.
            positionMs: progress + (playing ? Int(min(delay, 2) * 1000) : 0),
            positionAt: at, isPlaying: playing, source: "Spotify")
    }

    private static func send(_ req: URLRequest) async throws -> (Data, HTTPURLResponse) {
        do {
            let (d, r) = try await session.data(for: req)
            guard let http = r as? HTTPURLResponse else { throw Failure.offline }
            return (d, http)
        } catch let e as Failure { throw e
        } catch { throw Failure.offline }
    }
}
