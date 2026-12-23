import Foundation

/// Terms of Use and Privacy Policy for the iPhone app. Raise `version` when the text changes in a
/// way people should agree to again.
enum Terms {
    static let version = 2
    static let effective = "24 December 2026"

    static var acceptedVersion: Int {
        get { UserDefaults.standard.integer(forKey: "terms_version") }
        set {
            UserDefaults.standard.set(newValue, forKey: "terms_version")
            UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: "terms_at")
        }
    }
    static var acceptedAt: Date? {
        let t = UserDefaults.standard.double(forKey: "terms_at")
        return t > 0 ? Date(timeIntervalSince1970: t) : nil
    }
    static var accepted: Bool { acceptedVersion >= version }

    static let sections: [(String, String)] = [
        ("About these terms",
         "These Terms of Use and this Privacy Policy explain the agreement between you and the developer of AOD Lyrics (\"the app\", \"we\", \"us\") for the iPhone version of the app. They describe what the app does, what it needs from your iPhone and why, what stays on your iPhone, what is sent to the developer, which outside services the app relies on, and the choices you have. By ticking the box and tapping \"Agree and continue\" you confirm that you have read and understood them and accept them, including sending feedback and app crash reports. If you do not agree, the app cannot be used, and nothing is collected or sent. These terms take effect on \(effective) and apply until they are replaced by an updated text, which the app will show you and ask you to accept again."),
        ("What the app does",
         "AOD Lyrics shows the lyrics of the song you are playing in Spotify, Apple Music or YouTube Music, line by line and in time with the music. It shows them full-screen inside the app, and on your lock screen, always-on display and Dynamic Island as a Live Activity. It looks up matching lyrics, saves them on your iPhone so the same song works offline next time, and moves to each line as it is sung. The app is not made by, affiliated with, or endorsed by Apple, Spotify, Google or YouTube, and all product names belong to their owners."),
        ("Permissions and access",
         "The app asks for access only when a feature needs it, and you can refuse or withdraw any of it in your iPhone's Settings at any time; the feature then stays off. Spotify: when you tap Connect Spotify, Spotify asks you to let AOD Lyrics see what you are playing; the app uses this only to read the current song, its position and whether it is paused, and keeps the sign-in in your iPhone's keychain. YouTube Music: the app opens the music.youtube.com website inside the app and reads the song name, artist, position and length from it; if you sign in there, you do so on Google's own page and the app does not see or store your password. Apple Music: if you choose it, iOS asks you to let the app read your music library, which it uses only to see the song the Music app is playing. Live Activities show the lyrics on your lock screen and always-on display. To keep those lyrics moving while your iPhone is locked, the app keeps running in the background by playing silence mixed with your music, which never interrupts or changes what you hear; you can turn this off in Settings. Location, if you allow it, is used as described below."),
        ("Information that stays on your iPhone",
         "Your settings, the lyrics the app has saved and your timing corrections are stored only in the app's own storage on your iPhone. Deleting the app deletes all of it."),
        ("Information sent to the developer",
         "So that the app can receive notices and so that problems can be found and fixed, it registers with the developer's server when you agree to these terms and checks in from time to time afterwards. For this it sends a random install number created on your iPhone (it is not linked to your name, Apple ID, phone number or the iPhone's hardware identifiers, and reinstalling creates a new one), the app's version, your iPhone's model code and iOS version, its memory, screen size, battery level and whether it is charging or in Low Power Mode, how long since it restarted, whether Live Activities are on, its language and time zone settings, and the choices you made on this screen. Each time the app connects, the server also records the IP address it connected from and the name of your internet provider. If you allow the app to use your location, it also sends your iPhone's precise position (latitude and longitude, how accurate it is, and altitude, direction and speed when you are moving) taken while you are using the app, at most once every nine hours; the app never takes your location in the background. This data is collected so the developer can improve the app and plan further updates. Only your most recent position is kept, and you can stop it at any time by turning off the app's location access in Settings. No song titles, artists, lyrics, contacts, messages, photos or account details are ever sent."),
        ("Feedback and app crash reports",
         "Sending feedback and app crash reports is a condition of using the app, because it is how problems on different iPhones are found and fixed. You agree to it by ticking \"Send feedback and app crash reports\" below, and the app cannot be used without it. Reports describe what went wrong and the iPhone details listed above, never lyrics, song names or anything that identifies you. If you no longer want to send them, delete the app; you can also ask for what has already been sent to be deleted with \"Request deletion of my data\" in Settings."),
        ("Outside services the app uses",
         "Lyrics are looked up in LRCLIB (lrclib.net), a free community lyrics database; the app sends it the song title, artist, album and length needed to find a match, and LRCLIB's own terms and privacy policy apply to that request. If you connect Spotify, the app asks Spotify what is playing, under Spotify's terms. If you open YouTube Music in the app, that website is run by Google under its own terms and privacy policy and can store cookies in the app, as it would in a browser. App downloads are hosted on GitHub. The developer's server runs on Cloudflare and stores its data in a Neon database; both act only as service providers for the developer. Each of these services may record technical details such as your IP address when your iPhone connects to it, as all internet services do."),
        ("How long information is kept",
         "Diagnostics are deleted automatically after 90 days, crash reports after 180 days, and the record of an install that has not checked in for 365 days is deleted with everything linked to it. The developer may shorten these periods at any time. You can ask for everything linked to your install to be deleted with \"Request deletion of my data\" in Settings. The request goes to the developer, who reviews it and carries it out; the app itself cannot delete anything on the server."),
        ("Your choices and rights",
         "You can read these terms again at any time from Settings. You can refuse or withdraw any permission, disconnect Spotify, not use YouTube Music, turn off the lock-screen lyrics or background updates, request deletion of the information held on the server about your install, and stop using the app by deleting it. Depending on where you live, data protection laws may give you further rights, for example to access, correct or erase information; to use them, send a request with \"Report a problem\" in Settings. Because the app does not know who you are, you may be asked for the install number shown in Settings."),
        ("Security",
         "All communication with the developer's server is encrypted with HTTPS. No system can be perfectly secure, but the developer takes reasonable steps to protect the information described here and keeps it to the minimum needed."),
        ("Acceptable use and lyrics",
         "The app is for your personal, non-commercial use. Lyrics are the property of their authors and publishers and are shown to you for personal enjoyment only; you must not copy, publish or redistribute them through the app. You must not misuse the app or its server or attempt to break their security. The developer may change, suspend or stop features or the service at any time."),
        ("No warranty and limitation of liability",
         "The app is provided free of charge, \"as is\" and \"as available\", without warranties of any kind, including that lyrics are accurate or complete or that the app will work on every iPhone without interruption. To the fullest extent permitted by law, the developer is not liable for any indirect, incidental or consequential loss, or for loss of data, arising from your use of the app. Nothing in these terms limits any right you have under consumer protection law that cannot be limited by agreement."),
        ("Children",
         "The app is not directed at children under 13 and does not knowingly collect information from them. If you are under the age required in your country to agree to these terms yourself, use the app only with the permission of a parent or guardian."),
        ("Changes to these terms",
         "If these terms change in a way that matters, the app will show the new text the next time you open it and ask you to accept it before you continue. The version you accepted and the date you accepted it are kept on your iPhone and with your install record on the server."),
    ]
}
