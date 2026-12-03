# Quick Share / AirDrop 2026 features — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add the 12 approved features to FastShare on Android and Windows, matching the Penpot mockups.

**Architecture:** Each feature is a small slice through existing code: pure logic in a testable class (Kotlin `model/` or `network/`, C# `Networking/`, `Background/`, `Storage/`), wired into the existing UI (`GlassScreens.kt`, `ReceiveWindowCard.kt`, `SettingsScreen.kt`, `MainWindow.xaml(.cs)`, `App.xaml.cs`). Protocol additions are optional JSON fields so old versions keep working.

**Tech Stack:** Android: Kotlin, Jetpack Compose, JUnit (`./gradlew testDebugUnitTest`). Windows: .NET 10 WPF, xUnit (`dotnet test windows/FastShare.sln`).

**Spec:** Mockups on Penpot page **Glass**, boards named `26 · <n> · …`; feature list in `reports/Quick Share and AirDrop features 2026.md` (section "Fourteen builds in order") and the agreed list below.

## Global Constraints

- Commits authored only by XNova65 (`300161868+XNova65@users.noreply.github.com`), no Co-Authored-By lines.
- Work on `xnova-main`. Do not touch `try-android-updates` (AGP 9 update, still unmerged).
- No owner's name or a personal home folder path in code, tests, docs or screenshots. Placeholder device names: "Studio PC", "Galaxy M35".
- Protocol stays backward compatible: new fields optional; old peers ignore them.
- Copy is short plain English, sentence case, no exclamation marks.
- Not in scope: sharing passwords/Wi-Fi networks, blurring sensitive images, iPhone, cloud links.
- Phone tests only with the user's permission; never enter PINs or tap Android security prompts.

## Review Focus

1. "Always" open to anyone must survive app restart and reboot (it is the persisted "Only my devices = off"); the timed choices must not.
2. Offer thumbnails come from strangers before Accept: reject anything that is not a small JPEG (≤ 48 KB each, ≤ 3, ≤ 256×256) without crashing or slowing the prompt.
3. Sending to several devices: one device failing must not stop the others; Stop stops all.
4. Adding files to a running send must not change files already sent or confuse an old receiver (old receiver: the add is refused and the files queue as a new send).
5. Lock PC: only a paired device can lock; a stranger's request is ignored and logged.

---

## Phase 1 — small, independent

### Task 1: "Always" in receive-from-anyone (Android + PC)
Mockups 26·2 picker and 26·2 PC tray.
**Files:** Modify `app/.../ReceiveWindowCard.kt`, `app/.../TransferController.kt` (window open), `windows/FastShare.Windows/App.xaml.cs` (tray menu), `windows/FastShare.Windows/MainWindow.xaml(.cs)` (Settings). Test: `app/src/test/.../network/ReceiveWindowTest.kt`, `windows/FastShare.Windows.Tests/ReceiveChoiceTests.cs`.
**Interfaces:** Produces `enum class ReceiveChoice { OnlyMyDevices, TwoMinutes, TenMinutes, ThirtyMinutes, Always }` (Kotlin `network/ReceiveChoice.kt`) and C# `ReceiveChoice` in `Networking/ReceiveWindow.cs`, each with `fun apply(...)`: OnlyMyDevices → onlyMyDevices=true, window closed; N minutes → onlyMyDevices=true, window open N; Always → onlyMyDevices=false, window closed. `current(onlyMyDevices, window)` returns the choice shown.
- [ ] Test: `Always_turnsOffOnlyMyDevices_andClosesWindow`, `Minutes_keepOnlyMyDevices_andOpenWindow`, `current_isAlways_whenOnlyMyDevicesOff` (both platforms).
- [ ] Run, see fail; implement; run, pass.
- [ ] UI: Android picker gets a 4th pill "Always" + the note "Always on: anyone nearby can ask to send until you switch it off. You still choose Accept or Decline."; PC tray gets radio items Only my devices / Anyone · 2, 10, 30 minutes / Anyone · always on.
- [ ] Commit "Receive from anyone: 2, 10, 30 minutes or always".

### Task 2: Photos and videos to the gallery
Mockups 26·7 and 26·7 PC.
**Files:** Modify `app/.../network/PartialFileStore.kt` (destination), Create `app/.../model/SaveFolder.kt`; Windows `Background/BackgroundHost.cs` or the save-path code + Settings toggle. Tests `app/src/test/.../model/SaveFolderTest.kt`, `windows/FastShare.Windows.Tests/SaveFolderTests.cs`.
**Interfaces:** `SaveFolder.forName(name: String, mime: String?): Target` → `Pictures/FastShare` (MediaStore.Images), `Movies/FastShare` (Video), else `Download/FastShare`. C# `SaveFolder.For(string name, bool mediaToLibraries, string downloads)` → `Pictures\FastShare`, `Videos\FastShare`, or the chosen folder.
- [ ] Tests for jpg/heic/png → pictures, mp4/mov → movies, pdf/apk → downloads, folder transfers keep their structure under Download.
- [ ] Implement; finished card on Android shows "Gallery" button that opens the image; History open still works (Previews.kt queries both paths).
- [ ] Commit.

### Task 2b: Status chips with small icons instead of green dots
User choice 2026-12-02: Penpot board "27 · Status chips · A · small icons".
**Files:** `app/.../Design.kt` (`FsChip`), its callers in `MainActivity.kt` (~870-875), icons drawn like the other `Glyphs` (thin line, same stroke weight). PC: none (it already shows a Wi-Fi line icon for "Ready").
**Interfaces:** `enum class ChipIcon { Anyone, MyDevices, Timer, Warning }`; `FsChip(label: String, icon: ChipIcon, modifier, tint: Color = Color.White, onClick)` replaces the `dot: Color` parameter. Mapping: "Open to anyone · always" → Anyone (radiating waves), "Only your devices" → MyDevices (lock), "Open to anyone · m:ss" → Timer (stopwatch), "N settings left" → Warning (triangle, amber tint).
- [ ] Icon size 14 dp, 7 dp gap to the label, white at 90% (Warning amber `#F5A524`); no coloured dot anywhere in the app.
- [ ] Build; screenshot test not required; commit "Status chips: small icons instead of coloured dots".

### Task 3: History search (Android + PC)
Mockup 26·11 History.
**Files:** `app/.../model/History.kt`, History screen in `GlassScreens.kt`; `windows/.../Background/History.cs`, History view in `MainWindow.Views.cs`.
**Interfaces:** `History.filter(entries, query: String, kind: Filter)`; `enum Filter { All, Photos, Received, Sent }`. Case-insensitive match on file names and device name.
- [ ] Tests: query matches part of a name, device name, empty query returns all, Photos filter by extension.
- [ ] UI search field + filter chips; "3 of 200 transfers".
- [ ] Commit.

### Task 4: Clipboard both ways
Mockups 26·4.
**Files:** Android: notification action in `TransferService.kt` → new transparent `ClipboardSendActivity.kt` (reads clip while focused, sends text via existing TextShare path to last paired PC, finishes). PC: `Background/Hotkey.cs` (`RegisterHotKey` Ctrl+Alt+C, rebindable later), sends clipboard via existing Send clipboard path; received-text notification "Text copied — paste it anywhere" already copies.
**Interfaces:** `TextShare` existing. `LastTarget.pick(trusted, history)` returns most recently used paired device.
- [ ] Tests: LastTarget picks most recent paired; empty clipboard → no send, message "Nothing copied".
- [ ] Commit.

## Phase 2 — before Accept

### Task 5: Preview before Accept (thumbnails, warning badge, Decline and block)
Mockups 26·1.
**Files:** protocol `OfferMessage` gains optional `previews: [{name, jpegBase64}]` (Kotlin `protocol/ProtocolMessages.kt`, C# `FastShare.Protocol/ProtocolMessages.cs`, docs `docs/protocol/FASTSHARE_V1.md`). Sender makes ≤ 3 JPEG thumbnails ≤ 256 px, ≤ 48 KB. Receiver validates (`OfferPreviews.accept(list)`), shows them in `IncomingPrompt.kt`/`OverlayCard.kt` and `PromptWindow.xaml.cs`. `RiskyFiles.isRisky(name)` for .apk .exe .msi .bat .cmd .ps1 .js .vbs .scr .jar. "Decline and block" adds the sender fingerprint to a block list (`BlockList` in TrustedDevices / TrustStore) checked in `OfferGate`.
- [ ] Tests: oversized/non-JPEG/too many previews dropped; risky names; blocked sender refused without a prompt.
- [ ] Commit.

### Task 6: Real Windows notifications
Mockups 26·3, 26·1 PC.
**Files:** `windows/.../Background/Toasts.cs` using `Microsoft.Toolkit.Uwp.Notifications`-free path: `Windows.UI.Notifications` via WinRT projection (TFM already `net10.0-windows10.0.19041.0`), AUMID + Start-menu shortcut created by Velopack. Fallback to the existing corner prompt when toasts are off. Done toast buttons Open / Show in folder; receiving toast with progress.
- [ ] Spike first: show one toast from the installed app; if buttons don't route back, keep corner prompt for Accept and use toasts for progress/done only.
- [ ] Commit.

## Phase 3 — sending

### Task 7: Send to several devices
Mockups 26·5. Multi-select in device lists (Android Send sheet; PC Nearby tiles with Ctrl+click/tick). `MultiSend.run(targets, files)` sends to each in parallel (max 3), per-device progress, Stop cancels all, failures reported per device.
- [ ] Tests on the pure scheduler (one failure doesn't stop others; stop cancels all).

### Task 8: Add files to a running send
Mockups 26·6. Simplest compatible design: added files are queued and sent right after the current send to the same device(s) as a follow-up offer that paired receivers auto-accept; UI shows them in the same card ("2 just added · they go next").
- [ ] Tests on the queue.

## Phase 4 — shortcuts and extras

### Task 9: Quick Settings tile + paired devices in the share sheet (Android)
Mockups 26·2 tile, 26·2 share menu. `ReceiveTileService` (tap = open to anyone with last choice, long-press = app picker), `ShortcutManagerCompat` share targets for paired devices; chosen shortcut pre-selects that device.

### Task 10: Phone shows a QR code
Mockup 26·8. Phone receive host renders `fastshare://turbo` offer (existing `TurboOffer`) as QR (FastShare's own `com.fastshare.android.qr.QrEncoder` from Task 19, no third-party QR code) with 5-minute token; existing scanner joins phone-to-phone.

### Task 11: Lock the PC from the phone
Mockup 26·12. New request type `lockPc` over the existing paired TLS channel; PC calls `LockWorkStation()` only for trusted fingerprints; phone shows "Studio PC is locked".

### Task 12: Contact cards, remove location, ID-card warning, recent-photos strip
Mockups 26·11. Contact: pick via `ContactsContract` picker, choose fields, send as `.vcf`; receiving a `.vcf` shows the contact card with Save. Location: strip EXIF GPS on a copy when the toggle is on (`ExifInterface`). Recent photos: newest 20 via MediaStore on the Send screen. ID-card warning: on-device text detection is not in the app yet — ship it only if a small on-device check is reliable; otherwise report it as not built.

## Phase 5 — needs hardware or signing

### Task 13: Tap to Share (NFC)
Mockup 26·10. HCE service on the receiver advertising a handover record (device id + one-time key); reader mode on the sender; then the normal direct link. Only on phones with NFC.

### Task 14: Windows Share window + Windows 11 first-level right-click
Mockups 26·9. Needs a signed sparse package (`windows.shareTarget`, `IExplorerCommand`). Windows 10 keeps the existing classic "Send with FastShare" verb, which gains a submenu of paired devices. Without a code-signing certificate, build the classic submenu only and report the rest as waiting for a certificate.

### Task 15: PC network speed meter on the taskbar (user request, PC only)
Mockup: Penpot board "28 · PC · Network speed meter on the taskbar". Nothing more than this.
**Files:** Create `windows/FastShare.Windows/Ui/NetSpeedMeter.cs` (or a small borderless WPF window `NetSpeedWindow.xaml(.cs)`), `windows/FastShare.Windows/Background/NetSpeed.cs` (pure); modify Settings in `MainWindow.xaml(.cs)`, settings persistence, `App.xaml.cs` (start/stop with the setting). Tests: `windows/FastShare.Windows.Tests/NetSpeedTests.cs`.
**Interfaces:** `NetSpeed.Rate(previousBytes, currentBytes, seconds) -> double` bytes/s (counter reset or negative → 0); `NetSpeed.Format(double bytesPerSecond) -> string` "0 B/s", "512 B/s", "9.72 KB/s", "19.2 KB/s", "1.25 MB/s" (decimal units like the rest of the app: 1 KB = 1000 B; 3 significant digits); totals summed over all up, non-loopback, non-tunnel network interfaces (`NetworkInterface.GetIPv4Statistics()` BytesSent/BytesReceived).
- [ ] Two lines, right-aligned, small (12 px), white text: "↑ 19.2 KB/s" over "↓ 9.72 KB/s", sitting on the taskbar just left of the notification area, updated every second; transparent background, click-through, always on top of the taskbar, not in Alt+Tab, follows the taskbar (primary monitor, bottom; hide if the taskbar is auto-hidden or not at the bottom) and DPI.
- [ ] Settings switch "Network speed on the taskbar" with "Shows upload and download speed next to the clock, for everything on this PC." Default off. Persisted. Toggling shows/hides the meter immediately.
- [ ] Commit "Network speed meter on the taskbar, with a switch in Settings".

### Task 5b: Accept card that drops from the top while another app is in use (Android)
User choice 2026-12-02: Penpot board "30 · Accept over apps · C · drops from the top". Home screen keeps today's effect.
**Files:** Create `app/.../receive/AcceptDropCard.kt` (Compose card) shown through the existing `receive/OverlayWindow.kt` (new window type at the top, full width minus 10 dp margins, not covering the whole screen, touchable only on the card); wire from `TransferController.requestApproval` / `TransferService` incoming path; keep the heads-up notification as the fallback when "Show arrivals over other apps" (draw-over-apps) is off or the phone is locked.
**Card:** solid dark card `#16181F`, radius 34 dp, shadow; first preview 64 dp (rounded 16) or the file-type icon; sender name 17 sp bold; "wants to share N items · size" 13 sp 70%; amber badge "⚠ Includes an app" only for risky files; a small countdown ring (violet `#B9A7FF`) showing seconds left to answer (the offer's real timeout); Decline (glass) | Accept (white) buttons 46 dp; muted line "Block <device> · Not paired" for unpaired senders only (tapping Block = Decline and block). Slides down with a spring on show, up on dismiss; swipe up = dismiss to the notification (no answer). When answered elsewhere (notification, app) or timed out, the card goes away.
- [ ] Unit-test the pure parts: which surface to use (`AcceptSurface.choose(overlayAllowed, locked, onHome, appInFront)` → Drop card / Home effect / Notification only / In-app sheet), and the countdown text.
- [ ] Do not change the liquid bar.
- [ ] Commit "Accept card drops from the top over other apps".

### Task 16: The phone app fits every screen size (user request 2026-12-03)
Seen on the emulator (build dbab25c) at 320x568 dp, 320x568 dp with 1.3x text, 360x880, 800x1280 (tablet), 914x411 (sideways); no crashes.
**Files:** `app/.../MainActivity.kt` (TopBar, Receive hero chips, tabs), `Design.kt` (FsChip), `GlassScreens.kt`, `Glass.kt` (blurred backdrop), `DevelopScreen.kt` (done/transfer view).
- [ ] TopBar: "Visible as …" is one line with an ellipsis (it took three lines at 320 dp and pushed everything down).
- [ ] Receive chips wrap to the next row (FlowRow) and each label stays on one line: the second chip was squeezed to an empty sliver at 320 dp and "1 setting left" broke in two on a 1080 px phone.
- [ ] History filter chips: "Received" was cut to "Receive" at 1.3x text; let the row scroll or share width by content.
- [ ] Wide screens (over 600 dp): content column at most 600 dp wide and centred; tablet cards stretched edge to edge.
- [ ] Sideways (height under 480 dp): smaller bottom bar (icons with labels on one line) so content is not covered; hero icon smaller.
- [ ] Muted text readable on the bright part of the backdrop ("Every transfer you make appears here", History details): contrast at least 4.5:1 on the glass.
- [ ] Blurred backdrop smooth, not blocky, at the horizon (pre-existing; the 36 px step of `makeBackdrop`), with no extra per-frame drawing.
- [ ] Done view: no "0.0 MB/s · 0.0 s" for tiny transfers ("Under 1 s", speed hidden), and "Open in Gallery" when everything went to the gallery.
- [ ] Settings: when Android blocks Usage access for an app installed outside a store, say how to allow it ("Android is blocking this. Open App info, tap the three dots, then Allow restricted settings").
- [ ] Check again on the emulator at the same five sizes plus 1.3x text on the done/transfer view, the Accept sheet and Settings. Liquid bar unchanged. Penpot board first.

### Task 17: The PC window resizes freely, like a web browser (user request 2026-12-03)
Today: minimum 980x600 with a fixed 256 px sidebar, so it cannot be made narrow or snapped to a third of a small screen. Penpot boards first; build after the user has seen them.
**Files:** `windows/FastShare.Windows/MainWindow.xaml(.cs)`, new pure `Ui/WindowLayout.cs` + tests.
- [ ] Choose by the window's own width (device-independent units): wide (1000 and up) = today's layout exactly; medium (640 to 999) = sidebar becomes a 72-wide icon rail, preview panel moves below or hides; narrow (under 640) = bottom bar with four icons, one column. Minimum 380x420.
- [ ] Changes live while dragging the edge, with Windows Snap and at 100-300% display scaling; every page scrolls; nothing unreachable; buttons wrap rather than cut.
- [ ] Opens inside the visible screen area on small displays. Liquid bar (TransferStage, LiquidPill), ReceiveCard and the wide layout unchanged.

### Task 18: Received card that opens by itself, no permission (user choice A, 2026-12-03)
Penpot board "32 · Received card · A · opens by itself, no permission".
**Files:** new `app/.../receive/ReceivedDropCard.kt` shown through `receive/OverlayWindow.kt` (top, 10 dp margins, touchable only on the card), wired in `receive/ReceiveFx.kt`; settings switch in `SettingsScreen.kt`.
- [ ] After every finished receive (screen on and unlocked, draw-over-apps allowed): a solid dark card (#16181F, radius 30 dp, thin green edge #45D38A) drops from the top: first picture 84 dp rounded 18 (or the file icon), "Received <name>" / "Received N files", "From <device> · <size>", green "Checked · saved to Gallery" (or "· saved to Downloads"), buttons Open (white) and Share (glass). Open = the existing open action (gallery item opens directly, several files open FastShare's received view); Share = Android share sheet with the saved URIs. Swipe up or 6 s idle = away; tapping the card body opens FastShare.
- [ ] Works with no Usage access. On the home screen with Usage access granted, today's full home effect stays and this card is not shown. FastShare in front: today's in-app done view, no card.
- [ ] The liquid bar is not changed: it plays exactly as today; the card appears after the bar's own done state, and only one of them is on screen at a time.
- [ ] Settings switch "Show a card when files arrive" (default on). Locked phone or no overlay permission: today's notification only.
- [ ] Pure tested decision `ReceivedSurface.choose(...)`; text builders tested. Commit "Received card drops in by itself, no permission needed".

### Task 19: FastShare's own QR code reader and maker (user request 2026-12-03)
The owner wants no third-party QR code: it must be FastShare's own, written from the public QR standard (ISO/IEC 18004 as described in public tutorials), never by reading or adapting another library's source (no ZXing, ML Kit, QRCoder, zxing-cpp, quirc, etc.). Clean-room rule for the implementer: read algorithm descriptions only; write every line fresh; note the sources read in the report.
**Scope** (FastShare scans only its own codes, shown on a screen): versions 1-10; error correction L/M/Q/H; byte mode (also numeric and alphanumeric when reading); all 8 masks; format and version info with their BCH checks; Reed-Solomon decoding over GF(256) with error correction (not only detection); finder-pattern search, timing and alignment patterns, perspective transform; adaptive (local) thresholding of the camera's Y plane; normal and inverted (light on dark) codes; any rotation, mirrored refused.
**Files:** Kotlin `app/src/main/java/com/fastshare/android/qr/` (QrEncoder, QrDecoder, ReedSolomon, Gf256, BitMatrix, Binarizer, Detector, PerspectiveTransform); C# `windows/FastShare.Windows/Qr/` (QrEncoder only, matching the Kotlin one) replacing QRCoder; `turbo/TurboScanner.kt` uses QrDecoder on CameraX ImageAnalysis frames instead of ML Kit; remove the `com.google.mlkit:barcode-scanning` and `QRCoder` dependencies.
- [ ] Tests first: GF(256) and Reed-Solomon (correct up to the limit, refuse beyond it); encoder output equals the standard's published worked example(s); encode → render → decode round trips for every version 1-10 and level; decoding renders rotated 0/90/180/270 and 7°, perspective-skewed, Gaussian-blurred, with glare patches, with 10-20% modules flipped, inverted, at 2-8 px per module, in a noisy 640x480 frame; PC encoder and phone decoder agree on the same payloads (shared test vectors).
- [ ] Speed: decode a 640x480 frame in under 60 ms on a mid phone (budget checked by a benchmark test on the PC JVM).
- [ ] Scan screen unchanged in look; PC "Link with a code" QR unchanged in look.
- [ ] Commit(s) "FastShare's own QR code reader and maker; ML Kit and QRCoder removed".
