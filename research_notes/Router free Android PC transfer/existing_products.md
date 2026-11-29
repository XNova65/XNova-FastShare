# Existing products: wireless transports and speeds for router-free phone-to-PC / device-to-device transfer (as of Nov 2026)

Our reference point: our app gets about 35-37 MB/s at app level over Wi-Fi Direct (77 MB/s raw TCP) on a 1x1 802.11ac 433 Mbps phone link.

Method note: researched from about 20 web search and fetch calls on 2026-11-06. Several primary pages could not be fetched: Android Authority and MacRumors returned HTTP 403, and the context-mode fetcher was broken. For those, figures come from search snippets or from secondary coverage, and this is flagged where it applies. Many speed figures are anecdotal. No controlled, like-for-like cross-product benchmark was found.

## Google Quick Share (Android and the Windows app), formerly Nearby Share: mediums, how it chooses one, and speeds

### Takeaway
Quick Share runs on Google's Nearby Connections. Discovery uses BLE plus mDNS on the LAN. A connection starts on a slow medium (Bluetooth, around 60-80 KB/s) and is then "bandwidth-upgraded" to a Wi-Fi medium.

For Android to Windows with no shared network, the phone brings up an on-demand "DIRECT-xxxx" soft-AP and the PC joins it. Reports typically show 30-40 MB/s, with peaks reported at 90-110 MB/s. That puts typical Quick Share speeds in the same range as our 35-37 MB/s.

