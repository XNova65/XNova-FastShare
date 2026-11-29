# Big-vendor local sharing and phone-to-PC feature sets vs FastShare (Android + Windows), as of 2026-11-25

Scope note: research hit a usage limit partway, then resumed. Coverage is strong for Google Quick Share (Android + Windows), Samsung Quick Share, and Phone Link. It is thinner for Samsung Flow, AirDroid, Pushbullet and Xiaomi (only search-result summaries, no page fetched). AirDrop is reference only. Items I could not source are in the Gaps sections.

Legend for "fit" ratings: CORE = matters for instant/fast/background/zero-touch sharing; ADJ = adjacent, helps reach or trust; OUT = outside that scope.

---

## 1. What FastShare already has (verified by grep/read in the repo)

Checked in `app/src/main` (Android) and `windows/FastShare.Windows` (PC).

Android (all paths under `E:\opensorce_airdrop_quickshare_alternative\app\src\main\`):
- Share-sheet target: manifest intent-filter for `android.intent.action.SEND` and `SEND_MULTIPLE` (AndroidManifest.xml lines ~59-60); `MainActivity.kt` handles `ACTION_SEND` / `ACTION_SEND_MULTIPLE` streams (lines ~223-233) and shared text via `EXTRA_TEXT` (line ~233).
- Foreground service (`connectedDevice|location`), boot receiver (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`) in `TransferService.kt` (~line 427); battery-optimisation exemption permission; overlay permission (SYSTEM_ALERT_WINDOW); POST_NOTIFICATIONS; BLUETOOTH_ADVERTISE; CAMERA.
- Notifications with progress and actions: `TransferService.kt` has `setProgress`, "Open", "Stop" (cancel), "Decline"/"Accept" for incoming prompts, "Open"/"Show in Downloads" on completion.
- Transfer speed shown in MB/s plus time-left estimate (`DevelopScreen.kt` SpeedLine, LiquidPill).
- Resume: `network/PartialFileStore.kt` (`openAppend` with resume offset; partial files kept as pending MediaStore Downloads items); resume handling also in `LanTransferClient.kt` / `LanTransferServer.kt`.
- Trust: "My devices" paired list, "Accepts automatically", "Only my devices" (refuse unpaired without asking), pairing with confirmation (`SettingsScreen.kt`, `network/Pairing.kt`, `TrustedDevices.kt`), TLS (`TransferTls.kt`).
- Visibility controls: device name setting, "Show my photo to everyone nearby" on/off (SettingsScreen.kt ~409-419).
- Receive in background; "Use Bluetooth when there's no shared Wi-Fi" (`turbo/BleLink.kt`); "Show arrivals over other apps" overlay and home-screen effect (`receive/OverlayWindow.kt`, `HomeDetector.kt`, `FxUi.kt`).
- Speed upgrade path ("Turbo"): direct Wi-Fi Direct link (`turbo/P2pHost.kt`, `P2pJoin.kt`, `PhoneLinkHost.kt`, `wifi/WifiP2pController.kt`), QR/deep-link offer (`turbo/TurboOffer.kt`, `TurboScanner.kt`), rendezvous clients. Phone-to-phone direct link is marked in progress in the git log.
- QR scan button in the top bar (camera permission then scanner) - used for pairing/Turbo (MainActivity.kt ~328, 436).
- Text/links: received text copied to clipboard (`TransferController.kt` ~688-695); text shared in via share sheet.
- History (`model/History.kt`, `GlassScreens.kt`), remote PC folder browsing (`PcFoldersScreen.kt`, `network/PcFolderClient.kt`, `PcThumbnails.kt`), previews (`RealPreview.kt`, `receive/Previews.kt`), photo crop/editor (`PhotoCrop.kt`, `ImageEditor.kt`).
- Double Snap gesture to send/catch (`snap/*`) - optional, off by default.

