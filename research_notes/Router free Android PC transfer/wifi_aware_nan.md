# Wi-Fi Aware (NAN) as a router-free Android <-> Windows 11 data path (status as of Nov 2026)

Bottom line for the report writer: Android has a mature Wi-Fi Aware API (since Android 8.0, API 26). In none of the Microsoft primary sources checked did I find a public Wi-Fi Aware/NAN API for Windows 11 apps, or NAN support in the WiFiCx driver model. So NAN is **not a usable Android<->Windows transport today**. Wi-Fi Direct (or SoftAP/hotspot, or LAN) is still the practical router-free path to a Windows PC. NAN matters for Android<->Android and, in principle, Android<->iOS 26. Even there, cross-platform pairing (Wi-Fi Aware 4.0) is reported as not working on shipping Android hardware.

## 1. Android Wi-Fi Aware APIs: requirements, concurrency, prompts, Android 13-17 changes

### Takeaway
The Android API surface is complete: WifiAwareManager attach -> publish/subscribe -> WifiAwareNetworkSpecifier -> ConnectivityManager.requestNetwork gives an IPv6 link-local socket path. Since API 34 (Android 14) it also has Wi-Fi Aware 4.0 pairing (AwarePairingConfig). Hardware/firmware support varies by device, and so does support for pairing and instant mode. Apps must check at runtime. The NAN-specific runtime permission is NEARBY_WIFI_DEVICES (Android 13+). I found no per-connection system dialog.

