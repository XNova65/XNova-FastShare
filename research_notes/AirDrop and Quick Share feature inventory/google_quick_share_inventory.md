# Google Quick Share (Android and Windows): feature and UX inventory, mapped to FastShare

Research date: 2026-11-25. Scope: Android + Windows only. Sources are Google first-party help pages and blogs where possible; Android Authority pages returned HTTP 403 to direct fetch, so AA claims below come from search-result summaries and are marked "(AA via search summary)". Repo claims cite local files and were checked by grep/read of `app/src/main` and `windows/FastShare.Windows`; the earlier report `reports/FastShare feature gap analysis.md` was read and its topics (security fixes, Mark-of-the-Web, LocalSend complaints, Play target API) are not repeated here.

## 1. Android: settings, entry points, send/receive behaviour, interop, limits

### Takeaway
Quick Share on Android is a full-screen Send/Receive app (since Sept 2025) with three persistent visibility modes plus "Everyone for 10 minutes", auto-accept between your own signed-in devices, a Quick Settings tile, share-sheet entry, clipboard share, QR share, AirDrop interop (Nov 2025 on Pixel 10, widened through 2026) and, since Aug 2026, Tap to Share. Receiving from non-owned devices requires an unlocked screen and a manual Accept, which is where a background, zero-touch design can beat it.

