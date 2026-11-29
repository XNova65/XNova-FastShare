# Android Wi-Fi Direct credential joins (createGroup(config) / connect(config)): failure and stall causes, proven fixes

Tags: [primary source] = AOSP/official docs read this session; [anecdotal] = forum/blog/patent/third-party; [inference] = my reasoning from cited facts. Line numbers = android.googlesource.com `refs/heads/main`, fetched 2026-11-25 (Android 12 code has InactiveState where main has IdleState; same logic).
Aliases (all URLs under https://android.googlesource.com/platform/):
- SI = packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/p2p/WifiP2pServiceImpl.java
- PU = packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/util/WifiPermissionsUtil.java
- CFG = packages/modules/Wifi/+/refs/heads/main/framework/java/android/net/wifi/p2p/WifiP2pConfig.java
- MGR = packages/modules/Wifi/+/refs/heads/main/framework/java/android/net/wifi/p2p/WifiP2pManager.java
- NAT = packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/p2p/WifiP2pNative.java
- SUP = external/wpa_supplicant_8/+/refs/heads/main/wpa_supplicant/p2p_supplicant.c

## 1. When does AOSP return ERROR(0) / BUSY(2) for connect() and createGroup()?

### Takeaway
ERROR(0) is returned instantly by the idle state (Inactive/Idle) when: package lookup fails, the permission/app-op gate fails, the config is rejected, or the supplicant `groupAdd` call fails (frequency/channel conflict is a prime cause). BUSY(2) is the DefaultState fallback for any non-idle state (negotiating, frequency-conflict dialog, group-creating up to 120 s, group removal) and, in GroupCreated, for a non-owner package. There is no explicit "foreground" check; the effective one is the FINE_LOCATION app-op on Android 10-12 (and for target SDK < 33).

### Cited Findings
- Idle/Inactive CONNECT: `getCallingPkgName()==null` -> CONNECT_FAILED; permission false -> CONNECT_FAILED; if `isConfigValidAsGroup` (non-empty deviceAddress + valid network name + non-empty passphrase) -> `p2pStopFind()` + `mWifiNative.p2pGroupAdd(config,true)`; false -> "Cannot join a group with config." + CONNECT_FAILED; else `isConfigInvalid` (null / empty deviceAddress / peer not in `mPeers`) -> "Dropping connect request" + CONNECT_FAILED. Success: CONNECT_SUCCEEDED -> GroupNegotiationState. [primary source] SI L3776-3855 (Inactive), L4253-4330 (Idle), L7356-7389.
- `replyToMessage(msg, what)` without arg1 yields arg1=0=ERROR; BUSY only where passed explicitly. [primary source] SI L8131-8171.
- DefaultState answers CONNECT/CANCEL_CONNECT/CREATE_GROUP/REMOVE_GROUP with `*_FAILED, BUSY`; GroupCreating, ProvisionDiscovery, GroupNegotiation, L3Connecting, FrequencyConflict, UserAuthorizing*, OngoingGroupRemoval have no CONNECT/CREATE_GROUP case (grep of the file) so they return BUSY. [primary source] SI L2239-2254.
- GroupCreatedState (a group exists): CONNECT is treated as an invite; a package that is not the group owner gets BUSY ("lack of ownership"); invalid config gives 0. [primary source] SI L6232-6287.
- `GROUP_CREATING_WAIT_TIME_MS = 120*1000` is armed on entering GroupCreatingState; only then does it fall back to Inactive/Idle. So a stalled first attempt keeps later calls at BUSY for up to 2 minutes unless the app calls cancelConnect/removeGroup. [primary source] SI L283, L4783-4815.
- createGroup(config) in Inactive/Idle: package null / permission false / config not valid-as-group / `p2pGroupAdd(config,false)` false -> `CREATE_GROUP_FAILED, ERROR`, all synchronous. [primary source] SI L3971-4056, L4449-4534.
- Permission gate: if platform < Android 13 OR app targetSdk < 33 -> `checkCanAccessWifiDirect`: ACCESS_FINE_LOCATION granted AND `noteOpNoThrow(OPSTR_FINE_LOCATION)==MODE_ALLOWED` (Location mode itself NOT required: `needLocationModeEnabled=false`). Else -> NEARBY_WIFI_DEVICES via `checkPermissionForDataDelivery`, plus location unless `neverForLocation`/renounced. [primary source] SI L6875-6913; PU L200-290, L405-433, L684-712, L755-759. Docs say the same: https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/framework/java/android/net/wifi/p2p/WifiP2pManager.java (connect/createGroup javadoc L2412-2432, L2517-2534).
- No foreground/importance check exists in WifiP2pServiceImpl (only broadcast FLAG_RECEIVER_FOREGROUND hits). A "While using the app" location grant makes `noteOp` non-ALLOWED when the app is in background. [primary source for code, inference for runtime effect] PU L755-759; https://developer.android.com/about/versions/11/privacy/foreground-services ("service cannot access location unless your app has background location access" when started from background).
- Supplicant join/create via config: `p2pGroupAdd` passes freq (2/5/6 = band, else MHz), peer MAC, `join` to HAL `addGroupWithConfig*`; HAL returns false on bad MAC/SSID or service-specific exception. `abortWifiRunningScanIfNeeded(join)` aborts STA scans on all client interfaces first. [primary source] NAT L727-812; https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/p2p/SupplicantP2pIfaceHalAidlImpl.java L1228-1297.
- wpa_supplicant `wpas_p2p_group_add`: with a forced freq, `wpas_p2p_init_go_params` fails (-> createGroup ERROR) if the freq is disallowed, not `p2p_supported_freq_go`, or "Cannot force GO on freq (%d MHz) as all the channels are in use" (i.e. STA occupies the only available channel and the forced freq differs). If the forced freq equals a freq already used (STA's), it succeeds ("forced freq is also shared"). `wpas_p2p_setup_freqs` likewise: "Cannot start P2P group on %u MHz as there are no available channels" when `num_unused<=0 && !freq_in_use`. [primary source] SUP L6740-6789, L5959-6000, L7095-7138.
- Frequency conflict UX: GO-negotiation/formation/invitation `NO_COMMON_CHANNEL` -> FrequencyConflictState -> system dialog "drop Wi-Fi?" (OK/Decline); calls return BUSY meanwhile; failures are "ignored since we retry"; Accept -> `sendDisconnectWifiRequest(true)` (STA disconnects) then `p2pReconnect()`; Decline -> failure USER_REJECTED. [primary source] SI L5420-5423, L5450-5453, L5714-5870.
- Builder facts: default deviceAddress `02:00:00:00:00:00`; "If not set, the device will try to find a peer whose SSID matches the network name"; network name must match `^DIRECT-[a-zA-Z0-9]{2}.*`; passphrase 8-63 ASCII; frequency>0 and band>0 together throw; with connect(), a specified frequency "only allows the system to scan the specified frequency", unsupported/invalid fails, AUTO scans all supported. [primary source] CFG L585-700, L750-822, L974-1003.
- Google's guide: `discoverPeers`, `discoverServices`, `requestPeers` need Location mode ON; connect/createGroup do not (consistent with `needLocationModeEnabled=false`). [primary source] https://developer.android.com/develop/connectivity/wifi/wifi-direct
- A user reports createGroup(config) returns reason 0 while createGroup(channel) works (MEIZU, config with setDeviceAddress + 5 GHz band + persistent); unanswered. [anecdotal] https://windows-hexerror.linestarve.com/q/so67101890-wifi-direct-creategroup-with-config-is-always-failure-error

### Inferences
- Redmi "createGroup(config) fails 0 instantly with no app on screen, OK with app on screen" matches the Android 12 FINE_LOCATION app-op path (granted "while in use" only). [inference]
- Instant reason-0 on connect()/createGroup with a forced 5765 MHz is also what AOSP/wpa_supplicant does when the STA is on a different channel and the chip is single-channel concurrent. [inference]
- Samsung "silent then BUSY after 8 s" is most plausibly a stuck negotiation/FrequencyConflict dialog state; the 8 s figure is not in AOSP. [inference]

### Gaps
- Samsung One UI and MIUI fork source not public; Android 17 (SM-M356B) behaviour not verifiable. wpa_supplicant AIDL join path (`addGroupWithConfig` with join) internals not read (guessed file path 404'd). Actual device logcat (`adb logcat -s WifiP2pService WifiP2pNative SupplicantP2pIfaceHal wpa_supplicant`) is the way to confirm which branch fires; not run.

## 2. Robust join sequence, Builder pitfalls, persistent groups

### Takeaway
No published authoritative timings exist. The state machine implies: never issue connect/createGroup unless the P2P state is idle; clean up with cancelConnect/removeGroup and WAIT for callbacks; stop discovery; pick the GO frequency to equal the STA's frequency; and run an app-side watchdog (do not wait 120 s). Third-party apps cannot delete persistent groups.

### Cited Findings
- Briar (hotspot via createGroup): "Call removeGroup() and wait for the async response before calling createGroup()" proposed for a platform bug where the hotspot fails after the app was killed. [anecdotal] https://code.briarproject.org/briar/briar/-/issues/2379
- Briar's hotspot code treats createGroup BUSY as "group already running" and calls `requestGroupInfo` instead of failing; holds a `WIFI_MODE_FULL_HIGH_PERF` WifiLock. [anecdotal] https://code.briarproject.org/briar/hotspot/-/commit/832b08c17a383c6cdd03f5b0d1dd56ca4b15b3f6
- `deletePersistentGroup` is `@hide @SystemApi`, requires NETWORK_SETTINGS/NETWORK_STACK/OVERRIDE_WIFI_CONFIG; the service replies `DELETE_PERSISTENT_GROUP_FAILED, ERROR` otherwise, so the commonly cited reflection hack fails on modern Android for normal apps. [primary source] MGR L3189-3200; SI L3553-3562. Reflection hack (pre-restriction era): [anecdotal] https://kiwix.lema.org/stackoverflow.com_en_all_2023-11/questions/28518446/how-to-create-a-non-persistent-wifi-direct-group-on-android (page text not retrievable; known only from search snippet).
- A discovery request "stays active until the device starts connecting to a peer, forms a p2p group or there is an explicit stopPeerDiscovery". [primary source] https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pManager
- Credential connect() calls `p2pStopFind()` itself and skips discovery/WPS (FAST_CONNECTION); the non-credential path needs the peer in `mPeers` (hence discoverPeers first). [primary source] SI L3808-3846.
- `removeGroup`/`cancelConnect` return "immediately after sending the request" (async); success is the ActionListener/broadcast. [primary source] MGR L2544-2557.
- Persistent groups matter only on the reinvoke path (`reinvokePersistentGroup`, netId lookup); the credential fast-connect path uses `p2pGroupAdd(config,...)` with `persistent = (config.netId == NETWORK_ID_PERSISTENT)`, so `enablePersistentMode(false)` avoids creating a new one. [primary source] SI L7581-7640; NAT L781-786. An already-ACTIVE group (even persistent-backed) puts the device in GroupCreatedState -> BUSY (see sec. 1).

### Inferences (proposed sequence; delays are my proposals, not sourced)
- Host: requestGroupInfo -> if a group with our SSID exists, reuse; any other group -> removeGroup (await callback AND `WIFI_P2P_CONNECTION_CHANGED` with no group, cap ~2 s) -> stopPeerDiscovery -> createGroup(config). BUSY: retry after 300/600/1200 ms (max 3); ERROR: do not spin - re-check foreground/permission, then retry once with band AUTO/frequency = current STA frequency.
- Client: cancelConnect (await) -> removeGroup if in a group (await) -> stopPeerDiscovery -> connect(config with deviceAddress = GO's `WifiP2pGroup.owner.deviceAddress` sent out-of-band, plus same frequency). Watchdog 8-10 s: on no `CONNECTION_CHANGED`/IP, cancelConnect + removeGroup, wait for idle, one retry.
- Choose frequency = `WifiManager.connectionInfo.frequency` of the STA when connected (SCC, no MCC), else 5 GHz band constant (not a fixed MHz). Fixed 5765 MHz is the pitfall that triggers "all channels in use".
- Give joiner the GO MAC rather than MAC_ANY to skip SSID-scan discovery (CFG doc says MAC_ANY means the framework searches for the SSID). [inference from CFG L615-628]

### Gaps
- No authoritative source for "typical real-app delays". No source read for Samsung needing discoverPeers before connect.

## 3. MIUI/Xiaomi gating, FGS types, NEARBY_WIFI_DEVICES

### Takeaway
No source found that MIUI blocks WifiP2pManager itself; what MIUI changes is background execution/permissions, which collide with the location app-op gate on Android 12. NEARBY_WIFI_DEVICES (+ neverForLocation) removes the location dependency only on Android 13+ with targetSdk >= 33.

### Cited Findings
- Android 11+: a foreground service started from the background cannot access location unless the app has background location; a `location`-type FGS cannot be created from background unless ACCESS_BACKGROUND_LOCATION; location type requires FINE/COARSE runtime grant and location services on. [primary source] https://developer.android.com/about/versions/11/privacy/foreground-services ; https://developer.android.com/develop/background-work/services/fgs/service-types
- `connectedDevice` FGS type requires at least one of CHANGE_NETWORK_STATE, CHANGE_WIFI_STATE, CHANGE_WIFI_MULTICAST_STATE, NFC, TRANSMIT_IR (or BT/UWB/USB grants); it does NOT confer location access. [primary source] https://developer.android.com/develop/background-work/services/fgs/service-types
- NEARBY_WIFI_DEVICES: targeting 33+, connect/createGroup need it; with `usesPermissionFlags="neverForLocation"` no location permission needed, else FINE_LOCATION also required. [primary source] MGR L2415-2424; https://developer.android.com/develop/connectivity/wifi/wifi-direct
- MIUI: per-app "Background autostart" (MIUI 14), App lock/pin, Battery saver "No restrictions", "MIUI optimizations" can break background work; Xiaomi rated 5/5 worst. [anecdotal] https://dontkillmyapp.com/xiaomi
- MIUI adds "Display pop-up window while in the background", denied by default; also "Show interface in background"; denying breaks normal behaviour. [anecdotal] https://sr.rikka.app/guide/compatibility/miui
- Frequency-conflict dialog is a system dialog (WifiDialogManager on T+, TYPE_SYSTEM_ALERT pre-T). [primary source] SI L5734-5789. A vendor popup/overlay policy hiding it is plausible but unverified. [inference]

### Inferences
- On the Redmi (Android 12) the app-op path is unavoidable (neverForLocation irrelevant pre-T). Keep a visible activity or a foreground service started while the app was visible and declared `connectedDevice|location` (needs FOREGROUND_SERVICE_LOCATION, Play justification) around create/connect, or request background location. [inference]
- Ask user (one-time guide) for Autostart, Battery "No restrictions", pop-up/background-interface permission on MIUI. [inference]

### Gaps
- No primary source on MIUI overriding the location app-op for Wi-Fi Direct; no Xiaomi-specific Wi-Fi Direct bug report found (searched GitHub/SO; only a Mi A1 discovery question, unanswered).

## 4. Why the router path slows after a failed P2P attempt

### Takeaway
Most likely combination: P2P group/negotiation on a different channel than the STA (multi-channel concurrency time-slicing), lingering discovery/listen or half-open GroupCreating state, STA scan aborts, and (if the frequency dialog is accepted) a deliberate STA disconnect that may reassociate worse. Avoid by matching channels, stopping discovery, and force-cleaning on failure.

### Cited Findings
- wpa_supplicant tracks `num_multichan_concurrent`; with >1 it will place GO on a free channel (MCC), with 1 it must share the STA channel. [primary source] SUP L5940-5995, L6778-6789.
- Joining aborts all running STA scans. [primary source] NAT L804-812.
- Samsung patent: when STA and P2P channels differ (MCC) time-division switching sharply degrades performance (one experiment ~20-30 Mbps); suggests choosing 5 GHz for P2P when MCC unavoidable. [anecdotal] https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/11223929
- Patents: discovery/listen on social channels 1/6/11 forces the STA off its channel; legacy throughput drops during discovery; find phases >=300 ms can lose AP packets. [anecdotal] https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/8929822 ; https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/9699715
- Accepting the frequency-conflict dialog disconnects Wi-Fi (`sendDisconnectWifiRequest(true)`). [primary source] SI L5832-5837.
- Android STA/STA concurrency doc recommends DBS chips to avoid time-slicing penalty (similar principle). [anecdotal for P2P; primary doc] https://source.android.com/docs/core/connect/wifi-sta-sta-concurrency

### Inferences
- The 1-2 MB/s drop after failures is consistent with MCC or leftover discovery; no measurement found. Verify with `adb shell dumpsys wifi | grep -i -E "freq|linkSpeed|rssi"` and `dumpsys wifip2p` right after a failure.
- Mitigation: stopPeerDiscovery, removeGroup, cancelConnect on every failure path; match GO freq to STA; avoid fixed freq; hold WifiLock only during transfer (Briar uses FULL_HIGH_PERF).

### Gaps
- No Android-specific benchmark of STA throughput after failed P2P; power-save behaviour after failure unsourced.

## 5. What other apps do instead of raw WifiP2pManager.connect

### Takeaway
Open-source competitors avoid Wi-Fi Direct credential joins: LocalSend, KDE Connect, rquickshare, NearDrop use same-LAN (mDNS/UDP multicast + HTTP/TCP). Google's own Nearby Connections negotiates a medium and upgrades bandwidth over an existing BLE/BT channel (Wi-Fi LAN, hotspot, Wi-Fi Direct among targets).

### Cited Findings
- LocalSend: UDP multicast 224.0.0.167:53317 discovery + HTTP(S) on 53317; no Wi-Fi Direct; fallback HTTP scan. [primary source] https://raw.githubusercontent.com/localsend/protocol/main/README.md
- rquickshare: "Wi-Fi LAN only"; uses BLE advert to make Android expose mDNS. [primary source] https://raw.githubusercontent.com/Martichou/rquickshare/master/README.md
- NearDrop: "Wi-Fi LAN only"; Google's implementation supports Wi-Fi Direct, hotspot, Bluetooth, WebRTC; Wi-Fi Direct unsupported on macOS. [primary source] https://raw.githubusercontent.com/grishka/NearDrop/master/README.md
- Nearby Connections: P2P_POINT_TO_POINT = "highest possible throughput", one connection; 2017 post: API upgrades bandwidth by switching radios under the hood. [primary source] https://developers.google.com/nearby/connections/strategies ; https://android-developers.googleblog.com/2017/07/announcing-nearby-connections-20-fully.html
- KDE Connect: LinkProviders discover devices "in the network" and establish links; Device abstracts the link. [primary source] https://raw.githubusercontent.com/KDE/kdeconnect-kde/master/README.md
- Briar's hotspot feature uses `createGroup` with config, falls back to group info on BUSY (see sec. 2).

### Inferences
- The robust pattern is: discover/handshake over BLE or LAN, then use P2P only as an optional fast path with an automatic fallback to LAN/hotspot, never as the sole path. [inference]

### Gaps
- Syncthing-Android and Send Anywhere P2P behaviour not researched (no source read). Nearby's exact medium priority order and Wi-Fi Direct GO/client role logic not verified (deepwiki pages JS-blocked; google/nearby source not read).

## 6. Ranked code changes (highest expected impact first)

### Takeaway
1. Fix the Redmi gate first: perform createGroup/connect only while an Activity is visible or a FGS started from a visible Activity (type `connectedDevice|location`, add FOREGROUND_SERVICE_LOCATION) is running; request "Allow all the time"/ACCESS_BACKGROUND_LOCATION only if necessary. Log `Settings`/AppOps `OPSTR_FINE_LOCATION` mode before each call. [sec 1, 3]
2. Stop hardcoding 5765 MHz. Use STA's current frequency when STA is connected (SCC); otherwise `setGroupOperatingBand(GROUP_OWNER_BAND_5GHZ)` or AUTO; retry once with AUTO on instant ERROR. Send chosen freq + GO MAC to the joiner. [sec 1, 2, 4]
3. Add a state-aware pre-flight and watchdog: before create/connect run cancelConnect -> removeGroup (await callbacks) -> stopPeerDiscovery -> verify no group (`requestGroupInfo` null / CONNECTION_CHANGED). On any failure or after 8-10 s run cancelConnect + removeGroup + stopPeerDiscovery and wait for idle (otherwise 120 s GroupCreating/BUSY). [sec 1, 2]
4. Treat BUSY and ERROR differently: BUSY -> short backoff retries (300/600/1200 ms) or reuse an existing group via requestGroupInfo; ERROR -> do not tight-loop (three instant ERRORs are the same deterministic gate/freq failure); change a parameter instead. [sec 1]
5. Joiner config: set `setDeviceAddress(GO owner MAC)` (send out-of-band) in addition to name/passphrase/frequency so the supplicant need not discover by SSID; keep `enablePersistentMode(false)`; keep DIRECT-xy name and 8-63 char passphrase. [sec 1, 2]
6. Do not rely on `deletePersistentGroup` (blocked for apps); instead ensure our own group is always removed on stop/crash and on app start (removeGroup on launch if our SSID is active). [sec 2]
7. Detect frequency-conflict stalls: if connect is silent > ~4 s, surface "allow Wi-Fi drop" guidance and fall back to LAN/hotspot transfer path automatically (build a same-router/ LAN path as primary, P2P as fast path). [sec 1, 4, 5]
8. After every failed attempt, verify STA health (`connectionInfo.frequency/linkSpeed`); hold a Wi-Fi lock (FULL_HIGH_PERF/LOW_LATENCY) only during transfers; never leave discovery running. [sec 4]
9. MIUI onboarding: one-time checklist for Autostart, battery "No restrictions", app lock, pop-up/background interface permission; Android 13+ declare NEARBY_WIFI_DEVICES with `neverForLocation` (only if app derives no location from Wi-Fi). [sec 3]
10. Capture evidence: ship a debug build that logs `adb logcat -s WifiP2pService WifiP2pNative SupplicantP2pIfaceHal wpa_supplicant` lines ("Cannot join a group with config", "Cannot force GO on freq", "Dropping connect request", "Notify frequency conflict") to confirm which branch each failure hits. [sec 1]
