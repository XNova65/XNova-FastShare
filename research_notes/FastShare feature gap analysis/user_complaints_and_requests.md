# User complaints and feature requests: Android to Windows local file sharing (2025-2026), with FastShare coverage

Scope note. When this file was written the target folder was empty, so nothing from the earlier interrupted run had been saved. This is a full rewrite. Collection date 2026-11-25. Counts below were pulled live with `gh` from GitHub (comment and reaction totals, state at that date). Reddit was blocked for the search tool ("domains not accessible"), and the page-fetch tool was blocked by a hook, so Google Play review text and Reddit threads were NOT read directly (see Gaps). Quotes are kept under 15 words and attributed to outlet or forum only, with no reviewer identities.

## Q1. Top 15 complaints, grouped by theme, ranked by evidence, and whether FastShare already addresses each

### Takeaway
Across LocalSend, Quick Share, KDE Connect and Phone Link the loudest complaints are (1) devices not discovering each other, (2) Windows port, firewall and network-profile failures, (3) slow or stalling large transfers, and (4) the receiver having to keep the app open or in the foreground. Ads, accounts and paywalls dominate the older "SHAREit, Xender, AirDroid" tier and are the main reason users move to LocalSend and Quick Share. FastShare already has a direct answer to about half of these (background receiver, Wi-Fi Direct/hotspot direct link, fast LAN path, resume, no accounts or ads); the clear gaps are Windows firewall/network-profile self-repair, VPN/overlay discovery, manual add-by-IP, and mDNS (it uses UDP broadcast only).

### Cited Findings

Ranked list (rank = weight of GitHub comments plus reactions, then breadth across products):