Windows (under `E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\`):
- Explorer right-click "Send with FastShare" for files and folders, multi-select (`Background\ShellMenu.cs`: HKCU `Software\Classes\*\shell` and `Directory\shell`, named-pipe hand-off to the running instance).
- Drag-and-drop onto the main window (`MainWindow.xaml.cs` `Window_Drop`, FileDrop only).
- "Send clipboard" button for text/links (`MainWindow.xaml.cs` `SendClipboard_Click`); received text auto-copied to clipboard (`App.xaml.cs` `CopyToClipboard`).
- Tray icon (Forms.NotifyIcon) with menu "Open FastShare" / "Quit" and balloon tips; corner prompt window that works with the main window closed (`PromptWindow`); `ReceiveCard`.
- Settings: Start at login, Explorer menu toggle, Bluetooth toggle, "Only mine" (`OnlyMineCheck`), save-folder picker, profile photo + public toggle, writable shared folders (Windows `MainWindow.xaml` ~323-455).
- History page, Devices page, Partial-file store (resume) (`Storage\PartialFileStore.cs`), trust store (`Networking\TrustStore.cs`), Turbo hotspot / Wi-Fi Direct / BLE (`TurboHotspot.cs`, `WifiDirectLink.cs`, `BleLink.cs`, `TurboCoordinator.cs`), pull-share/browse folders from phone (`PullShare.cs`), recycle-bin delete via remote, thumbnails and previews.

Checked and NOT found (grep returned nothing relevant):
- Android: no `ShortcutManager` / `ShortcutInfoCompat` / `ChooserTargetService` (no Direct Share targets); no `TileService` (no Quick Settings tile); no `AppWidgetProvider` / Glance widget; no `NfcAdapter` / NFC intent filter; no `NotificationListenerService` (no notification mirroring); no `SmsManager`; no MediaStore observer / auto photo sync; no Clipboard-send action (only receive-to-clipboard, and share-sheet text).
- Windows: no `RegisterHotKey` / global hotkey; no `SendTo` folder shortcut; no Windows Share-sheet (Share contract/packaged app) provider; no paste-to-send hotkey (only a button); no clipboard watcher/sync; no toast notifications (only NotifyIcon balloon tips and a custom prompt window); drag-and-drop only to the main window, not a tray/drop-zone/floating target; no photo/screenshot auto-forwarding.

---

## 2. Entry points (share sheet, tile, widgets, NFC, QR; Windows Explorer, share sheet, drag-drop, hotkey, paste)

### Takeaway
Google exposes Quick Share from the Android Share menu, a Quick Settings tile, and the device Settings page; on Windows it relies on a window drag-and-drop plus an Explorer "Send with Quick Share" verb. Microsoft added Windows Share-window and Start-menu "Send files" paths to Android. FastShare has the share sheet and Explorer verb; it lacks Direct Share, a tile, widget, NFC, global hotkey, Windows share-sheet and tray drop target.

### Cited Findings
- Android Quick Share entry points: Share menu ("Quick Share"), Quick Settings tile (add via Edit), and Settings > Quick Share > Receive/Send — [Google Android Help: Quick Share](https://support.google.com/android/answer/9286773?hl=en)
- Quick Share can share the clipboard on select Android 13+ devices: after you copy, a pop-up confirmation appears and you pick a device — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- QR code option: "Use QR code" on the Quick Share page lets nearby Android devices scan to connect and receive — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Quick Share for Windows: drag a file into the app window and it sends once the receiver confirms; right-click > "Send with Quick Share" is the fallback; running as administrator can break drag-and-drop and the Explorer command — [Google Help: Quick Share Windows](https://support.google.com/android/answer/13801258?hl=en) (via search summary), [itechguides](https://www.itechguides.com/?p=355984), [Digital Citizen](https://www.digitalcitizen.life/what-is-google-quick-share-and-how-to-use-it-on-windows/)
- Windows Quick Share needs Windows notification sender enabled and Focus Assist/Do Not Disturb off to show notifications — [Google Help: Quick Share Windows](https://support.google.com/android/answer/13801258?hl=en)
- Quick Share for Windows 1.0.1533.13 added "run automatically at startup" in settings — [Google: What's new in Quick Share on Windows](https://support.google.com/product-documentation/answer/14185560?hl=en)
- Quick Share for Windows 1.0.2555.1 (Android Authority dated 2026-04-29): home screen redesigned, "Who can share with you" moved to a top-right menu, and you can add more files to an in-progress transfer without restarting — [Android Authority](https://www.androidauthority.com/quick-shares-windows-app-now-looks-a-little-more-like-an-android-app-3661953/)
- Phone Link: Windows Share window can share content to an Android phone (Aug 2024 optional update, builds 22621.4112 / 22631.4112); a "Send files" button in the Start menu Phone Link pane was in Insider builds in early 2025 and general availability was not confirmed — [Windows Latest](https://www.windowslatest.com/2025/02/23/hands-on-windows-11s-start-menu-feature-lets-you-send-files-to-android-phone/amp/), [Microsoft Tech Community](https://techcommunity.microsoft.com/discussions/windows11/you-can-now-send-files-to-android-from-startup/4384979)
- Phone Link drag-and-drop and copy/paste between Android and PC: needs Phone Link 1.24032.156.0+ and Link to Windows 1.24032.518.0+, Android 10+; phone-side drag only from Gallery or Samsung My Files; minimising the window cancels the transfer; touch/pen drag not supported — [Microsoft Support: drag and drop requirements](https://support.microsoft.com/en-hk/help/4539582), [Microsoft Support: transfer content](https://support.microsoft.com/help/4539429)
- Samsung Quick Share offers Share to devices nearby, Share via QR code / Share to contacts (cloud link by push notification or text), and Private sharing — [Samsung US Quick Share](https://www.samsung.com/us/apps/quick-share/)

### Fit and FastShare status (table)

| Entry point | Who has it (cited above) | FastShare today | Fit |
|---|---|---|---|
| Android share sheet (SEND/SEND_MULTIPLE) | Google, Samsung | Has | CORE |
| Direct Share / sharing shortcut for a paired PC in the share sheet | Not covered by a fetched source in this research (Android platform feature) | Not found in repo | CORE (one tap from the sheet to a named PC) |
| Quick Settings tile | Google Quick Share tile | Not found | CORE (reach receive/send mode without opening the app) |
| Home-screen widget | Not confirmed for these products in my sources | Not found | ADJ |
| NFC tap | Not confirmed in my sources for Quick Share 2026 | Not found | ADJ (needs both ends; low value PC-side) |
| QR | Google (Android and Android->iOS), Samsung, Phone Link pairing | Has (pairing/Turbo) | ADJ |
| Explorer right-click verb | Google Windows, FastShare | Has | CORE |
| Windows share sheet target | Phone Link (as a sender into Share window) | Not found | CORE for Windows (Share from Photos/Edge/Snipping Tool) |
| Drag-and-drop to window | Google Windows, Phone Link | Has (main window only) | CORE |
| Drag to tray / floating drop zone | Not found in any vendor source | Not found | ADJ |
| Global hotkey / paste-to-send | Not found in vendor sources | Not found | CORE (fits "instant") |
| Clipboard share from phone | Google (Android 13+) | Receive-to-clipboard only; no phone-side clipboard send | CORE |
| Run at startup | Google Windows (1.0.1533.13) | Has | CORE |

### Inferences
- Direct Share targets, a tile, a Windows Share-contract entry and a hotkey are the highest-leverage missing entry points because they remove the "open the app, pick the device" step.
- Phone Link's Start-menu and Share-window integrations show Microsoft treats "send from anywhere in Windows" as the baseline; FastShare covers only Explorer.

### Gaps
- No fetched source confirming NFC tap or home-screen widgets in Quick Share or Samsung Quick Share in 2026; Samsung/Google help pages I indexed did not mention them.
- Direct Share behaviour in Google/Samsung Quick Share was not documented in fetched pages (platform-level feature; not verified).
- Samsung Flow, AirDroid, Pushbullet, Mi Share entry points were not fetched.

---

## 3. Content beyond files (text, links, clipboard, screenshots, notifications, SMS, calls, remote files, continue on PC, mirroring, photo sync)

### Takeaway
Phone Link, Samsung Flow and AirDroid cover notifications, messages, calls and mirroring; Quick Share stays focused on transfer but is adding background photo backup to a Windows PC (Nov 2026). These extras are mostly outside a speed-first sharer, except clipboard, link/text, and background photo/screenshot delivery, which fit the "zero-touch" goal.

### Cited Findings
- Phone Link: read/reply to texts, view recent phone photos, use phone apps, make/receive calls, manage notifications on PC; select Android/Samsung/HONOR/OPPO/ASUS/vivo via Link to Windows — [Microsoft Support: Phone Link requirements and setup](https://support.microsoft.com/en-us/windows/apps/phonelink/phone-link-requirements-and-setup)
- Phone Link features can be toggled individually in Settings > Features (Notifications, Messages, Calls, Photos...) — [Microsoft Support](https://support.microsoft.com/en-us/windows/apps/phonelink/phone-link-requirements-and-setup)
- On non-Samsung phones, Phone Link is narrower: Samsung flagships also get Apps and Instant Hotspot; group messaging and media in text were limited in the basic tier — [Microsoft Support (via search summary)](https://support.microsoft.com/phone-link)
- Android 15+ hides sensitive notification content (e.g. 2FA codes); the RECEIVE_SENSITIVE_NOTIFICATIONS permission is reserved for preinstalled apps; for others Microsoft suggests turning off "Enhanced notifications" — [Yahoo Tech summary of Microsoft guidance](https://tech.yahoo.com/articles/microsoft-phone-restores-sensitive-notification-191847825.html)
- Phone Link has no multi-profile or work/school account support; Android 10+ required — [Microsoft Q&A](https://learn.microsoft.com/en-us/answers/a/12727555), [Microsoft Support](https://support.microsoft.com/help/4531293)
- Phone Link on Android 13+ requires approving notification permission to enable cross-device features — [Microsoft Support](https://support.microsoft.com/en-us/windows/apps/phonelink/phone-link-requirements-and-setup)
- Link to Windows collects location (GPS, Wi-Fi/cell beacon data, de-identified) as an optional permission — [Microsoft Support](https://support.microsoft.com/en-us/windows/apps/phonelink/phone-link-requirements-and-setup)
- Quick Share auto-copies clipboard content when you share your own clipboard to your own devices — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Quick Share for Windows automatic photo/video/audio backup (Play Services v26.43, 2026-11-02): background backups to a Windows PC, local storage, daily and manual backups; needs 64-bit Windows 10+ (Windows 11 on ARM), Android 6.0+, same Wi-Fi and same Google account; a Quick Share SDK is announced for H1 2027 — [Borncity (German, secondary source)](https://borncity.com/news/quick-share-fuer-windows-android-fotos-sichern-ohne-cloud-limit-von-15-gb/)
- Samsung Flow: notification sync, two-way text clipboard sync, file sharing, Smart View screen mirroring with file drag-and-drop; still maintained (Windows app version 4.9.1403.0 cited in a 2025 thread) — [Samsung Support: Samsung Flow features](https://www.samsung.com/uk/support/apps-services/know-more-about-the-features-provided-by-samsung-flow/), [SamMobile 2018](https://sammobile.com/2018/10/12/samsung-flow-update-clipboard-sharing), [Samsung Community](https://eu.community.samsung.com/t5/mobile-apps-services/samsung-flow-pc-starts-automatically-with-clipboard-enabled/m-p/11622450)
- AirDroid Personal free plan: local-network use unlimited, remote data 200 MB/month, 30 MB per file remote, 2 devices; notification mirroring and quick reply on free; screen mirroring on desktop and web client; remote camera free on local connection, Premium for remote — [AirDroid pricing](https://www.airdroid.com/en/pricing/airdroid-personal/), [AirDroid help](https://help.airdroid.com/hc/en-us/articles/360005038914-What-s-AirDroid-How-to-start-using-) (via search summary; sources partly conflict on remote camera)
- Pushbullet (2015 Pro launch): universal copy-paste and notification actions moved to Pro; free users capped at 100 messages/month for SMS-style sending; Home Assistant docs state a 500 pushes/month free limit; no 2026 pricing found — [GSMArena](https://m.gsmarena.com/pushbullet_announces_paid_pro_tier_which_incorporates_some_previously_free_features-blog-15063.php), [Home Assistant](https://www.home-assistant.io/components/pushbullet/)
- Xiaomi: preinstalled Link to Windows adds clipboard sync and app streaming on newer devices (Xiaomi 14T reported); Xiaomi's "Interconnectivity" app is aimed at Apple devices; HyperConnect/Super Clipboard descriptions come from third-party guides and name the app inconsistently — [Android Authority](https://androidauthority.com/xiaomi-link-to-windows-integration-3485055), [Beebom](https://beebom.com/hyperos-interconnectivity-feature-underrated), [Dr.Fone guide](https://drfone.wondershare.com/android-xiaomi/how-to-set-up-xiaomi-hyperconnect-link-to-windows-pc-for-your-phone.html)

### Fit and FastShare status

| Content/feature | Offered by | FastShare today | Fit |
|---|---|---|---|
| Text and links | Quick Share, Pushbullet | Has (share-in text; received text to clipboard; Windows "Send clipboard" button) | CORE |
| Clipboard sync/auto-copy | Quick Share (Android 13+), Samsung Flow, Xiaomi, Phone Link copy/paste | Receive-side auto-copy only; no phone "send clipboard" action, no live sync | CORE (as a one-tap send, not continuous sync) |
| Photos/screenshots reaching the PC instantly | Phone Link recent photos; Quick Share Windows backup (Nov 2026) | Not found (no auto photo or screenshot watcher) | CORE (strongest "zero-touch" gap) |
| Auto photo/video backup to PC | Quick Share Windows (Nov 2026) | Not found | CORE/ADJ (zero-touch background) |
| Notification mirroring | Phone Link, Samsung Flow, AirDroid, Pushbullet | Not found (no NotificationListener) | OUT (privacy-heavy; not about sending files) |
| SMS / calls | Phone Link, AirDroid, Pushbullet | Not found | OUT |
| Remote file browsing | AirDroid, Phone Link (Samsung My Files drag) | Has: browse PC folders from phone; phone folders shared to PC (writable toggle) | ADJ (already there) |
| Continue on PC / app streaming | Phone Link (Samsung, select), Xiaomi | Not found | OUT |
| Screen/camera mirroring | Samsung Flow Smart View, AirDroid | Not found | OUT |

### Inferences
- The one "extra content" feature that fits FastShare's identity is "new screenshot/photo appears on PC without touching anything"; Google's Windows backup shows the market is moving there.
- Notification, SMS, call and mirroring features require sensitive permissions (Android 15 further restricts notification content for non-preinstalled apps) and are outside speed-first sharing.

### Gaps
- Official Samsung Flow, Pushbullet and Xiaomi pages were not fetched; those rows rely on search summaries and third-party guides.
- Pushbullet's current (2026) feature set and viability could not be confirmed.
- The photo-backup details come from a German secondary article citing Google's release notes; the primary Google release-note page was not fetched.
- Whether Phone Link "Instant Hotspot" and "recent photos" behave identically on non-Samsung phones was not verified.

---

## 4. Trust and visibility models

### Takeaway
Google uses three visibility tiers (Your devices, Contacts, Everyone for 10 minutes) with auto-accept between your own signed-in devices; Samsung adds account-gated cloud sharing; Phone Link needs a Microsoft account. FastShare uses local pairing with per-device auto-accept and an "Only my devices" mode, with no account.

### Cited Findings
- Google Quick Share "Who can share with you": Your devices (visible with screen off to devices on the same Google Account), Contacts (visible while screen on and unlocked), Everyone for 10 minutes (auto-reverts) — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Transfers between your own devices on the same Google Account auto-accept; to receive from someone else the screen must be unlocked; Bluetooth must be on — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Receiving from iPhone/iPad/Mac on Pixel 9+ (not 9a) needs "Everyone for 10 minutes" or being in Receive mode — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Windows Quick Share fixes: PIN not shown when sender and receiver use the same account even if set to "Receive from everyone"; bandwidth upgrade disallowed before both sides accept; files from unknown senders deleted on error — [Google: Windows release notes](https://support.google.com/product-documentation/answer/14185560?hl=en)
- Samsung Quick Share: cloud (QR/contacts) sharing needs a Samsung account on the sender and internet on both; link expires after 2 days by default, configurable up to 7 days; Private sharing blocks screenshot/save/resend, 20 files/200 MB — [Samsung US Quick Share](https://www.samsung.com/us/apps/quick-share/)
- Phone Link pairing: from the PC, scan a QR with the phone, or pick a phone already linked to the Microsoft account — [Microsoft Support](https://support.microsoft.com/en-us/windows/apps/phonelink/phone-link-requirements-and-setup)
- AirDrop (reference): Google states interoperability requires the iPhone in "Everyone for 10 minutes" — [9to5Google, Nov 2025](https://9to5google.com/2025/11/20/android-quick-share-airdrop-pixel-10/) (via search summary)

### Inferences
- FastShare's pairing model (no account, per-device auto-accept) already matches the "zero-touch" ideal; it lacks a time-boxed "everyone nearby for N minutes" mode for one-off sends from non-paired devices, which Google, Samsung and Apple all offer.
- A one-time "send to anyone nearby" flow (receiver prompts, optional PIN) is the missing trust tier.

### Gaps
- Samsung Quick Share contact-based and Mi Share visibility settings on the nearby path were not documented in my fetched sources.
- Phone Link's trust model for Windows (account required) is only implied by the "linked to your Microsoft account" step, not documented in a fetched statement.

---

## 5. Transfer UX (notifications, history, resume, speed, Wi-Fi/hotspot upgrade, background, save location)

### Takeaway
Vendor help pages document few UX details; Quick Share Windows release notes reveal Wi-Fi hotspot upgrade handling, startup behaviour and add-files-mid-transfer. FastShare already has progress+cancel notifications, speed display, resume and a direct-link upgrade, which most vendor pages do not claim.

### Cited Findings
- Windows Quick Share release notes mention: hotspot profile cleanup and recovery when the app closes mid-transfer; GATT reads during discovery; non-ASCII filename fix; Start-menu shortcut fix; run-at-startup — [Google: Windows release notes](https://support.google.com/product-documentation/answer/14185560?hl=en)
- Quick Share Windows 1.0.2555.1: add more files to an in-progress transfer — [Android Authority](https://www.androidauthority.com/quick-shares-windows-app-now-looks-a-little-more-like-an-android-app-3661953/)
- Samsung Quick Share nearby sharing has no limit on file count/size and uses no mobile data; cloud sharing allows 1000 files, 3 GB per file, 5 GB per day (US page); caps vary by region — [Samsung US Quick Share](https://www.samsung.com/us/apps/quick-share/)
- Google QR-to-iOS path: end-to-end encrypted upload to Google servers, not counted against Drive, available 24 hours, cancel by tapping the device again, video only downloadable — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)
- Phone Link: dragging files needs the window kept open; minimising cancels — [Microsoft Support](https://support.microsoft.com/help/4539429)
- Phone Link reliability complaint on message sync (April 2026 Q&A) — [Microsoft Q&A](https://learn.microsoft.com/en-us/answers/a/12727555)

### Fit and FastShare status

| Feature | Vendor | FastShare | Fit |
|---|---|---|---|
| Notification with progress + cancel | Android system Quick Share (not fetched) | Has | CORE |
| Speed shown | Not documented in fetched vendor pages | Has (MB/s, ETA) | CORE |
| Resume after interruption | Not documented in vendor pages fetched | Has | CORE |
| Add files to running transfer | Quick Share Windows 1.0.2555.1 | Not found | CORE (matches "send and keep sending") |
| Wi-Fi/hotspot upgrade | Quick Share (bandwidth upgrade, hotspot) | Has (Turbo, Wi-Fi Direct, hotspot) | CORE |
| Run at login / background | Quick Share Windows | Has | CORE |
| Save-location choice | Not documented in fetched pages | Has (Windows folder picker; Android Downloads via MediaStore) | ADJ |
| Per-type save rules (photos to Pictures, etc.) | Not found in sources | Not found (Downloads only; folder param exists in PartialFileStore) | ADJ |
| History | Not documented in sources fetched | Has | ADJ |

### Inferences
- Add-more-files-to-active-transfer is a small, genuine gap that Google just shipped (April/May 2026).
- Per-type save folders would help "zero-touch" (photos land in Gallery) but vendor sources do not show the competition doing it.

### Gaps
- No fetched source documents Android Quick Share's notification/progress/history UX; claims about it are omitted rather than assumed.
- No vendor page found documenting resume or speed display.

---

## 6. 2025-2026 changes (Quick Share, AirDrop, Windows, Phone Link)

### Takeaway
Google shipped two-way Quick Share/AirDrop on Pixel 10 (Nov 2025), a cloud QR path for any Android (24h links), announced wider AirDrop support for most Android phones (May 2026), redesigned Windows Quick Share (1.0.2555.1) and background photo backup to Windows (Nov 2026), with a developer SDK planned for H1 2027. Microsoft keeps extending Phone Link (Share window, Start-menu send) but keeps richer features Samsung/select-OEM-only.

### Cited Findings
- Nov 20, 2025: Quick Share-AirDrop interoperability launched on Pixel 10; iPhone must be in "Everyone for 10 minutes" — [9to5Google](https://9to5google.com/2025/11/20/android-quick-share-airdrop-pixel-10/), [Google blog](https://blog.google/products/android/quick-share-airdrop/)
- Google security write-up of the AirDrop support — [Google Security Blog](https://blog.google/security/android-quick-share-support-for-airdrop-security/)
- May 12, 2026: Google says AirDrop support is coming to most Android phones later this year; QR-code sharing to iOS available now on any Android device; Quick Share to appear inside third-party apps, WhatsApp the first named partner — [9to5Google](https://9to5google.com/2026/05/12/google-bringing-airdrop-support-most-android-phones-later-this-year/)
- Quick Share for Windows redesign and incremental versions: 1.0.2555.1 (Android Authority, 2026-04-29), 1.0.2600.1 (June 2026, release-note contents unknown) — [Android Authority](https://www.androidauthority.com/quick-shares-windows-app-now-looks-a-little-more-like-an-android-app-3661953/), [Neowin](https://www.neowin.net/news/google-rolls-out-new-quick-share-for-windows-update-with-various-improvements/)
- Nov 2, 2026 Play Services v26.43: automatic photo/video backup to Windows; SDK H1 2027 — [Borncity](https://borncity.com/news/quick-share-fuer-windows-android-fotos-sichern-ohne-cloud-limit-von-15-gb/)
- Phone Link: Android 15+ sensitive-notification limits for non-preinstalled apps; recent Samsung flagships get extra features — [Yahoo Tech](https://tech.yahoo.com/articles/microsoft-phone-restores-sensitive-notification-191847825.html), [Microsoft Support](https://support.microsoft.com/phone-link)
- Samsung Quick Share caps vary by region (US 3 GB/file, 5 GB/day; Philippines 10 GB/10 GB; link expiry 2 days) — [Samsung US](https://www.samsung.com/us/apps/quick-share/), [Samsung PH](https://www.samsung.com/ph/apps/quick-share)

### Fit

| Change | Fit for FastShare |
|---|---|
| AirDrop interop / iOS | OUT (Android + Windows only) |
| QR cloud link for non-supported receivers | OUT/ADJ (cloud relay, not instant local) |
| Quick Share inside third-party apps / SDK | ADJ (distribution; not speed) |
| Auto photo backup to Windows | CORE (zero-touch background) |
| Add files mid-transfer | CORE |
| Windows UI redesign, startup, notifications | ADJ |

### Gaps
- Release notes for Quick Share Windows 1.0.2600.1 not found.
- The Pixel 10 AirDrop expansion timeline beyond "later this year" is unconfirmed in sources.
- Whether Phone Link's Start-menu "Send files" shipped to everyone is unconfirmed.
- No 2026 official Phone Link feature matrix was found.

---

## 7. Prioritised list: what big-vendor products offer that FastShare lacks (grep-confirmed absent)

CORE for instant/fast/background/zero-touch:
1. Direct Share / sharing shortcut for paired PC in the Android share sheet (platform feature; not in repo).
2. Quick Settings tile (Google offers one) for send/receive mode.
3. Windows Share-sheet target (needs a packaged/sparse-packaged app) and Start-menu/Share integration like Phone Link's.
4. Global hotkey and paste-to-send (clipboard-to-phone in one keystroke); tray drop zone / floating drop target.
5. Phone-side "send clipboard" action (Google does this on Android 13+).
6. Automatic photo/screenshot/video delivery to the PC (Google Nov 2026 backup; Phone Link recent photos).
7. Add files to an in-progress transfer (Google Windows 1.0.2555.1).
8. A time-boxed "everyone nearby" receive mode for one-off, non-paired senders (Google, Samsung, Apple).
9. Toast-style Windows notifications (FastShare uses balloon tips and a custom window).

ADJ: per-type save-folder rules, home-screen widget, NFC, QR for unpaired receivers, share to contacts via cloud link (Samsung), private/expiring shares.

OUT of scope: notification mirroring, SMS, calls, remote screen/camera, app streaming, AirDrop/iOS interop, Continue on PC.

### Gaps (overall)
- Samsung Flow, AirDroid, Pushbullet and Mi Share/HyperConnect were covered only via search-result summaries and third-party guides; no official page fetched for Samsung Flow, Pushbullet, or Xiaomi.
- AirDrop was not researched beyond the Quick Share interop context.
- Whether any vendor ships Direct Share targets, NFC or widgets for these flows was not verified from fetched pages.
