# Samsung Quick Share and Android OEM sharing features: inventory for a speed-first Android + Windows alternative

Scope notes. Research date 2026-11-25. Vendor claims are labelled "vendor claim"; independent measurements are labelled "independent" and are rare. Several news pages (Android Authority, Huawei/Honor sub-pages) could not be fetched in full (403 or search-summary only); those items are flagged. FastShare status comes from grep of `app/src/main` and `windows/FastShare.Windows` on branch `speed-choice-and-polish` (uncommitted work included) plus the earlier report [FastShare feature gap analysis](E:/opensorce_airdrop_quickshare_alternative/reports/FastShare%20feature%20gap%20analysis.md). Items already covered by that report (Direct Share and Quick Settings tile, Windows hotkey/paste-to-send, auto screenshot delivery, Mark-of-the-Web, target API 36, firewall self-check) are not repeated here.

## 1. Samsung Quick Share: what it actually offers (share to contacts, link, Private Share, visibility, Windows, Watch, Smart View, One UI 6-8.5)

### Takeaway
Samsung Quick Share is three products in one: a nearby Wi-Fi Direct sender, a cloud-link/contact sender (3 GB per file, 2-day link, Samsung account), and Private Share (expiry, no-save/no-screenshot, revoke, but only 20 files / 200 MB). Its main weaknesses for a speed-first app are that receiving needs the screen on and visibility set, mobile-to-mobile works only for Galaxy on Samsung's own page, and the Windows app is tied to Intel Wi-Fi/Bluetooth drivers. In 2026 it added AirDrop interop (One UI 8.5).

