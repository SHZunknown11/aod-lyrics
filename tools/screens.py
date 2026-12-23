"""Runs the app on an emulator like a person would, checks it, and takes the screenshots.

Used by .github/workflows/android-screens.yml with debug builds of the app and of demoplayer.
The emulator stays offline, so nothing reaches the developer's server. The song and its words are made up.
"""
import hashlib, json, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

APP = "dev.aodlyrics"
OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)
failures = []

WORDS = """We folded all our wishes small
And lit them from below
A hundred little paper moons
Were waiting to let go

You counted down from seven
I forgot to hold my breath
The river caught the colours
And it carried what was left

Paper lanterns, paper lanterns
Drifting over town
Every light we ever gave away
Is slowly floating down

The night was soft as velvet
And the bridges leaned to see
You said that things worth keeping
Always find a way to leave

Paper lanterns, paper lanterns
Drifting over town
Every light we ever gave away
Is slowly floating down""".split("\n")
STEP = 6000


def adb(*a, check=False):
    return subprocess.run(["adb", *a], capture_output=True, text=True, check=check).stdout


def sh(cmd):
    return adb("shell", cmd)


def shot(name):
    with open(f"{OUT}/{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)


def nodes():
    for _ in range(4):
        sh("uiautomator dump /sdcard/ui.xml")
        x = adb("exec-out", "cat", "/sdcard/ui.xml")
        try:
            return list(ET.fromstring(x[x.index("<?xml"):]).iter("node"))
        except (ValueError, ET.ParseError):
            time.sleep(1)
    return []


def find(text, exact=False):
    for n in nodes():
        t = n.get("text") or n.get("content-desc") or ""
        if (t.lower() == text.lower()) if exact else (text.lower() in t.lower()):
            return n
    return None


def tap(text, exact=False, wait=8):
    end = time.time() + wait
    while time.time() < end:
        n = find(text, exact)
        if n is not None:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
            sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
            time.sleep(1.5)
            return True
        time.sleep(.5)
    return False


def expect(what, ok):
    print(("ok     " if ok else "FAILED ") + what, flush=True)
    if not ok:
        failures.append(what)
        shot("fail-" + re.sub(r"\W+", "-", what)[:50])


def scroll_a_bit():
    sh(f"input swipe {W // 2} {H * 6 // 10} {W // 2} {H * 35 // 100} 900")
    time.sleep(1)


def swipe_up(times=1):
    for _ in range(times):
        sh(f"input swipe {W // 2} {H * 6 // 10} {W // 2} {H * 2 // 10} 200")


W, H = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
SDK = int(sh("getprop ro.build.version.sdk"))
sh("svc wifi disable; svc data disable; cmd connectivity airplane-mode enable; settings put global airplane_mode_on 1")
sh("settings put system screen_off_timeout 600000; settings put secure doze_always_on 0")
sh("settings put global sysui_demo_allowed 1; input keyevent 82")
sh("settings put secure immersive_mode_confirmations confirmed")   # Android's one-time "Viewing full screen" tip


def tidy_status_bar():
    for c in ("enter", "clock -e hhmm 2130", "battery -e level 100 -e plugged false", "notifications -e visible false",
              "network -e airplane hide -e wifi show -e level 4 -e fully true"):
        sh(f"am broadcast -a com.android.systemui.demo -e command {c}")


tidy_status_bar()
sh("logcat -c")
print("proximity", adb("emu", "sensor", "set", "proximity", "10"), adb("emu", "sensor", "get", "proximity"))   # not in a pocket
adb("emu", "sensor", "set", "light", "80")

# ---- First start: terms ----
sh(f"am start -W -n {APP}/.MainActivity")
time.sleep(3)
expect("terms are shown first", find("Welcome to AOD Lyrics") is not None)
shot("01-terms")
tap("Send feedback and app crash reports")
n = find("Agree and continue", exact=True)
expect("agree waits for the end of the terms", n is not None and n.get("enabled") == "false")
swipe_up(70)
time.sleep(1)
n = find("Agree and continue", exact=True)
expect("agree works at the end", n is not None and n.get("enabled") == "true")
tap("Agree and continue", exact=True)
time.sleep(2)

# ---- Setup ----
if SDK >= 33:
    expect("asks to show notifications", tap("Allow", exact=True))
expect("no location question at the start", find("location") is None)
expect("first setup step", find("See which song is playing") is not None)
shot("02-setup")
tap("Allow", exact=True)
time.sleep(2)
expect("Allow opens Android's own setting", "Settings" in sh("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'"))
shot("03-android-setting")
sh(f"cmd notification allow_listener {APP}/{APP}.LyricsListenerService")
sh("input keyevent 4")
sh(f"am start -n {APP}/.MainActivity")
time.sleep(4)
if SDK >= 34:
    sh(f"appops set {APP} USE_FULL_SCREEN_INTENT allow")
    time.sleep(2)
time.sleep(3)
expect("setup finishes by itself", find("Let's set up your lyrics") is None)
expect("empty page says what to do", find("Play a song", exact=True) is not None)
shot("04-ready")

# ---- A song ----
lines = [{"t": 1000 + i * STEP, "x": w} for i, w in enumerate(WORDS)]
key = hashlib.sha1("paper lanterns|the demo band|200".encode()).hexdigest()
with open("/tmp/song.json", "w") as f:
    json.dump({"source": "LRCLIB", "estimated": False, "plain": "\n".join(WORDS), "synced": lines}, f)
adb("push", "/tmp/song.json", "/data/local/tmp/song.json")
sh("chmod 644 /data/local/tmp/song.json")
sh(f"run-as {APP} mkdir -p files/lyrics; run-as {APP} cp /data/local/tmp/song.json files/lyrics/{key}.json")
tap("Settings", exact=True)
expect("setup is ticked off in Settings", find("✓  See which song is playing") is not None)
shot("05-settings-top")
for _ in range(25):
    if find("Only follow YouTube Music and Spotify") is not None:
        break
    scroll_a_bit()
scroll_a_bit()
shot("06-settings-lyrics")
tap("Only follow YouTube Music and Spotify")   # so it follows the pretend player
expect("no unofficial lyrics option", find("unofficial") is None)
swipe_up(8)
time.sleep(1)
shot("07-settings-end")


def current():
    """The line that should be showing and whether it is on the screen."""
    return [n.get("text") for n in nodes() if (n.get("text") or "") in WORDS and n.get("text")]


sh("am start -n dev.aodlyrics.demoplayer/.PlayerActivity --ei seek_ms 68000 --ez paused true")
time.sleep(2)
sh(f"am start -n {APP}/.MainActivity")
tap("Lyrics", exact=True)
time.sleep(2)
expect("follows the song", find("Paper Lanterns") is not None and len(current()) > 3)
tidy_status_bar()
shot("08-lyrics")

tap("Sync by hand")
time.sleep(1)
shot("11-sync")
sh("input keyevent 4")
time.sleep(2)
expect("back returns to the lyrics", find("Lyrics timing") is not None)
tap("Later", exact=True)
expect("timing can be moved", find("0.5 s later") is not None)
tap("Reset", exact=True)

# ---- The lock-screen page ----
sh("am start -n dev.aodlyrics.demoplayer/.PlayerActivity --ei seek_ms 60000")
time.sleep(1)
sh(f"am start -n {APP}/.MainActivity")
time.sleep(4)
shot("14-playing")
sh("input keyevent 26")
time.sleep(6)
top = sh("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'")
if SDK >= 34:
    for l in sh("dumpsys activity service com.android.systemui/.SystemUIService NotifInterruptLog NotifHeadsUpLog").splitlines():
        if "aodlyrics" in l or "FSI" in l or "ull" in l[:200] and "ntent" in l:
            print("SYS", l[:230])
expect("the lyrics page opens when the screen turns off", "FakeAodActivity" in top)
shot("09-lock-screen")
time.sleep(7)
shot("10-lock-screen-later")
sh("input keyevent 26")
time.sleep(2)
sh("input keyevent 82")
sh("wm dismiss-keyguard")
sh(f"am start -n {APP}/.MainActivity")
time.sleep(2)

# ---- Two players taking turns: always the one that's playing ----
def player(extras):
    sh(f"am start -n dev.aodlyrics.demoplayer/.PlayerActivity {extras}")
    time.sleep(2)


def following():
    songs = re.findall(r"New song: '([^']*)'", adb("logcat", "-d", "-s", "AodLyrics:*"))
    return songs[-1] if songs else None


player("--ei seek_ms 60000 --ez paused true")
player("--ez other true")
expect("switches to the player that starts", following() == "Second Song")
player("--ez other true --ez paused true")
player("--ei seek_ms 60000")
expect("and back again", following() == "Paper Lanterns")
player("--ez other true --ez paused true")
expect("a paused player doesn't take over", following() == "Paper Lanterns")
sh(f"am start -n {APP}/.MainActivity")
time.sleep(2)

# ---- Largest text, and opening the app with nothing playing ----
sh("settings put system font_scale 1.3")
sh(f"am start -n {APP}/.MainActivity")
time.sleep(3)
shot("12-large-text")
sh("am start -n dev.aodlyrics.demoplayer/.PlayerActivity --ez stop true")
time.sleep(1)
sh(f"am force-stop {APP}; am start -W -n {APP}/.MainActivity")
time.sleep(4)
expect("opening it with nothing playing shows what to do", find("Play a song", exact=True) is not None)
shot("13-nothing-playing")
sh("settings put system font_scale 1.0")

print(adb("logcat", "-d", "-s", "AodLyrics:*")[-6000:])
crash = [l for l in adb("logcat", "-d", "-b", "crash").splitlines() if APP in l]
expect("no crashes", not crash)
print("\n".join(crash[:40]))
print(f"{len(failures)} failed")
sys.exit(1 if failures else 0)
