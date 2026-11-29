# Open-source and independent file-sharing peers vs FastShare (Android + Windows), as of 2026-11-25

Scope: LocalSend, Feem, Xender, SHAREit, Send Anywhere, PairDrop/Snapdrop, Warpinator, KDE Connect/GSConnect, Syncthing, plus 2025-2026 newcomers (Blip, Bada, RQuickShare, Google Quick Share for Windows). Repo checks cover `app/src/main` and `windows/FastShare.Windows` at `E:\opensorce_airdrop_quickshare_alternative`; repo citations are local paths. Where I only read code by grep, I say so.

Source-quality note: GitHub READMEs, release notes, protocol docs, KDE's security-advisory page and Syncthing docs are primary. Feem, Send Anywhere, Xender and SHAREit facts rest mostly on vendor pages, reviews and press (weaker); Send Anywhere and Xender official pages could not be fetched (the send-anywhere.com pages return "browser not supported", and the Play listing returned 404).

## 1. Which features do the peers have, and what does FastShare already have? (text/link/clipboard, folders, PC shared folders, remote control, folder sync, favourites, groups, QR/PIN, drop box, web fallback, CLI/link, many receivers)

### Takeaway
LocalSend sets the 2026 baseline: text and message sharing, folders, favourites with auto-accept, PIN, "receive via link" browser page, CLI and Android background transfers. KDE Connect is the only peer with clipboard sync, notification mirroring, remote input and SFTP browsing, and Syncthing is the only one with true folder sync. FastShare already has text-to-clipboard, folder send, pairing with trusted auto-accept, PC-shared-folders browsing from the phone, resume, a tray app with an Explorer "send" verb and autostart. The real gaps are a browser or link fallback, favourites/groups/multi-select send, IPv6/mDNS/manual-IP discovery, notification and clipboard sync, and any automatic folder sync.