### Cited Findings
**Core API and requirements**
- Wi-Fi Aware lets devices on Android 8.0 (API 26)+ "discover and connect directly to each other without any other type of connectivity between them". Devices can be publishers and subscribers at the same time. The doc says Aware connections give "higher throughput rates across longer distances than Bluetooth connections" but gives no Mbps figures. — [Android Developers: Wi-Fi Aware overview](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- Manifest permissions shown in the official guide: `NEARBY_WIFI_DEVICES` (with `usesPermissionFlags="neverForLocation"` if the app doesn't derive location) and `ACCESS_FINE_LOCATION` (with `maxSdkVersion` for pre-Android-13 devices), plus `ACCESS_WIFI_STATE` / `CHANGE_WIFI_STATE`. — [Android Developers: Wi-Fi Aware overview](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- Availability can change at runtime. Apps should register for `ACTION_WIFI_AWARE_STATE_CHANGED` and check `isAvailable()`. "Depending on their hardware and firmware capabilities, some devices may not support Wi-Fi Aware if Wi-Fi Direct, SoftAP, or tethering is in use." — [Android Developers: Wi-Fi Aware overview](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- OEMs must implement the Wi-Fi Vendor HAL NAN interface (AIDL from Android 14, HIDL for Android 13 and lower), set `WIFI_HIDL_FEATURE_AWARE := true`, and ship `android.hardware.wifi.aware.xml`. Feature support is therefore per-device (`PackageManager.FEATURE_WIFI_AWARE`). AOSP says the feature is built on WFA Wi-Fi Aware spec **versions 2.0, 3.0, 3.1 and 4.0**. — [AOSP: Wi-Fi Aware](https://source.android.com/docs/core/connect/wifi-aware)
- The MAC addresses of the NAN discovery (NMI) and data interfaces (NDI) must be randomized and never equal the factory MAC. The default re-randomization interval is 30 minutes and may be suspended while an NDP is up. — [AOSP: Wi-Fi Aware](https://source.android.com/docs/core/connect/wifi-aware)

**API names and the API level that added them** (from the "Added in API level" tags in the reference pages, fetched Nov 2026):
- `WifiAwareManager`: `attach` (26), `isAvailable` (26), `getCharacteristics` (26), `getAvailableAwareResources` (31), `isDeviceAttached` (31), `isInstantCommunicationModeEnabled` (31), `isSetChannelOnDataPathSupported` (33), `ACTION_WIFI_AWARE_RESOURCE_CHANGED` (33), `getPairedDevices` / `removePairedDevice` / `resetPairedDevices` (34), `setOpportunisticModeEnabled` / `isOpportunisticModeEnabled` (34), `createTxtRecordMap` / `createTxtRecordTlvBuffer` (**37**, i.e. Android 17). — [WifiAwareManager reference](https://developer.android.com/reference/android/net/wifi/aware/WifiAwareManager)
- `WifiAwareSession`: `publish`, `subscribe`, `createNetworkSpecifierOpen`, `createNetworkSpecifierPassphrase` (all 26). — [WifiAwareSession reference](https://developer.android.com/reference/android/net/wifi/aware/WifiAwareSession)
- `PublishConfig.Builder`: `setRangingEnabled` (28), `setInstantCommunicationModeEnabled` (33), `setDataPathSecurityConfig` (33), `setPairingConfig` (34). — [PublishConfig.Builder reference](https://developer.android.com/reference/android/net/wifi/aware/PublishConfig.Builder)
- `WifiAwareNetworkSpecifier.Builder` (29): `setPskPassphrase` (29), `setPort` / `setTransportProtocol` (29, used to pass the server port and protocol to the peer), `setPmk` (30), `setChannelFrequencyMhz` (33), `setDataPathSecurityConfig` (33). — [WifiAwareNetworkSpecifier.Builder reference](https://developer.android.com/reference/android/net/wifi/aware/WifiAwareNetworkSpecifier.Builder)
- `Characteristics`: `getSupportedCipherSuites` (30; NCS-SK-128/256), `isInstantCommunicationModeSupported` (31), `getNumberOfSupportedDataPaths` / `...DataInterfaces` / `...PublishSessions` / `...SubscribeSessions` (33), `isAwarePairingSupported` / `getSupportedPairingCipherSuites` / `isSuspensionSupported` (34). The cipher constants `NCS_PK_128/256` were added at 33 and `NCS_PK_PASN_128/256` at 34. — [Characteristics reference](https://developer.android.com/reference/android/net/wifi/aware/Characteristics)
- Pairing classes `AwarePairingConfig` (with bootstrapping methods such as `PAIRING_BOOTSTRAPPING_PIN_CODE_DISPLAY` / `_KEYPAD`) and `WifiAwareDataPathSecurityConfig` are in `android.net.wifi.aware`. — [android.net.wifi.aware package summary](https://developer.android.com/reference/android/net/wifi/aware/package-summary); usage example in [grjte, Cross-platform Wi-Fi Aware (HackMD)](https://hackmd.io/@grjte/cross-platform-wifi-aware)

**Version-specific changes**
- Android 12 (API 31): `onServiceLost()`, a responder that accepts any peer (no need to know the initiator MAC), and `getAvailableAwareResources()` for the number of data paths and sessions currently available. — [Android Developers: Wi-Fi Aware overview](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- Android 13 (API 33): **instant communication mode** via `PublishConfig/SubscribeConfig.Builder.setInstantCommunicationModeEnabled()`, checked with `isInstantCommunicationModeSupported()`. "Because instant communication mode uses additional power, this mode only remains enabled for **30 seconds** from the time a publisher or subscriber discovery session is started." — [Android Developers: Wi-Fi Aware overview](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- Android 14 (API 34): Wi-Fi Aware pairing APIs (above). Privileged apps can also suspend/resume discovery sessions and their NDPs, which needs HAL and firmware support. — [AOSP: Wi-Fi Aware](https://source.android.com/docs/core/connect/wifi-aware)
- Android 17: AOSP now has a separate "Wi-Fi Aware architecture" document for Android 17+. — [AOSP: Wi-Fi Aware](https://source.android.com/docs/core/connect/wifi-aware). A search summary of that PDF said Android 16 and lower are firmware-centric. It said Android 17 moves control functions (including pairing key handling) into wpa_supplicant and the framework. I could not fetch the PDF text to confirm. — [AOSP Wi-Fi Aware architecture PDF](https://source.android.com/static/docs/core/connect/wifi-aware-architecture.pdf)
- The Android 15, 16 and 17 "features" pages list no Wi-Fi Aware items (I grepped the pages for "Wi-Fi Aware"/"NAN" in Nov 2026). — [Android 16 features](https://developer.android.com/about/versions/16/features), [Android 17 features](https://developer.android.com/about/versions/17/features), [Android 15 features](https://developer.android.com/about/versions/15/features)

**Concurrency of data paths**
- Early Wi-Fi Aware devices (e.g. Pixel 4a) supported only 2 concurrent NDPs. Newer devices (Pixel 7+) support up to 8. This is a developer blog, not an official spec. — [grjte, Cross-platform Wi-Fi Aware (HackMD)](https://hackmd.io/@grjte/cross-platform-wifi-aware); [grjte, Bitchat Wi-Fi Aware (HackMD)](https://hackmd.io/@grjte/bitchat-wifi-aware)

### Inferences
- **User prompts:** All I found is the normal runtime-permission grant (`NEARBY_WIFI_DEVICES` on 13+, fine location on 8-12). None of the docs I fetched describe a system dialog for each discovery or each data path, which is an advantage over Wi-Fi Direct group invites. Apple-style pairing (PIN/QR bootstrapping) is optional on Android, and Android leaves pairing out by default.
- **STA concurrency:** The docs list Wi-Fi Direct/SoftAP/tethering as possible conflicts but not STA. This suggests NAN alongside an existing infrastructure connection is the normal case. The NDP may share or time-slice radio time with the STA channel.
- An Android->PC app could use `getCharacteristics()` and `getAvailableAwareResources()` to pick NAN when both peers are Android, and fall back to Wi-Fi Direct for Windows peers.

### Gaps
- I found no official Android doc on NAN+STA concurrency or on 160 MHz / 6 GHz NDP bandwidth for NAN. No API exposes NDP channel width other than `setChannelFrequencyMhz`.
- I could not confirm any Android 15/16-specific Wi-Fi Aware data-path performance changes. The release notes I checked list none.
- I could not read the Android 17 Wi-Fi Aware architecture PDF directly.

## 2. Does Windows 11 (24H2/25H2) expose Wi-Fi Aware/NAN?

### Takeaway
No public evidence that it does. The WiFiCx driver model defines only station, secondary station and Wi-Fi Direct role adapters. Searching Microsoft Learn for "Wi-Fi Aware", "Neighbor Awareness Networking" and "WiFiCx NAN" found nothing for Windows, only Xamarin/.NET bindings of the Android API. I found no Microsoft announcement. The only app-facing Windows P2P Wi-Fi API is still Wi-Fi Direct (`Windows.Devices.WiFiDirect`).

### Cited Findings
- `WIFI_ADAPTER_TYPE` in wificx.h has exactly three values: `WIFI_ADAPTER_EXTENSIBLE_STATION`, `WIFI_ADAPTER_WIFI_DIRECT_ROLE`, `WIFI_ADAPTER_SECONDARY_STATION`. The minimum client is Windows 11, and the page was last updated 2024-02-22. There is no NAN adapter type. — [Microsoft Learn: WIFI_ADAPTER_TYPE (wificx.h)](https://learn.microsoft.com/en-us/windows-hardware/drivers/ddi/wificx/ne-wificx-wifi_adapter_type)
- A Microsoft Learn search for "Wi-Fi Aware" (Nov 2026) returned only `Android.Net.Wifi.Aware` .NET-for-Android binding pages (e.g. WifiAwareManager Class) and no Windows API or driver pages. — [Microsoft Learn: Android.Net.Wifi.Aware namespace](https://learn.microsoft.com/en-us/dotnet/api/android.net.wifi.aware)
- WiFiCx is the Windows 11 Wi-Fi driver class extension, and its docs cover station and Wi-Fi Direct functions. — [Microsoft Learn: Introduction to WiFiCx](https://learn.microsoft.com/en-us/windows-hardware/drivers/netcx/wifi-wdf-class-extension-wificx)
- Recent Windows 11 24H2/25H2 Release Preview notes (builds 26100.9539/26200.9539; 26200.9807/26300.9807) and Beta build 26220.9343 contain no mention of Wi-Fi Aware/NAN. — [Release Preview 26100.9539](https://learn.microsoft.com/en-us/windows-insider/release-notes/release-preview-24h2-25h2/build-26100-9539-26200-9539), [Release Preview 26200.9807](https://learn.microsoft.com/en-us/windows-insider/release-notes/release-preview-24h2-25h2/build-26200-9807-26300-9807), [Beta 26220.9343](https://learn.microsoft.com/en-us/windows-insider/release-notes/beta/preview-build-26220-9343)
- Intel's BE200 product pages list Windows 11/10 and Linux support but make no NAN/Wi-Fi Aware claim. — [Intel Wi-Fi 7 BE200](https://www.intel.com/content/www/us/en/products/sku/230078/intel-wi-fi-7-be200.html)
- For comparison, Apple's Wi-Fi Aware framework is iOS/iPadOS 26 only. macOS 26 Tahoe lacks it, and Apple DTS suggested filing an enhancement request. — [Apple Developer Forums: macOS 26 lacks Wi-Fi Aware](https://developer.apple.com/forums/thread/787701); [Apple: Wi-Fi Aware docs](https://developer.apple.com/documentation/wifiaware)

### Inferences
- A Windows NAN path would need a new WiFiCx/WDI adapter role, IHV firmware, and a new WinRT/Win32 API. None of these are documented. An Android<->Windows app cannot use NAN in 2026 without custom kernel drivers, which isn't practical.
- Many PC Wi-Fi chips (Intel, Qualcomm, MediaTek) are the same silicon families that support NAN in phones or on Linux, so the blocker is probably OS/driver plumbing rather than radio capability. This is unverified.

### Gaps
- I found no statement from Microsoft or Intel confirming or ruling out future NAN support. There is no NAN item in Intel BE200 or Killer driver release notes (I didn't check every one). The "no" is based on absence from documentation.
- I didn't verify whether WDI (the legacy model) has any NAN TLVs. The search found none.

## 3. Real-world use and throughput (Quick Share / Nearby Connections / Apple iOS 26), NAN vs Wi-Fi Direct

### Takeaway
I found no rigorous side-by-side NAN-vs-Wi-Fi-Direct throughput measurement. The available numbers are vendor or anecdotal:
- about 100+ Mbps (Wi-Fi 5) and 250+ Mbps (Wi-Fi 6) for NAN on Android, according to a Ditto figure quoted in a blog
- about 20 MB/s (160 Mbps) clean and 8 MB/s under interference iPhone-to-iPhone, from a forum report

Google Nearby Connections lists Wi-Fi Aware as a bandwidth-upgrade medium. Apple's iOS 26 framework is the EU-mandated Wi-Fi Aware 4.0 implementation.

### Cited Findings
- Nearby Connections first connects over BT/BLE. The two devices then "share a list of all supported mediums and attempt to upgrade to the one with the highest bandwidth". Google's open-source nearby repo lists Wi-Fi Aware among its mediums along with Wi-Fi Direct, Wi-Fi Hotspot, Wi-Fi LAN and WebRTC. — [google/nearby connections README](https://github.com/google/nearby/blob/main/connections/README.md)
- The Google security blog on Quick Share <-> AirDrop (Nov 2025) says the connection "is direct and peer-to-peer" using AirDrop's "Everyone for 10 minutes" mode, but doesn't name the Wi-Fi transport. — [Google Security Blog, Nov 2025](https://security.googleblog.com/2025/11/android-quick-share-support-for-airdrop-security.html). Samsung added AirDrop interop via Quick Share on the Galaxy S26 (late March 2026), then S25/S24/Z Fold6-7/Z Flip6-7 on the One UI 8.5 beta. The press report says Google "reverse-engineered Apple's AirDrop protocol". — [Tech-ish, Apr 2026](https://tech-ish.com/2026/04/11/samsung-galaxy-airdrop-quick-share-phones)
- Apple Wi-Fi Aware framework: iOS/iPadOS 26.0+, iPhone 12 and later, plus listed iPads (iPad 10th gen+, Air 4th gen+, Pro 11" 3rd gen+, Pro 12.9" 5th gen+, mini 6th gen+). Pairing goes through AccessorySetupKit or DeviceDiscoveryUI. Performance is tuned with `WAPerformanceMode`, `WAPerformanceReport` and `WAPerformanceForecast`. Apple describes it as "secure, high-throughput, low-latency". — [Apple: Wi-Fi Aware](https://developer.apple.com/documentation/wifiaware)
- The EU's interoperability decision requires Apple to support Wi-Fi Aware 4.0 in iOS 26, and Wi-Fi Aware 5.0 no later than 9 months after that spec is adopted. — [heise, Jun 2025](https://heise.de/-10446649)
- **Cross-platform reality:** iOS supports only Wi-Fi Aware 4.0 and requires pairing before discovery. As of late 2025 the author "cannot find any Android phone that supports Wi-Fi Aware v4", and a Pixel 10 reported no pairing support (`isAwarePairingSupported()` false). — [grjte, Cross-platform Wi-Fi Aware (HackMD)](https://hackmd.io/@grjte/cross-platform-wifi-aware). Apple forum users report that iOS 26 <-> Galaxy S25 pairing doesn't work, and that the Android NDP request gets no reply from iOS. These are anecdotes. — [Apple Developer Forums thread 790195](https://developer.apple.com/forums/thread/790195?page=2)
- **Throughput numbers:**
  - NAN "on Wi-Fi 5 hardware ... 100+ Mbps, and on Wi-Fi 6 ... 250+ Mbps". This is a Ditto vendor figure quoted in a blog. — [grjte, Bitchat Wi-Fi Aware (HackMD)](https://hackmd.io/@grjte/bitchat-wifi-aware)
  - An iOS developer reports about 20 MB/s in a clean RF environment, about 8 MB/s under interference, and roughly double the throughput when the iPhone isn't associated to an infrastructure Wi-Fi network. This is a user report from a search snippet; I couldn't render the page. — [Apple Developer Forums thread 836279](https://developer.apple.com/forums/thread/836279)
  - A 2016 thesis said no formal Wi-Fi Direct smartphone throughput testing had been published as of its writing. — [Stellenbosch thesis](https://scholar.sun.ac.za/items/16b704e4-8ed3-4e87-a73b-7e37e45f6dad)

### Inferences
- NAN has no intrinsic PHY-rate advantage over Wi-Fi Direct. Both are 802.11 links on the same radio, so throughput depends mainly on channel, band and width, and on STA time-sharing. The forum report that throughput doubles when STA is off fits this. NAN's real advantages are low-power discovery, no Group Owner negotiation or invitation dialog, and multiple concurrent NDPs, not higher peak speed.
- For Android->Windows, Wi-Fi Direct (Windows.Devices.WiFiDirect / Android WifiP2pManager) or a phone hotspot is still the only OS-supported router-free path. NAN could be added as an Android<->Android fast path (and later iOS) using the Nearby-Connections-style "discover over BLE, upgrade to best medium" design.

### Gaps
- I found no academic, controlled iperf comparison of NAN NDP vs Wi-Fi Direct on the same Android hardware.
- I couldn't confirm whether Quick Share uses Wi-Fi Aware in practice on Pixel/Galaxy (medium-selection telemetry isn't public), or which transport the AirDrop interop uses.

## 4. Samsung Galaxy (e.g. Galaxy M35, One UI 7-8) Wi-Fi Aware support

### Takeaway
Samsung flagships have supported Wi-Fi Aware for years. I found no authoritative per-model list, and nothing specific to the Galaxy M35 (Exynos 1380). It has to be checked on the device.

### Cited Findings
- "Many Android phones do now support Wi-Fi Aware, including the Google Pixel line from Pixel 2 onwards and Samsung phones from the past several years." The same source says the Wi-Fi Alliance product finder lists only a subset of devices that support it. — [grjte, Cross-platform Wi-Fi Aware (HackMD)](https://hackmd.io/@grjte/cross-platform-wifi-aware)
- Ditto maintains a "Does my Android phone support Wi-Fi Aware?" guide that relies on the `FEATURE_WIFI_AWARE` system feature check. — [Ditto blog](https://www.ditto.com/blog/does-my-android-phone-support-wi-fi-aware)
- I found no Android phone, including Galaxy S25 and Pixel 10, confirmed to support Wi-Fi Aware 4.0 pairing as of late 2025. — [grjte, Cross-platform Wi-Fi Aware (HackMD)](https://hackmd.io/@grjte/cross-platform-wifi-aware); [Apple Developer Forums thread 790195](https://developer.apple.com/forums/thread/790195?page=2)

### Inferences
- On a Galaxy M35, run `adb shell pm list features | grep wifi.aware` (or `context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)`). Then log `WifiAwareManager.getCharacteristics()`: number of data paths, instant mode support, pairing support. The M35's lack of a Windows NAN peer makes this mostly moot for the PC use case.

### Gaps
- I found no confirmed Wi-Fi Aware support status for the Galaxy M35 or other A/M-series models, and no Samsung documentation on Wi-Fi Aware in One UI 7/8/8.5.
