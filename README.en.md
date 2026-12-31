<div align="right">

<a href="README.md">简体中文</a> · <b>English</b>

</div>

<p align="center">
  <img src="docs/app-icon.png" width="96" alt="LiveNotify app icon" />
</p>

<h1 align="center">LiveNotify · Stream Alerts</h1>

<p align="center">
  <b>One notification, straight to the live room, the moment a streamer you follow goes live.</b><br />
  An open-source, multi-platform live-stream reminder for Android · no account · no server · no telemetry
</p>

<p align="center">
  <a href="https://github.com/xyzOvO/LiveNotify/releases/latest"><img src="https://img.shields.io/github/v/release/xyzOvO/LiveNotify?style=flat-square" alt="Release" /></a>
  <a href="https://github.com/xyzOvO/LiveNotify/stargazers"><img src="https://img.shields.io/github/stars/xyzOvO/LiveNotify?style=flat-square" alt="Stars" /></a>
  <a href="https://github.com/xyzOvO/LiveNotify/blob/main/LICENSE"><img src="https://img.shields.io/github/license/xyzOvO/LiveNotify?style=flat-square" alt="License" /></a>
  <img src="https://img.shields.io/badge/platform-Android-3DDC84?style=flat-square" alt="Android" />
  <img src="https://img.shields.io/badge/Kotlin-1.9.25-7F52FF?style=flat-square" alt="Kotlin" />
  <img src="https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?style=flat-square" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/minSdk-26-3DDC84?style=flat-square" alt="minSdk 26" />
</p>

<p align="center">
  <a href="#download">📲 Download</a> ·
  <a href="#features">✨ Features</a> ·
  <a href="#ui">🖼 Screens &amp; UI</a> ·
  <a href="#platforms">🎯 Platforms</a> ·
  <a href="#build">🛠 Build</a> ·
  <a href="#faq">❓ FAQ</a> ·
  <a href="#internals">🧩 How It Works</a> ·
  <a href="#bili-stats">📈 Bilibili Stats</a> ·
  <a href="#compliance">⚖️ Compliance</a> ·
  <a href="#license">📄 License</a>
</p>

<!-- Centered + responsive: GitHub's markdown-body applies max-width:100% to img, so narrow screens shrink automatically without inline styles -->
<p align="center">
  <img src="docs/screenshot-main-search.png" width="420" alt="Home screen with search expanded: sticky search field, platform filter chips, and four streamer cards from Bilibili / Douyin / Douyu / Huya" />
</p>
<p align="center">
  <sub><b>Home screen (search expanded)</b> · sticky search field / filter chips / four platform cards · closing search reveals the magnifier entry (see <a href="#ui">🖼 Screens &amp; UI</a>)</sub>
</p>

Supports **Bilibili / Douyin / Douyu / Huya**. A foreground service polls in the background (120 seconds by default), posts a local notification when someone goes live, and **tapping it opens the live room directly**; the notification is cleared once the stream is confirmed offline. Regaining network connectivity triggers an immediate extra check instead of waiting a whole interval. Each card shows "live for…" or "last live 5 days ago", so the state of every platform is visible at a glance. If a streamer retitles the stream mid-broadcast, that gets one notification of its own — once per session; later title edits only update that same notification silently.

There is also an optional **Bilibili stats page**: follower count, guard count, room follower count and live state come from Bilibili's official public endpoints as current values, and follower / guard curves are accumulated on-device per day. Monthly audience trends, career totals and interaction analysis depend on message-level data and are unavailable for now after the original source shut down; the UI keeps a note.

> [!WARNING]
> **LiveNotify is free and open source, forever.** If you paid for it anywhere, you were scammed — request a refund. Any paid build is a repackaged fraud and has nothing to do with this project.

> [!NOTE]
> Released under the **MIT License** (keep the copyright notice when reusing code). This is a **personal Android app** with no affiliation, partnership, or authorisation from any streaming platform. Platform names and icons are used only to identify the source platform; trademarks belong to their respective owners. **The in-app UI is Chinese only** — this English README documents that Chinese interface; no English locale is shipped.

---

<a id="download"></a>

## 📲 Download

> **Requires Android 8.0 (API 26) or newer.** The APK is release-signed, so allow "install unknown apps" for the first install.

