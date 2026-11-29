# Maximizing Wi-Fi Direct (P2P) Throughput: Android Phone (GO) to Windows 11 PC (Client), as of Nov 2026

Context under investigation: the P2P group sits on 5 GHz ch149, the same channel as the home AP (single-channel concurrency, SCC). The phone's STA link reports 433 Mbps, which matches 1x1 11ac (VHT80, 1 spatial stream, MCS9). Yet raw TCP over P2P measured 77 MB/s (~616 Mbps). App-level throughput is 35-37 MB/s.

Method note: the context-mode fetch tool failed ("Cannot find module 'turndown'"). Pages were pulled with curl and parsed locally. The Intel ARK page returned an empty or bot-blocked body, so the Intel figures below come from the search-result summary of the Intel product page, not a direct read.

## 1. Android APIs: can an app force 5/6 GHz, wide channels, or a specific frequency? (Android 10 through 16/17)

### Takeaway
An app can force the band (2.4, 5, or 6 GHz) or an exact frequency when it creates a group through `createGroup(channel, WifiP2pConfig, listener)`. 5 GHz and exact frequency have been available since API 29. 6 GHz was added in API 36 (Android 16). If the GO cannot use the requested band or frequency, the call fails; it does not silently fall back. No public Android API selects channel width, spatial streams, or PHY mode (HE/VHT). Width is chosen automatically by wpa_supplicant and the driver, which prefer 160 MHz when the driver supports it. Wi-Fi Direct R2 APIs (API 36) cover discovery, pairing, and security, not throughput.

