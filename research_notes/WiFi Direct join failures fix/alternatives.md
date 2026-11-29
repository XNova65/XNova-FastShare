# Reliable fast phone-to-phone transfer on Android when WifiP2pManager credential joins fail (FastShare, Android + Windows)

Tags: [measured] = a number someone measured in a test (informal unless stated); [claim] = vendor, spec, doc or forum assertion. "Inference" = my reasoning, not sourced. Searches were run 2026-11-25. Several pages were read through search summaries or HTML extraction; where a page could not be opened (PhoneArena 403, SafeBreach 403, Briar issue body empty) this is flagged.

## Device facts (GSMArena)

- Redmi 9 Power: Snapdragon 662 (SM6115), Wi-Fi 802.11 a/b/g/n/ac dual-band, Wi-Fi Direct, BT 5.0, launched Android 10 / MIUI 12, released 2020-12-22; no Wi-Fi 6, no Aware mention — [GSMArena Redmi 9 Power](https://m.gsmarena.com/xiaomi_redmi_9_power-10616.php) [claim]
- Galaxy M35 5G: Exynos 1380, Wi-Fi 802.11 a/b/g/n/ac/6 dual-band, Wi-Fi Direct, BT 5.3, released 2024-05-24, Android 14 at launch — [GSMArena M35](https://m.gsmarena.com/samsung_galaxy_m35-13006.php) [claim]
- GSMArena does not list spatial streams (1x1 vs 2x2) or Wi-Fi Aware for either phone. Not found.

## 1. Google Nearby Connections (Play Services)

### Takeaway
Easiest "it just works" path: Google owns the hard part (BLE/BT discovery, then automatic bandwidth upgrade to the fastest shared Wi-Fi medium). Cost: Google Play Services dependency, closed-source Android client, no Windows data-path library for FastShare, and no control over which medium is chosen.

### Cited Findings
- Uses Bluetooth, BLE and Wi-Fi under the hood, abstracting platform differences; payloads are bytes, files or streams — [Nearby Connections overview](https://developers.google.com/nearby/connections/overview) [claim]
- After connecting, devices exchange supported mediums and "attempt to upgrade to the one with the highest bandwidth (eg. BT -> Wi-Fi)"; connection is encrypted and full duplex — [google/nearby README](https://raw.githubusercontent.com/google/nearby/main/connections/README.md) [claim]
- Android medium matrix in the open-source core: Bluetooth Classic, BLE (fast/GATT/extended/L2CAP), Wi-Fi LAN, Wi-Fi Hotspot, Wi-Fi Direct, Wi-Fi Aware, WebRTC, NFC, USB all marked supported for data; Hotspot/Direct/WebRTC are data-only mediums — same README [claim]
- On macOS/iOS builds "the only medium supported is Wi-Fi LAN"; ChromeOS table shows Wi-Fi Direct/Hotspot/Aware not implemented — same README [claim]
- Strategy P2P_POINT_TO_POINT = 1-to-1, "highest possible throughput", ~100 m range, one connection at a time; recommended for large video — [Strategies](https://developers.google.com/nearby/connections/strategies) [claim]
- Requires installing the Google Play Services SDK; runtime permissions (location/Bluetooth, NEARBY_WIFI_DEVICES on 13+); API will not work if the user denies them; Google collects discovery/connection latency, reliability and throughput analytics when using the SDK — [Get started](https://developers.google.com/nearby/connections/android/get-started), [overview](https://developers.google.com/nearby/connections/overview) [claim]
- Google Quick Share/Nearby Share "Wi-Fi only" mode uses the shared router if both phones are on it, else sets up Wi-Fi Direct — [Android Authority](https://www.androidauthority.com/nearby-share-3197368/) [claim]
- Measured (informal): Nearby Share on a shared Wi-Fi network "hovers around 2 to 2.5MBps"; with phones off Wi-Fi (P2P) a 205 MB video moved in about 9 s (~23 MB/s) — [Beebom](https://beebom.com/infuriating-flaw-in-nearby-share) [measured, old article, single test]
- Measured (informal): Samsung Quick Share and Direct Share both ride Wi-Fi Direct; 1.1 GB 8K video in 26 s between Galaxy phones (~42 MB/s) — [PhoneArena](https://www.phonearena.com/news/samsung-galaxy-s20-note-20-ultra-quick-share-large-file-video-transfer_id122661) [measured; page returned 403, figure taken from search summary]
- Third-party Quick Share reimplementations rquickshare/Packet speak the protocol only over Wi-Fi LAN (same network, mDNS); Bluetooth/Wi-Fi Direct not implemented — [rquickshare](https://github.com/Martichou/rquickshare), [Packet](https://github.com/nozwock/packet) [claim, via search summary]

### Inferences
- Because Nearby's Wi-Fi Direct upgrade is itself WifiP2p-based, it can hit the same P2P failures on some Android builds, but Google handles retries and falls back to LAN/Hotspot/WebRTC, so users see fewer hard failures.
- For FastShare, Nearby can only be a phone-to-phone provider; a Windows peer would need rquickshare-style LAN-only interop, which loses the P2P benefit.
- Background rules: not found in the docs retrieved. Assume Android foreground-service rules apply (needs a visible/foreground flow on 12+).

### Gaps
- No controlled Nearby Connections benchmark on 2 budget phones; no documented upgrade order among Direct/Hotspot/Aware/WebRTC; exact background-use rules; Play Store/F-Droid policy for open-source distribution.

## 2. Wi-Fi Aware (NAN)

### Takeaway
Cleanest API (no router, no AP prompts) but hardware-gated; I found no evidence Redmi 9 Power supports it. Treat as opportunistic only.

### Cited Findings
- Android 8.0 (API 26)+; forms NAN clusters; apps check `PackageManager.FEATURE_WIFI_AWARE`, then `WifiAwareManager.isAvailable()`; availability drops when Wi-Fi/Location is off, and some devices cannot run Aware while Wi-Fi Direct, SoftAP or tethering is active — [Wi-Fi Aware guide](https://developer.android.com/develop/connectivity/wifi/wifi-aware) [claim]
- Data path: publisher/subscriber discovery, then `ConnectivityManager.requestNetwork` with `WifiAwareNetworkSpecifier.Builder(discoverySession, peerHandle).setPskPassphrase(..).setPort(..)`, transport `TRANSPORT_WIFI_AWARE`; subscriber requests same without port — same guide [claim]
- Permissions: NEARBY_WIFI_DEVICES on target 33+; ACCESS_FINE_LOCATION (maxSdk 32) otherwise — same guide [claim]
- Android 13 adds instant communication mode (faster discovery/messages) on supporting devices — same guide [claim]
- OEM needs framework flag plus a vendor NAN HAL/firmware; there is no per-chipset list — [AOSP Wi-Fi Aware](https://source.android.com/docs/core/connect/wifi-aware) [claim]
- Speed: official docs say only "higher throughput than Bluetooth". An unverified developer write-up claims 100+ Mbps on Wi-Fi 5 hardware — [bitchat wifi aware](https://hackmd.io/@grjte/bitchat-wifi-aware) [claim, no method]

### Inferences
- Redmi 9 Power launched on Android 10 with a Qualcomm Wi-Fi 5 chip; many Xiaomi/Qualcomm budget builds do not ship `android.hardware.wifi.aware`. Must be checked on the actual phone: `adb shell pm list features | findstr aware`.
- Aware needs both phones supporting it, so on mixed pairs (Redmi + M35) it will often be unavailable. Windows has no NAN path, so it cannot serve PC transfers.

### Gaps
- Snapdragon 662 / Redmi 9 Power Aware support: no source. Real Android Aware iperf numbers: none found.

## 3. LocalOnlyHotspot (host) + WifiNetworkSpecifier (joiner)

### Takeaway
Most deterministic non-P2P option: host phone starts a SoftAP with system-chosen SSID/passphrase, joiner is a normal Wi-Fi client. Costs: one system prompt on the joiner, no home-Wi-Fi internet while joined, concurrency failures on some chips.

### Cited Findings
- `WifiManager.startLocalOnlyHotspot` (API 26) gives a hotspot for co-located devices; with Android 13 target requires NEARBY_WIFI_DEVICES, earlier targets ACCESS_FINE_LOCATION — [Use a local-only hotspot](https://developer.android.com/develop/connectivity/wifi/localonlyhotspot) [claim]
- Failure reasons exposed: ERROR_GENERIC, ERROR_INCOMPATIBLE_MODE, ERROR_NO_CHANNEL, ERROR_TETHERING_DISALLOWED — [LocalOnlyHotspotCallback](https://developer.android.com/reference/android/net/wifi/WifiManager.LocalOnlyHotspotCallback) [claim]
- `startLocalOnlyHotspotWithConfiguration(SoftApConfiguration, ...)` exists for a chosen config (SSID, band, channel); soft-AP config supports band/channel selection — [WifiManager reference](https://developer.android.com/reference/android/net/wifi/WifiManager), [AOSP SoftAP](https://source.android.com/docs/core/connect/wifi-softap) [claim; minimum API level not verified]
- WifiNetworkSpecifier (API 29+): app requests a network via `requestNetwork`; system prompts the user to switch access point; filter needs SSID/SSID-pattern/BSSID/pattern; result via `onAvailable`/`onUnavailable`; no internet over it — [Wi-Fi Network Request API](https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap) [claim]
- Approval is remembered only for a specific (exact) request to the same AP; pattern/non-specific requests always prompt — same page [claim]
- Third-party note: Android 10+ "low latency mode" on a hotspot may reduce throughput and battery — [VPNHotspot](https://github.com/Mygod/VPNHotspot) [claim, via search summary]

### Inferences
- LOHS credentials change each start, so the joiner sees a prompt every session unless the config is fixed via the WithConfiguration API (then the "specific request" approval could persist). Verify on device.
- LOHS is a SoftAP, not P2P, so it avoids P2P negotiation errors. Credentials must travel out of band (BLE, QR, existing LAN channel).
- A Windows PC can join an LOHS as an ordinary Wi-Fi client (SSID + password), which Wi-Fi Direct credential joins do not give FastShare easily.
- Host with STA+AP concurrency unsupported will return ERROR_INCOMPATIBLE_MODE or drop its router link; no source for Redmi 9 Power behaviour.
- Speed is bounded by one radio doing STA to AP; host phone is the AP, so expect Wi-Fi 5 single-link rates (tens of MB/s) if 5 GHz is chosen.

### Gaps
- No measured LOHS throughput or reliability data on budget Qualcomm phones; no source on how often LOHS picks 2.4 GHz.

## 4. Join a legacy-mode DIRECT-xx group as a plain Wi-Fi client

### Takeaway
Reduces risk (joiner skips P2P GO negotiation and WPS/credential pairing) but the group owner still depends on `createGroup()`, and the joiner still gets the WifiNetworkSpecifier prompt. A lower-cost variant of option 3.

### Cited Findings
- Group owner can be created with `createGroup()` for legacy clients; clients without P2P need the passphrase from `requestGroupInfo()` plus `getNetworkName()`; passphrase valid only at the group owner — [Wi-Fi Direct guide](https://developer.android.com/develop/connectivity/wifi/wifi-direct), [WifiP2pGroup](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pGroup) [claim]
- Docs show `WifiP2pManager.connect` with `WpsInfo.PBC`; failure surfaces as `onFailure(reason)` with no detail — Wi-Fi Direct guide [claim]
- Briar mesh research issue: on Android 10+, a client can join a legacy-mode hotspot using a hardcoded SSID/password with no peer discovery; the legacy group owner need not be the connecting device; only the client needs Android 10+ — [Briar public-mesh-research #5](https://code.briarproject.org/briar/public-mesh-research/-/issues/5) [claim, via search summary; page body not retrievable]
- Android has a doc section "Prompt for changing to a Wi-Fi P2P access point" in the same bootstrap family; the user prompt applies — [Wi-Fi Network Request API](https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap) [claim]
- WifiNetworkSuggestion is for auto-connect candidates, not immediate p2p joins; suggestion API gives internet-capable network and uses a notification/approval flow — [WifiNetworkSuggestion](https://developer.android.com/reference/android/net/wifi/WifiNetworkSuggestion) [claim; details of approval flow not retrieved]

### Inferences
- `requestNetwork` with a `DIRECT-xx-` SSID and passphrase works for WPA2 legacy groups per Briar evidence, but no official doc covers it: verify on target phones.
- Prefer WifiNetworkSpecifier over Suggestion: Suggestion can be deferred by the system and is meant for persistent auto-join.
- Android prompts the user on every non-exact request; DIRECT group SSIDs are random per `createGroup()`, so expect a prompt per transfer.

### Gaps
- Official statement that DIRECT- SSIDs are accepted by WifiNetworkSpecifier: not found. Prompt text/timing on MIUI: not found.

## 5. Same router: maximising speed; why Redmi 9 Power sends slowly

### Takeaway
No source explains the 6-12 vs 30+ MB/s asymmetry for this exact phone. The best-supported cause is software (TLS, single-threaded read/encrypt/write, SAF stream reads), with radio uplink limits and power management as secondary. Measure with iperf3 to separate them.

### Cited Findings
- LocalSend issue: Android to PC on Wi-Fi 6 with encryption ON 6 MB/s, encryption OFF 75 MB/s; maintainer says sending "is not running in a separate thread yet" — [localsend #1321](https://github.com/localsend/localsend/issues/1321) [measured, single report, old app 1.31.1; maintainer says architecture changed since]
- LocalSend troubleshooting: "Speed too slow" -> use 5 GHz, disable encryption on both devices; Android-specific known issue in `saf_stream` — [LocalSend README](https://github.com/localsend/localsend) [claim]
- Other forum reports: Android 5 GHz upload ~7.6 Mbps vs ~95 Mbps download on one router, fixed by router firmware; a 1x1 Intel/Android case improved by forcing 802.11ac-only — [OpenWrt thread](https://forum.openwrt.org/t/wrt1200ac-15-05-1-5ghz-wifi-low-speed-with-android-device/43222), [Intel community](https://community.intel.com/t5/forums/forumtopicpage/board-id/wireless/message-id/40449) [measured, anecdotal]
- Router TX power set too high was blamed for sub-100 Mbps uploads on one Xiaomi router — [OpenWrt Netgear R7800 thread](https://forum.openwrt.org/t/netgear-r7800-exploration-ipq8065-qca9984/285/2947) [claim]
- LocalSend uses HTTPS with a self-signed per-device cert (SHA-256 fingerprint) and falls back to HTTP for browser downloads — [LocalSend protocol](https://github.com/localsend/protocol) [claim]
- Redmi 9 Power is Wi-Fi 5 dual-band; M35 is Wi-Fi 6 — GSMArena (above) [claim]

### Inferences (engineering checklist, unsourced)
- Force the 5 GHz path: prefer 5 GHz BSSID/ channel where the router offers it; warn on 2.4 GHz. Lock Wi-Fi performance with `WifiManager.WifiLock` (HIGH_PERF/LOW_LATENCY) during transfer; MIUI battery saver may throttle background.
- Parallel TCP streams: split big files into 2-4 ranges (HTTP Range style) and send concurrently; helps when one stream is CPU- or window-limited, hurts nothing on 1x1 if capped at 4.
- Socket buffers: set SO_SNDBUF/SO_RCVBUF to 256 KB-1 MB, disable Nagle, use 256 KB-1 MB read blocks with a read-ahead thread so file I/O and encryption overlap with socket writes.
- TLS CPU: use one TLS session per stream, TLS 1.3 with AES-GCM (hardware AES on ARMv8 cores if Conscrypt uses it; not verified on Kryo 260), large records (16 KB), avoid per-chunk re-keying; or authenticate with certificate pinning and optionally switch bulk data to an application-layer AEAD on a plain socket. Benchmark TLS on/off like LocalSend #1321.
- Likely causes of receive-fast/send-slow on a 1x1 budget phone: weaker uplink MCS/TX power, power-save-aware aggregation, SAF/ContentResolver reads (slower than local file writes), TLS encrypt + file read on one thread. Receive writes into app storage and decrypts, which phones handle faster.

### Gaps
- No sourced explanation for Redmi 9 Power specifically; no iperf figures for it; Snapdragon 662 Wi-Fi chip/stream count not on GSMArena.

## 6. How other apps reach 25-40 MB/s between phones

### Takeaway
They avoid the router and TLS-heavy single threads: Xiaomi Share and Samsung Quick Share use Wi-Fi Direct (a direct 5 GHz link, 20-40 MB/s on good pairs); Google Quick Share chooses between LAN and Wi-Fi Direct. Vendor figures are lower than the 25-40 range for Xiaomi.

### Cited Findings
- Xiaomi Share: Bluetooth discovery + Wi-Fi Direct transfer; "approximately 20 MB/s" single file, ~10 MB/s for 100 photos — [Xiaomi FAQ](https://www.mi.com/global/support/faq/details/KA-717266/) [claim]
- Xiaomi ShareMe (older app): uses Wi-Fi hotspots and Bluetooth, hotspot turns off after the transfer — [Mi support](https://www.mi.com/global/support/article/KA-11615/) [claim]
- Mi Share "around 10-15 MBps" — [Beebom](https://beebom.com/infuriating-flaw-in-nearby-share) [measured, informal]
- Mi/Oppo/vivo cross-brand alliance advertises ~20 MB/s — [GizArena](https://gizarena.com/xiaomi-oppo-vivo-peer-to-peer-transmission-alliance/) [claim]
- Samsung Quick Share: Wi-Fi Direct; 1.1 GB in 26 s — PhoneArena (above) [measured]
- Google Quick Share: shared Wi-Fi if both phones are on it, else Wi-Fi Direct — Android Authority (above) [claim]
- SHAREit: an anonymous GSMArena comment says a 2.4 GHz hotspot vs OnePlus FileDash 5 GHz — [GSMArena comments](https://m.gsmarena.com/newscomm-38756.php) [claim, unverified]
- LocalSend: HTTPS over the shared LAN; encryption off gave 75 MB/s on Wi-Fi 6 in one test — #1321 above [measured]

### Inferences
- 25-40 MB/s requires a clean 5 GHz link, a Wi-Fi 5/6 chip on both ends, and an app that does not CPU-bottleneck. The fast paths (Direct) give the sender a dedicated 5 GHz channel rather than sharing a congested router.
- Since Wi-Fi Direct is the common route, apps that skip it (LocalSend, rquickshare) are limited to router quality and TLS cost.

### Gaps
- No usable Send Anywhere or SHAREit technical/speed source found. No controlled benchmark for any app on the Redmi 9 Power.

## Ranked recommendation and implementation cost (inferred; FastShare is Android + Windows only)

Costs: S = under 2 days, M = 3-7 days, L = 1-3 weeks of one developer including device testing.

1. **Same-router fast path hardening (section 5).** Always the default when both are on the same Wi-Fi; no prompts; works with Windows. Add 5 GHz warning, WifiLock, 2-4 parallel streams, tuned buffers, TLS benchmark/cheaper cipher path, iperf3 diagnostic. Cost: S-M. Risk: modest gain if radio is the limit.
2. **LocalOnlyHotspot host + WifiNetworkSpecifier joiner, credentials sent over BLE/QR/existing channel (sections 3-4).** Deterministic, avoids P2P negotiation, PC can join too; accept one prompt on the joiner. Cost: M. Risks: ERROR_INCOMPATIBLE_MODE on weak STA+AP chips, 2.4 GHz selection, home-Wi-Fi drop.
3. **Legacy DIRECT group via `createGroup()` + WifiNetworkSpecifier join (section 4).** Reuse of the existing Wi-Fi Direct host code; replaces only the failing `connect()`. Cost: S (once the joiner from option 2 exists). Risk: `createGroup` flakiness remains; prompt per transfer.
4. **Nearby Connections as an optional provider (section 1).** Least code (S-M), best polish and Quick Share-style prompts, but adds Play Services, is closed-source, phone-to-phone only, no control or measured speed. Make it opt-in; keep own protocol as default for open-source/Windows.
5. **Wi-Fi Aware (section 2).** Cost L; needs feature detection, fallback, and tests on devices that support it; Redmi 9 Power support unverified; Windows cannot join. Ship only as hidden/experimental.

Suggested order: do 1 now (needed for both phones anyway), build option 2's joiner with option 3 as the host fallback, then add Nearby as a toggle.

## Verification still needed on the real phones
`adb shell pm list features` (wifi.aware, wifi.direct), `dumpsys wifi` for STA+AP concurrency and 5 GHz AP support, iperf3 both directions over router and over LOHS, and the exact prompt text on MIUI/HyperOS and One UI.
