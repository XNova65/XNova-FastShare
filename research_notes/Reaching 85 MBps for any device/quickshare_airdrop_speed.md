# How Quick Share (Google/Samsung/Windows) and AirDrop reach high transfer speed, including for non-contacts

Research date: 2026-11-29. Labels used: **[MEASURED]** = a timed test by a named tester; **[CLAIM]** = vendor or unverified-site claim; **[CODE]** = read directly from source code; **[INFERENCE]** = my reasoning, not sourced; **[UNVERIFIED]** = from memory or a source I could not re-open this session.

Primary code evidence: shallow clone of github.com/google/nearby at commit `a2ba4a485152f4ea648e56ab09d4a1a27311487b` (2026-11-26). This is the cross-platform C++ library used by Quick Share for Windows (and ChromeOS-style clients). Google's Android GMS Quick Share is closed source, so Android behavior is inferred from this library plus the comments in it that mention Android.

---

## 1. Google Quick Share / Nearby Connections: link order, upgrade timing, contacts vs Everyone

### Takeaway
Quick Share starts on Bluetooth/BLE, and the receiver asks for a Wi-Fi "bandwidth upgrade" **at the moment the user taps Accept**, and only if the files total 1 MB or more. The comment in the code says the upgrade is done "regardless of advertising visibility", so a stranger in "Everyone" mode gets the same fast medium as a contact. The upgrade order is AWDL > WIFI_LAN > WIFI_AWARE > WIFI_DIRECT > WIFI_HOTSPOT > WEB_RTC > BLUETOOTH.

