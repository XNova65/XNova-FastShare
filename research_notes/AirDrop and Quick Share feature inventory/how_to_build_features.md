# How to build the AirDrop / Quick Share feature set on Android 12-17 and Windows 10/11 (public APIs only)

Research date: 2026-11-25. Scope: Android + Windows only. Companion to `reports/FastShare feature gap analysis.md` (which said WHAT is missing; this file says HOW).
Evidence labels: "Cited Findings" are things read in a fetched or searched page. "Inferences" mix reasoning with platform knowledge I did NOT verify in this session; each such item is marked (unverified) where it matters. Local repo evidence is cited as file paths.

## 0. What FastShare already has (repo audit) and a suggested build order

### Takeaway
The repo has none of the OS entry points in this list (no tile, no sharing shortcuts, no toasts, no hotkey, no packaging identity), but it already has the pieces that make them cheap: a foreground service with the right type, a single-instance pipe hand-off on Windows, a six-digit pairing code, and a tray icon. One signed sparse package on Windows can carry three of the hardest items at once (Share-sheet target, Windows 11 right-click entry, COM-activated toasts).

### Cited Findings
- Android manifest declares `SEND` and `SEND_MULTIPLE` intent filters with `*/*`, `POST_NOTIFICATIONS`, `BLUETOOTH_SCAN`/`BLUETOOTH_ADVERTISE`, `NEARBY_WIFI_DEVICES`, `CHANGE_WIFI_STATE`, `CHANGE_NETWORK_STATE`, `RECEIVE_BOOT_COMPLETED`, one foreground service `TransferService` with `foregroundServiceType="connectedDevice|location"`; `compileSdk`/`targetSdk` = 35, `minSdk` = 26; there is no `res/xml` folder at all. — [AndroidManifest.xml](E:\opensorce_airdrop_quickshare_alternative\app\src\main\AndroidManifest.xml), [app/build.gradle](E:\opensorce_airdrop_quickshare_alternative\app\build.gradle.kts)
- Grep of `app/` and `windows/` source for `TileService`, `ShortcutManager`, `ShortcutInfo`, `ContentObserver`, `RegisterHotKey`, `AddClipboardFormatListener`, `AppNotification`, `ToastNotification`, `DataTransferManager`, `IExplorerCommand`, `WifiAware`, `NfcAdapter`, `JumpList`, `UWB` found nothing; the only hits were `ClipboardManager` in `TransferController.kt` (writes received text to the clipboard), `ScanFilter` in `turbo/BleLink.kt`, and `NotifyIcon` in `App.xaml.cs`. — [TransferController.kt](E:\opensorce_airdrop_quickshare_alternative\app\src\main\java\com\fastshare\android\TransferController.kt), [BleLink.kt](E:\opensorce_airdrop_quickshare_alternative\app\src\main\java\com\fastshare\android\turbo\BleLink.kt), [App.xaml.cs](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\App.xaml.cs)
- Windows project: `net10.0-windows10.0.19041.0`, WPF + WinForms (WinForms only for the tray `NotifyIcon`), unpackaged `WinExe`, one NuGet package (QRCoder). — [FastShare.Windows.csproj](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\FastShare.Windows.csproj)
- The existing Explorer verb is written to `HKCU\Software\Classes\*\shell` and `...\Directory\shell` with `MultiSelectModel=Player` and command `exe --send "%1"`; a second launch hands its paths to the running copy over a named pipe `FastShare.Send.<user>`. — [ShellMenu.cs](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\Background\ShellMenu.cs)
- The Windows receiver serialises transfers with `_transferSlot = new SemaphoreSlim(1,1)` ("a second sender waits its turn") and allows 8 connections; the protocol has `OfferMessage(SessionId, Files)` with a fixed file list, plus `ResumeMessage`, `FileStartMessage`, `CancelMessage`, `CompleteMessage` and no "add files" message. — [LanTransferServer.cs](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\Networking\LanTransferServer.cs), [ProtocolMessages.cs](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Protocol\ProtocolMessages.cs)
- Android computes a six-digit comparison code from `sha256(sessionId:fingerprint)` and pins peer certificates by SHA-256 fingerprint. — [TransferTls.kt](E:\opensorce_airdrop_quickshare_alternative\app\src\main\java\com\fastshare\android\network\TransferTls.kt)
- The main WPF window already accepts drops (`AllowDrop`, `Drop`, `DragEnter`). — [MainWindow.xaml](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\MainWindow.xaml)
- Google Quick Share entry points (Share menu, Quick Settings tile, Settings page) and the three visibility tiers (Your devices, Contacts, Everyone for 10 minutes) — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en)

### Inferences
Suggested order (value per effort, speed-first):
1. Android: Quick Settings tile + sharing shortcuts (S each, both reuse the paired-device list; 2-3 days together).
2. Windows: global hotkey + clipboard listener + jump list + AUMID + toasts (all work unpackaged; M total).
3. Android: clipboard-send action and photo/screenshot auto-send (M-L; privacy and Play-policy work dominates).
4. Windows: sparse package (identity) that unlocks Share-sheet target, Windows 11 IExplorerCommand and sturdier toasts (L; cost is signing and installer changes, not code).
5. "Everyone for 10 minutes", add-files-to-transfer, multi-recipient (M each; protocol work).
6. Browser link/QR receive (M); NFC/UWB/Wi-Fi Aware (do not build now).
The Android side has two clean checkpoints: raising `targetSdk` to 37 needs `ACCESS_LOCAL_NETWORK` (see section 8), and every new entry point below that starts a foreground service must start from a visible activity or a tile/notification tap (section 6).

### Gaps
- I did not run the app or any of the APIs below on a device; limits that depend on OEM share sheets (Samsung One UI, MIUI/HyperOS) are unverified.

## 1. Android Direct Share (sharing shortcuts) for paired PCs and phones

### Takeaway
Since Android 11 the only supported way to put targets in the share sheet's Direct Share row is the Sharing Shortcuts API: `share-target` XML plus long-lived dynamic shortcuts published with `ShortcutManagerCompat`. The number of shortcuts is capped by `getMaxShortcutCountPerActivity()`, so publish the few most-used paired devices (ranked), not all of them. Effort S-M, no new permission.