- Grab `app-release.apk` from **[Releases](https://github.com/xyzOvO/LiveNotify/releases/latest)** — signed with the release key, ready to install
- Or build it yourself (see [🛠 Build](#build))

Two things to do after installing, or notifications may never arrive:

1. **Allow notifications**: Android 13+ asks on first launch; if you dismissed it, enable it under System Settings → Apps → Notifications.
2. **Allow background execution**: turn off battery optimisation in the app's settings and whitelist it in the system "Auto-start / background run" list (especially on MIUI / ColorOS / HarmonyOS).

To add a streamer: tap **+** at the bottom right and paste a room URL or a room ID, e.g.
`https://live.bilibili.com/21452505`, `https://live.douyin.com/629458933`, `https://www.douyu.com/71415`, `https://www.huya.com/520520`.

> When you pick a platform manually, **a plain numeric room ID is enough** on all four platforms — no need to hunt down a URL first.

---

<a id="features"></a>

## ✨ Features

### 🔎 Polling & Scheduling

| Feature | Details |
|---|---|
| **Multi-platform** | Bilibili / Douyin / Douyu / Huya behind a pluggable platform layer — adding one means implementing a single interface |
| **Fixed-period polling** | Set 120 s and the next round starts exactly 120 s after this round *started*; request time is already included. A round that overruns skips to the next slot instead of catching up with back-to-back runs |
| **No network, no requests** | When the active network fails the system connectivity check, the whole round is skipped: no requests, no error counters, no state changes. The foreground notification and home screen say "Waiting for network" (or "Waiting for Wi-Fi" when Wi-Fi-only mode is on) |
| **Reconnect wakes the poller** | A system network callback triggers one immediate check when connectivity returns (airplane mode off, etc.), with a 60 s cooldown to avoid churn — no waiting out the rest of the interval |
| **Rate limits aren't mistaken for offline** | If Bilibili's batch endpoint rate-limits or returns partial data, the missing streamer is treated as a retryable failure and keeps its last state — not flipped to offline with its pending alert cleared |
| **Three guards against false alarms** | State transition + consecutive confirmations + per-session deduplication, so a flaky network cannot fake a "just went live" event |
| **Extra round on session switches** | When a streamer ends one session and immediately starts another, the alert waits for one more confirmation instead of firing on the first observation — platforms occasionally jitter the start time, which would otherwise ring twice for the same stream |
| **Battery & data friendly** | Bilibili's batch endpoint handles 20 streamers in one request; polling slows down on mobile data; optional Wi-Fi-only mode; zero requests while offline |
| **Honest status** | If the service is not running, notification permission is off, or a round was skipped, the UI says so explicitly instead of claiming "all quiet" |

### 🔔 Notifications & Catch-up

| Feature | Details |
|---|---|
| **Live notification** | Tapping it opens the live room; one notification per session, plus a cooldown. The alert is actively cleared once the offline state is confirmed — a single failed check or network blip won't remove it |
| **Title-change alert** | If the streamer retitles the stream while live, that earns a notification of its own; **once per session** — later edits only update the text of that same notification and never ring again. It fires only when the stream was already live and is still confirmed live this round, so a teaser title edited after the stream ends does not count. It reuses the live alert's channel and quiet-hours settings; no new channel is added |
| **Adjustable alert style** | Sound and vibration for live alerts can be toggled separately (notification channels on Android 8+) |
| **Hide the persistent notification** | A foreground service must keep one notification; it can be minimised to the lowest visibility or disabled entirely in the system channel settings |
| **Missed alerts are re-sent** | If notification permission or the live-alert channel is off, that session is *not* marked as notified. Once permission is back, the next round re-sends it; alerts older than 30 minutes are dropped (alerts suppressed by quiet hours never enter the queue at all) |
| **Quiet hours** | Optional night-time silence; polling keeps running, just with a longer interval |
| **Cooldown floor** | The alert cooldown now has a 1-minute minimum; it can no longer be set to 0, which switched off the only time-based fallback |
| **Clock rollback** | If the system clock jumps backwards, the cooldown is treated as still running, so a rollback cannot let alerts ring back to back |

### 📋 Follow List

| Feature | Details |
|---|---|
| **Last live time** | Cards show "Live for 1 h 23 m" or "Last live 5 days ago · 10-23 15:26" |
| **Search & filter** | Search by nickname or room ID, filter by platform, show live only, show invalid only; live result count and a one-tap "clear filters" / "add streamer" empty state |
| **Show invalid only** | Narrow the list to entries that have gone invalid, so streamers whose accounts or rooms are gone can be dealt with in one pass instead of being hunted down in a healthy list |
| **Tap / long-press to manage** | Cards never navigate on their own — both gestures open the action sheet: open room / copy link / Bilibili stats / pause / remove |
| **Share-sheet import** | Share a live-room text from Bilibili, Douyin, etc. → choose "开播提醒" → the platform is detected and the field is prefilled; nothing is added until you confirm |
| **Pause / resume** | A paused card stays in the list but is not polled or notified; resuming aligns with the current session so an ongoing stream is not reported as new. Removing or pausing a streamer also withdraws that streamer's notification, so the shade is left without orphans |
| **Remove invalid streamers** | Clears every invalid entry in one tap; the action only appears when such entries actually exist, so a healthy list never carries it |
| **Empty-state guidance** | With nothing followed, an "Add your first streamer" button plus the real state of notification permission / battery optimisation / auto-start — whichever is missing is visible on the spot |
| **Add failures explain themselves** | Three distinct messages: platform not recognised, no streamer found in that ID or link, and network unreachable — instead of one catch-all "could not resolve" |
| **Background polling failures are surfaced** | If the streamer is added but background polling did not start, the app says so instead of a bare "Added" |
| **Undo reports conflicts** | Delete a streamer and tap "Undo": a conflict with a later change is reported rather than silently swallowed |
| **Backup & restore** | Export / import JSON to a local file for a new phone or a reinstall; cookies, live state and cooldowns are deliberately excluded. Import shows a preview ("N added / M skipped — already present") before writing, then writes streamers and settings as one unit — any failure rolls everything back and never overwrites existing notes or pause states |
| **Fully local** | No account, no server, no analytics. Everything lives in a local Room database |
| **Home-screen widget** | See who's live right on your home screen: circular avatar + nickname + stream title + platform icon, in a dark "live marquee" style that follows the app theme (light / dark); a single scrollable list shows every live streamer — scroll up and down to see them all, and the widget size only changes how many rows are visible at once, never the item count; tap a streamer to open their room, status dots reflect the real detection state, empty state when nobody is live. A one-tap "Add to home screen" entry lives in Settings. Refreshes with each polling round — no second polling loop; offline / waiting-for-Wi-Fi / stale states are shown honestly |

### 📊 Data, Updates & Reliability

| Feature | Details |
|---|---|
| **Bilibili stats (current values)** | Long-press a Bilibili streamer → follower count, guard count, room follower count and live state, plus avatar / nickname / title — all read from Bilibili's official public endpoints as current values, each block labelled with its fetch time |
| **Bilibili stats (history curves)** | Follower and guard curves are accumulated on-device, one point per day: every view or refresh records that day's value, so a curve only forms after sustained use; a new device or cleared data starts from zero |
| **Cached Bilibili stats** | The last successful result is stored locally: reopening shows the cache with an "updated X ago" label and keeps it even when stale; only a manual refresh hits the network, and a failed refresh keeps the old data |
| **Bilibili stats (currently unavailable)** | Monthly audience trend, career totals and interaction-event details depend on message-level data; with the original data source shut down they are unavailable for now, and the UI keeps an explanatory notice |
| **In-app updater** | Silently checks GitHub Releases on launch: current vs. latest version side by side, full changelog, byte-level download progress, in-place retry, SHA-256 verification, signature comparison, then the system installer |
| **Data you can trust** | Migration tests run the full chain on real SQLite from v1 / v2 / v3 / v7 (now up to v8), compare every column against the committed schema snapshot, and verify pause state and dedup fields row by row. Release CI verifies the signing fingerprint, that versionName / versionCode match the tag, and ships a SHA-256 checksum alongside the APK |
| **Local-only run log** | Detection failures and undelivered alerts are redacted and written to a local Room table (auto-pruned at 7 days or 5000 rows); the diagnostics page shows "Recent issues". Reports contain no cookie / token and can be copied or filed via GitHub Issues |
| **Settings explain the impact** | Grouped into five sections: Polling / Notifications / Background permissions / Data / Other, with a status card showing the effective interval, last round duration (red when it overruns), current network, next check time and pending alert count |

---

<a id="ui"></a>

## 🖼 Screens & UI

### 🧭 Home at a Glance

The cover screenshot reads top-to-bottom as follows. **One streamer per platform, unchanged from the screenshot — no names or room IDs were swapped**:

| # | Area | What it shows |
|---|---|---|
| 1 | Title bar | "开播提醒" plus refresh / settings icons; below it the status line reads "监控中 · N / 4 位正在直播" (N of 4 live) or "监控中 · 4 位都很安静" (all quiet), with a green or grey dot depending on the real state |
| 2 | Polling card | "后台检测已开启 / 基础间隔 120 秒 · 上次 刚刚" (polling on; base interval 120 s; last run just now) and an on/off switch. It says *base* interval because mobile data and quiet hours stretch it; "last run" follows the real check |
| 3 | List header | With search closed: "关注的主播" (followed streamers) + "点击或长按管理" + **the magnifier (search entry) on the right**. Once expanded the magnifier disappears; with filters active the right side shows "N / total" |
| 4 | **Search bar (after tapping the magnifier)** | A sticky input "搜索昵称 / 房间号 / 短号" (search nickname / room ID / short ID) with clear / close icons and a "Cancel" button; below it a horizontally scrollable chip row: All platforms / Bilibili / Douyin / Douyu / Huya / Live only |
| 5 | Streamer cards × 4 | See the table below |
| 6 | Bottom-right **+** | Add a streamer; hidden while search is open so the keyboard does not cover the results |

> The cover was re-shot on 2026-11-07 (updated again after v1.0.12) with **search expanded**: one example streamer per platform, the same names and room IDs, and the search placeholder now matches the current build. At the time of the shot the Bilibili example streamer was live — that card has a soft red highlight and shows "Live for…" — while the other three were offline. The Douyin card shows the `web_rid` returned by the platform (its stable room identifier) — the short ID in the example link points to the same streamer.

| Platform | Streamer | Room ID (example link) | When the cover was shot |
|---|---|---|---|
| **Bilibili** | Example streamer A | `21452505` | 🔴 Live |
| **Douyin** | Example streamer B | `629458933` | ⚪ Offline |
| **Douyu** | Example streamer C | `71415` | ⚪ Offline |
| **Huya** | Example streamer D | `520520` | ⚪ Offline |

Every card shows the avatar (with a platform badge in the bottom-right corner), nickname, platform and room ID, stream title (the previous stream's title while offline), live-time line and a state badge. While live, the whole card gets a soft red highlight and shows "Live for N h N m"; when offline it shows "Last live…" or "No live history yet".

### 🏠 Home-screen Widget

Two ways to add it: Settings → "Desktop widget" → "Add to home screen" for a one-tap system request, or long-press the home screen → Widgets → "开播提醒". Dark "live marquee" style: deep ink background, coral-red count pill, circular avatars with a LIVE dot, warm-white text; colours follow the app theme, so switching to light mode turns it white automatically.

| Size | What it shows |
|---|---|
| Any size | Top line "monitor status + N/M live"; below it a single scrollable list showing every live streamer (avatar / nickname / title / platform icon). Scroll to see them all — the widget size only changes how many rows are visible at once, never the item count, and there is no overflow hint text |

Tap a streamer to open their live room; tap the blank area to open the app. Status dots match their labels: normal is green, while service-off / no-network / waiting-for-Wi-Fi / fetching / stale each have their own colour and wording — never a fake "all good". The widget refreshes with each polling round at no extra battery cost.

> Some Chinese OEM launchers (MIUI, for example) report support for one-tap pinning but silently ignore the request. In that case a manual three-step guide pops up 2 seconds after you tap, instead of a fake "request sent" message.

### 👆 Interaction Map

| Area | Action | Behaviour |
|---|---|---|
| Home | Tap / long-press a card | Opens the same action sheet; the card itself never navigates, so accidental taps are harmless |
| Home | Pull to refresh / refresh icon | Runs a round immediately; the refresh icon spins and repeated taps are ignored while running |
| Home | Tap the magnifier next to the list header | Expands the sticky search bar and filter chips, and focuses the input |
| Search | Type a nickname / room ID / Bilibili short ID | Filters live, header shows "N / total"; the keyboard is dismissed automatically when you scroll the results |
| Search | Tap × in the input / "Cancel" / Back | With text: × clears it, a second tap closes search; "Cancel" and the Back key also close it — Back only collapses search, it never exits the app |
| Filter chips | Pick a platform / "Live only" / "Invalid only" | Filters stack; tap the same chip again to clear it. On narrow screens the chips scroll horizontally instead of eating half the screen |
| Empty result | "Clear filters" / "Add streamer" | Returns to the full list, or opens the add dialog directly |
| Empty list | "Add your first streamer" | The entry point when nothing is followed, with the real state of notification permission / battery optimisation / auto-start listed beside it |
| Action sheet | Open room / copy link / follower stats / pause or resume / remove | "Follower stats" appears for Bilibili streamers only; a paused card stays in the list but is not polled; an invalid entry also offers "Remove invalid" |
| Add | Bottom-right **+** | Paste a URL / room ID / a whole share text; platform can be forced (Auto / Bilibili / Douyin / Douyu / Huya) |
| Add | Entering a Douyin number | Says up front that a Douyin number can only be resolved while the streamer is live, and that pasting the room link works just as well — no waiting on a resolution that cannot succeed |
| Add | "识别主播" (Identify) → "确认添加" (Confirm) | **Identify first, confirm second**: the dialog shows platform, nickname, room ID and the resolved result. "返回修改" (Go back) returns to editing; nothing is written automatically |
| System share | Share a room text from another app → choose "开播提醒" | Prefills and detects the platform, still requires your confirmation |
| Remove | Tap "Undo" after deleting | A conflict with a later change is reported as a failed undo instead of failing silently |
| Settings | Status card | Whether the service is actually running, the effective interval, last round duration (red when it overruns), current network, next check time, pending alert count, last check time, followed-streamer count and quiet-hours state |
| Settings | Polling / Notifications / Background permissions / Data / Other | Polling: interval, Wi-Fi only, confirmation count; Notifications: sound & vibration, test notification, quiet hours, hide persistent notification, channel settings; Background permissions: auto-start, battery optimisation, notification permission with shortcuts, plus the "N live alerts pending re-send" notice; Data: backup & restore, Bilibili stats, Douyin cookie; Other: check for updates |
| Settings | Back key / back swipe | Returns to the home screen instead of leaving the app |
| Diagnostics | "View / copy diagnostic report" / "Feedback" | Summarises background service state, next check time, pending alerts, per-platform state and recent issues; the report contains no cookie / token and can be copied or filed via GitHub Issues (it never opens a new issue for you) |
| Other · update card | "下载并安装" (Download & install) / "以后再说" (Later) | An inline card on the Settings page (not a dialog): current vs. latest version and the full changelog, byte-level progress; "Later" remembers that version, though a manual check still shows it |

Each avatar carries the official platform badge in its bottom-right corner. Live cards get a soft red highlight with a breathing outline, and relative timestamps refresh every 20 seconds.

<p align="center">
  <img src="docs/screenshot-actions.png" width="240" alt="Action sheet opened by tapping or long-pressing a card" />
  <img src="docs/screenshot-add.png" width="240" alt="Add confirmation page: the resolved platform, nickname and room ID, with Go back / Confirm buttons" />
  <img src="docs/screenshot-settings.png" width="240" alt="Settings: polling status card and five grouped sections" />
</p>
<p align="center">
  <sub><b>Action sheet</b> tap or long-press　·　<b>Add streamer</b> identify, then confirm　·　<b>Settings</b> real service state and the effect of every option</sub>
</p>

<p align="center">
  <img src="docs/screenshot-fans.png" width="240" alt="Bilibili stats: follower and guard overview with the on-device daily follower curve" />
  <img src="docs/screenshot-career.png" width="240" alt="Monthly audience and career totals screen (unavailable since the original source shut down; screenshot kept)" />
  <img src="docs/screenshot-interaction.png" width="240" alt="Interaction events screen (unavailable since the original source shut down; screenshot kept)" />
</p>
<p align="center">
  <sub><b>Followers and guards</b> current values + on-device daily curve　·　<b>Monthly audience / career totals / interaction events</b> unavailable since the original source shut down; screenshots kept as a UI record<br/>Sample figures are redacted</sub>
</p>

> Every number is labelled with its scope: follower, guard and room-follower counts and the live state are current values as of the fetch time; follower and guard curves state how many days were recorded on this device and the date range, and restart from zero on a new device — a locally accumulated fragment is never presented as the platform's full history. Endpoints and limits: [📈 Bilibili Stats](#bili-stats).

---

<a id="platforms"></a>

## 🎯 Supported Platforms

| Platform | Endpoint | Batch | Live start time |
|---|---|---|---|
| **Bilibili** | Official `get_status_info_by_uids` | ✅ 20 per request | Not returned while offline; accumulated locally |
| **Douyin** | Mobile webcast landing page (`status=2` = live) | ❌ One by one, 1.5 s throttle | ✅ `createTime` comes from the page |
| **Douyu** | `open.douyucdn.cn/api/RoomApi/room/{rid}` | ❌ 1.2 s throttle | ✅ `start_time`, so "last live" works right after adding |
| **Huya** | `mp.huya.com/cache.php?m=Live&do=profileRoom` | ❌ 1 s throttle | ❌ Not returned; only local observation |

> Douyin offers no personal-use room status API. This project parses the mobile landing page at `webcast.amemv.com` (no login, no signature, ~90 KB per request).
> That is **unofficial page scraping**: a redesign can break it. Use "Sign in & capture" in Settings to log in to Douyin inside the app and capture the cookie with one tap (encrypted on-device, never uploaded or backed up); manual paste remains a fallback.
> Short links from `v.douyin.com` in share texts are followed automatically to that landing page — paste the whole text as-is.

---

<a id="build"></a>

## 🛠 Build

**Requirements**: JDK 17, Android SDK (`compileSdk 35` / `minSdk 26`), Gradle 8.9 (wrapper included).

> ⚠️ Keep the project in a **pure ASCII path** (e.g. `D:\LiveNotify`). AGP on Windows rejects non-ASCII paths (`Your project path contains non-ASCII characters`). The `android.overridePathCheck=true` flag is only a fallback; lower-level tools may still fail.

### 💻 Command line

```bash
./gradlew assembleDebug      # macOS / Linux
gradlew.bat assembleDebug    # Windows
# Output: app/build/outputs/apk/debug/app-debug.apk
```

> If the Gradle distribution downloads slowly, point `gradle/wrapper/gradle-wrapper.properties` at
> `https://mirrors.cloud.tencent.com/gradle/gradle-8.9-bin.zip`.

### 🧰 Android Studio

`File → Open` the project root → wait for `Sync Now` → connect a device and press Run.

### 🔑 Signing (optional)

**Local builds**: without `keystore.properties`, the debug key is used, so anyone can clone the repo and build an installable APK. To use your own key:

```bash
keytool -genkeypair -v -keystore keystore/livenotify.jks -alias livenotify \
        -keyalg RSA -keysize 2048 -validity 10950
```

Then create `keystore.properties` in the project root (both this file and `keystore/` are in `.gitignore`):

```properties
storeFile=keystore/livenotify.jks
storePassword=your_password
keyAlias=livenotify
keyPassword=your_password
```

Its presence switches local builds to the release key. To give CI the same key, store the `.jks` as base64 in repository Secrets:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | base64 of `keystore/livenotify.jks` (`base64 -w0` or PowerShell `[Convert]::ToBase64String(...)`) |
| `KEYSTORE_PASSWORD` | `storePassword` |
| `KEY_ALIAS` | `livenotify` |
| `KEY_PASSWORD` | `keyPassword` |
| `EXTRA_LINES` | **Required for releases**: private greeting entries injected into `EasterEggs.kt` (at least 15 `Entry(...)` lines); a Secret overwrites rather than appends, so update the whole value whenever entries change |

> [!IMPORTANT]
> **Release builds must never downgrade the signing key or silently drop greetings.** Local debug builds are unaffected, but the tag-triggered release workflow **requires all four signing secrets** and checks that `EXTRA_LINES` injects at least 15 `Entry(` lines; it fails outright if any is missing — no publishable APK is produced (skipping injection when the Secret is absent applies only to local / PR builds). It then compares the APK's SHA-256 signing fingerprint byte for byte, and checks that `versionName` / `versionCode` match the tag and exceed the previous version, so consecutive releases always install over one another. Rotating the key means every existing user loses in-place upgrades; update the fingerprint in the workflow and announce it in the release notes.

---

<a id="faq"></a>

## ❓ FAQ

**Q: Polling stops after a reboot — why?**
Many Chinese ROMs block third-party auto-start by default, so the boot broadcast never reaches the app (this cannot be worked around in code). Add it to the whitelist under Settings → Background permissions → Auto-start and set the battery policy to "Unrestricted". Another cause is a system "Force stop": after that, no broadcast is delivered until the app is opened manually once.

**Q: There is always a "polling" notification. Can I remove it?**
Android requires it for a foreground service, so the app cannot delete it. Two options: enable "Hide persistent notification" in Settings to minimise it (silent, no heads-up, no badge), or open the system channel page via "Persistent notification settings" and turn off the "Background polling" channel entirely — polling keeps running.

**Q: The service gets killed after a while.**
That is a vendor ROM restriction, not an app bug. Whitelist auto-start / battery optimisation / background run in system settings.

**Q: How do I close search, and can a filter lose my streamers?**
Tap "Cancel", tap × in the input (with text it clears first; a second tap closes), or press Back — Back only collapses search and never exits the app. Filters affect **only what is currently displayed**: polling and the persistent notification always read the full list, so pause and live states are untouched.

**Q: A streamer is missing from search results.**
Search matches nicknames, room IDs and Bilibili short IDs (`short_id`, shown on the card as a "短号 N" note), and a partial string is enough. Check whether a platform chip or "Live only" is still active. The empty state offers "Clear filters" and "Add streamer" shortcuts.

**Q: The updater says the signature does not match.**
An update must share the installed build's signing key to install over it. If you previously installed an early debug-signed CI build, you must uninstall once before moving to the release-signed build; from then on, same-key versions upgrade in place and your follow list is kept. The dialog explains the reason and the only way out: export a backup in Settings, uninstall, reinstall, then import it.

**Q: Why is the changelog sometimes empty?**
Release notes come from the GitHub API first. When `api.github.com` returns 403 (shared egress IPs, rate limits), the app falls back to the Releases page: notes are recovered from `releases.atom`, while the version and APK URL come from the `/releases/latest` 302 redirect. If both fail it shows "No release notes" — downloading and installing still work.

**Q: Why can't an early debug build upgrade in place?**
Early CI runs uploaded debug-signed artifacts; current CI artifacts are produced with the same signing setup as release builds, and only release-signed builds can install over one another. If you are on an old debug build, export a backup in Settings, uninstall, install the release-signed build, then import the backup.

**Q: Will it nag me after I choose "Later"?**
No. That version is remembered and skipped by the automatic check; only a newer version prompts again. A manual "Check for updates" still shows it whenever you change your mind.

**Q: Why verify SHA-256 before installing?**
GitHub Release assets carry a `digest` (`sha256:<hex>`). After downloading, the file hash is recomputed; a mismatch deletes the file, retries, and reports "APK verification failed". The signature check answers "is it from the same author?", the file hash answers "did this copy arrive intact?" — they complement each other. When the Releases-page 302 fallback yields no digest, the file check is skipped but the signature comparison still runs.

**Q: Why is "last live" empty?**
Only platforms whose API returns a start time (Douyu, Douyin) can show it immediately. Bilibili and Huya need the app to observe one live session first.

**Q: Douyin keeps saying "page structure may have changed".**
Douyin redesigned the page. Open `https://webcast.amemv.com/douyin/webcast/reflow/<room_id>` with a mobile UA in a browser to see whether data is still available; or use Settings → "Sign in & capture" to log in to Douyin inside the app and capture the cookie.

**Q: How do I capture the Douyin cookie in-app? Is it safe?**
Settings → Data → Douyin cookie → "Sign in & capture": sign in to Douyin in the built-in web view, then tap "Capture & save" — no need to dig through browser developer tools. The cookie is a login credential: it is encrypted with Android Keystore AES-GCM, stored on-device only, never uploaded, backed up, or logged, and masked by default. The app sets `allowBackup=false`. It is used only to read public live-room state. The key is destroyed on uninstall, so reinstall requires capturing again. This is an unofficial web approach — a Douyin redesign or stricter anti-bot checks may break it; manual paste stays available as a fallback.

**Q: Pasting a Douyin share text does not work.**
It normally does: `v.douyin.com` short links are followed to the real room URL, and the room ID is the number in `reflow/<digits>`. If it still fails, the stream has probably ended or the short link expired — share it again from Douyin.

**Q: How large is the detection delay?**
120 seconds by default, measured from one round's start to the next — the request time is already inside the period, so "2 minutes" never becomes "2 and a half". If a round overruns the period, the missed slots are skipped rather than replayed back to back.

**Q: Two rounds are further apart than the configured interval.**
Check "Last round duration" on the Settings status card. If it exceeds the interval it is marked red and a round really was skipped — usually Douyin's per-streamer requests on a weak network. Increase the interval or reduce the number of followed streamers.

**Q: Does it keep requesting while offline?**
No. When the network fails the system connectivity check (disconnected, no egress, captive portal), the whole round is skipped: no request is sent and error counters are untouched. The persistent notification, home status line and Settings say "Waiting for network" and switch back as soon as connectivity returns — no need to wait for the next round.

**Q: How do I reduce battery usage?**
Enable "Wi-Fi only" in Settings, lengthen the interval, and set quiet hours at night.

**Q: I had notifications off when a stream started — will I still get it after turning them on?**
Yes, as long as the stream has not been running too long. An alert that could not be delivered is not marked "already notified"; it becomes a pending record (Settings shows "N live alerts could not be delivered because notifications were off"), and the next round re-sends it. The catch-up notification says "Now live" and "started about N minutes ago" instead of pretending it just started. After **30 minutes** it is dropped — a late "went live" is more annoying than useful. Alerts suppressed by quiet hours are excluded and never burst out afterwards.

---

<a id="internals"></a>

## 🧩 How It Works

### 🤔 Why native Android

| Option | Strength | Why not |
|---|---|---|
| **Native Android (this project)** | Foreground service, notification channels, Doze / battery behaviour under direct control; fine-grained power tuning | Android only; iOS needs a separate app |
| Flutter / RN | One codebase, two platforms | 1–3 minute polling still needs a native foreground service, so the cross-platform layer ends up with a native plugin anyway, and OEM background quirks get harder to debug |

**If iOS must be supported, write a separate native iOS app or rewrite in Flutter. For Android-only, native has the fewest surprises.**

### ⏱ Why a foreground service instead of WorkManager

`PeriodicWorkRequest` has a **15-minute minimum period** and Doze delays it even further, so 1–3 minute polling is impossible. The loop runs inside `MonitorService` (`foregroundServiceType="specialUse"`): it records the round's start time, waits until "start + period" for the next round, and skips to the following slot when a round overruns. If 15+ minutes is acceptable, swapping in a `PeriodicWorkRequest` removes the persistent notification — `MonitorEngine.runOnce()` is a plain suspend function, so both schedulers are interchangeable.

`specialUse` rather than `dataSync`: Android 15 caps `dataSync` at **6 hours of cumulative runtime per 24 hours** and silently stops the service afterwards. A live reminder must run around the clock, so `specialUse` (with the use case declared in the manifest) is the only fit.

### 🗂 Project layout

```
app/
├── schemas/                  Room schema snapshots for every version (migration test baseline)
└── src/main/java/com/example/livenotify/
    ├── LiveNotifyApp.kt      Application: dependency graph, channels, service startup
    ├── Graph.kt              Tiny hand-written DI (no Hilt)
    ├── data/
    │   ├── StreamerEntity.kt Room entity (dedup / debounce / pending-alert fields)
    │   ├── StreamerDao.kt    DAO (Flow observation + batch updates)
    │   ├── AppDatabase.kt    Room singleton (v1→v8 incremental migrations, single MIGRATION_SQL source)
    │   └── SettingsRepository.kt DataStore preferences
    ├── platform/
    │   ├── LivePlatform.kt   ★ Platform abstraction (implement + register to add one)
    │   ├── BilibiliPlatform.kt  Bilibili: official batch endpoint
    │   ├── DouyinPlatform.kt    Douyin: mobile webcast landing page fallback
    │   ├── DouyuPlatform.kt     Douyu: room_status / start_time parsing
    │   ├── HuyaPlatform.kt      Huya: liveStatus + realLiveStatus cross-check
    │   └── DouyinParser.kt      Landing-page parser (anchored on the room object) + risk detection
    ├── net/Http.kt           OkHttp wrapper + per-host throttling
    ├── bili/                 Bilibili stats: official endpoints + daily on-device history
    │   ├── BiliStatsApi.kt   Official endpoint client: current values
    │   ├── StatsEndpoint.kt  Endpoint URLs in one place
    │   ├── StatsCache.kt     Local cache: read first, network only on manual refresh
    │   └── MsgPack.kt        Hand-written MessagePack decoder (no dependency)
    ├── update/               In-app updater
    │   ├── UpdateApi.kt      Query GitHub Releases, parse version and APK URL
    │   ├── ReleaseNotes.kt   Strip Markdown noise for small screens
    │   ├── ReleasesAtom.kt   Recover release notes via releases.atom on API 403
    │   ├── ApkHash.kt        SHA-256 verification (asset digest)
    │   ├── ApkDownloader.kt  Streaming download with byte progress + old APK reuse + verification
    │   └── ApkInstaller.kt   Package / signature / version self-check + FileProvider installer
    ├── monitor/
    │   ├── MonitorEngine.kt  ★ Engine: batch fetch → compare → dedup → notify → persist
    │   ├── TitleChange.kt    Title-change decision (pure functions: already alerted this session, did the title really change)
    │   ├── PollSchedule.kt   Single source of truth for periods (fixed slots, mobile factor, quiet hours)
    │   ├── NetworkState.kt   Connectivity (VPN decided by the underlying network; both misreads are unit-tested)
    │   ├── MonitorService.kt Foreground polling loop (specialUse, self-heals after task dismissal)
    │   ├── NotificationHelper.kt Channels and live notifications (tap opens the room)
    │   ├── PendingNotify.kt  Catch-up criteria (same session, validity window, give up)
    │   └── BootReceiver.kt   Boot receiver (ROM-restricted, fails silently)
    └── ui/                   Compose screens (home + search / add / settings / stats / updater)
```

**Adding a platform (e.g. Kuaishou)**: implement `LivePlatform` (`accept` recognises input, `resolve` produces a stable ID, `fetch` performs the query) → add one line to `PlatformRegistry.platforms` → **zero changes** to UI, database or engine.

### 🛡 Detection engine and the three guards

One round: read enabled entries → group by platform → call `platform.fetch()` → process each → batch write. A `Mutex` serialises rounds so background polling and manual refresh cannot double-notify.

1. **State transition**: only "was offline → now live" can trigger an alert;
2. **Consecutive confirmations**: N consecutive live observations before notifying (default 1, adjustable to 2–3). Until then `isLive` stays **false**, otherwise the second round would be blocked by "already live" and 2–3 confirmations would never notify;
3. **Session dedup + cooldown**: `lastNotifiedLiveStart` records the notified session; same session never repeats, plus a cooldown (default 10 minutes).
4. **Reversible alert**: the live notification is cleared only after an **offline state is confirmed**; a single failed check, rate limit or Unknown result keeps the alert (no false "already offline" removal).
5. **Network wake-up**: the service registers the system default network callback, interrupting the current wait for an immediate re-check when connectivity returns; two throttles (under 15 s since the last check, under 60 s since the last wake) prevent churn. The callback is unregistered on service destroy and coexists idempotently with the "Check now" action.

### 🕐 How live and title-change alerts are decided

Live alerts are already guarded three ways: state transition, consecutive confirmations and per-session dedup. The title-change alert rides the same logic with one extra rule:

- **Trigger**: the title is only compared while the streamer was already live and is still confirmed live this round. A teaser title the platform edits after the stream ends is not a title change of that stream, so it never alerts.
- **Once per session**: the first retitle of a session posts a notification; later retitles only update that notification's text silently. The wording is "once per session", not "never repeats".
- **Same channel, same quiet hours**: it uses the live alert's notification channel and quiet-hours setting; no new channel is created, and a retitle stays silent inside quiet hours.
- **One extra confirmation on session switches**: when a streamer ends a session and immediately starts another, platforms sometimes jitter the start time and it looks like two sessions back to back. That case waits for one more confirmation before notifying.
- **Cooldown floor**: the minimum cooldown moved from 0 to 1 minute. 0 used to mean "no limit", which switched off the only time-based fallback.
- **Clock rollback**: when the system clock is set backwards, the cooldown is treated as still running, so a rewind cannot let alerts ring back to back.

### 🚧 Edge cases

| Case | Handling |
|---|---|
| Network error / timeout | **Known state is untouched** ("could not fetch" ≠ "not live"); only the error counter grows, and cards turn red after 3 consecutive failures |
| No valid network for the round | No requests, no error counters, no state changes; UI and persistent notification say "Waiting for network / Waiting for Wi-Fi" |
| API change / parse failure | Marked non-retryable with a message; Douyin explicitly says "page structure may have changed" |
| Expired Douyin room / stream ended | When the landing page degrades to a short shell and no room state can be read, this is a parse failure: the last known result is kept (neither "live" nor "offline" is reported); only `status=4` inside the room object or an explicit 404 page counts as offline |
| Bilibili rate limit (code -412 / -509) | Retryable, with the throttler enforcing a minimum interval |
| Streamer renamed / new avatar | Nickname, avatar, title and room URL are written back every round |
| Account deleted / room removed | Marked invalid, shown as "Invalid", no alerts, kept until the user removes it |
| Added while already live | Stored as live but **not notified immediately**; the next session triggers the alert |
| Duplicate add | Unique index `(platformId, anchorId)` |
| Session older than 20 hours (common for Douyin replay rooms) | Douyin reports `room_status` 1 with a `start_time` weeks old; **on every platform** the card then shows just "Live" instead of "Live for N hours" |
| UI is searching / filtering | Affects only visible rows; the engine and persistent notification always read the full list |

### 🕒 Where "last live" comes from

| State | Display | Source |
|---|---|---|
| Live | `Live for 1 h 23 m · started 15:26` | `liveStartAt` (this session's start) |
| Offline, with history | `Last live 5 days ago · 10-23 15:26` | `lastLiveStartAt` (previous session, kept forever) |
| Offline, no history | `No live history yet` | — |

`lastLiveEndAt` records the moment the engine observes a "live → offline" transition. Database v1→v8 migrates incrementally (columns via `ALTER TABLE ADD COLUMN`; the v8 `app_logs` run-log table via `CREATE TABLE`), so upgrading never drops the follow list; `MigrationSqlTest` runs the whole chain on real SQLite from v1 / v2 / v3 / v7 and checks every column.

### 🔋 Battery and data

- **Bilibili batch endpoint**: 20 streamers in one request, not 20 requests;
- Throttler: Bilibili 800 ms, Douyin 1500 ms;
- On mobile data the interval is multiplied by 3 (adjustable 1–6), and by another 5 during quiet hours; "Wi-Fi only" uses `TRANSPORT_WIFI`, not "is metered" as a proxy for network type;
- OkHttp connection pool reuse (3 connections / 5 minutes); 30-second backoff on errors.

---

<a id="verification"></a>

## 📊 Verification Log

| Item | Result |
|---|---|
| **DB migration v1→v8 automation** | ✅ Real SQLite from multiple starting points, every column checked against the schema snapshot; **390 unit tests pass**, lint 0 errors |
| **Four-platform round** | ✅ 4 streamers across 4 platforms: `checked=4 notified=0 err=0` |
| **Search / filters / Settings back** | ✅ Action sheet, immediate check, search & filters, Back-to-collapse and swipe-back all verified on device |
| **Catch-up / in-app update** | ✅ On device: alerts re-sent after permission restored; in-place upgrades keep data; user confirmed in-app update works |
| **Release signing check** | ✅ CI compares the SHA-256 fingerprint byte for byte, verifies `versionName` / `versionCode` against the tag, and ships a SHA-256 checksum for the APK |
| **Long-running device check (v1.1.3)** | ✅ Service recovers after process death, foreground service survives Doze with screen off, boots on BOOT_COMPLETED; `err=0 pending=0` throughout |
| **Douyin in-app cookie capture (v1.1.4)** | ✅ On device: in-app sign-in & capture flow works; first screen goes straight to the login page; cookie stored encrypted, excluded from backups |
| **Widget avatar cache (v1.1.8)** | ✅ Fixed a cache unit mismatch: capacity and `sizeOf` now both use bytes, so the 2.25 MB budget holds ~64 avatars (previously KB units capped it at ~1.7, causing repeated re-downloads); avatar downloads gained four guards — HTTP status, Content-Length, actual read limit and decode dimensions; 4 pure-function unit tests lock these boundaries. On-device cache reuse was not verified in this version |
| **Stability and boundary hardening (v1.1.9)** | ✅ Network-recovery wake now judges against the "last attempt time", so offline idle loops no longer spin; a streamer is closed into history — with end time, last-end stamp and notification dismissal — only when the platform explicitly says "not found", and a bare 404 keeps state instead of misfiring; backup import now wraps streamers and groups in one transaction with cancellation rollback, plus 2 MB / count / depth caps against OOM; widgets clear cache when all instances are removed and pre-fetch avatars in a bounded background pool (max 4); stats requests are cancellable with a 16 MB response cap and MsgPack depth limit 64; the UID dialog loads once; CI permissions are scoped to the release job. **390 unit tests pass**, lint 0 errors, verified on device |
| **Huya alert clear / cookie save (v1.1.5)** | ✅ Huya alerts are now cleared on confirmed offline even when the stream-start time is zero; cookie encryption failures are reported honestly with the old value preserved; regression tests lock down both edges |
| **Home-screen widget (v1.1.5)** | ✅ On device: dark "live marquee" version renders correctly (`3/11 live` + streamer avatars/nicknames/titles), resizes horizontally & vertically, tapping an avatar opens the room; both the cold-start blank issue and the RemoteViews inflate issue were fixed and re-verified |
| **Widget enhancements (v1.1.6)** | ✅ On device: a single scrollable list shows every live streamer and scrolls to reveal them all; widget size only affects visible rows, not the item count, and there is no overflow hint; on MIUI, where one-tap pinning is falsely reported as supported, a manual three-step guide appears after 2 seconds (`dumpsys appwidget` confirms no instance was created); light / dark theme switches apply instantly; the "normal" status dot and label are both green while the other five states keep their own colours |

---

<a id="bili-stats"></a>

## 📈 Bilibili Stats (optional)

Long-press a Bilibili streamer → "粉丝走势与数据" (Follower trends & stats), or open it from Settings.

**Current values**: follower count, guard count, room follower count, live state, plus avatar / nickname / title, all taken from Bilibili's official public endpoints as current values. They refresh when the page opens or you tap refresh, and carry the time they were fetched.

**History curves**: follower and guard curves are recorded on-device, one point per day — each view or refresh writes that day's value into the local database, so a curve only appears after sustained use. A new device, cleared data or a reinstall starts from zero, and the UI says so.

**Currently unavailable**: monthly audience trend, career totals and interaction-event details (messages / gifts / guards) depend on message-level data. With the original data source shut down, these views are unavailable for now. The entry points and the explanatory notice stay in the UI — the feature was not removed on purpose.

| Data | Source |
|---|---|
| Follower / guard / room follower counts, live state | Bilibili official public endpoints, current values |
| Avatar / nickname / room title | Bilibili official public endpoints, current values |
| Follower and guard curves | Accumulated on-device per day; the value is written on each view / refresh |
| Monthly audience trend / career totals / interaction-event details | Unavailable for now: needs message-level data, original source shut down |

Things worth stating plainly:

- **Every number carries its scope**: current values show the time they were fetched ("as of MM-DD HH:mm"); follower / guard curves show how many days were recorded on this device and the date range, and state that a new device starts from zero — a locally accumulated fragment is never presented as the platform's full history.
- Requests carry only a uid — never your follow list and never any login state.
- Fetched values and curve points are cached locally; reopening shows the cache with its update time, and a failed refresh keeps the old data instead of clearing existing curves.
- Curves are written only when you view or refresh — there is no extra background polling, so a long gap between visits stays a gap rather than being backfilled.
- Endpoint paths are centralised in `bili/BiliStatsApi.kt`; the endpoints rate-limit per IP, so rapid refreshes may return empty data or fail, and the UI explains it in plain language.
- A failure affects only that refresh — live reminders and your follow list are untouched. You can ignore this feature entirely: it is not part of live detection and touches no local reminder data.

---

<a id="compliance"></a>

## ⚖️ Compliance & Risk Notes

1. This project is for **personal reminders for streamers you follow**. Data comes from public pages / public endpoints; nothing is stored-and-forwarded, redistributed, or used for commercial analysis.
2. The Douyin path is **unofficial page scraping**: keep request volume under control (throttled by default) and do not use it for bulk collection. A site redesign can break it — in that case disable the path or apply for official enterprise access.
3. The Douyin cookie is **optional**, encrypted with Android Keystore AES-GCM and stored on-device only (legacy plaintext cookies are transparently migrated to encrypted on read), never uploaded; the app sets `allowBackup=false` (no system / cloud backup) and masks it by default in Settings. Treat it as a login credential — do not share screenshots; the key is destroyed on uninstall and must be re-captured after reinstall.
4. The notification small icon is a monochrome PNG; if your ROM renders it badly, replace `drawable-*/ic_notification.png` — no code change needed.
5. **Trademarks & icons**: `drawable-*/ic_platform_*.png` are official platform icons; trademarks belong to their owners and this project claims no rights. If you are a rights holder and object, please open an issue and I will remove them immediately. For commercial distribution, replace them with neutral icons.

---

<a id="license"></a>

## 📄 License

[MIT](LICENSE) © 2026 LiveNotify contributors

---

<a id="credits"></a>

## 🙏 Credits

- Bugs and suggestions: [GitHub Issues](https://github.com/xyzOvO/LiveNotify/issues)
- Changelog and older builds: [Releases](https://github.com/xyzOvO/LiveNotify/releases)
- Bilibili stats read current values from Bilibili's official public endpoints; follower and guard history curves are accumulated on-device per day. Public endpoints are maintained by their respective platforms, and this project only calls them.
- Avatars, icons and other artwork belong to their original authors.
