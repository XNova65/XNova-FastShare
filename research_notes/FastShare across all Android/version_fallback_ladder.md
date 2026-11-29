# Router-free fast send on every Android from 8.0 (API 26) to 17 (API 37): version matrix, mixed pairs, offline rendezvous, fallback ladder, and FastShare's gaps (research run 2026-11-29)

Tags: [documented] = official docs or source code read (this run, or cited from an earlier note); [measured] = someone ran it (conditions given); [inferred] = my reasoning or design, not tested. No adb was run and no phone was touched. Repo line numbers refer to the working tree on branch `speed-choice-and-polish`, which has uncommitted changes.

Not repeated here (build on them): [best_link_for_any_android.md](../Android%205GHz%20send%20speed/best_link_for_any_android.md) (capability APIs, host and channel choice, join ladder for 29+ pairs, vendor quirks) and [warm_links_and_speeds.md](../Instant%20background%20transfer%20architecture/warm_links_and_speeds.md) (held group, Aware, LocalOnlyHotspot basics, speeds, Windows).

Short link names used below: AOSP = android.googlesource.com source files; repo paths are under `app/src/main/java/com/fastshare/android/` unless they start with `windows/` or `app/`.

## What can an ordinary app use on each API level (methods, permissions, prompts, screen-off and background limits)?

### Takeaway
The big break is API 29: from there an app can create and join a Wi-Fi Direct group with a chosen name, password and 5 GHz band. API 26-28 has no public band control, but (from AOSP source) those phones should still be able to join a known SSID silently with the old `addNetwork`, and they can host with the old `createGroup()`. LocalOnlyHotspot is 2.4 GHz by default on stock AOSP; 5 GHz is possible only through a maker overlay (seen in the 10-12 source) or a custom config on 36+ (not proven on real radios).

### Cited Findings