### Cited Findings
Entry points and basics
- Quick Share is reachable from the Share menu, the Quick Settings tile (user adds via Edit if missing), and Settings > search "Quick Share" > Receive or Send. Available on Android 6+, Chromebooks and select Windows PCs. Formerly "Nearby Share". — [Google Android Help, Use Quick Share](https://support.google.com/android/answer/9286773?hl=en)
- A second Google help page notes "some of these steps work only on Android 13 and up". — [Google Android Help, Use Quick Share (15728591)](https://support.google.com/android/answer/15728591?hl=en)
- Tapping Quick Share from the tile, share sheet or a shortcut in Files by Google opens a fullscreen two-tab layout (Receive and Send) with M3 Expressive styling, replacing the old bottom sheet; widely rolled out as a server-side change with Play services 25.37.31 (Sept 2025). — [9to5Google, fullscreen redesign](https://9to5google.com/2025/09/24/quick-share-fullscreen-redesign/)
- The redesign was first spotted in a Play services 25.15.31 beta teardown (April 2025), with "Receive" and "Send" tabs and an "Add Files" option; layout matches Samsung One UI 8. — [9to5Google, April 2025 teardown](https://9to5google.com/2025/04/17/quick-share-android-redesign-send-receive-tabs-normal-app/), [GSMArena](https://m.gsmarena.com/google_is_rolling_out_the_redesigned_and_improved_quick_share_feature-news-69284.php)
- Receive is the default tab; it shows your device name prominently, a "Temporarily visible to everyone" label whenever the screen is open, a transfer progress indicator, then "View downloads" and "Open Google Photos" shortcuts. The Send tab has "Select files to share" (system picker), a collapsible preview, "Send to your devices" and "Send to nearby devices" cards in a grid, and a QR button in the corner. — [9to5Google, fullscreen redesign](https://9to5google.com/2025/09/24/quick-share-fullscreen-redesign/)
- Settings page: Account, Device name, Who can share with you, then a "Use mobile data" toggle ("Continue sharing if your device can't connect over Wi-Fi. Data charges may apply"), on by default in 9to5's test; Receive and Send buttons sit prominently on the settings page. — [9to5Google, Use mobile data (May 2025, Play services 25.18)](https://9to5google.com/2025/05/21/quick-share-mobile-data/), [Tom's Guide](https://www.tomsguide.com/phones/google-pixel-phones/androids-answer-to-airdrop-just-got-a-big-upgrade-heres-what-you-need-to-know)
- "Use mobile data" lets transfers continue over Wi-Fi or mobile data if direct connection is lost; first announced in the Feb 2025 system release notes. — [9to5Google](https://9to5google.com/2025/05/21/quick-share-mobile-data/)

Visibility
- "Who can share with you": Your devices (visible to your other devices on the same Google Account even with screen off), Contacts (visible to nearby contacts only while screen is on and unlocked), Everyone for 10 minutes (reverts to previous selection automatically after 10 minutes). — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- In Receive mode the device is visible to anyone nearby while you are on that screen; leaving Receive mode stops that. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Device-name editing and the old Nearby Share options (Data / Wi-Fi only / Without internet; "Show notification" that used Bluetooth to alert you of incoming files even when sharing was inactive) are documented for the older Nearby Share, not confirmed for current Quick Share. — [Android Authority Nearby Share guide](https://www.androidauthority.com/what-is-nearby-share-3197368/)

Sending
- Pick content, tap a nearby device, wait for the receiver to accept; receiver screen must be unlocked; tap the same device again to cancel; you may leave the sending screen and a notification lets you check status, cancel or return. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Multiple receivers: tap more than one device. Simultaneous sharing only on selected device models; otherwise transfers are queued and later receivers get the request when earlier transfers finish. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Clipboard share on select Android 13+ devices: after copying, a pop-up at the bottom of the screen offers "Devices", then pick a device; when sharing your own clipboard between your own devices the content is auto-copied on receive. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- QR code between Android devices: "Use QR code" on the Quick Share page; the receiver scans from the camera app or the Quick Settings "Scan QR code" tile and connects automatically. On both devices Wi-Fi and Bluetooth must be on. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- If your Wi-Fi disconnects while on the Quick Share page, it reconnects automatically after you leave. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)

Receiving
- Received files land in Files > Downloads > Quick Share folder. A pop-up notification shows who is sharing and what; tap Accept or Decline. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Between your own devices with the same Google Account, the receiver auto-accepts. To receive from someone else the screen must be unlocked. Bluetooth must be on on both devices. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Troubleshooting guidance Google gives users: Bluetooth on, devices within 1 foot (30 cm), toggle Airplane mode, wait until nobody else is sharing with the receiver, turn Location on if Android 12 or earlier, restart. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)

iPhone interop and cloud QR link
- AirDrop interop announced 2025-11-20, first on Pixel 10; Google says no server, "direct and peer-to-peer", content never logged; works with AirDrop "Everyone for 10 minutes" only; Google wants Apple's help for "Contacts Only". Built with Rust for the parser; independently tested. — [Google Security Blog](https://security.googleblog.com/2025/11/android-quick-share-support-for-airdrop-security.html), [9to5Google](https://9to5google.com/2025/11/20/android-quick-share-airdrop-pixel-10/)
- On Pixel 10 the Quick Share Extension is updated via Settings > Google services > All services > Privacy & security > System services. — [9to5Google](https://9to5google.com/2025/11/20/android-quick-share-airdrop-pixel-10/)
- Current help text: send to AirDrop works on Pixel 8a or later and certain Samsung, Oppo, OnePlus, Vivo, Xiaomi, Honor, Transsion and Motorola devices; receive from Apple on Pixel 9 and later (except 9a) and certain others, which must set Quick Share visibility to "Everyone for 10 minutes" or be in Receive mode. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Rollout: Android Show 2026-05-12 confirmed Galaxy S26, Oppo Find X9/N6, Vivo X300 Ultra working, with S25, S24, recent foldables, Find X8, OnePlus 15, Honor Magic V6/V8 Pro "this year"; MacRumors 2026-06-02 lists the expansion and notes a "Share with Apple devices" setting on Android. — [Engadget](https://engadget.com/2170845/android-17-includes-better-ios-file-sharing-and-a-forced-break-for-addictive-apps), [MacRumors](https://macrumors.com/2026/06/02/google-airdrop-support-more-android-phones)
- For devices without AirDrop support, any Android can show a QR code; iPhone scans, opens a Google web page, download starts automatically. Files are end-to-end encrypted, uploaded to Google servers (no Drive quota), available 24 hours, link can't be shared; limits: 10 GB per 24 hours, 1,000 files per session, max 20 iPhone/iPad/Mac receivers; both devices need internet; video files can only be downloaded, not saved to Photos from the page. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en); announced rolling out 2026-05-12 — [Google blog](https://blog.google/products-and-platforms/platforms/android/new-android-updates/)

Tap to Share (Aug 2026) and apps
- Tap to Share announced 2026-08-12 with Pixel 11; rolling out to Pixel 6 and newer, "soon" to Galaxy Z Fold8 Ultra, Fold8, Flip8, more Android devices by end of 2026. Bring two compatible phones together on the home screen for instant two-way contact swap; for photos/videos open the share sheet then tap devices together. — [Google blog](https://blog.google/products-and-platforms/platforms/android/tap-to-share-android/), [Engadget](https://engadget.com/2235086/google-makes-quick-share-even-more-like-apple-s-airdrop), [Droid Life](https://www.droid-life.com/2026/08/12/androids-quick-share-adds-tap-to-share-feature/)
- Requirements and behaviour: both phones unlocked, screens up, a glow animation when ready; on by default except managed accounts and work profiles; a "Tap to share" toggle in Quick Share settings; content types include contact, photos, videos, files, links, location. — [Thurrott](https://www.thurrott.com/google/340376/google-improves-quick-share-on-pixel-devices-with-new-tap-to-share-mode), [FoneArena](https://www.fonearena.com/blog/?p=489498)
- Conflict: one search summary says Tap to Share "uses NFC"; the sources I could read describe only proximity and a glow, not NFC. Treat the radio as unconfirmed.
- Quick Share SDK announced at Android Dev Summit for H1 2027 (plus an iOS SDK): in-app bottom sheet with file previews, automatic hotspot, Wi-Fi Direct where supported, offline, no compression, E2E encrypted; Quick Share installed on over 3 billion devices across Android, ChromeOS and Windows. Quick Share inside WhatsApp "soon" (May 2026). — [GSMArena](https://gsmarena.com/android_and_ios_apps_will_be_able_to_bypass_the_share_sheet_next_year-news-75328.php), [Google blog](https://blog.google/products-and-platforms/platforms/android/new-android-updates/)
- Teardown pipeline (unconfirmed shipping): drag-and-drop on tablets, Samsung Quick Share link interception, "use mobile data" return, iPhone cloud flow requiring sender Google sign-in, Tap to Share toggle refinements in Play services v26.30.31. — (AA via search summary) [Android Authority teardown index](https://androidauthority.com/google-airdrop-style-tap-to-share-apk-teardown-3693681/)

History
- Nearby Share launched 2020-08-04 (Wikipedia via search summary); Google and Samsung announced the merge at CES 2024 (2024-01-09) under the Quick Share name. — [TechCrunch](https://techcrunch.com/2024/01/09/google-and-samsung-are-merging-nearby-share-and-quick-share-into-a-single-sharing-solution)

### Inferences
- Quick Share's Receive screen visibility ("Temporarily visible to everyone" only while the screen is open) means the strangers' path is inherently foreground. The only background-capable path is the same-account path, which requires a Google account and internet-era sign-in. FastShare's account-free paired auto-accept ([SettingsScreen.kt](E:/opensorce_airdrop_quickshare_alternative/app/src/main/java/com/fastshare/android/SettingsScreen.kt) strings "Accepts automatically", "Only my devices") already covers this niche without an account.
- The 10 GB/1,000 files/20 receivers numbers apply only to the cloud QR link, not peer-to-peer; no peer-to-peer size cap was found in Google's pages (see Gaps).
- Google's own troubleshooting list (devices within 30 cm, toggle airplane mode, wait for others) is an admission that discovery is flaky; it supports a "zero-config discovery" selling point.

### Gaps
- No Google source found for: peer-to-peer file size limit, transfer history screen, Wi-Fi/Bluetooth auto-toggle behaviour, app sharing, folder sending from Android, Chromebook-specific UX, exact notification text, and Pixel vs Samsung settings differences beyond the Galaxy help-page pointer. Google's page only points Galaxy users to a separate Samsung help page.
- "Show notification" exists in older Nearby Share; no current-Quick-Share source confirms it.
- The Android Authority pages (teardowns, Windows redesign, Wi-Fi Direct test) could not be fetched directly (403), so those claims are second-hand.
- Whether Tap to Share uses NFC is unresolved (see conflict).

## 2. Windows app: requirements, behaviour, release history, limits, Phone Link

### Takeaway
Quick Share for Windows is a tray-resident app with a Google-account sign-in for full features, four visibility modes (including "No one"), drag and drop, Explorer "Send with Quick Share", receive-in-background with toast accept, and optional startup. Its official release notes stop at 1.0.2180.0 (Apr 2025); the 2026 builds 1.0.2555.1 and 1.0.2600.1 are documented only by third parties and are thin on detail.

### Cited Findings
Install, sign-in, requirements
- Download from Google's site; do not run as administrator (use a standard, guest or child account; running elevated breaks drag-and-drop). "To access all options, use Quick Share for Windows with your Google Account." First run: sign in, set "Visible to others as" (device name), and "Receiving" (who can share). — [Google Android Help, Android & Windows](https://support.google.com/android/answer/13801258?hl=en)
- Requirements: 64-bit Windows 10 or later (ARM requires Windows 11), Android 6.0+, Bluetooth on both, Wi-Fi or Ethernet on both, same network, within 16 ft / 5 m; if the PC lacks BLE Extended Advertising, others "can't find and share with you on certain networks". Unavailable in Cuba, Iran, North Korea, Syria. Samsung PCs must use Samsung's Quick Share from the Microsoft Store. — [Google Android Help, Android & Windows](https://support.google.com/android/answer/13801258?hl=en)
- Conflict on ARM: the android.com page's footer states "ARM devices not supported", while its FAQ and the help page say Windows 11 on ARM is supported; the Dec 2024 release coverage says the app had been made available for ARM (Snapdragon Copilot+) PCs. — [android.com Quick Share for Windows](https://www.android.com/quick-share/with-windows-pc/); contradicted by the same page FAQ and [9to5Google](https://9to5google.com/2024/12/12/quick-share-windows-visibility/)
- android.com FAQs: "device not supported" fix is Bluetooth, Wi-Fi and Location on and close by; Google says transfers always need confirmation and are E2E encrypted. — [android.com](https://www.android.com/quick-share/with-windows-pc/)

Visibility and UI
- Device visibility (Settings, top right): Everyone, Contacts, Your devices, No one (not visible, nobody can share with you). Tip: sign in and use Contacts or Your devices for privacy. — [Google Android Help, Android & Windows](https://support.google.com/android/answer/13801258?hl=en)
- Tray icon right-click lets you change No one / Your devices / Contacts / Everyone without opening the window (v1.0.2034.4, Dec 2024). — [9to5Google](https://9to5google.com/2024/12/12/quick-share-windows-visibility/), [release notes](https://support.google.com/product-documentation/answer/14185560?hl=en)
- Closing the window does not quit; Quit is in the tray right-click. — [Google Android Help, Android & Windows](https://support.google.com/android/answer/13801258?hl=en)

Send and receive
- Send: drag files or folders into the window or "Select files" / "Select folders", pick device, confirm PIN if shown, Share; alternative is right-click > "Send with Quick Share". — [Google Android Help, Android & Windows](https://support.google.com/android/answer/13801258?hl=en), [android.com](https://www.android.com/quick-share/with-windows-pc/)
- Receive: notification, review request, confirm PIN if shown, Accept; saved in Downloads > Quick Share; same-account devices auto-accept. Works while the app is open in the background or unfocused, with notification and accept from the toast. Notifications need Focus Assist/Do Not Disturb off and the Quick Share notification sender enabled. — [Google Android Help, Android & Windows](https://support.google.com/android/answer/13801258?hl=en)
- No receive-folder picker is documented in Google's help pages; received files go to Downloads > Quick Share. (Absence in docs, not proof of absence in the app.)
- Troubleshooting guidance: same Wi-Fi network; offices that block device-to-device sharing, use the phone's hotspot and join the PC to it. — [Google Android Help, Android & Windows](https://support.google.com/android/answer/13801258?hl=en)

Speed and transport
- Android Authority tested (Oct 2024) a Windows PC with no Wi-Fi network connection receiving at about 30 MB/s from a phone-created "DIRECT-" hotspot; only the PC Wi-Fi radio needed to be on. Google had not confirmed the mechanism; Google's page still told users to connect both to the same network. Another report says Quick Share on a Samsung device seemed to default to the regular network. — (AA via search summary) [Android Authority Wi-Fi Direct test](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451), [WinFuture](https://winfuture.de/news,146311.html)
- Single-test comparison: a reviewer measured Phone Link slower than Quick Share for a 435 MB file (~32 s vs ~12 s) but found Quick Share's discovery slow. One test, not a benchmark. — (search summary) [Pureinfotech](https://pureinfotech.com/google-android-integration-windows)

Release history (official notes list versions without dates)
- v1.0.993.0: removed beta label, new Tips UI. v1.0.1153.1: improved first-launch experience, delayed startup on boot. v1.0.1184.0: fixed small Bluetooth transfer API error. v1.0.1250.2/1307.1: naming fixes, Add/Remove Programs Modify/Repair removed, foreground launch fix. v1.0.1444.0: rebrand to "Quick Share", context-menu installer fix, stuck transfer-screen fix. v1.0.1533.13: removed "Nearby Share is now Quick Share" banner and added "run automatically at startup" setting. v1.0.1637.0: PIN not shown when both signed in with same account; bandwidth upgrade disallowed before both sides accept; delete files from unknown sender. v1.0.1724.0: bandwidth-upgrade request from sender disallowed, invalid filename character handling, crash fixes for empty endpoint/payload IDs. v1.0.1939.4: removed desktop shortcut, fixed >1-minute transfers timing out, added car and foldable device types, credential expiration/revocation handling "so you'll be notified more often when the app is not working properly". v1.0.2002.2: patches for non-ASCII file names, hotspot profile cleanup/recovery, GATT read dedupe, stop Wi-Fi LAN advertising bug. v1.0.2034.4: tray visibility menu, URLs classified as links not text. v1.0.2113.1 and v1.0.2180.0: rename from "Quick Share from Google" to "Quick Share", Samsung-app compatibility, GATT advertising reliability; Google Quick Share on Samsung PCs ended 2025-05-28. — [Google release notes](https://support.google.com/product-documentation/answer/14185560?hl=en)
- v1.0.2180.0 dated Wed 2025-04-16; v1.0.2555.1 is the first update in a year, rolling out early to mid May 2026; v1.0.2600.1 followed in early June 2026 (MajorGeeks lists 2026-06-17). Neither is in Google's official notes page as of fetch. — [Jetstream 2555.1](https://jetstream.blog/en/windows-quick-share-v1-0-2555-1-rollout/), [Jetstream 2600.1](https://jetstream.blog/2026/06/04/windows-quick-share-v1-0-2600-1-rollout/)
- 1.0.2555.1: home screen redesigned, "Who can share with you" drop-down moved from left side to a top-right menu that looks more like modern Android, and you can add more files to an in-progress transfer without restarting. — (AA via search summary) [Android Authority](https://www.androidauthority.com/quick-shares-windows-app-now-looks-a-little-more-like-an-android-app-3661953/); Jetstream describes only a slight UI refresh with details undisclosed.
- Conflict on date: AA article is dated 2026-04-29 per the search summary while Jetstream says rollout began early-to-mid May. Likely staged rollout, not resolved.
- Security history: SafeBreach found 10 flaws (9 Windows, 1 Android) chained as "QuickShell" RCE, DEF CON 32 (Aug 2024); CVE-2024-38271/38272, bypass CVE-2024-10668 fixed Nov 2024; Windows 1.0.2002.2 contains the patches; a further patch-bypass report in April 2025. — [The Hacker News](https://thehackernews.com/2024/08/researchers-uncover-10-flaws-in-googles.html), [SecurityWeek](https://www.securityweek.com/google-released-second-fix-for-quick-share-flaws-after-patch-bypass/)

Phone Link difference
- Phone Link is Microsoft's route: Windows 11, Android 10+, Link to Windows app, share via Windows share menu or drag into the Phone Link window; touch/pen drag not supported; an older Samsung-only page lists same-network, 100 files and 512 MB per file limits. Quick Share is Google's separate app with its own discovery. — [Microsoft Support](https://support.microsoft.com/en-us/help/4539429), (search summary) [Pureinfotech](https://pureinfotech.com/google-android-integration-windows)

### Inferences
- Google's official docs say nothing about Windows 2026 features; a competitor can legitimately claim "ahead" only on documented things. Features documented for Quick Share Windows that are weaker than FastShare's repo: none found on speed paths; the repo has Explorer verb, tray, autostart HKCU Run, save-folder picker ([MainWindow.xaml.cs ChangeSaveFolder_Click](E:/opensorce_airdrop_quickshare_alternative/windows/FastShare.Windows/MainWindow.xaml.cs), [BackgroundHost.cs SaveFolder](E:/opensorce_airdrop_quickshare_alternative/windows/FastShare.Windows/Background/BackgroundHost.cs)).
- The repeated Google guidance "do not run as administrator" and "same network" are friction points that a no-admin, router-free design (FastShare's Turbo hotspot/Wi-Fi Direct) avoids.

### Gaps
- Official 1.0.2555.1 and 1.0.2600.1 notes were not found; feature lists for them are third-party and the Android Authority article could not be read directly.
- No Google source on a Windows receive-folder picker, Windows send-to-"Your devices" automation, or measured speed from Google. The 30 MB/s figure is one AA test.
- No source found confirming how Quick Share Windows behaves when the PC lacks Wi-Fi Direct or what driver requirements trigger failures beyond the BLE Extended Advertising note.

## 3. UX details and microcopy

### Takeaway
Confirmed Google UX strings are few: "Receive" and "Send" tabs, "Temporarily visible to everyone", "Send to your devices", "Send to nearby devices", "Select files to share", "View downloads", "Use QR code", "Everyone for 10 minutes", "Send with Quick Share", "Visible to others as", "Receiving". Radar animation, device-type iconography and error copy are not documented in anything I could read.

### Cited Findings
- Strings and layout listed in Section 1 (Receive/Send tabs, grid of device cards, preview, QR button, shortcuts). — [9to5Google](https://9to5google.com/2025/09/24/quick-share-fullscreen-redesign/)
- Accept prompt: pop-up notification showing sender and content, Accept / Decline. PIN shown to verify when sender and receiver are not the same account/mutual contacts. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en), [Google Android Help, Windows](https://support.google.com/android/answer/13801258?hl=en)
- Device types on Windows include car and foldable (added v1.0.1939.4), implying per-type icons. — [release notes](https://support.google.com/product-documentation/answer/14185560?hl=en)
- Windows app animations were reworked "for better system performance and longer battery life", and Quick Share logo added to animations (v1.0.2034.4). — [release notes](https://support.google.com/product-documentation/answer/14185560?hl=en)
- Tap to Share: "glow" animation on both phones when ready. — [Thurrott](https://www.thurrott.com/google/340376/google-improves-quick-share-on-pixel-devices-with-new-tap-to-share-mode)
- Onboarding: Windows first run asks for sign-in, device name, visibility; Windows v1.0.1153.1 "improved first launch experience". — [Google Android Help](https://support.google.com/android/answer/13801258?hl=en), [release notes](https://support.google.com/product-documentation/answer/14185560?hl=en)
- Windows credential-expiry handling notifies the user when the app "is not working properly". — [release notes](https://support.google.com/product-documentation/answer/14185560?hl=en)

### Inferences
- The Receive screen is the nearest thing to a "radar" in Google's design: it advertises you rather than animating a search. FastShare's device cards and glass UI are not compared here because no Google visual spec was found.

### Gaps
- No Google source for the radar/searching animation, error toast wording, permission prompt copy for Bluetooth/location, or the "turn on Bluetooth and location" flow. These need a hands-on capture on a device; not obtainable from text sources here.

## 4. Policy and trust

### Takeaway
Google's trust model is: contacts matching via Google account, explicit accept for non-owned senders, PIN for non-mutual senders, a 10-minute cap on Everyone mode, E2E encryption, and platform malware defenses (Play Protect on Android). It has had real parser vulnerabilities (QuickShell), but no published file-type warning or spam rate-limit was found.

### Cited Findings
- Contacts mode: visible to nearby contacts only while screen on and unlocked; Everyone auto-reverts after 10 minutes. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Always asked to confirm before receiving from others; "full control over who can discover and share"; all transfers E2E encrypted. — [android.com](https://www.android.com/quick-share/with-windows-pc/)
- PIN is suppressed when sender and receiver are the same account or mutual contacts (v1.0.1637.0, v1.0.1939.4). — [release notes](https://support.google.com/product-documentation/answer/14185560?hl=en)
- Windows deletes files from unknown senders with a matching payload ID, and disallowed bandwidth upgrade before acceptance — hardening after QuickShell. — [release notes](https://support.google.com/product-documentation/answer/14185560?hl=en), [The Hacker News](https://thehackernews.com/2024/08/researchers-uncover-10-flaws-in-googles.html)
- AirDrop interop security claims: Rust parser, threat modelling, internal pen-test, independent assessment, plus Play Protect on Android as a "built-in platform protection". Google does not describe a Play Protect hand-off at accept time. — [Google Security Blog](https://security.googleblog.com/2025/11/android-quick-share-support-for-airdrop-security.html)
- Tap to Share off for managed accounts and work profiles by default. — [FoneArena](https://www.fonearena.com/blog/?p=489498)

### Inferences
- FastShare has a stricter default for strangers ("Only my devices" refuses without prompting, [SettingsScreen.kt](E:/opensorce_airdrop_quickshare_alternative/app/src/main/java/com/fastshare/android/SettingsScreen.kt)); Quick Share has no visible equivalent of a "never prompt" mode apart from "Your devices"/"No one" (Windows).
- Google exposes a time-limited Everyone mode; FastShare has no timed-public concept (grep for Everyone found only the photo-visibility setting), though its pairing flow might make that unnecessary.

### Gaps
- Not found in Google sources: file-type warnings, spam/prompt rate limits, blocked-sender list, malware-scan hand-off details, exact contact-matching mechanics (hashing). Nothing was found on how unknown-device warnings are worded.

## 5. Mapping to a speed-first Android+Windows alternative (FastShare repo check)

Legend: helps = helps "instant, fast, background, zero-touch". Repo status was checked by grep/read on 2026-11-25; "not found" means no match in `app/src/main` and `windows/FastShare.Windows`.

| Quick Share feature | Helps? | FastShare status (evidence) |
|---|---|---|
| Share-sheet entry (SEND, SEND_MULTIPLE) | instant | Present: [AndroidManifest.xml lines 58-63](E:/opensorce_airdrop_quickshare_alternative/app/src/main/AndroidManifest.xml). Not found: Direct Share (ShortcutManager/ChooserTarget grep empty), so recent devices do not appear in the sheet. |
| Quick Settings tile (send, scan QR) | instant | Not found (grep TileService empty). Quick Share has a tile. |
| Fullscreen Receive/Send tabs, "Add Files" from within app | instant | Not found as a send page; not verified. |
| Visibility modes (Your devices / Contacts / Everyone 10 min) | zero-touch (but needs account) | Different model: pairing + "Accepts automatically" + "Only my devices". No timed-public receive mode found. Windows tray menu only has Open and Quit ([App.xaml.cs 187-188](E:/opensorce_airdrop_quickshare_alternative/windows/FastShare.Windows/App.xaml.cs)), no visibility switch. |
| Auto-accept for own devices | zero-touch | Present (paired auto-accept). Advantage: no Google account needed. |
| Receive while screen locked / background | background | Quick Share cannot for non-owned senders. FastShare has a foreground service with boot receivers and a HomeDetector keyguard check ([HomeDetector.kt](E:/opensorce_airdrop_quickshare_alternative/app/src/main/java/com/fastshare/android/receive/HomeDetector.kt)). Prior report covers this. |
| Clipboard share (Android 13+, auto-copy on own devices) | instant | Present as text share/clipboard send on both ([TextShare.kt](E:/opensorce_airdrop_quickshare_alternative/app/src/main/java/com/fastshare/android/model/TextShare.kt), [TextShare.cs](E:/opensorce_airdrop_quickshare_alternative/windows/FastShare.Windows/Storage/TextShare.cs)). Android-side clipboard pop-up offer not found. |
| QR code connect | fast | Present in Turbo path (QR offer in `turbo/TurboOffer.kt`); not a general "scan to receive" Quick Settings flow. |
| Tap to Share | instant | Not found (NfcAdapter grep empty). Pixel-only today; low priority on Windows. |
| Multi-receiver send | fast | No match for multi-target send in TransferController; unverified. Quick Share queues unless device supports simultaneous. |
| Cloud QR link to iPhone | n/a (Android+Windows only) | Out of scope per constraint. |
| "Use mobile data" fallback | background | Not found; mostly irrelevant to LAN-first design. |
| Add more files to in-progress transfer (Windows 2555.1) | fast | Not found. |
| Windows Explorer "Send with Quick Share" | instant | Present: `ShellMenu.cs` verb. |
| Windows drag/drop, Select files/folders | instant | Present per prior report. |
| Windows receive folder choice | zero-touch | Present (SaveFolder setting); Quick Share docs show fixed Downloads\Quick Share. |
| Windows autostart | background | Present (HKCU Run per prior report); Quick Share added the setting in v1.0.1533.13. |
| Wi-Fi Direct / hotspot without shared network | fast | Present (Turbo: Wi-Fi Direct, Windows hotspot, BLE). Google's Windows version reportedly reaches ~30 MB/s this way; FastShare's own numbers are 61-82 MB/s but are self-measured (per prior report). |
| Windows tray "visibility" switch | zero-touch | Not present (tray has Open/Quit only). |
| Notifications with Accept in toast | zero-touch | Windows prompt window and Android Accept/Decline notification actions present per prior report. |
| Per-device PIN verification | trust | Present as pairing code with commit scheme ([SettingsScreen.kt line 210](E:/opensorce_airdrop_quickshare_alternative/app/src/main/java/com/fastshare/android/SettingsScreen.kt)). |
| Quick Share SDK / in-app sharing (2027) | instant | Not applicable; flags a future ecosystem moat: apps like WhatsApp will bypass the share sheet. |
| Windows ARM64 | reach | `FastShare.Windows.csproj` targets `net10.0-windows10.0.19041.0` with no RuntimeIdentifier; ARM64 build not verified. |

### Inferences
- Features Google ships that FastShare lacks and that serve the core promise, in rough value order: (1) Quick Settings tile and Direct Share recent-device entries, (2) Windows tray visibility/availability toggle, (3) add files to an in-flight transfer, (4) timed "receive from anyone" mode for strangers, (5) Tap to Share-style proximity trigger (low, hardware-dependent). Items 1-3 are cheap and fit "instant".
- Where Quick Share is structurally weaker than FastShare: needs Google account for auto-accept, needs same network or reportedly an undocumented Wi-Fi Direct fallback, unlocked screen required for strangers, admin-run breaks drag/drop, official Windows changelog silent for over a year.

### Gaps
- Multi-target send, ARM64 build, Android clipboard-offer behaviour and a Windows tray visibility alternative were assessed from grep only; none were run.
- No head-to-head speed test exists; Google publishes no Windows speed figure.
