# Android-to-Android direct link options (no router, no internet): throughput, setup, permissions, failure modes

Research status (2026-11-24): about 17 tool calls. Official Android docs were read. Independent Android-to-Android benchmarks are scarce, and I found no controlled head-to-head comparison of Wi-Fi Direct, Wi-Fi Aware, LocalOnlyHotspot and hotspot. Most MB/s numbers below are anecdotes or vendor claims and are labelled as such. Several requested items (Samsung Quick Share internals, Nearby Connections bandwidth-upgrade timing, Android 10-17 prompt details) could not be sourced and are listed under Gaps rather than invented.

## 1. Measured throughput (MB/s) and setup time per option; what a modern phone can reach

### Takeaway
Only weak evidence exists. A peer-reviewed paper puts Wi-Fi Direct TCP at about 442 Mbps (about 55 MB/s) on 802.11ac, against a practical line rate of about 700 Mbps. Consumer anecdotes for Quick Share over Wi-Fi Direct or hotspot run about 30-55 MB/s, and LAN-only LocalSend runs about 8-22 MB/s. No sourced setup-time figures exist for any medium.

### Cited Findings
- Wi-Fi Direct: the NSDI '24 paper says 802.11ac gives a theoretical PHY rate of up to 867 Mbps and a practical line rate of nearly 700 Mbps. TCP CUBIC averages only 442 Mbps (about 55 MB/s) on Wi-Fi Direct links. (Peer-reviewed, independent measurement.) — [USENIX NSDI'24 Wang et al. (PDF)](https://www.usenix.org/system/files/nsdi24-wang-chengke.pdf). I did not read the PDF body myself. The figures come from a search-result summary, and the PDF text extraction failed.
- A Sorbonne study found topology matters for Wi-Fi Direct: point-to-point reached high throughput and the star topology performed poorly. This is second-hand from a search summary, with no numbers obtained. — [Sorbonne HAL paper](https://hal.sorbonne-universite.fr/hal-04225102/document)
- Wi-Fi Aware: Google's docs give no Mbps figures and say only that Aware supports "higher throughput rates across longer distances than Bluetooth". — [Android Wi-Fi Aware guide](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- Wi-Fi Aware, vendor/blog claim, not a measurement: the Ditto blog says "100+ Mbps real-world on Wi-Fi 5 hardware, 250+ Mbps possible on Wi-Fi 6" (about 12 MB/s and about 31 MB/s). The post is a vendor blog advocating Aware and cites no test method. — [Ditto blog](https://www.ditto.com/blog/cross-platform-p2p-wi-fi-how-the-eu-killed-awdl)
- The same Ditto blog gives BLE 5 as about 1.36 Mbps maximum application throughput, typically 0.2-0.5 MB/s. It cites Nordic Semiconductor for this. — [Ditto blog](https://www.ditto.com/blog/cross-platform-p2p-wi-fi-how-the-eu-killed-awdl)
- AOSP says the Android 17 Wi-Fi Aware architecture was reworked. Control moves from firmware to the framework and wpa_supplicant, including data-path schedule negotiation. The stated motivations include "suboptimal data throughput". No Android 17 throughput numbers are published. — [AOSP Wi-Fi Aware](https://source.android.com/docs/core/connect/wifi-aware), [Wi-Fi Aware Architecture PDF, Android 17+](https://source.android.com/static/docs/core/connect/wifi-aware-architecture.pdf). The "suboptimal throughput" wording comes from a search-result summary of the PDF, which I did not open.
- Quick Share anecdotes (not controlled tests). One user reported Wi-Fi Direct at 54.71 MB/s versus Quick Share at about 33 MB/s for a 1.21 GB file between a Galaxy S6 and a Note 9. A Samsung-side claim says Wi-Fi Direct moved a 1.1 GB 8K video in 26 s (about 42 MB/s). One user got 30-40 MB/s after phones created their own hotspot. Another user reported about 600 kbps when Quick Share used a poor home network instead of Wi-Fi Direct. — [search aggregation: Samsung community, PhoneArena, forum posts](https://www.phonearena.com/news/samsung-galaxy-s20-note-20-ultra-quick-share-large-file-video-transfer_id122661), [Samsung community thread](https://r2.community.samsung.com/t5/Others/Make-QuickShare-use-Wi-Fi-Direct-instead-of-Wifi-Network/td-p/17845669). These pages returned 403 on fetch, so the figures are from search snippets only.
- LocalSend over shared Wi-Fi: one user measured 847 MB in 38 s (about 22 MB/s). A review says typical reports are 8-20 MB/s. A claim of up to 40 MB/s is less reliable. The review also says Android receivers have a known slowdown. — [LocalSend search results incl. DEV Community / botmonster](https://dev.to/jtorchia/localsend-i-installed-it-across-my-entire-stack-and-it-replaced-airdrop-but-theres-a-tradeoff-1dcf)
- LocalOnlyHotspot, regular hotspot, Wi-Fi Aware: I found no throughput measurement for LocalOnlyHotspot. No independent Aware or hotspot measurements were found either.

### Inferences
- Unsourced arithmetic (standard 802.11 PHY rates): Wi-Fi 5 2x2 at 80 MHz is 867 Mbps PHY (about 108 MB/s). Wi-Fi 6 2x2 at 80 MHz is 1201 Mbps and at 160 MHz is 2402 Mbps. Applying the paper's roughly 63% TCP efficiency (442/700) gives about 55 MB/s for Wi-Fi 5 and a plausible 75-150 MB/s for Wi-Fi 6 if 160 MHz is actually used. Whether phone-to-phone P2P links use 160 MHz is unverified.
- Many phones are 1x1 or 2x2 and P2P often negotiates 80 MHz or less. A realistic ceiling to plan for is 30-55 MB/s. Anything above that needs measurement on the test devices.
- Inline note on flash write speed: phone storage and encryption/hash overhead can cap the rate below the radio, so the app's own TLS and hashing cost is worth profiling.
- BLE or classic Bluetooth is only good for discovery, bootstrap credentials and tiny payloads. At 0.2-0.5 MB/s, a 1 MB file takes about 2-5 s and a 100 MB file about 3-8 minutes.

### Gaps
- No sourced setup-time (seconds) figures for Wi-Fi Direct, Aware, LocalOnlyHotspot or hotspot. These must be measured on the SM-M356B and Redmi M2010J19SI.
- No independent LocalOnlyHotspot or regular-hotspot throughput data. No independent Wi-Fi Aware phone-to-phone benchmark.
- Whether LocalOnlyHotspot can use 5 GHz: AOSP's local-only 5 GHz config appears to be an automotive-only flag, and a community gist describes a hidden `startLocalOnlyHotspot(SoftApConfig)` API that works on Android 13+ with privileged permissions. A LineageOS issue reports a hotspot stuck at 2.4 GHz. These are weak sources: [AOSP commit](https://gitlab.e.foundation/e/os/android_frameworks_base/-/commit/df154b575d717aa51875a3128e139260304e97e5), [gist](https://gist.github.com/mikedawson/f6f5c69d23ce7228dcaf2e03f933777b), [LineageOS issue 9240](https://gitlab.com/LineageOS/issues/android/-/issues/9240). If it falls back to 2.4 GHz, throughput would be roughly 5-12 MB/s (inference only).

## 2. How Quick Share (Nearby Connections) picks and upgrades mediums; Samsung differences; other apps

### Takeaway
Nearby Connections starts on a low-bandwidth medium (BLE or Bluetooth), then the initiator picks the highest-bandwidth common medium (Wi-Fi LAN, Hotspot, Direct, Aware), sets it up and signals it with an UPGRADE_PATH_AVAILABLE frame. I found no sourced upgrade-time figure and nothing authoritative on Samsung's internals.

### Cited Findings
- Per the BWU docs, devices connect over a low-bandwidth link, exchange supported mediums, and try to upgrade to the highest-bandwidth one. The Initiator chooses a medium, sets up local hardware (for example starts a Wi-Fi Hotspot) and sends an UPGRADE_PATH_AVAILABLE frame over the prior channel. Multiple upgrade paths can be tried at once when `support_multiple_bwu_mediums` is enabled. — search summary of [DeepWiki BWU manager](https://deepwiki.com/kidfromjupiter/nearby/3.4-bandwidth-upgrade-(bwu)-manager); the page itself returned HTTP 429 when fetched, so this is unverified at source level. Code lives in the open-source [google/nearby](https://github.com/google/nearby) repo (Chromium mirror listing: [chromium.googlesource.com](https://chromium.googlesource.com/external/github.com/google/nearby-connections/+/6694e2bf19b250bf0a1b115f8d81626f39c17cdb/connections)).
- Per a Chromium-mirror platform table, Android supports Wi-Fi LAN, Hotspot, Direct and Aware, plus Bluetooth, BLE, WebRTC, NFC and USB. Windows lists Hotspot and LAN only. iOS/macOS lists only Wi-Fi LAN. — [Chromium mirror of google/nearby-connections](https://chromium.googlesource.com/external/github.com/google/nearby-connections/+/6694e2bf19b250bf0a1b115f8d81626f39c17cdb/connections). This mirror may be out of date.
- Quick Share on Android can have the sender create a temporary hotspot that receivers join, and it falls back to Bluetooth when Wi-Fi is unavailable. — search summary of consumer reports; see the PhoneArena link above.
- Samsung Quick Share: one Samsung user reported it defaulting to the home Wi-Fi network instead of Wi-Fi Direct, and a Samsung support note states limits such as up to 1 GB at once and a maximum of 2 GB per day for some share modes (applies to link/cloud-style sharing, not necessarily direct). — [Samsung community](https://r2.community.samsung.com/t5/Others/Make-QuickShare-use-Wifi-Direct-instead-of-Wifi-Network/td-p/17845669) (snippet only). I found no authoritative description of what Samsung's own Quick Share does differently.
- LocalSend: UDP multicast announce to 224.0.0.167 port 53317 with HTTP fallback; transfers over HTTPS with per-device self-signed certificates; works over Wi-Fi, Ethernet or a phone hotspot as long as there is no client isolation. A hotspot is the documented workaround that always works. Multicast does not cross some VPNs. — [LocalSend protocol](https://github.com/localsend/protocol), [LocalSend repo](https://github.com/localsend/localsend)
- Xender and SHAREit: SHAREit is said to use Wi-Fi Direct (Softonic guide). Xender's own FAQ describes the sending Android creating a Wi-Fi network (hotspot) that the other device joins, and one guide says it may use Wi-Fi Direct and show a QR code. Common failures listed: hotspot problems, joining the wrong network, Wi-Fi Direct incompatibility. — [Xender FAQ](https://www.xender.com:443/faq.html), [Softonic SHAREit guide](https://en.softonic.com/articles/complete-guide-to-shareit). Low-quality sources; the mechanism varies by version.

### Inferences
- The bandwidth-upgrade pattern, a slow bootstrap channel carrying credentials for a fast link, is the design this project should copy: BLE for discovery and the group SSID/passphrase, then join the Wi-Fi link.
- The project's current design (receiver is group owner, sender joins) matches Quick Share's hotspot and Wi-Fi Direct medium, where one side hosts the AP.

### Gaps
- No sourced bandwidth-upgrade duration (seconds) for Nearby Connections.
- Nothing authoritative on Samsung Quick Share's medium selection, and none on Send Anywhere or Feem. No searches covered those two.
- Google's own Nearby Connections medium-selection documentation was not retrieved directly (developers.google.com/nearby/connections came back only as search-result titles).

## 3. Android 10-17 restrictions: permissions, dialogs, prompts, LocalOnlyHotspot, background limits

### Takeaway
On Android 13+ (API 33) Wi-Fi Direct and Aware need NEARBY_WIFI_DEVICES; below that they need ACCESS_FINE_LOCATION, and discovery calls also need system Location turned on. WifiNetworkSpecifier is a local-only connection (API 29+) that does not take the phone off its internet Wi-Fi only on devices with STA concurrency, and it is gated by SDK target 31+.

### Cited Findings
- Wi-Fi Direct manifest: ACCESS_FINE_LOCATION, CHANGE_WIFI_STATE, ACCESS_WIFI_STATE, INTERNET; if targeting Android 13 (API 33)+, also NEARBY_WIFI_DEVICES. `neverForLocation` may be set on NEARBY_WIFI_DEVICES if you do not derive location; ACCESS_FINE_LOCATION gets `maxSdkVersion="32"` if you do not otherwise need location. — [Android Wi-Fi Direct guide](https://developer.android.com/develop/connectivity/wifi/wifi-direct)
- `discoverPeers`, `discoverServices` and `requestPeers` also require Location Mode to be enabled. — same Wi-Fi Direct guide
- `createGroup()` is for making the device group owner for a network that includes legacy devices (non-Wi-Fi-Direct clients). Connection results arrive via `WIFI_P2P_CONNECTION_CHANGED_ACTION` then `requestConnectionInfo()`. — same guide
- Wi-Fi Aware manifest: the same permissions plus CHANGE_NETWORK_STATE; NEARBY_WIFI_DEVICES at API 33+. — [Android Wi-Fi Aware guide](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- Wi-Fi Aware availability can change at any time. Some devices cannot run Aware while Wi-Fi Direct, SoftAP or tethering is in use, depending on hardware and firmware, and `isAvailable()` plus the `ACTION_WIFI_AWARE_STATE_CHANGED` broadcast should be used. — same Aware guide
- Aware data path: on Android 12+ the responder can accept any peer without knowing the initiator's MAC up front, which speeds data-path bring-up. Lower versions used L2 messaging for the MAC. — same Aware guide
- Aware feature added in Android 8.0 with ranging in Android 9; the framework supports WFA Aware spec versions 2.0, 3.0, 3.1 and 4.0. Needs HAL/firmware support from the manufacturer. — [AOSP Wi-Fi Aware](https://source.android.com/docs/core/connect/wifi-aware)
- WifiNetworkSpecifier (added in API 29): can request a local-only connection on devices that report `WifiManager.isStaConcurrencyForLocalOnlyConnectionsSupported()` and if the app targets SDK 31 (S) or later (or is a system app). Local-only connections may come up as a secondary concurrent connection, with the primary connection kept for networks with internet. If the device cannot handle the request, the callback gets `onUnavailable()`. — [WifiNetworkSpecifier reference](https://developer.android.com/reference/android/net/wifi/WifiNetworkSpecifier)
- The network filter requires at least one of SSID, SSID pattern, BSSID or BSSID pattern, and you can set only one of SSID/SSID pattern and one of BSSID/BSSID pattern. The request should drop NET_CAPABILITY_INTERNET and be released with `unregisterNetworkCallback`. — [Android Wi-Fi bootstrap guide](https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap) (page last updated 2026-11-16)
- Community gist: on Android 11/12 a random MAC cannot be avoided for LocalOnlyHotspot. — [gist](https://gist.github.com/mikedawson/f6f5c69d23ce7228dcaf2e03f933777b) (unofficial)

### Inferences
- The user-approval dialog for WifiNetworkSpecifier (approval shown for non-system apps) is well known from experience but I did not retrieve a source for it in this session, so treat the prompt behaviour as unverified here. The official page snippet I retrieved did not describe it.
- For the two test phones: the Redmi (Android 12, API 31) uses ACCESS_FINE_LOCATION at runtime plus Location Mode on. The Samsung (Android 17) uses NEARBY_WIFI_DEVICES. The app must request different permission sets by SDK level.
- A bootstrap-by-name flow (join by SSID/passphrase through WifiNetworkSpecifier) will show a system prompt on the sender, which weakens the "one tap" experience compared with Wi-Fi Direct `connect()` or Aware.

### Gaps
- Not retrieved or sourced: Wi-Fi Direct confirmation dialog behaviour per Android version (including the Android 10-17 changes), "connect without prompt" options (for example WifiNetworkSuggestion for persistent suggestions, Android 13+ Wi-Fi Direct invitation changes), LocalOnlyHotspot limits (one per app, no credential or band control, SSID and passphrase random), and background execution limits (foreground service types, Android 14+ restrictions). These are well-known areas but I have no source in this session.
- The Wi-Fi Aware pairing/bootstrapping API additions in Android 13-16 were not confirmed from the docs page I indexed.

## 4. Concurrent STA+P2P, effect on the phone's internet Wi-Fi, Samsung/Xiaomi quirks

### Takeaway
Only partial sourcing: concurrency for local-only specifier connections is device-dependent and is exposed through a capability check. Ditto claims Aware coexists with infrastructure Wi-Fi, while Wi-Fi Direct has historically struggled to keep infrastructure Wi-Fi up. No sourced Samsung or Xiaomi quirks were found.

### Cited Findings
- STA concurrency for local-only connections is reported by `isStaConcurrencyForLocalOnlyConnectionsSupported()`; where supported, the local-only link may be a secondary connection and the internet link stays primary. — [WifiNetworkSpecifier reference](https://developer.android.com/reference/android/net/wifi/WifiNetworkSpecifier)
- Wi-Fi Direct is described as having "difficulty staying connected to infrastructure Wi-Fi concurrently". Wi-Fi Aware is said to coexist with infrastructure Wi-Fi by scheduling NAN windows around AP connectivity. — [Ditto blog](https://www.ditto.com/blog/cross-platform-p2p-wi-fi-how-the-eu-killed-awdl) (vendor opinion, not a measurement)
- Aware may be unavailable on some devices while Direct, SoftAP or tethering is active. — [Android Wi-Fi Aware guide](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- Project logs seen incidentally in the local environment show the app already logging P2P connection-changed broadcasts on a test phone; this is project context, not research.

### Inferences
- If the phone has no concurrent STA+P2P, forming the group can drop its internet Wi-Fi for the transfer duration. The app should check the capability and warn, or prefer the shared LAN when both phones are already on one router.
- A phone-on-Wi-Fi with channel-different P2P usually causes time-sharing between channels, which cuts throughput. Same-channel concurrency (P2P on the AP's 5 GHz channel) avoids this. This is general knowledge, not sourced here.

### Gaps
- No sourced Samsung (One UI) or Xiaomi (MIUI/HyperOS) specific quirks for Wi-Fi Direct, LocalOnlyHotspot or Aware. Test on the Samsung SM-M356B and Redmi M2010J19SI directly. Whether those two devices report Aware (`FEATURE_WIFI_AWARE`) and STA concurrency is unknown and is the first thing to check.

## 5. Recommended strategy by file size (1 MB, 100 MB, 1 GB, 10 GB)

### Takeaway
No source gives these break-even numbers, so this section is derived from the figures above and should be validated with measurements on the test phones. The rule: use the shared LAN if both phones are already on the same router and discovery works, otherwise form a direct link, and use BLE only for bootstrap and tiny payloads.

### Cited Findings
- LocalSend-style LAN transfer is about 8-22 MB/s in user reports, with discovery failing on client-isolated networks or VPNs. — [LocalSend protocol](https://github.com/localsend/protocol), [DEV Community review](https://dev.to/jtorchia/localsend-i-installed-it-across-my-entire-stack-and-it-replaced-airdrop-but-theres-a-tradeoff-1dcf)
- Wi-Fi Direct TCP about 55 MB/s on 802.11ac in the NSDI paper; Quick Share anecdotes about 33-42 MB/s. — [NSDI'24](https://www.usenix.org/system/files/nsdi24-wang-chengke.pdf), [PhoneArena](https://www.phonearena.com/news/samsung-galaxy-s20-note-20-ultra-quick-share-large-file-video-transfer_id122661)

### Inferences
Illustrative model using the assumptions: direct link 40 MB/s, shared router 15 MB/s, BLE 0.3 MB/s. Link setup is assumed at 5-15 s, which is a guess not backed by a source. Replace it with measured values.

| File | Direct link (setup 5-15 s + transfer) | Shared Wi-Fi (about 15 MB/s) | BLE only (0.3 MB/s) | Pick |
|---|---|---|---|---|
| 1 MB | 5-15 s + 0.03 s | 0.07 s | about 3 s | Shared Wi-Fi if available; else BLE for 1 MB may beat a 5-15 s link setup |
| 100 MB | 5-15 s + 2.5 s = 7.5-17.5 s | about 6.7 s | about 5.5 min | Shared Wi-Fi if available; otherwise direct |
| 1 GB | 5-15 s + 25 s = 30-40 s | about 68 s | not viable | Direct link wins even with setup; 2-3x faster |
| 10 GB | 5-15 s + 250 s = about 255-265 s | about 683 s (11 min) | not viable | Direct link, clearly; consider a foreground service and resume |

- Break-even with these assumptions: direct beats shared Wi-Fi when file size is above about 15-30 MB x (setup seconds), roughly above 150-300 MB. Below that, setup cost dominates.
- If both phones are on a fast router (Wi-Fi 6, same AP, no isolation) at 40+ MB/s, the shared LAN can match the direct link and avoids dropping the internet connection. Choose it when it measures at least as fast.
- Strategy: (1) detect shared LAN reachability first (fast, mDNS/multicast like LocalSend); (2) for files below about 100 MB use the existing path; (3) for 1 GB+, start the direct group in parallel and switch only if the measured rate is higher; (4) use BLE for discovery and handing over the SSID/PIN; (5) fall back through Wi-Fi Direct to LocalOnlyHotspot to the phone's hotspot as device capabilities and prompts allow. This ordering is judgment, not sourced.

### Gaps
- All timing numbers in the table are assumptions. No measured setup times were found, and the actual speeds depend on the two test phones, the chipset, and channel width.
- The effect of flash storage speed, TLS and hashing overhead on real throughput was not researched.
