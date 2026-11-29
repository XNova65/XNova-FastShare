# Wi-Fi Direct between phones: own research and measurements (2026-11-25)

Sources: Android's own Wi-Fi code, downloaded and read line by line, plus measurements on two real phones.
- `WifiP2pServiceImpl.java`: https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/p2p/WifiP2pServiceImpl.java (saved in this folder; line numbers below refer to that copy)
- `WifiPermissionsUtil.java`: https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/util/WifiPermissionsUtil.java (saved in this folder)
- Phones: Redmi 9 Power M2010J19SI (Android 12, MIUI, 1x1 Wi-Fi 5) and Samsung Galaxy M35 SM-M356B (Android 17).

## 1. What the failure numbers really mean [primary source]

| Where | What Android does | What the app sees |
|---|---|---|
| `IdleState` CONNECT, line 4285-4303 | A `connect()` whose config has a network name and passphrase is a "fast connection": it calls `p2pGroupAdd(config, join=true)` in the Wi-Fi vendor supplicant. If that native call fails: "Cannot join a group with config." | `CONNECT_FAILED`, reason 0 (ERROR), immediately. This comes from the phone maker's Wi-Fi driver/firmware, not from the app. |
| `IdleState` CONNECT, line 4264-4277 | Permission check fails. | `CONNECT_FAILED`, reason 0 (ERROR). |
| `IdleState` CREATE_GROUP, line 4449-4475 | Package unknown or permission check fails. | `CREATE_GROUP_FAILED`, reason 0 (ERROR). |
| `GroupCreatedState` CONNECT, line 6232-6283 | If this phone already owns a group, `connect()` means "invite a device into my group", not "join". If the app is not the owner of that group: BUSY. If there is no device address: invalid, ERROR. | A join sent while our own group still exists fails (BUSY or ERROR). |
| `DefaultState`, line 2239-2250 | While the state machine is in a transitional state (for example a group being removed), CONNECT and CREATE_GROUP get BUSY. | Reason 2 (BUSY) for a join sent right after our own group closed. |

Consequence: closing a group and joining another one a moment later fails. `removeGroup()` is asynchronous. Wait until Android reports no group, then settle (done in `P2pJoin.clearLeftovers`).

## 2. Why Wi-Fi Direct worked only with the app on screen [primary source]

On Android 12 and older, `connect()` and `createGroup()` call `checkCanAccessWifiDirect` (`WifiPermissionsUtil.java` line 684-712). It requires the app's location permission, checked through an app-op (`checkCallersLocationPermission`, line 405-445). Location granted "only while using the app" is valid while the app is on screen or while a foreground service of type `location` runs. Without either, the call is refused with reason 0.
Android 13 and newer use `NEARBY_WIFI_DEVICES` (no location needed), which is why the Samsung (Android 17) works in the background and the Redmi (Android 12) did not.
Fix applied: the app's foreground service now also declares the `location` type on Android 10-12 (it falls back without it if Android refuses it).

## 3. Bands (5 GHz and 6 GHz) [primary source]

- `WifiP2pServiceImpl.java` line 8660-8708: with the default group-owner intent, Android chooses the intent from the band of the phone's normal Wi-Fi: 2.4 GHz gives 7, 5 GHz gives 8 (9 if the chip can run 5 GHz and 6 GHz together), 6 GHz gives 11 (12 with dual-band simultaneous). Design goal: the direct group should use the same channel as the router connection (single-channel concurrency), so the radio does not hop.
- Group band selection in the service (line 1982-1986) knows only AUTO, 2 GHz and 5 GHz. A group on 6 GHz is only possible when the phone's own Wi-Fi is on 6 GHz and the vendor firmware allows it. It cannot be forced from an app. [not verified on a phone: neither of ours has 6 GHz]
- Both test phones: connected to the same router on 5 GHz, link 433 Mbps (one antenna stream, 80 MHz). That is about 54 MB/s on air and about 30 MB/s in real use. Measured direct-link speed 27-32 MB/s is at that hardware limit. More speed needs 2-stream chips (867 Mbps) or 160 MHz.
- STA+STA concurrency: false on the Redmi and the Samsung; STA+AP concurrency: true on both. So the direct link must sit on the router's channel (both phones are on 5 GHz, router channel 5765 MHz).

## 4. Measurements on the two phones (real app, both apps open)

| Direction | Link set-up | 400 MB | Note |
|---|---|---|---|
| Samsung sends, Redmi receives | 0.4-1.2 s | 13.6-15 s (27-29 MB/s) | Samsung hosts, Redmi joins when invited: worked 5 of 5 |
| Redmi sends, Samsung receives, Samsung hosts | 1.1-1.8 s when it works | 30-36 s (11-13 MB/s) | Redmi join works about 40 percent of the time (1.1-1.8 s) and otherwise stalls 5-8 s silently |
| Redmi sends, Redmi hosts, Samsung joins | group up in 0.3 s | n/a | Samsung join failed 4 of 4: BUSY (our own group was still closing) or slow |
| Router only | 0 s | 40-135 s (3-10 MB/s) | Redmi as sender over the router is the slowest case |

The Redmi sends at 11-13 MB/s even on a good link and receives at 27-32 MB/s. One antenna, plus its CPU doing encryption, are the likely limits. [measured; cause not yet isolated]

## 5. Other findings
- The PC app asks a paired phone to hold a Wi-Fi Direct link shortly after it appears. A phone has one group at a time, so this collides with a phone-to-phone link started at the same moment. The phone already refuses PC hold requests while a phone link is active. Keep the PC app closed while measuring phone-to-phone.
- A saved "this phone cannot join" note, written after one early failure, made a phone host forever. It now expires after 6 hours and joining is retried when hosting fails.
- Competitor facts found earlier (see `alternatives.md`): Nearby Connections upgrades to the fastest medium both devices share; Xiaomi Share uses Wi-Fi Direct at about 20 MB/s; one LocalSend report shows 6 MB/s with encryption versus 75 MB/s without on a phone sender.

## 6. Still to find out (needs your research or more tests)
1. Why the Redmi's join to the Samsung's group stalls about 60 percent of the time when it is the sender, but works when invited.
2. Whether TLS encryption cost limits the Redmi's sending speed (test: send with encryption off in a debug build, or try ChaCha20).
3. Which other brands behave like the Redmi on Android 12 or older (needs real phones).
4. Whether Wi-Fi Aware (both phones advertise it) can replace Wi-Fi Direct for phone-to-phone.
