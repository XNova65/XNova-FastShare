# Android direct-link radio ceilings: what speed each phone class can reach, and which APIs unlock it

Labels: [measured] = independent or own measurement; [vendor] = maker's claim or spec; [spec-math] = computed from 802.11 MCS tables (standard PHY rates, 0.8 us GI for HE, short GI for VHT); [estimate] = my inference. Date is late Nov 2026 unless marked. 85 MB/s of payload = 680 Mbit/s of goodput.

Our own context: Redmi 9 Power (Wi-Fi 5, reports a 433 Mbps link, so 1SS VHT80) <-> Galaxy M35 over Wi-Fi Direct on 5745 MHz (ch149): raw UDP max 42 MB/s, app 31-37 MB/s. Earlier own measurement M35 -> PC (Intel BE200) over Wi-Fi Direct: about 616 Mbit/s TCP (about 77 MB/s) raw, app 35-37 MB/s at the time.

## 1. Real-world throughput per hardware class (PHY rate vs measured goodput)

### Takeaway
A 1x1 Wi-Fi 5 phone (433 Mbps PHY) cannot exceed about 45-50 MB/s on any link, and our 42 MB/s UDP is already at that physical ceiling. 85 MB/s (680 Mbit/s) needs both ends to be at least 2x2 Wi-Fi 6 at 80 MHz running near the top MCS (marginal: about 57% of the 1201 Mbps PHY), and is comfortable only with 2x2 HE160 or Wi-Fi 7 320 MHz. Most mid-range phones are HE80 2x2, so ~70-80 MB/s is their realistic peak.

### Cited Findings
PHY rates [spec-math]:
| Class | PHY max | 85 MB/s as % of PHY |
|---|---|---|
| Wi-Fi 5 1x1 VHT80 MCS9 | 433 Mbps | 157% (impossible) |
| Wi-Fi 5 2x2 VHT80 MCS9 | 867 Mbps | 78% (not realistic) |
| Wi-Fi 6 1x1 HE80 MCS11 | 600 Mbps | 113% (impossible) |
| Wi-Fi 6 2x2 HE80 MCS11 | 1201 Mbps | 57% (top-of-range) |
| Wi-Fi 6 2x2 HE160 MCS11 | 2402 Mbps | 28% (easy) |
| Wi-Fi 7 2x2 EHT320 MCS13 | ~5765 Mbps | 12% (easy) |

