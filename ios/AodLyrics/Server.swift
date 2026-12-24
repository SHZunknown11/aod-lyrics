import ActivityKit
import AVFoundation
import CoreLocation
import Foundation
import UIKit

/// The developer's server, the same one the Android app uses (installs, reports, location,
/// deletion requests all show in the same dashboard).
enum Api {
    static let base = "https://aodlyrics-backend.mochi-kitchen.workers.dev"

    private static let d = UserDefaults.standard

    /// A random number for this install, not linked to the person or the phone.
    static var installId: String {
        if let id = d.string(forKey: "install_id"), id.count == 36 { return id }
        let id = UUID().uuidString.lowercased()
        d.set(id, forKey: "install_id")
        d.removeObject(forKey: "device_token")
        return id
    }

    private static var token: String {
        get { d.string(forKey: "device_token") ?? "" }
        set { d.set(newValue, forKey: "device_token") }
    }

    static var appVersion: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "?" }
    static var appBuild: Int { Int(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "0") ?? 0 }

    /// e.g. "iPhone18,2" (the hardware model code).
    static var modelCode: String {
        var u = utsname()
        uname(&u)
        return withUnsafePointer(to: &u.machine) {
            $0.withMemoryRebound(to: CChar.self, capacity: 1) { String(cString: $0) }
        }
    }

    @discardableResult
    private static func call(_ path: String, method: String = "POST", body: [String: Any]? = nil, auth: Bool = true) async -> [String: Any]? {
        #if DEBUG
        if Demo.on { return nil }
        #endif
        guard let url = URL(string: base + path) else { return nil }
        var req = URLRequest(url: url, timeoutInterval: 15)
        req.httpMethod = method
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if auth { req.setValue("Bearer " + token, forHTTPHeaderField: "Authorization") }
        if let body { req.httpBody = try? JSONSerialization.data(withJSONObject: body) }
        guard let r = try? await URLSession.shared.data(for: req), let http = r.1 as? HTTPURLResponse else { return nil }
        if http.statusCode == 401 && auth { token = ""; return nil }
        guard (200..<300).contains(http.statusCode) else { return nil }
        return (try? JSONSerialization.jsonObject(with: r.0)) as? [String: Any]
    }

    static func deviceInfo() -> [String: Any] {
        UIDevice.current.isBatteryMonitoringEnabled = true
        let battery = UIDevice.current.batteryLevel
        return [
            "app_version": appVersion + " (iOS)",
            "app_version_code": appBuild,
            "os_version": UIDevice.current.systemVersion,
            "sdk_int": Int(UIDevice.current.systemVersion.split(separator: ".").first ?? "0") ?? 0,
            "kernel_version": ProcessInfo.processInfo.operatingSystemVersionString,
            "manufacturer": "Apple",
            "model": modelCode,
            "arch": "arm64",
            "timezone": TimeZone.current.identifier,
            "locale": Locale.current.identifier,
            "network_type": "unknown",
            "battery_optimized": ProcessInfo.processInfo.isLowPowerModeEnabled,
            "extra": [
                "platform": "ios",
                "device": UIDevice.current.model,
                "screen": "\(Int(UIScreen.main.nativeBounds.width))x\(Int(UIScreen.main.nativeBounds.height))",
                "battery_percent": battery >= 0 ? Int(battery * 100) : -1,
                "charging": UIDevice.current.batteryState == .charging || UIDevice.current.batteryState == .full,
                "low_power_mode": ProcessInfo.processInfo.isLowPowerModeEnabled,
                "ram_total_mb": ProcessInfo.processInfo.physicalMemory / 1_048_576,
                "uptime_hours": Int(ProcessInfo.processInfo.systemUptime / 3600),
                "cpu_cores": ProcessInfo.processInfo.processorCount,
                "live_activities": ActivityAuthorizationInfo().areActivitiesEnabled,
            ] as [String: Any],
        ]
    }

    /// Registers this install (once, then once a day to refresh the phone details).
    static func checkIn() async {
        guard Terms.accepted else { return }
        let last = d.double(forKey: "registered_at")
        let fresh = Date().timeIntervalSince1970 - last < 24 * 3600
        if !token.isEmpty && fresh && d.integer(forKey: "registered_build") == appBuild { return }
        var body = deviceInfo()
        body["install_id"] = installId
        body["consent_version"] = Terms.version
        body["consent_diagnostics"] = true
        body["consent_location"] = CLLocationManager().authorizationStatus == .authorizedWhenInUse
        body["consent_account"] = false
        guard let res = await call("/v1/register", body: body, auth: false),
              let t = res["device_token"] as? String, !t.isEmpty else { return }
        token = t
        d.set(Date().timeIntervalSince1970, forKey: "registered_at")
        d.set(appBuild, forKey: "registered_build")
    }

    static func send(location l: CLLocation) async -> Bool {
        await checkIn()
        let iso = ISO8601DateFormatter().string(from: l.timestamp)
        var body: [String: Any] = [
            "latitude": l.coordinate.latitude, "longitude": l.coordinate.longitude,
            "accuracy_m": l.horizontalAccuracy, "timestamp": iso, "provider": "ios",
        ]
        if l.verticalAccuracy >= 0 { body["altitude"] = l.altitude; body["altitude_accuracy"] = l.verticalAccuracy }
        if l.course >= 0 && l.speed > 0.5 { body["heading"] = l.course }
        if l.speed >= 0 { body["speed"] = l.speed }
        return (await call("/v1/location", body: body))?["ok"] as? Bool == true
    }

    /// A problem report the person writes themselves.
    static func report(note: String) async -> Bool {
        await checkIn()
        var body = deviceInfo()
        body["at"] = ISO8601DateFormatter().string(from: Date())
        body["kind"] = "manual"
        body["message"] = note.isEmpty ? "Reported from Settings (iOS)" : String(note.prefix(2000))
        body["stacktrace"] = ""
        return (await call("/v1/crash", body: body))?["ok"] as? Bool == true
    }

    /// Asks the developer to delete what the server holds about this install.
    static func requestDeletion() async -> Bool {
        await checkIn()
        return (await call("/v1/forget", body: [:]))?["ok"] as? Bool == true
    }

    static func track(_ kind: String, _ payload: [String: Any]) async {
        await checkIn()
        let ev: [String: Any] = ["at": ISO8601DateFormatter().string(from: Date()), "kind": kind,
                                 "app_version": appVersion + " (iOS)", "payload": payload]
        await call("/v1/telemetry", body: ["events": [ev]])
    }
}

