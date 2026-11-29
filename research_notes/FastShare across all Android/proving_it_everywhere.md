# Proving FastShare works across Android with only two phones

Notes dated 2026-11-29. No adb command was run, no phone was touched, and no test was executed.

Tags: **[documented]** = stated in the linked source, or read in the repo's code or docs. **[measured]** = a search or count run for these notes, or a device observation that the repo itself records (not re-measured). **[inferred]** = analysis or a design proposal. Indented sub-bullets inherit their parent's tag. Repo paths are relative to `E:\opensorce_airdrop_quickshare_alternative`. Line numbers are from the uncommitted working tree on branch `speed-choice-and-polish`. "(search summary)" means only a search tool's summary of the page was seen, so open the page before relying on it.

## 1. What should an in-app self test and connection report measure, record and export?

### Takeaway
Nothing like this exists yet, and the current `log.txt` must not be the export: it contains file names, device names and a Wi-Fi Direct network name. Build a separate structured record made only of allowlisted fields, kept locally and shared only after the user has previewed it.

### Cited Findings
- [documented] `AppLog` is a free-text rolling log in app-private storage (`log.txt` and `log.1.txt`, 512 KiB each). It also writes to logcat and appends the exception class and message. Its header says it never records file contents, codes or keys; it makes no promise about names. — `app/src/main/java/com/fastshare/android/AppLog.kt:10-50`
- [measured] File names are logged. — `app/src/main/java/com/fastshare/android/network/LanTransferClient.kt:257`, `app/src/main/java/com/fastshare/android/network/LanTransferServer.kt:570`
- [measured] Peer, PC or sender names are logged. — `app/src/main/java/com/fastshare/android/TransferController.kt:279,528,643,783,808,840,1323,1702`; `app/src/main/java/com/fastshare/android/network/TrustedDevices.kt:101`. A `phase(...)` message, which is written through `AppLog`, also includes the peer name at `TransferController.kt:1513`.
- [measured] A Wi-Fi Direct network name (SSID) is logged when a plain group comes up (`as ${g.networkName}`). — `app/src/main/java/com/fastshare/android/turbo/PhoneLinkHost.kt:138`
- [measured] A search of `app/src/main` for self test, diagnostics, connection report, log export, `FileProvider`, `ApplicationExitInfo` and `UncaughtExceptionHandler` found no such feature. The manifest sets `allowBackup="false"`. — `app/src/main`, `app/src/main/AndroidManifest.xml:43`
- [documented] Raw material for timings already exists: "Phase:" lines with elapsed milliseconds, refusal reason numbers, group frequency, and per-file network, disk and hash times. — `TransferController.kt:1202`, `turbo/P2pJoin.kt:94,219`, `turbo/PhoneLinkHost.kt:84,103,125`, `network/LanTransferClient.kt:257` (all under `app/src/main/java/com/fastshare/android/`)
- [documented] The UI already shows live MB/s using 1 MB = 1,000,000 bytes, while the interop section of the testing doc reports MiB/s. — `app/src/main/java/com/fastshare/android/TransferService.kt:243-248`; `docs/TESTING_AND_BENCHMARKS.md`
- [documented] The reason mapper in `WifiP2pController` names only BUSY, ERROR and P2P_UNSUPPORTED. A search found no other reference to the class, so it may be unused. — `app/src/main/java/com/fastshare/android/wifi/WifiP2pController.kt:196-201`
- [documented] `ActionListener` failure values include ERROR=0, P2P_UNSUPPORTED=1, BUSY=2 and NO_PERMISSION=4 (added in API 36); the page also lists NO_SERVICE_REQUESTS. — [WifiP2pManager reference](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pManager)
- [documented] Capability probes on `WifiManager`: `isP2pSupported` and `is5GHzBandSupported` (API 21), `isStaApConcurrencySupported` and `isWifiStandardSupported` (API 30), `isStaConcurrencyForLocalOnlyConnectionsSupported` (API 31). — [WifiManager reference](https://developer.android.com/reference/android/net/wifi/WifiManager)
- [documented] `WifiP2pManager` has `requestP2pState` (API 29) and `isGroupClientRemovalSupported` (API 33). — [WifiP2pManager reference](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pManager)
- [documented] `ApplicationExitInfo` records why an app process ended, with reasons such as user requested, excessive resource usage and freezer. — [ApplicationExitInfo reference](https://developer.android.com/reference/android/app/ApplicationExitInfo)
- [documented] Android advises avoiding hardware identifiers and preferring user-resettable ones. — [Best practices for unique identifiers](https://developer.android.com/identity/user-data-ids)
- [documented] Precedent for user-initiated export: KDE Connect writes to a file the user chooses, with app version, Android release, manufacturer and model, followed by raw `logcat -d`. — [SettingsFragment.kt](https://github.com/KDE/kdeconnect-android/blob/2945950/src/main/java/org/kde/kdeconnect/ui/SettingsFragment.kt)

### Inferences
- [inferred] **Do not scrub `log.txt`.** Free text plus `error.message` can gain new private strings with any code change (socket errors may carry IP addresses or paths). Generate the report from a typed record whose fields are enums, numbers and a few allowlisted strings. Separately, remove the names and SSID from `AppLog`.
- [inferred] **Solo self test** (one phone, user-started, about 30 s):
  - Capabilities: the probes above, the `android.hardware.wifi.direct` feature, BLE support, SDK level.
  - State: permissions granted, Wi-Fi on, location mode, battery exemption, P2P enabled, current band in MHz.
  - Host ladder: try each rung separately (router channel, 5 GHz, auto band, plain group). Record success, time to group up, frequency, reason code, and whether the requested name and password were honoured (yes/no only). Remove every group afterwards.
  - Background health: recent `ApplicationExitInfo` reasons and times (API 30+; do not copy trace or description text).
  - A solo test cannot prove joining, discovery between devices or speed. Label the result "can host", not "works".
- [inferred] **Pair test** (two devices, both users agree): run each rung in both directions with generated random data, for example 256 MB. Report time to link (request to usable socket), time to first byte, MB/s (first file byte to verified acknowledgement, as the testing doc defines it), hash match and fallback used. Run at least three times per direction and keep every run. Add a "receiver app closed, screen off" variant, because that is a different path.
- [inferred] **Attempt record** (also written for normal transfers): schema version; app version; role and direction; peer kind (phone or PC); peer manufacturer, model and SDK if the peer agrees to send them; foreground or background; ordered list of rungs, each with `rung`, `startOffsetMs`, `durationMs`, `result`, `reason`, `androidReason`, `frequencyMHz`, `retries`, `resetUsed`; final route; bytes; transfer ms; MB/s; hash result.
- [inferred] **Stable reason codes** (never renumber): `UNSUPPORTED`, `PERMISSION_MISSING`, `LOCATION_OFF`, `WIFI_OFF`, `P2P_BUSY`, `P2P_INTERNAL`, `GROUP_CREATE_REFUSED`, `GROUP_NO_ADDRESS`, `JOIN_REFUSED_FAST`, `JOIN_TIMEOUT`, `JOIN_NO_ADDRESS`, `INVITE_NO_ANSWER`, `PEER_DECLINED`, `SOCKET_CONNECT`, `TLS_PIN_MISMATCH`, `TRANSFER_STALL`, `TRANSFER_IO`, `HASH_MISMATCH`, `USER_CANCELLED`, `OS_KILLED`, `UNKNOWN`. Keep the raw Android number beside the code.
- [inferred] **Privacy rules:**
  - Never include SSIDs, passphrases, MAC or P2P device addresses, IP addresses, file names, paths, MIME lists, device or user display names, certificate fingerprints, session IDs, Android ID, serial number, location, free-text exception messages or logcat.
  - The certificate fingerprint is a stable pseudonymous ID. Use it only as the local key for pair memory. In an export, replace it with "peer A", "peer B", numbered afresh in each export. A hash with a fixed or published salt would still link reports.
  - Allowlist: manufacturer, model, SDK, `Build.VERSION.INCREMENTAL` (it identifies a firmware build; say so in the preview), app version, channel frequency, enums and numbers. Coarsen dates to the day and use offsets within an attempt. Bucket file sizes.
  - No network upload. Show the exact text, then let the user save or share it. State that posting it on GitHub links the phone models to their account.
  - Keep a bounded local history (for example the last 100 attempts) with a "clear" button.
  - Add a JVM test that feeds marker strings (a fake SSID, MAC, IP, file name and device name) through every input and fails if any appears in the serialized report.

### Gaps
- Which probes need which permissions or return misleading values on particular OEM builds was not researched.
- It is not established that `ApplicationExitInfo` can tell an OEM battery manager's kill from other kills. Treat the reason as a clue.
- No standard schema for local transfer-app compatibility reports was searched for.

## 2. How should the app adapt on untested devices, and how do similar projects handle quirks?

### Takeaway
FastShare already adapts from observed behaviour, but the memory is scattered across `TransferController`; consolidate it into one expiring, testable per-pair and per-device store. The searches of KDE Connect and LocalSend found no model-keyed quirk list, and Android quirk handling for Google's Nearby is not visible in its open repo.

### Cited Findings
Existing in FastShare:
- [documented] `StuckSearchMemory` remembers a stalled join search, keyed to `Build.VERSION.INCREMENTAL`, so a system update clears it. A stalled join is reset and retried once; the default stall threshold is 3 s. — `app/src/main/java/com/fastshare/android/turbo/StuckSearchMemory.kt:8-27`; `TransferController.kt:1468-1475`
- [documented] The join clears leftover groups first, waits for P2P to be enabled, and makes at most three connect calls when refusals are BUSY or ERROR. The join limit is 8 s (7 s when invited). — `app/src/main/java/com/fastshare/android/turbo/P2pJoin.kt:33-36,83-130`
- [documented] The host ladder is router channel, then 5 GHz, then auto band, then a plain group with Android's own name and password. It reads back the credentials the group really uses. — `app/src/main/java/com/fastshare/android/turbo/PhoneLinkHost.kt:66-135`
- [documented] "This phone cannot join" is saved for 6 h and is set when the join fails in under 2.5 s; a successful join clears it. Per-peer join failures last 20 min in memory. A per-peer "direct link broken" note lasts 30 min and survives restarts. If joining fails, the phone hosts and invites the peer; otherwise it uses shared Wi-Fi. — `app/src/main/java/com/fastshare/android/TransferController.kt:1499-1642`
- [measured] Code comments record device observations behind these rules: a Redmi that found a group about 4 s after asking, a stuck search after one good join, and a pair that linked in one direction but not the other. — `turbo/P2pJoin.kt:29-31,190-192`; `TransferController.kt:1621-1624`
- [documented] In the PC path, files start over Wi-Fi if the link is not ready after a head start, then can move to the direct link. — `app/src/main/java/com/fastshare/android/TransferController.kt:1150-1195`
- [documented] The manufacturer-keyed tables found are in `BackgroundSetup`: autostart and battery settings screens, with fallbacks for the battery request. — `app/src/main/java/com/fastshare/android/BackgroundSetup.kt:150-178`

Other projects (depth-1 clones searched on 2026-11-29; a search that finds nothing is not proof of absence):
- [measured] KDE Connect Android at `2945950`: a search of `.kt` and `.java` files for `Build` identifiers and several OEM names found `Build.MODEL` used for device naming and manufacturer plus model written into the log export. No behaviour quirk table was found. — [KDE/kdeconnect-android](https://github.com/KDE/kdeconnect-android/tree/2945950)
- [measured] LocalSend at `44f48f1`: a search of `.kt`, `.java` and `.dart` files (generated Dart excluded) for `Build.MANUFACTURER/BRAND/MODEL`, xiaomi, huawei, miui, oneplus and dontkillmyapp found nothing. A separate code search shows Android SDK-level gates. — [localsend/localsend](https://github.com/localsend/localsend/tree/44f48f1)
- [documented] LocalSend's README lists slow transfers to Android receivers as a known issue and points to firewall setup for connection trouble (search summary). — [LocalSend](https://github.com/localsend/localsend)
- [measured] google/nearby at `a2ba4a4` probes capability (`IsGOSupported`, `IsGCSupported`, supported Wi-Fi Direct auth types) and strips unavailable media before choosing one. — [wifi_direct.cc](https://github.com/google/nearby/blob/a2ba4a4/internal/platform/wifi_direct.cc), [bwu_manager.cc](https://github.com/google/nearby/blob/a2ba4a4/connections/implementation/bwu_manager.cc)
- [documented] Its bandwidth upgrade manager retries the next best medium after a calculated delay; the configured delay defaults to 5 s when unset. — [bwu_manager.cc](https://github.com/google/nearby/blob/a2ba4a4/connections/implementation/bwu_manager.cc)
- [documented] It defines structured results: the failing upgrade stage (including Wi-Fi Direct group creation, outgoing connect and socket creation) and detailed `OperationResultCode` values (including invalid credential, group creation failure and already having a group). — [connections_enums.proto](https://github.com/google/nearby/blob/a2ba4a4/proto/connections_enums.proto)
- [documented] KDE bug discussion: a sticky service and persistent notification were not always enough on some phones, and users were asked to try disabling battery optimization, with mixed results (search summary). — [KDE bug 382368](https://bugs.kde.org/show_bug.cgi?id=382368)
- [documented] dontkillmyapp.com offers a JSON API of vendor background-killing information. Its repository says the compiled site content is CC-BY, requires credit, and asks API users to email the maintainers. — [dont-kill-my-app](https://github.com/urbandroid-team/dont-kill-my-app), [API data](https://dontkillmyapp.com/api/v1/output.json)

### Inferences
- [inferred] **One `LinkMemory` store** replaces the separate notes. Key: peer fingerprint (local only), direction, own firmware build and app version; add the peer's build if it is exchanged. Value: per rung, successes, consecutive failures, last reason, recent link times, expiry. Keep device-wide facts ("this phone's join stalls") separate from pair facts.
- [inferred] **Planner order:** hard capability gates; the rung that last worked for this pair; device-wide evidence; the default ladder; shared Wi-Fi as the fallback. A shared network is not guaranteed, so say plainly when neither a direct link nor shared Wi-Fi can work and offer the hotspot or QR route only if the app implements and tests it.
- [inferred] **Evidence rules:** one timeout is not a capability fact. Review the current rule that a failure within 2.5 s means the phone cannot join: a transient BUSY or a peer that was not ready might look the same. Prefer reason code plus repeat. Back off per rung (for example 5 min, 30 min, 6 h), clear on success, on app or OS update and on "Retry direct link", and occasionally re-probe so one bad moment does not disable a rung for good.
- [inferred] **Self-healing:** each retry changes something (clear leftovers, reset search, change band, swap host and joiner), has a total time budget, and checks cancellation. Never delay a small file; start on Wi-Fi where possible and move over later.
- [inferred] **Quirks without remote config:** ship a versioned JSON asset in the APK. Match on manufacturer, model, SDK range and optionally build prefix. Allowed actions form a closed set (`reorder`, `settleDelayMs`, `resetBeforeJoin`, `showBackgroundSetup`). Each entry needs a report link, the app version that added it, an expiry or retest version and a unit test. Quirks should reorder or delay, not permanently disable. Runtime evidence overrides them. Updates arrive only with app releases.
- [inferred] Add a quirk only after two independent reports, or one report with a reproducible self test. Most fixes should remain vendor-neutral behaviour detection, as `StuckSearchMemory` is.
- [inferred] If dontkillmyapp data is used, bundle a reviewed snapshot with attribution at build time. A runtime fetch would add internet traffic and amount to remote content.

### Gaps
- google/nearby's `internal/platform/implementation` has `apple`, `windows`, `g3` and `shared` directories and no Android one ([tree](https://github.com/google/nearby/tree/a2ba4a4/internal/platform/implementation)). Whether Google's shipping Android code uses model or SDK block lists is unknown. The manufacturer checks noticed in the searched `sharing` code concern computers (HP, Realtek) ([connectivity_manager_impl.cc](https://github.com/google/nearby/blob/a2ba4a4/sharing/internal/public/connectivity_manager_impl.cc)).
- Issue trackers, dependencies and non-Android clients of KDE Connect and LocalSend were not audited. LocalSend is used here as an example of a LAN app; its Wi-Fi Direct handling was not studied.

## 3. What can device clouds, labs, emulators and crowd testing prove for Wi-Fi Direct between two devices?

### Takeaway
No source found here shows any commercial device cloud supporting Wi-Fi Direct between two of its phones, so do not budget on it (unproven either way). The cheapest layers are two emulators (framework-level logic, still to be verified for this app's join) plus a community pair list from real hardware.

### Cited Findings
- [documented] Android Emulator 36.5+ puts instances on a shared virtual Wi-Fi network by default; Google says Wi-Fi Direct and NSD work between emulators on the same host. `-feature -WiFiPacketStream` restores the old model. — [Interconnecting emulators](https://developer.android.com/studio/run/emulator-networking-interconnect)
- [documented] Google's 2026-04-13 post says this works across Windows, macOS and Linux and names file sharing and CI pipelines as uses. — [Android Developers Blog](https://android-developers.googleblog.com/2026/04/Test-Multi-Device-Interactions-with-the-Android-Emulator.html)
- [documented] Before 36.5, each emulator was isolated behind its own virtual router. — [Interconnecting emulators](https://developer.android.com/studio/run/emulator-networking-interconnect)
- [documented] Cuttlefish simulates the Wi-Fi medium with wmediumd between instances; Android 14+ controls it through `WmediumdService`. — [Cuttlefish Wi-Fi](https://source.android.com/docs/devices/cuttlefish/wifi)
- [documented] Instances launched together with `--num_instances` share the Wi-Fi and Bluetooth medium; separately launched ones need the wmediumd vhost path. — [Cuttlefish multi-device](https://source.android.com/docs/devices/cuttlefish/connectivity)
- [inferred] Cuttlefish may support P2P: its device makefile reportedly sets a Wi-Fi Direct interface property (search summary only). A text search of the two Cuttlefish pages above found no P2P statement in the Wi-Fi page or the fetched connectivity page. — [device.mk](https://android.googlesource.com/device/google/cuttlefish/+/master/shared/device.mk)
- [documented] AOSP's CTS Verifier Wi-Fi Direct tests use two devices, a device under test and a known-good one (search summary). — [AOSP Wi-Fi Direct](https://source.android.com/docs/core/connect/wifi-direct)
- [documented] Firebase Test Lab is deprecated and shuts down on 2027-09-30; Google points users to the Developer Device Platform. — [Test Lab quotas and pricing](https://firebase.google.com/docs/test-lab/usage-quotas-pricing)
- [documented] Spark quota: 10 virtual and 5 physical test runs per day. Blaze includes 30 physical-device minutes per day at no cost. Android Device Streaming includes 30 minutes per project per month. — [Test Lab quotas and pricing](https://firebase.google.com/docs/test-lab/usage-quotas-pricing)
- [documented] Google says the replacement matches Test Lab rates through 2027-04-30, after which pricing changes; Android Device Streaming continues (search summary). — [Deprecation FAQ](https://firebase.google.com/docs/test-lab/migrate-faq)
- [documented] AWS Device Farm: 1,000 free trial device minutes, then $0.17 per device minute; $250 per month unmetered slot; private devices from $200 per month. Its devices have Wi-Fi with internet access (search summary). — [AWS Device Farm FAQ](https://aws.amazon.com/device-farm/faqs/)
- [documented] An AWS re:Post answer says Bluetooth testing with external hardware is unsupported; it is not formal documentation and says nothing about Wi-Fi Direct (search summary). — [AWS re:Post](https://repost.aws/questions/QUv9iPH0HkRUG1syyqG2ks4g/bluetooth-connectivity-for-external-devices-in-device-farm-ios-and-android-device)
- [documented] BrowserStack says direct Bluetooth between its remote devices and a user's own device is not supported (search summary). — [BrowserStack FAQ](https://www.browserstack.com/support/faq/live/features-live/i-have-a-use-case-to-test-but-it-requires-connecting-my-bluetooth-device-with-your-remote-device-is-that-possible)
- [documented] **Source conflict:** BrowserStack's current open-source page text offers unlimited Live, Automate and Percy, with 5 users and 5 parallels ([open-source page](https://www.browserstack.com/open-source)); its 2018 announcement also included App Live and App Automate (search summary, [press release](https://www.browserstack.com/press/browserstack-announces-its-open-source-program-to-drive-community-innovation)). Confirm that native-app testing is included before relying on it.
- [documented] LocalSend's README says the project is tested with BrowserStack and supported by TestMu AI. This does not say which features they test. — [LocalSend README](https://github.com/localsend/localsend)
- [documented] Samsung Remote Test Lab is free to Samsung developer members, with 20 credits a day (1 credit = 15 minutes) and 30-minute minimum reservations (search summary). — [RTL FAQ](https://developer.samsung.com/remotetestlab/docs/2/faq)
- [documented] RTL devices connect to a dedicated hotspot, and extra peripherals are unsupported (search summary). — [RTL about](https://developer.samsung.com/remotetestlab/docs/1/about-remote-test-lab), [troubleshooting](https://developer.samsung.com/sdp/blog/en/2022/08/23/troubleshooting-common-issues-while-using-the-remote-test-lab-service)
- [documented] GitHub issue forms support structured YAML submission templates. — [GitHub Docs](https://docs.github.com/en/communities/using-templates-to-encourage-useful-issues-and-pull-requests/syntax-for-issue-forms)

### Inferences
- [inferred] **What each layer can prove:**

| Layer | Can prove | Cannot prove | Cost |
|---|---|---|---|
| JVM fakes | Planner, retries, memory, report privacy | Android or radio behaviour | Free |
| Two emulators 36.5+ | Possibly API flow, permissions, sockets, fallback | OEM drivers, firmware, 5 GHz, speed, OEM battery killers | Free locally; CI capacity varies |
| Cuttlefish pair | Possibly AOSP stack under controlled signal | Same OEM limits; P2P unconfirmed | Host and setup effort |
| Single cloud phone | Install, UI, capability probes, perhaps solo hosting | A two-device link | Free tiers or per minute |
| Two owned phones | That pair, those builds, that room | Other models | Already owned |
| Community reports | Real pairs and rooms | Controlled or unbiased results | Maintainer time |

- [inferred] Wi-Fi Direct needs two radios within range. Two cloud reservations give no promise of proximity, permission to change Wi-Fi state or coordinated timing. On a shared lab phone, a group could also disturb the lab's connection. Ask the vendor before testing, and remove any group afterwards.
- [inferred] **First free experiment, later:** start two AVDs and run the existing `host` and `join` instrumentation roles. It must prove the app's actual path: `WifiP2pConfig.Builder` with a chosen name, password and operating frequency. A vendor statement that "Wi-Fi Direct works" does not prove this. Repeat across the API images that start, beginning at API 29, then try in CI. Name emulator targets explicitly so no physical phone can be selected. — `app/src/androidTest/java/com/fastshare/android/PhoneLinkBackgroundTest.kt`
- [inferred] **Budget order:** (1) JVM tests; (2) the emulator spike; (3) the two owned phones plus PC for every release; (4) community reports; (5) free single-device sessions (RTL for Samsung solo tests); (6) volunteers or used phones chosen from failure reports, prioritising different chipset families and firmware. Do not build new tooling on Firebase Test Lab.
- [inferred] **Community list:** add `compatibility/reports/*.json` and a GitHub issue form that accepts the exported report. A script validates the schema, rejects forbidden patterns and generates a matrix keyed by sender model and SDK, receiver model and SDK, direction, foreground/background, rung and app version. A public issue is already public before validation runs, so the in-app preview is the real privacy control.
- [inferred] Show states `untested`, `reported once`, `reproduced` (two independent reporters), `intermittent`, `failing` and `stale` (older app or firmware). Show successes **out of attempts**, request failure reports as actively as successes, and never infer one direction from the other.
- [inferred] Release routine: run the pair test in both directions on the owned phones, invite volunteers with listed models to rerun it on a release candidate, and mark old rows stale after changes to link code.

### Gaps
- No official statement either way on Wi-Fi Direct between two devices was found for Firebase Test Lab, the Developer Device Platform, AWS, BrowserStack or Samsung RTL. Simultaneous RTL reservations are also unconfirmed.
- No current official information on usable Xiaomi, OPPO or vivo cloud labs was found. A search surfaced only an old third-party pointer to `testit.miui.com/remote`; eligibility and availability are unknown. TestMu and Pcloudy list these brands, but their two-device P2P ability was not shown ([TestMu AI](https://www.testmuai.com/android-device-test/), [Pcloudy](https://www.pcloudy.com/android-app-testing/); search summaries).
- Emulator support for this app's named-group join, the API levels that work, and headless CI reliability are unverified. One third-party pull request reports a multi-emulator Wi-Fi (not P2P) problem and uses the legacy flag as a workaround ([simlock PR](https://github.com/callstackincubator/simlock/pull/1764); search summary).
- Cuttlefish host requirements were not checked. Verify them before proposing it for a Windows-based maintainer. No two-Cuttlefish P2P run was found.

## 4. What can be tested without hardware, and where should the seams go?

### Takeaway
The riskiest logic, the fallback ladder and its memory, can become pure Kotlin tested on the JVM with a scripted fake radio and fake clock. Fakes prevent known failures from returning but cannot discover new driver behaviour.

### Cited Findings
- [measured] `app/src/test` has 14 files with 67 `@Test` annotations (counted, not run), covering protocol codecs, pairing, discovery, offer handling, receive window, safe names, UI math and other logic. `StuckSearchMemoryTest` (3 tests) is the one test found for Wi-Fi Direct logic. — `app/src/test/java/com/fastshare/android/`, `.../turbo/StuckSearchMemoryTest.kt`
- [measured] `app/src/androidTest` has seven files. `PhoneLinkBackgroundTest` drives host and join over a group; `PhoneToPhoneControllerTest` drives the real controller send path between two phones. — `app/src/androidTest/java/com/fastshare/android/`
- [measured] `git status` shows several test files and `StuckSearchMemory.kt` as untracked, including `PhoneLinkBackgroundTest`, `PhoneToPhoneControllerTest` and the `turbo/` test folder. There is no `.github` directory, so no GitHub Actions workflow. The Windows solution has protocol and app test projects. — repo root, `windows/`
- [documented] `P2pJoin` is a Kotlin `object` that obtains `WifiP2pManager` itself and uses broadcasts, latches, `Thread.sleep`, `System.currentTimeMillis` and `NetworkInterface` directly. — `app/src/main/java/com/fastshare/android/turbo/P2pJoin.kt:26-270`
- [documented] `PhoneLinkHost.open` also calls the manager directly, and the join-or-host decision sits inside the 1,745-line `TransferController.kt`. — `turbo/PhoneLinkHost.kt:55-135`; `TransferController.kt:1482-1642`
- [documented] The existing emulator interop uses ADB forwarding to test TLS, framing, large lengths, storage and SHA-256 with a PC. The doc says this is not a Wi-Fi radio path. — `docs/TESTING_AND_BENCHMARKS.md`, `tools/interop/`
- [documented] google/nearby has a `MediumEnvironment`, described as a simulated environment in which several simulated devices work together; it can register Wi-Fi Direct media and has a simulated-clock option. — [medium_environment.h](https://github.com/google/nearby/blob/a2ba4a4/internal/platform/medium_environment.h)

### Inferences
- [inferred] **Seam:** define a narrow, app-level interface, not a copy of every Android method:
  - `P2pRadio`: `capabilities()`, `events`, `p2pState()`, `groupInfo()`, `connectionInfo()`, `localAddress()`, `createGroup(spec?)`, `connect(spec)`, `cancelConnect()`, `removeGroup()`, `close()`.
  - `AndroidP2pRadio`: the only class touching `WifiP2pManager`.
  - `Clock`/scheduler and `KeyValueStore` injected; coroutines with a test dispatcher are one way to remove real sleeps.
  - `LinkPlanner`: a pure function from capabilities, memory, request and previous result to the next action.
  - `AttemptRecorder`: one event stream that feeds the self test, report and memory.
- [inferred] `FakeP2pRadio` should link two fake devices and replay scripts: stuck search until reset; success about 4 s after asking; callback never arrives; every named group refused but plain group works; BUSY twice then success; driver changes name or password; group without an IP; a cancelled join that completes late; leftover group; permission revoked; link drops mid-file; one direction works and the reverse fails.
- [inferred] **Invariants:** every path ends within its budget; cancellation and failure leave no group or receiver registered; a late callback cannot damage the fallback; timeouts alone do not mark a phone incapable; OS update and TTL clear memory; success clears penalties; each failure produces one stable reason code; resume keeps the hash correct across a route change; the report contains none of the forbidden markers. Test the 2.5 s boundary currently at `TransferController.kt:1548`.
- [inferred] Add loopback transfer tests that inject disconnects, stalls and truncation, plus shared protocol test vectors for Kotlin and Windows where Android dependencies allow JVM execution.
- [inferred] Refactor in small steps: first lock current behaviour into planner tests, then extract the radio adapter, then rerun the two-phone test when the phones are free. Add CI for JVM and Windows tests first; add the two-emulator job only if the spike succeeds.
- [inferred] When a user report reveals a new failure, add a fake script and test before the fix.

### Gaps
- No test suite was run, so current pass/fail status is unknown. Test bodies were not audited for coverage beyond the files named above.
- Robolectric's `WifiP2pManager` shadow support was not researched.

## 5. What evidence is needed to claim "works on all Android" or "faster than Quick Share"?

### Takeaway
Neither claim is supportable now, and "Wi-Fi Direct works on all Android" cannot be established by a two-phone project. Publish dated, scoped claims tied to a public list of attempts.

### Cited Findings
- [documented] Android 16 CDD 7.4.2.1 says devices SHOULD support Wi-Fi Direct. Devices that do must implement the API, report the feature and run it concurrently with regular Wi-Fi. — [Android 16 CDD](https://source.android.com/docs/compatibility/16/android-16-cdd)
- [documented] FastShare's `minSdk` is 26, while phone-link joining requires API 29. — `app/build.gradle.kts:13`; `turbo/P2pJoin.kt:26`; `TransferController.kt:1483`
- [documented] The testing doc says its direct-link table has single runs, not the planned three-run medians, and that "AirDrop and Quick Share have not been measured side by side on matching devices, so this is not a controlled comparison." — `docs/TESTING_AND_BENCHMARKS.md` (Turbo direct-link measurements)
- [measured] Repo-recorded results include 73.2 to 81.6 MB/s PC to phone and 60.6 to 73.6 MB/s phone to PC over the PC's 5 GHz hotspot: single close-range runs on one phone model and one PC adapter. They are not phone-to-phone evidence. — `docs/TESTING_AND_BENCHMARKS.md`
- [measured] Other repo notes record one Android-to-Android direct-link result (2026-11-24): link up in 2.4 s and 32 MB/s for 1 GB. It is owner-recorded and was not found in the testing doc. — `research_notes/Android 5GHz send speed/best_link_for_any_android.md:57`; `research_notes/FastShare across all Android/version_fallback_ladder.md:147`
- [measured] Another repo note records one test phone sending at 11 to 13 MB/s and receiving at 27 to 32 MB/s, cause not isolated. — `research_notes/WiFi Direct join failures fix/findings_own_research.md:42`
- [inferred] That 32 MB/s sits near the low end of the roughly 33 to 55 MB/s anecdotal phone-to-phone figures collected in another repo note, which are not comparable setups. Even a narrow speed claim has no support yet, and the send/receive difference shows why each direction must be recorded separately. — `research_notes/Instant background transfer architecture/rivals_first_two_seconds.md:72`
- [documented] The doc's physical benchmark protocol asks for varied data over 2 GiB, three runs per direction, hash checks, medians with every run, and recorded devices and radio conditions. — `docs/TESTING_AND_BENCHMARKS.md`
- [measured] A search of `README.md` for Quick Share, AirDrop, "faster", "any/all Android", MB/s and "tested on" found no matches. — `README.md`
- [documented] UK CAP rule 3.7 requires documentary evidence before publishing objective claims. Rules 3.33 and 3.34 require comparisons of products serving the same purpose and objective comparison of material, relevant, verifiable and representative features. — [CAP Code section 3](https://www.asa.org.uk/type/non_broadcast/code_section/03.html)
- [documented] The US FTC treats comparative advertising under the same deception standard as other advertising (search summary). — [FTC policy statement](https://www.ftc.gov/legal-library/browse/statement-policy-regarding-comparative-advertising)
- [documented] Quick Share figures found were scattered and old or anecdotal, including a 2020 single-case test; no standardized 2026 phone-to-phone benchmark surfaced. These must not serve as FastShare's baseline (search summary). — [PhoneArena](https://www.phonearena.com/news/samsung-galaxy-s20-note-20-ultra-quick-share-large-file-video-transfer_id122661)

### Inferences
- [inferred] **Avoid "works on all Android."** Even the Wi-Fi fallback has conditions (a usable shared network that lets devices reach each other, permissions, background limits) and has not been tested on all devices. `minSdk 26` supports only "installs on Android 8.0 or newer", subject to ABI and feature constraints.
- [inferred] **Wording now:** "Designed for Android 8.0+. Direct phone links need Android 10+ and compatible Wi-Fi Direct; otherwise FastShare tries your shared Wi-Fi. See the tested-pairs list." Verify the fallback and minimum-version behaviour before publishing it.
- [inferred] **Per-pair "verified" bar (a project policy, not a legal standard):** at least 10 cold-start attempts per direction and per foreground/background state, with count, median and worst time to link, fallback rate and hash results. Count a Wi-Fi fallback as a delivery success and a direct-link failure.
- [inferred] **Reliability arithmetic:** with zero failures in n independent, representative trials, the approximate 95% upper bound on failure rate is 3/n. Ten clean runs allow about a 26% failure rate by the exact binomial bound (the 3/n shortcut gives 30%). Repeats on one pair say nothing statistically about other models.
- [inferred] **Broad coverage wording:** use "verified on N listed device pairs" with link. Publish denominators across OEMs, chipsets and Android versions. Community reports are self-selected and must not become an ecosystem success percentage.
- [inferred] **Quick Share comparison design:** same two devices, versions, positions, band and router state; the same incompressible files at small, many-small, medium and 2+ GB sizes; both directions; alternate or randomize which app goes first; define cold and warm starts; at least five runs per cell (stronger than the repo's three-run check). Report tap-to-complete time, separate discovery/consent/link time where visible, and effective throughput. Time both apps the same way, for example by video, and verify content afterwards. Include failures, timeouts, all raw runs, medians and spread; do not remove inconvenient cells. Record radio route only where observable.
- [inferred] **Permitted comparison wording:** "In our dated test of [versions] between [two devices] sending [file] in [conditions], median tap-to-complete time was X for FastShare and Y for Quick Share over N runs." Include losses. Do not shorten this to "faster than Quick Share" unless coverage is representative of that unqualified promise. Retest after relevant app or OS updates.
- [inferred] A PC-to-phone result cannot support a phone-to-phone claim, or the reverse. A FastShare internal speed cannot be compared with a third-party Quick Share figure measured with another setup.

### Gaps
- No side-by-side FastShare and Quick Share data was found in the repo documents read.
- Legal rules were checked only briefly (UK CAP text and an FTC search summary). Local law, trademark use and store-listing policies were not researched; this is not legal advice.
- No source establishes a number of devices that justifies "all Android"; the thresholds above are proposed project policy.