Measured / reported goodput:
- 1x1 802.11ac phone on a 433 Mbps link: about 238 Mbps TCP at close range (~30 MB/s), dated (2013-era test) — [Network World](https://www.networkworld.com/article/680780/wireless-802-11ac-gigabit-wi-fi-starts-to-show-potential-limits.html) [measured]
- Own: Redmi 9 Power (1SS VHT80, 433 Mbps) <-> M35, Wi-Fi Direct ch149: 42 MB/s raw UDP (~336 Mbps = 78% of PHY), 31-37 MB/s app [measured, own, Nov 2026]. UDP at 78% of PHY is near the practical MAC efficiency limit, so the 1x1 end is the cap.
- 802.11ac Wi-Fi Direct between Android phones (NSDI'24, SMUFF): practical line rate about 655 Mbps ("nearly 700 Mbps"), stock TCP CUBIC averaged 442 Mbps (~55 MB/s, 67% of line rate); their buffer-orchestrated transport reached up to 94.7% of practical line rate — [USENIX NSDI'24 page](https://www.usenix.org/conference/nsdi24/presentation/wang-chengke), [PDF](https://www.usenix.org/system/files/nsdi24-wang-chengke.pdf) [measured, one testbed, 4 Android phone models; 2024]
- Galaxy S20 / Note 20 Quick Share: 1.1 GB in about 26 s (~40-42 MB/s) — [PhoneArena](https://www.phonearena.com/news/samsung-galaxy-s20-note-20-ultra-quick-share-large-file-video-transfer_id122661) [measured, informal, 2020]
- Galaxy S6 -> Note 9: about 54.7 MB/s raw Wi-Fi Direct, about 33 MB/s Quick Share — [post](https://scribe.disroot.org/post/633392) [measured, informal]
- Own: M35 (HE80 2x2) -> PC (BE200) Wi-Fi Direct: ~616 Mbps TCP (~77 MB/s) — above any 1SS 80 MHz PHY, so the P2P link ran 2SS; 51-64% of HE80 2SS PHY [measured, own; recorded in research_notes/Router free Android PC transfer/wifi_direct_throughput.md]
- 2x2 Wi-Fi 6 phone to 4-stream Wi-Fi 6 router, 80 MHz, 5 ft: ~931 Mbps down / 918 Mbps up (~116/115 MB/s) — [IFIP Networking 2024](https://dl.ifip.org/db/conf/networking/networking2024/1571003562.pdf) [measured, lab; infrastructure, not P2P]
- 2x2 80 MHz phones vs good APs: 650-900 Mbps TCP (blog), upper 700s-low 800s Mbps (iPhone 13 Pro, OpenWrt forum) — [tymscar](https://blog.tymscar.com/posts/wifi7speedhunt/), [OpenWrt forum](https://forum.openwrt.org/t/belkin-rt3200-linksys-e8450-wifi-ax-discussion/94302?page=337) [measured, uncontrolled]
- Intel: 2x2 Wi-Fi 6 at 80 MHz theoretical 1201 Mbps — [Intel EDC](https://edc.intel.com/content/www/cn/zh/products/performance/benchmarks/wi-fi/) [vendor]
- Wi-Fi 7 phone, OnePlus 11 at 320 MHz on 6 GHz vs a Wi-Fi 7 router: about 3,684 Mbps at 2 ft and 2,883 Mbps at 30 ft, 5,187 Mbps starting link rate (tool not stated) — [HighSpeedInternet Wi-Fi 7 tests](https://highspeedinternet.com/resources/wi-fi-7-tested-benchmarks) [measured, router-side, not P2P]
- Galaxy S24 Ultra: MLO formed on 2.4 + 6 GHz, but Speedtest traffic ran only on the 6 GHz 320 MHz link; max PHY 5.8 Gbps (MCS13) — no cross-link aggregation seen — [mrncciew, Mar 2026](https://mrncciew.com/2026/03/19/samsung-s24-ultra-wi-fi-7-analysis/) [measured, packet capture]
- MLO gave at most 1-2% benefit in router tests — [Tom's Hardware](https://www.tomshardware.com/networking/routers/wi-fi-7-mlo-afc-wi-fi-8) [measured, router-side]
- AirDrop target: iOS 27 beta <-> iOS 27, 3.5 GB in 41 s (~85 MB/s); iOS 27 -> iOS 26: ~27 MB/s — [Gagadget](https://gagadget.com/en/714503-apple-promised-80-faster-airdrop-in-ios-27-real-world-tests-say-69/) [measured, one YouTuber, beta, 2026]
- Microsoft's Wi-Fi Direct HCK expects ~50-65% TCP efficiency of PHY (60% for 11n 20 MHz) — [Microsoft WiFi Direct Data Performance Tests](https://learn.microsoft.com/ja-jp/previous-versions/windows/hardware/hck/dn247504(v=vs.85)) [vendor test guidance, dated]

### Inferences
- Planning ceilings for a single good TCP/QUIC stream, phone-to-phone direct link [estimate, from the above]:
  - 1x1 Wi-Fi 5 VHT80 at either end: 30-45 MB/s (we are there: 42 UDP, 31-37 app).
  - 1x1 Wi-Fi 6 HE80: 40-55 MB/s.
  - 2x2 Wi-Fi 5 VHT80: 55-75 MB/s (NSDI 55 MB/s average with CUBIC).
  - 2x2 Wi-Fi 6 HE80 both ends: 65-90 MB/s; 85 MB/s only close range, clean channel, no STA time-sharing, and a well-tuned transport.
  - 2x2 HE160 or Wi-Fi 7 EHT160/320: 100-200+ MB/s radio-wise; CPU/crypto/storage become the limit.
- The link speed is set by the weaker phone. Redmi 9 Power is a hard 1x1 ceiling: no API can push it to 85 MB/s.
- Since the PHY is fixed per pair, the app's lever is efficiency: going from 31-37 MB/s to ~40 MB/s on Redmi<->M35, and from ~35 to ~70+ MB/s on HE80 2x2 pairs (our own 77 MB/s raw proves the radio can).

### Gaps
- No independent phone-to-phone (not phone-to-AP) iperf measurement found for Wi-Fi 6 HE80 2x2 or HE160 P2P links; no phone-to-phone Wi-Fi 7 P2P number found at all.
- Our own phone->PC 77 MB/s is with a 2x2 Wi-Fi 7 PC card; phone<->phone HE80 2x2 is unmeasured.

## 2. Wi-Fi Direct (P2P) on Android: bands, widths, HE, and Android 13-17 APIs

### Takeaway
Apps can pick the band (2.4/5 since API 29, 6 GHz constant documented in the current reference) or an exact frequency, but there is no public API for channel width, spatial streams, or HE/EHT mode; width is decided by wpa_supplicant config (`p2p_go_ht40`, `p2p_go_vht`, `p2p_go_he`) and the vendor driver. Android 16 (API 36) adds Wi-Fi Direct R2 (P2P2: pairing protocol, PCC mode, USD discovery), Android 17 (API 37) adds an out-of-band pairing discovery channel; none of them expose throughput knobs.

### Cited Findings
- `WifiP2pConfig.Builder.setGroupOperatingBand(int)` accepts `GROUP_OWNER_BAND_AUTO`, `_2GHZ`, `_5GHZ`, `_6GHZ`; it is mutually exclusive with `setGroupOperatingFrequency(int)` — [WifiP2pConfig.Builder](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig.Builder) [docs, page updated 2026-08-03]
- Constant descriptions: `GROUP_OWNER_BAND_6GHZ` "Allow the system to pick the operating frequency from the 6 GHz band" — [WifiP2pConfig](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig) [docs]
- `setGroupOperatingBand`/`setGroupOperatingFrequency` require API 29; `GROUP_OWNER_BAND_6GHZ` and the PCC-mode constants are guarded by `FLAG_WIFI_DIRECT_R2` in AOSP — [AOSP WifiP2pConfig.java (main)](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/framework/java/android/net/wifi/p2p/WifiP2pConfig.java) [source, via earlier project note]; a search summary says `GROUP_OWNER_BAND_6GHZ` is API 36 (Android 16) — [WifiP2pConfig](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig) [docs; API level not directly confirmed on the indexed text]
- API 36: `setPairingBootstrappingConfig(WifiP2pPairingBootstrappingConfig)` ("connecting using P2P pairing Protocol"); `setPccModeConnectionType()` with `PCC_MODE_CONNECTION_TYPE_LEGACY_ONLY` / `LEGACY_OR_R2` / `R2_ONLY` — [WifiP2pConfig.Builder](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig.Builder) [docs]
- API 37: `setPairingDiscoveryChannelFrequencyMhz(int)` for `PAIRING_BOOTSTRAPPING_METHOD_OUT_OF_BAND` — [WifiP2pConfig.Builder](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig.Builder) [docs]
- `WifiP2pManager.isWiFiDirectR2Supported()` "Check if this device supports Wi-Fi Direct R2 (P2P2)"; `isPccModeSupported()` (R1/R2 compatibility mode); `isSetVendorElementsSupported()`; `registerWifiP2pListener()`; `removeClient()`; also `isChannelConstrainedDiscoverySupported()`, `isGroupClientRemovalSupported()`, `isGroupOwnerIPv6LinkLocalAddressProvided()` — [WifiP2pManager](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pManager) [docs]
- WifiP2pConfig exposes a GO protocol version (`P2P_VERSION_1` / `P2P_VERSION_2`) and IP provisioning mode (`GROUP_CLIENT_IP_PROVISIONING_MODE_IPV4_DHCP` / `IPV6_LINK_LOCAL`) — [WifiP2pConfig](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig) [docs]
- Channel width is device config: AOSP device trees ship `p2p_supplicant_overlay.conf` with `p2p_go_vht=1` (e.g. Pixel 4a "sunfish", Pixel 2 "wahoo", Pixel Fold "felix") — [sunfish overlay](https://android.googlesource.com/device/google/sunfish/+/d0656f40b9f778c5652d9eee2be5dac3b1143bf5/p2p_supplicant_overlay.conf), [wahoo overlay](https://android.googlesource.com/device/google/wahoo/+/ac5e7990440a996df9a55ccd5e6cc4e2f561098c/p2p_supplicant_overlay.conf), [felix overlay](https://android.googlesource.com/device/google/felix/+/1393f134748f1272b280a5215faec2345ac5120c/p2p_supplicant_overlay.conf) [source]
- Upstream hostap passes `p2p_go_he` together with VHT/HT40 into group-add (2023 patch) — [hostap list, Dec 2023](https://lists.infradead.org/pipermail/hostap/2023-December/042113.html) [source]
- VHT80 P2P setup has failed in wpa_supplicant's 80 MHz channel check (`wpas_p2p_verify_80mhz`) — [hostap list, Aug 2016](https://lists.infradead.org/pipermail/hostap/2016-August/036182.html) [dated]; a GO on ch36 ran 40 MHz when a Samsung client invited it — [TI E2E](https://e2e.ti.com/support/wireless-connectivity/wifi/f/968/t/846688) [anecdote]
- AOSP Wi-Fi Direct requires vendor framework + HAL/firmware support — [AOSP Wi-Fi Direct](https://source.android.com/docs/core/connect/wifi-direct) [docs]
- Own: M35 Wi-Fi Direct link to a PC carried 616 Mbps TCP, proving a 2SS (likely HE80) P2P link on a Samsung phone [measured, own]

### Inferences
- Use `setGroupOperatingFrequency` with a non-DFS 5 GHz 80 MHz-capable primary (36-48 or 149-161) that matches the STA channel when possible; that is the most an app can do for width on R1.
- Request `GROUP_OWNER_BAND_6GHZ` only when `isWiFiDirectR2Supported()` and `WifiManager.is6GHzBandSupported()` are both true on both ends; expect failure otherwise and fall back to 5 GHz. 6 GHz P2P likely requires the R2 path (6 GHz bans legacy WPS/open P2P) [estimate].
- 160 MHz P2P: no API; will only happen if the OEM's supplicant config and driver allow it. Read the negotiated width after connect (e.g. `WifiP2pGroup.getFrequency()` plus a short iperf/UDP probe) rather than assuming.

### Gaps
- No source confirming whether Android/OEM builds enable `p2p_go_he` or 160 MHz P2P groups by default (Samsung, Xiaomi, Pixel).
- No doc stating which physical width a 6 GHz R2 group uses.
- No measured throughput for any Wi-Fi Direct R2 or 6 GHz P2P group on Android.

## 3. Wi-Fi Aware (NAN) data paths

### Takeaway
Aware is a valid transport but no rigorous throughput numbers exist; claims are ~100+ Mbps (Wi-Fi 5) to 250+ Mbps (Wi-Fi 6), i.e. 12-31 MB/s, well below Wi-Fi Direct. Apps can request a data-path channel only if `isSetChannelOnDataPathSupported()` (API 33); there is no width/band control. Aware is not the path to 85 MB/s today.

### Cited Findings
- Vendor blog claim: "100+ Mbps real-world on Wi-Fi 5 hardware, 250+ Mbps possible on Wi-Fi 6" (no method) — [Ditto blog](https://www.ditto.com/blog/cross-platform-p2p-wi-fi-how-the-eu-killed-awdl) [vendor]
- Google's Aware docs give no Mbps figure, only "higher throughput rates across longer distances than Bluetooth" — [Android Wi-Fi Aware guide](https://developer.android.com/develop/connectivity/wifi/wifi-aware) [docs]
- iPhone-to-iPhone Aware: about 20 MB/s clean, 8 MB/s under interference [anecdote, forum, via earlier project note research_notes/Router free Android PC transfer/wifi_aware_nan.md]
- Apple exposes `WAPerformanceReport` throughputCeiling/throughputCapacity for Aware links — [Apple docs](https://developer.apple.com/documentation/wifiaware/waperformancereport.md) [docs]
- API 33: `isSetChannelOnDataPathSupported()` — if true, `WifiAwareNetworkSpecifier.Builder.setChannelFrequencyMhz(int,boolean)` is honored, else ignored; `ACTION_WIFI_AWARE_RESOURCE_CHANGED`; `Characteristics.getNumberOfSupportedDataPaths()` — [WifiAwareManager](https://developer.android.com/reference/android/net/wifi/aware/WifiAwareManager), [Characteristics](https://developer.android.com/reference/android/net/wifi/aware/Characteristics) [docs]
- API 31: `isInstantCommunicationModeEnabled()` / `Characteristics.isInstantCommunicationModeSupported()` (Aware spec 3.1 sec 12.3); `getAvailableAwareResources()` — [WifiAwareManager](https://developer.android.com/reference/android/net/wifi/aware/WifiAwareManager), [Characteristics](https://developer.android.com/reference/android/net/wifi/aware/Characteristics) [docs]
- API 30: `getSupportedCipherSuites()` (NCS_SK_128/256, NCS_PK_128/256; strongest picked automatically) — [Characteristics](https://developer.android.com/reference/android/net/wifi/aware/Characteristics) [docs]
- API 34: `isAwarePairingSupported()` (Aware 4.0 NAN pairing with NIK caching, NDP unicast encryption, group frame encryption, PMF, beacon integrity); `isSuspensionSupported()`; `removePairedDevice()` / `resetPairedDevices()`; later `getSupportedPairingCipherSuites()`, `getSupportedOffloadBootstrappingMethods()` — [Characteristics](https://developer.android.com/reference/android/net/wifi/aware/Characteristics), [WifiAwareManager](https://developer.android.com/reference/android/net/wifi/aware/WifiAwareManager) [docs]
- iOS/iPadOS 26 added Wi-Fi Aware (EU interoperability ruling); iPhone 12+ — [Ars Technica, Nov 2025 (mirror)](https://hn.jakechampion.name/reader/https://arstechnica.com/gadgets/2025/11/the-eu-made-apple-adopt-new-wi-fi-standards-and-now-android-can-support-airdrop) [news]
- Samsung phones "from the past several years" support Aware (general statement, no per-model list) — [grjte HackMD](https://hackmd.io/@grjte/cross-platform-wifi-aware) [secondary]

### Inferences
- NAN time-slots the radio between discovery windows and data, so it likely loses efficiency versus a dedicated P2P group [estimate]. Instant communication mode helps setup latency, not bulk throughput.
- Aware is worth keeping as a discovery/bootstrap and iPhone-interop path; bulk data should prefer a Wi-Fi Direct group on a fixed 5 GHz channel.

### Gaps
- No independent Android NAN iperf number; no source on whether NDPs can use 80/160 MHz or 6 GHz on any shipping phone; no authoritative per-model Aware support list (check `PackageManager.FEATURE_WIFI_AWARE` at runtime).

## 4. LocalOnlyHotspot / SoftAP + WifiNetworkSpecifier

### Takeaway
LocalOnlyHotspot can now take a custom `SoftApConfiguration` (`startLocalOnlyHotspotWithConfiguration`), which is the only route to app-chosen band for a SoftAP; old LOHS (Android 9) was 2.4 GHz only. The joining side must use `WifiNetworkSpecifier`, which shows a system approval dialog the first time per AP unless the AP's BSSID is associated through CompanionDeviceManager. Throughput is the same PHY math as P2P (it is just AP/STA on one channel).

### Cited Findings
- `WifiManager.startLocalOnlyHotspotWithConfiguration(SoftApConfiguration config, Executor, LocalOnlyHotspotCallback)` — "Starts a local-only hotspot with a specific configuration applied"; Added in API level 36 (Android 16); requires `CHANGE_WIFI_STATE` and `NEARBY_WIFI_DEVICES` (no system permission listed) — [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager) [docs]
- Android 9 LOHS: "For local only hotspot we only use 2.4Ghz band", random SSID/passphrase — [AOSP pie WifiApConfigStore](https://android.googlesource.com/platform/frameworks/opt/net/wifi/+/refs/heads/pie-release/service/java/com/android/server/wifi/WifiApConfigStore.java) [source, dated]
- `WifiManager` capability checks: `is5GHzBandSupported()`, `is6GHzBandSupported()`, `isStaApConcurrencySupported()`, `isStaBridgedApConcurrencySupported()`, `isStaConcurrencyForLocalOnlyConnectionsSupported()` (concurrent STA for WifiNetworkSpecifier local-only connections) — [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager) [docs]
- WifiNetworkSpecifier: once the user approves a network the device stores the approval for that AP and skips the dialog on later specific requests; forgetting the network clears it — [Wi-Fi network request API for P2P](https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap) [docs]
- AOSP `WifiNetworkFactory.isAccessPointApprovedForActiveRequest()` first checks `CompanionDeviceManager.isDeviceAssociatedForWifiConnection(pkg, bssid, user)`, then the per-app approval list — [AOSP, via earlier project note research_notes/Router free Android PC transfer/prompt_free_pairing.md] [source]

### Inferences
- LOHS with a custom 5 GHz (or 6 GHz WPA3-SAE) config + a CDM-associated BSSID is a possible prompt-free, band-controlled alternative to P2P on Android 16+ (API 36) hosts [estimate; needs testing per OEM].
- Random BSSID per LOHS session may break the stored approval / CDM association, forcing the dialog again [estimate].
- With `isStaConcurrencyForLocalOnlyConnectionsSupported()` false, the joiner drops its router connection; with it true, a second STA may share the radio and time-slice [estimate].

### Gaps
- Which `SoftApConfiguration` fields (band, channel, 160 MHz `setMaxChannelBandwidth`) a non-system app may set were not confirmed.
- No measured LOHS throughput found.

## 5. STA + P2P concurrency (router connection kept up)

### Takeaway
If the P2P group sits on the same channel as the router link (SCC), there is no channel hopping, just shared airtime; if it is on a different channel on a single-radio chip (MCC), the radio time-divides and throughput drops (often cited as roughly half). DBS chips can run STA and P2P on different bands without that penalty. No public measurement of the penalty size was found.

### Cited Findings
- On single-channel hardware a STA and P2P GO run together "as long as the P2P stuff is using the same channel as the AP is on" — [hostap list, Oct 2016](https://lists.infradead.org/pipermail/hostap/2016-October/036489.html) [dated]
- Samsung patent: MCC (P2P channel != AP channel) causes time-division that degrades performance; avoid MCC, prefer 5 GHz if unavoidable — [USPTO 11223929](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/11223929) [vendor patent]
- AOSP `WifiP2pServiceImpl` sets default GO intent from the STA band (2.4 -> 7, 5 -> 8 or 9 with 5+6 GHz DBS, 6 -> 11 or 12 with DBS) so the group lands on the STA's channel (SCC) — [AOSP WifiP2pServiceImpl, via earlier project note research_notes/WiFi Direct join failures fix/findings_own_research.md] [source]
- Own: router transfer 40 MB at 20 MB/s; during simultaneous Direct link formation it fell to 2.4 MB/s [measured, own]

### Inferences
- Mitigations: (a) set the P2P frequency to the STA's current frequency when STA is on 5 GHz 80 MHz-capable channel; (b) on DBS chips put STA on 2.4 and P2P on 5 (not controllable by apps for the STA); (c) for bulk transfers, avoid router traffic and background scans (hold a `WIFI_MODE_FULL_LOW_LATENCY` / high-perf WifiLock) [estimate].
- Our ch149 = AP channel case is already the SCC best case.

### Gaps
- No measured SCC vs MCC throughput for any Android phone; no per-chip DBS list (Exynos 1380 unknown).

## 6. Mid-range phones 2023-2026: Wi-Fi 6, 2x2, 160 MHz, 6 GHz

### Takeaway
Most 2023-2026 mid-rangers are Wi-Fi 6 (some 6E), 2x2, but phone spec sheets usually say HE80, not HE160, even when the SoC radio could do more. Budget models (Redmi Note 4G variants, older Redmi) are still Wi-Fi 5 and effectively 1x1. So for "any device", the realistic top tier is HE80 2x2 (~70-85 MB/s), and 85 MB/s is only reachable on flagship/upper-mid pairs with 160 MHz or Wi-Fi 7.

### Cited Findings
- Galaxy M35 (SM-M356B): "802.11a/b/g/n/ac/ax 2.4GHz+5GHz, HE80, MIMO, 1024-QAM" (no 6 GHz, no 160 MHz) — [Samsung India](https://www.samsung.com/in/smartphones/galaxy-m/galaxy-m35-5g-dark-blue-128gb-sm-m356bdbbins/) [vendor]; aggregators claiming 6E conflict — [91mobiles](https://www.91mobiles.com/samsung-galaxy-m35-price-in-india?ty=specs)
- Redmi 9 Power: Snapdragon 662, 802.11 a/b/g/n/ac dual-band, Wi-Fi Direct, no Wi-Fi 6 — [GSMArena](https://m.gsmarena.com/xiaomi_redmi_9_power-10616.php), [Xiaomi](https://www.mi.com/in/redmi-9-power/specs/) [vendor]
- Galaxy A55: Exynos 1480 radio is 802.11ax 2x2 MIMO, tri-band (chip-level, 6E-capable) — [GSMArena Exynos 1480](https://m.gsmarena.com/samsung_exynos_1480_official-news-62203.php), [Notebookcheck](https://www.notebookcheck.net/Exynos-1480-Samsung-officially-unveils-Galaxy-A55-s-SoC.819397.0.html); but the phone ships as Wi-Fi 6 dual-band — [SamMobile (FCC)](https://sammobile.com/news/galaxy-a55-connectivity-fast-charging-info-revealed), [EE device guide](https://deviceguides.ee.co.uk/samsung/galaxy-a55-android-14/specifications/) [vendor/press]
- Pixel 8a: "Wi-Fi 6E (802.11ax) with 2.4GHz+5GHz+6GHz, HE80, MIMO" — [Google Store](https://store.google.com/product/pixel_8a_specs) [vendor]
- Redmi Note 14 Pro 5G (global) and Note 14 Pro (Dimensity 7300 Ultra): Wi-Fi 6 dual-band; Note 14 Pro 4G (Helio G100-Ultra): 802.11a/b/g/n/ac only — [Xiaomi FAQ](https://www.mi.com/global/support/faq/details/KA-522280/), [GSMArena Note 14 Pro](https://m.gsmarena.com/xiaomi_redmi_note_14_pro-13355.php), [Xiaomi Note 14 Pro specs](https://www.mi.com/global/redmi-note-14-pro/specs) [vendor]
- Snapdragon 7s Gen 2 / 7 Gen 3 / 7s Gen 3 use FastConnect 6700: Wi-Fi 6E, 2x2, up to 2.9 Gbps peak — [Qualcomm SD 7 Gen 3](https://www.qualcomm.com/smartphones/products/7-series/snapdragon-7-gen-3-mobile-platform), [AnandTech SD 7s Gen 3](https://at-web1.www.anandtech.com/show/21534/qualcomm-adds-snapdragon-7s-gen-3-midtier-snapdragon-gets-cortexa720-treatment), [Notebookcheck](https://www.notebookcheck.net/SD-7s-Gen-2-vs-SD-7-Gen-3_17305_18128.247596.0.html) [vendor]
- Wi-Fi 7 phones exist at the top end (OnePlus 11 at 320 MHz, Galaxy S24 Ultra at 320 MHz / MCS13 5.8 Gbps PHY) — [HighSpeedInternet](https://highspeedinternet.com/resources/wi-fi-7-tested-benchmarks), [mrncciew](https://mrncciew.com/2026/03/19/samsung-s24-ultra-wi-fi-7-analysis/) [measured, router-side]

### Inferences
- A "2.9 Gbps" FastConnect 6700 peak implies 2x2 160 MHz capability at chip level [estimate from spec-math: HE160 2SS = 2402 Mbps; 2.9 Gbps suggests 4K-QAM], yet OEM sheets (Pixel 8a, M35) say HE80. Assume HE80 unless the phone's spec says 160 MHz, and assume P2P never exceeds the STA width.
- Runtime detection beats spec tables: read `WifiInfo.getWifiStandard()`, `getMaxSupportedTxLinkSpeedMbps()` / `getMaxSupportedRxLinkSpeedMbps()` (Android 11+), `WifiManager.isWifiStandardSupported(WIFI_STANDARD_11AX/11BE)`, `is6GHzBandSupported()`, and the negotiated P2P link speed; then set the per-pair target (433 -> ~40 MB/s; 1201 -> ~75 MB/s; >=2400 -> 85+ MB/s) [estimate].

### Gaps
- No reliable per-model source for 1x1 vs 2x2 on budget phones (Redmi 9 Power, Redmi Note 13 4G/5G), or for 160 MHz support on Galaxy A35/A55/A56 and Redmi Note 13/14 Pro.
- The Redmi Note 13 5G (Dimensity 6080) and Galaxy A35 Wi-Fi specs were not retrieved.
