# Platform polish, accessibility, store policy and trust requirements for a 2026 Android + Windows file sharing app, checked against FastShare

Research date: 2026-11-25. Repo inspected: E:\opensorce_airdrop_quickshare_alternative (branch speed-choice-and-polish, uncommitted work present). Status key: DONE / PARTLY / MISSING. Repo facts cite file paths (inspected this session); external facts cite URLs fetched this session. Items I could not source are in the Gaps subsections, not in Cited Findings.

Repo baseline (inspected): app/build.gradle.kts has compileSdk 35, targetSdk 35, minSdk 26, versionName 0.1.0, R8 on for release, Compose BOM 2024.12.01, appcompat 1.7.0, activity-compose 1.10.0. No .github folder, no LICENSE, SECURITY or PRIVACY file in the repo root. README says Windows app is a self-contained single-file x64 .NET 10 publish (dotnet publish -r win-x64), no installer file found (no .iss, .wxs, appxmanifest, msix, velopack, nsi). Git remote is github.com/XNova65/fastshare.

---

## Android 13-17 UX: edge-to-edge, predictive back, target SDK deadlines, large screens, per-app language, notifications, FGS, shortcuts, tiles

### Takeaway
Google Play's deadline to target API 36 for updates passed on 2026-08-31 (extension window ended 2026-11-01), and FastShare still targets 35, so a Play update is blocked until it moves to 36, which forces edge-to-edge with no opt-out, predictive back on by default, and sw600dp orientation/resizability constraints ignored. FastShare already calls enableEdgeToEdge and uses BackHandler, but has no adaptive/large-screen layout, no per-app language, no Direct Share shortcuts and no Quick Settings tile.

