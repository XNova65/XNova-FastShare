# PC<->Phone Links Alternative to Wi-Fi Direct, and Making Router Wi-Fi Fast

Scope note: only 8 web searches were run (no page fetches), so most evidence is search-result excerpts. Many link-speed numbers below are labelled as inferences (arithmetic or typical-range estimates), not measurements. Items with no source are listed under Gaps.

## What caps router Wi-Fi at about 20 MB/s on phones?

### Takeaway
About 20 MB/s (about 160 Mbit/s) is consistent with a phone that has 1 spatial stream or a narrow channel. It is also consistent with router airtime, phone power-save behaviour, or the sender's own I/O. The phone->PC direction is often the weakest (phone transmit power and a single TX chain).

### Cited Findings
- A single 1x1 20 MHz Wi-Fi 6 stream tops out at a 143 Mbps PHY rate (about 18 MB/s theoretical). A commenter says most phones are 1x1, which a reply disputes. — [AnandTech comments](https://www1.anandtech.com/comments/14875/wifi-6-is-officially-here-certification-program-begins)
- Wi-Fi 6 phones are described as 2x2 MU-MIMO, around 1200 Mbps peak link speed (80 MHz, 2 streams). Laptops on 160 MHz 2x2 reach 2.4 Gbps PHY. — [same AnandTech thread](https://www1.anandtech.com/comments/14875/wifi-6-is-officially-here-certification-program-begins)
- Rules of thumb for real throughput: 60-80% of PHY (forum post) versus a 30-50% modifier (AT&T device guide). Vendor guidance, not measurement. — [AT&T PDF](https://www.att.com/scmsassets/images/support/pdf/Device%20speed%20expectancy.pdf)
- Huawei's support page tests a single-antenna 1x1 20 MHz phone against a Wi-Fi 6 router, which shows that case is a common reference. The numbers were not in the excerpt. — [Huawei](https://consumer.huawei.com/en/support/content/en-us15773174)
- One anecdote: NAS->Android phone over SMB2 reached 60 MB/s and over SMB3 35 MB/s. The phone and router are unspecified, so treat this as an upper-end sign that phones can exceed 20 MB/s on Wi-Fi. — [TrueNAS forum](https://forums.truenas.com/t/slow-smb-speeds-over-wifi/8529)
- Samsung Galaxy M35 5G (the SM-M356B family): spec sheets list 802.11 a/b/g/n/ac/6, dual band, Wi-Fi Direct. Some listings say Wi-Fi 6E (91mobiles, MobileDokan), but GSMArena and Notebookcheck list only 2.4/5 GHz. The 6E claim is an outlier and unconfirmed. — [GSMArena](https://m.gsmarena.com/samsung_galaxy_m35-13006.php), [Notebookcheck](https://www.notebookcheck.net/Samsung-Galaxy-M35.860475.0.html)
- Quick Share on Windows over ordinary Wi-Fi: one Samsung community user saw only about 600 kbps because it defaulted to the regular network. This shows the shared-router path can be much slower than the link allows when the app uses a bad transport. — [Samsung community](https://r2.community.samsung.com/t5/Others/Make-QuickShare-use-Wifi-Direct-instead-of-Wifi-Network/td-p/17845669)

### Inferences
- If the phone is 1x1 on 80 MHz 5 GHz, PHY is about 433 Mbit/s (Wi-Fi 5, standard 802.11ac figure), so about 25-35 MB/s real. A measured 20 MB/s is therefore near the practical ceiling of a 1x1 80 MHz phone. If the PC link is 2.4 GHz-only or 20/40 MHz, the cap is lower.
- A 40 MB file lasting 2 s includes TCP slow start, handshakes and TLS setup, so the measured 20 MB/s is likely below steady-state speed. A 1 GB test would show the true ceiling. Measure with a larger file or iperf3 before drawing conclusions.
- Both devices share the same router airtime, so any other client using the channel lowers throughput. Android power save (see tips section) can also hurt.
- Neither the M356B nor the Redmi M2010J19SI chain count was verified. Check the Redmi M2010J19SI spec separately (not searched).

### Gaps
- No independent phone->PC iperf numbers for the M356B or the Redmi found.
- No source found for TCP window effects specific to Android.

## Realistic MB/s, setup time and ranking of links

### Takeaway
Only Wi-Fi Direct / PC-hosted hotspot (a direct 5 GHz link with no router hop) and USB 3 wired links can plausibly beat 20 MB/s by a wide margin. USB tethering over USB 2.0 is capped near 30-40 MB/s in theory. Most USB-tethering anecdotes found are far lower, and no clean Windows 11 benchmark was found.

### Cited Findings
- Quick Share for Windows over an auto-created DIRECT-XXXX hotspot: about 30 MB/s low end in Android Authority's test (Oct 2024), up from 60-80 KB/s before the hotspot kicked in. Android Authority is unsure whether it is truly Wi-Fi Direct. — [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451)
- WinFuture reports peaks of 90-110 MB/s with the same behaviour. — [WinFuture](https://winfuture.de/news,146311.html)
- Samsung community lists "max 200 Mbps" for Quick Share versus 30 Mbps for Nearby Share, with no test conditions (vendor/user claim). — [Samsung community](https://r2.community.samsung.com/t5/Tech-Talk/Samsung-s-Quick-share-finally-arrived-for-Every-Windows-PC/m-p/14107991)
- SamMobile (Apr 2026): with Apple-device sharing enabled, Quick Share on Windows can have slow transfers. — [SamMobile](https://www.sammobile.com/opinion/keeping-quick-share-airdrop-disabled-my-galaxy-phone/)
- USB tethering anecdotes: about 150 Mbit/s (about 19 MB/s) to a Windows 10 host in a 2018 kernel report; about 25 Mb/s to a Windows laptop in another post; 20 Mbps phone->Orin NX over NCM versus about 200 Mbps the other way. These are mixed hardware and sometimes bottlenecked by the host. — [netdev list](https://lists.openwall.net/netdev/2018/02/08/104), [OpenWrt forum](https://forum.openwrt.org/t/slow-or-next-to-no-connectivity-when-usb-tethering/123294), [NVIDIA forum](https://forums.developer.nvidia.com/t/bandwidth-of-ethernet-over-usb-with-ncm-protocol-is-only-20mbps/264940)
- Windows has an inbox NCM driver (Win10+); most non-Pixel Androids use RNDIS, which is described as less efficient. Forum-level claims. — [Microsoft Q&A](https://learn.microsoft.com/en-us/answers/questions/1053912/windows-10-11-native-ncm-driver-throughput), [GL.iNet forum](https://forum.gl-inet.com/t/slow-usb-tethering-on-gl-sft1200-with-android-11-phone/66477)
- Wi-Fi Aware: Google says it supports higher throughput over longer distances than Bluetooth. No throughput figures given. — [Android Open Source Project](https://source.android.com/docs/core/connect/wifi-aware)

### Inferences (my estimates from standard link rates, not sourced measurements)
Ranking by expected steady-state phone<->PC speed (best first), flagged as estimates:

| Link | Est. MB/s | Setup | Reliability |
|---|---|---|---|
| USB 3.x wired (ADB/MTP/adb push, or app over adb forward) | 100-400 (phone flash limited, MTP often 30-100) | 0-5 s, needs cable and USB debugging for ADB | High but needs cable; MTP is slow on small files |
| Wi-Fi Direct / PC hotspot, 5 GHz, 2x2 phone | 40-100 (reports 30-110) | 8-60 s measured by the owner | Medium; driver dependent |
| Router Wi-Fi 5 GHz 80 MHz, 1x1 phone | 15-35 (owner: 20) | 0-2 s | High |
| Router Wi-Fi 6, 2x2 phone, 80 MHz | 40-80 | 0-2 s | High, router dependent |
| USB tethering (USB 2.0 phone) | ~25-35 theoretical; anecdotes 3-19 | 3-10 s, user toggle | Medium; RNDIS driver quirks |
| Ethernet on PC side | Helps only the PC leg; phone Wi-Fi still caps at the router figure | 0 | High |
| Bluetooth classic | 0.1-0.3 MB/s (anecdote: 60-80 KB/s) | 3-10 s | Low |

Time-to-complete (setup plus transfer), using these estimates:
- 10 MB: router Wi-Fi at 20 MB/s about 0.5 s total; Wi-Fi Direct at 8 s setup plus 0.2 s; so router wins.
- 100 MB: router about 5 s; Wi-Fi Direct at 75 MB/s with 8 s setup about 9.3 s, with 60 s setup about 61 s; router wins.
- 1 GB: router about 51 s; Wi-Fi Direct at 75 MB/s plus 8 s about 21 s (60 s setup gives 73 s); break-even depends on setup time.
- 10 GB: router about 512 s; Wi-Fi Direct about 141 s with 8 s setup (193 s with 60 s); USB 3 at 150 MB/s about 70 s.
- Break-even rule: setup S seconds pays off when size > S x r1 x r2 / (r2 - r1). With r1 = 20, r2 = 75 and S = 8, break-even is about 218 MB; at S = 60 it is about 1.6 GB.
- Setup-free faster option: only a wired USB link; USB tethering gives no reliable gain over router Wi-Fi.

### Gaps
- No independent USB 3 / MTP / ADB push throughput benchmark found.
- No source for Bluetooth throughput besides the Quick Share anecdote.
- No Windows 11 RNDIS vs NCM benchmark found.
- Estimates in the table are not measured and must be validated with iperf3 on the owner's hardware.

## Windows Mobile Hotspot (NetworkOperatorTetheringManager)

### Takeaway
The WinRT API lets an app pick the band (Auto, 2.4, 5, 6 GHz) but concurrency with the PC's own internet Wi-Fi is limited by the single adapter. The hotspot can fail to start on the requested band or move the main connection.

### Cited Findings
- The TetheringWiFiBand enum has Auto, 2.4, 5 and 6 GHz values. — [Microsoft Learn](https://learn.microsoft.com/en-us/uwp/api/windows.networking.networkoperators.tetheringwifiband)
- The 6 GHz band cannot be configured for the hotspot if the main station connection is on 5 GHz; some status codes cover radio limits (6 GHz needs 2x2 / dual radio). — [Microsoft Learn](https://learn.microsoft.com/en-us/uwp/api/windows.networking.networkoperators.tetheringoperationstatus?view=winrt-18362)
- PerformancePriority: prioritizing tethering tells the Wi-Fi chipset to try moving the main connection to 2.4 GHz. — [Microsoft Learn](https://learn.microsoft.com/en-us/uwp/api/windows.networking.networkoperators.networkoperatortetheringsessionaccesspointconfiguration.performancepriority?view=winrt-26100)
- Intel has a support article about the 5 GHz hotspot option not appearing or erroring in some cases. — [Intel](https://www.intel.com/content/www/us/en/support/articles/000029083/wireless.html)

### Inferences
- With one adapter, the PC probably shares airtime between the router link (as a client) and the hotspot (as an AP), so both speeds can drop, and the PC's internet may go to 2.4 GHz.
- A PC-hosted hotspot has no router hop, so speed is bounded by the phone's Wi-Fi capability, as with Wi-Fi Direct.

### Gaps
- No measured hotspot throughput or start-up time found.
- Android join methods (WifiNetworkSuggestion vs WifiNetworkSpecifier prompt behaviour) were not researched. Not sourced.
- Phone hotspot with PC joining, and LocalOnlyHotspot, were not researched. Not sourced.

## Wi-Fi Aware (NAN) on Windows and Android

### Takeaway
No evidence found that Windows exposes Wi-Fi Aware to apps or drivers. Android has the API (devices with vendor HAL support), but I found no throughput figures.

### Cited Findings
- A Microsoft Q&A question (June 2025) asks whether Windows plans to support Wi-Fi Aware; no official confirmation of support surfaced. — [Microsoft Q&A](https://learn.microsoft.com/en-us/answers/questions/2284386/does-windows-have-plans-to-support-wifi-aware)
- The WiFiCx documentation and 24H2 driver-change notes in search results do not mention NAN. — [WiFiCx](https://learn.microsoft.com/windows-hardware/drivers/netcx/wifi-wdf-class-extension-wificx)
- Android: the vendor must implement the Wi-Fi Vendor HAL, so support varies by device and chipset. — [AOSP](https://source.android.com/docs/core/connect/wifi-aware)
- One developer reports Pixel 2+ and recent Samsungs support Aware, and a Pixel 10 unit lacked Aware version 4. Single blog source. — [HackMD](https://hackmd.io/@grjte/cross-platform-wifi-aware)

### Inferences
- A Windows PC to Android Aware link is not practical today; Aware would be phone-to-phone only.

### Gaps
- No official Android supported-phone list; no check on SM-M356B or Redmi M2010J19SI.
- No Aware throughput measurements.

## Real products (Phone Link, Quick Share, Unison, Flow, LocalSend, Feem, Xender, SHAREit, AirDrop)

### Takeaway
Only Quick Share for Windows was examined. It switches to a direct hotspot-style link for speed.

### Cited Findings
- See Quick Share findings above (30 MB/s typical test, 90-110 MB/s peaks, can fall back to slow Wi-Fi). — [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451)

### Gaps
- Phone Link, Intel Unison, Samsung Flow, LocalSend, Feem, Xender, SHAREit and AirDrop (AWDL) were not researched; no sourced speeds.

## Tips to make the router path faster

### Takeaway
Android offers WifiLock modes that keep radio power save off, but the low-latency mode only applies in the foreground with the screen on.

### Cited Findings
- WIFI_MODE_FULL_LOW_LATENCY (Android 10+, constant value 4) is effective only when the app is in the foreground with the screen on; the high-performance mode applies otherwise. Source is a mirror of framework code. — [AOSP docs](https://source.android.com/docs/core/connect/wifi-low-latency)
- On Android 10 devices without Wi-Fi HAL 1.3, the framework only disables power save while a low-latency lock is held and active. — [AOSP docs](https://source.android.com/docs/core/connect/wifi-low-latency)

### Inferences
- Hold a low-latency WifiLock during transfers plus a wake lock; keep the screen on for large sends.
- Verify both devices are on the same 5 GHz SSID/band (the PC's 2.4/5 GHz router with a single SSID may band-steer one device to 2.4 GHz); check for AP/client isolation if discovery works but connections do not.

### Gaps
- No sourced guidance on multicast discovery pitfalls, band steering behaviour, or router client isolation.
- No source on Windows adapter power-save settings.