### Cited Findings
- "Starting in Android 11 (API level 30), you may provide Direct Share targets only through the Sharing Shortcuts API"; `ChooserTargetService` is deprecated; `ShortcutManagerCompat` is the preferred way to publish both and is backward compatible with `ChooserTargetService`. — [Android Developers: Provide Direct Share targets](https://developer.android.com/develop/ui/compose/sharing/direct-share-targets)
- The Direct Share row "only surfaces dynamic shortcuts provided by the Sharing Shortcuts API". Declare `<share-target android:targetClass="...">` with `<data android:mimeType="..."/>` and `<category android:name="..."/>` in an XML resource; publish with `setDynamicShortcuts` ordered by importance (lower index = more important). — [Android Developers: Provide Direct Share targets](https://developer.android.com/develop/ui/compose/sharing/direct-share-targets)
- Shortcut rules: unique, never-reused `shortcutId`s; `setLongLived(true)`; do not publish stale shortcuts (a conversation with no activity in 30 days is considered stale); report usage by re-publishing via `ShortcutManagerCompat.pushDynamicShortcut` (which already reports usage, so do not also call `reportShortcutUsed`). — [Android Developers: Provide Direct Share targets](https://developer.android.com/develop/ui/compose/sharing/direct-share-targets)
- "The number of sharing shortcuts is constrained to the same limit of dynamic shortcuts available via getMaxShortcutCountPerActivity"; most launchers show at most four or five shortcuts in portrait and eight in landscape on long-press. — [Android Developers: Provide Direct Share targets](https://developer.android.com/develop/ui/compose/sharing/direct-share-targets)
- Each launcher icon holds at most `getMaxShortcutCountPerActivity` static plus dynamic shortcuts combined; pinned shortcuts have no limit; a pinned shortcut stays launchable even if removed as dynamic. — [Android Developers: Manage shortcuts](https://developer.android.com/develop/ui/compose/system/shortcuts/managing-shortcuts)
- Launcher can read shortcut metadata, so do not put sensitive data (for example tokens) in it. — [Android Developers: Shortcuts overview](https://developer.android.com/develop/ui/compose/system/shortcuts)
- Docs say `ShortcutManagerCompat` calls "will be rate-limited" and state no exact thresholds in the pages I read. — [Android Developers: Manage shortcuts](https://developer.android.com/guide/topics/ui/shortcuts/managing-shortcuts)
- Current repo: no `res/xml`, no `ShortcutManager` use; the existing `SEND`/`SEND_MULTIPLE` filter lives on `MainActivity`. — [AndroidManifest.xml](E:\opensorce_airdrop_quickshare_alternative\app\src\main\AndroidManifest.xml)

### Inferences
Recipe (API names from docs; manifest meta-data wiring from platform knowledge, unverified here):
- Add `androidx.core:core` `ShortcutManagerCompat` (already in core-ktx) and, only for Android 8-10 behaviour, `androidx.sharetarget:sharetarget` (the Gradle lint cache shows the artifact exists in Google Maven).
- `res/xml/shortcuts.xml`: one `share-target` with `targetClass=".ShareToDeviceActivity"`, `<data android:mimeType="*/*"/>` and a category such as `com.fastshare.android.category.SHARE_TARGET`. In the manifest add `<meta-data android:name="android.app.shortcuts" android:resource="@xml/shortcuts"/>` inside the activity that has the `SEND` filter (the share-target `targetClass` must match an activity with a `SEND` intent filter).
- Publish: `ShortcutInfoCompat.Builder(ctx, "dev:<deviceId>").setShortLabel(name).setLongLived(true).setCategories(setOf(category)).setIntent(Intent(ctx, ShareToDeviceActivity::class.java).setAction(Intent.ACTION_DEFAULT)).setIcon(IconCompat.createWithAdaptiveBitmap(avatar))`. Use the existing PC/phone avatar as the icon (square, safe-zone padded, adaptive bitmap). Call `pushDynamicShortcut` after every successful send and after pairing, so Android's ranking sees recency.
- Receive side: the chooser launches `targetClass` with `Intent.EXTRA_SHORTCUT_ID` (documented in the Sharing Shortcuts flow; unverified in this session) = your shortcut id, plus the normal `EXTRA_STREAM`. Make that a no-UI trampoline: resolve the device, hand the URIs to `TransferController`, show the progress notification, `finish()`. This gives "tap PC name in sheet, done" with zero extra screens.
- Cap: ask `ShortcutManagerCompat.getMaxShortcutCountPerActivity()` at runtime; publish top-N by last-used (N is typically 4-5 on launchers per the docs; the share-sheet row itself shows a fixed, OEM-controlled count I could not source). Remove shortcuts on unpair (`removeLongLivedShortcuts`).
- Paired phones and PCs are the same code path; use a different category or tint only if you want separate ordering.
- Risks: OEM share sheets may ignore or reorder sharing shortcuts (unverified for Samsung/Xiaomi); icons are cached by the system so avatar changes may lag; shortcuts need a main launcher activity in the same package. Effort: S for publish + trampoline, M if you also want a "Send to ..." long-press launcher shortcut.

### Gaps
- Exact number of Direct Share targets shown in the share-sheet row on Android 12-17 and on Samsung/Xiaomi: no source found.
- Exact `ShortcutManager` rate-limit numbers: not found.

## 2. Quick Settings tile, "ready" notification, lock-screen entry

### Takeaway
A `TileService` is the Android equivalent of a control-center button. On Android 13+ the app can ask the system to add it via `StatusBarManager.requestAddTileService` (foreground only, exported service, auto-denied after repeated refusals). Keep the FGS notification as the "ready" indicator; there is no third-party lock-screen control API comparable to iOS Control Center that I could source.

### Cited Findings
- `requestAddTileService(ComponentName, CharSequence label, Icon, Executor, Consumer<Integer>)` added in API 33; the system prompts the user showing app name, label and icon; "The requesting application must be in the foreground ... and the TileService must be exported"; the system "can choose to auto-deny a request if the user has denied that specific request ... enough times". — [StatusBarManager reference](https://developer.android.com/reference/android/app/StatusBarManager)
- Result codes: `TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED` (0), `..._ALREADY_ADDED` (1, user not prompted), `..._TILE_ADDED` (2); errors include `ERROR_APP_NOT_IN_FOREGROUND`, `ERROR_BAD_COMPONENT`, `ERROR_MISMATCHED_PACKAGE`, `ERROR_NOT_CURRENT_USER`, `ERROR_NO_STATUS_BAR_SERVICE`, `ERROR_REQUEST_IN_PROGRESS`. — [StatusBarManager reference](https://developer.android.com/reference/android/app/StatusBarManager)
- Google recommends calling it "only in context, such as when the user first interacts with a feature that your tile facilitates". — [Android Developers: Quick Settings tiles](https://developer.android.com/develop/ui/views/quicksettings-tiles)
- Active mode: declare `<meta-data android:name="android.service.quicksettings.ACTIVE_TILE" android:value="true"/>`; update with `TileService.requestListeningState()`; non-active tiles are bound whenever the panel is visible. — [Android Developers: Quick Settings tiles](https://developer.android.com/develop/ui/views/quicksettings-tiles)
- Tap handling: `onClick()` may launch a dialog (`showDialog`, not visible when `isLocked()`), launch an activity with `startActivityAndCollapse(PendingIntent)`, run background work, or change state. If the action is unsafe while locked use `unlockAndRun()`. — [Android Developers: Quick Settings tiles](https://developer.android.com/develop/ui/views/quicksettings-tiles)
- Optional category metadata `android.service.quicksettings.TILE_CATEGORY` (for example `CATEGORY_CONNECTIVITY`); OEMs may ignore it. — [Android Developers: Quick Settings tiles](https://developer.android.com/develop/ui/views/quicksettings-tiles)
- Google ships a Quick Share tile; LocalSend 1.18 added one. — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en); [LocalSend v1.18.0](https://github.com/localsend/localsend/releases/tag/v1.18.0)
- Notification runtime permission for posting FGS notifications on Android 13+ is `POST_NOTIFICATIONS` (already declared). — [Android Developers: Create a notification](https://developer.android.com/develop/ui/compose/notifications/create-notification)

### Inferences
- Tile design: two tiles in one process. (a) "Receive" tile: state INACTIVE/ACTIVE = "everyone nearby for 10 minutes" window (section 5), label shows remaining time, subtitle via `Tile.setSubtitle` (API 29+). (b) "Send clipboard" tile (section 6). Use `ACTIVE_TILE=true` because the service must reflect state changed in the FGS; call `requestListeningState` from `TransferService` when the window opens or closes.
- Add path: in Settings or first receive, show a button "Add FastShare to Quick Settings" and call `requestAddTileService` guarded by `Build.VERSION.SDK_INT >= 33`; on older versions show instructions (edit-pencil in the panel). Handle `TILE_ADD_REQUEST_ERROR_APP_NOT_IN_FOREGROUND` and the auto-deny case by falling back to the instructions.
- Launching UI from `onClick` on Android 14+ must use the `PendingIntent` overload of `startActivityAndCollapse` (the Intent overload is deprecated at API 34; platform knowledge, the cited doc links the PendingIntent signature).
- "Ready" notification: the existing FGS notification already is one. Android 14+ lets users swipe FGS notifications away (platform knowledge, unverified here), so do not rely on it for discoverability; make the tile the primary quick access. A persistent low-importance channel with action buttons ("Send clipboard", "Receive for 10 min") is cheap (S).
- Lock-screen/Control widget: I found no documented third-party API equivalent to iOS Control Center controls; closest options are the tile and an AppWidget (Glance). Lock-screen widgets on phones are not documented in sources I read. Treat as out of scope.
- Effort: tile S (1 day); Add-prompt S; notification actions S. Risk: low.

### Gaps
- Whether Android 14-17 lock screen supports third-party widgets on phones: not researched.
- Real denial count that triggers auto-deny: not documented.

## 3. Windows entry points (Share sheet, right-click, hotkey, clipboard, drop target, jump list, toasts)

### Takeaway
Two groups. Works unpackaged today: global hotkey, clipboard listener, tray/drop window, WPF jump list, and toasts via the Windows App SDK AppNotification API or the Community Toolkit compat layer. Needs package identity (a signed sparse package with external location): Windows 11 Share-sheet target and the Windows 11 modern right-click entry via `IExplorerCommand`. One sparse package can declare all of them.

### Cited Findings
**Package identity and sparse packages**
- Granting package identity (a sparse package, "packaging with external location") unlocks "toast and push notifications, background tasks, app extensions, share targets, file associations, startup tasks ... all without switching to full MSIX packaging or changing your existing installer." — [Microsoft Learn: Grant package identity to non-packaged apps](https://learn.microsoft.com/en-us/windows/apps/desktop/modernize/grant-identity-to-nonpackaged-apps)
- Register per user with `Add-AppxPackage -Path <pkg> -ExternalLocation <install dir>`; unregister with `Get-AppxPackage <name> | Remove-AppxPackage`; per-machine uses `Add-AppxPackage -Stage` + `Add-AppxProvisionedPackage`. — [Microsoft Learn: Grant package identity](https://learn.microsoft.com/en-us/windows/apps/desktop/modernize/grant-identity-to-nonpackaged-apps)
- The identity package must be signed with a certificate trusted on the target machine; a self-signed one must be imported into Trusted People (error `CERT_E_UNTRUSTEDROOT` 0x800B0109 otherwise); "a production certificate from an IT Department or a service like Azure Trusted Signing will be required to register the package on end user computers." — [Microsoft Learn: Grant package identity](https://learn.microsoft.com/en-us/windows/apps/desktop/modernize/grant-identity-to-nonpackaged-apps)
- The exe links to the package through an embedded side-by-side manifest `<msix publisher= packageName= applicationId=/>` that must match `Identity/@Name`, `@Publisher` and `Application/@Id`; mismatch gives 0x80073D54 or silent absence of identity; `ExternalLocation` must equal the real install directory. — [Microsoft Learn: Grant package identity](https://learn.microsoft.com/en-us/windows/apps/desktop/modernize/grant-identity-to-nonpackaged-apps)
- Sparse manifest recommends `MinVersion 10.0.19041.0`, `uap10:AllowExternalContent=true`, `uap10:RuntimeBehavior="win32App"`, `uap10:TrustLevel="mediumIL"`, capabilities `runFullTrust` and `unvirtualizedResources`. — [Microsoft Learn: Share sheet receive](https://learn.microsoft.com/en-us/windows/apps/develop/windows-integration/integrate-sharesheet-receive)

**Share sheet (receive and send)**
- Share target manifest: `<uap:Extension Category="windows.shareTarget"><uap:ShareTarget><uap:SupportedFileTypes>...<uap:DataFormat>StorageItems</uap:DataFormat>`. For packaged desktop apps built with Windows App SDK there is no `OnShareTargetActivated`; check `AppInstance.GetCurrent().GetActivatedEventArgs()` for `ExtendedActivationKind.ShareTarget`, then use `ShareOperation.Data.GetStorageItemsAsync()`, `ReportStarted()` and `ReportCompleted()`. — [Microsoft Learn: Share sheet receive](https://learn.microsoft.com/en-us/windows/apps/develop/windows-integration/integrate-sharesheet-receive)
- Sending: desktop apps (WinUI 3, WPF, WinForms, packaged or not) must use `IDataTransferManagerInterop.GetForWindow` rather than `GetForCurrentView`. — [Microsoft Learn: Share sheet (send)](https://learn.microsoft.com/en-us/windows/apps/develop/windows-integration/integrate-sharesheet-send) (via search summary)
- All apps can be targets in the Windows 11 share dialog; unpackaged apps can use sparse manifests for context-menu extensions. — [Windows Developer Blog 2021](https://blogs.windows.com/windowsdeveloper/2021/07/19/extending-the-context-menu-and-share-dialog-in-windows-11/)

**Right-click (IExplorerCommand)**
- Windows 11 apps extend the modern File Explorer menu by implementing `IExplorerCommand` and registering with app identity; this applies to packaged apps and unpackaged Win32 apps with a sparse package. A file-type association or `Open with` does not give a general-purpose context-menu entry. — [Microsoft Learn: Add a File Explorer context menu command](https://learn.microsoft.com/en-us/windows/apps/desktop/modernize/integrate-packaged-app-with-file-explorer)
- Manifest: register the DLL as `windows.comServer` with `com:SurrogateServer` and `com:Class Id=<CLSID> Path=<dll> ThreadingModel="STA"`, then `desktop4:Extension Category="windows.fileExplorerContextMenus"` with `desktop5:ItemType Type="*"` (files), `Directory`, or `Directory\Background`, each with `desktop5:Verb Id= Clsid=`. After install restart Explorer or sign out. A command registered this way "appears in the Windows 11 context menu"; "Show more options" is for legacy handlers. — [Microsoft Learn: Add a File Explorer context menu command](https://learn.microsoft.com/en-us/windows/apps/desktop/modernize/integrate-packaged-app-with-file-explorer)
- A Microsoft Q&A thread reports that a registry-based command (no package) shows only under "Show more options"; a community write-up says the package must be signed. — [Microsoft Q&A: adding an item to Windows 11 context menu](https://learn.microsoft.com/en-us/answers/questions/832880/adding-an-item-to-windows-11-context-menu) (via search summary)

**Global hotkey, clipboard**
- `RegisterHotKey(hWnd, id, fsModifiers, vk)`: with `hWnd = NULL` the hotkey belongs to the calling thread and `WM_HOTKEY` is posted to its queue; fails if the key is already registered by another hotkey, though some default OS hotkeys (for example PrintScreen) may be overridden while one of the app's windows is foreground; F12 is reserved; `MOD_NOREPEAT` stops auto-repeat. Minimum client Windows Vista. — [Microsoft Learn: RegisterHotKey](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-registerhotkey)
- Clipboard monitoring: register a clipboard format listener; Microsoft recommends it over a clipboard-viewer chain because it is "simpler to implement and avoids problems if programs fail to maintain the clipboard viewer chain properly"; Windows Vista added listeners; the sequence number is not a notification method and must not be polled. — [Microsoft Learn: Using the Clipboard](https://learn.microsoft.com/en-us/windows/win32/dataxchg/using-the-clipboard)

**Jump list and toasts**
- The Windows App SDK jump list API "is not available in unpackaged apps"; WPF's `System.Windows.Shell.JumpList` with `JumpTask` is the older route (tasks are launched as command-line arguments); an explicit AppUserModelID must be set at startup before any UI or jump-list work (`SetCurrentProcessExplicitAppUserModelID`). — [Microsoft Learn: Jump list](https://learn.microsoft.com/en-us/WINDOWS/APPS/develop/windows-integration/jump-list); [Microsoft Learn: Application User Model IDs](https://learn.microsoft.com/windows/win32/shell/appids) (via search summaries)
- Windows App SDK local app notifications "work in both packaged and unpackaged apps and do not require package identity"; push (WNS) background delivery and COM activation need identity. — [Microsoft Learn: Modernize with package identity](https://learn.microsoft.com/en-us/windows/apps/desktop/modernize/modernize-packaged-apps)
- App notification code: `new AppNotificationBuilder().AddArgument(...).AddText(...).AddButton(new AppNotificationButton("...").AddArgument("action","..."))` then `AppNotificationManager.Default.Show`. Not supported when the app runs elevated (Show fails silently). — [Microsoft Learn: App notifications quickstart](https://learn.microsoft.com/en-us/windows/apps/develop/notifications/app-notifications/app-notifications-quickstart)
- Activation: `NotificationInvoked` handles clicks while running; when not running Windows launches the app via COM activation and the kind is `Launch`; call `AppNotificationManager.Register` before `AppInstance.GetActivatedEventArgs`; `activationType="background"` is ignored for desktop apps, so the app must decide itself whether to show a window. — [Microsoft Learn: App notifications quickstart](https://learn.microsoft.com/en-us/windows/apps/develop/notifications/app-notifications/app-notifications-quickstart)
- `ToastNotificationManagerCompat` (Community Toolkit) works for all app types including non-MSIX Win32 apps; `OnActivated` is raised on a background thread; one GitHub reporter found it never fired for a closed app because of the wrong package name/version (anecdote). — [ToastNotificationManagerCompat docs](https://learn.microsoft.com/en-us/dotnet/api/microsoft.toolkit.uwp.notifications.toastnotificationmanagercompat) (via search summary); [GitHub issue summary](https://lightrun.com/answers/microsoft-microsoft-ui-xaml-toastnotificationmanagercompatonactivated-event-not-invoked-when-toast-action-triggered-with-a-clos)
- Repo: today there is no toast; arrival notices are tray balloon tips; there is a single-instance named-pipe hand-off in `ShellMenu.cs` that a share-target launch, jump-list task and toast launch can all reuse. — [App.xaml.cs](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\App.xaml.cs), [ShellMenu.cs](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\Background\ShellMenu.cs)

### Inferences
Per item (effort, risk):
- **Global hotkey (S).** In WPF create a hidden message-only `HwndSource`, `RegisterHotKey(hwnd, 1, MOD_CONTROL|MOD_ALT|MOD_NOREPEAT, vk)`, handle `WM_HOTKEY (0x0312)` in `HwndSource.AddHook`. Always check the return value and `GetLastError`; show a "hotkey in use" warning in Settings and let the user rebind. Hotkey action: bring up a compact "Send" popup on the current clipboard/selected files. Risk: another app owns the combo; Win-key combos are mostly reserved by the shell (unverified, not in the page I read). Pick a default like Ctrl+Alt+S and make it configurable.
- **Clipboard / paste-to-send (S-M).** Add `AddClipboardFormatListener(hwnd)` on the same hidden window, handle `WM_CLIPBOARDUPDATE (0x031D)`. Do not auto-send. Keep only a marker (format list, size) and offer "Send clipboard to <device>" on hotkey/tray click, reading `Clipboard.GetFileDropList()` or text/image at that moment (avoids holding sensitive data). Skip clipboard changes carrying password-manager exclusion formats (`ExcludeClipboardContentFromMonitorProcessing`, `CanIncludeInClipboardHistory`; platform knowledge, unverified here).
- **Tray drop target (S-M).** I found no source that a `NotifyIcon` can accept drops; treat it as not possible (unverified). Practical: tray left-click opens a small borderless topmost WPF "drop dock" near the taskbar with `AllowDrop=True`, reusing the existing `Window_Drop` code in `MainWindow.xaml.cs`, and listing paired devices as large drop targets (drop on a device = send immediately).
- **Jump list (S).** Use WPF `JumpList` with `JumpTask`s ("Receive for 10 minutes", "Send clipboard", device shortcuts) that start `FastShare.exe --action x`, which the existing single-instance hand-off routes. Set the AUMID first, in `OnStartup`, and give the Start-menu/taskbar shortcut the same AUMID (installer step), otherwise the jump list may attach to a different taskbar group.
- **Toasts with actions (M).** Two routes. (A) Windows App SDK `AppNotificationManager` (needs the Windows App SDK runtime/bootstrapper in an unpackaged WPF app; bootstrapper requirement is platform knowledge, unverified here). (B) Community Toolkit `ToastNotificationManagerCompat` (lighter, no runtime; creates the AUMID shortcut + COM activator; note the package-naming confusion in the issue above; I could not determine which package ID is current for .NET 10). Use buttons "Open", "Show in folder", "Accept"/"Decline" for unknown senders (section 5). Because background-activation is ignored on desktop, make "Decline" a cheap, no-window code path. Risk: toasts are suppressed during Focus Assist/Do Not Disturb; keep the tray balloon as a fallback.
- **Share-sheet target and Windows 11 right-click entry (L).** One signed sparse package: Application with `Executable="FastShare.Windows.exe"`, `windows.shareTarget` for `StorageItems`, `windows.comServer` + `windows.fileExplorerContextMenus` for `*`, `Directory`, `Directory\Background`. Embed the `<msix .../>` manifest in the exe; set MinVersion 10.0.19041.0 (project already targets 19041). Share-target activation: because WPF has its own `Main`, check `AppInstance.GetActivatedEventArgs` at startup for `ExtendedActivationKind.ShareTarget`, then reuse the pipe hand-off. For `IExplorerCommand` write a tiny native (C++) DLL whose `Invoke` only starts `FastShare.exe --send` with the items from `IShellItemArray` (or writes to the existing pipe); the doc example hosts it in a `SurrogateServer` (dllhost), so crashes do not take down Explorer, but whether a managed .NET implementation is supported there is something I did not verify; native C++ is the safe route. Keep the existing registry verb as the fallback for Windows 10 and for users without the package (Windows 10 has the classic menu only; unverified). Risk: code-signing cost and flow (Azure Trusted Signing or SignPath, per the earlier report), installer must call `Add-AppxPackage -ExternalLocation` per user, update flow must re-register when the exe path changes, and Explorer restart after first install.
- **Win 10/11 split:** hotkey, clipboard, jump list, tray, toasts work on both. `IExplorerCommand` modern menu and the Windows 11 share dialog are Windows 11; Windows 10 uses the classic Share charm UI for share targets (unverified).

### Gaps
- Whether .NET (managed) `IExplorerCommand` is supported in `dllhost` surrogate: not found.
- Which Community Toolkit package ID is correct for .NET 10 unpackaged toasts: search results mixed `Microsoft.Toolkit.Uwp.Notifications` and `CommunityToolkit.WinUI.Notifications`.
- Whether Win-key hotkeys are blocked: not in sources.
- Windows 10 behaviour of sparse-package share targets: not checked.

## 4. Proximity ("bring devices together")

### Takeaway
The realistic proximity feature is "nearest device first" using BLE signal strength, plus NFC tap only between two Android phones and only as a pairing/trigger. PCs have no mainstream NFC path, Android Beam is gone, UWB has no Windows API and is foreground-only on Android. Do not build UWB or Windows NFC.

### Cited Findings
- NFC Host Card Emulation (Android 4.4+): extend `HostApduService`, declare `android.permission.BIND_NFC_SERVICE`, `<host-apdu-service>` with `<aid-group>`/`<aid-filter>`; readers `SELECT AID`; only a single logical channel; if several services register the same AID the system asks the user (or uses the default wallet app). — [Android Developers: Host-based card emulation](https://developer.android.com/develop/connectivity/nfc/hce)
- Android Beam: `NfcAdapter.CreateBeamUrisCallback` and `OnNdefPushCompleteCallback` are deprecated at API 29; current reference pages say the feature is removed; removal release not confirmed here; no first-party replacement is named. — [Android API diff 29: NfcAdapter.CreateBeamUrisCallback](https://developer.android.com/sdk/api_diff/29/changes/android.nfc.NfcAdapter.CreateBeamUrisCallback); [Wikipedia: Android Beam](https://en.wikipedia.org/wiki/Android_Beam) (deprecated starting with Android 10)
- UWB (`androidx.core.uwb`): needs an out-of-band exchange of address/channel; "The app initiating new UWB ranging sessions must be a foreground app or service unless background ranging is supported"; in background the app does not receive ranging reports until foreground; `RangingCapabilities` to check support. — [Android Developers: UWB](https://developer.android.com/develop/connectivity/uwb)
- Wi-Fi RTT ranging to a Wi-Fi Aware peer, and Aware discovery constrained to a distance geofence (example 3 m to 10 m), is documented. — [Android Developers: Wi-Fi Aware](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- Windows: `ProximityDevice` is a Windows 8/8.1-era NFC API; a Microsoft Q&A report says NDEF subscriptions stop firing in a WinUI 3 app on Windows 11 while UWP works; a community suggestion is the PC/SC `SmartCardReader` API for readers; I found no deprecation notice and no current desktop guidance. — [Microsoft Q&A: ProximityDevice NFC events not triggered](https://learn.microsoft.com/en-us/answers/questions/1604064/windows-app-proximitydevice-nfc-events-not-trigger)
- Repo: BLE scan with a `ScanFilter` exists, `BLUETOOTH_SCAN`/`ADVERTISE` already declared, Windows has `Networking/BleLink.cs`. — [BleLink.kt](E:\opensorce_airdrop_quickshare_alternative\app\src\main\java\com\fastshare\android\turbo\BleLink.kt)

### Inferences
- **BLE RSSI ordering (S-M, recommended).** Reuse the advert/scan that already finds peers: read `ScanResult.getRssi()` on Android and the advertisement-watcher signal strength on Windows (WinRT `BluetoothLEAdvertisementWatcher`, platform knowledge, unverified here). Smooth with an exponential moving average over 1-2 seconds, sort the device list and highlight the strongest above a threshold (about -55 dBm means "very close", unverified; calibrate per device). RSSI varies by phone model, antenna and body; use it only to order and to pre-select a default, never to authorise anything. No new permission on Android 12+ beyond the declared `BLUETOOTH_SCAN` (set `neverForLocation` if you never derive location).
- **NFC tap between two Android phones (M, optional).** Android Beam is gone, so a "tap to send" must be built as: the receiver's phone exposes an NDEF Type-4-tag via HCE (AID `D2760000850101`, platform knowledge, unverified) carrying a small URI (deep link with device id, ephemeral public key, BLE/Wi-Fi hint); the sender's phone reads it through normal tag dispatch (`ACTION_NDEF_DISCOVERED`/app link) and starts the transfer. It does not move file data. It removes picking from a list but needs both screens on and unlocked-ish (HCE `requireDeviceUnlock`) and the app must be the AID handler. Risk: AID conflicts, per-OEM NFC polling timing, user must hold phones back-to-back at the NFC coil location. I would defer; BLE RSSI plus the share sheet already gives one-tap send.
- **Phone-to-PC tap:** not realistic. Few PCs have NFC readers; Windows API support is shaky per the Q&A thread; skip.
- **UWB:** only a handful of phones have it, foreground-only sessions, needs OOB channel, nothing on Windows (no source either way; unverified). Skip.
- **Wi-Fi Aware RTT distance:** interesting for phone-to-phone only; ties to section 10; skip for now.

### Gaps
- No source for RSSI thresholds or Windows BLE signal-strength API behaviour; my numbers are rules of thumb.
- Android Beam removal version (14?) unverified.
- Whether Windows 11 25H2/26H1 changed NFC APIs: not found.

## 5. "Everyone for 10 minutes" receive mode

### Takeaway
Model it on Google's tier (user-initiated, time-boxed, auto-reverting) and on LocalSend's receiver decisions (PIN, reject, busy, rate-limit codes), enforce the window on the server side, not only in the advert, and never auto-accept an unknown sender.

### Cited Findings
- Google Quick Share "Who can share with you": Your devices (visible with screen off to same-account devices), Contacts (visible while screen on and unlocked), Everyone for 10 minutes (auto-reverts); receiving from iPhone/iPad/Mac needs "Everyone for 10 minutes" (or Receive mode on Pixel). — [Google Android Help: Quick Share](https://support.google.com/android/answer/9286773?hl=en)
- Quick Share and AirDrop interoperability (Pixel 10, Nov 2025) requires the iPhone to be in "Everyone for 10 minutes"; Google describes the link as direct peer-to-peer. — [Google Security Blog, Nov 2025](https://security.googleblog.com/2025/11/android-quick-share-support-for-airdrop-security.html)
- LocalSend v2 receiver outcomes: 401 PIN required/invalid, 403 rejected, 409 blocked by another session, 429 too many requests; the optional PIN goes in `?pin=`; the fingerprint is the SHA-256 of the certificate when HTTPS is used. — [LocalSend protocol](https://raw.githubusercontent.com/localsend/protocol/main/README.md)
- FastShare already has per-device auto-accept, an "Only my devices" mode and a six-digit comparison code derived from the session ID and certificate fingerprint. — [TransferTls.kt](E:\opensorce_airdrop_quickshare_alternative\app\src\main\java\com\fastshare\android\network\TransferTls.kt); [feature gap analysis](E:\opensorce_airdrop_quickshare_alternative\reports\FastShare feature gap analysis.md)
- Prior report items 3, 4 and 17: dangerous-extension badge, prompt-flood limits, and a time-boxed receive mode are all already ranked. — [feature gap analysis](E:\opensorce_airdrop_quickshare_alternative\reports\FastShare feature gap analysis.md)

### Inferences
Design (S-M, mostly protocol and UX):
- State: `Closed` (default) -> `Open(until)` started only by a user action (tile, notification action, window button, jump list). Persist only the `until` timestamp; on process restart, if expired, close. Hard max 10 min (offer 2/10/30), auto-revert, countdown in the tile and tray.
- Advertise only while open: rotate the discoverable name/advert ID each window (random alias, never the account or device serial), stop BLE/LAN adverts on close. Also enforce in the listener: when `Closed`, a connection from an unpaired fingerprint is rejected immediately (so a stale cached address cannot reach the prompt).
- Unknown sender handling: always prompt (never auto-accept), show alias, six-digit comparison code (already available), file count, total size, extension summary, and no thumbnails/previews until accept; cap offer size; block auto-open of dangerous extensions; max one pending prompt per fingerprint, per-fingerprint rate limit (429 equivalent), "block this device" button; cap total queued prompts.
- After accept, offer "Trust this device" (turns into normal pairing) but default to one-time.
- Windows: toast with Accept/Decline (section 3), 60 s prompt timeout. Android: heads-up notification with Accept/Decline `PendingIntent`s; do not launch an activity from a background broadcast (Android 12 notification-trampoline and background-activity-launch rules, platform knowledge, unverified here).
- Reuse: all state lives in the FGS and in the Windows `BackgroundHost`; the LAN server already pins fingerprints so only an "unpaired but allowed this window" branch is new.

### Gaps
- Exact Apple/Google wire behaviour of the 10-minute window (advert contents) not researched; this design is independent of it.
- No source on abuse statistics for open-receive modes (AirDrop cyber-flashing reports were not fetched).

## 6. Clipboard sharing and automatic screenshot / new-photo delivery (Android)

### Takeaway
Android 10+ blocks background clipboard reads, so clipboard send must be an explicit user action routed through a focused UI: share-sheet text, a tile or notification button that opens a transparent activity which reads the clip while focused. Writing the clipboard in the background is allowed (already used for received text). Auto-photo delivery is possible with `ContentObserver` or `JobScheduler` content triggers but is constrained by FGS start rules, Android 14 partial photo access, and Play policy.

### Cited Findings
- "Unless your app is the default input method editor (IME) or is the app that currently has focus, your app cannot access clipboard data on Android 10 or higher." — [Android Developers: Android 10 privacy changes](https://developer.android.com/about/versions/10/privacy/changes)
- Android 12+: first `getPrimaryClip()` of another app's clip shows a toast "APP pasted from your clipboard." — [Android Developers: Android 12 behavior changes](https://developer.android.com/about/versions/12/behavior-changes-all)
- `ClipDescription.EXTRA_IS_SENSITIVE` (API 33; raw key `android.content.extra.IS_SENSITIVE` below 33) hides clipboard preview in the keyboard UI; set it before `setPrimaryClip`; it is a rendering hint, not security. — [Android Developers: Secure clipboard handling](https://developer.android.com/privacy-and-security/risks/secure-clipboard-handling) (via search summary)
- Repo: received text is already written to the clipboard from the background ("Writing the clipboard is allowed even in the background"). — [TransferController.kt](E:\opensorce_airdrop_quickshare_alternative\app\src\main\java\com\fastshare\android\TransferController.kt)
- KDE Connect: live clipboard sync is blocked on Android 10+. — [KDE UserBase: KDE Connect](https://userbase.kde.org/KDEConnect) (cited in the earlier gap report)
- Android 14: `READ_MEDIA_VISUAL_USER_SELECTED`; apps that do not adopt it run in a compatibility mode when the user picks "Select photos"; do not cache `MediaStore` results because access can change; Android 15+ (and Android 14 with Play system updates) support `QUERY_ARG_LATEST_SELECTION_ONLY`. — [Android Developers: Partial photo and video access](https://developer.android.com/about/versions/14/changes/partial-photo-video-access)
- `JobInfo.Builder.addTriggerContentUri` (with `MediaStore.Images.Media.EXTERNAL_CONTENT_URI`, `FLAG_NOTIFY_FOR_DESCENDANTS`) can start a job when content changes; you must re-schedule the job with the same ID and URIs to keep observing; `setTriggerContentUpdateDelay` debounces. Whether it fires with the process dead is not stated. — [JobInfo.Builder reference](https://developer.android.com/reference/android/app/job/JobInfo.Builder) (via search summary)
- Screenshot detection API (Android 14): `Activity.ScreenCaptureCallback`, permission `DETECT_SCREEN_CAPTURE`, register in `onStart`/unregister in `onStop`; fires only while that activity is visible, gives no image, shows a system notice. So it cannot drive a background screenshot sender. — [Android Developers: Screenshot detection](https://developer.android.com/about/versions/14/features/screenshot-detection)
- FGS rules: foreground services started from the background are restricted (exemptions list on the page); services needing while-in-use permissions (location, camera, microphone) cannot start from background; `dataSync` and `mediaProcessing` FGS get a 6 h/24 h limit with `onTimeout` (Android 15); apps targeting 15+ cannot start a `dataSync` FGS from a `BOOT_COMPLETED` receiver. — [Android Developers: FGS background-start restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start); [Android Developers: FGS timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout); [Android Developers: FGS types](https://developer.android.com/develop/background-work/services/fgs/service-types)
- `connectedDevice` FGS needs one of: manifest permissions `CHANGE_NETWORK_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `NFC`, `TRANSMIT_IR`, or a granted `BLUETOOTH_*`/`UWB_RANGING`, or USB permission (FastShare declares `CHANGE_NETWORK_STATE` and `CHANGE_WIFI_STATE`). The timeout page names only `dataSync` and `mediaProcessing`. — [Android Developers: FGS types](https://developer.android.com/develop/background-work/services/fgs/service-types); [AndroidManifest.xml](E:\opensorce_airdrop_quickshare_alternative\app\src\main\AndroidManifest.xml)
- Google Android 13 clipboard share exists on the OS side; Google Quick Share on Windows adds automatic photo backup (Nov 2026, secondary source). — [Google Android Help](https://support.google.com/android/answer/9286773?hl=en); [Borncity](https://borncity.com/news/quick-share-fuer-windows-android-fotos-sichern-ohne-cloud-limit-von-15-gb/)

### Inferences
Clipboard send (S):
- Entry points: (1) normal share target for `text/plain` (already via `SEND */*`); (2) tile `onClick` -> `startActivityAndCollapse(PendingIntent)` to a transparent, `excludeFromRecents`, `noHistory` activity; in `onWindowFocusChanged(hasFocus=true)` read `ClipboardManager.primaryClip`, send, `finish()` (this works because the activity has focus; technique from platform knowledge, not in the page I fetched); (3) notification button doing the same via a `PendingIntent.getActivity` (works on Android 12+ because it is a direct activity PendingIntent, not a trampoline broadcast). Expect the Android 12 toast on first read.
- Hardening: if sender sets `EXTRA_IS_SENSITIVE`, ask before sending; on receive set the flag when the text looks like a secret, auto-clear policy off by default; only auto-open `http/https` links, never other schemes.
- No auto clipboard sync on Android 10+ unless the app is the IME; do not attempt accessibility-service or `READ_LOGS` hacks (Play violation).

Auto-screenshot / new-photo delivery (M-L):
- Observer: while the FGS is alive register `contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, ...)`; on change query `_ID, DISPLAY_NAME, DATE_ADDED, RELATIVE_PATH, IS_PENDING` newer than a stored `lastSeenId`; skip `IS_PENDING=1`; filter `RELATIVE_PATH` containing `Screenshots` for screenshots (path is OEM-dependent) and `DCIM/Camera` for photos. Debounce ~500 ms. For a dead process add a `JobScheduler` `TriggerContentUri` job that starts the FGS (verify on device that it fires with the process killed; not documented).
- Permissions: `READ_MEDIA_IMAGES` (Android 13+) / `READ_EXTERNAL_STORAGE` (<=12). On Android 14+, if the user chose "Select photos" the observer only sees selected items, so detect partial access (`READ_MEDIA_VISUAL_USER_SELECTED` granted without `READ_MEDIA_IMAGES`) and show "Allow all photos for automatic sending". Without full access this feature should be disabled.
- FGS start rules: start the FGS from a visible activity or a tile/notification tap, not from a background broadcast; use `connectedDevice` (no 6 h timeout per docs; do not switch to `dataSync`). Do not rely on `BOOT_COMPLETED` for `dataSync` types on target 15+ (the repo already has `connectedDevice|location`).
- Product rules: opt-in per device, send only to one chosen paired PC, only while on Wi-Fi/charging optional, show a persistent "auto-send on" notification, require unlocked-first-run consent, 10 s undo window, strip location EXIF option. Risk: Google Play's photo/video permission policy applies (not fetched here; the earlier report already lists Play permission scrutiny); keep a sideload/"Play" flavour split if the declaration is refused.

### Gaps
- Exact screenshot folder names across OEMs: unverified.
- Whether `TriggerContentUri` jobs run with the process dead on Android 14-17, and OEM battery killers (Xiaomi, Samsung) effect: not verified.
- Google Play photo/video permission declaration text: not fetched.

## 7. Add files to an in-flight transfer, multi-recipient and multi-device sends

### Takeaway
Quick Share for Windows already lets users add files to an active transfer, so it is table stakes. Fastest safe design is a protocol extension that sends a second `OfferMessage` (new session) on the same authenticated connection or an "add" message that appends to the current session, with the receiver's transfer slot kept. Multi-recipient is a sender-side fan-out; throughput is split across radios, so limit parallelism and say so.

### Cited Findings
- Quick Share for Windows 1.0.2555.1 "makes it possible to add more files to an in-progress transfer without having to start over." — [Android Authority](https://www.androidauthority.com/quick-shares-windows-app-now-looks-a-little-more-like-an-android-app-3661953/)
- LocalSend v2: `POST /prepare-upload` returns a session ID and per-file tokens; files upload in parallel; 409 means "blocked by another session"; there is no documented append call. — [LocalSend protocol](https://raw.githubusercontent.com/localsend/protocol/main/README.md); [DeepWiki summary](https://deepwiki.com/localsend/localsend/2.2-file-transfer-system)
- FastShare Windows receiver: one transfer at a time (`_transferSlot (1,1)`), up to 8 connections, fixed `OfferMessage.Files`, `ResumeMessage` offsets per file. — [LanTransferServer.cs](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\Networking\LanTransferServer.cs); [ProtocolMessages.cs](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Protocol\ProtocolMessages.cs)
- Wi-Fi Aware data-path counts: early devices 2 concurrent NDPs, newer up to 8 (developer blog, not a spec); `Characteristics.getNumberOfSupportedDataPaths` (API 33) exists. — [research note: wifi_aware_nan.md](E:\opensorce_airdrop_quickshare_alternative\research_notes\Router free Android PC transfer\wifi_aware_nan.md)

### Inferences
- **Add files (M).** Add `AddFilesMessage(SessionId, Files)` (bump `ProtocolVersion`, negotiate in Hello). Receiver: if the session is still `Receiving`, append to its queue and show "+3 files" in the progress card/toast; if complete or cancelled, reply an error and the sender starts a normal new session. Sender: the UI keeps the active session's file list mutable until `CompleteMessage` is sent; late additions are queued after the file in progress (never interrupt a file mid-stream so the existing resume/ack stays valid). Because the receiver prompt/ack already covers trust, adding files after accept should not re-prompt when the sender is a paired device; for an unknown (Everyone-mode) sender re-prompt for the added items. On Android the Share Target must come back to the running transfer: use `launchMode="singleTask"`/`onNewIntent` so a second share while sending appends instead of starting a parallel session.
- **Multi-recipient (M).** Sender opens N independent sessions sharing one file reader: read each chunk once into a ring buffer and let each peer stream consume it at its pace, with a bound (for example 4 peers) and per-peer progress rows. Over the same Wi-Fi LAN the total goes up to the AP's capacity; over Wi-Fi Direct/hotspot a phone is usually one radio, so N peers split the rate (state it in the UI). Protocol impact is nil because sessions are independent. Android share sheet entry: multi-select of Direct Share targets is not supported by the system; offer a "Send to several" screen after the first pick.
- **PC receiving several senders:** `_transferSlot=1` queues; consider raising to 2 for SSD targets only after measuring.

### Gaps
- Exact wire behaviour of Quick Share's add-files: not found.
- Real throughput split when sending to several phones at once: not measured.

## 8. Link / QR sharing for unpaired devices, browser receive and TLS trust

### Takeaway
Use the phone/PC itself as a tiny HTTP server: the QR carries `address + port + one-time token` (and a TLS fingerprint for the app-to-app case). For a browser, serve plain HTTP on the LAN (no certificate warning, Chrome treats private-IP HTTP as not warning-worthy), accept the lack of secure-context features, and protect with the one-time token and short expiry. Android 17 adds a local-network permission to plan for.

### Cited Findings
- LocalSend: the receiver can open a URL in the browser to download a file; endpoints `prepare-download` and `download?sessionId=&fileId=`; `deviceType` has `web`; default port 53317 with UDP multicast 224.0.0.167:53317 for discovery; a device can be probed directly over HTTPS on 53317. — [LocalSend protocol](https://raw.githubusercontent.com/localsend/protocol/main/README.md)
- Per-device self-signed cert with SHA-256 fingerprint, falling back to HTTP for browser downloads. — [LocalSend protocol](https://github.com/localsend/protocol) (via earlier notes)
- PairDrop: WebRTC with a signaling server only for setup; same-network discovery, 6-digit code or QR pairing, temporary public rooms (5-letter code or QR), TURN relay for devices behind NAT; "you still have to trust the PairDrop server". — [PairDrop on GitHub](https://github.com/schlagmichdoch/Pairdrop) (via search summary)
- Chrome will not warn for plain HTTP to single-label hostnames or local IP addresses such as 192.168.0.1 (the new "ask before HTTP" default targets public sites). — [Google Chrome blog: HTTPS by default](https://blog.google/security/https-by-defau/) (via search summary); [heise](https://heise.de/-10962985)
- Chrome Local Network Access: from Chrome 142 desktop, `fetch()`/subresource/iframe requests from a public site to a private IP or `.local` host trigger a permission prompt; permission-gated local requests are exempted from mixed-content checks; the page itself should still be a secure context. — [Chrome for Developers: Local Network Access](https://developer.chrome.com/blog/local-network-access) (via search summary)
- Android 17 (target SDK 37): `ACCESS_LOCAL_NETWORK` runtime permission (in the `NEARBY_DEVICES` group); legacy apps (target < 37) with `INTERNET` get an implicit grant; blocked TCP connections appear as timeouts; NSD picker (`DiscoveryRequest#FLAG_SHOW_PICKER`) and addresses obtained from `NsdManager.resolveService` need no permission. The Android 16 opt-in table lists incoming and outgoing TCP and UDP unicast/multicast/broadcast as requiring it. — [Android Developers: Local network permission](https://developer.android.com/privacy-and-security/local-network-permission); [Android 17 behavior changes](https://developer.android.com/about/versions/17/behavior-changes-17); [Android 16 behavior changes](https://developer.android.com/about/versions/16/behavior-changes-16)
- Repo: the app already runs its own TLS server with pinned certificate fingerprints, and QRCoder is a dependency on Windows; `PullShare.cs` shows an existing "PC shares a folder to a paired phone" message set. — [TransferTls.kt](E:\opensorce_airdrop_quickshare_alternative\app\src\main\java\com\fastshare\android\network\TransferTls.kt); [FastShare.Windows.csproj](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\FastShare.Windows.csproj); [PullShare.cs](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\Networking\PullShare.cs)

### Inferences
Two designs:
- **A. App-to-app QR (S-M).** QR payload (`fastshare://p?a=192.168.1.5&p=53317&f=<sha256 fp>&t=<128-bit one-time token>&e=<epoch+120s>`); scanner connects over TLS, pins the fingerprint from the QR (no TOFU window), presents the token; receiver accepts once, then optional "trust" for pairing. The QR is out-of-band so it authenticates the server without a CA. Also works with Wi-Fi Direct/hotspot addresses (put SSID/PSK inside the QR as a second record). Expiry and single use are enforced by the host, so "revoke" = close/rotate the token.
- **B. Browser page (M).** The sender (phone or PC) starts an HTTP listener on an ephemeral port, shows QR/link `http://192.168.x.y:PORT/d/<token>`, serves a tiny static page and `GET /d/<token>/file/<id>` (download) or `POST /u/<token>` (browser uploads to the host), with `Content-Disposition`, `Range` support and a progress notification. Use plain HTTP, not a self-signed HTTPS cert: browsers show a full-page certificate warning for self-signed HTTPS and a private-IP HTTP page shows no warning in Chrome per the sources above. Limits: HTTP means no secure-context APIs (no service worker, no clipboard API write, File System Access) in the browser; anyone on the same network who sees the token can fetch, so use 128-bit tokens, one-time or N-use, short expiry, bind to the Wi-Fi interface only, rate limit, and show an in-app approval prompt for the first request. Android 12+ clear-text: set a `networkSecurityConfig` only if the app itself makes HTTP calls (a server does not need it; unverified). Android 16/17: because the app both accepts and makes LAN connections, plan `ACCESS_LOCAL_NETWORK` when target SDK moves to 37 (until then the implicit grant applies).
- A public-site-to-LAN design (like PairDrop's hosted page calling the phone) hits Chrome LNA prompts and mixed-content problems, so do not do that; serve the page from the device.
- Effort: A is S-M (the PC already has QRCoder and TLS pinning); B is M (new embedded HTTP listener on both sides, UI for token/expiry).

### Gaps
- Firefox/Safari treatment of private-IP HTTP pages and of Local Network Access: not checked (the summary found only a Firefox bug about HTTPS-Only mode and RFC 1918 ranges).
- iOS Safari behaviour: out of scope (Android + Windows only).
- Exact current LocalSend wire details for browser upload/receive: only the download path was read.

## 9. Cloud-free "link with expiry" and Private-share controls (expiry, revoke, view-once)

### Takeaway
Without a server, only controls enforced by the host that serves the bytes are real: expiry, revoke and view-once work while the host device is online and awake, and mean nothing once the recipient has copied the data. Build them as token state in the host's embedded listener (section 8B) and be honest in the UI.

### Cited Findings
- LocalSend implements a download side with `prepare-download` and per-file download URLs (a server-style link protocol without cloud). — [LocalSend protocol](https://raw.githubusercontent.com/localsend/protocol/main/README.md)
- PairDrop needs a signaling server and TURN for cross-network sharing and "you still have to trust the PairDrop server" (so truly serverless cross-network links are not what it does). — [PairDrop on GitHub](https://github.com/schlagmichdoch/Pairdrop) (via search summary)
- Android 15 limits `dataSync` FGS to 6 h per 24 h but not `connectedDevice`; a long-lived link needs an FGS running while links are active. — [Android Developers: FGS timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout)

### Inferences
- **Mechanics (M).** A share record = `{id, token(128-bit), files, createdAt, expiresAt, maxDownloads, viewOnce, recipientFingerprint?}` stored in the app database. The host serves only if `now < expiresAt`, downloads left, and token matches. `viewOnce` = `maxDownloads=1` and delete the record (and a cached copy) when the first full range completes; support `Range` resume only inside the first session. Revoke = delete record, so the next request returns 410. Offer expiry choices (10 min, 1 h, 24 h) and a revoke list in the UI/tray. Optional per-recipient binding by requiring a paired device certificate instead of a bearer token.
- **What cannot be promised:** the recipient can screenshot, copy or save the file (view-once is an honesty-level control); expiry requires the host to be reachable (phone asleep or off Wi-Fi means no access, which is itself a form of expiry); no access from outside the LAN without a relay or port mapping (UPnP/NAT-PMP are fragile and a security risk; avoid).
- **Offline "link" alternative:** for far-away recipients use the pairing + remote-mode path the app already has, or an explicitly user-chosen relay later; I do not recommend adding a cloud store (conflicts with the product premise per the earlier report).
- Risk: abuse as an open file server on public Wi-Fi; default to LAN-only, require approval for first access, show "link active" notification and auto-close on network change.

### Gaps
- No standard for serverless expiring links exists in the sources; this is design reasoning, not a researched pattern.
- Windows firewall profile (Public network) will block the listener unless a rule exists (the earlier report item 6 covers it).

## 10. Wi-Fi Aware (NAN) as the AWDL-like path

### Takeaway
Android has a complete Wi-Fi Aware API (since 8.0) and 4.0 pairing since Android 14, but device support is per phone and the OS may refuse it when Wi-Fi Direct, SoftAP or tethering is active. Windows has no public Wi-Fi Aware API, so NAN can only help phone-to-phone; keep Wi-Fi Direct/LAN/hotspot for phone-to-PC. This repeats the earlier detailed note, summarised here.

### Cited Findings
- Check `PackageManager.FEATURE_WIFI_AWARE`, then `WifiAwareManager.isAvailable()`; availability can change at any time (`ACTION_WIFI_AWARE_STATE_CHANGED`); some devices do not support Aware when Wi-Fi Direct, SoftAP or tethering is in use. — [Android Developers: Wi-Fi Aware](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- Data path: `WifiAwareNetworkSpecifier.Builder(discoverySession, peerHandle).setPskPassphrase(...).setPort(port).build()` then `ConnectivityManager.requestNetwork` with `TRANSPORT_WIFI_AWARE`. — [Android Developers: Wi-Fi Aware](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- Aware ranging via Wi-Fi RTT and distance-constrained discovery (3-10 m example). — [Android Developers: Wi-Fi Aware](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- Support is per device via the Wi-Fi Vendor HAL NAN interface and feature XML; spec versions 2.0, 3.0, 3.1, 4.0; instant mode (API 33) lasts 30 s; pairing APIs from API 34; early devices 2 NDPs, newer up to 8. — [research note: wifi_aware_nan.md](E:\opensorce_airdrop_quickshare_alternative\research_notes\Router free Android PC transfer\wifi_aware_nan.md) (cites [AOSP Wi-Fi Aware](https://source.android.com/docs/core/connect/wifi-aware))
- Windows: `WIFI_ADAPTER_TYPE` has only extensible station, Wi-Fi Direct role, secondary station; no Learn page for Windows Wi-Fi Aware; Windows 11 Release Preview notes mention none. — [Microsoft Learn: WIFI_ADAPTER_TYPE](https://learn.microsoft.com/en-us/windows-hardware/drivers/ddi/wificx/ne-wificx-wifi_adapter_type); [research note](E:\opensorce_airdrop_quickshare_alternative\research_notes\Router free Android PC transfer\wifi_aware_nan.md)
- Nearby Connections upgrades to the highest-bandwidth medium and lists Wi-Fi Aware among them. — [google/nearby connections README](https://github.com/google/nearby/blob/main/connections/README.md)
- Manifest permissions are already largely in place: `NEARBY_WIFI_DEVICES`, `CHANGE_WIFI_STATE`, `ACCESS_FINE_LOCATION`. — [AndroidManifest.xml](E:\opensorce_airdrop_quickshare_alternative\app\src\main\AndroidManifest.xml)

### Inferences
- Phone-to-phone: add a `NanLink` transport next to the existing Wi-Fi Direct link, choose it only if both sides report `FEATURE_WIFI_AWARE`, `isAvailable()`, and a free data path; fall back to the current Wi-Fi Direct logic when `requestNetwork` times out (existing findings in memory show join failures on some phones). Use `setPskPassphrase` with a key derived from the existing pairing, so there is no PIN prompt. Effort M-L, high device-variance risk; do after the cheaper items.
- Phone-to-PC: unchanged: LAN, Windows Wi-Fi Direct (existing `WifiDirectLink.cs`), hotspot. A future Windows NAN path would need OS and driver support nobody has announced (unverified; absence of documentation only).

### Gaps
- No device support list: no authoritative public list exists in sources I read; the practical answer is runtime detection.
- Android 17 Aware architecture change: PDF not readable (per the earlier note).

## 11. Phone Link-style features that fit the core

### Takeaway
Keep to arrival awareness: a toast on Windows and a notification on Android with Open and Show-in-folder actions, plus a recent-photos strip on the phone's send screen. Skip notification mirroring, SMS and calls (sensitive permissions, off-core), as the earlier report concluded.

### Cited Findings
- Windows toasts with buttons and arguments are available unpackaged (section 3) and COM activation brings the app back from a closed state; `NotificationInvoked` carries the arguments. — [Microsoft Learn: App notifications quickstart](https://learn.microsoft.com/en-us/windows/apps/develop/notifications/app-notifications/app-notifications-quickstart)
- Android 14 partial photo access must be handled when listing recent photos (query `MediaStore` fresh, not a cache; `READ_MEDIA_VISUAL_USER_SELECTED`). — [Android Developers: Partial photo and video access](https://developer.android.com/about/versions/14/changes/partial-photo-video-access)
- Notification actions use `PendingIntent`s; use `setAutoCancel` and explicit immutable intents. — [Android Developers: Create a notification](https://developer.android.com/develop/ui/compose/notifications/create-notification)
- Phone Link/Link to Windows offers drag-and-drop of files over the same Wi-Fi network; Phone Link's Share window and Start-menu send are the Microsoft entry points. — [Microsoft Support](https://support.microsoft.com/en-us/windows/apps/phonelink/seamlessly-transfer-content-between-your-devices); [Windows Latest](https://www.windowslatest.com/2025/02/23/hands-on-windows-11s-start-menu-feature-lets-you-send-files-to-android-phone/amp/)
- Repo: Windows has History (`Background/History.cs`) and a receive card (`ReceiveCard.xaml`); `FileOpen.kt` exists on Android. — [App.xaml.cs](E:\opensorce_airdrop_quickshare_alternative\windows\FastShare.Windows\App.xaml.cs); [FileOpen.kt](E:\opensorce_airdrop_quickshare_alternative\app\src\main\java\com\fastshare\android\FileOpen.kt)

### Inferences
- **Arrival toast on Windows (M, part of section 3).** Content: sender name, file count, thumbnail (the app already builds thumbnails in `Ui/Thumbnails.cs`), buttons "Open" (`Process.Start` with `UseShellExecute`) and "Show in folder" (`explorer.exe /select,"path"`); when the app is not running toast activation relaunches it with arguments. For a safe default, "Open" is hidden for dangerous extensions (earlier report item 3).
- **Arrival notification on Android (S).** After each completed receive post one grouped notification: title "N files from <PC>", `contentIntent` = open the received item with `FileProvider` + `FileOpen.kt`, extra action "Share onward"; use `POST_NOTIFICATIONS` already declared. Avoid launching activities from the background.
- **Recent-photos strip (S-M).** On the phone Send screen, query `MediaStore.Images` newest 20 (`QUERY_ARG_LATEST_SELECTION_ONLY` when only partial access), show a horizontal strip, one-tap multi-select, then send to the last-used device. This pairs with the photo sender in section 6 but needs no background access, so it is the safer first step.
- **PC-side mirror:** the existing PC folder browse (`PullShare`) already covers "browse phone/PC files"; no need for Phone Link-style SMS or call features.

### Gaps
- Phone Link's own recent-photos behaviour and API are not publicly documented for third parties; no source for any Microsoft API to plug into it.