### Cited Findings
- **Discovery (LAN):** The receiver advertises mDNS service type `_FC9F5ED42C8A._tcp.` on an arbitrary TCP port. The instance name is 10 URL-safe base64 bytes, and TXT key `n` carries the endpoint info — [NearDrop PROTOCOL.md](https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md)
- **Discovery (BLE trigger):** Android doesn't advertise mDNS all the time. It waits for a BLE advertisement with service UUID `0xFE2C` and service-data prefix `fc 12 8e 01 42`. macOS can't send this because no API allows setting service data. A QR-code path (public key plus derived advertising token) bypasses the BLE trigger — [NearDrop PROTOCOL.md](https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md)
- **Medium negotiation:** Nearby Connections supports Wi-Fi LAN, Bluetooth, BLE and Wi-Fi Direct, among others. The server intersects the client's supported mediums with its own and may send a "bandwidth upgrade" packet carrying the chosen medium and its credentials. NearDrop's author writes that "it is still not clear how the actual medium switch occurs" and documents only the Wi-Fi LAN path — [NearDrop PROTOCOL.md](https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md)
- **Upgrade design:** Google's Nearby design docs and README say that once connected, peers "share a list of all supported mediums and attempt to upgrade to the one with the highest bandwidth (e.g. BT -> WiFi)". The Chromium mirror's platform matrix lists Wi-Fi Hotspot, Wi-Fi Direct and Wi-Fi Aware as mediums, supported on some platforms and not others. The Apple build supports only Wi-Fi LAN. The mirror README is dated April 2022 and may lag — [chromium.googlesource nearby-connections mirror](https://chromium.googlesource.com/external/github.com/google/nearby-connections/+/183aed7f6cc2bc86c4deac1037b9873b567b4a52/)
- **Security layer:** UKEY2 key exchange (ECDSA), then HKDF-SHA256. Data is encrypted with AES-256-CBC and authenticated with HMAC-SHA256, with per-direction sequence numbers. A 4-digit PIN is derived from the auth string. Android expects keep-alive frames every 10 s — [NearDrop PROTOCOL.md](https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md)
- **Strategies:** Google's Nearby Connections API offers Cluster (M-to-N, lowest bandwidth), Star (1-to-N, higher) and Point-to-Point (1-to-1, "highest possible throughput", suited to large files). Range is about 100 m. The public page does not say which mediums each strategy uses — [developers.google.com Strategies](https://developers.google.com/nearby/connections/strategies)
- **rquickshare (Linux/macOS, open source):** Its limitations say "Wi-Fi LAN only". Both devices must be on the same Wi-Fi with mDNS allowed. Bluetooth is used only to send the advertisement that makes Android expose its mDNS service. The README gives no speed figures — [rquickshare README](https://github.com/Martichou/rquickshare)
- **Quick Share for Windows with no shared Wi-Fi (Oct 2024):**
  - Mishaal Rahman (Android Authority) found the PC must have Wi-Fi turned on but needn't be connected to a network.
  - The transfer started over Bluetooth at about 60-80 KB/s. It rose to 30-40 MB/s once the phones disconnected from home Wi-Fi and created a hotspot named "DIRECT-XXXXX".
  - Google's support page still says a shared network is needed for best speed.
  - Sources: [Android Authority](https://androidauthority.com/quick-share-for-windows-wifi-direct-3494451) (403 when fetched; quotes taken from the search snippet); [WinFuture, 28 Oct 2024](https://winfuture.de/news,146311.html)
- **WinFuture's account of the same report:**
  - Bluetooth alone gives about 60-80 KB/s. With the on-demand hotspot it is typically 30-40 MB/s, with peaks of 90-110 MB/s.
  - The flow is: the connection is set up over Bluetooth, the phone activates a hotspot automatically, and Windows joins it over Wi-Fi.
  - Rahman's sources said Google's Nearby library "does not yet support Wi-Fi Direct on Windows". So the "DIRECT-" SSID looks like a Wi-Fi Direct group owner (or a hotspot named that way) that Windows joins as an ordinary STA client.
  - WinFuture did no testing of its own, and no devices or Wi-Fi standards were named.
  - Source: [WinFuture](https://winfuture.de/news,146311.html)
- **Phone disconnects from Wi-Fi:** In Rahman's test, the phones disconnected from the home Wi-Fi during the transfer. So on that path the phone does *not* stay on its normal Wi-Fi. — [Android Authority via search snippet](https://androidauthority.com/quick-share-for-windows-wifi-direct-3494451)
- **Quick Share vs Phone Link:** MakeUseOf/Lifehacker JP (2026) report Quick Share at about 30 MB/s under ideal conditions, against about 15 MB/s for Phone Link — [Lifehacker JP](https://www.lifehacker.jp/article/2604phone-link-quick-share-pc-not-going-back/); [MakeUseOf repost](https://www.pulse.bot/consumer-tech/news/i-replaced-phone-link-with-google-quick-share-on-my-pc-and-im-not-going-back-36d19cf7-cd14-4827-abfb-7bfbabc00a92)
- **Android to Android (informal, one user):** A 1.21 GB file reached about 33 MB/s with Quick Share, against 54.71 MB/s with plain Wi-Fi Direct — reported in search results ([Speed of Quick Share aggregator](https://api-legacy.ingeniusprep.com/speed-of-quick-share)). Weak source, single test.

### Inferences
- On Windows, Quick Share's router-free path is effectively: BLE discovery → Bluetooth or BLE control channel → phone becomes a soft-AP / Wi-Fi Direct group owner → PC joins it as a legacy client → TCP over that link. The phone drops its infrastructure Wi-Fi to do this, which matches the single-radio, single-channel constraint on most phones.
- A typical 30-40 MB/s means our 35-37 MB/s is already at Quick Share parity. Quick Share's reported 90-110 MB/s peaks most likely come from 2x2 Wi-Fi 6 or 6E phones and PCs, not 1x1 11ac.
- The `AWDL = 13` medium and its `AwdlCredentials` message (cited below) suggest Google's Nearby stack has an AWDL medium, presumably for its Apple-platform builds. This is inference from the enum only. No code using it was examined.
- The `WifiDirectCredentials` message carries an SSID, a passphrase, a frequency and the group owner's IPv6 link-local address. So Quick Share's Wi-Fi Direct upgrade can be joined as a legacy client: the peer connects to the group owner's SSID with a passphrase, with no P2P negotiation. That fits Windows clients that join a "DIRECT-xx" SSID.

### Cited Findings (verified 2026-11-07 from the NearDrop protobuf, which mirrors Google's `connections_enums.proto`)
- **Medium enum:** `UNKNOWN_MEDIUM=0, MDNS=1 (deprecated), BLUETOOTH=2, WIFI_HOTSPOT=3, BLE=4, WIFI_LAN=5, WIFI_AWARE=6, NFC=7, WIFI_DIRECT=8, WEB_RTC=9, BLE_L2CAP=10, USB=11, WEB_RTC_NON_CELLULAR=12, AWDL=13`. The `BandwidthUpgradeNegotiation` frame carries `repeated Medium supported_medium`, with the comment "mediums this device supports upgrading to… filtered by both the strategy and this device's individual limitations" — [NearDrop offline_wire_formats.proto](https://github.com/grishka/NearDrop/blob/master/NearbyShare/ProtobufSource/offline_wire_formats.proto)
- **Upgrade credentials sent in the upgrade path frame:**
  - `WifiHotspotCredentials{ssid, password, port, gateway (default 0.0.0.0), frequency ("band or frequency", default -1)}`
  - `WifiLanSocket{ip_address, wifi_port}`
  - `WifiAwareCredentials{service_id, service_info, password}`
  - `WifiDirectCredentials{ssid, password, port, frequency, gateway, ip_v6_address}`. The `ip_v6_address` comment reads "The GO should listen on both IPv4 and IPv6 addresses".
  - `WebRtcCredentials{peer_id, location_hint}`
  - `AwdlCredentials{service_name, service_type, password}`
  - Source: [same proto](https://github.com/grishka/NearDrop/blob/master/NearbyShare/ProtobufSource/offline_wire_formats.proto)

### Gaps
- No official Google documentation of the Windows medium-selection order (Wi-Fi LAN vs hotspot vs Wi-Fi Direct vs Wi-Fi Aware) was found.
- No confirmation was found of whether Quick Share on Android to Android now prefers Wi-Fi Aware over Wi-Fi Direct or hotspot in 2026.
- No controlled benchmark was found with named devices, file size and Wi-Fi generation for Quick Share Windows. The 90-110 MB/s peak is second-hand.
- It is unclear whether the PC keeps its own Wi-Fi association during the transfer. Rahman's test PC had no network to begin with.

## Samsung Quick Share (incl. Windows app) and Microsoft Phone Link: transports and speeds

### Takeaway
Samsung's Quick Share for Windows has been available on some non-Samsung PCs since mid-2023, but only with Intel Wi-Fi and Bluetooth cards. That points to vendor-driver P2P features, but Samsung does not publish the transport or any speeds.

Phone Link's file drag-and-drop requires phone and PC on the **same Wi-Fi network** (Samsung phones only). It is capped at 512 MB per file and 100 files, and is reported at about 15 MB/s. It is not a router-free solution.

### Cited Findings
- **Samsung Windows app on non-Samsung PCs:** Quick Share for Windows was extended to non-Samsung PCs in July 2023, but "will only work if your Windows PC is running Intel WiFi and Bluetooth cards" — [SamMobile](https://sammobile.com/news/samsung-quick-share-available-non-samsung-windows-devices); [PhoneArena](https://www.phonearena.com/news/samsung-quick-share-non-samsung-pcs-laptops_id148702)
- **Speeds:** Samsung's site says only that "actual speed may vary depending on device, network condition and user environment". No number is given — [Samsung Quick Share page](https://www.samsung.com/bd/apps/quick-share/)
- **Phone Link drag-and-drop requirements:**
  - Phone and PC must be on the same Wi-Fi network, and the phone must be a Samsung device with Link to Windows 1.0.52.30 or later.
  - Limits are up to 100 files at a time and 512 MB maximum per file. Folders are not supported.
  - Phone-to-PC sending works only from Gallery or Samsung My Files. Minimizing Phone Link cancels the transfer.
  - Source: [Microsoft Support](https://support.microsoft.com/en-hk/help/4539582); [Microsoft Support (Link to Windows)](https://support.microsoft.com/de-de/windows/apps/phonelink/file-drag-drop-in-link-to-windows-pre-installed)
- **Phone Link speed:** About 15 MB/s "under ideal conditions" on the author's network, against about 30 MB/s for Quick Share — [Lifehacker JP / MakeUseOf, 2026](https://www.lifehacker.jp/article/2604phone-link-quick-share-pc-not-going-back/)

### Inferences
- Samsung's Intel-only requirement suggests the Windows app relies on Intel-specific Wi-Fi P2P or driver capabilities, perhaps Intel's connectivity stack. This is inference only.
- Since late 2024, Samsung phones' "Quick Share" also interoperates with Google's Quick Share (the 2024 merger). So Samsung-to-Windows transfers can use Google's Windows app and its hotspot path.

### Gaps
- No source describes the Samsung Windows app's data path (Wi-Fi Direct vs LAN vs hotspot) or gives measured speeds.
- No primary Microsoft description of Phone Link's transport was found. It is presumably LAN, given the same-network requirement.

## LocalSend: protocol, router-free use, speeds

### Takeaway
LocalSend is HTTP(S) REST over a shared IP network, with multicast/HTTP discovery. It has no built-in P2P radio mode. "Without a router" works only if one device runs a hotspot and the other joins it, which the user sets up by hand.

Reported speeds: about 8-22 MB/s on typical home Wi-Fi, about 24-42 MB/s on mixed-OS pairs, and about 30 MB/s laptop to phone over a phone hotspot. All of these are anecdotal.

### Cited Findings
- **README tuning advice:** use a 5 GHz network and turn encryption off on both devices for more throughput. Implication: the TLS/HTTPS path costs measurable throughput — as quoted in search results summarising the LocalSend README ([LocalSend article, botmonster](https://botmonster.com/self-hosting/localsend-airdrop-alternative-local-file-transfer/))
- **Hotspot use:** With one device on the other's hotspot, transfers are direct. One laptop-to-phone test came in at about 30 MB/s — [botmonster](https://botmonster.com/self-hosting/localsend-airdrop-alternative-local-file-transfer/)
- **Home Wi-Fi:** 847 MB in 38 s, about 22 MB/s. Reports cluster at 8-20 MB/s on decent Wi-Fi — [DEV Community](https://dev.to/jtorchia/localsend-i-installed-it-across-my-entire-stack-and-it-replaced-airdrop-but-theres-a-tradeoff-1dcf)
- **Cross-platform comparison:** LocalSend averaged 24-42 MB/s across mixed-OS pairs. Laptop-to-laptop pairs were faster, and phones were the bottleneck — [DEV Community comparison](https://dev.to/michael_sun_18a5c4c96768d/localsend-vs-airdrop-vs-snapdrop-vs-pixeldrop-100-files-cross-platform-transfer-real-world-speed-2fc4)

### Inferences
- LocalSend in hotspot mode is about as fast as Quick Share's auto-hotspot (about 30 MB/s), but it needs manual hotspot setup and the phone loses its upstream Wi-Fi.
- Our app (35-37 MB/s, automatic Wi-Fi Direct) beats LocalSend's typical numbers, especially on its HTTPS-on default.

### Gaps
- Verified 2026-11-07 against the [LocalSend Protocol v2.2 spec](https://github.com/localsend/protocol/blob/main/README.md):
  - Default multicast UDP is 224.0.0.167:53317. The spec says the 224.0.0.0/24 group was chosen "because some Android devices reject any other multicast group". HTTP(S) runs on TCP 53317.
  - The announcement JSON includes `protocol: "http"|"https"`.
  - If multicast fails, "legacy" HTTP discovery POSTs `/api/localsend/v2/register` to every local IP.
  - Files are sent through an HTTP upload API, with a metadata-only "prepare" step first.
  - The spec defines no radio or P2P layer, so LocalSend always needs an existing shared IP network such as a LAN or a hotspot.
- No controlled LocalSend hotspot benchmark with named hardware was found.

## Xiaomi HyperConnect / Xiaomi Share / Interconnectivity, Huawei Share (PC), OPPO/OnePlus O+ Connect, Intel Unison: transports and speeds

### Takeaway
The OEM ecosystems all use BLE or Bluetooth discovery plus a Wi-Fi P2P (Wi-Fi Direct) data channel. Official claims run from about 20 MB/s (Xiaomi Share, phone to phone) to "up to 80 MB/s" (Huawei Share Engine).

No credible measured phone-to-Windows numbers exist for any of them. Intel Unison was shut down in June 2025.

### Cited Findings
- **Xiaomi Share (official FAQ):** Bluetooth for discovery, Wi-Fi Direct for transfer, "approximately 20 MB/s", depending on model and Wi-Fi — [Xiaomi FAQ](https://www.mi.com/global/support/faq/details/KA-717266/)
- **Xiaomi/OPPO/vivo P2P alliance:** Mobile World Live reported "20 Mb/s" average for the cross-OEM P2P system, a unit conflict with Xiaomi's 20 MB/s — [Mobile World Live](https://mobileworldlive.com/?p=265437)
- **HyperConnect / HyperOS:** HyperConnect links Xiaomi phones to Windows PCs. It needs the same Xiaomi account, Bluetooth and Wi-Fi on, and Xiaomi Interconnectivity services. Xiaomi claims "data transfer speed +33%" with no baseline — [Xiaomi HyperOS page](https://mi.com/ae/hyperos)
- **Huawei Share Engine:** Bluetooth for discovery and authentication, then a peer-to-peer Wi-Fi channel. Up to 80 MB/s "when device and environment permit". A Chinese-site version says "over 80 Mbps", another unit conflict — [Huawei Developer Share Kit](https://developer.huawei.com/consumer/en/share-kit)
- **Huawei Share on PC:** Huawei's support mentions "Wi-Fi P2P" pairing failures during phone-PC channel setup. It also warns that infrastructure Wi-Fi gets slow or patchy after OneHop use with a PC, which suggests P2P and STA sharing the radio — [Huawei support: Wi-Fi slow after OneHop](https://consumer.huawei.com/en/support/content/en-us00766384); [Huawei Share on PC](https://consumer.huawei.com/sg/support/content/en-gb15894553)
- **OPPO/OnePlus O+ Connect:**
  - Coolmuster, a third-party vendor, claims up to 100 MB/s over Wi-Fi Direct, and says both devices need Wi-Fi on but not the same network. This is unverified promotional content.
  - One user review describes an 8+ GB file going from a OnePlus 13 to an iPad in under 20 minutes, about 7 MB/s.
  - Sources: [Coolmuster](https://www.coolmuster.com/android/oppo-file-transfer.html); [mwm.ai app review](https://mwm.ai/apps/o-connect/6636520579); [MakeTechEasier](https://maketecheasier.com/o-connect-transfer-files-between-android-iphone-windows-mac)
- **Intel Unison:** Discontinued, with end of service on June 30, 2025 per Dell and HP; Wikipedia says June 3. Some Lenovo devices kept it running longer, and Lenovo Smart Connect is the replacement — [Tom's Hardware](https://www.tomshardware.com/software/intel-discontinues-unison-app-for-connecting-pcs-and-smartphones); [Windows Latest](https://www.windowslatest.com/2025/07/02/intel-unison-stops-working-on-windows-11-android-iphone-users-now-have-one-less-choice)

### Inferences
- OEM "Wi-Fi Direct ~20 MB/s" claims sit below our 35-37 MB/s. Huawei's 80 MB/s is a best-case ceiling with no stated conditions.

### Gaps
- No measured phone-to-Windows speeds were found for HyperConnect, Huawei Share PC or O+ Connect.
- Whether these PC apps keep the PC on its normal Wi-Fi during transfer (concurrent STA plus P2P) is undocumented.
- Unison's transport and speeds were not researched further because it is discontinued.

## Apple AirDrop / AWDL: how it works and real-world throughput

### Takeaway
AirDrop uses BLE for discovery and a peer-to-peer Wi-Fi link for data. That link was historically Apple's proprietary AWDL, which channel-hops so the device stays on its infrastructure Wi-Fi. EU rules pushed iOS/iPadOS 26 to add Wi-Fi Aware.

Real-world AirDrop throughput is roughly 25-50 MB/s phone-involved, with reports up to about 70-80 MB/s Mac-to-Mac. An unconfirmed June 2026 report claims iOS 27 to iOS 27 reaches about 85 MB/s.

### Cited Findings
- **Transport:**
  - Bluetooth for discovery, peer-to-peer Wi-Fi for transfer, historically AWDL.
  - EU specification decisions require Apple to adopt Wi-Fi Aware and deprecate AWDL. Wi-Fi Aware arrived in iOS/iPadOS 26.
  - Wi-Fi Aware is supported on iPhone 12 and later, but macOS 26 is not on Apple's Wi-Fi Aware list.
  - Source: [Ars Technica, 21 Nov 2025](https://hn.jakechampion.name/reader/https://arstechnica.com/gadgets/2025/11/the-eu-made-apple-adopt-new-wi-fi-standards-and-now-android-can-support-airdrop)
- **AWDL side effects:** AWDL causes infrastructure Wi-Fi latency spikes (2025 research), and there are Apple forum reports of throughput degradation on macOS betas — [The Register, Oct 2025](https://www.theregister.com/2025/10/23/apple_airdrop_awdl_latency_research/); [Apple Developer Forums](https://developer.apple.com/forums/thread/847171)
- **AWDL protocol research:** Reverse engineered in "One Billion Apples' Secret Sauce" (MobiCom '18) by Stute et al., TU Darmstadt / SEEMOO, which produced the OpenDrop/OWL implementations. The full throughput numbers could not be retrieved — [arXiv 1808.03156](https://arxiv.org/abs/1808.03156v1)
- **Measured speeds (anecdotal):**
  - About 36 MB/s iPhone XR to MacBook Pro, and about 31 MB/s iPhone 11 to iPhone XR (blog).
  - About 49 MB/s on a 28 GB transfer (MacRumors user, iPhone 14 Pro Max to 2021 16" MBP thread; page 403'd, figure from search snippet).
  - About 68-78 MB/s between Apple devices in a cross-platform comparison.
  - Sources: [MacRumors thread](https://forums.macrumors.com/threads/file-transfer-speed-tests-between-the-iphone-14-pro-max-and-2021-16-mbp-usb-vs-airdrop.2361180); [DEV Community comparison](https://dev.to/michael_sun_18a5c4c96768d/localsend-vs-airdrop-vs-snapdrop-vs-pixeldrop-100-files-cross-platform-transfer-real-world-speed-2fc4)
- **Older, much lower figures:** Golem measured an average of 3.7 MB/s at 2 m against a theoretical 18 MB/s. This is an early-generation result — [dewiki AirDrop](https://dewiki.de/Lexikon/AirDrop)
- **iOS 27 claim (June 2026):**
  - A 3.5 GB video took 41 s iOS 27 to iOS 27 (85.37 MB/s / 683 Mbps), against 2 min 11 s iOS 27 to iOS 26 (26.72 MB/s).
  - The source is a video by an unofficial X account. The reason is unknown and Wi-Fi Aware is not mentioned.
  - Source: [securityonline.info, 12 Jun 2026](https://securityonline.info/ios-27-airdrop-speed-increase/)

### Inferences
- AWDL's main advantage over Android Wi-Fi Direct and hotspot approaches is that the device stays on its infrastructure Wi-Fi by time-slicing channels. The cost is latency spikes and some throughput loss.
- Typical AirDrop phone-involved speeds (about 30-50 MB/s) are comparable to our 35-37 MB/s. The unconfirmed iOS 27 figure (about 85 MB/s) would roughly match our raw TCP ceiling only on newer, multi-stream hardware.

### Gaps
- No controlled AWDL benchmark with named radios or channel widths was retrieved.
- The iOS 27 speed claim is unverified by Apple or independent testers.
- It is unclear whether iOS 26/27 AirDrop between Apple devices now uses Wi-Fi Aware or still uses AWDL.

## 2025-2026 news: Quick Share and AirDrop interoperability, Wi-Fi Aware

### Takeaway
On Nov 20, 2025 Google shipped two-way Quick Share and AirDrop interoperability on the Pixel 10. The interoperability layer is written in Rust and uses a direct peer-to-peer connection with no servers. It works with AirDrop's "Everyone for 10 minutes" mode and a receiver accept prompt. Apple was not involved.

Press attributes the feasibility to iOS 26's Wi-Fi Aware, but Google's post does not name the radio transport. Support expanded to the Pixel 9 in Feb 2026.

### Cited Findings
- **Google security blog (Nov 20, 2025):**
  - "Direct and peer-to-peer", with no server routing. The interoperability layer is written in Rust.
  - Works with "Everyone for 10 minutes". Google would like to work with Apple on "Contacts Only".
  - The recipient must approve each file.
  - NetSPI pentest found it secure and "notably stronger" than other implementations.
  - The post does **not** name Wi-Fi Aware, AWDL or BLE.
  - Source: [Google blog](https://blog.google/security/android-quick-share-support-for-airdrop-security/)
- **Ars Technica:** Ties feasibility to EU-mandated Wi-Fi Aware in iOS 26 replacing AWDL. Android has had Wi-Fi Aware since 8.0. Initially Pixel 10 only. Macs are likely not supported because macOS 26 lacks Wi-Fi Aware. Google confirmed to The Verge that Apple wasn't involved — [Ars Technica](https://hn.jakechampion.name/reader/https://arstechnica.com/gadgets/2025/11/the-eu-made-apple-adopt-new-wi-fi-standards-and-now-android-can-support-airdrop)
- **Conflicting press on the transport:** Some outlets said Wi-Fi Direct, others Wi-Fi Aware. Google has not confirmed which — [9to5Google](https://9to5google.com/2025/11/20/android-quick-share-airdrop-pixel-10/); [Android Authority](https://www.androidauthority.com/quick-share-works-with-airdrop-3618023)
- **Pixel 9 expansion:** Announced February 2026 — [Privacy Guides, 24 Feb 2026](https://www.privacyguides.org/news/2026/02/24/google-expands-quick-shares-airdrop-support-to-pixel-9-series/)
- **Wi-Fi Aware API for third-party apps:** Apple's WWDC25 opened a Wi-Fi Aware API on iOS 26 for discovering and connecting to nearby devices without internet — [Beebom](https://gadgets.beebom.com/news/ios-26-wi-fi-aware-feature-to-allow-apple-airdrop-alternative-iphone); [iPhoneSoft](https://iphonesoft.fr/2025/06/21/ios-26-creer-alternatives-airdrop-wifi-aware)

### Inferences
- Wi-Fi Aware (NAN) is now the cross-vendor P2P link on phones: Android 8+ and iOS 26+. Windows has no general NAN support for third-party apps, which is likely why Quick Share for Windows falls back to a phone-hosted "DIRECT-" soft-AP.
- For an Android-to-Windows app, Wi-Fi Direct (Windows WiFiDirect API) or phone hotspot remain the only router-free options. That matches what Quick Share does.

### Gaps
- No primary source (Google code, docs or packet capture) confirms the radio transport of Quick Share-AirDrop interop.
- No speed measurements of Pixel-to-iPhone transfers were found.
- No 2025-2026 source was found on Quick Share Android-to-Android adopting Wi-Fi Aware as a bandwidth-upgrade medium.