### Cited Findings
#### LocalSend (Apache-2.0, ~100.8k stars, latest v1.19.0 on 2026-11-24)
- v1.18.0 (2026-08-10) added "receive via link" (browser download page), IPv6, checksums, auto-accept for favourite devices by default, Android file transfer in the background, a Quick Settings tile, a Windows share-sheet entry, custom colours and the first CLI; the core networking and file I/O were rewritten in Rust ("improved transfer speeds") — [LocalSend v1.18.0 release](https://github.com/localsend/localsend/releases/tag/v1.18.0)
- v1.19.0 (2026-11-24) added keyboard shortcuts to accept/decline, "hashtag codes" for connecting to devices, an HTTPS badge per device, per-device inbound/outbound reachability to diagnose firewalls, CLI `--text` from stdin, an always-on-top window option, and made checksums opt-in — [LocalSend v1.19.0 release](https://github.com/localsend/localsend/releases/tag/v1.19.0)
- v1.18.2 added drag-and-drop onto the "Receive via link" page and customisable web share pages (HTML files in a `web` folder) — [LocalSend v1.18.2 release](https://github.com/localsend/localsend/releases/tag/v1.18.2)
- CLI: `localsend-cli send` with files or folders (nested paths preserved, empty folders not sent), `--to` alias or IP, `--text` (text over 64 KB goes as a .txt file) — [LocalSend README](https://github.com/localsend/localsend/blob/main/README.md)
- Protocol: one party runs an HTTP server; receiver decides to accept, partially accept or reject in `prepare-upload`; `/upload` "can be called in parallel"; optional `?pin=`; 409 "blocked by another session", 429 too many requests; browser "Download API" (`prepare-download`, `download`) for receivers without the app, served over plain HTTP because "browsers reject self-signed certificates" — [LocalSend protocol v2.2](https://github.com/localsend/protocol)
- Device types in protocol: mobile, desktop, web, headless, server (a "server" is a self-hosted 24/7 node) — [LocalSend protocol v2.2](https://github.com/localsend/protocol)
- Open feature request "Password send type" and an issue that restarting the server resets the wrong-PIN attempt counter show PIN handling is still evolving — [GitHub issue search results](https://api.github.com/search/issues?q=repo:localsend/localsend+security+OR+vulnerability+OR+CVE&per_page=8)
- Android Authority (June 2025) says LocalSend finds devices that Quick Share "struggles to locate", can send to several recipients at once, and still loses to Quick Share off the local network — [Android Authority via search result](https://www.androidauthority.com/quick-share-vs-localsend-3564831) (snippet only, article not opened)

#### PairDrop / Snapdrop (GPL-3.0, ~11.9k stars; last tag v1.11.2, Feb 2025; last push 2026-04-22)
- Browser-only (PWA, WebRTC/WebSocket, Node server). Persistent pairing by 6-digit code or QR; temporary public rooms by 5-letter code or QR; TURN server for devices behind NAT, so it works across public Wi-Fi, VPN, hotspot and the internet — [PairDrop README](https://github.com/schlagmichdoch/PairDrop)
- Send from the OS share menu, Windows context menu, Ubuntu Nautilus and a CLI; "paste text/files then choose the recipient"; multiple files shown as ZIP download; wake lock during transfer; warn before closing during transfer; paired devices can be renamed/unpaired — [PairDrop README](https://github.com/schlagmichdoch/PairDrop)

#### KDE Connect (desktop GPL, Android on F-Droid + Play, Windows via Microsoft Store; kdeconnect-kde tags v26.11.80 on 2026-11-12, Android v1.37.3 on 2026-11-11)
- Shared clipboard, notification sync with direct reply, share files and URLs, multimedia remote, virtual touchpad/keyboard, presentation remote, run commands, SMS access, "browse your phone files remotely", ring phone, battery level — [kdeconnect-kde README](https://github.com/KDE/kdeconnect-kde), [kdeconnect.kde.org](https://kdeconnect.kde.org/)
- Plugin list in the repo includes clipboard, sftp, notifications, mousepad, remotekeyboard, presenter, mpris, runcommand, lockdevice, screensaver-inhibit, virtualmonitor, shareinputdevices, findmyphone, systemvolume, contacts, sms — [plugins/CMakeLists.txt](https://raw.githubusercontent.com/KDE/kdeconnect-kde/master/plugins/CMakeLists.txt)
- Works over OpenVPN and Bluetooth; supports "pairing devices without automatic discovery" (manual IP) — [KDE Connect site](https://kdeconnect.kde.org/), [KDE UserBase](https://userbase.kde.org/KDEConnect)
- Android caveat: clipboard auto-sync on Android 10+ needs workarounds (log reading or a root Magisk module) because background clipboard reads are blocked — [KDE UserBase](https://userbase.kde.org/KDEConnect)
- GSConnect: a full KDE Connect protocol implementation for GNOME Shell (GPL-2.0, ~3.8k stars, last push 2026-10-18) with Nautilus/Chrome/Firefox integration; "no dedicated developers" — [GSConnect via search](https://github.com/ferdnyc/gnome-shell-extension-gsconnect), [GitHub API](https://api.github.com/repos/GSConnect/gnome-shell-extension-gsconnect)

#### Warpinator (GPL-3.0, ~1.6k stars, Linux Mint; 2.0.8 on 2026-11-24)
- Group code (shared secret, default "Warpinator") filters who sees whom; "Secure mode" = a unique 8-32 character group code; until set, autostart is disabled, every incoming transfer needs approval and the app exits after 60 minutes — [Warpinator README](https://github.com/linuxmint/warpinator)
- Optional compression (v1.2.0+) if both ends support it; manual connect by IP dialog; Android and Windows ports are unofficial (slowscript) — [Warpinator README](https://github.com/linuxmint/warpinator), [changelog](https://raw.githubusercontent.com/linuxmint/warpinator/master/debian/changelog)

#### Syncthing (MPL-2.0, ~90.8k stars, v2.1.7 on 2026-10-21)
- Folder types: send-receive, send-only, receive-only (with "Revert Local Changes"), plus an "Introducer" that auto-adds devices a trusted peer already knows, ignore patterns, file versioning, and untrusted (encrypted) devices that never see names or content — [folder types](https://docs.syncthing.net/users/foldertypes.html), [introducer](https://docs.syncthing.net/users/introducer.html), [untrusted devices](https://docs.syncthing.net/specs/untrusted.html)
- Android wrapper: the original syncthing-android repo is archived (last push 2024-12-03, 4.3k stars); a fork at `syncthing-android/syncthing-android` says "Support from 2025" — [archived repo via GitHub API](https://api.github.com/repos/Catfriend1/syncthing-android), [fork README](https://raw.githubusercontent.com/syncthing-android/syncthing-android/main/README.md)

#### Feem (closed source; v5)
- Claims TLS 1.3, full duplex (send and receive and chat simultaneously, to several devices), resumable transfers, Wi-Fi Direct or hotspot with no router, friendly random device names, "2M+ downloads"; packaged on App Store, Google Play, Mac App Store, Microsoft Store and Snap — [feem.io](https://feem.io/)
- v5 added QR scan of Wi-Fi credentials and free folder transfer (paid in v4) — [Softpedia/Feem update notes via search](https://www.softpedia.com/progChangelog/Feem-Changelog-220394.html)
- Feem now requests location permission at launch (blog post dated 2026-07-01) — [feem.io](https://feem.io/)

#### Send Anywhere, Xender, SHAREit (closed source)
- Send Anywhere: one-time 6-digit key or QR; link sharing (free link validity reported as 48 h, key as about 10 min, both from secondary/competitor pages); password protection and bigger uploads need Plus — [secondary search summary](https://toolradar.com/tools/send-anywhere) (unverified against official docs)
- Xender: Wi-Fi Direct or hotspot link, browser "Web Connect" by QR for PC; reviewers complain about ads, many permissions and battery drain — [TechRadar review](https://www.techradar.com/pro/software-services/xender-review), [Capterra reviews](https://www.capterra.com/p/245943/Xender/reviews/)

#### Newcomers 2025-2026
- Blip (closed, free tier; Android Authority hands-on 2026-04-25): Windows Explorer right-click "blip", Android/iOS share sheet, no accept prompt on the target if it is signed in and switched on ("instant"), 12 GB at 1.5 Gbps over Wi-Fi, works over the internet, send to another person by email address and the request appears on all their devices — [Android Authority](https://www.androidauthority.com/blip-hands-on-better-quick-share-airdrop-3659836/)
- Google Quick Share for Windows: v1.0.2555.1 (April 2026) lets you add files to a transfer in progress; visibility changeable from the tray icon; phone-to-PC automatic photo/video/audio backup over home Wi-Fi (same Google account, gradual rollout, reported by GIGA); Quick Share SDK announced for H1 2027 — [Android Authority](https://www.androidauthority.com/quick-shares-windows-app-now-looks-a-little-more-like-an-android-app-3661953/), [Google support](https://support.google.com/product-documentation/answer/14185560?hl=en), [GIGA](https://www.giga.de/tech/das-gab-s-bei-android-noch-nie-google-schaltet-lang-ersehnte-quick-share-funktionen-frei--01M6G42288TW7M154AP94945G5)
- Quick Share became compatible with AirDrop in November 2025 (Google's own implementation) — [Android Authority search result](https://androidauthority.com/bada-app-quick-share-interoperable-3670644/) via [Privacy Guides](https://www.privacyguides.org/news/2025/11/20/androids-quick-share-is-now-compatible-with-airdrop.md)
- Bada: an open-source Android app on GitHub that lets phones without Quick Share exchange files with Quick Share devices (only snippet seen; article blocked by Cloudflare) — [Android Authority](https://androidauthority.com/bada-app-quick-share-interoperable-3670644/)
- RQuickShare (GPL-3.0, ~3.7k stars, last push 2026-05-01): Rust Quick Share/Nearby Share client for Linux and macOS; LAN only; sends a Bluetooth advertisement to make Android start advertising mDNS because "Android doesn't broadcast its mDNS service all the time" — [RQuickShare README](https://github.com/Martichou/rquickshare)

#### What FastShare already has (grep-verified in repo)
- Text/link send and receive, received text auto-copied to clipboard on both sides; Windows has "Send clipboard" button — `app/src/main/java/com/fastshare/android/TransferController.kt:677-696`, `model/TextShare.kt`, `windows/FastShare.Windows/App.xaml.cs:103-131`, `MainWindow.xaml.cs:288-296`
- Android share-sheet targets `ACTION_SEND` and `SEND_MULTIPLE` — `app/src/main/AndroidManifest.xml:59-60`
- Windows Explorer context-menu verb `--send "%1"`, single-instance hand-off, tray icon, start-with-Windows via HKCU Run key — `windows/FastShare.Windows/Background/ShellMenu.cs:41-50`, `App.xaml.cs:47-50,189`, `Background/BackgroundHost.cs:16,58`
- Folder send (Android `transfer/FolderReader.kt`; receiver rebuilds nested folders with 16-level cap) — `windows/FastShare.Windows/Storage/PartialFileStore.cs:216-226`
- PC-shared folders browsable from the phone, pull files or folders, read-only vs writable shared folders, only paired PCs answer — `app/.../PcFoldersScreen.kt`, `network/PcFolderClient.kt:27-32`, `windows/.../Networking/PullShare.cs`, `Background/BackgroundHost.cs:34`
- Pairing, trusted devices (auto-accept from paired), unpair including remote unpair notice — `network/Pairing.kt:22-27`, `windows/.../Networking/TrustStore.cs:12`, `SettingsScreen.kt:194`, `LanTransferServer.kt` (remote-unpair callback)
- Resume of partial files (`resume` message with `offsetBytes`) and whole-file SHA-256 in `fileComplete` — `docs/protocol/FASTSHARE_V1.md:32-43`
- Peer avatars with a "visible to everyone vs paired only" setting; BLE link, QR/deep-link "Turbo" offer; Wi-Fi Direct and Windows hotspot links; Double Snap gesture send; image editor/crop; PDF/text previews; receive overlay — `DeviceProfile.kt:38`, `turbo/BleLink.kt`, `turbo/TurboOffer.kt`, `windows/.../Networking/TurboHotspot.cs`, `WifiDirectLink.cs`, `snap/`

### Inferences
- Features FastShare genuinely lacks per grep (zero hits): favourites or pinned devices, send to multiple devices at once, browser/link receive, notification mirroring (no `NotificationListenerService`), folder watching or sync (no `FileObserver`/`FileSystemWatcher`), remote input/media control, Quick Settings tile (no `TileService`), CLI beyond the `--send` verb, update check, localisation (only `values/strings.xml`).
- "Paired = trusted = auto-accept" already covers what LocalSend calls favourites + auto-accept; the missing piece is user-curated ordering/pinning in the device list, which is cheap.
- Blip's "no accept prompt when the target is signed in" is the same zero-touch model as FastShare's trusted auto-accept; FastShare's difference is that it needs no account or internet.
- KDE Connect's clipboard sync is blocked on Android 10+ by background-clipboard restrictions, so a "live clipboard sync phone to PC" would need a foreground action (share-sheet, tile, or notification button); phone-to-PC-only push already works via the received-text path.

### Gaps
- Official Send Anywhere, Xender and SHAREit feature docs could not be fetched; their feature lists above are secondary.
- Feem's "Feem Web"/PIN browser mode is not confirmed by any primary source I saw.
- I did not open the LocalSend `prepare-upload` PIN rate-limit code, so how many wrong PIN attempts are allowed is unknown.

## 2. How do the peers handle pairing, encryption, trust, filename risks, and what audits or CVEs exist?

### Takeaway
Peers split into three trust models: LocalSend (self-signed certificate, fingerprint as identity, no out-of-band verification documented, optional PIN), Syncthing/KDE Connect (certificate fingerprint pinned after explicit pairing) and Warpinator (shared group code). The recurring real-world bugs are not crypto but input handling: path traversal on save (LocalSend fixed one in v1.17.0; KDE Ark/Warpinator-style symlink issues), packet-parsing DoS and device impersonation (KDE Connect, 2025-2026 advisories), plain-HTTP updates and file overwrite (SHAREit 2021). FastShare's code-comparison pairing with commit-before-reveal and mutual-TLS is stronger than LocalSend's default, but it does not strip bidirectional-override characters from filenames and has no wrong-PIN/flood limits beyond an 8-connection semaphore.

### Cited Findings
- LocalSend: fingerprint is the SHA-256 of the self-signed certificate (HTTPS) or a random string (HTTP); "used to avoid self-discovery and to remember devices" — [protocol v2.2](https://github.com/localsend/protocol); a Hacker News thread notes the docs do not show the fingerprint being compared out-of-band, so a man-in-the-middle is not excluded on first contact — [Brian Lovin HN mirror via search](https://brianlovin.com/hn/37938183) (commentary, not authoritative)
- LocalSend v1.17.0 (2025-02-20): "fix: path traversal vulnerability when saving files" — [v1.17.0 release](https://github.com/localsend/localsend/releases/tag/v1.17.0)
- LocalSend v1.18.2: "do not follow HTTP redirects sent by peers"; v1.19.0: limit simultaneous incoming connections (resource exhaustion), prevent senders without a client certificate impersonating favourite devices when sharing via link, sanitise remote text shown in the CLI terminal, strip request URLs from errors so the PIN is not exposed, 5 s connection-setup limit for pinned HTTP clients — [v1.18.2](https://github.com/localsend/localsend/releases/tag/v1.18.2), [v1.19.0](https://github.com/localsend/localsend/releases/tag/v1.19.0)
- LocalSend added a SECURITY.md in June 2026 (issue 3117); I found no published third-party audit — [issue search](https://api.github.com/search/issues?q=repo:localsend/localsend+security+OR+vulnerability+OR+CVE&per_page=8)
- KDE Connect advisories on kde.org: 2020-10-02 DoS by packet manipulation; 2025-04-18 device fingerprint brute-forceable due to truncation, crafted packet changes device info, crafted device IDs crash Android app, packet causes two paired devices to unpair; 2025-11-28 impersonation of paired devices bypassing authentication; 2026-10-30 malformed packets can crash the app and flood D-Bus — [KDE security advisories](https://kde.org/info/security/)
- KDE Connect protocol: JSON packets, `deviceName` 1-32 chars with no punctuation, payloads over a separate TCP connection, "idempotent" packet handling — [Valent protocol reference](https://valent.andyholmes.ca/documentation/protocol.html)
- Syncthing: all traffic TLS; device ID = SHA-256 of certificate compared with a preset list at connection; untrusted-device encryption hides file names and data (beta); local discovery is UDP broadcast on port 21027 (IPv4) and multicast ff12::8384 (IPv6) every 30 s, global discovery defaults on and leaks device ID plus IP to the discovery server — [security principles](https://docs.syncthing.net/users/security.html), [local discovery v4](https://docs.syncthing.net/specs/localdisco-v4.html)
- Warpinator: incoming-folder isolation with Landlock or bubblewrap because "incoming files can be manipulated by a sender" using symlinks; legacy mode still analyses incoming transfers; fake sites warpinator[.]com/.net push malware — [Warpinator README](https://github.com/linuxmint/warpinator)
- PairDrop: pairing via shared secrets; transfers P2P over WebRTC; accept prompt before transfer — [PairDrop README](https://github.com/schlagmichdoch/PairDrop)
- SHAREit (Trend Micro, disclosed Feb 2021): APK downloaded over plain HTTP could be swapped (MitM), arbitrary writes into the app's data folder, patch claimed 2021-02-19; earlier (Feb 2019, RedForce) authentication bypass and arbitrary file download — [Trend Micro](https://www.trendmicro.com/en_us/research/21/b/shareit-flaw-could-lead-to-remote-code-execution.html), [The Hacker News](https://thehackernews.com/2021/02/unpatched-shareit-android-app-flaw.html)
- Xender and SHAREit reviews flag many permissions; local-network permissions cited as a concern — [Capterra](https://www.capterra.com/p/245943/Xender/reviews/), [MobiKin comparison](https://www.mobikin.com/mobile-phone/xender-vs-shareit.html)
- FastShare: pairing shows a comparison code the user checks on both screens; the starting device commits to its random value first so a man-in-the-middle cannot grind matching codes; both must confirm — `app/src/main/java/com/fastshare/android/network/Pairing.kt:22-27`
- FastShare: TLS 1.2/1.3 receiver "Both ends prove their identity" with client certificates; at most 8 concurrent connections and 1 active transfer slot — `windows/FastShare.Windows/Networking/LanTransferServer.cs:28,61-63,242`, `Networking/Pairing.cs:123-125`
- FastShare filename handling: Windows `SanitizeFileName` keeps only the leaf, replaces invalid and control characters, trims trailing dots/spaces, caps at 180, prefixes reserved device names (CON, NUL, COM1...), `SanitizeFolder` drops `.`/`..` and caps depth at 16 — `windows/FastShare.Windows/Storage/PartialFileStore.cs:216-245`; Android `safeFileName` replaces control chars and `\ / : * ? " < > |`, strips leading dots, caps at 240, de-dups with " (1)" — `app/.../transfer/TransferEngine.kt:311-331`
- FastShare: whole-file SHA-256 verification before saving, and partial files kept private — `docs/protocol/FASTSHARE_V1.md:34`, `README.md`

### Inferences
- By code reading only (no test run): neither sanitiser removes Unicode format characters such as U+202E (right-to-left override), which makes `invoice\u202Efdp.exe` display as `invoiceexe.pdf`; `char.IsControl` and the Android `\u0000-\u001F` range do not cover category Cf. A grep for `202E|Bidi|IsFormat` found nothing. This is the "hidden extension" class the task asked about.
- No peer in the set documents a warning for executable types (.exe/.msi/.apk/.lnk) on receive; FastShare's Android Develop screen lists installer extensions (`DevelopScreen.kt:142`) but that is for display, not a safety prompt. A single "this is an app/script" badge before auto-opening would beat every peer here.
- The 2025-2026 KDE Connect advisories (truncated fingerprint, impersonation, malformed-packet DoS) argue for keeping FastShare's full-length fingerprint comparison, strict frame-size limits (already stated in `FASTSHARE_V1.md:24`) and the connection cap, and for fuzzing the UDP discovery parser, which accepts broadcast from anyone on the LAN.
- FastShare has no rate limit or lockout (grep for rate/lockout/too many: zero hits); the LocalSend issues on PIN attempt counters show this is where drop-box or PIN features go wrong.
- LocalSend's Warpinator-style lesson: trust UI must say who is asking; KDE requires device names to be quoted in the UI for the same reason (spoofed names).

### Gaps
- No published third-party audit found for LocalSend, PairDrop, Warpinator or Feem (not found does not mean none exist).
- I did not verify Syncthing's CVE list or Feem's certificate model; Feem only claims TLS 1.3.
- I could not confirm whether SHAREit or Xender have had 2025-2026 advisories.

## 3. How do the peers discover devices and reach speed, and how do they cope with AP isolation, VPN and guest Wi-Fi?

### Takeaway
Everyone discovers on the LAN with multicast or broadcast plus a unicast fallback, and nearly everyone's answer to AP isolation or guest Wi-Fi is "turn it off or use a hotspot/Wi-Fi Direct". Only PairDrop (TURN) and Blip (internet) work through isolation by design, and Quick Share/RQuickShare use Bluetooth to wake Android's mDNS. FastShare already has the strongest router-free story (Wi-Fi Direct, Windows hotspot, BLE, QR offer); its discovery is IPv4 UDP broadcast only and it has no manual IP, IPv6 or mDNS fallback.

### Cited Findings
- LocalSend discovery: UDP multicast 224.0.0.167:53317 (chosen inside 224.0.0.0/24 "because some Android devices reject any other multicast group"), announce then HTTP `/register` reply, fallback to HTTP scan "sent to all local IP addresses" when multicast fails; TCP 53317 — [protocol v2.2](https://github.com/localsend/protocol)
- LocalSend troubleshooting: disable AP isolation (guest networks especially), set Windows network to Private, allow LAN traffic in a VPN, use manual IP and "add to favorites so it is probed directly", use 5 GHz and disable encryption for speed; Android receive speed is a known slow path (SAF stream issue) — [LocalSend README](https://github.com/localsend/localsend/blob/main/README.md)
- LocalSend v1.18.2 fixed multicast-less networks (compat), restarts server/multicast when it dies or the app resumes, ignores system proxies; v1.19.0 ranks link-local IPv6 after IPv4 when dialling; Android 17 needs the `ACCESS_LOCAL_NETWORK` permission (v1.18.1 hotfix) — [v1.18.2](https://github.com/localsend/localsend/releases/tag/v1.18.2), [v1.19.0](https://github.com/localsend/localsend/releases/tag/v1.19.0), [v1.18.1](https://github.com/localsend/localsend/releases/tag/v1.18.1)
- LocalSend v1.18.0: "faster transfers for slow receiving devices", receive/send of many files no longer freezes; sends use parallel uploads per the protocol — [v1.18.0](https://github.com/localsend/localsend/releases/tag/v1.18.0), [protocol](https://github.com/localsend/protocol)
- Feem: UDP 45001 and TCP 45001/45002; public Wi-Fi (hotels, cafes) "usually block" it, so use its Wi-Fi Direct; VPN on mobile may block it; claims 148 MB/s in its demo and "50x faster than Bluetooth" (marketing) — [Feem connectivity help](https://feem.io/en/pages/connectivity-issues), [feem.io](https://feem.io/)
- Warpinator: TCP 42000 transfers and 42001 auth, zeroconf (UDP 5353), optional compression for speed, devices must share a subnet — [Warpinator README](https://github.com/linuxmint/warpinator)
- Syncthing: local discovery by IPv4 broadcast/IPv6 multicast every 30-60 s; global discovery servers plus relays for NAT — [local discovery v4](https://docs.syncthing.net/specs/localdisco-v4.html), [security page](https://docs.syncthing.net/users/security.html)
- KDE Connect: UDP identity broadcast with `tcpPort` then TLS; "supports VPNs" for networks that block device-to-device traffic; manual IP pairing; Bluetooth transport — [Valent protocol](https://valent.andyholmes.ca/documentation/protocol.html), [kdeconnect.kde.org](https://kdeconnect.kde.org/), [UserBase](https://userbase.kde.org/KDEConnect)
- PairDrop: WebRTC with TURN so it works across public Wi-Fi, company networks, VPN, iCloud Private Relay and mobile hotspots — [PairDrop README](https://github.com/schlagmichdoch/PairDrop)
- RQuickShare: Bluetooth advertisement makes Android announce mDNS; LAN only — [RQuickShare README](https://github.com/Martichou/rquickshare)
- Blip: reached 1.5 Gbps over Wi-Fi in one reviewer's test and works across the internet — [Android Authority](https://www.androidauthority.com/blip-hands-on-better-quick-share-airdrop-3659836/)
- Xender: Wi-Fi Direct or hotspot link, no mobile data used; reviewers report battery drain on large transfers — [TechRadar](https://www.techradar.com/pro/software-services/xender-review)
- FastShare discovery: IPv4 UDP broadcast to per-interface broadcast addresses, fallback 255.255.255.255 — `windows/FastShare.Windows/Networking/LanDiscoveryService.cs:62-70,117-119,163`, `app/.../network/LanDiscoveryService.kt:51-65,125`; no hits for NsdManager, mDNS, MulticastSocket, IPv6 or manual-IP entry
- FastShare fast-link layer: Wi-Fi Direct (with Android 12 location / 13+ Nearby-devices permission handling), Windows hotspot, BLE advertise/scan, Turbo QR/deep-link offer, phone-to-phone link host, wake lock and battery-optimisation guidance — `MainActivity.kt:290`, `turbo/*.kt`, `windows/.../Networking/TurboHotspot.cs`, `TurboCoordinator.cs`, `WifiDirectLink.cs`, `BackgroundSetup.kt`
- FastShare TLS transfer bound to a selected local IPv4 address; Android server accepts with a thread pool and rejects extra connections — `LanTransferServer.cs:28`, `LanTransferServer.kt:226`

### Inferences
- Broadcast-only discovery fails on networks that block broadcast but allow multicast, and does nothing for IPv6-only or guest segments; LocalSend's three-tier model (multicast, HTTP subnet scan, manual IP/favourites) plus a per-device reachability readout (v1.19.0) is the diagnostic UX worth copying.
- Android Authority's "Quick Share struggles to locate devices" and RQuickShare's mDNS-wake trick both point at discovery latency being the key experience gap versus Quick Share; FastShare's BLE wake already addresses that class of problem.
- Nothing in the peer set offers a router-free phone-to-PC link as strong as FastShare's Wi-Fi Direct/hotspot path; Feem and Xender only offer the hotspot/Wi-Fi Direct route manually, with QR for credentials in Feem v5.
- For AP isolation specifically, only an internet relay (PairDrop TURN, Blip) or a self-created link (hotspot, Wi-Fi Direct) works; relay is out of FastShare's local-only brief, so the answer remains the existing Turbo links, and a clear "your Wi-Fi blocks devices from seeing each other, use direct link" message.

### Gaps
- No peer publishes parallel-stream counts or throughput benchmarks I could cite besides marketing and one reviewer's 1.5 Gbps figure; no independent speed comparison found.
- Xender/SHAREit discovery internals not sourced.
- Whether Android 17's `ACCESS_LOCAL_NETWORK` permission affects FastShare was not checked in the manifest.

## 4. What are the maintenance signals: cadence, licence, packaging, localisation?

### Takeaway
LocalSend and Syncthing ship constantly and are in every channel (winget, Store, F-Droid, Play); KDE Connect ships weekly-ish on Android and is on F-Droid, Play and the Microsoft Store. PairDrop, GSConnect and Warpinator are in maintenance mode. FastShare has no installer, signing, store or winget packaging and a single-language UI.

### Cited Findings
- LocalSend: Apache-2.0; ~100.8k stars; releases 2024-11 (v1.16), 2025-02 (v1.17), then 2026-08-10 (1.18.0), 08-12, 08-21, 2026-11-24 (1.19.0); ~1,042 open issues; Winget, Scoop, Chocolatey, EXE installer, portable ZIP, Microsoft Store, Play Store, F-Droid, APK, App Store, Flathub, Snap, AUR, Homebrew; "does not have auto-update"; Windows binaries signed through SignPath Foundation, approved manually; translations via Weblate; Android 7+, Windows 10+ — [LocalSend README](https://github.com/localsend/localsend/blob/main/README.md), [releases API](https://api.github.com/repos/localsend/localsend/releases), [CODE_SIGNING.md](https://raw.githubusercontent.com/localsend/localsend/main/CODE_SIGNING.md)
- Language additions are routine (Armenian in 1.18.2; Belarusian and Irish in 1.18.1) — [v1.18.2](https://github.com/localsend/localsend/releases/tag/v1.18.2), [v1.18.1](https://github.com/localsend/localsend/releases/tag/v1.18.1); total language count not retrieved
- PairDrop: GPL-3.0, ~11.9k stars, tags Feb 2025 (v1.11.x), last push 2026-04-22, Weblate translations — [PairDrop README](https://github.com/schlagmichdoch/PairDrop), [GitHub API](https://api.github.com/repos/schlagmichdoch/PairDrop)
- Warpinator: GPL-3.0, ~1.6k stars, 2.0.6 (2026-11-10), 2.0.7 (11-16), 2.0.8 (11-24), mostly translation and discovery fixes; Android and Windows ports are unofficial — [changelog](https://raw.githubusercontent.com/linuxmint/warpinator/master/debian/changelog), [README](https://github.com/linuxmint/warpinator)
- KDE Connect: desktop v26.11.80 (2026-11-12), Android v1.37.1-1.37.3 in Nov 2026; Play Store, F-Droid, App Store, Microsoft Store for Windows (Windows described as not yet an official release in the repo README, though a Store listing exists) — [KDE tag API](https://invent.kde.org/api/v4/projects/network%2Fkdeconnect-android/repository/tags?per_page=3), [kdeconnect-kde README](https://github.com/KDE/kdeconnect-kde)
- Syncthing: MPL-2.0; v2.1.7 on 2026-10-21; push 2026-11-25; Android is a separate wrapper whose main repo was archived Dec 2024 — [GitHub API](https://api.github.com/repos/syncthing/syncthing)
- RQuickShare: GPL-3.0, last push 2026-05-01; GSConnect: GPL-2.0, last push 2026-10-18 — [RQuickShare API](https://api.github.com/repos/Martichou/rquickshare), [GSConnect API](https://api.github.com/repos/GSConnect/gnome-shell-extension-gsconnect)
- Feem: App Store, Play, Mac App Store, Microsoft Store, Snap; news item dated 2026-07-01 — [feem.io](https://feem.io/)
- FastShare: Windows output is a self-contained single-file exe plus native DLLs in `dist/windows/` and an APK in `dist/`; README gives a `dotnet publish` command only; no MSIX/winget/installer files found; Android resources contain only `values` and `values-night` (no translations) — `dist/`, `README.md`, `app/src/main/res/`

### Inferences
- SignPath Foundation free signing for open-source projects is how LocalSend avoids SmartScreen warnings; it is a realistic route for FastShare's exe once the repo is public.
- Android 17 permission breakage hit LocalSend in a hotfix, so a quick compatibility pass is a standing cost for any LAN app on Android.
- LocalSend's lack of auto-update is a stated weakness ("recommended to download from an app store"); FastShare's no-update-check is the same gap, and a package-manager route (winget) mitigates it.

### Gaps
- Exact LocalSend language count, Feem and Send Anywhere release cadence, and Xender/SHAREit update cadence were not retrieved.
- Play Store and F-Droid listing pages were not fetched directly (F-Droid API lookup for Syncthing returned NOT_FOUND).

## 5. What is worth copying, what to avoid, and does it matter for "instant, fast, background, zero-touch"?

### Takeaway
Highest value for zero-touch: LocalSend-style per-device reachability diagnostics and manual/favourite probing, a Blip-style Explorer/share-sheet send with no accept step for trusted devices (FastShare has most of this), a browser "receive via link" fallback for non-FastShare devices, and security hardening (bidi/executable handling, connection and PIN limits). Avoid ads, broad permissions, plain-HTTP updates, public default shared secrets, and heavy KDE-style remote-control scope.

### Cited Findings
(Feature ratings below combine the cited peer facts above with FastShare repo checks; "Matters" is my judgement against the instant/fast/background/zero-touch goal.)

| Idea (peer) | FastShare today | Matters for instant/fast/background/zero-touch? |
|---|---|---|
| Trusted auto-accept (LocalSend favourites, Blip) | Have: paired = auto-accept (`TrustStore.cs:12`) | High, zero-touch |
| Explorer right-click + share-sheet send (PairDrop, Blip, LocalSend share sheet) | Have: `ShellMenu.cs`, `ACTION_SEND` | High, instant |
| Android background transfer, Quick Settings tile (LocalSend 1.18) | Have foreground service/BootReceiver; no tile (no `TileService`) | High (tile is a one-tap entry); medium |
| Reachability diagnostics per device, HTTPS badge (LocalSend 1.19) | Have a Develop/diagnostics screen and AppLog; no per-device reachability | Medium, speeds up fixing "device not visible" |
| Manual IP / favourite probing, hashtag codes (LocalSend, KDE, Warpinator) | Missing | Medium, rescues broadcast-blocked networks |
| mDNS/multicast, IPv6 (LocalSend, Warpinator, RQuickShare) | Missing (broadcast only) | Medium; IPv6 low for home LANs |
| Browser receive/send via link (LocalSend, PairDrop) | Missing | Low for core flow, high for "friend without the app" |
| Receive-only drop box / visibility modes (Quick Share tray visibility, Warpinator) | Partial: avatar visibility setting only; no receive-only/visibility mode | Medium; privacy for zero-touch receivers |
| Send to several devices at once (LocalSend, Feem full duplex) | Missing | Medium |
| Add files to a transfer in progress (Google Quick Share Windows 2026) | Missing | Low-medium |
| Auto photo backup phone to PC (Google Quick Share 2026) | Missing | High for "background" but a new feature class (see folder sync) |
| Folder sync / receive-only folders (Syncthing) | Missing | Medium, big scope; only a narrow "camera roll to PC" watch fits |
| Notification mirroring, clipboard sync, remote input (KDE Connect) | Missing | Low for file sharing; clipboard push already partly done |
| PC folders browsable from phone (KDE sftp) | Have (`PullShare`) | Medium |
| Group code / secure mode defaults (Warpinator) | n/a (code-comparison pairing) | Avoid a default public secret |
| Resume, checksums (Feem, LocalSend opt-in) | Have both | High for big files; note LocalSend made checksums opt-in for speed |
| Compression (Warpinator) | Missing | Low for already-compressed media |
| Signed Windows binaries, winget/Store (LocalSend) | Missing | Matters for trust and silent install |
| Localisation via Weblate (LocalSend, PairDrop, Syncthing) | Missing | Low for current goals |

Evidence for the "avoid" list:
- Ads, many permissions and battery drain cited for Xender; security flaws for SHAREit — [TechRadar](https://www.techradar.com/pro/software-services/xender-review), [Trend Micro](https://www.trendmicro.com/en_us/research/21/b/shareit-flaw-could-lead-to-remote-code-execution.html)
- Feem asking for location permission on launch drew a public explanation (2026-07-01) — [feem.io](https://feem.io/)
- LocalSend "hashtag codes" were removed and then restored in 1.19.0, and checksums flipped from default-on to opt-in, showing friction around both features — [v1.19.0](https://github.com/localsend/localsend/releases/tag/v1.19.0)
- Warpinator's default group code is the public string "Warpinator" and it only becomes safe after the user changes it; the app forces approvals and a 60-minute exit until then — [Warpinator README](https://github.com/linuxmint/warpinator)
- Syncthing global discovery leaks device ID plus IP by default — [security page](https://docs.syncthing.net/users/security.html)

### Inferences
- Copy first (small, high zero-touch value): pinned/ordered devices, manual-IP-and-probe fallback, per-device reachability readout, Quick Settings tile, bidi/executable-file safety badge, connection/PIN limits, winget plus SignPath signing.
- Copy later (larger): browser receive via link, receive-only/visibility modes with a "drop box" folder, send to multiple devices, narrow camera-roll-to-PC auto backup as the sanctioned subset of Syncthing-style sync.
- Skip: notification mirroring, remote touchpad/keyboard, run-commands, SMS (KDE Connect's scope; also its biggest advisory surface), accounts and cloud relay, ads.
- FastShare's strongest differentiators over every peer here remain the router-free fast links (Wi-Fi Direct, hotspot, BLE wake, QR offer), the commit-before-reveal comparison-code pairing and the receive overlay; none of the open-source peers have an equivalent of the Turbo link layer.

### Gaps
- No usage or satisfaction data for individual features (e.g. how many people use LocalSend's PIN or receive-via-link).
- Whether a Windows share-sheet (package identity, MSIX) integration is feasible for FastShare's unpackaged single-file exe was not researched.
- The 2025-2026 newcomer list may be incomplete: only Blip, Bada, RQuickShare and Google's updates surfaced, from a few searches.
