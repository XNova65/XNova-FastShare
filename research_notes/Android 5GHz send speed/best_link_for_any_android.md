# Best Wi-Fi link for any two Android phones (5 GHz or better), Android 10-17: capability detection, link choice, host choice, safe fallback (research run 2026-11-27)

## How can an ordinary app detect each phone's capabilities, and how reliable is it?

### Takeaway
Public APIs tell you bands, Wi-Fi standard, some concurrency flags, and on Android 14+ the channels allowed per role. In the pages checked, none reports Wi-Fi Direct channel width, spatial-stream count, or whether Wi-Fi Direct plus router Wi-Fi will run on one channel, two bands at once, or time-sliced. So the flags should only filter out impossible options. Real speed has to be measured.

Tags: [documented] = official docs or source code; [measured] = someone ran it (conditions given); [inferred] = my reasoning. "Own" = this project's phones (Redmi 9 Power Android 12, Galaxy M35) and PC. Own results do not prove anything about all phones.

Not repeated here: the existing notes at `E:\opensorce_airdrop_quickshare_alternative\research_notes\Instant background transfer architecture\` (`warm_links_and_speeds.md`: held group, fast join, Aware, LocalOnlyHotspot, ceilings; `redmi_join_failure.md`: AOSP join-scan failure; `data_phase_throughput.md`: TCP, streams, TLS).

### Cited Findings

Radio and standard (API level = "added in", read from the reference pages)
- [documented] `WifiManager.is5GHzBandSupported()` API 21; `is6GHzBandSupported()` API 30; `is60GHzBandSupported()` API 31. Each is described as "Check if the chipset supports" the band. `isP2pSupported()` API 21. `isWifiStandardSupported(int)` API 30, using `ScanResult.WIFI_STANDARD_*` — [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager)
- [documented] `WifiInfo.getFrequency()` API 21 (with Wi-Fi 7 multi-link, it returns the frequency of the associated link with the highest RSSI); `getWifiStandard()` API 30; `getMaxSupportedTxLinkSpeedMbps()` and `getMaxSupportedRxLinkSpeedMbps()` API 30, which can return `LINK_SPEED_UNKNOWN` — [WifiInfo](https://developer.android.com/reference/android/net/wifi/WifiInfo)

Concurrency
- [documented] `isStaApConcurrencySupported()` API 30 (router Wi-Fi plus access point). `isStaConcurrencyForLocalOnlyConnectionsSupported()` API 31 covers only a second client connection made with `WifiNetworkSpecifier`. `isStaBridgedApConcurrencySupported()` API 31. `isDualBandSimultaneousSupported()` API 34. None of these is described as covering Wi-Fi Direct — [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager)
- [documented] Android 16 CDD 7.4.2.1: Wi-Fi Direct is a SHOULD, not a MUST. A device that includes it MUST report `android.hardware.wifi.direct` and **MUST support Wi-Fi and Wi-Fi Direct operations concurrently** ([C-1-4]) — [Android 16 CDD](https://source.android.com/docs/compatibility/16/android-16-cdd)

Channels
- [documented] `getUsableChannels(band, mode)` and `getAllowedChannels(band, mode)` are public from API 34 and need `NEARBY_WIFI_DEVICES`. Modes include `OP_MODE_WIFI_DIRECT_GO`, `OP_MODE_WIFI_DIRECT_CLI`, `OP_MODE_STA`, `OP_MODE_SAP` and `OP_MODE_WIFI_AWARE`. `getUsableChannels` applies the regulatory domain plus device limits "such as concurrency state and interference due to other radios". `getAllowedChannels` is regulatory only. A 5 GHz query must use the "with DFS" band constant or it throws, and callers must not assume DFS is allowed. An empty list means no channel is available — [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager)

Wi-Fi Direct (`WifiP2pManager`, `WifiP2pConfig`, `WifiP2pGroup`)
- [documented] `WifiP2pConfig.Builder` API 29: `setNetworkName` (must begin `DIRECT-xy`), `setPassphrase`, `setGroupOperatingBand`, `setGroupOperatingFrequency`, `enablePersistentMode` (off by default), `setDeviceAddress`. API 34: `setGroupClientIpProvisioningMode`. API 36: `setPccModeConnectionType`, `setPairingBootstrappingConfig`, `setAuthorizeConnectionFromPeerEnabled`. API 37: `setPairingDiscoveryChannelFrequencyMhz` — [WifiP2pConfig.Builder](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig.Builder)
- [documented] For a host, a requested band or exact frequency is mandatory: if the group cannot be created there, the operation fails. For a joiner, a frequency means "scan only that frequency", a band means "scan only that band", and AUTO (the default) means scan all supported frequencies. Band and frequency are mutually exclusive — [WifiP2pConfig.Builder](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig.Builder)
- [documented] `GROUP_OWNER_BAND_2GHZ`/`5GHZ`/`AUTO` API 29; `GROUP_OWNER_BAND_6GHZ`, `P2P_VERSION_1`, `P2P_VERSION_2` API 36 — [WifiP2pConfig](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig)
- [documented] API 33: `discoverPeersOnSpecificFrequency`, `discoverPeersOnSocialChannels`, `isChannelConstrainedDiscoverySupported` (gates the two), `startListening`, `addExternalApprover`. API 34: `getListenState`. API 35: `registerWifiP2pListener`. API 36: `isWiFiDirectR2Supported`, `isPccModeSupported` (R1/R2 compatibility; legacy WPA2 or R2 WPA3) — [WifiP2pManager](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pManager)
- [documented] `createGroup(channel, config, listener)` is API 29 and accepts legacy Wi-Fi clients too. Apps targeting 13+ need `NEARBY_WIFI_DEVICES` with `neverForLocation` (otherwise also fine location); apps targeting lower need `ACCESS_FINE_LOCATION` — [WifiP2pManager](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pManager)
- [documented] `WifiP2pGroup.getFrequency()` API 29 gives the group's real frequency. `getGroupOwnerBssid()` and `getSecurityType()` are API 36 — [WifiP2pGroup](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pGroup)

Wi-Fi Aware, hotspot, joiner-side requests
- [documented] Aware `Characteristics`: `isInstantCommunicationModeSupported()` API 31; `getNumberOfSupportedDataPaths()` and `getNumberOfSupportedDataInterfaces()` API 33 — [Characteristics](https://developer.android.com/reference/android/net/wifi/aware/Characteristics). `AwareResources.getAvailableDataPathsCount()` API 31 — [AwareResources](https://developer.android.com/reference/android/net/wifi/aware/AwareResources). Availability can change at any time — [Aware guide](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- [documented] `startLocalOnlyHotspot` API 26. `startLocalOnlyHotspotWithConfiguration(SoftApConfiguration, …)` API 36, needs `CHANGE_WIFI_STATE` and `NEARBY_WIFI_DEVICES`. A custom-configured hotspot cannot share with a default one (first request wins) — [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager). `SoftApConfiguration.Builder` is public from API 36 (`setChannels`); `setWifiSsid`, `setPassphrase`, `setBssid` are 36.1 — [SoftApConfiguration.Builder](https://developer.android.com/reference/android/net/wifi/SoftApConfiguration.Builder)
- [documented] `WifiNetworkSpecifier.Builder`: `setSsid`/`setBssid` API 29, `setBand` API 31, `setPreferredChannelsFrequenciesMhz` API 34 — [WifiNetworkSpecifier.Builder](https://developer.android.com/reference/android/net/wifi/WifiNetworkSpecifier.Builder)

### Inferences
- [inferred] `getMaxSupportedTx/Rx` is a property of a live `WifiInfo` connection, so treat it as "this phone with this router", not the phone's Wi-Fi Direct maximum. The one-line reference text does not define it further. Use it only as a hint (a high value suggests 2 streams or 80/160 MHz). A phone with no router connection gives nothing.
- [inferred] `false` is a good reason to skip an option. `true` only permits trying it. The "chipset supports 5 GHz" wording does not promise that 5 GHz group ownership works in this country, on this firmware, in this concurrency state.
- [inferred] The CDD concurrency rule means router Wi-Fi plus Wi-Fi Direct should work on compliant phones. The clause says nothing about speed or about which channels can be combined.
- [inferred] Version gating: API 29-32 has the full-config `createGroup`/`connect`, learns the channel from `WifiP2pGroup.getFrequency()`, needs location permission, and has no usable-channel query. API 33 adds channel-limited discovery. API 34 adds usable channels and the dual-band flag. API 36 adds R2/6 GHz and hotspot channel control.

### Gaps
- No source on how often any of these flags is wrong, per brand or chipset. I found no field-reliability data.
- No public method found for P2P channel width, spatial streams, or P2P same-channel/multi-channel capability. This is absence in the pages checked, not a stated guarantee.
- The 6 GHz Wi-Fi Direct hardware list is unknown. I only checked API availability.
- CDD wording for Android 10-15 was not checked (only the Android 16 CDD).

## Which link gives the highest real speed for a given pair?

### Takeaway
The best-supported rule is to use a direct 5 GHz link and, if the host is on a router, put the group on that same channel; going through the router is usually the slowest. I found no controlled smartphone measurement of same-channel versus different-channel Wi-Fi Direct, or of 80 versus 160 MHz, so those must be measured on the device.

### Cited Findings
Own measurements (app-level)
- [measured, own] 1 GB over the direct link: PC to phone 74 MB/s, phone to PC 55 MB/s; router about 16 MB/s; Android to Android 32 MB/s with link up in 2.4 s (2026-11-24) — project memory `C:\Users\sampa\.claude\projects\E--opensorce-airdrop-quickshare-alternative\memory\project_android_only_beat_quickshare.md`
- [measured, own] Two 1-stream 80 MHz phones (433 Mbps link): direct 26-30 MB/s; the router fallback 3-10 MB/s. As of 2026-11-27 the Redmi sends at 10-15 MB/s but receives about 31 on the same radio, unexplained — `C:\Users\sampa\.claude\projects\E--opensorce-airdrop-quickshare-alternative\memory\project_wifi_direct_phone_link_findings.md` and `C:\Users\sampa\.claude\projects\E--opensorce-airdrop-quickshare-alternative\memory\project_android_only_beat_quickshare.md`
- [measured, own] Forming a direct link while sending over the router dropped the router send to 2.4 MB/s (20 MB/s alone) — [warm_links_and_speeds.md](../Instant%20background%20transfer%20architecture/warm_links_and_speeds.md)

Concurrency and channel
- [documented] Some chip vendors time-share the radio when client and access point are on the same band but different channels, causing "a severe drop in performance". The suggested fix is Channel Switch Avoidance, e.g. moving the AP to the client's channel. The page is about SoftAP, not Wi-Fi Direct — [AOSP STA/AP concurrency](https://source.android.com/docs/core/connect/wifi-sta-ap-concurrency)
- [documented] Two client connections can run as multi-channel, same-channel or dual-band. AOSP recommends 2x2+2x2 dual-band-simultaneous chips to avoid performance problems. In its multi-channel guidance, `DUAL_STA_TRANSIENT_PREFER_PRIMARY` is 70% primary / 30% secondary airtime. This is client+client, not Wi-Fi Direct — [AOSP STA/STA concurrency](https://source.android.com/docs/core/connect/wifi-sta-sta-concurrency)
- [documented] Current upstream Android `wpa_supplicant`, choosing a host channel without a forced one, tries the frequencies already in use (the router channel) before other choices, if P2P can host on them (`P2P: Use shared freq … for GO`; this can be disabled by `p2p_ignore_shared_freq` when unused channels exist). The later "best channel" fallbacks are tried in the order best overall, **best 2.4 GHz, then best 5 GHz** — [p2p_supplicant.c](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/main/wpa_supplicant/p2p_supplicant.c)

Channel width
- [documented] The Android supplicant's add-group calls pass `CONF_OPER_CHWIDTH_USE_HT`, with VHT/HE taken from device config (`p2p_go_vht`, `p2p_go_he`) — [aidl/vendor/p2p_iface.cpp](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/main/wpa_supplicant/aidl/vendor/p2p_iface.cpp). For a P2P group with no explicit width (and a secondary channel), the default branch of `wpas_conf_ap_vht` tries **160 MHz first if supported, otherwise 80 MHz** — [ap.c](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/main/wpa_supplicant/ap.c)

- [documented] In `wpas_conf_ap_vht`, VHT setup is skipped when there is no secondary channel (`if (!conf->secondary_channel) goto no_vht;`) — [ap.c](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/main/wpa_supplicant/ap.c). The add-group code sets `ht40 = p2p_go_ht40 || vht` from device configuration — [aidl/vendor/p2p_iface.cpp](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/main/wpa_supplicant/aidl/vendor/p2p_iface.cpp)

Other evidence
- [measured, search summary only, PDF not read, not Wi-Fi Direct] In a 2011 multi-AP Wi-Fi system (Spider), two APs on one channel gave more than 400% higher throughput than a multi-channel arrangement, partly due to switching cost — [Spider tech report](https://web.cs.umass.edu/publication/docs/2011/UM-CS-2011-016.pdf)
- [documented, pointer only] The peer-reviewed Wi-Fi Direct TCP figure (about 55 MB/s on 802.11ac, second-hand), Wi-Fi Aware claims, hotspot anecdotes and LocalSend numbers are already in [warm_links_and_speeds.md](../Instant%20background%20transfer%20architecture/warm_links_and_speeds.md).

### Inferences
- [inferred] Expected order for two phones, to be overridden by measurements:
  1. Direct 5 GHz (or 6 GHz) where every associated radio shares the group channel (both on router channel f, or only the host associated on f, or neither associated).
  2. Direct 5 GHz where one radio must serve two channels. It may still beat the router, but can also be very slow on time-sharing chips.
  3. Same-LAN through the router. Every byte is on air twice if both phones are Wi-Fi clients on one radio, so each hop gets about half the airtime. A router with separate radios/bands for the two phones (or mesh with dedicated backhaul) can break this rule, so a fast Wi-Fi 6 LAN can win.
  4. 2.4 GHz direct, then Bluetooth.
- [inferred] LocalOnlyHotspot and Wi-Fi Direct use the same radio, so neither has a built-in speed advantage. Choose by which one connects. Aware likewise has no demonstrated speed advantage and only works phone to phone where both support it.
- [inferred] 80 versus 160 MHz is not a public app setting for Wi-Fi Direct (no width setter in the builder). Choose the frequency and let the driver choose width. On a DFS-region 5 GHz channel, 160 MHz may be unavailable. An upstream default does not show what vendor firmware does.
- [inferred] A phone whose OEM configuration leaves `p2p_go_vht` / `p2p_go_ht40` off could host at only 20 or 40 MHz even on 80 MHz-capable hardware (vendor drivers or firmware may override this). I found no public API giving a Wi-Fi Direct link's width or rate, so measured throughput is how an app would notice. A role swap therefore also tests the host's width configuration, and is one possible, unproven explanation to check for the own Redmi 10-15 versus 31 MB/s asymmetry (only if the host differed between the two directions).
- [inferred] Because upstream's fallback tries 2.4 GHz before 5 GHz when it has no better information, always request 5 GHz (band or exact frequency) and never rely on AUTO for speed. Vendor builds may differ.
- [inferred] If the host's router is on 2.4 GHz, a 5 GHz group needs dual-band-simultaneous or time slicing. `isDualBandSimultaneousSupported()` (34+) is a positive hint, but it does not state that the Wi-Fi Direct combination is covered.

### Gaps
- No measured smartphone Wi-Fi Direct numbers found for same-channel versus multi-channel, 80 versus 160 MHz, DFS channels, or direct versus same-router on identical hardware. Two targeted searches found only multi-AP, patent and 2.4 GHz interference material.
- No comparative LocalOnlyHotspot or Aware throughput on the same pair.
- Per-OEM values of `p2p_go_vht`, `p2p_go_ht40` and `p2p_go_he` are unknown.
- The own numbers come from one phone pair plus one PC. They are not "hardware limits" for other phones.

## Who should be the group owner, and how does it affect throughput?

### Takeaway
I found no controlled study showing that "stronger radio hosts", "sender hosts" or "receiver hosts" is faster in general. Choose the host by feasibility first (permission, background ability, channel, join history), then learn the faster role per pair. google/nearby by default has the advertiser host.

### Cited Findings
- [documented] In google/nearby the side that initiates the upgrade starts the medium and listens. The source states that for the advertiser "the default host would have been us", and it ignores a path-available frame on an advertiser unless there has been a role switch — [bwu_manager.cc](https://github.com/google/nearby/blob/main/connections/implementation/bwu_manager.cc)
- [documented] For Wi-Fi Direct (outside the Apple cases), nearby's dynamic role switch returns true only if the local side can be a group client, **cannot** be a group owner, and the remote can be a group owner. The switch applies only when that feature is enabled and the client is not already using a P2P medium — [bwu_manager.cc](https://github.com/google/nearby/blob/main/connections/implementation/bwu_manager.cc)
- [documented] Peers send a `medium_role` (which host/client roles they support) in `MediumMetadata`, and an `UPGRADE_PATH_REQUEST` can delegate hosting to the other side — [offline_wire_formats.proto](https://github.com/google/nearby/blob/main/connections/implementation/proto/offline_wire_formats.proto)
- [measured, own] Hosting was quick on both phones (group up in 120-350 ms); the joins were what failed — [redmi_join_failure.md](../Instant%20background%20transfer%20architecture/redmi_join_failure.md)
- [measured, own] When the M35 is the sender, the direct link works every time (about 2 s set-up, 400 MB in 15 s). When the Redmi is the sender, the join stalled 7 s and the invite 9 s, then fell back to the router. This predates today's reset fix, and it does not isolate which phone was host from which was sender — `C:\Users\sampa\.claude\projects\E--opensorce-airdrop-quickshare-alternative\memory\project_wifi_direct_phone_link_findings.md`
- [documented] On Android 12 and lower, `connect()`/`createGroup()` need location access, which for this app is valid only while it is on screen or running a `location`-type foreground service. Android 13+ uses `NEARBY_WIFI_DEVICES` — [WifiP2pManager](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pManager); the app-op detail comes from the project's AOSP reading in the same memory note

### Inferences
- [inferred] Role does not change the PHY: both ends share one channel, and rate depends on the weaker end's streams and width in each direction. Role can still matter through the host's concurrency behaviour (its router channel decides whether anyone is multi-channel), power save, and vendor firmware differences between AP and client mode. None of these effects is quantified.
- [inferred] A better host rule than "stronger radio": (1) can it legally and technically host on a 5 GHz channel now; (2) can it do so from the background (13+ is easier than 12 and lower); (3) is it the one with the 5 GHz router channel; (4) did this role work and run fast for this pair before; (5) tie: the receiver, which is usually already waiting. The rule has not been measured.
- [inferred] If one direction is oddly slow (the own 10-15 versus 31 MB/s case), test a role swap before calling it a radio limit: same direction of data, host flipped, and compare.

### Gaps
- No experimental comparison of GO versus client throughput on modern phones. One search returned only multi-group, fairness and power studies.
- The Android Quick Share implementation (Google Play services) is closed. The open repository does not show how the Android app fills in roles.

## What vendor quirks exist, and what generic techniques make joining robust?

### Takeaway
Public multi-brand evidence is thin, so code for symptoms instead of brands. Clean up fully, give the joiner the exact frequency, retry with a wider scan, swap roles, then fall back. In today's own test, creating and removing the joiner's own group before each join and retry took one Redmi from alternating success/failure to 8 of 8.

### Cited Findings
- [measured, own, 2026-11-27, one Redmi, n=8] A phone joining another phone's group could get stuck in a search that never found it. Opening and closing a group of its own right before joining, and again as a retry, went from alternating success/failure to 8 of 8 successes — own-app result from the task brief, 2026-11-27
- [documented] AOSP framework (local copy of unknown release): a `connect()` with a full group config calls `p2pStopFind()` then `p2pGroupAdd(config, true)`. `stopPeerDiscovery` in the inactive state calls `p2pStopFind()` **and `p2pFlush()`** "to clear state peer data" — [WifiP2pServiceImpl.java](../WiFi%20Direct%20join%20failures%20fix/WifiP2pServiceImpl.java) (around lines 3808-3866)
- [documented] The same file stops an active P2P find while discovery is blocked and resumes it later (`mDiscoveryBlocked`). It uses a 120 s discovery timeout, a 120 s group-creating timeout and a 150 s interface idle shutdown — same file (lines 225-293, 3295-3303)
- [documented] The current supplicant join path stops any P2P find, then starts a join that scans; it can fail at once with "Failed to start scan" — [aidl/vendor/p2p_iface.cpp](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/main/wpa_supplicant/aidl/vendor/p2p_iface.cpp)
- [documented] The Android 12 branch gave up a join after 3 scans (about 1 s with an exact frequency, about 3 s with a band) — [Android 12 p2p_iface.cpp](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/android12-release/wpa_supplicant/hidl/1.4/p2p_iface.cpp), analysed in [redmi_join_failure.md](../Instant%20background%20transfer%20architecture/redmi_join_failure.md). Upstream main `p2p_supplicant.c` defines `P2P_MAX_JOIN_SCAN_ATTEMPTS 10` — [p2p_supplicant.c](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/main/wpa_supplicant/p2p_supplicant.c). I did not verify that the current AIDL join path uses that constant
- [measured, informal, other brand] google/nearby issue 2168: on Lenovo Tab M10 tablets (logs show a Unisoc Wi-Fi service) the upgrade failed with "Failed to start a Wifi hotspot" and the connection kept dropping. A first-reply comment, which says it is only "from just a glance", suggests that trying Wi-Fi Direct on 2.4 GHz after 5 GHz failed may disturb Bluetooth — [google/nearby#2168](https://github.com/google/nearby/issues/2168)
- [documented] google/nearby ships retry settings for the hotspot medium: 3 scan retries, 3 connection retries 2000 ms apart, a 10000 ms connection timeout, and 10 IP checks 500 ms apart — [nearby_platform_feature_flags.h](https://github.com/google/nearby/blob/main/internal/platform/flags/nearby_platform_feature_flags.h). These are not claimed to be the Android Play services values. The Windows Wi-Fi Direct code also retries in a loop — [windows/wifi_direct_medium.cc](https://github.com/google/nearby/blob/main/internal/platform/implementation/windows/wifi_direct_medium.cc)
- [measured, own] Joining the other phone's group as an ordinary Wi-Fi client with `WifiNetworkSpecifier` failed with "No devices found" (the Redmi could not see the M35's group) and left a Settings dialog, so it was removed — `C:\Users\sampa\.claude\projects\E--opensorce-airdrop-quickshare-alternative\memory\project_wifi_direct_phone_link_findings.md`
- [documented, earlier project reading] `connect()` while the phone still has its own group means "invite", and BUSY means the state machine is not idle. Wait until Android reports no group before joining — same memory note
- [documented] A specific `WifiNetworkSpecifier` request shows a user dialog the first time; approval is remembered for that access point and app — [Network Request API](https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap)

Unverified multi-brand leads (all come from an AI-written secondary summary, dated 2026-08, that I read; I did not verify the primary pages)
- [unverified lead] A 2023 Google community thread, said to cover Pixel 7a, OnePlus, Motorola and Xiaomi with Windows PCs, is summarised as: Nearby Share dropping to 2.4 GHz or routing over the access point, under 10 MB/s, and about 40 MB/s only on a true 5 GHz direct link. My own fetch of the thread returned only page chrome — primary: [Google support thread 233651403](https://support.google.com/android/thread/233651403/instead-of-5ghz-wifi-direct-nearby-share-either-uses-wifi-2-4ghz-or-broadband-bandwidth?hl=en); secondary: [AI-written summary](https://github.com/felixlix45/WiFiles/issues/3)
- [unverified lead] vivo's EasyShare is described as using a local hotspot plus QR code instead of `WifiP2pManager` (said to be tested in Feb 2024 on iQOO Android 13 and Samsung Android 14). The summary's further claim that vivo engineers deliberately avoid the P2P API is its own interpretation — primary: [XDA thread](https://xdaforums.com/t/wifi-direct-sharing-files-without-wifi-or-internet-in-2024.4658565/); secondary: [AI-written summary](https://github.com/felixlix45/WiFiles/issues/3)
- [unverified lead] OnePlus users reported Wi-Fi Direct transfers of 1-3 Mbps on OxygenOS (consumer report, date and conditions unknown) — primary: [OnePlus community](https://community.oneplus.com/threads/slow-wifi-direct-transfer-speed.147049/); secondary: [AI-written summary](https://github.com/felixlix45/WiFiles/issues/3)
- [unverified lead] Galaxy S24 Quick Share over Wi-Fi Direct is said to have broken after a February 2025 security patch and worked again later — primary: [Samsung EU community](https://eu.community.samsung.com/t5/galaxy-s24-series/quick-share-issues/td-p/11802086); secondary: [AI-written summary](https://github.com/felixlix45/WiFiles/issues/3)
- [unverified lead] LocalSend's Wi-Fi Direct request is summarised as closed in August 2026 as a duplicate of a Wi-Fi Aware request, not implemented — primary: [localsend#2298](https://github.com/localsend/localsend/issues/2298); secondary: [AI-written summary](https://github.com/felixlix45/WiFiles/issues/3)
- [inferred] google/nearby#2168 is also the closest chipset-level data point for Transsion phones, many of which are said to use Unisoc chips: its log shows a Unisoc Wi-Fi service. It was seen on a Lenovo tablet, not a Transsion phone, and I did not verify Transsion's chipset mix — [google/nearby#2168](https://github.com/google/nearby/issues/2168)

### Inferences
- [inferred] Why the group reset helps is **not established**. Candidates: it resets the supplicant's P2P/scan state, recreates the P2P interface or flushes a stale BSS table. Keep it as a measured, vendor-neutral workaround, verify it on more brands, and log whether it was needed. A cheaper variant to A/B test is `stopPeerDiscovery()` (which flushes in the AOSP code above).
- [inferred] Cleanup order: `requestGroupInfo`; if a group exists, `removeGroup` and wait for the connection-changed broadcast or a null group; `cancelConnect` (ignore failure); `stopPeerDiscovery`; the reset (`createGroup`, wait until formed, `removeGroup`, wait until gone); `connect(config)`. On BUSY, back off briefly and repeat the cleanup. Never remove a group the app did not create without checking (it may be screen casting or a printer).
- [inferred] Side effects of the reset: the joiner briefly beacons as a host, may change its radio channel arrangement, and adds latency. Use a distinct random network name, do it before sending credentials-dependent traffic, and do not do it on a phone that is serving another group.
- [inferred] Band fallback for a joiner: exact frequency from the host's `getFrequency()` first (shortest scan), then `GROUP_OWNER_BAND_5GHZ`, then AUTO. Because the host's channel is known, a wider scan only helps if the reported frequency was wrong or the exact-frequency scan misses.
- [inferred] Persistent groups: `enablePersistentMode(true)` is public, but a known name and passphrase already give a direct join, so persistence is not needed for speed. It also makes stale-credential behaviour another variable.

### Gaps
- No **verified primary** join or speed reports for Oppo, Realme, OnePlus, Vivo, iQOO, Motorola, Pixel or Transsion. The brand mentions above are unverified leads (OnePlus, Vivo/iQOO, Motorola, Pixel, Xiaomi, Samsung). I saw nothing specific to Realme or Transsion phones, and no Oppo-specific detail. My own searches (one web search, several GitHub issue queries) found no on-point primary report.
- LocalSend's tracker shows Wi-Fi Direct only as feature requests in my query (e.g. [#189](https://github.com/localsend/localsend/issues/189)); I found no join-quirk reports there. I did not search Feem, Send Anywhere or SHAREit trackers specifically, and know of no source from them.
- An AI-written research comment on a small GitHub project points to Google issue tracker 271303579 (2.4 GHz band request ignored on some phones). I could not verify the primary issue, so treat it only as a lead: [issue 271303579](https://issuetracker.google.com/issues/271303579).
- The 8/8 result has no control for other brands, Android versions or radio conditions.

## How does google/nearby choose frequency and host, and does it use multiple sockets?

### Takeaway
Peers exchange 5/6 GHz support, the router frequency, per-medium usable channels and supported roles before upgrading. Mediums are tried in a fixed preference order, the advertiser hosts by default, and the host sends back its credentials with the real frequency. The multiplexing code I found is for virtual sockets (flagged for Bluetooth), not evidence of parallel TCP streams for speed.

### Cited Findings
- [documented] `MediumMetadata` has `supports_5_ghz`, `supports_6_ghz`, `bssid`, `ip_address`, `ap_frequency`, `mobile_radio`, `available_channels`, `wifi_direct_cli_usable_channels`, `wifi_lan_usable_channels`, `wifi_aware_usable_channels`, `wifi_hotspot_sta_usable_channels`, `medium_role` and `supported_wifi_direct_auth_types`. The connection request carries it — [offline_wire_formats.proto](https://github.com/google/nearby/blob/main/connections/implementation/proto/offline_wire_formats.proto)
- [documented] `WifiDirectCredentials` carries `ssid`, `password`, `port`, `frequency`, `gateway`, IPv6 address, `device_name`, `pin`. Hotspot credentials also carry `frequency` — same file
- [documented] The Wi-Fi Direct handler starts a group and a server socket, then sends credentials including the group's frequency; the other side passes that frequency into its connect call. A group already up for another upgrade is not torn down if this one fails — [wifi_direct_bwu_handler.cc](https://github.com/google/nearby/blob/main/connections/implementation/mediums/wifi_direct/wifi_direct_bwu_handler.cc)
- [documented] "Mediums are sorted in order of decreasing preference": AWDL, Wi-Fi LAN, Wi-Fi Aware R4, Wi-Fi Direct, Wi-Fi hotspot, WebRTC, Bluetooth, BLE (when enabled) — [medium_selector.h](https://github.com/google/nearby/blob/main/connections/medium_selector.h)
- [documented] On a first upgrade, `ChooseBestUpgradeMedium` takes the first mutually available medium in that preference list. It filters out those unavailable locally or by role, and has retry/next-medium logic with delays — [bwu_manager.cc](https://github.com/google/nearby/blob/main/connections/implementation/bwu_manager.cc)
- [documented] The multiplex protocol sends frames "on a virtual socket"; the related flag is described as enabling multiplexing "for Bluetooth" — [multiplex_frames.proto](https://github.com/google/nearby/blob/main/proto/mediums/multiplex_frames.proto), [nearby_connections_feature_flags.h](https://github.com/google/nearby/blob/main/connections/implementation/flags/nearby_connections_feature_flags.h)

### Inferences
- [inferred] In this open code, LAN ranks above Wi-Fi Direct by static preference, not a speed test. An app that measures can beat it where the router path is slow.
- [inferred] In Quick Share terms the receiver is the advertiser, so it would be the default host. The mapping of Quick Share roles onto this library was not verified in the Android app.
- [inferred] I saw nothing that stripes one payload over several Wi-Fi sockets. This rests on file names, flags and targeted reading, not a full audit.

### Gaps
- The Android platform implementation (how the frequency is picked, 2.4 versus 5 GHz, `ap_frequency` use) is not in the open repository paths I checked.
- No timing or throughput numbers in the source.

## How should the app measure, remember and adapt per device pair? (including the decision algorithm)

### Takeaway
Exchange a small capability record over the channel that already exists, drop impossible links, try the best-ranked candidate with strict time limits while data keeps flowing on the fallback, and record per pair, direction, role and radio situation what connected and how fast. All of the algorithm below is [inferred] design unless a bullet says otherwise; its thresholds are starting values to tune, not findings.

### Cited Findings
- [documented] Capability exchange before upgrading is what google/nearby does (`MediumMetadata`) — [offline_wire_formats.proto](https://github.com/google/nearby/blob/main/connections/implementation/proto/offline_wire_formats.proto)
- [documented] The actual group channel is readable after formation (`WifiP2pGroup.getFrequency()`, API 29) — [WifiP2pGroup](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pGroup)
- [documented] Per-role usable channels, including concurrency limits, are readable on API 34+ — [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager)
- [inferred, estimate from earlier project note] 2 parallel TCP streams are a measure-first option, estimated at 0-5% on a clean 5 GHz link and +10-25% on Wi-Fi Direct or marginal links, with nothing beyond 4. These percentages are explicitly labelled estimates there — [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md)

### Inferences

#### Step 1. Capability record (each phone, exchanged over BLE/Bluetooth/LAN, encrypted for paired peers)
- Static: `SDK_INT`; manufacturer, model, build fingerprint; `hasSystemFeature(FEATURE_WIFI_DIRECT)` and `isP2pSupported()`; `is5GHzBandSupported()`; 30+: `is6GHzBandSupported()`, `isWifiStandardSupported(11AC/11AX/11BE)`, `isStaApConcurrencySupported()`; 34+: `isDualBandSimultaneousSupported()`; 33+: `isChannelConstrainedDiscoverySupported()`; 36+: `isWiFiDirectR2Supported()`, `isPccModeSupported()`; `hasSystemFeature(FEATURE_WIFI_AWARE)`.
- Live: Wi-Fi on; location toggle on (needed on 12 and lower); permissions usable **right now in background**; STA frequency and standard (from `NetworkCapabilities.getTransportInfo()` as `WifiInfo`; handle redacted/unknown values); max Tx/Rx hints (30+); hotspot/tethering or existing P2P group in use; 34+: `getUsableChannels(5 GHz with DFS, OP_MODE_WIFI_DIRECT_GO)` and `(…CLI)`; `WifiAwareManager.isAvailable()` and free data paths; thermal and battery state.
- Treat every query as fallible: catch exceptions, and treat "unknown" as "may try", never as "no".

#### Step 2. Link candidates
- Direct Wi-Fi requires P2P on both (or one P2P host plus a hotspot-style join as a user-visible fallback) and 5 GHz on both.
- LAN candidate only after a real socket probe succeeds (client isolation looks like a timeout).
- If a LAN or warm link exists, **start sending on it** when the file is small or while preparing the upgrade. Switch only if the expected time saved is larger than set-up time: use direct if `size/rLAN > tSetup + size/rDirect`. Caveat: own data shows forming a direct link can cripple a concurrent router transfer (20 to 2.4 MB/s), so on a single radio pause or accept the slowdown during formation, and for large files form the link first.

#### Step 3. Host
Score in this order; first decisive item wins:
1. Hard gates: can create a group now (permission, background rules, not tethering, GO channel list non-empty on 34+).
2. Pair history: the role with the best recent success rate, then best median speed.
3. Exactly one phone on a 5/6 GHz router channel that it can host on: that phone hosts.
4. Tie-breaker: if one phone is Android 13+ and the other 12 or lower, the 13+ phone hosts.
5. Otherwise the receiver (advertiser) hosts.

This **replaces** the rule order in [redmi_join_failure.md](../Instant%20background%20transfer%20architecture/redmi_join_failure.md) section D, which put "the Android 13+ phone hosts" first. Here it is only a tie-breaker. It still helps avoid an invite that needs a tap on an Android 12 phone, but gates, pair history and the router channel come first. Swapping roles does not remove the Android 12 permission limit, because the **joiner** also calls `connect()`; a foreground `location`-type service is what addresses it.

#### Step 4. Frequency (MHz), then band
Let fH = host STA frequency, fJ = joiner STA frequency, G = host's GO-usable set, C = joiner's client-usable set (34+; below 34 unknown, so just try).
1. fH = fJ, 5/6 GHz, in G and C: use fH.
2. fH is 5/6 GHz and in G ∩ C (joiner unassociated or on another band): use fH.
3. fH not usable, fJ 5 GHz and in G ∩ C: either use fJ (joiner stays single-channel, host may be multi-channel) or swap host so the 5 GHz-associated phone hosts. Prefer swapping; learn from history.
4. Phones on different 5 GHz channels: someone is multi-channel unless the hardware handles it. Try host-on-fH first, then swapped; keep the faster.
5. Nobody on 5 GHz: `GROUP_OWNER_BAND_5GHZ` (let the host pick). On 34+, optionally try a specific non-DFS channel common to G and C.
6. Host creation fails on an exact frequency: retry with `GROUP_OWNER_BAND_5GHZ`; then swap host; then AUTO (accept 2.4 GHz only if it beats other fallbacks).
- 6 GHz: attempt only when both report 6 GHz, both are API 36+, R2/PCC support matches, and the usable lists intersect. Otherwise 5 GHz. Unverified on hardware.
- Width: do not try to set it. Log standard, frequency and achieved MB/s. On 36+ hotspot fallback, `SoftApConfiguration.Builder.setChannels` exists, but whether a given channel/band is honoured must be checked.
- After formation read `getFrequency()` and send **that** value to the joiner.

#### Step 5. Join ladder (host group stays up between joiner retries)
Timing basis (adopted from [redmi_join_failure.md](../Instant%20background%20transfer%20architecture/redmi_join_failure.md), one pair, before the reset fix): the Android 12 supplicant gives up in about 1 s on an exact frequency and about 3 s on a band or AUTO; its successful joins were all under about 0.4 s; it recommends about 1.5 s per attempt inside a 3.5 s race. I keep 1.5 s for exact-frequency attempts and the 3.5 s race. I allow 3.5 s (not 1.5 s) for band attempts, because 1.5 s would cut off a roughly 3 s band scan. The caps end a join that shows no progress; once the group is joined, IP setup and the socket handshake continue under the overall deadline. Newer releases may scan longer (unverified), and a failure event ends an attempt at once.

R = time for cleanup plus own-group reset. **R has not been measured**; log it. Group creation was 0.12-0.35 s on the own phones.

Tier A, the race (3.5 s), with data already flowing on any fallback:
1. Cleanup plus own-group reset; `connect()` with name, passphrase, exact frequency, cap 1.5 s. Worst case 0.35 + R + 1.5 = 1.85 + R s, so it fits 3.5 s only if R <= 1.65 s.

Tier B, continue only if there is no usable fallback or the file is large enough to repay it (hard wall-clock deadline 15 s, counted from the start of Tier A):

2. Cleanup plus reset; same credentials, `GROUP_OWNER_BAND_5GHZ`, cap 3.5 s.
3. Swap roles (new host creates its group); reset on the new joiner; exact frequency, cap 1.5 s.
4. Same roles; cleanup plus reset; `GROUP_OWNER_BAND_5GHZ`, cap 3.5 s.

Worst case for steps 1-4: join caps 1.5 + 3.5 + 1.5 + 3.5 = 10 s, plus 4R, plus two group creations (0.7 s) = **10.7 + 4R s**. It fits 15 s only if R <= about 1.07 s. If R is larger, the deadline cuts off the later steps (or the reset is dropped from some attempts after A/B testing). AUTO-band joins and recreating the host group under a new name do not fit this budget: make them arms to try on a later transfer.

5. Fallbacks after the ladder: working LAN; LocalOnlyHotspot plus `WifiNetworkSpecifier` (**needs a user dialog the first time**, so not for the no-touch path, and it failed on one own pair); Wi-Fi Aware if both support it; Bluetooth for small payloads.
- Judge success by a connected group **and** a completed app-level socket handshake, not by `onSuccess()` of `connect()`, which only means the request was accepted.
- Bind sockets to the P2P interface/network so traffic does not leave over the router; verify the peer address is the group subnet.
- Every step must be cancellable and must remove groups the app created, including after crashes.

#### Step 6. Streams
- Default 1 socket for the first transfer. On large transfers over a direct link, experiment with 2 (max 4) range-split streams; keep the setting only if the pair's median improves by at least 10%. No source shows a universal gain.

#### Step 7. Remember and adapt
- Key: peer ID + my build fingerprint + peer build fingerprint + data direction + situation bucket (each STA: none / 2.4 / 5 same channel / 5 different / 6). Do not key on model pair alone; an OTA can change behaviour, so age out entries when a fingerprint changes.
- Arm = link type, host, band/frequency choice, join method (with or without reset), stream count.
- Record: success or failure and failing step, time to first byte, steady MB/s (exclude the first 1-2 s and storage/hash stalls), actual group frequency, bytes, RSSI bucket, thermal state, timestamp.
- Only count transfers of about 20 MB or more for speed. Use exponentially weighted median speed and success ratio. Rank by expected completion time: `(tSetup + size/rate)` weighted by success probability plus the cost of falling back.
- Explore rarely: only on large, user-visible-latency-tolerant transfers (for example 1 in 10, or after two clearly slow results), never right after a failure on an arm that has a working alternative. Quarantine an arm after 2 consecutive failures, with expiry (for example 24 h or a new build).
- Cold start: use the static order from the link-choice section. Optionally seed from an anonymous per-model table only with user consent.
- Slow one-way pairs: measure both directions separately; try the flipped host; compare PHY link speed and MB/s so software bottlenecks are not blamed on the radio.
- Validation matrix before claiming "every phone": at least Samsung, Xiaomi, Oppo/Realme/OnePlus, Vivo/iQOO, Motorola, Pixel and Transsion; Android 10-17; Qualcomm, MediaTek, Exynos and Unisoc; each as host and joiner; router on none / 2.4 / 5 / DFS.

### Gaps
- The algorithm, thresholds (1.5 s, 3.5 s, 15 s, 10%, 20 MB, 1-in-10, 2 failures) and the host order are untested design choices.
- The reset duration R is unmeasured, so it is not known whether the join ladder fits its 3.5 s and 15 s budgets.
- No source reports how well per-pair adaptive selection performs for Wi-Fi link choice on phones.
- Whether the own-group reset works across brands, or ever harms router Wi-Fi, is unknown.
- Reliable background behaviour of `createGroup`/`connect` on each OEM's power manager was not researched here (see [receiver_wakeup.md](../Instant%20background%20transfer%20architecture/receiver_wakeup.md)).