1. **Discovery fails, "can't find PC/phone"**
   - LocalSend "Cannot discover other devices" has 23 comments and is still open, and "Nearby devices are not seen" drew 17 comments (closed) — [#527](https://github.com/localsend/localsend/issues/527), [#414](https://github.com/localsend/localsend/issues/414).
   - Quick Share: Samsung forum threads report the Windows app not working or not seeing the phone, including after a PC hostname change — [Samsung community](https://eu.community.samsung.com/t5/mobile-apps-services/quick-share-not-working-on-windows-11/m-p/9510331/highlight/true), summary at [helpdeskgeek](https://helpdeskgeek.com/fix-samsung-quick-share-not-working-windows/).
   - A 2024 report says Android phones sometimes cannot find Quick Share PCs, and transfers get stuck — [Piunika Web](https://piunikaweb.com/2024/02/22/quick-share-is-not-working-with-transfers-from-android-to-windows).
   - An Android Authority writer says finding a partner's phone via Quick Share "takes several minutes" — [Android Authority](https://www.androidauthority.com/quick-share-vs-localsend-3564831).
   - KDE Connect: "Device won't show up" and "devices on same network not visible" threads — [KDE bug 440578](https://bugs.kde.org/show_bug.cgi?id=440578), [KDE discuss](https://discuss.kde.org/t/kde-connect-devices-on-same-network-not-visible/14444/2).
   - google/nearby: a Play Services update broke discovery (30 comments, closed) — [google/nearby #2124](https://github.com/google/nearby/issues/2124).
2. **Windows port, socket and firewall errors**
   - LocalSend "Socket Exception (Forbidden access)" is the single most-commented open issue, 59 comments, since 2023 — [#125](https://github.com/localsend/localsend/issues/125). The same errno 10013 on default port 53317 recurs in 2025-26: [#2746](https://github.com/localsend/localsend/issues/2746) (23 comments), [#2884](https://github.com/localsend/localsend/issues/2884) (14). A commenter in #2884 says changing the port to 54000 fixes it; a commenter in #125 says high ports can collide with Windows ephemeral ports.
   - KDE Connect on Windows needs TCP 1716 and 1739-1741 and UDP 1716 open; a bug reports the standalone installer creating duplicate firewall entries while the Store build pairs instantly — [KDE bug 492653](https://bugs.kde.org/show_bug.cgi?id=492653), [KDE forum](https://forum.kde.org/viewtopic.php%3Ff=59&t=171472.html). A thread also asks whether Public vs Private network profile matters (no clear answer) — [KDE discuss](https://discuss.kde.org/t/kde-connect-trouble-connecting-windows-pc-and-android/9709).
3. **Slow speed on large files**
   - LocalSend #384 "Accelerate large file transfer speed": 41 comments, 39 reactions, closed. Reporters saw about 20 MB/s on 5 GHz Wi-Fi, and the maintainer said it should be solved in 1.18.0 — [#384](https://github.com/localsend/localsend/issues/384).
   - LocalSend #1090 (open): 2 GB PC to Android only 5 MB/s with encryption off — [#1090](https://github.com/localsend/localsend/issues/1090). #1597 (open): progress stalls above 50 MB, and turning off encryption fixed it and sped it up — [#1597](https://github.com/localsend/localsend/issues/1597).
   - Quick Share for Windows historically fell back to Bluetooth when not on the same network. Android Authority later measured about 30 MB/s with no shared network (Wi-Fi Direct-like), while Google's docs still say same network is required — [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451), [T3](https://www.t3.com/tech/phones/sharing-files-between-your-android-phone-and-windows-pc-just-got-a-whole-lot-easier).
   - April 2026 SamMobile opinion: with the Apple-device sharing (AirDrop compatibility) setting on, Quick Share slowed and dropped Wi-Fi — [SamMobile](https://www.sammobile.com/opinion/keeping-quick-share-airdrop-disabled-my-galaxy-phone/). Single-author opinion.
   - A Samsung forum user reports a jump from 72 to 100 MB/s after disabling Windows Defender real-time protection — [Samsung community](https://r2.community.samsung.com/t5/Galaxy-S/S23-Ultra-Pathetic-Data-transfer-speeds/m-p/15738616/highlight/true).
4. **Receiver must open the app / no true background receive (Android)**
   - LocalSend: discussion #141 "Run in background on Android" has 21 comments and 29 reactions; #2153 (16 comments, 34 reactions, open); #275 (19 reactions, open); #2201 "send without the receiver pre-opening the app" (15 reactions, open) — [#141](https://github.com/localsend/localsend/discussions/141), [#2153](https://github.com/localsend/localsend/issues/2153), [#275](https://github.com/localsend/localsend/issues/275), [#2201](https://github.com/localsend/localsend/issues/2201). One commenter in #141 argues that opening the phone app is "just as clunky" as Nearby Share.
   - Syncthing-android: "Android kills the syncthing process when activity is closed" (18 comments) — [syncthing-android #781](https://github.com/syncthing/syncthing-android/issues/781).
   - Microsoft says battery optimisation can kill Link to Windows in the background and cause drops — [Microsoft Support](https://support.microsoft.com/windows/apps/phonelink/troubleshooting-the-phone-link).
5. **Transfers hang or fail midway ("waiting for response", sync pending)**
   - LocalSend: phone-to-PC "Waiting for response" when the PC is on Ethernet and the phone on Wi-Fi (18 comments) [#654](https://github.com/localsend/localsend/issues/654); request timeout [#2121](https://github.com/localsend/localsend/issues/2121); web client finds devices but transfers do not start (19 comments) [#2951](https://github.com/localsend/localsend/issues/2951).
   - Phone Link: drag-and-drop stuck on "sync pending"; Microsoft Q&A notes folders or 100+ files can fail — [Microsoft Q&A](https://learn.microsoft.com/en-us/answers/questions/5820324/indefinite-sync-pending-when-trying-to-copy-files), [summary of fixes](https://learn.microsoft.com/en-us/answers/questions/3891486/how-do-i-fix-the-file-syncing-with-android-and-win). A Microsoft tech-community thread also reports a Cross Device service memory leak when transferring many files — [Tech Community](https://techcommunity.microsoft.com/discussions/windows11/cross-device-service-seems-to-leak-memory-when-transferring-a-lot-of-files-over-/4522669).
6. **VPN, overlay networks and multi-subnet**
   - LocalSend: "Cannot discover other devices on VPN" (23 comments, open) — maintainer has no known cause and suggests adding devices as favourites; "Multicast discovery across VLANs" (14 comments); "Support Tailscale detection" (40 reactions) — [#1598](https://github.com/localsend/localsend/issues/1598), [#1840](https://github.com/localsend/localsend/issues/1840), [#1123](https://github.com/localsend/localsend/issues/1123).
   - KDE Connect users fall back to Tailscale plus "add device by IP" — KDE forum results (search summary; the exact thread carrying the Tailscale workaround was not identified or opened, so treat as unverified): [KDE discuss](https://discuss.kde.org/t/kde-connect-trouble-connecting-windows-pc-and-android/9709).
7. **Hotspot, AP/client isolation, no shared Wi-Fi**
   - LocalSend #189 "Wi-Fi Direct with QR" has 64 reactions (open); #2523 "Integrate Wi-Fi Aware" has 52 reactions (open); #2591 Wi-Fi Direct (31 reactions, closed); #2691 "cannot access phone from computer" (7 comments, open, matches the isolation search) — [#189](https://github.com/localsend/localsend/issues/189), [#2523](https://github.com/localsend/localsend/issues/2523), [#2591](https://github.com/localsend/localsend/issues/2591), [#2691](https://github.com/localsend/localsend/issues/2691).
   - Microsoft's Phone Link guidance says the router may block device-to-device traffic — [Microsoft Q&A](https://learn.microsoft.com/en-us/answers/questions/3891486/how-do-i-fix-the-file-syncing-with-android-and-win).
8. **Battery and CPU drain**
   - Syncthing-android: "eats CPU even when doing nothing" (55 comments, top open issue); "Wi-Fi run condition needs location" (47) — [#1147](https://github.com/syncthing/syncthing-android/issues/1147), [#1129](https://github.com/syncthing/syncthing-android/issues/1129).
   - LocalSend background-on-Android debate is framed as battery vs convenience (see #141 above). No direct battery complaint on LocalSend itself found.
9. **Ads and bloat (SHAREit, Xender, Send Anywhere, Feem, AirDroid)**
   - Articles describe SHAREit as "flooded with annoying ads" and bloated — [Techzim](https://techzim.co.zw/greed-ads-and-bugs-are-ruining-shareit-here-are-some-alternatives/?amp=1), [AlternativeTo](https://alternativeto.net/software/shareit/). Xender removes ads only with a paid Prime tier (low-quality source, price unverified) — [Nerdschalk](https://nerdschalk.com/xender-and-shareit-alternatives/). Send Anywhere free tier: a Capterra user says "too many ads" — [Capterra](https://www.capterra.com/p/210250/Send-Anywhere/reviews/). Feem: ad after the first transfer reported — [Trustpilot](https://ie.trustpilot.com/review/feem.io) / [App Store](https://apps.apple.com/app/id1046483430). AirDroid: a user complains ads cannot be opted out — [JustUseApp](https://justuseapp.com/en/app/1194539178/airdroid-file-transfer-share/reviews).
10. **Account sign-in and paywalls**
    - AirDroid free tier: 200 MB monthly remote quota and 30 MB offline file cap; same-Wi-Fi transfer is unrestricted — [AirDroid help](https://www.airdroid.com/file-transfer/troubleshoot-the-common-issues-airdroid/). Phone Link requires the same Microsoft account on both ends — [Microsoft Support](https://support.microsoft.com/windows/apps/phonelink/troubleshooting-the-phone-link). Quick Share sign-in is optional but contact/own-device visibility needs an account — [Google help](https://support.google.com/android/answer/13801258?hl=en). Feem keeps a free tier that is feature-limited, one-time $5 licence — [Trustpilot](https://ie.trustpilot.com/review/feem.io), search summary.
11. **Windows installer, signing and store availability**
    - LocalSend 1.18.0 "Waiting for SignPath certificate for Windows": 31 comments, 57 reactions — [#3270](https://github.com/localsend/localsend/issues/3270). "Microsoft Store release": 43 reactions, open — [#220](https://github.com/localsend/localsend/issues/220). Google's Quick Share for Windows is not in the Microsoft Store — [Google help](https://support.google.com/android/answer/13801258?hl=en).
12. **Quick Share Windows platform fragmentation (Samsung/Windows on Arm)**
    - Google changelog: support for Google's Quick Share app on Samsung PCs ended 2025-05-28 and it redirects to Samsung's app; Samsung's app has its own "not supported" and sign-in problems — [Google changelog](https://support.google.com/product-documentation/answer/14185560), [Samsung community](https://r2.community.samsung.com/t5/Galaxy-S/Samsung-Quick-Share-siddnly-stopped-working-on-my-windows-11-PC/td-p/20199097). Windows on Arm laptops were not supported by Google's app at one point — [Android Authority via search summary](https://www.androidauthority.com/quick-share-windows-update-oct-24-3494484). Evidence for Xiaomi-specific bugs: none found in this pass (gap).
13. **Windows app instability on startup**
    - LocalSend: "Main window not appearing" (23 comments), Windows 11 freezing from 1.15.0 (28 comments, closed), black or white screen at start (12) — [#1575](https://github.com/localsend/localsend/issues/1575), [#1546](https://github.com/localsend/localsend/issues/1546), [#2380](https://github.com/localsend/localsend/issues/2380). Quick Share Windows crash fixes appear in Google's own changelog — [changelog](https://support.google.com/product-documentation/answer/14185560).
14. **Many files, previews and pickers**
    - LocalSend: image preview generation is very slow when selecting many images [#2105](https://github.com/localsend/localsend/issues/2105); laggy picker and same-filename photo export [#2673](https://github.com/localsend/localsend/issues/2673); many files on iOS [#1268](https://github.com/localsend/localsend/issues/1268). Phone Link fails on 100+ file drags (see 5). No benchmark of "many small files" speed across products found.
15. **File metadata and integrity**
    - LocalSend: photo metadata cleared (22 comments, closed) [#237](https://github.com/localsend/localsend/issues/237); timestamp preservation request (11 reactions, closed) [#650](https://github.com/localsend/localsend/issues/650); a video-corruption report (12 comments, closed) [#2768](https://github.com/localsend/localsend/issues/2768); corrupted .mov iOS to Android [#1958](https://github.com/localsend/localsend/issues/1958); "could not save file" (22 comments, open) [#1591](https://github.com/localsend/localsend/issues/1591).

Themes asked about with little or no direct evidence in this pass: notification spam (only a request for more notification support, [#1195](https://github.com/localsend/localsend/issues/1195), 13 reactions), photos missing from gallery, permissions-request fatigue, storage-location confusion (only Feem's free tier saving to a default PC folder per an App Store review, see above). Treat these as unproven, not absent.

#### FastShare coverage per complaint (from repo grep, paths under E:\opensorce_airdrop_quickshare_alternative)
1. Discovery: PARTIAL. UDP broadcast on both sides, no mDNS/NSD found — [LanDiscoveryService.kt](app/src/main/java/com/fastshare/android/network/LanDiscoveryService.kt) lines 51-65, [LanDiscoveryService.cs](windows/FastShare.Windows/Networking/LanDiscoveryService.cs) (UdpClient with EnableBroadcast). Bluetooth LE pairing and a short rotating BLE code add a second discovery path — [BleLink.kt](app/src/main/java/com/fastshare/android/turbo/BleLink.kt), [TurboRendezvous.cs](windows/FastShare.Windows/Networking/TurboRendezvous.cs). No manual add-by-IP UI found (grep for manual/IP address returned nothing).
2. Windows port/firewall: NOT ADDRESSED in code. No match for "firewall" or "NetworkCategory" in app/src/main or windows/FastShare.Windows. No port-fallback logic checked (not verified either way).
3. Speed: ADDRESSED. Benchmarks in [TESTING_AND_BENCHMARKS.md](docs/TESTING_AND_BENCHMARKS.md) lines 41-44: 73-82 MB/s PC to phone, 61-74 MB/s phone to PC on a direct link; the doc itself says no controlled Quick Share comparison was made (lines 46). Pinned-TLS listener, four connection threads — [LanTransferServer.kt](app/src/main/java/com/fastshare/android/network/LanTransferServer.kt) lines 88, 107.
4. Background receive: ADDRESSED. Foreground service typed `connectedDevice|location`, boot and package-replaced receivers, battery-optimisation exemption request, per-manufacturer autostart handling including Xiaomi/Redmi/Poco — [AndroidManifest.xml](app/src/main/AndroidManifest.xml) lines 21, 30, 65-74, [BackgroundSetup.kt](app/src/main/java/com/fastshare/android/BackgroundSetup.kt) lines 52-157, [TransferService.kt](app/src/main/java/com/fastshare/android/TransferService.kt). Windows: login autostart with `--background` and tray icon — [BackgroundHost.cs](windows/FastShare.Windows/Background/BackgroundHost.cs) line 59, [App.xaml.cs](windows/FastShare.Windows/App.xaml.cs) lines 112, 189. Whether this survives all OEM killers is untested here.
5. Hang/fail midway: ADDRESSED in design. Resume protocol and partial-file store, dedupe of already-arrived files on retry — [LanTransferClient.kt](app/src/main/java/com/fastshare/android/network/LanTransferClient.kt) lines 74, 181-183, [PartialFileStore.kt](app/src/main/java/com/fastshare/android/network/PartialFileStore.kt) line 174.
6. VPN/Tailscale: NOT ADDRESSED. No VPN or Tailscale handling found.
7. Hotspot/AP isolation/no shared Wi-Fi: ADDRESSED (strongest differentiator). Wi-Fi Direct and hotspot direct-link code on both sides — [P2pHost.kt](app/src/main/java/com/fastshare/android/turbo/P2pHost.kt), [P2pJoin.kt](app/src/main/java/com/fastshare/android/turbo/P2pJoin.kt), [PhoneLinkHost.kt](app/src/main/java/com/fastshare/android/turbo/PhoneLinkHost.kt), [WifiP2pController.kt](app/src/main/java/com/fastshare/android/wifi/WifiP2pController.kt), [WifiDirectLink.cs](windows/FastShare.Windows/Networking/WifiDirectLink.cs), [TurboHotspot.cs](windows/FastShare.Windows/Networking/TurboHotspot.cs). The phone-to-phone link is marked in progress in recent commits.
8. Battery: PARTIAL. Ready-state notification uses IMPORTANCE_MIN. No measurement of battery cost found.
9. Ads: ADDRESSED. No AdMob, Firebase, Crashlytics or analytics SDK strings found in app/src/main, Windows cs, or app/build.gradle.kts.
10. Accounts: ADDRESSED. No sign-in code found; pairing is device-to-device ([Pairing.kt](app/src/main/java/com/fastshare/android/network/Pairing.kt)).
11. Installer/store/signing: UNKNOWN. Not inspected; README mentions Windows build but no store listing was checked.
12. Samsung/Xiaomi: PARTIAL. Xiaomi autostart path exists; no Samsung-specific handling found.
13. Startup stability: NOT VERIFIED (needs testing).
14. Many small files: ADDRESSED. Small files in a batch are received privately and published to Downloads on background threads because each MediaStore open costs about 50 ms — [PartialFileStore.kt](app/src/main/java/com/fastshare/android/network/PartialFileStore.kt) lines 79-80, [LanTransferServer.kt](app/src/main/java/com/fastshare/android/network/LanTransferServer.kt) lines 96, 452. Files appear in Downloads through MediaStore with IS_PENDING handling (lines 99, 156, 215-220), which also bears on gallery visibility.
15. Metadata/integrity: PARTIAL. SHA-256 verification mentioned in benchmark doc; timestamp preservation not checked.
Notifications: five channels with LOW/HIGH importance, no spam-limiting logic checked — [TransferService.kt](app/src/main/java/com/fastshare/android/TransferService.kt) lines 401-414.

### Inferences
- Rank 1 to 4 are all "it didn't just work" failures, which is exactly the zero-touch promise; they combine into the strongest reason users move to a speed-first app.
- Because LocalSend's maintainers have not shipped Android background receive or Wi-Fi Direct after 3+ years of requests, FastShare's background receiver plus direct link is a real, evidenced gap in the market.
- FastShare's biggest unaddressed risk is the Windows firewall/port/network-profile class (rank 2), because it is the most-commented open class of failures on the closest competitor and FastShare has no code that detects or fixes it.

### Gaps
- Google Play review text (low-star themes) was not read. Reddit (r/Android, r/GalaxyS, r/Windows11, r/selfhosted, r/Xiaomi, r/oneplus), XDA, and Trustpilot or AlternativeTo comment pages were not directly opened; only search summaries touched them.
- No Xiaomi- or OnePlus-specific bug evidence was found, and no quantitative low-star percentages for any product.
- KDE Connect GitHub mirrors returned no issue data (development has moved to KDE's own tracker), so KDE evidence comes from bugs.kde.org and forum search summaries.
- Repo coverage is by grep only, no runtime tests; "not addressed" means no matching code was found.

## Q2. Top 15 requested features, grouped by theme, and what maintainers refused or delayed

### Takeaway
Reaction counts on LocalSend show users want (1) automation and integration (CLI, context menu, share hub), (2) network-independent discovery and transfer (Wi-Fi Direct, Wi-Fi Aware, Bluetooth), and (3) always-on Android receiving. The maintainer's stated pattern is "welcome but unfunded": most requests are accepted in principle but left to contributors, and Bluetooth/Wi-Fi Direct are held back by iOS limits and library gaps.

### Cited Findings
Ranked by GitHub reactions, state at 2026-11-25 (all in localsend/localsend):
1. Headless/CLI mode, 116 reactions, 36 comments, closed — [#11](https://github.com/localsend/localsend/issues/11)
2. Wi-Fi Direct with QR, 64, open — [#189](https://github.com/localsend/localsend/issues/189)
3. Integrate Wi-Fi Aware, 52, open — [#2523](https://github.com/localsend/localsend/issues/2523)
4. Bluetooth discovery, 51, 27 comments, open — [#850](https://github.com/localsend/localsend/issues/850); Bluetooth file transfer, 36, open — [#144](https://github.com/localsend/localsend/issues/144)
5. Windows right-click menu, 49, closed — [#115](https://github.com/localsend/localsend/issues/115); Windows Share button, 15, closed — [#2093](https://github.com/localsend/localsend/issues/2093); share hub integration, 13, closed — [#1178](https://github.com/localsend/localsend/issues/1178)
6. Microsoft Store release, 43, open — [#220](https://github.com/localsend/localsend/issues/220)
7. Multithreading, 40, closed — [#491](https://github.com/localsend/localsend/issues/491); faster large transfers, 39, closed — [#384](https://github.com/localsend/localsend/issues/384)
8. Tailscale detection, 40, open — [#1123](https://github.com/localsend/localsend/issues/1123)
9. IPv6, 38, closed — [#549](https://github.com/localsend/localsend/issues/549)
10. Android background mode, 34 / 19 reactions plus 29 on the discussion — [#2153](https://github.com/localsend/localsend/issues/2153), [#275](https://github.com/localsend/localsend/issues/275), [discussion #141](https://github.com/localsend/localsend/discussions/141)
11. Wi-Fi Direct connection, 31, closed — [#2591](https://github.com/localsend/localsend/issues/2591)
12. UI redesign, 36, open — [#300](https://github.com/localsend/localsend/issues/300)
13. Web build or self-hosted Docker, 28, open — [#2405](https://github.com/localsend/localsend/issues/2405)
14. Send text or chat messages, 20, open — [#462](https://github.com/localsend/localsend/issues/462); clipboard sync, 16 — [#163](https://github.com/localsend/localsend/issues/163)
15. Trusted device, 17, closed — [#861](https://github.com/localsend/localsend/issues/861); send without receiver opening the app, 15 — [#2201](https://github.com/localsend/localsend/issues/2201)
- Runners-up: skip existing files, 16 [#443](https://github.com/localsend/localsend/issues/443); notification support, 13 [#1195](https://github.com/localsend/localsend/issues/1195); incremental transfers, 12 [#2127](https://github.com/localsend/localsend/issues/2127); Quick Settings tile, 11 [#1092](https://github.com/localsend/localsend/issues/1092); preserve timestamps, 11 [#650](https://github.com/localsend/localsend/issues/650); Nintendo Switch support, 13 comments [#3551](https://github.com/localsend/localsend/issues/3551).
- Quick Share side: Samsung community has a thread asking Quick Share to use Wi-Fi Direct instead of the Wi-Fi network — [Samsung community](https://r2.community.samsung.com/t5/Others/Make-QuickShare-use-Wifi-Direct-instead-of-Wifi-Network/td-p/17845669). google/nearby "Any chance for a Linux or Windows build?" has 34 comments, open — [google/nearby #408](https://github.com/google/nearby/issues/408).

Maintainer responses (LocalSend maintainer, verified by reading issue comments):
- Bluetooth/Wi-Fi Direct: delayed for platform limits. He said Wi-Fi Direct is not possible on iOS so Bluetooth is more reasonable; he rejected PairDrop-style WebRTC because it needs a third-party server — [#850](https://github.com/localsend/localsend/issues/850).
- Wi-Fi Aware: planned, no ETA, because the Rust libraries "do not exist yet" and the work is unfunded — [#189](https://github.com/localsend/localsend/issues/189).
- Speed: he tied the fix to a Rust rewrite of the HTTP server and WebRTC, said he cannot work full-time on it for financial reasons, then said it should be solved in 1.18.0 — [#384](https://github.com/localsend/localsend/issues/384).
- Send without the receiver opening the app: "not against this feature", will happen "if someone has time and motivation" — [#2201](https://github.com/localsend/localsend/issues/2201).
- VPN discovery: no known cause; workaround is adding favourites with static IPs — [#1598](https://github.com/localsend/localsend/issues/1598).
- Android background mode (#2153, #275): no maintainer reply found in the comments I read. A commenter in discussion #141 claims it would drain battery; I could not confirm the commenter is a maintainer (a search summary labelled it the maintainers' view, which the raw data did not support).
- KDE Connect and Syncthing maintainer positions were not collected (gap).

FastShare coverage:
- Background Android receive (#2153, #275, #2201): ADDRESSED — [BackgroundSetup.kt](app/src/main/java/com/fastshare/android/BackgroundSetup.kt), [TransferService.kt](app/src/main/java/com/fastshare/android/TransferService.kt); paired devices skip the prompt ([LanTransferServer.kt](app/src/main/java/com/fastshare/android/network/LanTransferServer.kt) line 88).
- Windows right-click menu (#115, "Send with FastShare" for files and folders): ADDRESSED — ShellMenu class under windows/FastShare.Windows (found via grep at registry key `Software\Classes\*\shell`).
- Share target on Android: ADDRESSED — SEND and SEND_MULTIPLE intent filters in [AndroidManifest.xml](app/src/main/AndroidManifest.xml) lines 59-60, handled in [MainActivity.kt](app/src/main/java/com/fastshare/android/MainActivity.kt) line 224.
- Wi-Fi Direct and hotspot (#189, #2591): ADDRESSED, see Q1 item 7. Wi-Fi Aware: not found.
- Bluetooth discovery (#850): PARTIAL. BLE is used for pairing and rendezvous, not general discovery of unpaired devices.
- Text/clipboard (#462, #163): PARTIAL. Text share and clipboard hooks exist on both sides ([TextShare.kt](app/src/main/java/com/fastshare/android/model/TextShare.kt), [App.xaml.cs](windows/FastShare.Windows/App.xaml.cs) line 126); continuous clipboard sync not verified.
- Trusted devices (#861): ADDRESSED — [TrustedDevices.kt](app/src/main/java/com/fastshare/android/network/TrustedDevices.kt), [TrustStore.cs](windows/FastShare.Windows/Networking/TrustStore.cs).
- Tailscale/VPN (#1123), IPv6 (#549), CLI/headless (#11), Quick Settings tile (#1092), Store release (#220), self-hosted web client (#2405): not found in the grep.
- Transfer history: present — [History.kt](app/src/main/java/com/fastshare/android/model/History.kt).

### Inferences
- The most reacted requests that remain unshipped by LocalSend (Wi-Fi Direct/Aware, Android background, send without opening the app) are exactly FastShare's core features, so these are validated demand rather than speculative.
- CLI/headless and Tailscale are cheap wins for power users; the 116-reaction CLI request suggests automation is a bigger audience than a casual-user framing would predict.

### Gaps
- Reaction counts for LocalSend only; KDE Connect, Syncthing and Quick Share have no comparable reaction data. Why #2591 and #11 were closed was not checked (closed does not necessarily mean implemented).
- Quick Share product feature requests (beyond the two forum items) not collected because Google does not run a public tracker.

## Q3. Complaints that map to "instant, fast, background, zero-touch" use

### Takeaway
Roughly half the ranked complaints (discovery, receiver must open app, background killing, slow large files, hangs, battery) hit the speed-first promise directly. The decisive "zero-touch" pain is the receiver having to wake the phone, and the decisive "fast" pain is slow or erratic throughput that depends on Wi-Fi band, router, Bluetooth fallback, encryption overhead or antivirus.

### Cited Findings
- Receiver must open the app: [LocalSend discussion #141](https://github.com/localsend/localsend/discussions/141) (29 reactions), [#2153](https://github.com/localsend/localsend/issues/2153), [#2201](https://github.com/localsend/localsend/issues/2201).
- Discovery latency: Quick Share "takes several minutes" to find a phone while the transfer takes seconds — [Android Authority](https://www.androidauthority.com/quick-share-vs-localsend-3564831).
- Speed variance: LocalSend 5 to 20 MB/s on fast Wi-Fi ([#384](https://github.com/localsend/localsend/issues/384), [#1090](https://github.com/localsend/localsend/issues/1090)); encryption overhead blamed in [#1597](https://github.com/localsend/localsend/issues/1597); Quick Share Bluetooth fallback vs about 30 MB/s direct ([Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451)); a Lemmy user measured Quick Share about twice as fast as LocalSend on the same Wi-Fi, while another found LocalSend fastest — [Lemmy thread](https://lemmy.nekusoul.de/post/216205/1086050) (conflicting anecdotes, no controlled test).
- Google's changelog lists a fix for Quick Share Windows transfers that took over a minute to time out — [Google changelog](https://support.google.com/product-documentation/answer/14185560).
- OS killing background apps: [Microsoft Support](https://support.microsoft.com/windows/apps/phonelink/troubleshooting-the-phone-link), [syncthing-android #781](https://github.com/syncthing/syncthing-android/issues/781). Syncthing's Wi-Fi run condition requiring location permission is an Android 8+ constraint users complained about — [#1129](https://github.com/syncthing/syncthing-android/issues/1129).
- FastShare: zero-touch path implemented as described in Q1 items 3, 4, 5, 7. Measured 73-82 MB/s PC to phone on its direct link, own-test only — [TESTING_AND_BENCHMARKS.md](docs/TESTING_AND_BENCHMARKS.md). Android 12 to 14 need location permission for direct-link joins per recent commit message "Android 12 location permission" (git log); this carries the same permission friction Syncthing users complained about.

### Inferences
- A speed claim needs to be measured against Quick Share on identical hardware; no public data does this, and users' own anecdotes conflict.
- First-byte latency (discovery plus handshake) is the metric users actually feel; none of the competitors publish it.

### Gaps
- No quantified discovery-time benchmark for any product.
- No Google Play low-star data to size "stops in background" versus "slow".

## Q4. Recurring praise: what makes LocalSend and Quick Share loved

### Takeaway
LocalSend is praised for zero setup, no accounts, no cloud, open source, and cross-platform reach; Quick Share is praised for being built into Android and for working off-LAN, with the Windows app now doing about 30 MB/s without a shared network.

### Cited Findings
- LocalSend: "install and go" with no network setup; Quick Save lets screenshots drop into Downloads quietly; works on Android, Windows, Apple, Linux — summary of [Android Authority comparison](https://www.androidauthority.com/quick-share-vs-localsend-3564831) and [MakeTechEasier](https://www.maketecheasier.com/with-localsend-you-can-share-files-to-any-nearby-device/).
- Privacy: a reviewer feels safer because transfers stay inside the LAN — same Android Authority piece.
- Broad press love: PC Gamer headline calls it "the most useful app ive come across" — [PC Gamer](https://www.pcgamer.com/software/localsend-is-the-most-useful-app-ive-come-across-in-a-very-long-time-letting-me-share-files-across-devices-with-a-couple-clicks); also [Windows Central](https://www.windowscentral.com/software-apps/reddit-helped-me-find-not-one-but-two-airdrop-alternatives-for-windows-11), [It's FOSS](https://itsfoss.com/localsend/).
- Quick Share keeps its place off-LAN and when using only the OS share sheet — Android Authority comparison above. Send Anywhere and Xiaomi's ShareMe are cited as less ad-heavy than SHAREit — [Smartprix](https://www.smartprix.com/bytes/best-shareit-alternative-apps-local-file-transfer-android/), [Techpp](https://techpp.com/2019/04/19/best-shareit-alternatives/) (older, 2019; ad claims unverified).
- FastShare: no ads, no accounts (grep), right-click menu and share target (see Q2). Open-source status and cross-platform reach beyond Android and Windows are not claimed here (Android and Windows only by project scope).

### Inferences
- "No account, no ads, no setup" is table stakes; the differentiator users still lack is true background and zero-touch.

### Gaps
- Praise evidence is mostly press and blog sentiment, not Play Store review aggregates or Reddit upvote counts.
