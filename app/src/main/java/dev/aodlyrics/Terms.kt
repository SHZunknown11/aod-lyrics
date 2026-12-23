package dev.aodlyrics

/**
 * The Terms of Use and Privacy Policy shown before first use. Raise [VERSION] (or terms_version in
 * the dashboard) whenever the text changes in a way people should agree to again.
 */
object Terms {
    const val VERSION = 5
    const val EFFECTIVE = "7 December 2026"
    /** Contact email for the terms and problem reports. Empty until the developer provides one. */
    const val CONTACT = ""

    /** Heading → paragraph pairs, in reading order. */
    val sections: List<Pair<String, String>> = listOf(
        "About these terms" to
            "These Terms of Use and this Privacy Policy explain the agreement between you and the developer of AOD Lyrics " +
            "(\"the app\", \"we\", \"us\"). They describe what the app does, what it needs from your phone and why, what " +
            "information stays on your phone, what little information is sent to the developer and under which " +
            "conditions, which outside services the app relies on, and the choices you have at any time. Please read them " +
            "in full. By tapping \"Agree and continue\" you confirm that you have read and understood them and that you " +
            "accept them. If you do not agree, tap \"Decline\" and do not use the app; nothing is collected or sent if you " +
            "decline. These terms take effect on $EFFECTIVE and apply to this version of the app and to later versions " +
            "until they are replaced by an updated text, which the app will show you and ask you to accept again.",

        "What the app does" to
            "AOD Lyrics shows the lyrics of the song you are playing in YouTube Music or Spotify, line by line and in time with the " +
            "music, on your lock screen and on a dark always-on page designed to use as little power as possible. It can " +
            "also show the next turn and a simple outline map while Google Maps is giving you directions. The app reads " +
            "the song title, artist, length and playback position that the music app shares with your phone, looks up " +
            "matching lyrics, saves them on your phone so the same song works offline next time, and draws the current " +
            "line. The app is not made by, affiliated with, or endorsed by Google, YouTube, Spotify, OPPO or any phone maker, and " +
            "all product names belong to their owners.",

        "Permissions and why they are needed" to
            "The app asks for permissions only when a feature needs them, and you can refuse or withdraw any of them in " +
            "your phone's settings at any time; features that depend on a refused permission simply stay off. " +
            "Notification access lets the app see which song YouTube Music or Spotify is playing and, if you turn on directions, the " +
            "turn instructions Google Maps shows; the app ignores the content of every other app's notifications and never " +
            "stores or sends them. Permission to post notifications lets the app show the current line and its controls. " +
            "Full-screen and show-over-lock-screen access lets the always-on lyrics page appear when the screen turns off. " +
            "An exemption from battery optimisation stops some phones from closing the app in the background, which would " +
            "otherwise stop the lyrics; the app is built to use very little battery either way. " +
            (if (BuildConfig.PLAY)
                "Location, if you allow it, is used only to draw the roads around you on the directions map while Google " +
                "Maps is giving you directions; it is never sent to the developer. If you refuse location, the app still " +
                "works without the map. "
            else
                "Location, if you allow it, is used " +
                "for two things: to draw the roads around you on the directions map, and to send your precise location to the " +
                "developer as described below. If you refuse location, the app still works without the map and no location " +
                "is sent. ") +
            "Internet access is used to download lyrics and map outlines and, as described " +
            "below, to talk to the developer's server.",

        "Information that stays on your phone" to
            "Your settings, the lyrics the app has saved, any timing corrections or lyrics you synced yourself, and saved " +
            "map areas are stored only in the app's private storage on your phone. They are not uploaded anywhere. If you " +
            "create a backup, the backup file goes where you choose to save it and is under your control. Uninstalling the " +
            "app, or clearing its storage in your phone's settings, deletes all of this.",

        "Information sent to the developer in every case" to
            "So that the app can receive settings changes, important notices, security fixes and updates, it registers " +
            "with the developer's server the first time it starts after you agree, and checks in from time to time " +
            "afterwards. For this it sends a random install number created on your phone (it is not linked to your name, " +
            "account, phone number or the phone's hardware identifiers, and a reinstall creates a new one), the app's " +
            "version, your phone's maker, model, build number, kernel version, security patch level, chip and processor " +
            "type, Android version, the amount of memory and storage and how much is free, screen size, battery level and " +
            "whether it is charging, how long since the phone restarted, your mobile network operator's name and SIM " +
            "country, your phone's language and time zone setting, whether you are on Wi-Fi or mobile data, which of the " +
            "app's permissions are granted, whether battery optimisation is on for the app, and the choices you made on " +
            "this screen. Each time the app connects, the server also records the IP address it connected from and the " +
            "name of your internet provider. " +
            (if (BuildConfig.PLAY)
                "Your location is never sent. This data is collected so the developer can improve the app and plan " +
                "further updates."
            else
                "If you allow the app to use your location, it also sends your phone's precise " +
                "position — latitude and longitude, how accurate it is in metres, and altitude, direction and speed when you " +
                "are moving — taken while you are using the app (when you open it, or when the lyrics page is on your screen), " +
                "at most once every nine hours. The app does not take your location purely in the background or while the " +
                "screen is off. This data is collected so the developer can improve the app and plan further updates. Only " +
                "your most recent position is kept, replacing the last, and it is deleted with the rest of your install's " +
                "data; you can stop it at any time by removing the app's location permission in your phone's settings."),

        "How this information is used" to
            "The server uses all of this to send your phone the right settings and updates, to protect the service from " +
            "abuse, to understand where and on which phones the app is used, and to investigate problems. No song titles, " +
            "artists, lyrics, contacts, messages, photos or account details are ever sent.",

        "Feedback and app crash reports" to
            "Sending feedback and app crash reports is a condition of using the app: it is how problems on the many " +
            "different phones the app runs on are found and fixed. You agree to it by ticking \"Send feedback and app " +
            "crash reports\" below, and the app cannot be used without it. The app then sends crash reports and " +
            "occasional diagnostics. A crash report contains the error message and the list of the app's " +
            "own program steps that led to it, plus the phone details listed above. Diagnostics say which of the app's " +
            "features are switched on, which permissions are granted (only yes or no), how many times things like lyrics " +
            "or map downloads failed, and which settings version the app is using. Before anything is saved for sending, the app removes " +
            "anything that looks like an email address, phone number, long number, file location or map position, and it " +
            "never includes song names, lyrics or location. Reports are kept on your phone until there is a network and " +
            "are then sent in small batches. If you no longer want to send them, uninstall the app; you can also " +
            "ask for what has already been sent to be deleted with \"Request deletion of my data\" in Settings. If you use \"Report a problem\", the report you send by hand " +
            "includes the app's recent log so the developer can see what went wrong.",

        "Outside services the app uses" to
            "Lyrics are looked up in LRCLIB (lrclib.net), a free community lyrics database; the app sends it the song " +
            "title, artist, album and length needed to find a match, as any lyrics app must, and LRCLIB's own terms and " +
            "privacy policy apply to that request. " +
            (if (BuildConfig.PLAY) "" else
                "If you turn on the experimental YouTube Music lyrics option, the app " +
                "asks YouTube Music for lyrics in the same way the YouTube Music app does. ") +
            "Map outlines for the directions " +
            "feature come from public OpenStreetMap servers (Overpass), which receive the area around you that is needed " +
            "to draw the roads; OpenStreetMap data is © OpenStreetMap contributors and available under the Open Database " +
            "License. " +
            (if (BuildConfig.PLAY) "The app is delivered by Google Play. " else "App downloads are hosted on GitHub. ") +
            "The developer's server runs on Cloudflare and stores its data in " +
            "a Neon database; both act only as service providers for the developer and process the information above on " +
            "the developer's behalf. Each of these services may record technical details such as your IP address when your " +
            "phone connects to it, as all internet services do; the developer's server stores your IP address with " +
            "your install record, as described above.",

        "How long information is kept" to
            "Diagnostics are deleted automatically after 90 days, crash reports after 180 days, and the record of an " +
            "install that has not checked in for 365 days is deleted with everything linked to it. The developer may " +
            "shorten these periods at any time. You can ask for everything linked to your install to be deleted with " +
            "\"Request deletion of my data\" in Settings. The request goes to the developer, who reviews it and " +
            "carries it out; the app itself cannot delete anything on the server.",

        "Your choices and rights" to
            "You can read these terms again at any time from Settings. You can refuse or " +
            "withdraw any permission, request deletion of the information held on the server about your install, export your settings " +
            "and lyrics with a backup, and stop using the app by uninstalling it. Depending on where you live, data " +
            "protection laws such as India's Digital Personal Data Protection Act or the European GDPR may give you further " +
            "rights, for example to access, correct or erase information or to complain to a regulator; to use them, " +
            "send a request with \"Report a problem\" in Settings. Because the app does not know who you are, you may be asked for " +
            "the install number shown in Settings so the right records can be found.",

        "Security" to
            "All communication with the developer's server is encrypted with HTTPS. The settings the server sends are " +
            "digitally signed, and the app refuses any settings whose signature does not match the key built into the " +
            "app, so they cannot be changed in transit. " +
            (if (BuildConfig.PLAY) "Updates come only through Google Play. " else
                "Updates are only offered from secure addresses, and Android itself " +
                "refuses to install an update that is not signed with the same key as the app you have. ") +
            "No system can be " +
            "perfectly secure, but the developer takes reasonable steps to protect the information described here and " +
            "keeps it to the minimum needed.",

        "Driving safety" to
            "The directions display is a passive, glanceable aid meant to reduce the need to unlock or handle your phone. " +
            "It is not a navigation system, can be incomplete, out of date or late, and must never be relied on instead of " +
            "road signs, traffic rules and your own judgement. Do not interact with your phone while driving. Mount the " +
            "phone legally and safely, and obey the laws of the place where you drive. You are solely responsible for how " +
            "you use the app on the road.",

        "Acceptable use and lyrics" to
            "The app is for your personal, non-commercial use. Lyrics are the property of their authors and publishers and " +
            "are shown to you for personal enjoyment only; you must not copy, publish or redistribute them through the app. " +
            "You must not misuse the app or its server, attempt to break their security, overload them, or use them to " +
            "send false information. The developer may change, suspend or limit features, put the service into " +
            "maintenance, require a newer version for security reasons, or stop the service, at any time and without notice.",

        "No warranty and limitation of liability" to
            "The app is provided free of charge, \"as is\" and \"as available\", without warranties of any kind, express or " +
            "implied, including any warranty that lyrics are accurate or complete, that maps are correct, or that the app " +
            "will work on every phone without interruption or error. To the fullest extent permitted by law, the developer " +
            "is not liable for any indirect, incidental or consequential loss, for loss of data, or for any loss or harm " +
            "arising from your use of the app, including while driving. Nothing in these terms limits any right you have " +
            "under consumer protection law that cannot be limited by agreement.",

        "Children" to
            "The app is not directed at children under 13 and does not knowingly collect information from them. If you " +
            "are under the age required in your country to agree to these terms yourself, use the app only with the " +
            "permission of a parent or guardian, who should read these terms with you.",

        "Changes to these terms" to
            "If these terms change in a way that matters, the app will show the new text the next time you open it and ask " +
            "you to accept it before you continue. Minor corrections that do not change your rights may be made without " +
            "asking again. The version you accepted and the date you accepted it are kept on your phone and with your " +
            "install record on the server.",
    )
}
