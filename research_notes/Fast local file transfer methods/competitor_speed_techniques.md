# Competitor speed techniques for local file sharing (as of Nov 2026)

Evidence-quality note: independent, controlled benchmarks are scarce. Most numbers are single-reviewer tests, forum posts or vendor claims. Fetches of Android Authority were blocked (403), so its figures come from search-result summaries and are marked as such. One widely visible benchmark (dev.to, "50GB / 100 files") looks unreliable and is flagged below.

## 1. Per product: radios, bandwidth upgrade, measured speed, time to first byte

### Takeaway
Google/Samsung Quick Share (Nearby Connections) use BLE/Bluetooth for discovery and then upgrade to Wi-Fi (LAN, Wi-Fi Direct, hotspot, Wi-Fi Aware in code). Real-world results are about 30-36 MB/s on Windows<->Android and about 33-55 MB/s phone-to-phone. AirDrop (AWDL) is about 49 MB/s on older hardware and about 85 MB/s on new Wi-Fi 7 hardware. LocalSend runs over the existing LAN and its measured numbers are the weakest. Nobody publishes time-to-first-byte, and I found no measurements of it.

### Cited Findings
- Nearby Connections starts on a low-bandwidth link and upgrades to the highest-bandwidth medium both devices support (e.g. BT -> Wi-Fi), with no app code change. It is encrypted, full duplex, and has bytes (32 KB limit), file (any size) and stream payloads. Source tree lists BLE variants, Wi-Fi LAN, Hotspot, Wi-Fi Direct and Wi-Fi Aware, with gaps on Windows and Apple (Linux is Wi-Fi LAN only) — [Google Nearby docs](https://developers.google.com/nearby/connections/overview), [nearby-connections source tree](https://chromium.googlesource.com/external/github.com/google/nearby-connections/+/6694e2bf19b250bf0a1b115f8d81626f39c17cdb/connections), [Android blog 2017](https://android-developers.googleblog.com/2017/07/announcing-nearby-connections-20-fully.html)
- Quick Share for Windows, Oct 2024 (via search summary of Android Authority): no longer needs the same Wi-Fi network. It showed about 30 MB/s at the low end, with the phone creating a "DIRECT-XXXXX" network (so Wi-Fi Direct). Over Bluetooth only it was about 60 KB/s for a 5.4 GB file. Google has not documented the mechanism and its help page still says "same network" — [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451) (blocked on direct fetch)
- Beebom test: 435 MB file at about 36 MB/s (12 s) with Quick Share vs about 13 MB/s with Phone Link. Lifehacker Japan: about 30 vs about 15 MB/s — [Beebom](https://beebom.com/how-phone-link-file-transfer-windows-android), [Lifehacker JP](https://www.lifehacker.jp/article/2608-phone-link-quick-share-pc-not-going-back-rdz/)
- Samsung Quick Share and Samsung "Direct share" both use Wi-Fi Direct. PhoneArena (Galaxy S20 era) saw a 1.1 GB 8K video in 26 s (about 42 MB/s) — [PhoneArena](https://www.phonearena.com/news/samsung-galaxy-s20-note-20-ultra-quick-share-large-file-video-transfer_id122661)
- A user test (Samsung phones, 1.21 GB video): Wi-Fi Direct about 54.7 MB/s vs about 33 MB/s for Quick Share. This was a search-summary of a forum or Lemmy post, so treat it as anecdotal — [search result summary, no primary URL retrieved]
- After the Jan 2024 Google/Samsung merge, the stock app gained Samsung's feature of falling back to the internet when the direct link fails. A Samsung community user says One UI 6 became slower (anecdote) — [SamMobile](https://sammobile.com/news/quick-share-utilize-internet-transfer-direct-connection-fails), [TechCrunch](https://techcrunch.com/2024/01/09/google-and-samsung-are-merging-nearby-share-and-quick-share-into-a-single-sharing-solution)
- Pixel 10 Quick Share<->AirDrop (announced Nov 20 2025): works with the Apple device on "Everyone for 10 minutes". Google calls it direct peer-to-peer with its own implementation in Rust, with no Apple partnership and no "Contacts Only" support. 9to5Google's testing found it does not use Wi-Fi Aware, and the EU ruling is the likely enabler — [9to5Google](https://9to5google.com/2025/11/20/android-quick-share-airdrop-pixel-10/), [Google security blog](https://blog.google/security/android-quick-share-support-for-airdrop-security/), [9to5Google EU analysis](https://9to5google.com/2025/11/21/googles-airdrop-support-for-pixel-10-likely-exists-because-of-the-eus-apple-ruling/). I found no measured MB/s for this interop.
- AirDrop uses AWDL (about 5 GHz, with channel hopping), triggered by BLE. MacRumors user test: 28 GB iPhone 14 Pro Max to MBP in 576 s, about 49 MB/s — [MacRumors thread](https://forums.macrumors.com/threads/file-transfer-speed-tests-between-the-iphone-14-pro-max-and-2021-16-mbp-usb-vs-airdrop.2361180) (figures via search summary)
- Apple claims iOS 27 AirDrop is up to 80% faster, enabled by the iPhone 17 N1 chip (Wi-Fi 7). One YouTuber test on a beta: 3.5 GB in 41 s (about 85 MB/s, my arithmetic) vs 2 m 11 s when the peer runs iOS 26; the measured gain was 69%. Both devices need iOS 27 — [Gagadget](https://gagadget.com/en/714503-apple-promised-80-faster-airdrop-in-ios-27-real-world-tests-say-69/). Single beta test, so it is not robust.
- AWDL hops to "social" channels (ch 6 on 2.4 GHz, 44 and 149 on 5 GHz) and so causes latency jitter on the host Wi-Fi — [The Register on RIPE 91](https://www.theregister.com/2025/10/23/apple_airdrop_awdl_latency_research/). An APNIC talk reports that pinning channels raised stable speed from 50 to 105 Mb/s — [APNIC 58](https://conference.apnic.net/58/assets/files/APNZ606/awdl-apnic58_1725341937.pdf)
- iOS 26 added a Wi-Fi Aware framework (iPhone 12 and later), available worldwide, driven by EU interoperability rules (Wi-Fi Aware 4.0 now, 5.0 later). Apps must opt in, and AirDrop itself stays closed — [MacRumors](https://www.macrumors.com/2025/06/21/ios-26-adding-two-new-wi-fi-features/), [heise](https://heise.de/-10446649), [Macwelt](https://www.macwelt.de/article/2824392/warum-airdrop-trotz-eu-verordnung-geschlossen-bleibt.html)
- LocalSend: REST over HTTPS on the existing LAN. Port 53317, multicast 224.0.0.167, fingerprint is the SHA-256 of the certificate, and it has an HTTP fallback discovery mode — [LocalSend protocol v2.2](https://github.com/localsend/protocol). The only speed numbers I found are 11-13.5 MB/s (a personal test) and the "up to 40 MB/s" claim in a dev.to article. There is no controlled Quick Share vs LocalSend benchmark — [DEV article](https://dev.to/onsen/localsend-the-best-open-source-airdrop-alternative-1b99), [Android Authority comparison](https://androidauthority.com/quick-share-vs-localsend-3564831) (its complaint is slow Quick Share discovery, not throughput)
- Suspect source: a dev.to "50 GB, 100 files" benchmark gives AirDrop 68-78 MB/s, LocalSend 24-42 MB/s, Snapdrop 18-30 MB/s and a 2% LocalSend failure rate. It says AirDrop uses "Wi-Fi Direct", has a very uniform structure, and is not reproducible. Do not rely on it — [dev.to](https://dev.to/michael_sun_18a5c4c96768d/localsend-vs-airdrop-vs-snapdrop-vs-pixeldrop-100-files-cross-platform-transfer-real-world-speed-2fc4)
- Feem: its Wi-Fi Direct mode creates a hotspot ("no router to slow down"), with claims of 50x faster than Bluetooth. These are vendor claims only — [Feem help](https://old.feem.io/help/wifi-direct/). A Microsoft Q&A answer says the Windows hotspot's Wi-Fi Direct virtual adapter does not use the full bandwidth of the physical adapter (community answer, about 250 Mbps cited) — [Microsoft Q&A](https://learn.microsoft.com/en-us/answers/a/6165641)
- Xender and SHAREit: affiliate-style comparisons conflict (Xender at 40 Mbps vs 40 MB/s; SHAREit claims up to 20 MB/s), and both are ad-heavy. Send Anywhere uses a 6-digit key and has a cloud path that is slower locally — [Smartprix](https://www.smartprix.com/bytes/best-shareit-alternative-apps-local-file-transfer-android/), [MobileTrans](https://mobiletrans.wondershare.com/android-tips/xender-vs-shareit.html). Weak evidence.
- KDE Connect: user reports of 300 KB/s, stalls and multi-file hangs on Android to Linux. A user compares KDE Connect at 10-20 Mbps with Syncthing at 100+ Mbps, and there is a bug asking for compression — [KDE discuss](https://discuss.kde.org/t/extremely-slow-file-transfers-between-android-and-ubuntu-with-kde-connect/18769), [KDE bug 472146](https://bugs.kde.org/show_bug.cgi?id=472146), [KDE bug 474206](https://bugs.kde.org/show_bug.cgi?id=474206), [KDE discuss Syncthing](https://discuss.kde.org/t/why-is-kde-connect-not-as-fast-as-syncthing/28905)
- Warpinator: Wi-Fi/hotspot LAN transfer with folder support, no measured throughput found — [F-Droid listing](https://f-droid.org/packages/slowscript.warpinator)
- Snapdrop/PairDrop: browser WebRTC. Same-network traffic stays off servers, and TURN is used for paired devices behind NAT. Browser-side memory and buffer pressure limits are discussed, and one SharedDrop report capped at about 30 MB/s — [PairDrop FAQ](https://github.com/schlagmichdoch/pairdrop/blob/master/docs/faq.md), [DEV](https://dev.to/perkoon/what-breaks-when-you-try-to-send-huge-files-directly-between-browsers-4pn5)
- Intel Unison: Wi-Fi or Bluetooth, discontinued for most platforms from end of June 2025 (Lenovo Aura continues). A user review reports long pauses before the transfer starts. No official speeds — [Google Play listing](https://play.google.com/store/apps/details?id=com.intel.mde), [Lenovo FAQ](https://www.lenovo.com/au/en/faqs/intel/intel-unison/)
- Microsoft Phone Link: measured at about 13-15 MB/s, about half of Quick Share (see Beebom above).

### Inferences
- The speed ceiling for phone<->PC in practice is about 30-55 MB/s, which is Wi-Fi Direct or LAN on a phone chipset, not the protocol. A new app wins by reliably reaching that ceiling quickly (discovery plus link bring-up), and only then by going beyond it (160 MHz, Wi-Fi 6/7 links, parallel streams).
- AirDrop's approximately 85 MB/s class needs Wi-Fi 7 on both ends, so this is a hardware-gated target.

### Gaps
- Time-to-first-byte (tap to first byte) is not published or measured for any product.
- Many-small-files throughput: no independent numbers for any product (only the KDE per-file overhead complaints).
- No MB/s for Pixel<->iPhone Quick Share/AirDrop interop; no primary numbers for Samsung post-merge.
- Feem, Warpinator, Xender and SHAREit have no independent MB/s.
- Android Authority pages were blocked, so its numbers are secondhand.

## 2. Independent tests and reviews: Quick Share on Windows<->Android, Android<->Android, AirDrop

### Takeaway
Windows<->Android Quick Share is about 30-36 MB/s when Wi-Fi is available, and collapses to about 60 KB/s on Bluetooth if the Wi-Fi upgrade fails. Android<->Android is about 33-55 MB/s. AirDrop Mac<->iPhone is about 49 MB/s on older hardware.

### Cited Findings
- See the Section 1 entries from Android Authority, Beebom, Lifehacker JP, PhoneArena and MacRumors.
- MakeUseOf (via Windows Forum): USB beat several wireless options, and one wireless method failed to finish — [Windows Forum](https://windowsforum.com/news/android-to-windows-file-transfer-test-usb-beats-localsend-and-quick-share.451806/) (blocked, search snippet only)

### Inferences
- Phone Link at about 13-15 MB/s is the easy comparison target; Quick Share at about 30-36 MB/s is the realistic bar.

### Gaps
- No rigorous test set (same files, same devices) across Quick Share, LocalSend and AirDrop.

## 3. Common user complaints a faster open-source app could beat

### Takeaway
Complaints are mainly about discovery and setup (devices taking minutes to appear), failed or stalled multi-file sends, a silent fall-back to Bluetooth speed, the need for both devices on the same network or with specific radios on, and ads/cloud in Xender and SHAREit. Resume support is weak across the board.

### Cited Findings
- Quick Share discovery can take several minutes while the transfer itself takes seconds — [Android Authority comparison](https://androidauthority.com/quick-share-vs-localsend-3564831)
- Quick Share on Windows falls back to Bluetooth-class speed (about 60 KB/s) when the Wi-Fi upgrade does not happen — [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451)
- KDE Connect stalls, multi-file hangs, no compression, no folder transfer — see the KDE links above
- Intel Unison: long pauses before the start of the transfer — [Play listing](https://play.google.com/store/apps/details?id=com.intel.mde)
- AirDrop interop requires "Everyone for 10 minutes" and has no Contacts Only mode — [9to5Google](https://9to5google.com/2025/11/20/android-quick-share-airdrop-pixel-10/)
- AWDL disrupts other Wi-Fi traffic on Apple devices — [The Register](https://www.theregister.com/2025/10/23/apple_airdrop_awdl_latency_research/)
- Xender/SHAREit are ad-heavy — [Smartprix](https://www.smartprix.com/bytes/best-shareit-alternative-apps-local-file-transfer-android/)
- LocalSend relies on the existing LAN, so router/AP client isolation and multicast blocking break discovery; it offers HTTP legacy discovery as a fallback — [LocalSend protocol](https://github.com/localsend/protocol) (the fallback is documented; I did not find a source quantifying isolation complaints)
- Windows hotspot as a transport is limited by the virtual adapter — [Microsoft Q&A](https://learn.microsoft.com/en-us/answers/a/6165641)

### Inferences
- A sturdy, resumable multi-file protocol plus fast and predictable link bring-up (with an explicit fallback chain and visible link-speed state) addresses the largest cluster of complaints.

### Gaps
- No quantified complaint frequencies (no review mining done); resume-support status of Quick Share and AirDrop not verified.

## 4. Techniques to copy

### Takeaway
Copy the Nearby model (BLE or LAN discovery, then upgrade to the fastest direct link), with fast point-to-point links preferred over the router where possible, but hold ourselves to a hard fall-back chain.

### Cited Findings
- Upgrade ladder: BLE/Bluetooth, then Wi-Fi LAN, Wi-Fi Direct, hotspot or Wi-Fi Aware — [Nearby docs](https://developers.google.com/nearby/connections/overview)
- Wi-Fi Direct/hotspot gives a router-free direct link (Feem claims, Quick Share on Windows observed) — [Feem](https://old.feem.io/help/wifi-direct/), [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451)
- Academic work (SMUFF, NSDI 2024) says existing Wi-Fi Direct transports struggle to reach line rate, and uses orchestrated on-device buffer management — [USENIX NSDI 24](https://www.usenix.org/conference/nsdi24/presentation/wang-chengke)
- Wi-Fi Aware is now available on iOS 26 (iPhone 12 and later) and is the standards-based non-Apple path to iPhone peer-to-peer — [MacRumors](https://www.macrumors.com/2025/06/21/ios-26-adding-two-new-wi-fi-features/)
- Browser-based transfers need adaptive pacing against channel buffer pressure and must not assemble whole files in memory — [DEV](https://dev.to/perkoon/what-breaks-when-you-try-to-send-huge-files-directly-between-browsers-4pn5)
- Fallback from direct link to the internet when the link drops is something Samsung/Google added — [SamMobile](https://sammobile.com/news/quick-share-utilize-internet-transfer-direct-connection-fails)

### Inferences
- Candidates (not evidenced as measured wins by sources, so hypotheses to test): parallel TCP streams, 160 MHz channels and DFS where the hardware supports them, per-chunk hashing with resumable chunks, a tar-like batch for many small files, and a hardware-AES TLS suite. Quick Share's observed numbers and the SMUFF paper suggest the bottleneck is often buffering and radio setup, so we should benchmark these on our own app (this repo already has a TransferEngine and TLS).
- I found no source confirming that any competitor uses parallel streams, 160 MHz or hash-as-you-go.

### Gaps
- No documentation found of exact Quick Share upgrade ordering or thresholds. No sources on 160 MHz/DFS use by competitors.

## 5. Open protocol details

### Takeaway
LocalSend v2.2 is fully documented and simple. Nearby Connections source exists on GitHub (platform support tables). AWDL is reverse-engineered (OWL, OpenDrop) but needs monitor-mode Wi-Fi hardware and is unusable on stock Android/Windows.

### Cited Findings
- LocalSend v2.2: port 53317 TCP and UDP, multicast 224.0.0.167, announce JSON (alias, version, deviceModel, deviceType, fingerprint, port, protocol, download, announce), `POST /api/localsend/v2/register`, HTTPS with the certificate SHA-256 as fingerprint, a prepare then send upload flow, a reverse download API, and only one side needs an HTTP server — [LocalSend protocol](https://github.com/localsend/protocol)
- Nearby Connections source with platform support tables — [source tree](https://chromium.googlesource.com/external/github.com/google/nearby-connections/+/6694e2bf19b250bf0a1b115f8d81626f39c17cdb/connections)
- Stute et al., "One Billion Apples' Secret Sauce" (MobiCom 2018) reverse-engineered AWDL; USENIX Security 2019 covers AirDrop security and BLE discovery flaws; open implementations OWL and OpenDrop were released — [arXiv 1808.03156](https://arxiv.org/abs/1808.03156v1), [USENIX Sec 19](https://www.usenix.net/system/files/sec19-stute.pdf)
- OWL needs a Wi-Fi card with monitor mode and frame injection (Linux/macOS), with throughput degraded by lack of ACK handling — [OWL README](https://github.com/seemoo-lab/owl/blob/master/README.md)
- OpenDrop (Python) runs on macOS or Linux with OWL. Apple devices start AWDL and the AirDrop server only after a BLE trigger, and OpenDrop does not verify Apple's certificate chain — [OpenDrop](https://github.com/zhovner/opendrop)
- Google's AirDrop interop is a Rust implementation and does not use Wi-Fi Aware — [Google blog](https://blog.google/security/android-quick-share-support-for-airdrop-security/), [9to5Google](https://9to5google.com/2025/11/21/googles-airdrop-support-for-pixel-10-likely-exists-because-of-the-eus-apple-ruling/)

### Inferences
- A non-Apple device that is not a Pixel 10 cannot use AWDL natively. The practical routes for iPhone are Wi-Fi Aware (iOS 26 framework, our own iOS app or app clip) or a LAN/hotspot link plus a browser or app.

### Gaps
- The MobiCom 2018 AWDL throughput numbers were not retrieved. How Google's interop reaches AirDrop at the radio level is unpublished, as far as I found. No primary Nearby Connections protocol spec (wire format) was read.