### Cited Findings
- [CODE] When the receiver accepts, `IncomingShareSession::AcceptTransfer` writes the `ConnectionResponseFrame::ACCEPT` frame and then calls `TryUpgradeBandwidth()`. The comment there reads: *"Upgrade bandwidth regardless of advertising visibility because either the system or the user has verified the sender's identity; the stable identifiers potentially exposed by performing a bandwidth upgrade are no longer a concern."* The log line is "Upgrade bandwidth when sending accept." — [google/nearby sharing/incoming_share_session.cc ~L300-340](https://github.com/google/nearby/blob/main/sharing/incoming_share_session.cc)
- [CODE] `TryUpgradeBandwidth()` runs only once per session, and only if `GetTotalAttachmentsSize() >= kAttachmentsSizeThresholdOverHighQualityMedium`. In `sharing/constants.h` that constant is `1000000` (1 MB). Smaller shares stay on Bluetooth. — [incoming_share_session.cc ~L478](https://github.com/google/nearby/blob/main/sharing/incoming_share_session.cc), [sharing/constants.h L55](https://github.com/google/nearby/blob/main/sharing/constants.h)
- [CODE] `TryUpgradeBandwidth` is called from one place only: the receiver's accept path. The sender never starts an upgrade in `sharing/`. Advertising uses `auto_upgrade_bandwidth = false`, with the comment *"Nearby Sharing manually controls Wi-Fi/Bluetooth upgrade. Frequent Bluetooth connection drops were observed during upgrades for Bluetooth transfers. Android has similar logic to handle upgrades, please check b/161880863."* — [sharing/nearby_connections_manager_impl.cc ~L195-245](https://github.com/google/nearby/blob/main/sharing/nearby_connections_manager_impl.cc)
- [CODE] `NearbyConnectionsManagerImpl::UpgradeBandwidth` returns early unless the `kEnableMediumWifiLan` or `kEnableMediumWebRtc` flag is on. Its comment says *"The only bandwidth upgrade mediums at this point are WebRTC and WifiLan"*, which is a stale comment given the handlers listed below. It then calls `InitiateBandwidthUpgrade(kServiceId, endpoint_id)`. — [nearby_connections_manager_impl.cc ~L667](https://github.com/google/nearby/blob/main/sharing/nearby_connections_manager_impl.cc)
- [CODE] Upgrade medium preference comes from `BooleanMediumSelector::GetMediums()`, commented *"Mediums are sorted in order of decreasing preference"*. The order is `AWDL, WIFI_LAN, WIFI_AWARE_R4, WIFI_DIRECT, WIFI_HOTSPOT, WEB_RTC / WEB_RTC_NON_CELLULAR, BLUETOOTH, BLE`. AWDL comes first because it *"works on Apple devices only for now… most preferred medium for Apple devices"*. — [connections/medium_selector.h](https://github.com/google/nearby/blob/main/connections/medium_selector.h)
- [CODE] `BwuManager::ChooseBestUpgradeMedium` removes unavailable mediums, then takes the first medium that both sides support on the first upgrade. Once upgraded, it will not switch to a different medium. — [connections/implementation/bwu_manager.cc](https://github.com/google/nearby/blob/main/connections/implementation/bwu_manager.cc)
- [CODE] `InitBwuHandlers()` registers handlers for AWDL, WIFI_HOTSPOT, WIFI_DIRECT, WIFI_LAN, WIFI_AWARE_R4 (only if the `kEnableWifiAware` flag is on), WEB_RTC and BLUETOOTH. The repo has a full `connections/implementation/mediums/awdl/` directory (awdl_bwu_handler.cc, awdl_endpoint_channel.cc, …). — [bwu_manager.cc L152-200](https://github.com/google/nearby/blob/main/connections/implementation/bwu_manager.cc)
- [CODE] Wi-Fi Aware availability depends on the roles: an Apple local device with an Android remote cannot host the publisher when dynamic role switching is enabled (`StripOutUnavailableMediums`). — [bwu_manager.cc ~L1700-1730](https://github.com/google/nearby/blob/main/connections/implementation/bwu_manager.cc)
- [CODE] The Wi-Fi Direct BWU handler reads a `frequency` field from the upgrade-path credentials, so the group owner tells the client which channel to join. This skips a channel scan. — [mediums/wifi_direct/wifi_direct_bwu_handler.cc L156](https://github.com/google/nearby/blob/main/connections/implementation/mediums/wifi_direct/wifi_direct_bwu_handler.cc)
- [CODE] `sharing/transfer_manager.cc` treats WifiLan, WifiAware, WifiDirect, WifiHotspot, WebRtc and AWDL as "high quality" mediums. — [sharing/transfer_manager.cc L35](https://github.com/google/nearby/blob/main/sharing/transfer_manager.cc)

### Inferences
- [INFERENCE] Order of events for a stranger: BLE discovery → Bluetooth (or BLE L2CAP) connection → UKEY2 handshake → Introduction frame with the file list → receiver sees the prompt → user taps Accept → ACCEPT frame **plus** a BWU request → the Wi-Fi link comes up (a few seconds) → payloads move over Wi-Fi. The time to set up the fast link therefore lands **after** the tap, and the bytes that flow before it (the first seconds of payload) go over Bluetooth.
- [INFERENCE] Contacts and Everyone modes reach the same fast medium. The visibility mode changes who can discover and connect, but the upgrade code does not check visibility. The comment says that upgrading before Accept was avoided for privacy: the upgrade exposes stable identifiers such as MAC addresses and hostnames.
- [INFERENCE] For an open-source app, the fix is to start bringing up the fast link (Wi-Fi Direct group or hotspot creation, or a LAN check) **while the accept prompt is showing**, and to send the first payload bytes over that link the moment the user taps Accept. Quick Share deliberately does not do this, for privacy. A cheaper option is to prepare the group owner (create the group and gather credentials) in parallel and send credentials only after Accept.

### Gaps
- The Android (GMS) Quick Share source is closed, so its upgrade order and the flags on real phones (for example, whether Wi-Fi Aware is enabled on Pixel and Galaxy) cannot be confirmed from code.
- Flag values (`kEnableMediumWifiLan`, `kEnableWifiAware`) are set by the server, so the order actually in use for any given device pair may differ from the code default.

---

## 2. AirDrop: AWDL mechanics, channels, the iOS 26/27 "faster AirDrop", contacts vs Everyone

### Takeaway
AirDrop finds peers over BLE, then uses peer-to-peer Wi-Fi (AWDL) for both the identity exchange and the data. After the TLS connection and the Accept, the data path is the same whether the sender is a contact or a stranger. Apple claims iOS 27 makes AirDrop "up to 80% faster". The only timed MB/s figure behind the "~85 MB/s" number is one beta test with a 3.5 GB video: 41 s between two iOS 27 devices, versus 2 min 11 s from iOS 27 to iOS 26. Apple credits the iPhone 17's N1 chip (Wi-Fi 7) for the gain. One independent test from Mac to iPhone saw only about 5%.

### Cited Findings
- [CLAIM, Apple] How AirDrop works: the sender broadcasts a BLE signal with a short identity hash. Receivers answer over **peer-to-peer Wi-Fi**. In Contacts Only mode a receiver answers only if the hash matches one of its contacts. *"In Everyone mode, the same overall process is used. However, the receiving device responds even if there is no match."* Next comes a TLS connection that exchanges iCloud identity certificates, and then the receiver is asked to accept. — [Apple Platform Security: AirDrop security](https://support.apple.com/guide/security/airdrop-security-sec2261183f4/web)
- [CLAIM, Apple] *"iPhone 17 introduces N1, a new Apple-designed wireless networking chip that enables Wi-Fi 7, Bluetooth 6, and Thread… N1 improves the overall performance and reliability of features like Personal Hotspot and AirDrop."* (Sept 2025) — [Apple Newsroom, iPhone 17](https://www.apple.com/newsroom/2025/09/apple-debuts-iphone-17/)
- [CLAIM, Apple, WWDC June 2026] iOS 27 AirDrop is "up to 80% faster than iOS 26". According to the search summary of Apple's footnote, the test was a 30 MB photo with no Wi-Fi network available, on an iPhone 16 Plus. I could not open the MacObserver page (HTTP 403) to confirm the footnote word for word. — [MacObserver, iOS 27 claims explained](https://www.macobserver.com/tips/round-ups/ios-27-performance-claims-explained/)
- [MEASURED, beta, June 2026] YouTuber Tim Schofield / X account @TheAppleDesign sent a 3.5 GB, 7.5-minute video. iOS 27 → iOS 26 device took 2 min 11 s; iOS 27 → iOS 27 took 41 s (a 69% cut in time). Devices, distance and band were not stated in what I read. — [gagadget, 2026-06-11](https://gagadget.com/en/714503-apple-promised-80-faster-airdrop-in-ios-27-real-world-tests-say-69/); [iPhoneSoft, 2026-06-11](https://iphonesoft.fr/2026/06/11/ios-27-airdrop-80pourcent-plus-rapide-premiers-tests)
- [DERIVED from that test] Securityonline turned it into **26.72 MB/s (213.74 Mbps)** for the mixed-version pair and **85.37 MB/s (682.93 Mbps)** for iOS 27 ↔ iOS 27, which it calls "roughly 3.2× / 220%". **This single beta test is where the "~85 MB/s AirDrop iOS 27" figure comes from.** It is a measurement by one creator, not an Apple figure, and its conditions are unknown. — [Securityonline](https://securityonline.info/ios-27-airdrop-speed-increase/)
- [MEASURED, Tom's Guide, 2026-06-21] Two iPhone 17 phones (iOS 26 vs the iOS 27 developer beta), receiving from a MacBook Pro, average of 3 passes. A 6.74 GB MP4 took 5:39 on iOS 26 and 5:22 on iOS 27, about 5% faster, which works out to about 20-21 MB/s. — [Tom's Guide](https://www.tomsguide.com/phones/iphones/apple-says-ios-27-runs-much-smoother-than-ios-26-we-put-it-to-the-test)
- [CLAIM, low confidence] One site claims 125 MB/s on iOS 27 versus 85 MB/s on iOS 26, and a QUIC-based protocol. I could not verify either; treat as unreliable. — [denvermobileappdeveloper.com](https://denvermobileappdeveloper.com/tech-news/10-ios-27-performance-improvements-youll-actually-notice)
- [MEASURED, hobby project] A reverse-engineered AWDL implementation (MediaTek, Mac ↔ iPhone on iOS 27) reached 13.5 MB/s (149 MB in 11 s) after fixing the "iOS 27 peer handshake". This suggests iOS 27 changed details of the AWDL handshake. — [Dino-VN/MtkWireless PR #5](https://github.com/Dino-VN/MtkWireless/pull/5)
- [CLAIM, Android Authority, 2025-11-23] The EU DMA requires Apple to support Wi-Fi Aware 4.0 in iOS 26 for third-party proximity sharing, "on top of its existing proprietary … AWDL that powers AirDrop". In other words, AirDrop itself still runs on AWDL. — [Android Authority](https://www.androidauthority.com/amazed-concerned-google-bold-pixel-airdrop-move-3618462/)
- [UNVERIFIED, from memory of Stute et al., MobiCom 2018 "One Billion Apples' Secret Sauce"; OWL] AWDL hops between channels using 16-TU availability windows. Its usual channels are 6 (2.4 GHz) and 44 and 149 (5 GHz), with data on channel 149 at 80 MHz. The OWL open implementation achieved lower throughput than native Apple devices. I could not re-open the paper this session (the arXiv ID I tried was wrong). Check the numbers in the paper or [seemoo-lab/owl](https://github.com/seemoo-lab/owl) before citing.

### Inferences
- [INFERENCE] 85 MB/s ≈ 683 Mbps of application throughput. That is plausible on a 2×2 5 GHz 80 MHz link (802.11ax PHY up to 1201 Mbps), so it does **not** prove that 160 MHz or 6 GHz was used. The jump from about 27 to about 85 MB/s appearing only when both phones run iOS 27 points to a protocol or negotiation change: a wider channel, a better rate or aggregation, or less channel hopping during transfer. Apple has not published which.
- [INFERENCE] Because Apple's security flow puts the TLS and identity exchange before the accept prompt, and does not mention a different data path for contacts, AirDrop to "Everyone for 10 minutes" should run at the same link speed after Accept. No source measured this side by side.
- [INFERENCE] AirDrop's speed edge over Quick Share comes partly from the fact that the P2P Wi-Fi link (AWDL) is **already up during discovery**: the receiver answers over AWDL, not Bluetooth. So there is no Bluetooth-to-Wi-Fi upgrade wait after Accept.

### Gaps
- No Apple document says whether AWDL in iOS 26/27 uses 160 MHz, 6 GHz or Wi-Fi 7 MLO. No packet-capture study of iOS 27 AWDL was found.
- No controlled speed test by device generation (iPhone 15/16/17) on iOS 27 was found. Gagadget notes that "no independent lab has tested yet" whether phones without the N1 chip get the gain.
- No contacts-vs-Everyone speed comparison was found.

---

## 3. Samsung Quick Share: Wi-Fi Direct, 6 GHz/160 MHz, measured speeds; the "~86 MB/s Galaxy S25/S26" claim

### Takeaway
Galaxy-to-Galaxy Quick Share uses Wi-Fi Direct, and sending turns off the phone's normal 5/6 GHz Wi-Fi. The "~86 MB/s S26 → S25" number comes from a single low-quality blog that contradicts itself. I found no trustworthy S25/S26 measurement and no evidence that Quick Share uses 6 GHz or 160 MHz.

### Cited Findings
- [CLAIM, Samsung support] Turning on "Share with Apple devices" or entering Quick Share send mode disconnects the 5 GHz/6 GHz Wi-Fi connection. This implies the phone's Wi-Fi radio is switched over to the P2P link. — [Samsung AE support](https://www.samsung.com/ae/support/mobile-devices/wi-fi-connection-is-disconnected-or-drops-when-enabled-share-with-apple-devices-option-while-using-quick-share/)
- [CLAIM, Samsung support] Sharing with Apple devices from a Galaxy S26 "may be slower than between Galaxy devices due to OS and platform differences." — [Samsung US support TSG10010537](https://www.samsung.com/us/support/troubleshoot/TSG10010537/)
- [MEASURED, PhoneArena, 2020] Galaxy S20 Ultra / S10+ / Z Flip sent a 1.1 GB 8K video in about 26-41 s (≈27-42 MB/s). PhoneArena notes that Quick Share and Direct Share both use Wi-Fi Direct. — [PhoneArena](https://www.phonearena.com/news/samsung-galaxy-s20-ultra-S10-quick-share-large-file-video-transfer_id122661)
- [CLAIM, low reliability] basiccalc.com claims Galaxy S26 → S25 ≈ 86 MB/s (1.2 GB 4K video in 14 s) and S26 Ultra → iPhone 16 Pro Max ≈ 39 MB/s ("5 runs, median, same room, clear 5 GHz channel"). The same page says 5 GHz 80 MHz "tops out around 600 Mbps theoretical (~75 MB/s)", which is below its own 86 MB/s figure, and it talks about "Wi-Fi Aware 5.0" and a "UWB pairing" without any source. **This appears to be where the ~86 MB/s S25/S26 claim comes from; treat it as unverified.** — [basiccalc.com](https://basiccalc.com/blog/samsung-quickshare-benchmarks)
- [CLAIM, misc. guides] Typical Samsung Wi-Fi Direct figures of about 20 MB/s, and 5-12 MB/s "in our tests". — [GeekChamp](https://geekchamp.com/how-to-use-quick-share-on-samsung-galaxy-smartphones/)
- [MEASURED, academic, not Quick Share] A 160 MHz Wi-Fi 6/6E channel gives 78-84% more throughput than 80 MHz at short range with line of sight, but loses more with distance at 6 GHz. — [Northeastern, "A First Look at 160 MHz WiFi 6/6E"](https://ece.northeastern.edu/fac-ece/dkoutsonikolas/publications/networking_rr24.pdf)

### Inferences
- [INFERENCE] 86 MB/s is physically possible on a 2×2 Wi-Fi 6 5 GHz 80 MHz P2P link at short range (PHY 1201 Mbps). The blog's own explanation is wrong, but the number is not impossible. It still needs an independent test.

### Gaps
- No Samsung developer document says what channel width or band Quick Share's Wi-Fi Direct group uses on S2x phones. No reputable timed S25/S26 test (Android Authority, SamMobile, PhoneArena) was found.

---

## 4. Quick Share for Windows: link type, speeds, failure modes

### Takeaway
Up to about mid-2024, Windows Quick Share used the shared LAN if both devices were on one, and otherwise fell back to Bluetooth (about 60 KB/s). By late 2024 the phone creates a "DIRECT-xxxx" soft AP/hotspot that the PC joins, giving about 30-40 MB/s typically and 90-110 MB/s at best. Code order: WIFI_LAN before WIFI_DIRECT/WIFI_HOTSPOT.

### Cited Findings
- [MEASURED, Android Authority / Mishaal Rahman, 2024-10-27] Over Bluetooth, a 5.4 GB file moved at about 60 KB/s. Over Wi-Fi it moved at about 30 MB/s even with the PC on no Wi-Fi network. With a Xiaomi 14T Pro and OnePlus 12 → two Windows PCs, transfers *"began … over Bluetooth before switching over to a Wi-Fi connection after a few seconds… initially 60-80KB/s but then sped up to 30-40MB/s after my phones disconnected themselves from my home Wi-Fi network and created a Wi-Fi hotspot"* named "DIRECT-XXXXX". Xiaomi 14T Pro → Galaxy Book5 Pro 360 *"hit upward of 90-110MB/s, though it usually hovered around the 30-40MB/s mark."* The oldest version tested was 1.0.1724.0. He was told *"the Nearby library doesn't support Wi-Fi Direct yet on Windows"*, so the link is likely a phone hotspot (WIFI_HOTSPOT medium) that the PC joins. — [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451/); [How-To Geek recap](https://www.howtogeek.com/android-quick-share-for-windows-got-faster/)
- [CLAIM] Samsung Quick Share on Windows (Samsung's own PC app) is limited to about 7-8 MB/s; the source is a weak aggregator. — via search summary of [anexplorer.io](https://anexplorer.io/compare/quick-share)
- [CODE] In the library used by Windows, WIFI_LAN comes before WIFI_DIRECT and WIFI_HOTSPOT, and the upgrade is requested only after Accept and only for shares of 1 MB or more (see §1). — [medium_selector.h](https://github.com/google/nearby/blob/main/connections/medium_selector.h)

### Inferences
- [INFERENCE] Failure modes: (a) no PC Wi-Fi adapter, or Wi-Fi turned off → stays on Bluetooth at about 60 KB/s; (b) the upgrade fails or is not attempted (for example, shares under 1 MB) → Bluetooth; (c) the PC joins the phone's hotspot, dropping its own Wi-Fi/internet connection during the transfer; (d) a congested shared LAN that "wins" over the hotspot because WIFI_LAN ranks first, which caps speed at the router path.

### Gaps
- No 2025-2026 timed test of Quick Share for Windows was found. It is unconfirmed whether the current library build supports WIFI_DIRECT on Windows. The handler exists in code; platform support was not checked.

---

## 5. Google's AirDrop interop on Pixel 10 (Rust): which link

### Takeaway
Google's own posts say only that the connection is "direct and peer-to-peer" and that the core is written in Rust. They do not name the link. The google/nearby library ships an AWDL medium ranked first for Apple peers. Combined with the "Everyone for 10 minutes only" limit and the Wi-Fi drops on Pixel, this strongly suggests Google speaks AWDL plus the AirDrop protocol itself, rather than Apple's DMA-mandated Wi-Fi Aware. Google has not confirmed this.

### Cited Findings
- [CLAIM, Google, Nov 2025] *"This feature does not use a workaround; the connection is direct and peer-to-peer, meaning your data is never routed through a server."* *"The communication channel itself is hardened by our use of Rust."* Audited by NetSPI; Dan Boneh quote. — [Google Security Blog, 2025-11](https://security.googleblog.com/2025/11/android-quick-share-support-for-airdrop-security.html)
- [CLAIM] It launched on Pixel 10 in Nov 2025 and needs the iPhone set to "Everyone for 10 minutes". It expanded to Pixel 9 in Feb 2026, and Google also limited its own "Everyone" mode to 10 minutes. — [Privacy Guides, 2026-02-24](https://www.privacyguides.org/news/2026/02/24/google-expands-quick-shares-airdrop-support-to-pixel-9-series/)
- [CLAIM, opinion] Android Authority's theory: because it only works in Everyone mode, Google is likely not using Wi-Fi Aware 4.0 but has "reverse-engineer[ed] the proprietary AWDL to make the Pixel 10 mimic an Apple device". — [Android Authority, 2025-11-23](https://www.androidauthority.com/amazed-concerned-google-bold-pixel-airdrop-move-3618462/)
- [CLAIM] Pixel 10 users reported Wi-Fi disconnects when opening Quick Share after the update. Samsung likewise says its "Share with Apple devices" option drops 5/6 GHz Wi-Fi. — [Yahoo/AT&T report](https://currently.att.yahoo.com/att/quick-share-integration-disrupts-pixel-174411918.html); [Samsung AE support](https://www.samsung.com/ae/support/mobile-devices/wi-fi-connection-is-disconnected-or-drops-when-enabled-share-with-apple-devices-option-while-using-quick-share/)
- [CODE] google/nearby has `mediums/awdl/` (awdl.cc, awdl_bwu_handler.cc, awdl_endpoint_channel.cc) and ranks AWDL first "for Apple devices". Note that this code is for Nearby Connections running *on* Apple platforms, which use Apple's own AWDL API. It is not necessarily the Pixel's AirDrop-interop stack. — [connections/implementation/mediums/awdl](https://github.com/google/nearby/tree/main/connections/implementation/mediums/awdl)

### Inferences
- [INFERENCE] The "Everyone only" limit follows directly from Apple's flow in §2: Contacts Only mode requires matching iCloud contact hashes and certificates, which a Pixel cannot produce. A Pixel *can* reach an iPhone in Everyone mode because the iPhone answers unknown devices there. This fits AirDrop/AWDL emulation better than Wi-Fi Aware.

### Gaps
- No published throughput numbers for Pixel ↔ iPhone AirDrop interop were found. Samsung's S26 ↔ iPhone "39 MB/s" comes only from the unreliable basiccalc page.

---

## 6. Measured speeds 2023-2026 and the ~85 MB/s (AirDrop iOS 27) / ~86 MB/s (Galaxy S25/S26) claims

### Takeaway
The "~85 MB/s AirDrop iOS 27" figure comes from one beta-1 creator test (3.5 GB in 41 s), not from Apple, and a Tom's Guide test from Mac to iPhone found only 5%. The "~86 MB/s Galaxy S26 → S25" figure comes from one self-contradicting blog. The best-sourced Quick Share numbers are about 30-40 MB/s typical and 90-110 MB/s peak, phone → Windows over the phone hotspot (Oct 2024).

### Cited Findings
| Figure | Pair / conditions | Date | Type | Source |
|---|---|---|---|---|
| 85.37 MB/s | iPhone (iOS 27 beta 1) ↔ iOS 27, 3.5 GB video, 41 s; devices/band unstated | Jun 2026 | MEASURED (single creator, beta) | [Securityonline](https://securityonline.info/ios-27-airdrop-speed-increase/), [gagadget](https://gagadget.com/en/714503-apple-promised-80-faster-airdrop-in-ios-27-real-world-tests-say-69/) |
| 26.72 MB/s | iOS 27 → iOS 26, same file, 2:11 | Jun 2026 | MEASURED (same test) | same |
| ~20-21 MB/s, +5% | MacBook Pro → iPhone 17, 6.74 GB, iOS 26 vs 27 beta, 3-pass average | Jun 2026 | MEASURED | [Tom's Guide](https://www.tomsguide.com/phones/iphones/apple-says-ios-27-runs-much-smoother-than-ios-26-we-put-it-to-the-test) |
| "up to 80% faster" | Apple; reportedly a 30 MB photo, no Wi-Fi network, iPhone 16 Plus | Jun 2026 | CLAIM | [MacObserver](https://www.macobserver.com/tips/round-ups/ios-27-performance-claims-explained/) (could not open) |
| ~86 MB/s | Galaxy S26 → S25, 1.2 GB in 14 s | 2026 | CLAIM (unreliable blog) | [basiccalc](https://basiccalc.com/blog/samsung-quickshare-benchmarks) |
| ~39 MB/s | S26 Ultra → iPhone 16 Pro Max | 2026 | CLAIM (same blog) | same |
| 27-42 MB/s | Galaxy S20U/S10+/Z Flip, 1.1 GB in 26-41 s, Wi-Fi Direct | 2020 | MEASURED | [PhoneArena](https://www.phonearena.com/news/samsung-galaxy-s20-ultra-S10-quick-share-large-file-video-transfer_id122661) |
| 30-40 MB/s typical, 90-110 MB/s peak | Xiaomi 14T Pro / OnePlus 12 → Windows PCs via phone "DIRECT-" hotspot | Oct 2024 | MEASURED | [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451/) |
| ~60 KB/s | Phone → Windows over Bluetooth fallback | Oct 2024 | MEASURED | same |

### Gaps
- No reputable 2025-2026 timed Quick Share phone-to-phone test (Pixel or Galaxy) with the band and channel width stated was found.

### Inferences
What an open-source app could copy (all [INFERENCE] from the evidence above):
1. **Prepare the fast link during the accept prompt.** Quick Share waits for Accept before it starts the upgrade, for privacy. A clone can create the Wi-Fi Direct group or hotspot while the prompt is shown, and send credentials (SSID, passphrase, **frequency**, as google/nearby does) the moment the user taps Accept. That removes the "first few seconds on Bluetooth" seen by Android Authority.
2. **Rank links the way Quick Share does: same LAN first, then a P2P group owner with a pinned channel.** Pick a 5 GHz channel for the group owner and send the frequency so the client does not scan. Only fall back to a hotspot or Bluetooth when needed. Never move bulk data over Bluetooth (60 KB/s).
3. **Skip the upgrade for tiny shares (<1 MB) and keep them on the control channel.** This matches Quick Share's threshold.
4. **Treat strangers the same as contacts once the user has accepted.** Neither product slows strangers down after Accept; the gating is all before the prompt.
5. **The "85 MB/s" class is reachable on 5 GHz 80 MHz 2×2 at short range.** Neither 85-ish figure needs 160 MHz or 6 GHz. It does need both ends to negotiate a wide channel and stay on it, rather than hopping like AWDL or sharing time with an infrastructure link.
