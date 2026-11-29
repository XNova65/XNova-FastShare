# Brand and chipset breakage of router-free file transfer on Android (as of late November 2026)

## Summary tables by brand and chipset (the objective)

### Takeaway
I found no primary evidence that any current brand or chipset family *as a whole* breaks Wi-Fi Direct, LocalOnlyHotspot or Wi-Fi Aware. The evidence is single-device or single-ROM, and several "brand bugs" that maintainers investigated turned out to be bugs in the app or library. Design for per-attempt failure detection and fallback, not for a brand blocklist.

### Cited Findings

Tags: **[maintainer-confirmed]** = a project OWNER, MEMBER or COLLABORATOR diagnosed or reproduced it, or it is read directly from AOSP source (marked "AOSP source"). It does not mean the brand or chip vendor confirmed it. **[user report]** = reported, not confirmed. **[inferred]** = my reasoning. **[own test]** = our app's observation. Chipset names are stated only where the source names them.

#### By brand

| Brand | Concrete failure | Android | Evidence and tag | Workaround |
|---|---|---|---|---|
| Samsung (current) | Opening a Wi-Fi Aware data link reset the Wi-Fi chip on one Galaxy S21, dropping router Wi-Fi in a loop of about a minute. An S20 FE worked | 13 | [airhop#61](https://github.com/areebahmeddd/airhop/issues/61) [maintainer-confirmed; one device; "firmware fault" is the maintainer's judgment] | Stop using Aware if the session keeps dying within a minute, and offer an off switch (announced for the next release) |
| Samsung (old) | Galaxy Tab 2 7.0: join loops at the Wi-Fi Direct step; it connected on retry. A collaborator says old Samsung software resets Wi-Fi Direct networks if no device is detected within some seconds (he refers to his own Tab 4 on 4.4.2; no log shown for this explanation) | 4.2.2 (reporter) | [open-headunit#1003](https://github.com/andreknieriem/open-headunit/issues/1003) [user report + maintainer statement, not confirmed; obsolete OS] | Cancel and retry |
| Samsung (NOT a brand fault) | Group formed by a Samsung tablet landed on 2.4 GHz (about 10 vs 90 MB/s as the reporter put it) because the sender advertised `supports_5_ghz=false` | not stated | [Bada#287](https://github.com/kyujin-cho/Bada/issues/287) [maintainer-confirmed app bug] | Tell the group owner the truth about 5/6 GHz support and current STA frequency |
| Xiaomi/Redmi/POCO | Redmi Note 14 Pro (MT6789): autonomous group removed after about 10 s with `reason=IDLE` if no client joins. A Redmi 13 on the same Android version worked | 16, HyperOS | [tetherfusenet#603](https://github.com/pyamsoft/tetherfusenet/issues/603) [user report; maintainer had never seen it on another device and asked whether AI wrote the report] | Reporter proposes recreating the group (not shown to work) |
| Xiaomi/Redmi | Redmi 9 Power: join by name and passphrase stuck after `No matched BSS exists, try to find it by scan` until the phone created and removed its own group | 12 | [own test]; code path in [AOSP source](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/android12-release/wpa_supplicant/hidl/1.4/p2p_iface.cpp) | Create+remove own group worked in our test [own test]; cause unproven |
| Xiaomi | Joining a no-internet device hotspot through a React Native library mostly drops. A maintainer's Xiaomi on Android 14 worked | 15 | [wifi-reborn#426](https://github.com/JuanSeBestia/react-native-wifi-reborn/issues/426) [user report, not reproduced] | Maintainer suggested forcing Wi-Fi use before connecting |
| Xiaomi (NOT a brand fault) | The library error "Firmware bugs on OnePlus prevent it from connecting" appeared on Xiaomi after a library change; fixed in 4.13.2 | n/a | [wifi-reborn#419](https://github.com/JuanSeBestia/react-native-wifi-reborn/issues/419) [maintainer fix released; reporter confirmation not read] | Update the library; do not trust that error string |
| OnePlus | WifiNetworkSpecifier connection drops at once and loops | 10 (old) | [WifiUtils#63](https://github.com/ThanosFisherman/WifiUtils/issues/63) [user report; maintainer had no OnePlus]. The thread links [issuetracker 143549613](https://issuetracker.google.com/issues/143549613) (page unreadable to me) | Detect the immediate drop; fall back |
| Oppo | Reno 2Z: WifiNetworkSpecifier dialog never appears; the reporter says manual joining in system Wi-Fi also fails | 11, ColorOS 11.1 | [NorthStar#9](https://github.com/adityadasika21/NorthStar/issues/9) [user report; peer is a motorcycle dashboard] | None proven |
| Realme | No link-failure evidence. One feedback item says locking the app in Recents no longer stops kills on realme UI 5.0 | 14 | [DKMA#2637](https://github.com/urbandroid-team/dont-kill-my-app/issues/2637) [user report, low confidence: the pasted text looks template- or AI-written] | None proven |
| Vivo/iQOO | "vivo X200 Pro receives only on the 3rd try" was an app bug (see Q5). A vivo X300 Ultra user reports nothing appears with a MediaTek Android 10 head unit | | [Bada#288](https://github.com/kyujin-cho/Bada/issues/288) [maintainer-confirmed app bug]; [open-headunit#586](https://github.com/andreknieriem/open-headunit/issues/586) [user report] | Bounded, cancellable upgrade wait |
| Motorola | No primary link failure found. Background-kill feedback only (moto g35; motorola edge 2022 on Android 15) | 15 | [DKMA#4093](https://github.com/urbandroid-team/dont-kill-my-app/issues/4093), [DKMA#4182](https://github.com/urbandroid-team/dont-kill-my-app/issues/4182) [user reports] | #4182 reporter: Developer options "Stay awake" (a developer setting that only affects the screen while charging; not a product fix [inferred]) |
| Google Pixel | (a) Pixel 6a: library reports Wi-Fi connect success but is not usably connected (also user reports for Pixel 6/7 and OnePlus) | 13, 14 | [wifi-reborn#303](https://github.com/JuanSeBestia/react-native-wifi-reborn/issues/303) [maintainer reproduced on 6a; cause not established as Pixel-specific] | One user: call forceWifiUsage *before* connecting fixed a Pixel 7 |
| Google Pixel | (b) Pixel 6: Wi-Fi Direct start rejected by the system; another commenter suggested trying other bands, and the reporter then said the 2.4/5/6 GHz toggle was the cause (6 GHz implied) | 16 | [tetherfusenet#579](https://github.com/pyamsoft/tetherfusenet/issues/579) [user-found fix, one phone] | Do not force 6 GHz. Afterwards the link came up but carried no web traffic (proxy setup) |
| Google Pixel | (c) Reported: Android 15 kills background apps more aggressively (Pixel 8 Pro); "Unrestricted" battery option hidden on 14+ | 14-16 | [DKMA#1539](https://github.com/urbandroid-team/dont-kill-my-app/issues/1539), [DKMA#4242](https://github.com/urbandroid-team/dont-kill-my-app/issues/4242) [user reports]; #1539 cites [issuetracker 385073598](https://issuetracker.google.com/issues/385073598) (unread) | Check `isIgnoringBatteryOptimizations()` instead of trusting the UI label [inferred] |
| Transsion (Infinix, Tecno) | Background restrictions: HiOS 15 / XOS 15 have per-app background activity, "Stop app when idle", autostart, protected apps, Recents lock and a Freezer that stops frozen apps | HiOS/XOS 14-15 | [DKMA#4394](https://github.com/urbandroid-team/dont-kill-my-app/issues/4394) [user report compiled from a 4PDA checklist; author discloses running a related checker site] | One-time user checklist; names vary between updates of the same model |
| itel | No primary evidence found | | | |
| Huawei | P30: system WifiNetworkSpecifier dialog shows but Connect stays greyed out, timeout after 30-40 s, though the network is visible in settings | 10, EMUI | [AARE#347](https://github.com/prototux/AARE/issues/347) [user report; owner (Nov 2026) cannot yet say EMUI or Android 10] | None proven |
| Honor | "HONOR cannot receive from Xiaomi" was the same app bug as the vivo one | 16 | [Bada#285](https://github.com/kyujin-cho/Bada/issues/285) [maintainer-confirmed app bug] | As above |
| Nothing / CMF | No primary evidence found | | | |
| Lava and other India-only brands | No primary evidence found | | | |

#### By chipset family

| Family | What primary evidence names it | Tag |
|---|---|---|
| MediaTek | MT6789 HyperOS 16: 10 s idle group removal ([TFN#603](https://github.com/pyamsoft/tetherfusenet/issues/603)) | [user report] |
| MediaTek | Android 12 LineageOS GSI on an old MediaTek vendor: `createGroup` with a custom name/passphrase returns `WifiP2pManager.ERROR` because the vendor lacks the HIDL 1.2 `addGroup_1_2` interface; the first (unconfigured) start works. Android offers no capability check ([VPNHotspot#793](https://github.com/Mygod/VPNHotspot/issues/793)) | [maintainer-confirmed; custom ROM, not stock] |
| MediaTek (car head units) | MT8666 Android 9: slow (30-40+ s) or failed Wi-Fi Direct ([open-headunit#586](https://github.com/andreknieriem/open-headunit/issues/586)). A collaborator attributes interference on a MediaTek unit to Bluetooth and 2.4 GHz Wi-Fi sharing a chip/band ([open-headunit#964](https://github.com/andreknieriem/open-headunit/issues/964)) | [user report]; the second is a maintainer opinion |
| Qualcomm | A library README reports that Qualcomm firmware rejected 6-digit PINs in Wi-Fi Aware 4.0 pairing attempts with iOS ([react-native-wifi-aware](https://github.com/mahdidavoodi7/react-native-wifi-aware)) | [user report, second-hand] |
| Qualcomm | Redmi 9 Power stuck join. The SoC is not read from our device logs; mapping it to Qualcomm rests on the [spec page](https://m.gsmarena.com/xiaomi_redmi_9_power-10616.php) cited in earlier notes (not re-opened) | [own test] + [inferred] mapping |
| Exynos | No primary report that names Exynos as the cause of anything | gap |
| Unisoc | No primary evidence found | gap |
| Tensor / Snapdragon (Aware 4.0 pairing only) | The second-hand Aware pairing results (Pixel 9 false, Xiaomi 14 false, Galaxy S25 true; [README](https://github.com/mahdidavoodi7/react-native-wifi-aware)) would map to Tensor G4, Snapdragon 8 Gen 3 and, for most S25 models, Snapdragon 8 Elite. If so, two Qualcomm phones disagree, so pairing support does not follow SoC family and is plausibly an OEM firmware choice. No Pixel link fault above is attributed to the SoC | [inferred] mapping from my own knowledge; the source names no SoC |

### Inferences
- [inferred] Vendor-partition age (the Wi-Fi HAL and wpa_supplicant build) may matter more than the SoC brand: VPNHotspot#793 is a missing HAL version, and Redmi 13 vs Redmi Note 14 Pro behaved differently on the same Android version.
- [inferred] Runtime self-test (did the group start, did it survive, what frequency did it get, did bytes flow) with a ladder of fallbacks will cover more phones than a model table.

### Gaps
- No primary link-layer evidence for Realme, itel, Lava, Nothing/CMF, Unisoc or Exynos-specific faults. Absence of reports is not proof they work.
- XDA, Reddit and Xiaomi community: my searches surfaced no usable developer thread; I did not browse those sites directly. Samsung Community search results about One UI 7 hotspot-on-5-GHz problems were consumer hotspot posts that I did not open, so they are not cited.
- issuetracker.google.com pages are JavaScript-rendered; no issue title or status could be read.

## Wi-Fi Direct: createGroup/connect failures, join not finding the group, 2.4 GHz, custom credentials, DFS, dialogs

### Takeaway
The most useful new result is in AOSP's supplicant HAL: a name-and-passphrase join that misses the cached scan can sit with no success or failure event, both when scans return busy and when something replaces or cancels the join's scan handler. In AOSP the framework's own timeout is 120 s, so the app needs a much shorter join watchdog.

### Cited Findings
All items in this block are [maintainer-confirmed: AOSP source], from [android12-release `hidl/1.4/p2p_iface.cpp`](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/android12-release/wpa_supplicant/hidl/1.4/p2p_iface.cpp) unless stated:
- The exact line `No matched BSS exists, try to find it by scan` is printed when a configured join finds no cached BSS entry for the SSID (line ~1791). It then starts its own scan-and-join loop. If a cached entry exists it joins directly.
- `P2P_MAX_JOIN_SCAN_ATTEMPTS` is 3. Retry spacing is 200 ms when an exact frequency is given and 1 s when the value is 0, 2 or 5.
- With an exact frequency, only that one channel is scanned. With band value 2 or 5, the first two attempts skip DFS (radar) channels and the third scans all channels in the band. With frequency 0 the code sets no channel list.
- If the scan request returns `-EBUSY`, the retry count is not consumed (the code comment says so). So while scans stay busy, the 3-attempt limit never advances and `notifyGroupJoinFailure` is not reached through the limit.
- `stopFindInternal` checks whether the pending scan handler is the join handler; if so it swaps in an "ignore" handler and clears the join callback. No join-failure notification is sent in that block. So a stop-find during the join scan silently abandons the join. `cancelConnectInternal` does the same swap (log `Stop pending group scan for canceling connect`), which is the expected behaviour for a cancel.
- `joinScanReq` also logs `Replace current running scan result handler` when it overwrites another handler, which shows the handler is a single shared slot.
- The [android13-release AIDL version](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/android13-release/wpa_supplicant/aidl/p2p_iface.cpp) still reschedules on `-EBUSY` and keeps the limit of 3.
- Upstream hostap's separate join path uses a limit of 10 attempts ([hostap p2p_supplicant.c](https://w1.fi/cgit/hostap/plain/wpa_supplicant/p2p_supplicant.c)), so upstream timing does not describe Android's HAL join.

**Java API to HAL value mapping (do not confuse the two)** [maintainer-confirmed: AOSP source, android12-release]
- In the Java API, `GROUP_OWNER_BAND_AUTO = 0`, `GROUP_OWNER_BAND_2GHZ = 1`, `GROUP_OWNER_BAND_5GHZ = 2` ([WifiP2pConfig.java](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/android12-release/framework/java/android/net/wifi/p2p/WifiP2pConfig.java)).
- `WifiP2pNative.p2pGroupAdd` converts `groupOwnerBand` to the HAL `freq`: Java `2GHZ` (1) becomes HAL 2, Java `5GHZ` (2) becomes HAL 5, and any other value is passed through "as frequency" (0 for auto, or MHz) ([WifiP2pNative.java](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/android12-release/service/java/com/android/server/wifi/p2p/WifiP2pNative.java)). So the "2 or 5" in the HAL bullets above means 2.4 GHz or 5 GHz. In app code use the Java constants with `setGroupOperatingBand`, or real MHz with `setGroupOperatingFrequency`; never pass the HAL numbers.
- Before a **join** (not before creating a group), the same method calls `abortWifiRunningScanIfNeeded`, which aborts running scans on the Wi-Fi client (station) interfaces. AOSP therefore already tries to clear station scans out of the join's way. The service also calls `p2pStopFind()` before this `p2pGroupAdd(config, true)` ([WifiP2pServiceImpl.java](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/android12-release/service/java/com/android/server/wifi/p2p/WifiP2pServiceImpl.java)). It is a one-time abort in this method; it does not show that later scans are blocked.

**What the app sees when the join hangs** [maintainer-confirmed: AOSP source, android12-release]
- The service's group-creating timeout is `GROUP_CREATING_WAIT_TIME_MS = 120 * 1000`. On timeout it runs `handleGroupCreationFailure()`, which marks the state FAILED and sends the P2P connection-changed broadcast, then goes inactive ([WifiP2pServiceImpl.java](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/android12-release/service/java/com/android/server/wifi/p2p/WifiP2pServiceImpl.java)). So if the supplicant reports nothing and nothing else intervenes, an app that already got `connect()` onSuccess can wait about 120 s before a connection-changed broadcast with no group. An OEM build could use a different value.

createGroup / connect failures:
- [maintainer-confirmed] Old MediaTek vendor on a LineageOS 12 GSI: configured group creation returns ERROR; works "once" only because the first start has no saved config. The maintainer's workaround (switch VPN Hotspot, a **root** app, to "Supplicant" mode, which may fall back to the legacy persistent-group call) was confirmed by the user. — [VPNHotspot#793](https://github.com/Mygod/VPNHotspot/issues/793)
- [maintainer-confirmed: project documentation] Group creation can fail or the group can shut down when the chosen channel is unsupported, or when a nearby Wi-Fi Direct device announces it cannot use that channel. Advice: channel 0 (automatic) for stability. — [VPNHotspot README](https://github.com/Mygod/VPNHotspot/blob/master/README.md)
- [maintainer comment] "Some devices" refuse Wi-Fi Direct while connected to another Wi-Fi network, some need Location services on, sometimes toggling airplane mode helps. No models are named. — [tetherfusenet#579](https://github.com/pyamsoft/tetherfusenet/issues/579)
- [maintainer comment] The app cannot control whether the system broadcasts a Wi-Fi Direct group correctly; switching 5 GHz to 2.4 GHz may help a client that cannot see it. — [tetherfusenet#496](https://github.com/pyamsoft/tetherfusenet/issues/496)

Group on 2.4 GHz although 5 GHz was wanted (two diagnosed cases, both app-side):
- [maintainer-confirmed app bug] A Nearby-protocol group owner picks band and channel from the peer's advertised `supports_5_ghz`, `supports_6_ghz`, `ap_frequency` and `sta_frequency`; sending placeholders produced 2.4 GHz from Samsung, while the same Xiaomi forming the group reached 72 MB/s at 5 GHz. — [Bada#287](https://github.com/kyujin-cho/Bada/issues/287)
- [maintainer-confirmed: fix PR merged] On API 29, calling `WifiP2pConfig.getNetworkName()` (exists only from API 30) crashed the 5 GHz path, so every attempt fell back to 2.4 GHz. — [DiAuto#22](https://github.com/shihabal3amri/DiAuto/pull/22)

DFS and regulatory:
- [maintainer comment] On a Pixel 6a running LineageOS 22.1 (Android 15) with country code 00, channels 36-48 were disabled according to the phone's own channel list; the maintainer said to take it to the device/ROM maker. — [VPNHotspot#649](https://github.com/Mygod/VPNHotspot/issues/649)

Idle removal:
- [user report] `P2P-GROUP-STARTED ... freq=2412` followed about 10 s later by removal with `reason=IDLE` on a Redmi Note 14 Pro (HyperOS, Android 16); the app then fails to read group info. Not seen on a Redmi 13. — [tetherfusenet#603](https://github.com/pyamsoft/tetherfusenet/issues/603) (duplicate [#602](https://github.com/pyamsoft/tetherfusenet/issues/602))

Our evidence:
- [own test] Redmi 9 Power (Android 12): join stuck at the "No matched BSS" line until the joiner created and removed its own group.

### Inferences
- [inferred] At least three things fit our stuck join: (a) repeated scan-busy, (b) the join scan handler being cancelled or replaced, or (c) a driver scan that starts but never reports results. (c) also gives one `Scan SSID ... for join` line followed by silence, so silence alone does not prove (b). To tell (a) and (b) apart, check the logs: (a) should repeat `Scan SSID ... for join` attempts without the count passing 0 (and, on the Android 12 code, repeat `P2P: Join scan count 0.`); (b) should show one attempt, perhaps `P2P: Stop pending group scan for stopping find).` or a handler replacement, then silence. These are debug-level lines, so Wi-Fi verbose logging is likely needed. None of the three is proven for our phone.
- [inferred] Why create+remove of an own group cleared it is not established by the code I read. It may reset scan or P2P state. Keep it as an empirical recovery step, tried only after a timeout.
- [inferred] The Redmi's vendor supplicant may differ from AOSP (it may be a vendor fork or an older vendor partition); I did not verify which HAL version it runs.
- [inferred] Since AOSP aborts station scans just before a join, our app should not start Wi-Fi scans (or anything that triggers them) during the join window. This is a precaution that fits cause (a), not a proven fix.
- [inferred] App rules: do not call `stopPeerDiscovery` while a join is pending; time out every join yourself (about 8-10 s, as earlier notes suggest), then `cancelConnect`, then retry. Pass the exact group frequency to the joiner when known: one-channel scan, faster retries, and no first-pass DFS exclusion. A wrong exact frequency would miss the group in all 3 attempts, so use frequency 0 or a band value on the retry.
- [inferred] For old vendors, if a configured `createGroup` returns ERROR, retry once with the legacy `createGroup(channel, listener)` and read back the system-generated credentials. This is the app-level counterpart of VPNHotspot#793, not a tested fix.
- [inferred] If idle removal is real, create the group only once the joiner is ready (BLE handshake first) and recreate it on early removal.

### Gaps
- No new primary report of custom name/passphrase being silently *ignored* (as opposed to failing) on any stock ROM.
- No new brand-specific evidence for reason 2 (BUSY). Earlier notes (`WiFi Direct join failures fix/join_failure_causes.md`) cover the AOSP reason codes and frequency-conflict dialog; I found no new per-brand dialog report.
- GitHub search for `setGroupOperatingBand 2.4GHz` and `WifiP2pConfig setNetworkName passphrase` (issues, created after mid-2020) returned nothing.

## LocalOnlyHotspot and WifiNetworkSpecifier join failures, per brand

### Takeaway
I found no primary per-brand evidence about LocalOnlyHotspot *host* failures on stock phones. For the joiner, the reports are old or single-device (OnePlus 10, Oppo 11, Huawei 10, Pixel 13/14, Xiaomi 15), and none is a clear "searching for devices finds nothing" brand bug with a confirmed cause.

### Cited Findings
- [user report] EMUI/Android 10 greyed-out Connect button and 30-40 s timeout; the owner asks for a non-EMUI Android 10 comparison. The target is a car access point (the thread mentions WPA2/WPA3 transition mode), so security mode is a possible confounder. — [AARE#347](https://github.com/prototux/AARE/issues/347)
- [user report] Oppo Reno 2Z, ColorOS 11.1: no system dialog; app says "network not found or wrong password". — [NorthStar#9](https://github.com/adityadasika21/NorthStar/issues/9)
- [user report, 2020] OnePlus 8 on Android 10 connects then drops in a loop. — [WifiUtils#63](https://github.com/ThanosFisherman/WifiUtils/issues/63). The library [react-native-wifi-reborn](https://github.com/JuanSeBestia/react-native-wifi-reborn/blob/master/android/src/main/java/com/reactlibrary/rnwifi/errors/ConnectErrorCodes.java) still labels this `android10ImmediatelyDroppedConnection` and points to that issue [maintainer-authored source]. Its code raises it whenever the SSID check fails right after `onAvailable`, whatever the brand.
- [maintainer reproduced + user reports] Pixel 6a/Android 13: "success" but not usably connected. One user's table shows Galaxy S21 (13) and S9 (10) working and Pixel 6 (14) failing; another says binding with forceWifiUsage before connecting fixed Pixel 7, with passing tests on a Motorola (11) and Nokia (10). A user also reported Samsung S23/A23 problems (quoted in a maintainer reply). — [wifi-reborn#303](https://github.com/JuanSeBestia/react-native-wifi-reborn/issues/303)
- [user report; maintainer could not match it] Xiaomi Android 15 hotspot join mostly drops. — [wifi-reborn#426](https://github.com/JuanSeBestia/react-native-wifi-reborn/issues/426)
- [maintainer comment] A flutter `wifi_iot` thread about no-internet APs on Android 11+ remains open; a member suggests excluding IP and AP-side faults first. No brand cause. — [WiFiFlutter#352](https://github.com/flutternetwork/WiFiFlutter/issues/352)
- [maintainer comment] In a car-projection app, a Pixel 7a returned `WIFI_NETWORK_UNAVAILABLE(-11)` from Android Auto; a collaborator suspected stale cached state and the reporter later confirmed it worked (occasional retries still needed). This is Android Auto's join, not our API. — [open-headunit#1003](https://github.com/andreknieriem/open-headunit/issues/1003)

### Inferences
- [inferred] "Connected but nothing flows" on a no-internet network is first a socket-binding problem: open sockets through the `Network` from the callback (`network.socketFactory`) or bind the process, on every brand.
- [inferred] Because no brand evidence exists for LocalOnlyHotspot hosting, treat the callback result, the returned SoftAP configuration and the observed frequency as the only truth, and measure on each device.

### Gaps
- No primary per-brand `startLocalOnlyHotspot` failure or forced-2.4-GHz report found (GitHub searches by brand returned only unrelated or non-diagnostic items). Earlier notes (`warm_links_and_speeds.md` section 4) cover API behaviour.
- Nothing citable for Vivo, Realme, Motorola, Transsion, Nothing or Lava on WifiNetworkSpecifier. GitHub searches for Motorola and Realme with that term returned zero hits.

## Wi-Fi Aware: which brands and models really support data paths

### Takeaway
I found no trustworthy per-model support list. `FEATURE_WIFI_AWARE` is necessary but not sufficient: one Galaxy S21 reset its Wi-Fi chip when asked for a data link, and Aware can be torn down by Doze.

### Cited Findings
- [maintainer-confirmed] Galaxy S21 (Android 13): requesting an Aware data link resets the Wi-Fi chip; the same app worked on an S20 FE (reporter), with an S25 Ultra as peer. — [airhop#61](https://github.com/areebahmeddd/airhop/issues/61)
- [user reports + maintainer fixes] Users with Samsungs and a Pixel first saw no Aware links; one posted diagnostics from an S25 Ultra (Android 16) showing Aware "active" with 0 links, then 2 after toggling Wi-Fi. The maintainer fixed app bugs, including that Android tore down Aware sessions after Bluetooth off/on without the app retrying (he says without notifying the app); later the user reported it working. So early "does not work on Samsung" reports there are not proof of hardware faults. — [airhop#37](https://github.com/areebahmeddd/airhop/issues/37)
- [maintainer-confirmed: AOSP source, re-checked] Deep Doze and Aware differ by Android branch. In [android12-release](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/android12-release/service/java/com/android/server/wifi/aware/WifiAwareStateManager.java) and [android13-release](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/android13-release/service/java/com/android/server/wifi/aware/WifiAwareStateManager.java), with the default `PARAM_ON_IDLE_DISABLE_AWARE = 1` (default value read on 12), entering device idle calls `disableUsage(false)`, and I found **no** battery-exemption check in either file. In [android14-release](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/android14-release/service/java/com/android/server/wifi/aware/WifiAwareStateManager.java) it is disabled only if `!isAnyCallerIgnoringBatteryOptimizations()`. In [main](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/aware/WifiAwareStateManager.java) the idle broadcast I read only calls `reconfigure()`, so newer releases may behave differently. OEM builds may differ.
- [maintainer-confirmed for that project] The myco owner observed Aware flapping between a Pixel and a Samsung when the peer dozed, and also describes slower screen-off discovery (2.4 GHz only, about 4 s, from his code reading, which I did not re-check). His escape-hatch statement covers Android 13 too; the android13-release source I read does not show it. The thread later corrects part of the timing analysis. — [myco#30](https://github.com/Origami74/myco/issues/30)
- [user report, second-hand] Wi-Fi Aware **4.0 pairing** support (`isAwarePairingSupported()`, needed for iPhone interop, not for plain Android-to-Android data paths) is mostly false; in reported testing only a Galaxy S25 returned true, while Pixel 9 and Xiaomi 14 returned false. — [react-native-wifi-aware README](https://github.com/mahdidavoodi7/react-native-wifi-aware)
- [vendor blog, old] Runtime check is `hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)`; the 2020 example shows Galaxy S10 yes, OnePlus 5T no. — [Ditto](https://www.ditto.com/blog/does-my-android-phone-support-wi-fi-aware)

### Inferences
- [inferred] Use Aware only after a real data path has succeeded on this pair of phones. Persist a per-device "Aware crashed Wi-Fi" flag (session dies within about a minute, or router Wi-Fi drops on the data-path request) and fall back.
- [inferred] Do not treat Aware as the idle-receiver wake channel; use BLE for that and bring Aware up on demand.

### Gaps
- No primary data-path results for Xiaomi/POCO, Oppo, Realme, OnePlus, Vivo, Motorola, Transsion, Huawei, Nothing or Lava, and none tied to MediaTek or Unisoc.
- The S21's chipset variant was not stated.
- Earlier notes (`Router free Android PC transfer/wifi_aware_nan.md`) also found no list.

## Background kill of a receiver per brand, 2025-2026

### Takeaway
I found no new controlled, per-brand test of a file receiver being killed in 2025-2026. New material is user feedback (Transsion, Pixel, Motorola, HyperOS) plus maintainer statements that some apps stop in the background by design. Earlier notes (`receiver_wakeup.md` section 5 and dontkillmyapp pages) remain the base.

### Cited Findings
- [maintainer-confirmed, app design] Warpinator Android stops its service within about a minute in the background unless "Stop service after leaving app" is turned off. Said while answering a Galaxy A52 user whose disconnects are therefore not proof of a Samsung kill (the user had whitelisting and the background service on; the maintainer's reply was still open to further causes). — [warpinator-android#164](https://github.com/slowscript/warpinator-android/issues/164)
- [user report] Transsion HiOS 15 / XOS 15 steps: App management > app > Battery > "Allow background activity" on and "Stop app when idle" off; Phone Master auto-start and "Protected apps"; Recents lock; disable sleep-mode optimisation; keep the app out of Freezer. One Hot 60 Pro lost a setting after XOS 15.1.2. — [DKMA#4394](https://github.com/urbandroid-team/dont-kill-my-app/issues/4394)
- [user report] Pixel 8 Pro: Android 15 kills background apps that survived on 14. — [DKMA#1539](https://github.com/urbandroid-team/dont-kill-my-app/issues/1539)
- [user report] Pixel on Android 14+: "Unrestricted" is not obvious in the UI and "Allow background usage" defaults to Optimized, so `isIgnoringBatteryOptimizations()` stays false. The issue is closed; I did not read the outcome. — [DKMA#4242](https://github.com/urbandroid-team/dont-kill-my-app/issues/4242)
- [user report] HyperOS 2: denying app-ops to `com.miui.powerkeeper` over adb made kills much milder, at the cost of features. Not usable by an app. — [DKMA#3387](https://github.com/urbandroid-team/dont-kill-my-app/issues/3387)
- [user report] HyperOS 3.0.3.0: the phone still kills the app even after Recents lock and removing battery restrictions. No app, model or reproduction given. — [DKMA#3994](https://github.com/urbandroid-team/dont-kill-my-app/issues/3994)
- [user report, low confidence: pasted text looks template- or AI-written] realme UI 5.0 (Android 14): locking in Recents no longer prevents kills. — [DKMA#2637](https://github.com/urbandroid-team/dont-kill-my-app/issues/2637)
- [user report] One Galaxy S24 Ultra owner says everything works well in the background on One UI 6 and 7, contrasting it with an older vivo X70 Pro+ that "kills everything" (no app or Android version for the vivo). — [DKMA#2042](https://github.com/urbandroid-team/dont-kill-my-app/issues/2042)
- Opened but non-specific: [#4021](https://github.com/urbandroid-team/dont-kill-my-app/issues/4021), [#4085](https://github.com/urbandroid-team/dont-kill-my-app/issues/4085), [#4132](https://github.com/urbandroid-team/dont-kill-my-app/issues/4132) only ask for HyperOS to be documented; Motorola items [#4507](https://github.com/urbandroid-team/dont-kill-my-app/issues/4507), [#4463](https://github.com/urbandroid-team/dont-kill-my-app/issues/4463), [#4379](https://github.com/urbandroid-team/dont-kill-my-app/issues/4379) are empty or unrelated. [#1297](https://github.com/urbandroid-team/dont-kill-my-app/issues/1297) (matched a "Nothing OS" search) shows nothing Nothing-specific in the part I read (general Android 12+ service kills).
- [user reports] Motorola: the documented `batterycare` removal did not apply on a moto g35 (package absent); another user on a motorola edge (2022), Android 15 credits "Stay awake". — [DKMA#4093](https://github.com/urbandroid-team/dont-kill-my-app/issues/4093), [DKMA#4182](https://github.com/urbandroid-team/dont-kill-my-app/issues/4182)
- [maintainer-confirmed: AOSP source] On the Android 12 and 13 AOSP branches, deep Doze disables Wi-Fi Aware even for battery-exempt apps (no exemption check found); 14 adds the exemption (details in the Aware question). This matters for an idle receiver.

### Inferences
- [inferred] Make background health measurable on the device (last service start, unexpected gaps, boot restart seen) and show the brand checklist only after a detected kill or at opt-in.

### Gaps
- No app-specific or reproducible 2025-2026 evidence for Oppo, OnePlus, iQOO/OriginOS, MagicOS, Nothing or Lava; the vivo, realme and Samsung mentions above are single anecdotes. dont-kill-my-app searches for "OriginOS", "ColorOS 15", "MagicOS" and "Lava" (created after June 2024) returned nothing.
- My GitHub searches of `Catfriend1/syncthing-android` failed with a validation error, so that tracker is uncovered.

## What the issue trackers and vendor trackers say (Nearby, LocalSend, KDE Connect, Warpinator, Feem, Send Anywhere, SHAREit/Xender, AOSP/vendor)

### Takeaway
The big projects' trackers contribute little brand-level radio evidence. The best evidence came from Wi-Fi Direct heavy projects (VPNHotspot, TetherFuseNet, open-headunit, Bada) and shows that app-side bugs often look like brand bugs.

### Cited Findings
- [user reports; no maintainer brand finding] `google/nearby`: my brand searches (Xiaomi, Oppo, vivo, Motorola, MediaTek, "Wifi Aware") returned no issues. A Lenovo Tab M10 bandwidth-upgrade disconnect loop has a collaborator asking for bug reports, with no cause in what I read. — [nearby#2168](https://github.com/google/nearby/issues/2168)
- [user-found root cause] Pixel 8a, Android 17: Nearby returned missing-permission errors because Google Play services itself had its Nearby-devices permissions denied on that phone; a commenter says it is device state, not Android 17. — [nearby#4732](https://github.com/google/nearby/issues/4732)
- [maintainer-confirmed app bug] Bada (open-source Quick Share): the receiver offered a Wi-Fi Direct or hotspot upgrade, then blocked in `accept()`; the 30 s coroutine timeout could not interrupt the blocked thread, and the LAN channel went unread. It looked like "vivo/HONOR cannot receive". — [Bada#288](https://github.com/kyujin-cho/Bada/issues/288), [Bada#285](https://github.com/kyujin-cho/Bada/issues/285)
- [maintainer says he sees it sometimes; no cause yet] Bada cannot send to or receive from Samsung devices; open. — [Bada#314](https://github.com/kyujin-cho/Bada/issues/314)
- [bug tracker metadata] KDE Connect uses bugs.kde.org. Its REST API returned 350 `android-application` bugs created since June 2024; a summary-only keyword filter showed no clear brand-specific receiver-kill report (it did show items such as a [Pixel 7 random disconnect](https://bugs.kde.org/show_bug.cgi?id=488959), marked duplicate). I did not open the bugs. — [query](https://bugs.kde.org/buglist.cgi?product=kdeconnect&component=android-application)
- [maintainer-confirmed] Warpinator: see the background question. — [warpinator-android#164](https://github.com/slowscript/warpinator-android/issues/164)
- LocalSend: earlier notes already cover its tracker. LocalSend is LAN-based, so I did not mine it for Wi-Fi Direct. My new searches (since 2025) for Android background or screen-off receive surfaced no relevant brand report.

Workarounds, ranked by strength of evidence:
1. [maintainer-diagnosed root cause] Advertise true 5/6 GHz support and STA frequency to whichever side forms the group ([Bada#287](https://github.com/kyujin-cho/Bada/issues/287)).
2. [maintainer-diagnosed root cause] Make every upgrade attempt truly cancellable and keep serving the existing channel while upgrading ([Bada#288](https://github.com/kyujin-cho/Bada/issues/288)).
3. [maintainer + user confirmed, root only] Legacy group-creation fallback on an old MediaTek GSI ([VPNHotspot#793](https://github.com/Mygod/VPNHotspot/issues/793)).
4. [maintainer plan] Aware circuit breaker for chip resets ([airhop#61](https://github.com/areebahmeddd/airhop/issues/61)); retry after silent session teardown ([airhop#37](https://github.com/areebahmeddd/airhop/issues/37)).
5. [maintainer documentation] Automatic channel for group stability ([VPNHotspot README](https://github.com/Mygod/VPNHotspot/blob/master/README.md)).
6. [user-proven on single phones] Bind to the Wi-Fi network before connecting ([wifi-reborn#303](https://github.com/JuanSeBestia/react-native-wifi-reborn/issues/303)); do not force an unsupported band ([TFN#579](https://github.com/pyamsoft/tetherfusenet/issues/579)); retry on an old Samsung tablet ([open-headunit#1003](https://github.com/andreknieriem/open-headunit/issues/1003)); create+remove own group on Redmi 9 Power [own test].

### Inferences
- [inferred] Suggested ladder for every phone: same LAN, then Wi-Fi Direct (own watchdog; exact frequency first, open frequency second; configured group first, legacy group on ERROR), then the reverse host role, then LocalOnlyHotspot plus specifier, with Aware only where proven. Log reason code, chosen frequency, vendor/model/SDK and time to first byte so the project builds the per-model evidence that does not publicly exist.

### Gaps
- I found no public issue tracker for Feem, Send Anywhere, SHAREit or Xender, and did not search exhaustively for one. I cite nothing from app-store reviews or blogs.
- No chip-vendor bug tracker (Qualcomm, MediaTek, Samsung LSI, Unisoc) entry was found. AOSP issuetracker content could not be read.
- Many GitHub hits in this space are recent trackers that appear to be AI-written research or audits; I did not use them as evidence. TetherFuseNet #603 itself was queried by the maintainer for AI authorship, so rely on its quoted log lines only as a user report.
- No adb or phone testing was done for these notes.