Method availability
- [documented] `createGroup(channel, listener)` is API 14. It "essentially creates an access point that can accept connections from legacy clients as well as other p2p devices", and the app reads details with `requestGroupInfo` — [WifiP2pManager](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pManager). In Android 9 source this path calls `p2pGroupAdd(false)` (or a persistent variant), passing no band or channel — [pie WifiP2pServiceImpl](https://android.googlesource.com/platform/frameworks/opt/net/wifi/+/refs/heads/pie-release/service/java/com/android/server/wifi/p2p/WifiP2pServiceImpl.java) (about lines 1577-1591)
- [documented, earlier note] Credential-based `createGroup(config)`/`connect(config)` with name, passphrase and band or frequency is API 29. `WifiP2pGroup.getFrequency()` is API 29. With no forced channel, upstream supplicant prefers a channel already in use, then best overall, best 2.4 GHz, best 5 GHz — [best_link_for_any_android.md](../Android%205GHz%20send%20speed/best_link_for_any_android.md)
- [documented] `addNetwork`/`enableNetwork`: deprecated in API 29; "For applications targeting Build.VERSION_CODES.Q or above, this API will always fail". Apps may not enable networks created by other apps. A network without internet may not carry traffic unless the app binds sockets to it (`Network.bindSocket`) — [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager). The reference does not say what happens when such an app runs on an older device.
- [documented] The targetSdk gate (`isTargetSdkLessThanQOrPrivileged`) is code in the Android 10, 11 and current Wi-Fi service — [android10 WifiServiceImpl](https://android.googlesource.com/platform/frameworks/opt/net/wifi/+/refs/heads/android10-release/service/java/com/android/server/wifi/WifiServiceImpl.java) (line 855 onward). A search of the [oreo](https://android.googlesource.com/platform/frameworks/opt/net/wifi/+/refs/heads/oreo-release/service/java/com/android/server/wifi/WifiServiceImpl.java) and [pie](https://android.googlesource.com/platform/frameworks/opt/net/wifi/+/refs/heads/pie-release/service/java/com/android/server/wifi/WifiServiceImpl.java) files found no such gate
- [documented] `startLocalOnlyHotspot` is API 26; the network has no internet; the app receives the SSID and credentials and must pass them to the peer itself; it can fail with `ERROR_NO_CHANNEL`, `ERROR_INCOMPATIBLE_MODE` (for example while tethering) or `ERROR_TETHERING_DISALLOWED` — [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager). Target 33+ needs `NEARBY_WIFI_DEVICES`, older targets need fine location — [LocalOnlyHotspot guide](https://developer.android.com/develop/connectivity/wifi/localonlyhotspot)
- [documented] LocalOnlyHotspot band and credentials in AOSP:
  - Android 9: comment "For local only hotspot we only use 2.4Ghz band"; random SSID suffix and random passphrase — [pie WifiApConfigStore](https://android.googlesource.com/platform/frameworks/opt/net/wifi/+/refs/heads/pie-release/service/java/com/android/server/wifi/WifiApConfigStore.java) (lines 269-281)
  - Android 8: random SSID and passphrase, band field not set — [oreo WifiApConfigStore](https://android.googlesource.com/platform/frameworks/opt/net/wifi/+/refs/heads/oreo-release/service/java/com/android/server/wifi/WifiApConfigStore.java) (lines 215-225)
  - Android 10, 11, 12: 5 GHz only if the maker sets `config_wifi_local_only_hotspot_5ghz` (and the band is supported) — [android10](https://android.googlesource.com/platform/frameworks/opt/net/wifi/+/refs/heads/android10-release/service/java/com/android/server/wifi/WifiServiceImpl.java), [android11](https://android.googlesource.com/platform/frameworks/opt/net/wifi/+/refs/heads/android11-release/service/java/com/android/server/wifi/WifiServiceImpl.java), [android12](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/android12-release/service/java/com/android/server/wifi/WifiServiceImpl.java)
  - Android 14 and main: with no custom config the band is `generateDefaultBand`, the first supported entry of `BAND_TYPES`; the 5/6 GHz override I saw sits inside the automotive-feature block. Passphrase is WPA3 transition or WPA2 — [android14 WifiApConfigStore](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/android14-release/service/java/com/android/server/wifi/WifiApConfigStore.java) (lines 441-503, 683-691)
- [documented, earlier note] API 36 adds `startLocalOnlyHotspotWithConfiguration` and a public `SoftApConfiguration.Builder` with `setChannels`. `WifiNetworkSpecifier` is API 29 and shows a dialog the first time; approval of a specific network is remembered — [best_link](../Android%205GHz%20send%20speed/best_link_for_any_android.md), [warm_links](../Instant%20background%20transfer%20architecture/warm_links_and_speeds.md)
- [documented] In the Android 14 and main source, a custom LOHS config keeps its requested bands; the swap to the default band happens only below Android 13 when a requested band is unsupported — [android14 WifiApConfigStore](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/android14-release/service/java/com/android/server/wifi/WifiApConfigStore.java) (lines 441-450), [main](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/WifiApConfigStore.java) (lines 491-500)
- [documented] `addNetworkSuggestions` (API 29) is the new API to add Wi-Fi networks "for consideration when auto-connecting to wifi" — [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager). The earlier note records that the docs intend suggestions for internet-providing networks — [warm_links section 4](../Instant%20background%20transfer%20architecture/warm_links_and_speeds.md)
- [documented] The Wi-Fi service accepts a `WifiNetworkSpecifier` request only from a foreground app or foreground service — [android10 WifiNetworkFactory](https://android.googlesource.com/platform/frameworks/opt/net/wifi/+/refs/heads/android10-release/service/java/com/android/server/wifi/WifiNetworkFactory.java) (lines 536, 983-986), still checked in [main](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/WifiNetworkFactory.java) (line 813)
- [documented] Wi-Fi Aware: hardware-gated (`FEATURE_WIFI_AWARE`) and can become unavailable at any time; socket setup in the current guide reads the peer IPv6 and port from `WifiAwareNetworkInfo` — [Aware guide](https://developer.android.com/develop/connectivity/wifi/wifi-aware). API 26-28 request data paths with `DiscoverySession.createNetworkSpecifierOpen/Passphrase`, deprecated in 29 — [DiscoverySession](https://developer.android.com/reference/android/net/wifi/aware/DiscoverySession). Aware is API 26 — [warm_links](../Instant%20background%20transfer%20architecture/warm_links_and_speeds.md)
- [documented] L2CAP connection-oriented channels over BLE (`listenUsingInsecureL2capChannel`, dynamic PSM the app must communicate itself) are API 29 — [BluetoothAdapter](https://developer.android.com/reference/android/bluetooth/BluetoothAdapter), [BluetoothDevice](https://developer.android.com/reference/android/bluetooth/BluetoothDevice). Insecure RFCOMM exists on all versions in scope; it is not authenticated — [BluetoothAdapter](https://developer.android.com/reference/android/bluetooth/BluetoothAdapter)
- [documented] A BLE advertisement carries up to 31 bytes — [BluetoothLeAdvertiser](https://developer.android.com/reference/android/bluetooth/le/BluetoothLeAdvertiser). `isMultipleAdvertisementSupported()` is a chipset property (API 21) — [BluetoothAdapter](https://developer.android.com/reference/android/bluetooth/BluetoothAdapter)

Permissions
- [documented] Android 8-9 BLE scan results need coarse OR fine location — [oreo Bluetooth Utils](https://android.googlesource.com/platform/packages/apps/Bluetooth/+/refs/heads/oreo-release/src/com/android/bluetooth/Utils.java), [pie Utils](https://android.googlesource.com/platform/packages/apps/Bluetooth/+/refs/heads/pie-release/src/com/android/bluetooth/Utils.java). On Android 9 the location master switch must also be on only if the build sets `strict_location_check` — [pie GattService](https://android.googlesource.com/platform/packages/apps/Bluetooth/+/refs/heads/pie-release/src/com/android/bluetooth/gatt/GattService.java) (lines 1090-1099)
- [documented] Target 10+ on Android 10+: fine location is required for Wi-Fi scan APIs, `WifiAwareManager`, `WifiP2pManager` and BLE `startScan` — [Android 10 privacy changes](https://developer.android.com/about/versions/10/privacy/changes). A successful Wi-Fi `startScan` on 10+ also needs location services on — [Wi-Fi scan guide](https://developer.android.com/develop/connectivity/wifi/wifi-scan)
- [documented] Target 11 or lower rules: `BLUETOOTH`, `BLUETOOTH_ADMIN`, fine location; a service on Android 10/11 also needs `ACCESS_BACKGROUND_LOCATION` to discover Bluetooth devices. Target 12+: runtime `BLUETOOTH_SCAN` (optionally `neverForLocation`, which filters out some beacons), `BLUETOOTH_ADVERTISE`, and `BLUETOOTH_CONNECT` to communicate with devices — [Bluetooth permissions](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions)
- [documented] On Android 12+, do not request `ACCESS_FINE_LOCATION` alone: "If you try to request only ACCESS_FINE_LOCATION, the system ignores the request on some releases of Android 12." Request it together with `ACCESS_COARSE_LOCATION` — [Location permissions](https://developer.android.com/develop/sensors-and-location/location/permissions/runtime)
- [documented] Target 13+: `NEARBY_WIFI_DEVICES` covers `startLocalOnlyHotspot`, Aware attach/publish/subscribe, P2P `connect`, `createGroup`, discovery, `requestDeviceInfo`, `requestGroupInfo`, `requestPeers`, and RTT — [Nearby Wi-Fi permissions](https://developer.android.com/develop/connectivity/wifi/wifi-permissions)
- [documented] Android 14: a `connectedDevice` foreground service needs its manifest permission plus a qualifying one such as `CHANGE_NETWORK_STATE` or `CHANGE_WIFI_STATE` — [FGS types](https://developer.android.com/about/versions/14/changes/fgs-types-required)
- [documented] Android 17, apps targeting 37+: new runtime `ACCESS_LOCAL_NETWORK` (Nearby devices group; no second prompt if that group is already granted). It covers outgoing and incoming TCP and all UDP including broadcast, enforced deep in the network stack. Apps targeting 36 or lower get it implicitly through `INTERNET`. System pickers (`NsdManager`) are an alternative — [Local network permission](https://developer.android.com/privacy-and-security/local-network-permission), [Android 17 changes](https://developer.android.com/about/versions/17/behavior-changes-17). "Local network" means broadcast-capable interfaces such as Wi-Fi or Ethernet, excluding cellular and VPN — [definition](https://developer.android.com/privacy-and-security/local-network-definition)
- [documented] Android 17 also changes RFCOMM: `InputStream.read()` returns -1 on close or drop — [Android 17 changes](https://developer.android.com/about/versions/17/behavior-changes-17)

Screen off and background
- [documented] Wi-Fi `startScan` throttling: 8.x background apps once per 30 min; 9+ foreground 4 per 2 min, all background apps together once per 30 min — [Wi-Fi scan guide](https://developer.android.com/develop/connectivity/wifi/wifi-scan)
- [documented] Unfiltered BLE scans stop when the screen turns off; the reference points to filtered scans to avoid this — [BluetoothLeScanner](https://developer.android.com/reference/android/bluetooth/le/BluetoothLeScanner). Scanning in the background has no extra limit while the process is alive; if it is not, use a `PendingIntent` scan or CompanionDeviceManager — [BLE in background](https://developer.android.com/develop/connectivity/bluetooth/ble/background)
- [documented] Doze suspends network access, ignores wake locks and does no Wi-Fi scans; App Standby does not apply to an app with a foreground service — [Doze](https://developer.android.com/training/monitoring-device-state/doze-standby)
- [documented] Android 12+ blocks background foreground-service starts except for listed exemptions, including: after `BOOT_COMPLETED`/`MY_PACKAGE_REPLACED`, high-priority FCM, CompanionDeviceManager permissions, battery optimisation turned off by the user, and `SYSTEM_ALERT_WINDOW` (target 15+ also needs a visible overlay). Location-type services have extra while-in-use limits — [FGS background start](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
- [documented] The six-hour foreground-service timeout applies to `dataSync` and `mediaProcessing`; the page does not apply it to `connectedDevice` — [FGS timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout)

### Inferences

#### Matrix (all cells assume the hardware has the feature; app targets 36)

| API / Android | Wi-Fi Direct host | Join a known SSID+password | LocalOnlyHotspot band (stock AOSP) | Aware | Bluetooth data | Runtime permissions the app must hold | User prompts for a link |
|---|---|---|---|---|---|---|---|
| 26-27 (8.x) | `createGroup()` only; system picks name, password, band | `addNetwork`+`enableNetwork` (silent, drops router Wi-Fi) [inferred] | 2.4 GHz [inferred from unset band] | yes (old specifier) | GATT, RFCOMM | location (coarse or fine) for BLE scan | permission grant once; none per link [inferred] |
| 28 (9) | same | same | 2.4 GHz | same | same | same; Wi-Fi scan limits tighten | same |
| 29 (10) | config: name, password, 5 GHz or frequency | P2P `connect(config)` (no dialog) or Specifier (dialog first time) | 2.4 unless maker overlay | yes | + L2CAP CoC | fine location; background location or location-type FGS for hidden work | Specifier dialog only |
| 30 (11) | same | same | same | same | same | same | same |
| 31-32 (12, 12L) | same | same | same | same | same | fine+coarse requested together; BT scan/advertise/connect | one "nearby devices" + one location |
| 33 (13) | same | same | not checked (see Gaps) | same + instant mode | same | `NEARBY_WIFI_DEVICES`, BT three, notifications; no location needed with `neverForLocation` | Nearby devices once |
| 34-35 (14-15) | same | same | first supported band, so 2.4 | same | same | as 33 plus FGS type rules | same |
| 36 (16) | + 6 GHz/R2 APIs | same | 2.4 by default; 5 GHz should be possible by custom config | same | same | as above | same |
| 37 (17) | same | same | same as 36 (assumed) | same | same | if target 37: add `ACCESS_LOCAL_NETWORK` | same group, usually no extra prompt |

- [inferred] `addNetwork` should work for a target-36 app on API 26-28 because the old platform contains no gate. This is the single most important unverified item for old phones. Test it on an API 26-28 device or emulator before building on it. Also remember to `removeNetwork` afterwards so the phone returns to its router.
- [inferred] `WifiNetworkSuggestion` is not a rung: the system decides if and when to connect, so it is not a deterministic peer join.
- [inferred] USB: phone-to-PC USB tethering needs a manual system toggle every time ([warm_links section 8](../Instant%20background%20transfer%20architecture/warm_links_and_speeds.md)), so it is an optional user-driven path, not an automatic rung. Phone-to-phone USB was not researched.
- [inferred] On a 36+ host, `startLocalOnlyHotspotWithConfiguration` with 5 GHz channels should give a 5 GHz LOHS, subject to the radio and regulatory rules. The earlier note dates `SoftApConfiguration.Builder.setPassphrase` to 36.1, so whether a 36.0 app can build a password-protected custom config is unverified.
- [inferred] With the default config, LocalOnlyHotspot is a connectivity fallback, not a speed rung: 2.4 GHz on stock AOSP up to 12 (barring a maker overlay) and by default on 14 for phones. This narrows the earlier note's "fallback for devices where P2P join fails": it may connect, but slowly.
- [documented] The Android 17 definition lists 192.168.0.0/16, the other private and link-local ranges, and "directly-connected routes" as local network — [definition](https://developer.android.com/privacy-and-security/local-network-definition). FastShare's PC link address is 192.168.137.1 (`turbo/BleLink.kt:27`), so IP-over-Wi-Fi direct links fall under it with target 37, although the page does not name Wi-Fi Direct, hotspot or Aware. [inferred] BLE transfers are not IP and should be unaffected. FastShare targets 36 today, so nothing breaks yet.
- [inferred] Background receive that works across versions: keep one `connectedDevice` foreground service with a filtered BLE scan; ask for the battery-optimisation exemption; use a `PendingIntent` BLE scan as the revive path. On 29-32 the Wi-Fi Direct and BLE location checks additionally need background location or a running location-type service.
- [inferred] Screen-off Wi-Fi throughput and link formation can differ from screen-on by vendor. Doze should not bite a phone that has just been woken by a user-driven send with a running foreground service, but this was not verified per OEM.

### Gaps
- Android 13 LocalOnlyHotspot source was not read. Per-OEM values of the 5 GHz LOHS overlay are unknown.
- The Android 15 list of foreground-service types blocked from `BOOT_COMPLETED` was not retrieved (only the section heading and the cross-reference). Check it for `connectedDevice` before relying on boot start.
- The API 26-28 band chosen by autonomous `createGroup()` on real vendor firmware is unknown. Hidden channel setters were not considered (non-SDK).
- Wi-Fi Aware data-path setup on API 26-28 (how to learn the peer's IPv6 address without `WifiAwareNetworkInfo`) was not researched. Aware's band on those versions is unknown.
- CompanionDeviceManager presence wake-up was not studied in detail.

## How do mixed pairs (old with new) behave?

### Takeaway
If either phone is 29+, a no-prompt 5 GHz link should be possible by letting the NEW phone host on 5 GHz and the old phone join it as an ordinary Wi-Fi client. Only old+old pairs lack any public way to force 5 GHz without a router or a user-set hotspot.

### Cited Findings
- [documented] A Wi-Fi Direct group accepts legacy (non-P2P) Wi-Fi clients — [WifiP2pManager](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pManager)
- [documented, earlier note] For a host, a requested band or frequency is mandatory (the group fails if it cannot be met); legacy clients need only the network name and passphrase — [best_link](../Android%205GHz%20send%20speed/best_link_for_any_android.md), [warm_links](../Instant%20background%20transfer%20architecture/warm_links_and_speeds.md)
- [documented] `is5GHzBandSupported()` is API 21, so even API 26 phones can report 5 GHz capability — [best_link](../Android%205GHz%20send%20speed/best_link_for_any_android.md)
- [documented] FastShare already derives a per-pair Wi-Fi Direct name and password from the pairing secret (`LinkKeys.ssid`/`passphrase`) — `turbo/BleLink.kt:36-40`; both phone and PC pairings store that secret — `network/Pairing.kt:61-62, 82-83`

### Inferences

| Pair | Best router-free plan | Band control | Prompt | Fallback inside the pair |
|---|---|---|---|---|
| 29+ with 29+ | P2P credential host + join (existing ladder) | full (host) | none | swap roles; then Specifier; LOHS; BLE |
| 29+ with 26-28 | NEW hosts with `createGroup(config)`, 5 GHz; OLD joins with `addNetwork` | full | none | OLD hosts with `createGroup()`; NEW joins with `connect(config)` or Specifier |
| 26-28 with 26-28 | one hosts `createGroup()`, other joins with `addNetwork` | none (system choice) | none | swap host; Aware if both have it; LOHS (2.4 GHz); user 5 GHz hotspot; BLE GATT |
| 26-28 phone with Windows | PC hosts (existing 5 GHz hotspot code); phone joins with `addNetwork` | PC | none | phone `createGroup()`, PC joins as client; BLE or QR to carry details |
| 29+ phone with Windows | existing paths (P2P to phone, or PC network + Specifier) | either side | PIN once or dialog first time | see warm_links |

- [inferred] A second 5 GHz option when the new phone is 36+ (about 26% of devices in the Google data) and its P2P group fails: it hosts a custom-config 5 GHz LocalOnlyHotspot and the old phone joins with `addNetwork`. Credentials may need the BLE data exchange; see the 36.0 passphrase caveat above.
- [inferred] Why the new phone hosts: it is the only side that can force 5 GHz, and its credentials can be the pair-derived values, so for paired devices the old phone needs only a "go" signal and a channel, not a credential transfer. The old phone must support 5 GHz and the channel (prefer non-DFS).
- [inferred] The older alternative "old hosts, new joins" avoids depending on `addNetwork`, but gives up band control (likely 2.4 GHz when the old phone is not on 5 GHz). Keep it as the second try. Below API 29 the host cannot read the group frequency through `WifiP2pGroup`; the joiner reads it from its own `WifiInfo.getFrequency()` after joining.
- [inferred] A legacy STA join replaces the old phone's router connection while the transfer runs. With no shared Wi-Fi this costs nothing for the transfer; the user may lose Wi-Fi internet for that time. Bind sockets to the joined `Network`.
- [inferred] Old+old with 5 GHz hardware and no router: no public API in 26-28 forces 5 GHz. Three ways might still give it: (a) the host is associated to any 5 GHz access point, so the supplicant reuses that channel; (b) autonomous `createGroup()` happens to choose 5 GHz; (c) the user turns on the system hotspot with 5 GHz selected, where the phone offers that setting. "Every 5 GHz pair gets 5 GHz" therefore cannot be promised for old+old without a user action. FastShare can promise to detect the band and offer (c).
- [inferred] Pre-29 peer-address `connect()` (discovery plus WPS push-button) is a further old+old option, but it shows an invitation dialog on the other phone and offers no band choice. I rank it below the credential routes.

### Gaps
- No source or measurement for a legacy (API 26-28) client joining an Android 10-17 5 GHz P2P group, including WPA3/R2 interactions on 16-17. Hosts should keep the legacy-compatible (WPA2) group type.
- No measured speed for any mixed or old+old pair. The project's two phones are not API 26-28.

## With no shared Wi-Fi, how do two phones find each other and exchange link details?

### Takeaway
Use BLE: a small filtered advertisement to wake and identify the paired peer, derived credentials when the host can set them, and a short encrypted BLE GATT (or L2CAP) exchange when the host cannot (old `createGroup()`, LocalOnlyHotspot). FastShare has the key material for this but wires it only phone-to-PC.

### Cited Findings
- [documented] google/nearby's cluster handler starts BLE advertising, Bluetooth classic advertising and discovery, and Wi-Fi LAN discovery as separate paths — [p2p_cluster_pcp_handler.cc](https://github.com/google/nearby/blob/main/connections/implementation/p2p_cluster_pcp_handler.cc); its BLE medium has L2CAP socket and GATT retrieval code — [ble.h](https://github.com/google/nearby/blob/main/connections/implementation/mediums/ble.h)
- [documented] google/nearby's hotspot upgrade sends SSID, password and frequency to the peer as upgrade-path info over the already-open channel — [wifi_hotspot_bwu_handler.cc](https://github.com/google/nearby/blob/main/connections/implementation/mediums/wifi_hotspot/wifi_hotspot_bwu_handler.cc) (lines 114-131, 189-237)
- [documented] Google describes Nearby Connections as fully offline, using Bluetooth, BLE and Wi-Fi — [overview](https://developers.google.com/nearby/connections/overview). The Android Play services implementation is closed — [best_link](../Android%205GHz%20send%20speed/best_link_for_any_android.md)
- [documented] AOSP BLE `SCAN_MODE_LOW_POWER` listens 512 ms every 5120 ms; `BALANCED` 1024 ms every 4096 ms — [pie ScanManager](https://android.googlesource.com/platform/packages/apps/Bluetooth/+/refs/heads/pie-release/src/com/android/bluetooth/gatt/ScanManager.java) (lines 493-496), same values in [android12](https://android.googlesource.com/platform/packages/apps/Bluetooth/+/refs/heads/android12-release/src/com/android/bluetooth/gatt/ScanManager.java)
- [documented] Since Android 6 an app reading its own Bluetooth address gets the constant `02:00:00:00:00:00` — [Android 6 changes](https://developer.android.com/about/versions/marshmallow/android-6.0-changes)
- [documented] BLE throughput calculations: a few hundred kbps with small packets, up to about 1.4 Mbps with data length extension and 2M PHY — [Memfault BLE primer](https://interrupt.memfault.com/blog/ble-throughput-primer) (read as a search summary; a calculation, not an Android measurement)
- [documented] FastShare's current advert is 12 bytes of manufacturer data: `FS`, version, type, 8-byte HMAC token rotating every 5 minutes; the matcher requires exactly 12 bytes; the link name and password never go over the air — `turbo/BleLink.kt:19-22, 42-59`

### Inferences
- [inferred] Rendezvous for paired devices:
  1. Sender advertises `REQUEST` (existing token scheme) for up to 60 s, and scans for the answer.
  2. Receiver, filtered-scanning in its foreground service, matches the token and advertises `ACK`.
  3. Add to both adverts, with a protocol version bump: 1 byte of capabilities (below 29 or not; P2P; 5 GHz; Aware; can advertise; on a 5 GHz router) and 2 bytes of current or group frequency. The manufacturer structure uses 16 of 31 bytes today, so this fits.
  4. Both sides run the same role function on both capability bytes, so no negotiation round trip is needed.
  5. If the host is 29+, both derive SSID and password from `linkSecret`. If the host's credentials are system-generated (old `createGroup()`, LOHS), send them over a GATT or L2CAP connection, encrypted and authenticated with a key derived from `linkSecret` (BLE link security alone should not be trusted).
- [inferred] A hidden-app receiver in LOW_POWER hears a continuous low-latency advert after at most about 4.6 s (the gap between windows), about 2 s on average, assuming vendor stacks follow AOSP and screen-off does not lengthen the cycle. Use BALANCED or LOW_LATENCY while the app is on screen.
- [inferred] Only one of the two phones has to be able to advertise, if the other can scan and then open a GATT connection back to it. Design the roles so a non-advertising phone is always the scanner/central. If neither can advertise, use a QR code (camera) carrying host, port, certificate fingerprint and link credentials, which also solves first-time pairing with no router.
- [inferred] Classic RFCOMM is a poor automatic rendezvous or floor: a peer cannot tell you its own Bluetooth address (see finding above), and a BLE scan result's address may be a random LE address. RFCOMM is practical only for devices already bonded in system settings, or after the receiver accepts a "make discoverable" prompt. So the automatic floor should be BLE (L2CAP CoC for 29+ pairs, GATT otherwise). Connecting to the device object returned by a BLE scan needs no prior address knowledge.
- [inferred] Unpaired devices need an authentication step (QR code, or compare a code shown on both screens) over the BLE channel, because today's pairing only runs over a LAN socket.

### Gaps
- No Android measurement comparing GATT, L2CAP CoC and RFCOMM throughput was found; no reliable RFCOMM figure at all.
- No data on how many shipping phones lack BLE advertising. Google Play services' actual offline discovery behaviour on Android 8-9 is not public.
- BLE scan duty cycles with the screen off, and in AOSP 13+, were not read.

## What concrete ordered fallback algorithm, with time budgets, should be used?

### Takeaway
Probe the LAN and start the BLE rendezvous together, send on the first working path, then climb: 5 GHz credential link, legacy join, other Wi-Fi options, user-assisted hotspot, and finally Bluetooth. The BLE floor is what keeps pairs from being stranded; every budget below is a design starting value.

### Cited Findings
- [measured, own] Android to Android direct link up in 2.4 s, 32 MB/s for 1 GB — quoted in [best_link](../Android%205GHz%20send%20speed/best_link_for_any_android.md)
- [measured, own, from code comment] A Redmi found the group about 4 s after asking, 1.2 s after a 3 s limit had given up; `cancelConnect()` was seen to fail, so a join given up on can complete later and break the fallback. The code uses 8 s (join) and 7 s (invited join) — `turbo/P2pJoin.kt:28-36`
- [measured, own] Forming a direct link while sending over the router dropped that send from about 20 to 2.4 MB/s — [warm_links](../Instant%20background%20transfer%20architecture/warm_links_and_speeds.md)
- [documented, earlier note] Tier A/B join ladder, break-even rule and per-pair memory for 29+ pairs — [best_link](../Android%205GHz%20send%20speed/best_link_for_any_android.md)

### Inferences
Everything in this section is [inferred] design.

Note on a conflict: the earlier ladder uses 1.5 s and 3.5 s join caps. The newer code comment above says not to shorten the wait because cancelling is unreliable. Treat the earlier caps as "start the next action" points only where the next action does not need the P2P stack (LAN, BLE). Before another P2P action on the same phone, wait for a failure event, confirmed cleanup, or the 8 s cap.

```
CAPS (each side): sdk, FEATURE_WIFI_DIRECT, is5GHzBandSupported, canAdvertiseBLE, aware,
                  staFrequency, bluetoothOn, permissionsUsableNow, history[pair]

R0  t=0, in parallel
    a) LAN: TCP connect to cached peer IP (cap 0.5 s) + UDP/mDNS query (cap 1.0 s)
    b) if no LAN answer at 0.5 s: BLE REQUEST (stays on 60 s)
R1  LAN socket handshake OK -> send now. Upgrade only if size/rLAN > tSetup + size/rDirect;
    on one radio pause rather than race. LAN fails mid-file -> R2 and resume by offset.
R2  BLE ACK with caps + frequency. Budget 6 s (hidden receiver), 2 s typical.
    No ACK in 6 s: keep advertising; show "open FastShare / turn on Bluetooth"; offer QR.
    Pick the plan from the two capability bytes; skip rungs either side cannot do.
R3  [both >=29, P2P both]  host 5 GHz credential group; join with exact frequency.
    Host choice and band ladder: as in best_link. Cap 8 s per attempt; one role swap.
    Rung budget 15 s wall clock.
R4  [one >=29, one <=28]   new hosts 5 GHz; old addNetwork + bindSocket. Cap 10 s.
    Fail, new phone is 36+: it hosts a custom-config 5 GHz LOHS; old joins with
    addNetwork. Cap 10 s.
    Fail: old createGroup() -> credentials over GATT -> new connect(config). Cap 8 s.
R5  [both <=28]            host = the one on a 5 GHz router, else history, else receiver.
    createGroup() -> GATT credentials -> addNetwork. Cap 12 s.
    Joiner reports frequency. If 2.4 GHz and both 5 GHz-capable and file is large:
    try swapped host once. Then Aware (both have it), cap 8 s.
R6  LocalOnlyHotspot host (any 26+, use a phone without working P2P as host if possible)
    + addNetwork (<=28) or Specifier (>=29, dialog, app/FGS foreground).
    Cap 10 s automatic, 30 s once a dialog is showing. 2.4 GHz by default; 5 GHz
    possible with a custom config on a 36+ host, or a maker overlay (seen in 10-12).
R7  User-assisted: "Turn on hotspot (choose 5 GHz)" on one phone, join on the other
    (QR or typed password). No timer. Only route that may force 5 GHz for old+old.
    Offer it early for files where BLE would take more than a few minutes.
R8  Floor, needs no Wi-Fi:
    a) both >=29: BLE L2CAP CoC
    b) otherwise: BLE GATT (one side able to advertise)
    c) neither can advertise: bonded or discoverable-prompt RFCOMM
    d) last: Android share sheet -> system Bluetooth
```

- Start R8 in parallel for small payloads (text, links, contacts, a few hundred KB): at roughly 50-150 KB/s they finish before a Wi-Fi link forms. For large files the floor guarantees completion, not speed: 100 MB at 100 KB/s is about 17 minutes. Show the estimate and offer R7.
- Worst case before the floor carries data: about 6 s rendezvous plus the pair's rungs (R3 about 15 s, R4 18 s or 28 s with a 36+ host, R5 20 s plus swap and Aware) plus R6 10 s. To avoid a long silent wait, open the BLE data channel right after R2 and start sending on it, then move the transfer (resumable) to Wi-Fi when a rung succeeds. On phones where Bluetooth traffic disturbs 2.4 GHz formation, pause the BLE stream during formation; this needs testing.
- Success means an authenticated app-level handshake over the link, not `onSuccess()`.
- Remember per pair, per direction and per role: rung, band, set-up time, MB/s. Start with the last winner. Expire failures (about 30 min), because radio state changes.
- Cleanup is part of every rung: remove groups the app made, `removeNetwork` on old phones, close LOHS reservations.
- Pre-checks that should become one visible fix-it card: Bluetooth off, Wi-Fi off, location permission or toggle missing (32 and lower), tethering active.
- "No pair left without a way to send" holds only if Bluetooth exists and can be switched on, or the user can use a hotspot, QR or cable. It is a design property, not a tested result. Managed or enterprise policy can block several rungs at once.
- Windows pairs use the same order: LAN; BLE rendezvous (already built); PC 5 GHz group or hotspot; phone-hosted group; LOHS; BLE data. Windows has no Aware path (see warm_links). `NetworkOperatorTetheringAccessPointConfiguration.Band` offers 5 GHz-only, with `IsBandSupported` from build 19041 — [Microsoft Learn](https://learn.microsoft.com/en-us/uwp/api/windows.networking.networkoperators.networkoperatortetheringaccesspointconfiguration.isbandsupported) (search summary)

### Gaps
- No measured set-up times for legacy join, LOHS, Aware, user hotspot or BLE data channels. All caps except the P2P ones are guesses to tune.
- BLE data channels between Windows and Android were not researched (only BLE advertising exists in the repo).
- USB (cable or accessory mode) as a no-radio rung was not researched beyond the earlier tethering notes.

## What share of active Android devices is on each version, and how many support 5 GHz?

### Takeaway
About 94% of active devices in Google's late-October 2026 data run API 29+, and about 5% run API 26-28. I found no reliable figure for the share of Android devices that support 5 GHz.

### Cited Findings
- [documented] Android Studio distribution data (file last modified 2026-10-29): API 26 0.5%, 27 1.5%, 28 3.1%, 29 5.7%, 30 10.5%, 31 9.6%, 33 11.8%, 34 15.3%, 35 14.7%, 36 25.4%, 37 0.9%; API 22-25 total 0.9%. No separate API 32 row — [distributions.json](https://dl.google.com/android/studio/metadata/distributions.json). The file states no sampling method or window
- [measured] Statcounter, worldwide mobile and tablet, October 2026 (web page-view sample): Android 17 3.98%, 16 37.62%, 15 16.33%, 14 11.45%, 13 10.9%, 12 7.11%, 11 6.08%, 10 3.12%, 9 1.58%, 8.1 0.83%, 8.0 0.23% (CSV export). The web table showed slightly different values for some rows (16: 37.71%), and a partial November row already differs a lot (17: 10.76%) — [Statcounter](https://gs.statcounter.com/android-version-market-share/mobile-tablet/worldwide/)
- [measured] Ookla Speedtest, Q1 2026, all users (not Android-only): 59.8% connected on 5 GHz and 38.5% on 2.4 GHz; 6 GHz was 1.7% of samples. This is band in use, not device capability — [Ookla Global State of Wi-Fi 2026](https://www.ookla.com/articles/global-state-of-wi-fi-2026)

### Inferences
- [inferred] Among API 26+ devices (99.0% of the Google data), 26-28 is 5.1/99.0, about 5.2%. With random pairing (an assumption), about 10% of pairs include at least one old phone and about 0.3% are old+old. With Statcounter (2.64% on 8-9) it is about 5% and 0.07%. So the old+old 5 GHz hole is real but tiny; the mixed-pair rung matters much more.
- [inferred] The two sources differ because they sample differently. Old and low-end markets may be higher than the world average.
- [inferred] API 31 (9.6%, possibly including 12L) is the group exposed to the fine-without-coarse request problem found in the repo, though only "some releases" ignore it.

### Gaps
- No reliable share of active Android devices with 5 GHz support in 2026 was found (one targeted search plus the Ookla report). Do not estimate one. FastShare could report `is5GHzBandSupported()` locally in its own diagnostics.
- No reliable shares for Wi-Fi Direct, Wi-Fi Aware or BLE peripheral support.

## What does FastShare do on each rung today, and where can it not send at all?

### Takeaway
FastShare has same-LAN on all versions, and direct links only on API 29+. Two phones with no usable shared Wi-Fi cannot send at all, and an API 26-28 phone has nothing but the LAN. There is no LocalOnlyHotspot, Aware, legacy join or Bluetooth data rung.

### Cited Findings
All paths under `app/src/main/java/com/fastshare/android/` unless stated. All [documented] from the code.

Basics
- `minSdk = 26`, `targetSdk = 36` (`compileSdk = 36`) — `app/build.gradle.kts:9, 13-14`
- A search of the app sources found no `startLocalOnlyHotspot`, `WifiAwareManager`, `WifiNetworkSuggestion`, `addNetwork`/`enableNetwork`, `BluetoothSocket`/RFCOMM/L2CAP, BLE GATT, NFC or USB code, and no `is5GHzBandSupported` or `isMultipleAdvertisementSupported` check
- `wifi/WifiP2pController.kt:117-128` contains a pre-29 peer-address `connect()` path, but no code outside the `wifi/` package references the class

Version checks
- `TurboLink.isSupported()` is `SDK_INT >= Q` — `turbo/TurboLink.kt:42`
- `P2pHost`, `P2pJoin`, `PhoneLinkHost` are `@RequiresApi(Q)` — `turbo/P2pHost.kt:24`, `turbo/P2pJoin.kt:26`, `turbo/PhoneLinkHost.kt:25`
- Below 29: QR Turbo shows "Turbo needs Android 10 or newer. Use the same Wi-Fi mode instead." (`TransferController.kt:145-147`); `runTurbo` returns (`:198`); held link off (`:244`); BLE send to PC off (`:537`); incoming BLE call ignored (`:523`); direct link skipped (`:1270`); a phone-link request is declined (`:1334`), an invite declined (`:1401`), phone-link send skipped (`:1483`)
- 29-32: the service adds the `location` foreground type if fine location is granted, and falls back without it if Android refuses — `TransferService.kt:57-74`
- Other `SDK_INT` branches in turbo/network code are cosmetic or API-shape (channel close 27+, discovery state 30+, DHCP server address 30+, scan SSID 33+, parallel receive 29+ at `network/LanTransferServer.kt:472`, MediaStore 29+ in `network/PartialFileStore.kt:59, 93`)

Discovery and rendezvous
- Discovery is UDP broadcast on the LAN — `network/LanDiscoveryService.kt:50-66, 190-193`
- BLE: the phone scans only for `OFFER_LINK` with `SCAN_MODE_LOW_POWER` — `turbo/BleLink.kt:112-115`; only the Windows app advertises it (`windows/FastShare.Windows/Networking/TurboCoordinator.cs:392`) and listens for the phone's request (`.../BleLink.cs:135`). The phone advertises a request only inside `sendOverBluetooth` (`TransferController.kt:533-567`)
- That Bluetooth route is skipped for phone receivers: `!receiver.isPhone` — `TransferController.kt:1256-1260`
- BLE listening requires the toggle, background mode or visible app, and a paired device with a secret — `TransferController.kt:512-516`
- The phone-link request and the invite are TLS sockets to `receiver.address`, i.e. they need an existing IP path — `turbo/TurboRequestClient.kt:18-19`, `turbo/PhoneInviteClient.kt:22-23`, used at `TransferController.kt:1529, 1597`
- Pairing also runs over a socket to the peer's address — `network/Pairing.kt:45-46`
- The main receiver binds to a Wi-Fi address and throws without one — `network/LanTransferServer.kt:160, 669-670`; the error shown is "Can't connect on this Wi-Fi..." (`TransferController.kt:443`). The address search accepts the active Wi-Fi network or an interface named `wlan*` (plus `eth0` on emulators) — `network/LanTransferServer.kt:693-718`
- Remembered peers stay listed with no Wi-Fi if they have a `linkSecret` and the app's Bluetooth setting is enabled (`useBluetooth`, not the adapter state), including phones — `TransferController.kt:1036-1042`. A listed phone then skips the Bluetooth route (`:1258`) and can only try the LAN request and `sendNow` (`:1301`); a failed start is reported through `friendlySendError` (`:1302-1303`)

Direct link (29+)
- Phone-to-phone: receiver hosts (router channel, then 5 GHz, then AUTO) — `turbo/PhoneLinkHost.kt:69-76`; sender joins, or hosts and invites — `TransferController.kt:1482-1618`
- It is attempted only for large sends: 250 MB in Auto, 64 MB in Fastest — `TransferController.kt:58, 60, 1264-1276`; both ways failing blocks that pair's link for 30 min (`:1590, 1602, 1640`)
- Strangers get a link only while the receiver is on screen — `TransferController.kt:1335, 1402`
- PC: the prompt-free P2P join to the PC's network is commented out, so QR/BLE joins use `WifiNetworkSpecifier` (system approval) — `turbo/TurboLink.kt:47-60`; separately a phone-visible P2P path exists (`turbo/P2pHost.kt`). Windows uses a legacy-mode Wi-Fi Direct publisher (`windows/FastShare.Windows/Networking/TurboHotspot.cs:45-51`) and asks for 5 GHz on its hotspot path if supported (`:129`)

Permissions
- Manifest declares BT scan (`neverForLocation`), BT advertise, legacy BT (max 30), `NEARBY_WIFI_DEVICES`, fine location (max 32) — `app/src/main/AndroidManifest.xml:22-36`. It declares no `ACCESS_COARSE_LOCATION`, `ACCESS_BACKGROUND_LOCATION` or `BLUETOOTH_CONNECT`; the debug merged manifest dated 2026-11-27 also lacks them
- Startup requests fine location without coarse on every version below 33 — `MainActivity.kt:280-293`

Rung status

| Rung | FastShare today |
|---|---|
| R0/R1 LAN | Yes, 26-37. Reachability probe 2 s (`TransferController.kt:569-571`), scan 2.5 s (`:1025`) |
| R2 BLE rendezvous | Phone-PC only, 29+, paired only |
| R3 29+ pair credential link | Yes, but only after a LAN request, and only for large files |
| R4 mixed pair | No |
| R5 old+old / Aware | No |
| R6 LOHS | No |
| R7 user hotspot | No guided flow (LAN may work over it, see below) |
| R8 Bluetooth data | No |
| PC link | 29+: P2P, QR, BLE. 26-28: none |

### Inferences
Cases where FastShare has no automatic way to send:
1. [inferred from the findings above] **Any two phones with no shared Wi-Fi, on every version.** No discovery (LAN broadcast only), no phone-to-phone BLE (`BleLink.kt:113`, `TransferController.kt:1258`), the link request and invite need the LAN, and the receiver will not start without Wi-Fi. The user can still see and tap a remembered phone in that state, and the send then dead-ends on the LAN. The Wi-Fi Direct code is an accelerator for two phones already on one LAN, not a router-free sender. Devices that were never paired also cannot pair.
2. [inferred] **Phones on the same Wi-Fi with client isolation** (guest or public networks): the phone-link request travels over the blocked path.
3. [inferred] **An API 26-28 phone without a working LAN path**, to either a phone or a PC.
4. [inferred] **Phone and PC with no LAN on 29+:** works through BLE (paired, Bluetooth on) or QR. It fails if unpaired and no QR can be used, or if the Wi-Fi join is refused.
5. [inferred] **Small files with no LAN** would still have no path even if rendezvous were added, because the phone link is size-gated. The size gate must apply only when a working fallback exists.

Likely defects or risks to verify on devices:
- [inferred] **Android 12:** requesting fine without coarse can be ignored on some releases, so the location prompt may never appear and Wi-Fi Direct would be denied. Add coarse to the manifest (with `maxSdkVersion="32"`) and request both. This project's Android 12 Redmi does link, so that phone either accepts the request or got the grant another way.
- [inferred] **Android 10-11 background BLE:** without `ACCESS_BACKGROUND_LOCATION`, hidden BLE results depend on the location-type service, which Android may refuse when started from the background or at boot. Test closed-app receive there.
- [inferred] **Manual phone hotspot:** the hotspot client should work as LAN. On the host, if the hotspot interface is named `ap0`, `swlan0` or `softap0` and there is no `wlan0` address, the receiver cannot start. If the host also has Wi-Fi on `wlan0`, it binds to that other address. Sending host-to-client may still work (discovery broadcasts on all interfaces); client-to-host may not. Untested, and it is the only workaround today for case 1.
- [inferred] **BLE data floor** will need `BLUETOOTH_CONNECT` (31+). **Target 37** will need `ACCESS_LOCAL_NETWORK` for the IP rungs.

Smallest changes in order of value [inferred]: (1) phone-to-phone BLE rendezvous that starts `PhoneLinkHost` without a LAN, reusing `linkSecret` credentials, with no size gate when there is no LAN; (2) the coarse-location fix; (3) a BLE data floor; (4) the API 26-28 legacy-join rung after proving `addNetwork` on an old device; (5) guided hotspot and QR fallback.

### Gaps
- Read by targeted search and section reads, not a full audit. The Windows app was only spot-checked.
- No runtime testing: every "cannot send" statement is from code paths, and the hotspot and Android 12 items need device or emulator confirmation.