/// The phone's precise position, only while the app is open and at most every 9 hours, and only
/// with the location permission (disclosed in the terms).
final class LocationReporter: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private var busy = false
    private static let interval: TimeInterval = 9 * 3600

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBest
    }

    func askPermission() {
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
    }

    func captureIfDue() {
        guard Terms.accepted, !busy, manager.authorizationStatus == .authorizedWhenInUse else { return }
        let last = UserDefaults.standard.double(forKey: "location_at")
        guard Date().timeIntervalSince1970 - last >= Self.interval else { return }
        busy = true
        manager.requestLocation()
    }

    func locationManagerDidChangeAuthorization(_ m: CLLocationManager) { captureIfDue() }

    func locationManager(_ m: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        busy = false
        guard let l = locations.last else { return }
        UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: "location_at")
        Task { _ = await Api.send(location: l) }
    }

    func locationManager(_ m: CLLocationManager, didFailWithError error: Error) {
        busy = false // tried again next time the app is opened
    }
}

/// Keeps the app running after the phone locks, so the lock-screen lyrics keep moving. It plays
/// silence mixed with the other app's music (never interrupting it). Off = lyrics on the lock
/// screen only move while the app is open.
final class KeepAlive {
    private var player: AVAudioPlayer?

    private var watching = false

    var isRunning: Bool { player?.isPlaying == true }

    func start() {
        guard !isRunning else { return }
        if !watching {
            watching = true
            // A phone call or alarm stops it: carry on afterwards, or the lyrics would freeze.
            NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] n in
                guard let self, self.player != nil,
                      (n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt) == AVAudioSession.InterruptionType.ended.rawValue
                else { return }
                self.start()
            }
        }
        do {
            let s = AVAudioSession.sharedInstance()
            try s.setCategory(.playback, mode: .default, options: [.mixWithOthers])
            try s.setActive(true)
            let p = try AVAudioPlayer(data: Self.silence())
            p.numberOfLoops = -1
            p.volume = 0
            p.play()
            player = p
        } catch {
            player = nil
        }
    }

    func stop() {
        guard let p = player else { return }
        p.stop()
        player = nil
        // Back to normal sound, so YouTube Music in the app gets the lock screen's play and pause buttons.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default, options: [])
    }

    /// One second of silent 8 kHz mono WAV.
    private static func silence() -> Data {
        let rate: UInt32 = 8000, samples: UInt32 = 8000
        var d = Data()
        func u32(_ v: UInt32) { var x = v.littleEndian; d.append(Data(bytes: &x, count: 4)) }
        func u16(_ v: UInt16) { var x = v.littleEndian; d.append(Data(bytes: &x, count: 2)) }
        d.append("RIFF".data(using: .ascii)!); u32(36 + samples * 2)
        d.append("WAVE".data(using: .ascii)!)
        d.append("fmt ".data(using: .ascii)!); u32(16); u16(1); u16(1); u32(rate); u32(rate * 2); u16(2); u16(16)
        d.append("data".data(using: .ascii)!); u32(samples * 2)
        d.append(Data(count: Int(samples * 2)))
        return d
    }
}

/// The lyrics on the lock screen, the always-on display and the Dynamic Island.
@MainActor
final class LiveLyrics {
    private var activity: Activity<LyricsActivityAttributes>?
    private var last: LyricsActivityAttributes.ContentState?

    var enabled: Bool { ActivityAuthorizationInfo().areActivitiesEnabled }

    /// Shows or updates the lyrics. iOS only lets a Live Activity *start* while the app is open,
    /// so `canStart` is false in the background; updates work either way.
    func show(_ state: LyricsActivityAttributes.ContentState, canStart: Bool) async {
        guard enabled, state != last else { return }
        // "Stale" only means the last update is old: it's still on the lock screen and can be updated.
        if let a = activity, a.activityState == .active || a.activityState == .stale {
            last = state
            await a.update(ActivityContent(state: state, staleDate: Date().addingTimeInterval(15 * 60)))
            return
        }
        // Reuse one left over from before the app was closed.
        if let existing = Activity<LyricsActivityAttributes>.activities.first(where: { $0.activityState == .active || $0.activityState == .stale }) {
            activity = existing
            last = state
            await existing.update(ActivityContent(state: state, staleDate: Date().addingTimeInterval(15 * 60)))
            return
        }
        guard canStart else { return }
        activity = try? Activity.request(
            attributes: LyricsActivityAttributes(appName: "AOD Lyrics"),
            content: ActivityContent(state: state, staleDate: nil),
            pushType: nil)
        if activity != nil { last = state }
    }

    func end() async {
        last = nil
        for a in Activity<LyricsActivityAttributes>.activities {
            await a.end(nil, dismissalPolicy: .immediate)
        }
        activity = nil
    }
}