### Cited Findings
- Share to nearby devices: the user taps a device on screen and "file sharing will automatically start"; Samsung describes sharing with Galaxy devices, supported Android devices, and PCs from other manufacturers — [Samsung US Quick Share page](https://www.samsung.com/us/apps/quick-share/) (vendor claim)
- Share to contacts works "even from a distance" via the contacts list (needs internet, not proximity) — [Samsung US Quick Share page](https://www.samsung.com/us/apps/quick-share/)
- Link/QR/contact sharing limits: up to 1,000 files per send, 3 GB per file, 5 GB per day, link "will expire after two days", sender needs a Samsung account, both devices need internet, executables (.exe, .com, .bat, .cmd, .vbs, .reg, .msi) are blocked — [Samsung US Quick Share page, footnote 3](https://www.samsung.com/us/apps/quick-share/)
- iOS users can still receive from a Galaxy via the nearby list or a QR code (web link route) — [Samsung US Quick Share page](https://www.samsung.com/us/apps/quick-share/)
- Samsung's page also states a default expiration of 2 days and "a maximum of 7 days" in the Private-sharing expiry section; a third-party guide describing 1 to 7 day options is consistent with that, but the page does not say in that passage whether the 7-day maximum applies to link sharing or only Private sharing — [Samsung US Quick Share page](https://www.samsung.com/us/apps/quick-share/) (ambiguous)
- Private sharing: set expiration time and date, "prevent recipients from screenshotting, saving and resending files"; turned on from the "More options" menu on the Quick Share screen before choosing the recipient; available on Galaxy phones, tablets and Books; limit 20 files and 200 MB per Private share — [Samsung US Quick Share page](https://www.samsung.com/us/apps/quick-share/)
- Private Share management: expiry can be set before sending (Settings > Apps > Quick Share > Set expiration) or after (Private sharing history > recipient > file > Change expiry date); "Revoke shared files" blocks the recipient from seeing the file; it warns when you are about to share an image containing personal info such as an ID card; if not preinstalled it is downloadable from Galaxy Store — [Samsung US support: Private Share](https://www.samsung.com/us/support/answer/ANS10007269)
- Privacy side feature: Auto Blocker with Maximum restrictions strips location data from images shared from Gallery — [Samsung US support: Private Share](https://www.samsung.com/us/support/answer/ANS10007269)
- Receiving rules ("Receive in background" behaviour): the receiving device's screen must be turned on and "Who can share with you" must be "Contacts only" or "Anyone nearby"; devices signed in to the same Samsung account can receive from each other at any time regardless of the setting — [Samsung US Quick Share page FAQ](https://www.samsung.com/us/apps/quick-share/)
- "Contacts only" means Samsung-account users saved in your contacts; there is also a "No one" option; a regional page describes an "Available only for 10 minutes" checkbox that reverts to Contacts only/No one — [Samsung PH Quick Share page](https://www.samsung.com/ph/apps/quick-share) (surfaced via search summary only; the full page was not read)
- Samsung's own FAQ says "For mobile devices and tablets, only Galaxy products are currently supported. For PCs, both Galaxy products and Windows PCs from other brands are supported" — [Samsung US Quick Share page FAQ](https://www.samsung.com/us/apps/quick-share/) (likely stale because Google's 2024 merger made Quick Share one app; see Q3 for interop)
- Windows requirements: Windows 10 2004 or later, Intel Bluetooth driver 22.50.02+, Intel Wi-Fi driver 22.50.07+; Galaxy Books (including Qualcomm PCs from 2020 on) and other-brand PCs with Intel Bluetooth/Wi-Fi; "restrictions on some or all functions" by model — [Samsung US Quick Share page](https://www.samsung.com/us/apps/quick-share/)
- Windows app split: Google stopped supporting Samsung PCs in its Quick Share app on 2025-05-28 and redirected them to Samsung's own app — [SamMobile](https://www.sammobile.com/news/quick-share-users-on-samsungs-galaxy-book-pcs-need-to-make-a-change/); Samsung's earlier Windows app only worked well on Galaxy Book / Intel networking hardware while Google's worked on broad PCs — [9to5Google](https://9to5google.com/2024/02/01/samsung-quick-share-nearby-share-windows-merger/?extended-comments=1)
- AirDrop interop in Samsung Quick Share: on Galaxy S26, "Share with Apple devices" is on by default; the iPhone must set AirDrop to "Everyone for 10 minutes"; to receive from an iPhone the Galaxy must be on the Quick Share receiving screen or set to "Everyone (Only for 10 minutes)" — [Samsung US Quick Share page, footnote 4](https://www.samsung.com/us/apps/quick-share/)
- Version: AirDrop arrived with One UI 8.5 (S26 launch update from late March 2026, Korea first, then US; stable One UI 8.5 to S25); sources differ on which Galaxy A/Z/Tab models get it — [Android Central](https://www.androidcentral.com/phones/samsung-galaxy/galaxy-s26-airdrop-support-update-starts-rolling-out); [SamMobile](https://www.sammobile.com/news/one-ui-8-5-your-galaxy-phone-now-supports-airdrop/)
- Samsung Flow (older companion app): Smart View (phone screen on tablet/PC), Handover, Notification Sync with replies from the PC, register up to three tablets/PCs — [Samsung Korea Flow page](https://www.samsung.com/sec/apps/samsung-flow) (search summary; legacy, current Galaxy Book support unconfirmed)
- Link to Windows/Phone Link app streaming into PC windows is limited to Samsung phones and tablets — [Microsoft support](https://support.microsoft.com/en-us/windows/apps/phonelink/seamlessly-transfer-content-between-your-devices) (via search summary of related sources; Samsung connected-experience page [Samsung](https://www.samsung.com/us/mobile/connected-experience/) lists the ecosystem features but was not read in full)
- Speed. No Samsung-published MB/s number was found. Third-party figures: a MobileTrans comparison says about 20 MB/s ([MobileTrans](https://mobiletrans.wondershare.com/android-transfer/quick-share-vs-nearby-share.html), low-quality vendor-blog); one user test of 1.21 GB between Galaxy phones measured about 33 MB/s versus 54.71 MB/s for plain Wi-Fi Direct ([scribe.disroot.org post](https://scribe.disroot.org/post/633392), single anecdotal test). Google's own Windows app is reported at about 30 MB/s without a shared network — [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451) (cited from the earlier FastShare report; page returned 403 here)

### Inferences
- The only Quick Share behaviours that make it "less than zero-touch" are the screen-on receive requirement and the visibility toggle; these are the openings for FastShare's background receiver and trusted auto-accept. FastShare already has both (foreground service, "Accepts automatically", "Only my devices" in `SettingsScreen.kt` line ~166).
- Share-sheet UI detail (contacts row above nearby row, "Visible to" timer, device-name chips) is not described textually on the pages read; I did not find a primary source describing the exact One UI 6-8 share-sheet layout, Galaxy Watch sharing, or Smart View-to-TV in Quick Share (see Gaps).
- Samsung's cloud-link path (3 GB, 2 days, Samsung account, internet both ends) is the opposite of FastShare's router-free, account-free model; it is a convenience for recipients without the app, not a speed feature.

### Gaps
- No primary source read on One UI 6/7/8 changes specifically (only One UI 8.5 AirDrop); Samsung Newsroom pages were not fetched.
- Galaxy Watch sharing, Smart View, QR UI and exact share-sheet layout not verified from a primary source.
- No independent controlled benchmark of Samsung Quick Share vs other tools; the 20/33 MB/s numbers above are weak sources.

## 2. Xiaomi: Mi Share / Xiaomi Share, HyperConnect, PC features, NFC tap

### Takeaway
Xiaomi's strongest differentiators are NFC "Touch to share" (including to iPhone and for Wi-Fi passwords and contacts) and, since 2026-06, AirDrop through Google's Quick Share on HyperOS 3. Its PC story is split between Microsoft Phone Link on supported models and Xiaomi's own HyperConnect, with weak primary documentation and a German review concluding it adds little for Windows users.

### Cited Findings
- Xiaomi's own FAQ: Xiaomi Share transfer speed "approximately 20 MB/s"; 100 photos about 10 MB/s; single file about 20 MB/s; maximum 300 files per transfer; no compression; speed depends on device and Wi-Fi — [Xiaomi Share FAQ](https://www.mi.com/global/support/faq/details/KA-717266/) (vendor claim)
- "Touch to share" (NFC) supports photos/videos, files, Wi-Fi passwords, contacts, web pages; devices can be pulled apart after the tap without interrupting the transfer; compressed files and no file-size limit; it does not share captive-portal Wi-Fi networks; the FAQ also describes Touch to share from a Xiaomi phone to an iPhone — [Xiaomi Share FAQ](https://www.mi.com/global/support/faq/details/KA-717266/)
- AirDrop compatibility in Xiaomi Quick Share: Xiaomi's HyperOS account announced on 2026-06-01; first on Xiaomi 17T Pro, then "gradually" to other Xiaomi phones; iPhone must be set to "Everyone for 10 minutes" — [9to5Google](https://9to5google.com/2026/06/01/xiaomi-17t-pro-airdrop-support/); [GSMArena](https://www.gsmarena.com/xiaomi_joins_the_airdrop_party-news-73079.php) (search result; not read in full)
- Before that, Xiaomi offered a separate "Xiaomi Interconnectivity" app for Apple devices (search summary, secondary) — [Xataka Movil](https://www.xatakamovil.com/xiaomi/xiaomi-confirma-anuncio-esperado-compatibilidad-airdrop-apple-esta-aqui-no-para-todos)
- Cross-device copy/paste and drag-and-drop with Windows work through Microsoft Phone Link on select Xiaomi models (the support page names Xiaomi 14T series); Microsoft's page says touch or pen drag is not supported and large text pastes may fail — [Microsoft Phone Link support](https://support.microsoft.com/en-us/windows/apps/phonelink/seamlessly-transfer-content-between-your-devices)
- Phone-to-PC drag in Phone Link is limited: "You can currently drag from your phone's Gallery app or from the Samsung My Files app only"; PC-to-phone drag lands in Downloads and a repeat drag makes a duplicate copy — [Microsoft Phone Link support](https://support.microsoft.com/en-us/windows/apps/phonelink/seamlessly-transfer-content-between-your-devices)
- HyperConnect clipboard sync and HyperOS 2 requirement: described by a Wondershare tutorial, not by Xiaomi; Gizmochina reported HyperConnect as China-only HyperOS 2 at one point; SmartZone concluded "no added value" for Windows users — [Wondershare](https://drfone.wondershare.com/android-xiaomi/how-to-use-xiaomis-super-clipboard-to-copy-across-devices.html); [SmartZone](https://www.smartzone.de/xiaomi-hyperconnect-test/) (secondary and conflicting)
- History: Xiaomi, OPPO and vivo formed a cross-brand file-transfer alliance in 2019 (Bluetooth pairing, Wi-Fi transfer up to 20 MB/s), later joined by OnePlus, Realme, Meizu, Black Shark; Samsung joining is reported in a 2021 GSMArena headline — [GSMArena 2019](https://www.gsmarena.com/xiaomi_oppo_vivo_join_hands_to_create_crossbrand_file_transfer_service-news-38756.php); [GSMArena P2P alliance](https://www.gsmarena.com/oneplus_realme_meizu_blackshark_join_the_p2p_transmission_alliance-news-43339.php); [GSMArena Samsung joins](https://www.gsmarena.com/samsung_joins_the_wireless_file_transfer_standard_started_by_xiaomi_oppo_and_vivo-news-49659.php) (headline only; body not retrieved)

### Inferences
- NFC tap is Xiaomi's real extra over Google Quick Share/AirDrop for pairing speed; FastShare has no NFC code (grep for `NFC`, `NfcAdapter`, `HostApduService` returned nothing in either tree).
- Xiaomi's ~20 MB/s official figure is a floor for FastShare to beat; FastShare's own measured 61-82 MB/s on a direct link (from the earlier report) is internal data, not independent.

### Gaps
- Not found: official Xiaomi page for HyperConnect/Xiaomi Interconnectivity PC features (drag and drop, clipboard) and no primary source for HyperOS 3 Windows interop; no 2023-2025 Mi Share-to-Google-Quick-Share interop announcement was found (only the 2026 AirDrop one).
- "Mi Share vs Quick Share between Xiaomi and Pixel/Samsung" behaviour was not verified.

## 3. Oppo/OnePlus, vivo, Honor, Huawei: apps, interop, NFC, PC collaboration, claimed speeds

### Takeaway
Oppo/OnePlus (O+ Connect), Honor (Magic-link) and Huawei (OneHop, Share Engine) all offer a PC app with drag-and-drop and shared clipboard; Honor and Huawei add NFC tap to PC. Huawei Share stays Huawei-only, whereas Oppo, vivo and Xiaomi joined Google's AirDrop-capable Quick Share in 2026. Speed claims cluster at 20 to 80 MB/s and none is independently measured.

### Cited Findings
- O+ Connect for Windows: drag and drop files, open a phone file on the PC to edit and save, sync clipboard, sync notifications, share phone communication functions with a tablet — [OPPO Connect PC page](https://connect-pc.oppo.com/en-US/) (vendor; "ColorOS 12.1 or later" footnote on page)
- O+ Connect does not require a Microsoft account (unlike Phone Link), auto-connect can be enabled, and it is also offered for iPhone/Mac as an AirDrop-style app (UK launch) — [MakeTechEasier](https://maketecheasier.com/o-connect-transfer-files-between-android-iphone-windows-mac); [TechRadar](https://www.techradar.com/phones/oneplus-phones/no-iphone-no-problem-the-o-connect-app-from-oneplus-gives-uk-users-airdrop-style-file-sharing) (secondary)
- "O-Relay" was not found in any source; I could not confirm that name exists.
- OPPO and vivo added AirDrop via Quick Share on Find X9 Ultra and vivo X300 Ultra (reported 2026-04-28); Google's page lists vivo X300 and X300 Pro as "coming soon"; no source describes a separate "vivo Share" or Origin OS app — [9to5Google](https://9to5google.com/2026/04/28/android-airdrop-quick-share-oppo-vivo/); [Android.com Quick Share with iPhone](https://www.android.com/intl/en_uk/quick-share/with-iphone/)
- Phone Link cross-device copy/paste and drag-drop support lists: HONOR Magic4 Pro and Magic6 series; OnePlus, OPPO Find/Reno, Realme series; ASUS ROG Phone 8; vivo X Fold3 Pro; Xiaomi 14T series — [Microsoft Phone Link support](https://support.microsoft.com/en-us/windows/apps/phonelink/seamlessly-transfer-content-between-your-devices)
- Honor Magic-link: project the phone on the laptop, control phone apps/files from the laptop, "drag to transfer files instantly" and share clipboards; NFC tap of the phone on the laptop icon transfers whatever image/document is open (with text extraction from images); needs NFC phones, laptops with the Magic-link label and PC Manager — [HONOR Magic-link](https://www.honor.com/uk/support/magic_link/) (vendor)
- Honor PC Manager "HONOR Share": drag files onto other devices' icons or send from the right-click menu; requires "Allow other devices to discover" — [HONOR support](https://www.honor.com/my/support/content/en-us15828472) (search summary)
- Honor reported direct iPhone/iPad/Mac connectivity (MWC 2026); some sources describe a separate app on the Apple side, an older source says "Honor Super Workstation" — [Gizchina](https://www.gizchina.com/honor/honor-share-expands-cross-os-connectivity-ahead-of-mwc-2026-with-deeper-apple-integration) (secondary, dates and device lists unclear)
- Huawei Share OneHop: tap the phone's NFC area on the PC's Huawei Share sensor to connect, project the phone screen, transfer files "with just a tap", and record the PC screen on the phone (shake then tap within 5 seconds, 60-second max) — [Huawei Share support](https://consumer.huawei.com/en/support/huaweishare/) (vendor)
- Huawei Share (including OneHop, Multi-screen Collaboration, Super Device) "can only work between HUAWEI devices"; PC Manager 9.0.1.80+ needed, document transfer needs 9.1+; only some Huawei/Honor phones have NFC — [Huawei UK support](https://consumer.huawei.com/uk/support/huaweishare1) (via search summary)
- Huawei Share Engine design: Bluetooth discovery and authentication (PAKE), then peer-to-peer Wi-Fi; vendor claim of "up to 80 MB/s", but the same page's advantages list says "over 80 Mbps", so the unit is inconsistent within the page — [Huawei Share Engine](https://developer.huawei.com/consumer/en/share-kit)
- Huawei marketing claim that a 1.2 GB file takes 8 s on HarmonyOS NEXT versus 14 s on iOS (about 150 MB/s) — [Huawei Central](https://www.huaweicentral.com/harmonyos-next-file-sharing-speed-is-faster-than-apple-ios/amp/) (vendor claim, search summary); 2019 launch claim of up to 30 MB/s — [TechRadar](https://www.techradar.com/news/huawei-unveils-the-future-of-file-sharing)

### Inferences
- Huawei Share Engine's architecture (Bluetooth discovery, PAKE-style auth, P2P Wi-Fi) is the same shape as FastShare's BLE wake plus Wi-Fi Direct plus code-compare pairing, which supports the design.
- Honor/Huawei NFC-to-laptop tap is the clearest "zero-touch to PC" differentiator but needs NFC on the PC side (a tag or sensor); on a generic Windows PC the analogue would be an NFC tag or the phone's QR, so it would not be a good copy for FastShare.
- The 150 MB/s and 80 MB/s figures are unverifiable marketing; do not use as benchmarks.

### Gaps
- No primary source for vivo's own sharing app (vivo Share, Origin OS interconnect) or a vivo PC client.
- Honor PC Manager version/device details for the Apple link and Honor-to-Quick-Share interop remain unconfirmed.
- No independent tests of OPPO, Honor or Huawei sharing speeds were found.

## 4. Features these vendors have that Google Quick Share or AirDrop lack

### Takeaway
Features beyond stock Quick Share/AirDrop that exist at one or more OEMs: NFC tap-to-send, Private Share (expiry, revoke, no-screenshot), cloud links with expiry, PC drag-and-drop with a phone window, and shared clipboard. Most are tied to the vendor's own phone-PC pair or an account.

### Cited Findings
- NFC tap-to-send: Xiaomi Touch to share ([Xiaomi FAQ](https://www.mi.com/global/support/faq/details/KA-717266/)), Honor Magic-link ([HONOR](https://www.honor.com/uk/support/magic_link/)), Huawei OneHop ([Huawei](https://consumer.huawei.com/en/support/huaweishare/))
- Expiry plus revoke plus no-screenshot/save/resend: Samsung Private Share only ([Samsung support](https://www.samsung.com/us/support/answer/ANS10007269))
- Cloud link with expiry (2 days, 3 GB per file): Samsung ([Samsung](https://www.samsung.com/us/apps/quick-share/))
- Drag-and-drop to a phone window, clipboard sync: Phone Link on select Samsung/HONOR/OPPO/ASUS/vivo/Xiaomi models ([Microsoft](https://support.microsoft.com/en-us/windows/apps/phonelink/seamlessly-transfer-content-between-your-devices)); O+ Connect ([OPPO](https://connect-pc.oppo.com/en-US/)); Honor Magic-link
- "Receive from contacts only" with PINs: Samsung has "Contacts only" (Samsung-account contacts) and same-account always-receive, but no PIN was found in any source; AirDrop on the Apple side uses Contacts Only/Everyone for 10 Minutes ([9to5Google](https://9to5google.com/2026/06/01/xiaomi-17t-pro-airdrop-support/))
- Samsung same-account always-receive (no screen-on or visibility needed) is the one vendor feature closest to zero-touch ([Samsung](https://www.samsung.com/us/apps/quick-share/))

### Inferences
- FastShare status (repo grep): shared clipboard is manual only (Windows "Send clipboard" button; received text goes to the Android clipboard in `TransferController.kt` line ~677; no clipboard listener found); drag-and-drop exists only into the FastShare window, not a mirrored phone window; "Only my devices" plus pairing exists but pairing is a code comparison, not a PIN link; no expiry/revoke/FLAG_SECURE; no cloud link; no NFC.
- Paired-device auto-accept is FastShare's functional equivalent of Samsung's same-account rule, without an account.

### Gaps
- "Receive only from contacts with PINs" was not found at any of the vendors; treat as a FastShare design idea, not a copied feature.

## 5. Interoperability: what FastShare must expect with mixed brands

### Takeaway
By late 2026 most Android flagships (Pixel 10, Galaxy, OPPO, vivo, Xiaomi) can talk to iPhones through Quick Share's AirDrop support, but only with the iPhone temporarily set to "Everyone for 10 minutes". Huawei Share remains closed. Mi Share, O+ Connect and Honor apps are brand-bound with PC clients that sit outside Google's protocol. FastShare as a third-party app will see "different brand" mostly as battery-saver and OEM autostart differences, not protocol interop.

### Cited Findings
- AirDrop-through-Quick-Share timeline: Pixel 10 (Nov 2025), Samsung S26 (Mar 2026), OPPO/vivo (Apr 2026), Xiaomi (Jun 2026), with Nothing promising it without delivery as of the June 2026 report — [GSMArena](https://www.gsmarena.com/xiaomi_joins_the_airdrop_party-news-73079.php); [9to5Google](https://9to5google.com/2026/04/28/android-airdrop-quick-share-oppo-vivo/); [Android Authority](https://www.androidauthority.com/galaxy-s26-quick-share-airdrop-3650929)
- Condition on every vendor: the iPhone must be "Everyone for 10 Minutes" regardless of contacts — [9to5Google](https://9to5google.com/2026/06/01/xiaomi-17t-pro-airdrop-support/)
- Earlier Chinese OEM alliance (Xiaomi, OPPO, vivo, later OnePlus, Realme, Meizu, Black Shark) — [GSMArena](https://www.gsmarena.com/oneplus_realme_meizu_blackshark_join_the_p2p_transmission_alliance-news-43339.php)
- Huawei Share (including OneHop, Multi-screen Collaboration, Super Device) works only between HUAWEI devices — [Huawei UK support](https://consumer.huawei.com/uk/support/huaweishare1)
- Phone Link feature support is model-gated; Microsoft names specific models for each brand — [Microsoft](https://support.microsoft.com/en-us/windows/apps/phonelink/seamlessly-transfer-content-between-your-devices)
- FastShare's `BackgroundSetup.kt` already special-cases Xiaomi/Redmi/POCO (autostart and battery list) and shows manufacturer-named autostart guidance; the repo has no ColorOS, OriginOS, HarmonyOS or One UI specific code (grep of `app/src/main`). The repo comments record asymmetric phone-to-phone join results (Samsung to Redmi links, Redmi to Samsung does not) in `TransferController.kt` lines ~1462 and ~1601.

### Inferences
- FastShare does not implement Google's Quick Share protocol or Apple's AirDrop (grep: no `gms.nearby`, no contact permission); so cross-brand means "both phones run FastShare", and the unavoidable fallback for non-FastShare recipients is QR or browser link, which the earlier report lists as a browser-receive gap.
- OEM battery and autostart rules (Xiaomi, OPPO/OnePlus, vivo, Honor, Huawei) will matter more than protocols for the background-receiver promise; per-brand setup guidance for ColorOS, Origin OS, MagicOS and HarmonyOS is absent today (not verified against vendor battery docs; no source collected here).
- Phone-to-phone Wi-Fi Direct joins are asymmetric per vendor pair (repo-recorded), consistent with the user's memory notes on AOSP-sourced join failures.

### Gaps
- No source collected on per-OEM background-kill behaviour (Dontkillmyapp-style data), so the OEM-specific autostart list cannot be sourced here.
- Whether Quick Share can be spoken by a third-party Android app (open-source protocol efforts) was not researched.

## 6. Feature-by-feature: impact on instant, fast, background, zero-touch, and what to copy

### Takeaway
Worth copying (cheap, on-brand): expiry/revoke for any future link feature, optional no-save-style protection only if cloud links are ever built, and a "same-account"-style always-receive for paired devices (already done). Worth considering: NFC tap to start the Wi-Fi link on phone-to-phone, auto-clipboard sync as an opt-in. Not worth copying: cloud link (needs servers), Private Share's screenshot blocking (not enforceable on Windows), phone-screen mirroring (a different product).

### Cited Findings
Table of vendor features. Evidence for each feature is in the sections above (Samsung, Xiaomi, Oppo, Honor, Huawei sources); FastShare status is from grep.

| Feature (vendor) | Instant | Fast | Background | Zero-touch | FastShare has it? (repo grep) | Copy? |
|---|---|---|---|---|---|---|
| Nearby tap-a-device send (all) | yes | yes | no | no | Yes, Android nearby list plus share target (`MainActivity.kt` ACTION_SEND) | Already |
| Always-receive for own devices (Samsung same account) | yes | n/a | yes | yes | Yes ("Accepts automatically", paired devices) | Already |
| Visibility: Contacts only / Anyone nearby / 10-minute timer (Samsung, AirDrop) | no | n/a | n/a | partial | Partial: "Only my devices" and avatar visibility ("everyone nearby" photo flag); no timed visibility | Low priority; timer for "accept from anyone" worth a look |
| NFC tap to start link (Xiaomi, Honor, Huawei) | yes | no | no | yes | No (no NFC code) | Medium; NFC tap to hand over the Wi-Fi Direct credentials phone-to-phone is feasible; PC side has no sensor |
| AirDrop interop via Quick Share (Samsung, Pixel, OPPO, vivo, Xiaomi) | no | no | no | no | No | No, outside scope (Android-only per project memory) |
| Quick Share protocol interop | no | no | no | no | No | Unresearched; high effort |
| Cloud link with 2-day expiry, 3 GB (Samsung) | no | no | no | no | No (no cloud code) | No for speed-first; revisit only as a browser-receive fallback |
| Private Share: expiry, revoke, no-screenshot/save (Samsung) | no | no | no | no | No (no `FLAG_SECURE`, no expiry) | Low; only meaningful on Android recipients |
| Sensitive-content warning before sharing (Samsung) | no | no | no | no | No | Low; cheap safety UX |
| Strip location EXIF on share (Samsung Auto Blocker) | no | no | no | no | Not found in grep | Low; cheap privacy option |
| Phone-to-PC drag and drop from phone window (Phone Link, O+ Connect, Honor) | yes | yes | no | yes | Partial: drag onto FastShare window; no phone-window mirror | Mirror is a different product; phone folder browse exists (`PcFoldersScreen.kt`) |
| Shared clipboard (O+ Connect, Honor, Phone Link) | yes | yes | yes | yes | Partial: manual "Send clipboard" and text-to-clipboard on receive; no clipboard listener | Medium; auto-sync as opt-in |
| Notification sync, call relay (Flow, O+ Connect) | no | no | yes | no | No | No, off mission |
| Screen mirror / Smart View (Samsung Flow, Magic-link) | no | no | no | no | No | No |
| Executable block list on link shares (Samsung) | no | no | no | no | Covered by prior report (extension warning) | Already tracked |

### Inferences
- The competitive difference from Samsung and the OEM PC suites is that they bundle many things (calls, notifications, mirroring); FastShare's edge is a smaller, faster, router-free core. The two OEM features most aligned with "instant, zero-touch" and missing from FastShare are NFC tap and automatic clipboard sync.
- The OEM speed claims (Xiaomi 20 MB/s official, Huawei 80 MB/s claim, Samsung and Google about 20 to 33 MB/s anecdotal, Google Windows about 30 MB/s) fall below FastShare's own 61 to 82 MB/s direct-link figures, but only FastShare's numbers are self-reported on its own hardware; a same-hardware A/B test is still outstanding, as the earlier report already says.

### Gaps
- No controlled head-to-head benchmark of any of these apps was found in the sources collected.
