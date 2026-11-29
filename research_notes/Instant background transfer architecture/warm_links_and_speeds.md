# Warm, router-independent links for Android<->Android and Android<->Windows 11: set-up times and real MB/s (research run 2026-11-25)

Tag legend: [measured] = someone measured it (conditions stated; "informal" = forum/blog); [vendor claim] = spec/vendor/docs assertion; [own] = measured on the owner's hardware (Windows PC MS234, Samsung SM-M356B Android 17, Redmi M2010J19SI Android 12) per the repo notes; [unsourced] = my engineering knowledge, not verified by a source this session. Findings marked [local note] come from earlier research notes in this repo, which cite their own sources. I did not re-verify those.

Search coverage caveat: about 20 tool calls. Primary docs (developer.android.com, Microsoft Learn) were read in full. Papers and benchmark sites mostly came back as search summaries. The NSDI'24 PDF text extraction failed a second time (binary stream only), so its numbers are still second-hand. Hard measured setup-time numbers for Aware, LocalOnlyHotspot and held-group joins do not exist in anything I could reach. Those are the biggest gaps, and the notes say so.

---

## 1. Decision table: which link to use when (synthesis; sources are in sections 2-9)

| Link | Pair | Set-up if cold | Can it be kept warm before Send? | Throughput (TCP, app level) | User prompt? | Verdict |
|---|---|---|---|---|---|---|
| Same-Wi-Fi LAN (5 GHz AP, no isolation) | phone-phone, phone-PC | 0 s (already up). Discovery: mDNS or UDP multicast. Our app's LAN scan took 2.6 s [own] | Already warm | 20 MB/s phone->PC 40 MB, router Wi-Fi [own]; LocalSend 75 MB/s with encryption off on Wi-Fi 6, 6.4 MB/s with encryption on [local note: Lemmy thread/LocalSend issue, informal]; app UI says router about 15 MB/s [own] | none | Default. Race it against everything else. Fastest set-up, speed depends on the router and clients. |
| Wi-Fi Direct, autonomous GO held open (createGroup) + joiner connects with known SSID/passphrase | phone-phone, PC->phone (Windows joins as client) | Group already exists: join is "FAST_CONNECTION" (p2pGroupAdd join, no GO negotiation). No measured time found. Own PC->phone join onto a held group: about 2 s [own] | Yes: GO holds the group. Idle battery cost: no source found. | 55 MB/s TCP CUBIC, 802.11ac, Wi-Fi Direct [local note, NSDI'24, second-hand]; 42 MB/s Galaxy Quick Share 1.1 GB in 26 s [local note, PhoneArena, informal]; 54.7 MB/s raw Wi-Fi Direct [local note, Lemmy, informal]; about 77 MB/s phone->PC [own, from stack-tuning note]. 34 MB PC->phone in 3.9 s on a held link, about 2 s of that link bring-up [own] | none after first pairing, if the passphrase is known | Best "warm turbo" link. Biggest risk: the first join and cold formation. |
| Wi-Fi Direct, GO negotiation (discover, then connect(config)) | phone-phone, phone<->PC | 1-10 s typical by common wisdom [unsourced]. Windows<->phone first link 5-9 s, 26 s, 43 s, with 10 s failed first attempts [own] | Not by itself. Persistent-group reconnect uses an invitation instead of negotiation (standard text, below). | Same as above after the link is up | Android shows a prompt on the non-initiator for PBC/negotiation unless config is pre-agreed [unsourced] | Avoid in the tap-to-Send path. |
| Wi-Fi Aware (NAN) NDP | phone-phone only | Discovery + data path. No measured time found. Android 12+ responder accepts any peer (removes a latency step); Android 13 instant mode speeds up discovery and datapath [vendor claim: Android docs] | Publish/subscribe session can be held; NDP is requested on demand | 100+ Mbps Wi-Fi 5, 250+ Mbps Wi-Fi 6 [vendor claim, bitchat/Ditto blog, no method]; about 20 MB/s clean iPhone-iPhone [informal forum, local note] | Android: none for open/PSK NDP [unsourced]; needs NEARBY_WIFI_DEVICES permission | Opportunistic phone-phone only. Not for Windows (no public API). |
| LocalOnlyHotspot (host) + WifiNetworkSpecifier (joiner) | phone-phone; phone->PC only if PC joins by typing SSID | SoftAP start time: no measured source | Host can hold a reservation | No measured source. Same radio class as Wi-Fi Direct. | Joiner dialog on first connect to that SSID/app pair (Android docs) | Fallback for devices where P2P join fails. |
| Phone hotspot (user-visible, or Samsung/Quick Share "WiFi Hotspot" upgrade) | phone->PC, phone-phone | No measured source | Not in background on stock Android without user action | Informal consumer reports 30-55 MB/s for Quick Share over hotspot or Wi-Fi Direct [local note, weak] | PC must join; Windows remembers SSID after first | Good PC link if phone hotspot is allowed. Costs the phone's internet. |
| USB-C cable tethering (RNDIS/NCM) | phone<->PC | Plug-in then user toggles "USB tethering" in system UI. Windows has native RNDIS driver [informal] | Phone side needs a user toggle each time (no public API to enable it) [unsourced] | Only anecdotes: about 90 Mbps on Windows in one forum post (a slow-link complaint, not a ceiling test). No iperf3 numbers found. | one toggle | Optional turbo, only if the user already cabled. Do not engineer around it. |

Key takeaways, in order:
1. Cold Wi-Fi Direct is not "well under 2 s" on the evidence we have. Our own PC<->phone formation took 5-43 s [own]. Only a held group, already formed, joins fast.
2. The fast join exists in AOSP: `p2pGroupAdd(config, true)` goes straight to the group-negotiation state as a client with no GO negotiation ([local file WifiP2pServiceImpl.java](E:/opensorce_airdrop_quickshare_alternative/research_notes/WiFi%20Direct%20join%20failures%20fix/WifiP2pServiceImpl.java) lines logging `FAST_CONNECTION`, `CONNECTION_FAST`). A client that knows network name + passphrase + GO band can skip discovery and negotiation.
3. A held GO costs the phone STA concurrency on many chips (see section 2). So "keep warm" is cheap on a phone that is idle on Wi-Fi only if the chip supports STA+P2P on the same channel.
4. LAN first, Direct in parallel and only when file size exceeds break-even: waiting W s for a 75 MB/s link beats a 20 MB/s LAN only when W < 0.037 s per MB (40 MB saves at most 1.5 s; 1 GB saves about 37 s) [own math in repo note]. Racing both on one radio also hurt: link formation throttled the router send to 2.4 MB/s [own].

---

## 2. Wi-Fi Direct (WifiP2pManager): held group, fast join, GO negotiation, concurrency, bands

### Takeaway
A pre-created autonomous group (`createGroup`) removes negotiation and lets a known joiner connect with just SSID + passphrase. Cold formation by discovery and negotiation is the slow, flaky part. Real cold times on Redmi/M35/Windows were 5-43 s [own]. I found no published seconds-level benchmark for held-group join, idle battery cost, DFS rules, or 6 GHz P2P hardware support.

### Cited Findings
- `createGroup()` makes the device a group owner (needed when legacy non-Wi-Fi-Direct devices must join). Android notes: if all devices support Wi-Fi Direct, `connect()` "creates the group and selects a group owner automatically". After a group exists, `requestGroupInfo()` returns the group including the passphrase — [Android Wi-Fi Direct guide](https://developer.android.com/develop/connectivity/wifi/wifi-direct) [vendor claim: docs]
- Legacy clients (no P2P stack) need the network name and passphrase from `requestGroupInfo()`; the passphrase is valid only at the group owner [local note: cites the same guide] — [Android Wi-Fi Direct guide](https://developer.android.com/develop/connectivity/wifi/wifi-direct)
- `WifiP2pConfig` exposes `GROUP_OWNER_BAND_AUTO`, `_2GHZ`, `_5GHZ` and `_6GHZ`. The system picks the operating frequency within the requested band. `getGroupOwnerBand()` returns "the band a group owner is required to use". It also lists `P2P_VERSION_1`/`P2P_VERSION_2` and a `WifiP2pPairingBootstrappingConfig` (P2P R2 pairing), and persistent/temporary network IDs (`NETWORK_ID_PERSISTENT`/`NETWORK_ID_TEMPORARY`). The reference does not say which phones can actually run 6 GHz or P2P R2 — [WifiP2pConfig reference](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig) [vendor claim: API surface only]
- AOSP framework source: when a connect has a full config (network name/passphrase/band) the P2P state machine logs `FAST_CONNECTION` and calls `mWifiNative.p2pGroupAdd(config, true)` then moves to the group-negotiation state as GROUP_CLIENT; on failure "Cannot join a group with config." — [local copy of WifiP2pServiceImpl.java in repo notes](E:/opensorce_airdrop_quickshare_alternative/research_notes/WiFi%20Direct%20join%20failures%20fix/WifiP2pServiceImpl.java)
- Standard Wi-Fi Direct formation types, per academic/standards text surfaced by search: standard formation = discovery + 3-message GO negotiation (also agrees channel); persistent formation replaces negotiation with an invitation exchange and reuses stored credentials; autonomous formation = a node declares itself GO and creates the group with no negotiation. Roles are fixed for the group's lifetime. Discovery states cycle every 100-300 ms per one source — [arXiv 1601.00028](https://pdf.arxiv.org/pdf/1601.00028); [arXiv 2307.03126](https://arxiv.org/pdf/2307.03126); search summary, I did not read the PDFs
- AOSP: Wi-Fi Direct interface (group) address must be randomised on each connection — [AOSP Wi-Fi Direct](https://source.android.com/docs/core/connect/wifi-direct)
- Wi-Fi Direct has been described as having "difficulty staying connected to infrastructure Wi-Fi concurrently", versus Wi-Fi Aware scheduling NAN windows around AP connectivity — [Ditto blog](https://www.ditto.com/blog/cross-platform-p2p-wi-fi-how-the-eu-killed-awdl) [vendor opinion, no measurement]
- STA/SoftAP concurrency (AOSP, applies to SoftAP; not stated for P2P): when the radio is on different channels on the same band, "some vendors put the radio in time-sharing mode ... causing a severe performance drop". Mitigation: move the AP to the STA's channel or to another band — [AOSP STA/AP concurrency](https://source.android.com/docs/core/connect/wifi-sta-ap-concurrency)
- Our own data on 5 GHz Wi-Fi Direct (Windows PC + phone): first link after PC start 5-9 s (fresh visibility), 26 s and 43 s on other runs, first attempts failing at about 10 s with HRESULT 0x80070288 / 0x8007001F; phone tore down and rebuilt groups between sends. PC->phone 3 files 34 MB over an already-held link: 3.9 s total including about 2 s bring-up [own]
- Peer-reviewed TCP number: 802.11ac Wi-Fi Direct peak practical line rate "nearly 700 Mbps" (PHY up to 867 Mbps) and TCP CUBIC averages only 442 Mbps (about 55 MB/s). The paper proposes a dedicated transport. [local note: NSDI'24, Wang et al.; second-hand] — [USENIX NSDI'24 PDF](https://www.usenix.org/system/files/nsdi24-wang-chengke.pdf)
- Samsung Quick Share over Wi-Fi Direct: 1.1 GB 8K video in 26 s (about 42 MB/s) between Galaxy phones [measured, informal, press test; local note, PhoneArena page was 403 for that researcher] — [PhoneArena](https://www.phonearena.com/news/samsung-galaxy-s20-note-20-ultra-quick-share-large-file-video-transfer)

### Inferences
- To pre-warm: phone A calls `createGroup(channel, WifiP2pConfig{networkName, passphrase, band=5GHZ}, ...)` once, stores SSID/passphrase/BSSID/frequency, hands them to peers over BLE/LAN at pairing. Peer then calls `connect()` with that full config (the FAST_CONNECTION path), or on Windows joins as a legacy client. This is the design that avoids negotiation. Whether a held GO accepts a second joiner later is "yes" in the standard (a GO is an AP) but I found no source that tests it on Redmi/M35. Our own note says a held link on the phone let the PC attach [own].
- Android's STA+P2P behavior is chip-dependent. If the chip is time-sharing (same-band different channel), a held group will degrade the phone's router link and the P2P link. Prefer to put the GO on the same 5 GHz channel as the STA when the phone is on a 5 GHz router. If the router is on 2.4 GHz, or on a DFS channel the P2P stack will not use [unsourced], expect either a drop of the router link or a slow dual-channel mode. The Redmi 9 Power (1x1, Snapdragon 662) and M35 (1x1) have one 80 MHz radio chain, so a second channel cannot be served simultaneously. This is inference from AOSP's time-sharing note, not a measurement.
- 160 MHz: a 1x1 433 Mbps (80 MHz) phone cannot use it; 160 MHz 1x1 would be 866 Mbps PHY only on Wi-Fi 6/7 hardware that supports it. Both target phones are Wi-Fi 5 class (see section 8) so 80 MHz is the ceiling.
- Persistent groups (invitation reconnect) should shorten second and later joins, but Android's persistent-group APIs are hidden/partial and behaviour on Android 12-17 is not documented in anything retrieved. Treat the autonomous-GO-with-known-passphrase route as the practical one.

### Gaps
- No measured seconds for: held-GO join (known config), invitation reconnect, GO negotiation on Android phones. The "1-10 s" for negotiation is common wisdom, not sourced.
- Idle battery cost of a held P2P group (GO beacons at 100 ms intervals, plus no-doze interaction): no source found.
- Android 12-17 behavioral differences (e.g. Android 14/15 tightening of background Wi-Fi Direct, NEARBY_WIFI_DEVICES permission since 13): only the permission change is documented in the retrieved docs; no per-version timing.
- STA+P2P concurrency support per chipset (Snapdragon 662 for Redmi 9 Power, Exynos 1380 for M35): no source. Check `WifiManager.isStaApConcurrencySupported()` / `isP2pSupported` and measure with `adb shell dumpsys wifi`.
- DFS limits and 6 GHz P2P: API constants exist (above), but no source on whether any shipping phone/Windows adapter allows GO on 6 GHz, nor DFS channel rules for P2P GO.

---

## 3. Wi-Fi Aware / NAN (WifiAwareManager)

### Takeaway
Aware is a clean router-free, no-prompt phone<->phone data path with publish/subscribe discovery, but it is hardware- and firmware-gated, not available to Windows 11, and I found no measured setup time or iperf number. Treat as opportunistic.

### Cited Findings
- Android 8.0 (API 26)+. Apps check `FEATURE_WIFI_AWARE`, then `isAvailable()`. Availability changes at any time (Wi-Fi/Location off) and "some devices might not support Wi-Fi Aware if Wi-Fi Direct, SoftAP, or tethering is in use" — [Android Wi-Fi Aware guide](https://developer.android.com/develop/connectivity/wifi/wifi-aware) [vendor claim: docs]
- Android 12+: "The setup of Wi-Fi Aware data paths has been simplified. Lower versions used L2 messaging to provide the MAC address of the initiator, which introduced latency." The responder can accept any peer, "speeds up datapath bringup and enables multiple point-to-point links with only one network request" — same guide
- Android 13+: instant communication mode "speeds up message exchange, service discovery, and any data-path set up"; check `Characteristics.isInstantCommunicationModeSupported()`. No timing numbers given — same guide
- Messages are lightweight, up to about 255 bytes ("for high speed, bi-directional communication, your app should create a connection") — same guide
- Throughput: official docs only say "higher throughput than Bluetooth". A developer write-up claims 100+ Mbps on Wi-Fi 5 hardware and 250+ Mbps on Wi-Fi 6, method not stated — [bitchat Wi-Fi Aware (HackMD)](https://hackmd.io/@grjte/bitchat-wifi-aware) [vendor claim / informal]
- Concurrent NDPs: early devices (Pixel 4a) only 2, Pixel 7+ up to 8 — [grjte HackMD](https://hackmd.io/@grjte/cross-platform-wifi-aware) [informal developer blog; local note]
- Support: "Many Android phones now support Wi-Fi Aware, including the Google Pixel line from Pixel 2 onwards and Samsung phones from the past several years"; the Wi-Fi Alliance product list shows only a subset; no Android phone, including Galaxy S25 and Pixel 10, confirmed for Aware 4.0 pairing as of late 2025 — [grjte HackMD](https://hackmd.io/@grjte/cross-platform-wifi-aware); [Apple Developer Forums 790195](https://developer.apple.com/forums/thread/790195?page=2) [local note]
- OEM must ship the framework flag plus a vendor NAN HAL/firmware; there is no per-chipset list — [AOSP Wi-Fi Aware](https://source.android.com/docs/core/connect/wifi-aware) [local note, vendor claim]
- Windows: in Microsoft primary sources checked earlier, no public Wi-Fi Aware/NAN API or NAN in the WiFiCx driver model; absence-based "no" — [local note: wifi_aware_nan.md](E:/opensorce_airdrop_quickshare_alternative/research_notes/Router%20free%20Android%20PC%20transfer/wifi_aware_nan.md)
- Apple's iOS 26 Wi-Fi Aware exposes `throughputCeiling` and `throughputCapacity` in a performance report, i.e. rates are hardware- and link-dependent and published only via API, not as a fixed number — [Apple WAPerformanceReport](https://developer.apple.com/documentation/wifiaware/waperformancereport.md)
- Informal iPhone-to-iPhone Aware report: about 20 MB/s clean, about 8 MB/s under interference [informal forum, local note]; [Apple Developer Forums 838963](https://developer.apple.com/forums/thread/838963) compares real-time vs bulk modes (details not read)

### Inferences
- Aware has no intrinsic PHY advantage over Wi-Fi Direct. Same radio, same band and width. Its advantages: low-power continuous discovery, no GO negotiation, no user prompt, many NDPs, and better coexistence with the router link. Throughput probably equals P2P on the same chip, which on 1x1 Wi-Fi 5 is bounded as in section 8.
- Instant mode (Android 13+) plus a BLE nudge is the only documented way to get Aware discovery fast; but both ends must report `isInstantCommunicationModeSupported()`.
- Phone-pair coverage: Redmi 9 Power and M35 unconfirmed (see section 9). A mixed pair needs both to have FEATURE_WIFI_AWARE.

### Gaps
- No measured publish/subscribe discovery time, NDP set-up time or iperf throughput on Android (searched twice, including AOSP architecture PDF which is "confidential" and has no numbers).
- No per-model support list for Redmi/Xiaomi/Samsung A/M series.
- Cross-vendor interoperability experience (Pixel<->Samsung NDPs): none found.

---

## 4. LocalOnlyHotspot, Quick Share hotspot upgrade, WifiNetworkSpecifier/Suggestion

### Takeaway
LocalOnlyHotspot (LOHS) gives a no-internet SoftAP with a system-chosen SSID/passphrase, and WifiNetworkSpecifier joins it with a system approval dialog the first time. Android caches approval only for specific (exact SSID/BSSID) requests, so a held, stable SSID can later join silently. Start time and the Android 10+ "No devices found" scan quirk have no source here.

### Cited Findings
- LOHS: apps can request it, the network "won't have Internet access", each app one request at a time, multiple apps share the underlying hotspot, `onStarted(LocalOnlyHotspotReservation)` signals ready. Permissions: NEARBY_WIFI_DEVICES (target 33+), else ACCESS_FINE_LOCATION — [Android LocalOnlyHotspot guide](https://developer.android.com/develop/connectivity/wifi/localonlyhotspot)
- WifiNetworkSpecifier (Android 10+): starting the request "launches a dialog ... from which that device's user can accept the connection". Success calls `onAvailable`, deny/failure calls `onUnavailable`. The connection gives no internet. Use the Suggestion API for internet-providing networks — [Android Wi-Fi Network Request API](https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap)
- Approval caching: "Once the user approves a network ... the device stores the approval for the particular access point" for that app+network. A later specific request skips the dialog. Non-specific requests (SSID/BSSID pattern) always need approval. If the user forgets the network, approval is dropped — same page
- The doc's P2P-bootstrap section also mentions a "Prompt for changing to a Wi-Fi P2P access point" in the same family [local note] — same page
- Briar issue: on Android 10+ a client can join a legacy-mode hotspot using a hardcoded SSID/password without discovery; only the client needs Android 10+ [local note, via search summary, body not retrievable] — [Briar public-mesh-research #5](https://code.briarproject.org/briar/public-mesh-research/-/issues/5)
- Nearby Connections' open-source bandwidth-upgrade manager (BWU): the initiator picks a medium (Wi-Fi LAN, hotspot, Wi-Fi Direct), sets up local hardware (e.g. starts the hotspot), then announces over the existing BLE/BT channel — [DeepWiki: kidfromjupiter/nearby BWU manager](https://deepwiki.com/kidfromjupiter/nearby/3.4-bandwidth-upgrade-(bwu)-manager) [secondary, no timings]
- Windows: Mobile Hotspot (Windows 10 1607+) and the legacy Wi-Fi Direct group-owner feature "can't be used at the same time" and "Mobile Hotspot takes precedence over all Wi-Fi Direct scenarios" — [Microsoft Learn: Wi-Fi Direct](https://learn.microsoft.com/en-us/windows-hardware/drivers/partnerapps/wi-fi-direct)

### Inferences
- A pre-shared, held LOHS SSID is not controllable: LOHS generates its own SSID/passphrase each start (Android docs describe it as a system-config hotspot) so the joiner cannot hold a specific-request approval across restarts. A held autonomous P2P group with a fixed name could be re-joined via WifiNetworkSpecifier with a specific SSID/passphrase and would then hit the cached-approval path. This is design inference; I did not find a source that tests it.
- The "No devices found" scan problem on Android 10+ (joiner cannot see the hotspot in scans) was not found in any retrieved source. Note this in the report as unconfirmed; mitigation by using exact SSID + BSSID in the specifier (no scan dependence) is inference.

### Gaps
- Measured SoftAP/LOHS start time (seconds), time to approval dialog, and join time: none found.
- Samsung/Quick Share "WiFi Hotspot" upgrade timing and throughput beyond consumer anecdotes: none.
- WifiNetworkSuggestion auto-join for peer links: the Suggestion API is for internet-providing networks per the docs; no source on using it for peer hotspots.

---

## 5. Same-Wi-Fi LAN as the zero-set-up path

### Takeaway
LAN is the fastest to start (already connected) and, on a good 5 GHz Wi-Fi 6 router, can match Wi-Fi Direct. On our own router it ran at about 20 MB/s phone->PC. Client isolation or a weak router kills it, and detection must be a short parallel probe.

### Cited Findings
- Own measurement: Phone -> PC, 40 MB over router 5 GHz Wi-Fi: network 1975 ms, total 2072 ms (about 20 MB/s). Launch to done about 6 s, 2.6 s of which was the LAN scan [own]
- LocalSend measured 75 MB/s on Wi-Fi 6 with encryption disabled; 6.4 MB/s phone-to-phone with HTTPS vs 54.7 MB/s for raw Wi-Fi Direct (same user) [measured, informal; local note] — [LocalSend README](https://github.com/localsend/localsend); [Lemmy thread](https://scribe.disroot.org/post/633392)
- LocalSend's own README recommends disabling encryption when speed is too slow [vendor claim] — [LocalSend README](https://github.com/localsend/localsend)
- Our repo note: if both phones sit on a Wi-Fi 6 router at 40+ MB/s the LAN matches Direct and keeps internet [local note, judgment]

### Inferences
- Detect in under a second: (a) check `ConnectivityManager` active network is Wi-Fi with a private subnet, (b) send a UDP probe/mDNS query to the paired peer's last-known IP and use a short TCP connect + 1 MB read for a rate estimate, in parallel with warm-link logic. Our 2.6 s LAN scan is too slow as a gate. Cache the peer's last IP and probe it first.
- AP/client isolation and mesh nodes: no source retrieved; the symptom is TCP connect timeouts to a peer that mDNS saw. Treat "unreachable within about 500 ms" as isolation and fall to the warm link.

### Gaps
- No quantified comparison of 5 GHz AP vs mesh backhaul for phone<->PC. No source on isolation prevalence.

---

## 6. Windows 11 side: WiFiDirect API, Mobile Hotspot, joining phone groups, adapter speeds

### Takeaway
Windows can be a Wi-Fi Direct device (WiFiDirectDevice/FromIdAsync, which our app uses with the phone as GO) or publish a legacy-mode AP (WiFiDirectAdvertisementPublisher), but Mobile Hotspot and legacy GO cannot coexist. No published connect times. 2x2 laptop adapters can do well over 500 Mbps on 5 GHz but the phone's 1x1 side caps the link.

### Cited Findings
- Windows Wi-Fi Direct legacy mode: `WiFiDirectLegacySettings` lets you specify the SSID and password. Mobile Hotspot (Windows 10 1607+) and the legacy GO feature "can't be used at the same time"; Mobile Hotspot takes precedence over all Wi-Fi Direct scenarios — [Microsoft Learn: Wi-Fi Direct](https://learn.microsoft.com/en-us/windows-hardware/drivers/partnerapps/wi-fi-direct)
- `WiFiDirectAdvertisementPublisher` publishes Wi-Fi Direct advertisements (class reference; set legacy mode / GO via `Advertisement.LegacySettings`, `IsAutonomousGroupOwnerEnabled` per API surface) — [Microsoft Learn](https://learn.microsoft.com/en-us/uwp/api/windows.devices.wifidirect.wifidirectadvertisementpublisher)
- `NetworkOperatorTetheringManager.StartTetheringAsync` starts the mobile hotspot with a per-session configuration without pre-configuring via `ConfigureAccessPointAsync` — [Microsoft Learn](https://learn.microsoft.com/en-us/uwp/api/windows.networking.networkoperators.networkoperatortetheringmanager.starttetheringasync)
- Our app on Windows uses `WiFiDirectDevice.FromIdAsync` with GroupOwnerIntent=0 (phone is GO) [own]. Observed discovery 5-43 s and connect failures, see section 2 [own]
- Intel: 2x2 Wi-Fi 6 on 80 MHz theoretical 1201 Mbps — [Intel EDC Wi-Fi performance index](https://edc.intel.com/content/www/cn/zh/products/performance/benchmarks/wi-fi/) [vendor claim]
- Informal Intel community report, BE200 on 5 GHz: tx about 1066 Mbps and rx about 1129 Mbps (channel width and test tool not stated) — [Intel Community BE200 thread](https://community.intel.com/t5/Wireless/Intel-BE200-Link-speed-only-1-4Gbps/m-p/1625319) [measured, informal]
- Informal: an AX200 in a 1x1 laptop reaches 433 Mbps PHY at 80 MHz — [Intel Community AX200 thread](https://community.intel.com/t5/Wireless/AX200-slow-upload-speed/m-p/1255673) [informal; claim in search summary, not confirmed against thread]
- Informal Framework laptop iperf to gigabit server via AX AP in same room: about 575 Mbit/s (chip not named) — [Framework community](https://community.frame.work/t/low-wifi-throughput/17718) [measured, informal]
- Intel marketing: AX210 "exceeding 2 Gbps" TCP, likely 160 MHz on 6 GHz, no conditions — [FCC filing](https://fcc.report/FCC-ID/RWO-RZ090368/5336146.pdf) [vendor claim]

### Inferences
- Phone<->PC is limited by the slower end: a 1x1 phone at 80 MHz tops out near the 1x1 numbers below, no matter that the PC adapter is 2x2.
- Mobile Hotspot precedence means: if the user has Windows Mobile Hotspot on, a legacy GO from our app will fail; detect and pick the other mode.
- Windows joining a phone's held P2P group as a plain Wi-Fi client (SSID + passphrase, no Direct pairing) avoids the long WiFiDirectDevice discovery and is the lower-risk route. Not tested.

### Gaps
- No measured Windows connect time for WiFiDirectDevice or StartTetheringAsync beyond our own runs. No Notebookcheck-style TCP numbers for AX200/AX201/AX211/BE200/Realtek/MediaTek; benchmark sites did not return iperf data.
- No source for Windows Wi-Fi Direct support differences across Realtek/MediaTek adapters (driver-dependent).

---

## 7. Real MB/s: 1x1 vs 2x2, Wi-Fi 6/7, protocol overhead

### Takeaway
TCP over Wi-Fi is typically about 60-70% of PHY rate; a 1x1 80 MHz phone (433 Mbps PHY) should land around 25-40 MB/s on router Wi-Fi, and Wi-Fi Direct measured 42-77 MB/s on better hardware. Our own phone<->PC Wi-Fi Direct hit about 77 MB/s, router only 20 MB/s.

### Cited Findings
- Cisco guidance: expected throughput about 0.7x data rate (stated for 802.11ax context) — [Cisco 802.11ac throughput testing](https://www.cisco.com/c/en/us/support/docs/wireless-mobility/wireless-lan-wlan/212892-802-11ac-wireless-throughput-testing-and.html) [vendor guidance]
- Signals Research Group whitepaper: 1x1 on 80 MHz about 375 Mbps vs about 700 Mbps for 2x2, in ideal conditions (unclear if PHY or throughput) — [Qualcomm-hosted SRG whitepaper](https://qualcomm.com/media/documents/files/mu-mimo-and-the-user-experience-srg-whitepaper.pdf) [vendor-hosted]
- Cisco community poster: about 48 MB/s (380 Mbit/s) on Intel 8265-AC (2x2) at 80 MHz — [Cisco Community](https://community.cisco.com/t5/wireless/realtime-throughput-802-11ac/m-p/3060474) [measured, informal]
- NSDI'24: 802.11ac Wi-Fi Direct practical line rate nearly 700 Mbps, TCP CUBIC 442 Mbps average (about 55 MB/s), startup and loss reaction waste bandwidth [local note, second-hand] — [USENIX NSDI'24 PDF](https://www.usenix.org/system/files/nsdi24-wang-chengke.pdf)
- Our app stack: app-level TCP over Wi-Fi Direct about 77 MB/s on phone->PC; encryption halved it (77 to 37 MB/s) in one config; Conscrypt and write-size factors are in the earlier note [own; local note app_throughput_and_usb.md]
- Router send 40 MB: 20 MB/s [own]; with simultaneous Direct link formation: 2.4 MB/s [own]

### Inferences
- Planning numbers (engineering estimates, not measured here): 1x1 Wi-Fi 5 phone, router: 20-35 MB/s; 1x1 Wi-Fi 5 phone, Wi-Fi Direct 5 GHz 80 MHz: 40-60 MB/s (our 77 MB/s phone->PC was above the 55 MB/s NSDI average, so the Redmi/M35 pair is a good case); 2x2 Wi-Fi 6 phones: 60-100+ MB/s on 80 MHz, higher with 160 MHz. Treat the last as vendor-grade until measured.
- Phone-to-phone is not measured in this repo (the second phone could not be driven) so section 1's phone<->phone numbers are inherited from other studies.

### Gaps
- No Wi-Fi 7 (BE200 + Wi-Fi 7 phone) phone<->PC measured number. No independent measurement of Redmi 9 Power or M35 Wi-Fi throughput found.

---

## 8. USB-C tethering (short)

### Takeaway
Optional. Windows has an in-box RNDIS driver, but the phone-side toggle is manual and measured numbers are anecdotal. Use only as a hint if the user has already cabled.

### Cited Findings
- One forum user: Google Pixel phones use CDC NCM, most other Android phones RNDIS; the same user's claim that NCM is "significantly more efficient" is speculation and their tests were mixed (Nothing 2a and Nokia N50 reached over 45 Mbps through a router) — [GL.iNet forum](https://forum.gl-inet.com/t/slow-usb-tethering-on-gl-sft1200-with-android-11-phone/66477) [informal]
- Manjaro forum: about 2 Mbps USB tethering on Linux vs about 90 Mbps on Windows with the same phone (cause unknown; this is a complaint, not a ceiling) — [Manjaro forum](https://forum.manjaro.org/t/usb-tethering-super-slow/121128) [informal]
- NVIDIA dev board: NCM about 20 Mbps one way, about 200 Mbps the other — [NVIDIA forums](https://forums.developer.nvidia.com/t/bandwidth-of-ethernet-over-usb-with-ncm-protocol-is-only-20mbps/264940) [informal; not a phone-PC test]
- Windows ships native RNDIS drivers (since XP per a forum post); some phones need custom INF files — [Sailfish forum](https://forum.sailfishos.org/t/jolla-phone-2026-windows-11-has-anyone-successfully-used-usb-developer-mode-rndis/30616) [informal]

### Inferences
- Over USB 2.0 the cap is about 30-40 MB/s of payload; USB 3 would allow far more but the tethering stack (RNDIS/NCM in the kernel gadget) is the limiter on many phones [unsourced]. No source found; measure with iperf3 if this becomes a real feature.
- A cable does not need a router, Wi-Fi radio or Android permissions beyond the user's toggle, and it also charges the phone. That is its real value.

### Gaps
- No iperf3 phone<->PC USB tethering MB/s found in any reliable source. No source for ADB-free enabling of USB tethering from an app (no public API found).

---

## 9. Phone capability table (what is and is not known)

### Takeaway
Both target phones are 1x1 Wi-Fi 5 class. Wi-Fi Direct is listed for the Redmi 9 Power; Wi-Fi Aware, STA+P2P concurrency and P2P 6 GHz are unconfirmed for both.

### Cited Findings
- Redmi 9 Power: Snapdragon 662 (SM6115), 802.11 a/b/g/n/ac dual band, Wi-Fi Direct, BT 5.0, launched Android 10 / MIUI 12; no Wi-Fi 6, no Aware mention — [GSMArena Redmi 9 Power](https://m.gsmarena.com/xiaomi_redmi_9_power-10616.php) [local note, vendor spec]
- Samsung Galaxy M35 (SM-M356B): Exynos 1380 (4x A78 + 4x A55). Wi-Fi Aware status unconfirmed; no authoritative per-model list — [GSMArena Exynos 1380](https://m.gsmarena.com/samsung_details_exynos_1380_chipset-news-57669.php) [local note]; [grjte HackMD](https://hackmd.io/@grjte/cross-platform-wifi-aware) says Samsung phones "from the past several years" support Aware, a general statement
- Check on device: `adb shell pm list features | grep -i aware`, then log `WifiAwareManager.getCharacteristics()` (data paths, instant mode support, pairing) [local note]; [Ditto: does my Android phone support Wi-Fi Aware](https://www.ditto.com/blog/does-my-android-phone-support-wi-fi-aware)
- Host STA+AP concurrency unsupported means ERROR_INCOMPATIBLE_MODE or the router link drops; no source for Redmi 9 Power behavior [local note]
- "Newer phones as contrast": Pixel line from Pixel 2 onward supports Aware (HackMD above); Pixel 7+ up to 8 concurrent NDPs; Galaxy S25 and Pixel 10 not confirmed for Aware 4.0 pairing as of late 2025 [informal; local note]

### Inferences
- Plan for P2P (Wi-Fi Direct) as the baseline on both; add Aware only after a runtime capability probe; assume no 160 MHz and no 6 GHz on these two.

### Gaps
- Per-device Wi-Fi Aware, STA+P2P, instant-mode, MIUI/One UI quirks for Wi-Fi Direct: not found. Run the capability probe and record results in the repo.

---

## 10. What to keep warm (design guidance synthesized from the above; judgment, not sourced)

1. Always warm: the LAN path (last known peer IP/port, cached TLS session). Costs nothing.
2. Warm on the phone that is likely to send: a held autonomous Wi-Fi Direct GO with a fixed SSID/passphrase/5 GHz band, only while the app is foreground or the user opted in, and only on devices where STA+P2P on one channel is verified. Battery cost is unmeasured; the cheapest control is to hold it only while the app is visible, as the existing app does.
3. Aware sessions (publish/subscribe) can idle at low power by design, but only on verified phones, and Windows never joins them.
4. Cold only as a fallback: GO negotiation, LOHS + specifier (dialog), hotspot. Never block Send on them.
5. Gate the warm link behind size. Break-even waiting time is about 37 ms per MB for 20 vs 75 MB/s; forming a link while sending on the same radio cuts the router send to about 2.4 MB/s, so do not form the link and send simultaneously for small files [own].