### Cited Findings
- Play target API rule: apps and updates must target Android 16 (API 36) from August 31, 2026; the developer extension request ran to November 1, 2026; the prior requirement was API 35 from August 31, 2025. Today is after both dates, so a Play update of a targetSdk-35 app is not accepted. (Caveat: the page's extension text applies to apps that miss the date; I did not find a post-November-1 exception.) — [Play target API level requirements](https://support.google.com/googleplay/android-developer/answer/11926878)
- Edge-to-edge: Android 15 enforced it for targetSdk 35 with an opt-out attribute (windowOptOutEdgeToEdgeEnforcement); for targetSdk 36 the attribute is deprecated and disabled, so apps cannot opt out. — [Android 16 behavior changes](https://developer.android.com/about/versions/16/behavior-changes-16)
- Predictive back: for apps targeting 36 on Android 16+ the predictive back system animations (back-to-home, cross-task, cross-activity) are enabled by default; onBackPressed is no longer called and KEYCODE_BACK is not dispatched. — [Android 16 behavior changes](https://developer.android.com/about/versions/16/behavior-changes-16)
- Large screens: for targetSdk 36, orientation, resizability and aspect-ratio restrictions are ignored on displays with smallest width >= 600dp (portrait/landscape screenOrientation values, resizeableActivity=false, min/maxAspectRatio no effect). Exceptions: games, user opt-in in device aspect ratio settings, screens < sw600dp. Temporary opt-out via PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY. — [Android 16 behavior changes](https://developer.android.com/about/versions/16/behavior-changes-16)
- That opt-out is removed for apps targeting API 37; Android 17 page states the opt-out will no longer be available at targetSdk 37. — [Android 17 behavior changes](https://developer.android.com/about/versions/17/behavior-changes-17)
- Android 17 (API 37) adds the ACCESS_LOCAL_NETWORK runtime permission for apps targeting 37; it is in the existing NEARBY_DEVICES permission group, so users who already granted other nearby-devices permissions are not prompted again. It protects LAN access (discovery and connections to LAN devices). FastShare is a LAN app, so this matters when it targets 37. — [Android 17 behavior changes](https://developer.android.com/about/versions/17/behavior-changes-17)
- Android 16 page: apps targeting 36 get photo-picker "app-owned photos" pre-selection when user limits media access (minor). — [Android 16 behavior changes](https://developer.android.com/about/versions/16/behavior-changes-16)
- Foreground service types: connectedDevice needs FOREGROUND_SERVICE_CONNECTED_DEVICE plus at least one of CHANGE_NETWORK_STATE, CHANGE_WIFI_STATE, CHANGE_WIFI_MULTICAST_STATE, NFC, TRANSMIT_IR in the manifest, or a granted runtime permission from a listed set. FastShare declares CHANGE_WIFI_STATE and CHANGE_NETWORK_STATE, so it satisfies this. — [FGS types](https://developer.android.com/develop/background-work/services/fgs/service-types)
- Location FGS type needs FOREGROUND_SERVICE_LOCATION, location services enabled and a granted location runtime permission. — [FGS types](https://developer.android.com/develop/background-work/services/fgs/service-types)
- Timeouts: mediaProcessing gets about 6 hours per 24; when a timeout is reached the system calls Service.onTimeout(int,int) and the service has a few seconds to call stopSelf() or it ANRs; onTimeout does not exist on Android 13 and lower. dataSync has the same timeout mechanism and apps targeting Android 15+ may not launch a dataSync FGS from a BOOT_COMPLETED receiver. connectedDevice is not listed as a timed type in the text I retrieved. — [FGS types](https://developer.android.com/develop/background-work/services/fgs/service-types)
- Shortcuts: only main (launcher) activities can have shortcuts; static shortcuts live in a resource file, dynamic shortcuts are pushed at runtime; limits vary by device (getMaxShortcutCountPerActivity). — [Shortcuts](https://developer.android.com/develop/ui/compose/system/shortcuts)

FastShare check:
| Requirement | Status | Evidence |
|---|---|---|
| targetSdk 36 for Play updates (deadline passed) | MISSING | app/build.gradle.kts targetSdk = 35, compileSdk = 35 |
| Edge-to-edge | PARTLY | MainActivity.kt:195 calls enableEdgeToEdge with SystemBarStyle; DevelopScreen.kt uses statusBarsPadding/navigationBarsPadding. Other screens (Glass.kt, GlassScreens.kt, SettingsScreen.kt) not individually verified for IME/cutout insets; no imePadding hits found |
| Predictive back | PARTLY | BackHandler used in MainActivity.kt:880, GlassScreens.kt:205, DevelopScreen.kt:203 (empty handler that swallows back during transfer, so no preview animation), PcFoldersScreen.kt. Manifest has no android:enableOnBackInvokedCallback; becomes default at targetSdk 36 |
| Large screen / foldable adaptive layouts | MISSING | Only BoxWithConstraints in Glass.kt and DevelopScreen.kt; no WindowSizeClass, NavigationRail or list-detail; no orientation lock found in manifest (good), but no sw600dp layout |
| Per-app language | MISSING | No locales_config.xml, no LocaleManager/AppCompatDelegate use; values/ has one string (app_name). 104 hardcoded Text("...") literals, 0 stringResource calls |
| Themed (monochrome) icon | UNVERIFIED | mipmap-anydpi-v26 exists; monochrome layer not inspected |
| Notification permission | DONE | POST_NOTIFICATIONS in manifest |
| Notification channels | DONE | TransferService.kt createChannels with CHANNEL_LIVE, CHANNEL_READY, CHANNEL_TRANSFERS |
| Notification progress + grouping | PARTLY | setProgress, setCategory(PROGRESS), setGroup("fastshare.receiving"), Open/Stop actions in TransferService.kt; no Android 16 ProgressStyle / live-update style (grep found none) |
| FGS type declared | DONE | Manifest: foregroundServiceType connectedDevice|location; TransferService.kt passes type via ServiceCompat.startForeground, adds location type only on Android 10-12 with fine-location granted |
| FGS onTimeout handler | MISSING (low risk) | No onTimeout override; connectedDevice not a documented timed type, but needed if dataSync is ever added |
| Location FGS type on Android 13+ | DONE | Gated to API Q..S_V2 only, so no location FGS on 13+ |
| Share-target (receive from share sheet) | DONE | SEND and SEND_MULTIPLE intent-filter for */* |
| Direct Share shortcuts (paired devices in the share sheet) | MISSING | No ShortcutManager, ShortcutInfoCompat, or shortcuts.xml anywhere |
| Quick Settings tile | MISSING | No TileService in manifest or code |
| Boot receiver starting FGS | PARTLY | StartReceiver handles BOOT_COMPLETED and MY_PACKAGE_REPLACED; Android 15 bars dataSync from boot, connectedDevice type is not barred in the text I retrieved. Android 14+ also restricts starting FGS from background; behaviour not tested here |

### Inferences
- Moving to targetSdk 36 is the gating item for any Play release; most of the cost is testing: edge-to-edge insets on every screen, predictive back (the empty BackHandler in DevelopScreen.kt:203 will need an intentional design), and sw600dp layouts on tablets and foldables.
- Because targetSdk 37 adds ACCESS_LOCAL_NETWORK and removes the large-screen opt-out, plan the 36 to 37 hop for 2027 rather than combining them.
- Direct Share shortcuts and a QS tile are the two cheapest visible "Quick Share parity" wins; both are absent.

### Gaps
- I did not retrieve the Android 16 ProgressStyle (progress-centric notification) page or Android 13 per-app language / Android 15 themed-icon pages; requirement details for those are from no source this session and left unverified.
- Predictive back for dialogs, Material 3 Expressive guidance and the QS tile API (TileService, addTileService prompt on API 33) were not fetched.
- Whether connectedDevice has any timeout on Android 15-17: the page text retrieved did not list one, but I did not read the Android 15 change page.

---

## Accessibility: Android TalkBack, touch targets, font scale, contrast, reduce motion; Windows UI Automation, Narrator, high contrast, keyboard

### Takeaway
FastShare's Compose UI is a custom "glass" design with many tiny fixed-sp texts and few semantics; the Windows UI is a WPF app with Automation names only on the four nav buttons and no high-contrast or reduce-motion handling. Both platforms are mostly MISSING for formal accessibility, which also affects store review perception and trust.

### Cited Findings
- WCAG 2.2 SC 2.5.8 Target Size (Minimum), AA: pointer targets at least 24 by 24 CSS pixels unless a listed exception applies (spacing: 24px-diameter circles around undersized targets must not intersect; equivalent control; inline; user-agent control; essential). — [WCAG 2.2 Understanding 2.5.8](https://www.w3.org/WAI/WCAG22/Understanding/target-size-minimum.html)
- Windows/XAML accessibility is built on Microsoft UI Automation; built-in controls report role and content; custom controls need automation peers; keyboard tab order follows layout order; Narrator is the built-in screen reader; not all screen readers support all automation properties, so test several. — [Microsoft Learn accessibility overview](https://learn.microsoft.com/en-us/windows/apps/design/accessibility/accessibility-overview)
- High contrast: XAML controls resolve to high-contrast theme resources automatically; hard-coded colors or explicit styles that block theme lookup break this. — [Microsoft Learn accessibility overview](https://learn.microsoft.com/en-us/windows/apps/design/accessibility/accessibility-overview)
- Compose accessibility doc exists as the reference for semantics, but my retrieval only returned its landing text; the 48dp touch target, 200% font and 4.5:1 contrast figures below are not backed by a fetched passage. — [Compose accessibility](https://developer.android.com/develop/ui/compose/accessibility)

FastShare check (repo evidence):
| Requirement | Status | Evidence |
|---|---|---|
| TalkBack labels | PARTLY | 11 contentDescription hits in 4 files (7 set, 1 explicitly null); 31 semantics-related hits in 5 files (PcFoldersScreen uses role and stateDescription); 37 clickable usages and 10 Icon( calls suggest unlabeled controls remain. A full audit (Accessibility Scanner / TalkBack run) is needed |
| 48dp touch targets | PARTLY | Some controls enforce heightIn(min = 48.dp) (ImageEditor.kt:310, PcFoldersScreen.kt:603/704) but BackgroundSetup.kt uses 28dp/34dp circles and no minimumInteractiveComponentSize usage found |
| Large font scaling to 200% | PARTLY / RISK | Text is in fixed sp (most common: 13sp x35, 14sp x30, 12sp x26) with fixed lineHeight; DevelopScreen.kt:371 48.sp speed readout with 52.sp lineHeight; no fontScale testing evidence; custom Canvas screens not checked |
| Contrast WCAG 2.2 AA | UNVERIFIED | Translucent "glass" surfaces over a wallpaper (Glass.kt, Wallpaper.kt) make contrast variable; not measured |
| Reduce motion | PARTLY | ANIMATOR_DURATION_SCALE == 0 checked in DevelopScreen.kt:206 and receive/ReceiveFx.kt:102; other animations (Glass, Snap) not covered |
| Live regions for progress/state | MISSING | No liveRegion hits |
| Windows UI Automation names | PARTLY | AutomationProperties.Name on 4 nav RadioButtons in MainWindow.xaml; commit 288af08 message mentions screen-reader names, but only 7 AutomationProperties hits in 2 files exist in code |
| Windows high contrast | MISSING | No SystemParameters.HighContrast or SystemColors use; Theme.xaml hard-codes a dusk-image glass theme (Ui/Frost.cs, Assets/dusk*.jpg) |
| Windows keyboard navigation | UNVERIFIED | Standard WPF tab order; custom glass controls and tray menu not tested |
| Windows reduce animation | MISSING | No SystemParameters.ClientAreaAnimation check |
| Windows DPI awareness manifest | MISSING | No app.manifest or dpiAware / PerMonitorV2 in csproj or code; WPF defaults to per-monitor DPI on .NET Core 3+ (training knowledge, not sourced) so likely fine, but not declared |
| Windows dark/light + accent | MISSING | No AppsUseLightTheme or SystemEvents hits; theme is fixed dark glass |

### Inferences
- The largest accessibility risk is the translucent glass visual language: contrast and high-contrast mode cannot be guaranteed without a solid-fallback theme triggered by the OS high-contrast setting on Windows and by "remove animations / increase contrast" settings on Android.
- WCAG 2.2 AA 24px minimum is easily met; Android's own 48dp guideline is the stricter practical bar and a few FastShare controls (28-34dp circles) fall below it.

### Gaps
- I did not fetch Android's 48dp / 200% font scale / 4.5:1 contrast statements from developer.android.com (retrieval returned only the landing page), nor WCAG 1.4.3/1.4.4 pages; those numbers come from general knowledge and are not cited here.
- No actual TalkBack or Narrator run was performed; statuses are from static grep only.

---

## Google Play policy for the permissions a sharing app uses

### Takeaway
The riskiest permissions in FastShare's manifest for Play review are MANAGE_EXTERNAL_STORAGE (not present, good), PACKAGE_USAGE_STATS, SYSTEM_ALERT_WINDOW and REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, plus the connectedDevice and location foreground service declarations. Only the first two policy areas were verified from primary Play pages this session.

### Cited Findings
- All files access (MANAGE_EXTERNAL_STORAGE): media file access and any file-selection activity where the user manually picks files are explicitly not permitted uses; use MediaStore or the Storage Access Framework instead; apps that don't need it must remove it from the manifest; permitted/excepted apps declare via the Permissions Declaration Form and apps failing review or not submitting the form may be removed. — [Play All files access policy](https://support.google.com/googleplay/android-developer/answer/10467955)
- Permissions Declaration Form: shown during release when the bundle requests permissions needing a declaration; you cannot publish any changes (even store listing) until the alert is resolved by declaring or removing the permission; you pick core functionality, give review instructions, and Google evaluates against published guidelines. — [Declare permissions for your app](https://support.google.com/googleplay/android-developer/answer/9214102)
- Foreground service declaration: apps targeting Android 14+ must declare each FGS type in Play Console (App content page) with a use-case description and a video. connectedDevice use case is "Continuous Data Transfer to an External Device" (Bluetooth, NFC, IR, USB or network connection); the video must show the user pairing and connecting to an external device directly inside the app (in-app setup and subsequent interaction, not system settings). — [Play FGS requirements](https://support.google.com/googleplay/android-developer/answer/13392821)
- "User perceptible": the user must be aware the FGS task is running, via initiating it or a clear and accurate notification. — [Play FGS requirements](https://support.google.com/googleplay/android-developer/answer/13392821)
- Android recommends dataSync alternatives and, per the Android 15 change, dataSync has a timeout; FastShare does not use dataSync (connectedDevice only), which avoids that timeout. — [FGS types](https://developer.android.com/develop/background-work/services/fgs/service-types)

FastShare permission check:
| Permission (manifest) | Play risk | Status / action |
|---|---|---|
| MANAGE_EXTERNAL_STORAGE | High | DONE: not declared. Only WRITE_EXTERNAL_STORAGE maxSdkVersion 28 |
| File picking | Low | DONE/PARTLY: PickVisualMedia / OpenDocument / OpenDocumentTree used (37 hits in 5 files); verify no broad storage reads |
| FGS connectedDevice (+ location on 10-12) | Declaration form + video | MISSING: no store listing or declaration prepared; video must show in-app connect to PC/phone |
| ACCESS_FINE_LOCATION (maxSdk 32) | Sensitive; Wi-Fi Direct needs it pre-13 | DONE: capped at API 32, NEARBY_WIFI_DEVICES with neverForLocation on 13+ |
| NEARBY_WIFI_DEVICES, BLUETOOTH_SCAN neverForLocation, BLUETOOTH_ADVERTISE | Low | DONE: flags present |
| PACKAGE_USAGE_STATS | High (appears in policy review as special app access) | PARTLY: used in receive/HomeDetector.kt only to detect the home screen; manifest comment says so. Likely to be questioned; replace with a non-usage-stats approach or drop for a Play build |
| SYSTEM_ALERT_WINDOW | High-scrutiny | PARTLY: optional floating arrival card (OverlayCard.kt, Settings.canDrawOverlays); needs a justification or removal on Play flavor |
| REQUEST_IGNORE_BATTERY_OPTIMIZATIONS | Policy-restricted | PARTLY: BackgroundSetup.kt asks via ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS with fallback to settings page; Play restricts this unless core function; a settings-page-only path is safer |
| RECORD_AUDIO, CAMERA | Standard runtime | DONE: Double Snap audio (off by default), QR scan; need privacy disclosure |
| RECEIVE_BOOT_COMPLETED, WAKE_LOCK, VIBRATE | Low | DONE |
| CHANGE_WIFI_STATE, CHANGE_NETWORK_STATE | Low (normal permissions) | DONE: also satisfy connectedDevice prerequisite |

### Inferences
- A "Play" product flavor with PACKAGE_USAGE_STATS, SYSTEM_ALERT_WINDOW and the direct battery-exemption intent removed (kept in a sideload/F-Droid flavor) is the lowest-risk plan; the permission-restriction pages for those three were not fetched, so this is a recommendation, not a confirmed rejection.
- The connectedDevice declaration video must show in-app pairing, so the first-run pairing flow should be recordable without leaving the app.

### Gaps
- Official Play policy text for PACKAGE_USAGE_STATS, SYSTEM_ALERT_WINDOW, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS and background location was not retrieved (the declaration-process page did not name them). Statements about their risk are inference.
- Data Safety form and account-deletion/privacy-policy URL requirements were not researched.

---

## Windows polish: installer, auto-update, signing, firewall, tray, startup, toasts, Explorer menu, theme, DPI, ARM64, localisation

### Takeaway
FastShare Windows ships a raw single-file exe with a registry Run key for autostart, a WinForms NotifyIcon with balloon tips and HKCU registry shell verbs; there is no installer, update mechanism, signing, firewall rule, or ARM64 build. I verified signing and update frameworks only at overview level.

### Cited Findings
- Artifact Signing (Microsoft's managed signing service, formerly Trusted Signing): fully managed signing with certificates in FIPS 140-3 level 3 HSMs, supports Public Trust and Private Trust, integrates with developer toolsets and external timestamping; digest signing means the file never leaves the build endpoint. — [Artifact Signing overview](https://learn.microsoft.com/en-us/azure/artifact-signing/overview)
- Velopack: installation and auto-update framework for desktop apps; SDK check-for-updates integration plus the vpk CLI that builds update packages and installers; supports .NET and other languages. — [Velopack docs](https://docs.velopack.io/)
- LocalSend (the reference competitor) distributes on Windows as EXE installer, portable ZIP, winget, Scoop, Chocolatey, and also F-Droid and APK on Android, plus an unofficial MSIX preview. — [LocalSend README](https://raw.githubusercontent.com/localsend/localsend/main/README.md)

FastShare check:
| Requirement | Status | Evidence |
|---|---|---|
| Installer (MSIX/MSI/Velopack/EXE) | MISSING | None in repo; README publishes single-file exe to dist/windows |
| Auto-update | MISSING | No update code |
| Code signing / SmartScreen | MISSING | No signing config; unsigned exe will trigger SmartScreen |
| Start with Windows | PARTLY | BackgroundHost.cs:58 writes HKCU\...\CurrentVersion\Run; works for unpackaged apps; StartupTask only applies to MSIX |
| Tray behaviour | DONE | App.xaml.cs NotifyIcon with ContextMenuStrip, balloon "still running" message |
| Toast notifications with actions | MISSING | Only NotifyIcon balloon tips (App.xaml.cs:37,157); no ToastNotification/AppNotification, no AppUserModelID |
| Explorer context menu | PARTLY | Background/ShellMenu.cs writes classic HKCU\Software\Classes\*\shell and Directory\shell verbs; on Windows 11 these appear only under "Show more options" (training knowledge, not sourced here); no IExplorerCommand modern entry |
| Firewall rule / network profile handling | MISSING | No netsh/INetFwPolicy code; Windows will show the Defender firewall prompt on first listen, and a Public-profile network may block discovery |
| Dark/light/accent | MISSING | Fixed dark theme |
| DPI manifest | MISSING | No app.manifest |
| ARM64 | MISSING | README targets win-x64 only; csproj has no RuntimeIdentifiers |
| Localisation | MISSING | No resx or localized resources found; UseSystemResourceKeys true in csproj strips framework strings |
| Crash handling | PARTLY | DispatcherUnhandledException handler (App.xaml.cs:33) shows tray balloon, logs via Background/AppLog.cs |

### Inferences
- Lowest-effort path for a credible Windows release: Velopack installer plus Artifact Signing (or other OV/EA cert) plus winget manifest; MSIX would add StartupTask and modern Explorer command integration but needs a package identity.
- The Run-key autostart is fine for unpackaged distribution; switching to MSIX would need a StartupTask migration.

### Gaps
- No fetched source for MSIX/winget/MSI requirements, Squirrel status, SmartScreen reputation rules, Windows toast with actions API, IExplorerCommand/Windows 11 context menu, firewall rule creation or Windows on ARM guidance. Artifact Signing eligibility (regions, individual developers, price) was not found in the retrieved page chunks.
- Per-statement training-knowledge items marked above are unverified.

---

## Trust and reliability: diagnostics, crash reporting, signed/reproducible builds, attestations, privacy statement, licence, SBOM, security policy

### Takeaway
FastShare has a local log and a design doc promising no telemetry, but ships no LICENSE, SECURITY, privacy statement, SBOM, CI, or attestation, and has no diagnostics export UI found. For F-Droid, reproducible builds are verified by copying upstream APK signatures, which constrains toolchain choices (notably the NDK and MediaPipe native libs).

### Cited Findings
- F-Droid verifies reproducible builds by APK signature copying: it compares upstream's APK to its own rebuild and, only if they match, publishes the developer-signed APK; requires setting Binaries and AllowedAPKSigningKeys in metadata; apksigner should be used for signing. — [F-Droid Reproducible Builds](https://f-droid.org/docs/Reproducible_Builds/)
- Mismatched JDK or NDK versions, timestamps and build paths cause non-reproducible APKs; NDK-built code is much more sensitive; F-Droid build server supports JDK 8, 11, 17, 21, 25. — [F-Droid Reproducible Builds](https://f-droid.org/docs/Reproducible_Builds/)
- GitHub artifact attestations link an artifact to its build instructions; reusable workflows can reach SLSA v1.0 Build Level 3; public repos use the Sigstore Public Good Instance with a public transparency log, private repos use GitHub's own Sigstore instance without a transparency log. — [GitHub artifact attestations](https://docs.github.com/en/actions/concepts/security/artifact-attestations)
- LocalSend uses Weblate for translations (community-managed JSON locale files under app/assets/i18n) and ships its README in English and Chinese; the exact number of shipped languages is not in the README. — [LocalSend README](https://raw.githubusercontent.com/localsend/localsend/main/README.md)

FastShare check:
| Requirement | Status | Evidence |
|---|---|---|
| Local diagnostics log | DONE | app AppLog.kt and windows Background/AppLog.cs (log file, local only) |
| Diagnostics export (user-initiated share of log) | MISSING | No FileProvider/log-share code on Android; Windows only mentions "Details are in the FastShare log" |
| No telemetry statement | PARTLY | docs/RESEARCH_AND_MVP_SPEC.md lines 49, 208-224, 384 state no analytics on filenames/hashes, opt-in aggregate timing only; no user-facing privacy statement |
| Crash reporting | PARTLY | Windows DispatcherUnhandledException; no Android uncaught exception handler found beyond AppLog |
| Licence file | MISSING | No LICENSE in repo root |
| SECURITY.md / vulnerability policy | MISSING | None |
| CI / signed builds / attestations | MISSING | No .github folder |
| SBOM | MISSING | No SBOM generation |
| Reproducible Android build | UNVERIFIED | Release is minified (R8) with MediaPipe native libs and abiFilters; benchmark build uses debug signing key; versionCode 1 |
| Play data safety / privacy policy | MISSING | None |
| Backup | DONE | allowBackup=false |

### Inferences
- MIT/Apache-2.0 permit Play and proprietary-friendly reuse while GPL-3.0 is allowed on F-Droid and discourages closed forks; I did not retrieve a licence-effects source, so this is a design choice for the owner to make, and mediapipe/ML Kit (Google Play services style) dependencies may block F-Droid inclusion because ML Kit barcode scanning is a proprietary component (training knowledge, unverified).
- Cheapest trust wins: add LICENSE, SECURITY.md, a short privacy statement, a GitHub Actions workflow with actions/attest and an SBOM step, and an in-app "Export diagnostics" that writes a file the user chooses to share.

### Gaps
- No fetched source for crash-reporting options (ACRA, Sentry self-hosted), GPL vs MIT vs Apache effects, SBOM tooling (CycloneDX, Syft), SECURITY.md conventions, or privacy-statement required contents; no verified count of LocalSend languages.

---

## Localisation: RTL, plurals, number and date formats

### Takeaway
FastShare is effectively English-only and not localisable today: Android strings.xml holds only app_name and all UI text is hardcoded in Kotlin; numbers are formatted with Locale.US. Android RTL is declared but unverified.

### Cited Findings
- Android manifest declares android:supportsRtl="true". — E:\opensorce_airdrop_quickshare_alternative\app\src\main\AndroidManifest.xml (repo)
- AppLog.kt:18 and DevelopScreen.kt:371,786 format dates and numbers with Locale.US; speed readout uses String.format(Locale.US, ...). — repo files app/src/main/java/com/fastshare/android/AppLog.kt and DevelopScreen.kt
- Zero stringResource/getString(R...) calls; 104 hardcoded Text("...") literals in the Android app. — repo grep of app/src/main/java
- LocalSend ships translations through Weblate; community-driven. — [LocalSend README](https://raw.githubusercontent.com/localsend/localsend/main/README.md)

### Inferences
- Localisation needs a string-extraction pass (104+ literals plus notifications in TransferService.kt, e.g. "Open" and "Stop" actions) before per-app language, plurals or RTL can work; the Windows app needs resx extraction similarly.
- Locale.US formatting is deliberate for file sizes but will show wrong decimal separators for many locales; use locale-aware formatting for user-visible values.

### Gaps
- LocalSend's current language count was not found in the README; check the Weblate page. Plural-string and RTL mirroring requirement pages from developer.android.com were not fetched.

---

## Summary of findings and gaps

Biggest verified items: (1) Play's API 36 target deadline passed 2026-08-31 and FastShare targets 35, so update release is blocked until targetSdk 36 (edge-to-edge forced, predictive back default, sw600dp constraints ignored; API 37 adds ACCESS_LOCAL_NETWORK and removes opt-out). (2) No MANAGE_EXTERNAL_STORAGE (good), but PACKAGE_USAGE_STATS, SYSTEM_ALERT_WINDOW and battery-optimization exemption need justification or a non-Play flavor; connectedDevice FGS needs a Play declaration video showing in-app pairing. (3) Accessibility, localisation, adaptive layouts, Direct Share shortcuts, QS tile, installer, signing, auto-update, toast actions, high-contrast, ARM64, LICENSE, SECURITY, CI attestation are all missing. (4) Strengths: notification channels, FGS type declaration, notification permission, enableEdgeToEdge, share-target, reduce-motion checks in two screens, local logging, tray behavior, no allBackup.

Unresearched or unverified (no source): ProgressStyle notifications, per-app language and themed icon APIs, Material 3 Expressive, predictive back for dialogs, QS tile API, Android 48dp/200% font/contrast figures, MSIX/winget/SmartScreen, firewall, toasts with actions, IExplorerCommand, Windows on ARM, crash reporting options, licence effects, SBOM tooling, LocalSend language count. Retrieval notes: web tool output was filtered through an indexing hook, so some pages returned only partial chunks.