### Cited Findings
- `WifiP2pConfig.Builder.setGroupOperatingBand(int band)` was added in API 29. It accepts `GROUP_OWNER_BAND_2GHZ`, `GROUP_OWNER_BAND_5GHZ`, `GROUP_OWNER_BAND_6GHZ`, or `GROUP_OWNER_BAND_AUTO`. With `createGroup(Channel, WifiP2pConfig, ActionListener)`, a specific band "only allows the system to pick the operating frequency in the specified band. If the Group Owner cannot create a group in the specified band, the operation will fail." — [Android WifiP2pConfig.Builder](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig.Builder)
- `setGroupOperatingFrequency(int frequency)` (MHz) was added in API 29. On createGroup, "specifying a frequency only allows the system to pick the specified frequency. If the Group Owner cannot create a group at the specified frequency, the operation will fail." On connect() as a client, it restricts the scan to that frequency. — [Android WifiP2pConfig.Builder](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig.Builder)
- Constants: `GROUP_OWNER_BAND_AUTO`=0, `2GHZ`=1, `5GHZ`=2 (all API 29), and `GROUP_OWNER_BAND_6GHZ`=3, **added in API 36**. — [Android WifiP2pConfig](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig)
- `WifiP2pGroup.getFrequency()` (API 29) returns the group's operating frequency in MHz, so an app can confirm the channel it actually got. `getGroupOwnerBssid()` (API 36) is specific to R2. — [Android WifiP2pGroup](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pGroup)
- `WifiP2pManager.isWiFiDirectR2Supported()` (API 36) reports "Wi-Fi Alliance Wi-Fi Direct R2 (Support for P2P2 IE and establishing connection by using the P2P pairing protocol)". It gates USD-based service discovery, DIR (device identity resolution), and pairing bootstrapping. `isPccModeSupported()` (API 36) covers R1/R2 compatibility mode. Other capability checks are `isChannelConstrainedDiscoverySupported()`, `isGroupClientRemovalSupported()`, and `isGroupOwnerIPv6LinkLocalAddressProvided()`. None of these expose width or MIMO controls. — [Android WifiP2pManager](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pManager)
- `WifiManager` exposes `isP2pSupported()`, DBS-related queries (the doc text reads "true if this device supports Dual Band Simultaneous (DBS) operation"), `WIFI_INTERFACE_TYPE_DIRECT`, and `WifiAvailableChannel.OP_MODE_WIFI_DIRECT_GO` / `OP_MODE_WIFI_DIRECT_CLI`. These let an app query which channels are usable for a P2P GO or client. — [Android WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager); [WifiAvailableChannel](https://developer.android.com/reference/kotlin/android/net/wifi/WifiAvailableChannel)
- AOSP wpa_supplicant_8 commit (CodeAurora): "If the maximum operating channel width for AP/P2P GO is not specified, it is auto-selected… if VHT is supported and 160 MHz channels are available, 160 MHz channel width is preferred to 80 MHz." The fix adds a check that the driver actually supports 160 MHz. — [AOSP wpa_supplicant_8 commit 44b08ec](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/44b08ec%5E%21/)
- wpa_supplicant's P2P control interface has `max_oper_chwidth` and `freq2` arguments to P2P_CONNECT, P2P_INVITE, and P2P_GROUP_ADD (operating classes 129/130 for 160 and 80+80 MHz). These are framework or system-level only and are not reachable from the app SDK. — [omnirom wpa_supplicant_8 patch](https://gerrit.omnirom.org/plugins/gitiles/android_external_wpa_supplicant_8/+/d7ff03d48f825360eec2a371e3361306f2fd721b%5E%21/wpa_supplicant/p2p_supplicant.c)

### Inferences
- Practical recipe: (1) query `WifiManager.getAllowedChannels/getUsableChannels(..., OP_MODE_WIFI_DIRECT_GO)` where available. (2) Call `createGroup` with `setGroupOperatingBand(GROUP_OWNER_BAND_5GHZ)`, or `setGroupOperatingFrequency(<STA freq>)` to guarantee SCC. (3) Read back `WifiP2pGroup.getFrequency()`. 6 GHz needs Android 16+ plus a 6 GHz-capable radio, and the M35 has no 6 GHz radio (section 4).
- Channel width comes from the driver's auto-selection. On a 5 GHz channel with an 80 MHz-capable phone, the GO will normally come up at 80 MHz (160 MHz only if the driver supports it). The app cannot request it.
- I found no Android 17-specific P2P throughput APIs. The R2 additions in API 36 are about security, discovery, and pairing.

### Gaps
- No official Android or AOSP documentation of the default SCC/MCC policy for a GO when the STA is connected. The behavior is chipset- and HAL-specific (Samsung Exynos / Broadcom-derived firmware on the M35 is undocumented).
- No public API exposes the P2P link's negotiated PHY rate, width, or NSS. On rooted or debug devices, `iw dev p2p-wlan0-0 station dump` or `dumpsys wifip2p` would show it; I found no app-level equivalent.

## 2. GO channel choice with an STA connection (SCC vs DBS vs MCC) and the concurrency penalty

### Takeaway
wpa_supplicant (and most phone firmware) puts the GO on the STA's channel (SCC) when the hardware supports only one concurrent channel. With SCC there is no time-slicing, only shared airtime on one channel. MCC (different channels on one radio) forces time-division and hurts throughput. DBS (two radios on different bands) avoids that penalty but is chipset-dependent. Our observed ch149 = AP channel is the SCC best case for a single-radio phone.

### Cited Findings
- wpa_supplicant computes the unused concurrent channels from `num_multichan_concurrent` minus shared-radio frequencies already in use. Its forced-frequency logic puts the GO on an already-used frequency unless the hardware supports more than one concurrent channel and one is free. `p2p_ignore_shared_freq` changes this preference. — [wpa_supplicant p2p_supplicant.c (FreeBSD xref)](https://grok.dragonflybsd.org/xref/freebsd/contrib/wpa/wpa_supplicant/p2p_supplicant.c?r=61e21613); [hostap patch "Use the number of concurrent channels in P2P flows"](https://lists.infradead.org/pipermail/hostap/2013-July/028259.html); [hostap 2014 patch "Move a GO to a frequency that is also supported by the client"](https://lists.infradead.org/pipermail/hostap/2014-July/030633.html)
- hostap mailing list (2016): a STA and a P2P GO can run together "as long as the P2P stuff is using the same channel as the AP is on" on single-channel hardware. (Older.) — [hostap list 2016](https://lists.infradead.org/pipermail/hostap/2016-October/036489.html)
- Samsung patent: MCC (P2P channel ≠ AP channel) causes time-division operation that degrades performance, so MCC should be avoided. If unavoidable, 5 GHz is preferred over 2.4 GHz. — [USPTO 11223929](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/11223929)
- Windows HCK Wi-Fi Direct data performance tests (older, Windows 8.1/10 era) cover NoAP single-channel, PreAP 2.4 single-band single-channel, PreAP5 single-band multi-channel, and PreAP5 multi-band multi-channel scenarios. Requirement: "no more than 15% aggregate throughput degradation when data flow is divided between two ports (with and without Multi-Channel/Band operation)". Links must reach 50–65% of max theoretical PHY rate over TCP. — [MS HCK WiFi Direct Data Performance Tests](https://learn.microsoft.com/en-us/previous-versions/windows/hardware/hck/dn247504(v=vs.85))
- The 802.11ac table in the same doc expects about 65% of PHY rate as TCP throughput (for example 2SS@20 MHz: 173 Mbps PHY gives 112 Mbps expected). — [MS HCK](https://learn.microsoft.com/en-us/previous-versions/windows/hardware/hck/dn247504(v=vs.85))

### Inferences
- SCC on ch149 is already the right choice for a single-radio phone. Moving P2P to a different 5 GHz channel would trigger MCC and likely lose throughput. The only cost of SCC is that STA traffic (background sync and similar) competes for the same airtime. During transfers, keep STA traffic idle, or disconnect the STA if the use case allows. With the STA off, the GO is free to pick any channel and width, including a clean UNII-1 channel or 160 MHz where supported.
- Windows: Intel and other certified drivers must keep aggregate STA + P2P degradation within the 15% requirement above. Multi-channel tests exist, so Windows drivers do support MCC, but SCC remains better.

### Gaps
- No public measurement of the M35's SCC vs MCC penalty, and no confirmation whether its Exynos 1380 Wi-Fi block supports DBS (2.4 + 5 GHz simultaneously).

## 3. Windows 11: WinRT Wi-Fi Direct APIs and band/channel control

### Takeaway
WinRT `Windows.Devices.WiFiDirect` has **no** band or channel API. `WiFiDirectConnectionParameters` exposes only `GroupOwnerIntent`, `PreferenceOrderedConfigurationMethods`, and `PreferredPairingProcedure`. A Microsoft engineer confirmed (Feb 2024) that no WinRT API sets the Wi-Fi Direct band. The only public band control on Windows is the Mobile Hotspot (tethering) API: `TetheringWiFiBand` with 2.4/5/6 GHz (Win10 2004+). Windows 11 24H2 added `TetheringWiFiPerformancePriority.TetheringOverStation`, which lets the chipset move the STA band so the hotspot can use the preferred band. Mobile Hotspot and Wi-Fi Direct cannot run at the same time. So PC-as-GO with band control means "PC Mobile Hotspot, phone joins as a legacy STA", not a true P2P group.

### Cited Findings
- `WiFiDirectConnectionParameters` properties: `GroupOwnerIntent`, `PreferenceOrderedConfigurationMethods` (1511), `PreferredPairingProcedure` (1511). Method: `GetDevicePairingKinds`. No band, channel, or width members. — [MS Learn WiFiDirectConnectionParameters](https://learn.microsoft.com/en-us/uwp/api/windows.devices.wifidirect.wifidirectconnectionparameters)
- `WiFiDirectLegacySettings` (via `WiFiDirectAdvertisement.LegacySettings`) sets only the SSID ("DIRECT-…" by default), passphrase, and IsEnabled. It "does not serve as a general-purpose Wi-Fi access point." — [MS Learn WiFiDirectLegacySettings](https://learn.microsoft.com/en-us/uwp/api/windows.devices.wifidirect.wifidirectlegacysettings)
- Microsoft Q&A (2024-02-28), MSFT answer: "There is currently no related API that can modify the Network band in WinRT." The asker, building a Windows↔Android Wi-Fi Direct tool with Windows as GO, reported the GO landing on 2.4 GHz and suffering interference. — [MS Q&A: how to specify WiFiDirect band](https://learn.microsoft.com/en-us/answers/questions/1599755/how-to-specify-wifidirect-band)
- `TetheringWiFiBand`: Auto=0, TwoPointFourGigahertz=1, FiveGigahertz=2, SixGigahertz=3. `NetworkOperatorTetheringAccessPointConfiguration.Band`, `IsBandSupported`, and `IsBandSupportedAsync` were added in Windows 10 2004 (19041). Remarks: "The Mobile Hotspot and Wi-Fi Direct technology can't both run at the same time. Mobile Hotspot takes precedence over all Wi-Fi Direct scenarios." — [MS Learn TetheringWiFiBand](https://learn.microsoft.com/en-us/uwp/api/windows.networking.networkoperators.tetheringwifiband); [NetworkOperatorTetheringAccessPointConfiguration](https://learn.microsoft.com/en-us/uwp/api/windows.networking.networkoperators.networkoperatortetheringaccesspointconfiguration)
- `TetheringWiFiPerformancePriority` (Windows 11 24H2, 10.0.26100, UniversalApiContract v19): `Default`=0, `TetheringOverStation`=1, which "prioritize[s] the performance of the tethering hotspot over the performance of the station connection. This will allow the station connection frequency band to be changed…" Requires the `wiFiControl` capability. — [MS Learn TetheringWiFiPerformancePriority](https://learn.microsoft.com/en-us/uwp/api/windows.networking.networkoperators.tetheringwifiperformancepriority)
- Admin-level workaround: some adapters expose a "preferred band" setting for the Wi-Fi Direct virtual adapter in Device Manager → Advanced, but "not all laptops… support the ability to change the preferred band for the Wi-Fi Direct virtual adapter." — [MS Q&A: Wi-Fi Direct/Miracast interference](https://learn.microsoft.com/en-ca/answers/questions/4157550/wifi-direct-miracast-causing-wireless-interference)

### Inferences
- In the current topology (phone = GO, PC = client), Windows has no channel to choose: it joins whatever the phone created. Band and width are controlled entirely from the Android side, which is the better-controlled side.
- The tethering API (PC hotspot with Band=5 or 6 GHz and TetheringOverStation) is the only programmatic Windows path to a chosen band. It is legacy AP/STA, not P2P, it needs the `wiFiControl` capability, and it kills any Wi-Fi Direct session.

### Gaps
- I found no Windows 11 24H2/25H2 changes to `Windows.Devices.WiFiDirect` affecting band, channel, or width. Release notes were not searched exhaustively.

## 4. Device capabilities: Samsung Galaxy M35 (SM-M356B) and Intel BE200

### Takeaway
Samsung's official spec lists the M35 Wi-Fi as **802.11a/b/g/n/ac/ax, 2.4 + 5 GHz, HE80, MIMO, 1024-QAM**. That means Wi-Fi 6, 80 MHz, 2x2, a max PHY rate of 1201 Mbps (HE80 2SS MCS11, 0.8 µs GI), and no 6 GHz and no 160 MHz. The Intel BE200 is a Wi-Fi 7 2x2 card (2.4/5/6 GHz, up to 320 MHz, 5.8 Gbps). The phone is therefore the limiting end: HE80 2x2.

### Cited Findings
- Samsung India official spec (SM-M356B): "Wi-Fi 802.11a/b/g/n/ac/ax 2.4GHz+5GHz, HE80, MIMO, 1024-QAM; Wi-Fi Direct Yes; Bluetooth v5.3". — [Samsung.com Galaxy M35 5G specs](https://www.samsung.com/in/smartphones/galaxy-m/galaxy-m35-5g-dark-blue-128gb-sm-m356bdbbins/)
- GSMArena: "Wi-Fi 802.11 a/b/g/n/ac/6, dual-band". Some aggregators (91mobiles, mobiledokan) list Wi-Fi 6E / 6 GHz, which conflicts with Samsung's own "2.4GHz+5GHz". — [GSMArena M35](https://www.gsmarena.com/samsung_galaxy_m35-13015.php); contradicted by [91mobiles](https://www.91mobiles.com/samsung-galaxy-m35-price-in-india?ty=specs) (trust Samsung)
- Intel BE200: bands 2.4/5/6 GHz, 320 MHz max width, max speed 5.8 Gbps (4096-QAM). Per search-result summary of Intel's page, not a direct fetch. — [Intel Wi-Fi 7 BE200](https://www.intel.com/content/www/us/en/products/sku/230078/intel-wi-fi-7-be200.html)
- BE200 caveats from community and kernel sources: 6 GHz SoftAP/P2P-GO is regulatory-gated per country (a Linux DT patch has a bit enabling "VLP active scan, SoftAP and P2P-GO" in Japan). One forum report says a Windows 11 6 GHz hotspot actually stayed on 2.4 GHz (possible driver bug). — [LKML BE200 DT patch](https://lkml.indiana.edu/2605.1/09587.html); [bilibili post](https://www.bilibili.com/opus/1012921174375530502) (anecdotal)

### Inferences
- Standard PHY rates (802.11ax/ac tables, 0.8 µs GI): HE80 1SS MCS11 = 600 Mbps; HE80 2SS MCS9 = 961 Mbps; HE80 2SS MCS11 = 1201 Mbps; VHT80 1SS MCS9 = 433 Mbps; VHT80 2SS MCS9 = 867 Mbps.
- **The observed 616 Mbps of TCP payload exceeds the 600 Mbps PHY ceiling of any 1-stream 80 MHz link.** The P2P link therefore must be running 2 spatial streams, almost certainly HE (Wi-Fi 6) 2x2 at 80 MHz. This is consistent with Samsung's "HE80, MIMO" and the 2x2 BE200. 616 Mbps is about 51–64% of the 961–1201 Mbps HE80 2SS PHY rates, in line with the 50–65% TCP efficiency expectation in Microsoft's HCK doc. So yes: P2P negotiated a higher PHY than the STA's 433 Mbps (1SS VHT80). The STA's 433 Mbps reflects the home AP (likely 11ac or 1-stream, or a momentary rate reading), not the phone's limit.
- Raw-link headroom is about 77 MB/s and is already near the practical cap for HE80 2x2 (roughly 70–90 MB/s TCP). The 35–37 MB/s app-level speed (about 2x below raw) is an application/IO-pipeline bottleneck: storage writes, MediaStore/SAF, encryption, chunk size, or single-stream flow control. It is not a radio limit. Further radio-side gains are small unless the STA is disconnected (removing airtime contention) or a 160 MHz-capable phone is used.

### Gaps
- Samsung does not state 2x2 explicitly. "MIMO" is inferred to mean 2x2 (and the 616 Mbps measurement supports that).
- I could not directly fetch Intel's spec table to confirm BE200 P2P-specific limits (for example whether P2P GO/GC supports 160/320 MHz or MLO). I found no Intel doc on BE200 Wi-Fi Direct width limits.

## 5. Real-world Wi-Fi Direct throughput numbers and PC-as-GO vs phone-as-GO

### Takeaway
Published smartphone Wi-Fi Direct figures are sparse and mostly anecdotal. Quick Share phone↔PC typically reaches about 30–40 MB/s, phone↔phone Wi-Fi Direct about 55 MB/s. Our 77 MB/s raw and 35–37 MB/s app-level results are at or above those. I found no rigorous source showing that GO role by itself changes throughput. What matters is which side controls the channel, band, and width: the Android GO can be forced to 5 GHz, while a Windows WinRT GO cannot (it may land on 2.4 GHz).

### Cited Findings
- Android Authority (Quick Share for Windows over Wi-Fi Direct/hotspot): about 30–40 MB/s, versus 60–80 KB/s over Bluetooth. Secondary roundups cite about 30 MB/s for Quick Share versus about 15 MB/s for Phone Link. — [Android Authority](https://androidauthority.com/quick-share-for-windows-wifi-direct-3494451); [Lifehacker JP](https://www.lifehacker.jp/article/2604phone-link-quick-share-pc-not-going-back/)
- Community anecdotes: 72 MB/s on one Galaxy S23 Ultra → Galaxy Book 3 attempt versus 10–20 Mbps on another. A phone-to-phone comparison gave Wi-Fi Direct 54.71 MB/s versus Quick Share about 33 MB/s. Low reliability, setup-dependent. — [Samsung Community S23U thread](https://r2.community.samsung.com/t5/Galaxy-S/S23-Ultra-Pathetic-Data-transfer-speeds/td-p/13999829)
- INFOCOM 2021 (NSF PAR): smartphone 802.11ac is in practice limited to about 600 Mbps by phone hardware, and modern phone CPUs are not the bottleneck. (Older, 2021.) — [par.nsf.gov 10212393](https://par.nsf.gov//servlets/purl/10212393)
- Wi-Fi Alliance marketing figure "up to 250 Mbps" for Wi-Fi Direct is outdated, from the 802.11n era. — [Wi-Fi Alliance: How fast is Wi-Fi Direct?](https://www.wi-fi.org/ko/node/6480)
- Windows-as-GO via WinRT can land on 2.4 GHz with no API to force 5 GHz (developer report). — [MS Q&A](https://learn.microsoft.com/en-us/answers/questions/1599755/how-to-specify-wifidirect-band)

### Inferences
- Keep the phone as GO with `createGroup` + `setGroupOperatingBand(5GHZ)`, or `setGroupOperatingFrequency(STA freq)` for guaranteed SCC. This is the only topology where the app controls band and frequency on both ends.
- PC-as-GO only makes sense through the Mobile Hotspot API (band selectable, 24H2 TetheringOverStation). It loses P2P semantics and blocks other Wi-Fi Direct use, and with an HE80 2x2 phone it offers no PHY advantage.
- Priority for closing the gap between 35–37 MB/s app-level and 77 MB/s raw: a pipelined, multi-buffer IO path; larger socket buffers and chunks; parallel TCP streams; avoiding per-chunk fsync and SAF overhead; and checking for crypto or hash cost on the phone. Radio tuning has at most ~10–20% left on this hardware.

### Gaps
- No peer-reviewed 2024–2026 measurement of Wi-Fi Direct throughput for 11ax phones (1x1 vs 2x2, 80 vs 160 MHz) was found.
- No controlled study comparing PC-as-GO and phone-as-GO throughput on the same hardware was found.
- STA-concurrency penalty numbers for specific phones (SCC vs MCC) are not published. Only the Windows HCK ≤15% aggregate-degradation requirement (older doc) gives a reference bound.
