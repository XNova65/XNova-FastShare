# Redmi 9 Power (Android 12, MIUI) cannot join a Samsung M35 (Android 17) Wi-Fi Direct group: diagnosis and ranked fixes

Date of research: 2026-11-25. Builds on (does not repeat) `research_notes\WiFi Direct join failures fix\` (`findings_own_research.md`, `join_failure_causes.md`, `alternatives.md`, `WifiP2pServiceImpl.java`).

Evidence tags used below:
- [documented in source] = AOSP/hostap source read this session (URL given).
- [local evidence] = read-only `adb` dumps and logcat taken from the two phones on 2026-11-25 (no phone screens, no app restarts). Raw dumps were saved in the session scratchpad: `redmi_wifi.txt`, `redmi_p2p.txt`, `sam_wifi.txt`, `sam_p2p.txt`.
- [reported by users] = forum/mailing-list/commit text found by search.
- [inferred] = my reasoning from the above.

Important discrepancy to resolve first: the brief says "Samsung joining a Redmi-hosted group works (about 2 s)". The phones' own Wi-Fi Direct counters for 2026-11-25 say the opposite (details in section A). `findings_own_research.md` section 4 also recorded "Samsung join failed 4 of 4". Treat "Redmi hosting is the safe direction" as unproven until re-measured.

---

## A. Ranked root causes, with evidence and how to confirm each

### Takeaway
The most likely cause is not a channel/regulatory block. Both directions fail in the same way: the joining phone's Wi-Fi Direct supplicant does a very short "scan for the group, then join" (3 scans, about 1 s in total) and gives up, so the group is simply not found. On the Redmi the only other things that deterministically fail are (a) the invite flow, which needs a human tap on Android 12, and (b) joins started while a previous group or request is still alive. Wi-Fi Aware is not an escape route on the Redmi (its HAL reports no capabilities).

### Cited Findings

Device facts [local evidence]
- Redmi: `M2010J19SI`, Android 12, MIUI 14 (`V14.0.2.0.SJQINXM`), security patch 2023-04-01, `ro.board.platform=bengal` (Snapdragon 662 class), Wi-Fi driver module `qca_cld3_wlan.ko` (Qualcomm CLD3). Exact RF chip name was not readable from the shell.
- Samsung: `SM-M356B`, Android 17, `ro.board.platform=erd8835` / `s5e8835` (Exynos 1380 class). Wi-Fi chip vendor not readable.
- Both phones: STA+AP concurrency true, STA+STA concurrency false (`dumpsys wifi`). Country code `IN` on both (`mDriverCountryCode: IN` on the Redmi, `mSoftApCountryCode: IN` on the Samsung).
- Samsung soft-AP capability lists 5 GHz channels `36,40,44,48,149,153,157,161,165` (no DFS channels in that list).
- Redmi STA is currently associated on 5765 MHz (`Frequency: 5765MHz`), i.e. the Redmi radio is already operating on channel 153 with country IN. Samsung metrics: every Samsung-hosted group today is `freq=5765, sta freq=5765` (55 of 56 FAST owner events; 1 at 5745).
- Redmi vendor Wi-Fi config (`/vendor/etc/wifi/WCNSS_qcom_cfg.ini`): `gEnableMCCMode=1`, `gWlanMccToSccSwitchMode = 3`, `gEnableDFSMasterCap=1`, `gActiveMaxChannelTime=40`, `gEnableDFSChnlScan=1`. `/vendor/etc/wifi/p2p_supplicant_overlay.conf`: `p2p_no_group_iface=1`, `persistent_reconnect=1`, `disable_scan_offload=1`. `wpa_supplicant.conf`: `p2p_add_cli_chan=1`. Mode 3 is documented in that same file as "Force SCC if same band, without SAP restart by sending (E)CSA".
- Wi-Fi Aware: the Redmi lists the `wifi.aware` feature but `dumpsys wifiaware` shows `mCapabilities: [null]`, `mMaxNdiInApp:0`, `mMaxNdpInApp:0`. The Samsung shows real capabilities (`maxConcurrentAwareClusters=1, maxNdiInterfaces=1, maxNdpSessions=5`).
- Redmi Wi-Fi Direct counters (`WifiP2pMetrics`, 114 FAST connection events, this window): 81 finished OK, 33 ended CANCEL. Successful ones took 90-360 ms (two took about 1.2 s). Every CANCEL ran to 1.96-1.99 s (16 events), 2.68-2.70 s (16 events) or 5.1 s (1 event), i.e. the app's own timers. Nothing ever succeeded between 0.4 s and the app's cancel. The same three-event pattern repeats many times: CANCEL (about 2.7 s), CANCEL (about 2.0 s), then OK (about 0.15 s, which is the Redmi falling back to hosting).
- Redmi group sessions today: 55 sessions as owner with zero clients ever, 1 owner session with one client, 25 client sessions. Owner sessions end at about 9.2 s or about 30 s (the app's timeouts).
- Samsung Wi-Fi Direct counters, today: as owner, 85 sessions got at least one client and 39 got none (zero-client sessions last 0.4-22 s, with many at 5.8-7.8 s). As client (Samsung joining someone's group, FAST, PBC, 5765): 22 `GROUP_REMOVED`, 9 `CANCEL`, 1 OK. The `GROUP_REMOVED` ones last 0.88-1.00 s and are try 1 then try 2. Earlier days (11-9 to 11-14) show 4 of 4 OK but from a different uid (10254, not this app).
- The Samsung's saved config shows our app passes the frequency through as `groupOwnerBand: 5765`; `Group Owner Version: 0`, `pccModeConnectionType: 0` (legacy P2P, not Wi-Fi Direct R2).
- On the Redmi's plain Wi-Fi scan log the only `DIRECT-` entry seen is a neighbour's `DIRECT-P2P-...` on 5 GHz at -79 dBm; no `DIRECT-FS-` entry from the Samsung's group (that log only keeps filtered networks, so this is weak evidence).

Fast join, step by step [documented in source]
- Android's service sends `connect()` with network name, passphrase and a non-MAC-any address/frequency through `p2pGroupAdd(config, join=true)`; if the native call returns false it logs "Cannot join a group with config." and replies `CONNECT_FAILED` with arg1 0 (ERROR). On success it moves to GroupNegotiationState and replies success, so later failures arrive only as connection-changed broadcasts, not as callback errors. [WifiP2pServiceImpl.java L4285-4303, main](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/p2p/WifiP2pServiceImpl.java)
- The supplicant side (Android 12 release branch, HIDL 1.4) `P2pIface::addGroup_1_2Internal`, join branch: stop any P2P find; look the group up in the supplicant's BSS table by SSID (and by BSSID if a device address was given); if found, join at once with a temporary infrastructure network pinned to that BSSID. If not found it logs "No matched BSS exists, try to find it by scan" and starts a join scan. [hidl/1.4 p2p_iface.cpp, android12-release](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/android12-release/wpa_supplicant/hidl/1.4/p2p_iface.cpp)
- Join scan limits in that file: `P2P_MAX_JOIN_SCAN_ATTEMPTS 3`; interval 200 ms when a specific frequency in MHz is given, 1 s when the band is AUTO/2/5. After 3 scans without the SSID it logs "P2P: Failed to find the group with network name ..." and calls `notifyGroupJoinFailure`, which emits group-formation-failure and a group-removed event (reason "Failed to find the group."). (Upstream hostap's own constant is 10; the Android wrapper uses 3.) [same file; upstream value in the hostap tree seen via search](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/8cd6f4d5/wpa_supplicant/p2p_supplicant.c)
- Scan frequency list: a MHz value scans only that channel; a failure to build the list because the channel is disabled for a client ("P2P: freq %d is not supported for a client") returns -1. Band 5 scans non-DFS 5 GHz channels in the first two attempts, all 5 GHz channels in the third. AUTO (frequency 0) leaves the list empty, which means every channel. [same file]
- The scan is sent with `wpa_drv_scan` using `p2p_probe=1` and the P2P IE. `-EBUSY` is retried silently ("the scan might be occupied by WiFi"); any other non-zero driver return makes `joinScanReq` fail, `notifyGroupJoinFailure` fires, and the HAL answers `FAILURE_UNKNOWN "Failed to start scan."`, which becomes the instant `CONNECT_FAILED`, reason 0. A found BSS where `joinGroup` fails answers "Failed to join a group." [same file]
- Local-only note: the HAL source for Android 17 (AIDL) was not readable (path guess returned 404), so the above is the Android 12 code, which is the one the Redmi runs. The Samsung's Android 17 join logic should be assumed to be similar but is not verified.
- `WifiP2pConfig.Builder.setJoinExistingGroup()` is `@SystemApi` and hidden; apps cannot force the "join" decision, and the doc says it exists for devices whose GO capability bit is missing. [WifiP2pConfig.java, main](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/framework/java/android/net/wifi/p2p/WifiP2pConfig.java)
- Invite flow: an invitation received while the device is idle goes to `UserAuthorizingInviteRequestState`, whose `enterImpl` calls `notifyInvitationReceived`. It first looks for an external approver; if none is registered it shows a dialog (`showInvitationReceivedDialogPreT()` before Android 13, `showInvitationReceivedDialog()` on 13+) and waits for the user. `PEER_CONNECTION_USER_ACCEPT` is the only way forward. The external-approver registration exists only on newer Android (code path guarded by `SdkLevel.isAtLeastT()`), so the Redmi (Android 12) can only be asked via a visible dialog. [WifiP2pServiceImpl.java L4368-4415, L5049-5075, L7295-7325, main](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/p2p/WifiP2pServiceImpl.java)
- Frequency forced on a group owner that the chip cannot run alongside the STA gives instant `createGroup` ERROR ("Cannot force GO on freq ... all the channels are in use"), documented in `join_failure_causes.md` section 1; it does not apply here because the Redmi STA and the Samsung GO are both on 5765.

Regulatory / DFS [reported + documented]
- India delicensed 5725-5875 MHz (covering channels 149-165) in the 2018 notification; the DFS obligations discussed in the sources apply to 5250-5350 and 5470-5725 MHz, not to 149-165. [Business Standard via PressReader](https://www.pressreader.com/india/business-standard/20181023/281797104976658); [OpenWrt forum thread on India DFS](https://forum.openwrt.org/t/are-the-dfs-regulations-for-india-up-to-date/148827). No authoritative gazette text was retrieved, so exact power/indoor limits are unverified.
- Client versus owner band semantics: with AUTO a client scans all supported frequencies; with a frequency "only allows the system to pick the specified frequency". [paraphrase of AOSP javadoc seen through search](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig)

Vendor behaviour [reported + documented]
- Qualcomm drivers expose `gWlanMccToSccSwitchMode` (0 disable, 1 strict, 2 liberal in newer qcacld; this Redmi file lists 0-4 with 3 = force SCC without SAP restart via CSA); qcacld commits describe the switch moving a GO, and say a group client in strict mode "has to do a full scan". Mode 4 plus a mandatory SAP channel list was reported to make SAP form MCC instead of SCC. [Fairphone kernel commit](https://gitlab.e.foundation/e/devices/android_kernel_fairphone_fp5/-/commit/f4a551d16f4ea35f59dbb58fa2ccf37022afe6bc); [commit bd1641c](https://gitlab.e.foundation/e/devices/android_kernel_fairphone_fp5/-/commit/bd1641c16f4ea35f59dbb58fa2ccf37022afe6bc)
- `p2p_no_group_iface=1` tells wpa_supplicant not to create a separate interface for the group (it is ignored if the driver advertises a dedicated P2P_DEVICE interface). [hostap list](https://lists.infradead.org/pipermail/hostap/2013-May/027970.html); a Qualcomm Pronto device once failed with "Failed to create interface p2p-wlan0-0: -34" in that area. [hostap list 2015](https://lists.infradead.org/pipermail/hostap/2015-September/033672.html)
- Public sources for Samsung LSI Wi-Fi Direct behaviour: only generic Samsung developer/community threads ("Samsung Android 10 P2P always error", cross-brand sharing complaints). None describes this symptom. [Samsung developer forum](https://forum.developer.samsung.com/t/samsung-android-10-p2p-wifi-direct-always-error/1169)

MIUI [reported]
- No MIUI-specific Wi-Fi Direct bug, no "Mi Share blocks third-party P2P" report, and no MIUI override of the location app-op for P2P was found (searches of Xiaomi/GitHub/Stack Overflow). Xiaomi's own offline-communication FAQ has nothing about this. [mi.com FAQ KA-632996](https://www.mi.com/uk/support/faq/details/KA-632996/)
- Local evidence argues against a MIUI/permission block when the app is on screen: the Redmi's service accepted our `CREATE_GROUP`/FAST requests in 120-350 ms repeatedly.

### Inferences
Ranked most to least likely (confidence is mine):

1. **Join-by-scan finds nothing within about 1 s (high confidence that this is the mechanism, medium on why).**
   - Fit with data: Samsung-as-client `GROUP_REMOVED` at 0.88-1.00 s equals three single-channel scans (0 ms, +200 ms, +200 ms plus scan time) followed by `notifyGroupJoinFailure`. Redmi successes are all under about 0.4 s (supplicant already had the BSS, or the first scan hit), and nothing recovers later: the supplicant never retries beyond 3 scans.
   - The Redmi also cannot see the group in a normal STA scan (`WifiNetworkSpecifier` "No devices found"). Two independent scanners failing points to the Redmi not receiving (or not accepting) the Samsung GO's frames on 5765, not to the app.
   - Sub-causes to test, in this order: (a) the GO's SSID is hidden or it does not answer directed probes from a P2P-IE scan; (b) the Redmi's driver does not dwell on 5765 during a scan taken while associated (active dwell is 40 ms; with MCC enabled the chip also time-slices); (c) beacon is heard but BSS is dropped (width/HE element or Samsung vendor IE that the old driver rejects); (d) low RSSI at the test distance.
   - Same mechanism explains the reverse direction (Samsung joining Redmi's group fails at about 1 s), so "always let the Redmi host" is not supported by the counters.
2. **Invite flow cannot work on the Redmi without a human tap (high confidence, documented).** The log lines `invite answered = false` and `couldn't join the invited link in ~9 s` match a pending Android 12 invitation dialog that nobody accepted, or that MIUI did not show to a backgrounded app. The "5 of 5 worked when invited" row in `findings_own_research.md` needs an explanation (was the dialog tapped? was the Redmi app in front?) before the invite path is kept.
3. **Stale state or overlapping requests on either phone (medium).** Redmi owner sessions of 9.2 s and 30 s with zero clients, and the Samsung `GROUP_REMOVED`/`CANCEL` rows at 0.9-1.0 s, show groups torn down by our own timers while the other side was still starting. `join_failure_causes.md` already covers BUSY/120 s GroupCreating; the new number is that no join ever succeeded after 0.4 s.
4. **Concurrency and channel mismatch (low while both STAs sit on 5765).** Same channel means single-channel concurrency; the Redmi STA is on 5765 right now and the Samsung GO is on 5765. It becomes likely only on days when the Samsung STA is on 2452 MHz (Samsung metrics show `sta freq=2452` on 11-12 and 11-16) or the router moves, because then a forced 5765 GO and a 1x1 chip meet MCC.
5. **Regulatory/DFS (low).** Channel 153 is non-DFS in India, both radios list it, and the Redmi is associated on it.
6. **MIUI/Mi Share interference (low, unproven).** No evidence either way beyond the section above.
7. **Wi-Fi Direct R2/new-Android GO behaviour (low).** Default `PCC_MODE_CONNECTION_TYPE_LEGACY_ONLY` and the Samsung dump shows `pccModeConnectionType: 0`.

### Gaps
- No device logcat of the failing join was available (the rolling log on the Redmi no longer contained P2P lines). The exact failing branch (instant scan reject versus not-found) is therefore not yet proven; the commands below capture it.
- Which of the sub-causes (a)-(d) holds needs a third receiver (PC) and a fresh capture.
- Samsung/Exynos Wi-Fi Direct source is not public; Android 17 AIDL join code not read.
- Redmi exact Wi-Fi chip model not read.

### Commands to confirm (all read-only unless stated)
Run with both phones attached; do not touch the screens. Replace serials as needed (current ones: Redmi `adb-6e3f91e50721-1J8hT8._adb-tls-connect._tcp`, Samsung `adb-RZCY604G70W-hShkOH._adb-tls-connect._tcp`).

1. Capture the failing join on the Redmi (start before the attempt):
   `adb -s <redmi> logcat -c`
   `adb -s <redmi> logcat -v threadtime WifiP2pService:V WifiP2pNative:V SupplicantP2pIfaceHal:V wpa_supplicant:V P2pIface:V *:S`
   Lines to look for, with meaning:
   - `Cannot join a group with config.` = synchronous reason 0 (native call false). Next, in `wpa_supplicant`: `Failed to set frequency in p2p scan params` or `P2P: freq 5765 is not supported for a client` = channel/disabled-for-client branch; `Failed to start scan` = driver rejected the scan; nothing = look at the next line.
   - `No matched BSS exists, try to find it by scan` then `P2P: Join scan count 1/2/3`, then `Failed to find the group with network name DIRECT-...` = the not-found branch (cause 1).
   - `P2P: Join group with Group Owner <mac>` followed by authentication/handshake lines = found, so the problem is after discovery.
   - `P2P-GROUP-FORMATION-FAILURE`, `P2P-GROUP-REMOVED ... reason=FORMATION_FAILED` = the failure event is emitted.
   Note: MSG_DEBUG supplicant lines need verbose logging (`adb shell cmd wifi set-verbose-logging enabled`, or the "Enable Wi-Fi Verbose Logging" developer option); the MSG_ERROR/INFO lines above show regardless. Verify the `cmd wifi` sub-command exists on MIUI 14 before relying on it.
2. State machine history (what the service did and when):
   `adb -s <phone> shell dumpsys wifip2p` (records list: `CONNECT`, `CREATE_GROUP`, `P2P_GROUP_STARTED_EVENT`, `P2P_GROUP_REMOVED_EVENT`, `REMOVE_GROUP`, `CANCEL_CONNECT`, `INVITATION_RECEIVED`, `UserAuthorizing*`).
3. Per-attempt outcome with duration and failure code:
   `adb -s <phone> shell dumpsys wifi | grep -E "^startTime=.*connectionType|^netId=.*channelFrequency"` (on the Samsung the same lines are in `dumpsys wifip2p`). `connectivityLevelFailureCode` values: `NONE`, `CANCEL`, `GROUP_REMOVED`, `TIMEOUT`, `FREQUENCY_CONFLICT`, `NO_COMMON_CHANNEL` etc.
4. Is the Samsung GO audible at all? With the Samsung group up (use the app), on the Redmi:
   `adb -s <redmi> shell cmd wifi start-scan` (brief background scan), wait 4 s, then `adb -s <redmi> shell cmd wifi list-scan-results | grep -i DIRECT`.
   From a PC (a third receiver) run `netsh wlan show networks mode=bssid` and look for the `DIRECT-FS-...` SSID: if the PC sees it on channel 153, the GO is transmitting normally and the Redmi radio is the weak link; if even the PC cannot see it, the GO hides its SSID or is time-sliced.
5. Redmi concurrency and channel table:
   `adb -s <redmi> shell dumpsys wifi | grep -iE "concurrency|country|SupportedChannel|DFS"`
   `adb -s <redmi> shell "grep -E 'MCC|DFS|SCC' /vendor/etc/wifi/WCNSS_qcom_cfg.ini"`
6. Wi-Fi Aware viability: `adb -s <phone> shell dumpsys wifiaware | grep -iE "mCapabilities|mMaxNd"` (the Redmi prints `[null]`/0).
7. Notification check for the invite dialog (is it shown, is it suppressed in the background?): while an invite is pending, `adb -s <redmi> shell dumpsys window | grep -i -E "mCurrentFocus|Invitation"` and `adb -s <redmi> shell dumpsys notification --noredact | grep -i -B2 -A4 "android.*wifi"`.

---

## B. Android 12 versus newer Android: what changed and what matters

### Takeaway
Nothing found in AOSP makes an Android 12 phone unable to join a legacy Wi-Fi Direct group from a newer Android. The differences that matter in practice are the permission model (location app-op on 12, `NEARBY_WIFI_DEVICES` on 13+), the external-approver API for invitations (newer only), and group-owner band choice defaults. Android 16/17 add Wi-Fi Direct R2 (6 GHz and WPA3 modes) but they are off by default.

### Cited Findings
- `WifiP2pConfig.Builder.setGroupOperatingBand()`/`setGroupOperatingFrequency()` need API 29; frequency and band cannot both be set (the builder throws); `GROUP_OWNER_BAND_6GHZ` and the PCC-mode constants (`PCC_MODE_CONNECTION_TYPE_LEGACY_ONLY` default, `LEGACY_OR_R2`, `R2_ONLY`) are flagged `FLAG_WIFI_DIRECT_R2`. [WifiP2pConfig.java, main](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/framework/java/android/net/wifi/p2p/WifiP2pConfig.java)
- `enablePersistentMode(false)` avoids persistent-group bookkeeping; credential fast-join uses `netId == NETWORK_ID_PERSISTENT` only to decide whether a persistent network is added (see `join_failure_causes.md` section 2). Persistent groups are not a way to skip the scan: the join branch above never looks at saved groups.
- Group-owner intent in the service is derived from the phone's own Wi-Fi band when the app leaves intent unset (7 for 2.4 GHz, 8 for 5 GHz, 11 for 6 GHz, with +1 for dual simultaneous), as already noted in `findings_own_research.md` section 3. It matters only for negotiation (`connect(deviceAddress)`), not for the credential fast join.
- The Samsung dump shows today's Android 17 groups are created with `connectionType=FAST, wpsMethod=PBC, groupRole=OWNER, band=5, freq=5765` in 120-250 ms, and the Samsung's `com.samsung.android.aware.service` queries device/network info as soon as a group appears. [local evidence] (Samsung's own service reacts to our group; no sign it interferes.)

### Inferences
- The permission model explains Redmi-only background failures (documented in `findings_own_research.md` section 2), not the foreground join failure studied here.
- No documented Android 14-17 change breaks legacy joins from older devices; the supplicant join path is the same family. This was not verified for the Android 17 HAL.

### Gaps
- Searches of the AOSP issue tracker for "Android 12 client cannot join Android 14+ group owner" returned nothing relevant (search tool returned only generic Stack Overflow/Google-group material). No AOSP commit was found that changes GO beacons in a way old clients reject.

---

## C. Do other apps hit this, and how do they avoid it?

### Takeaway
No public report of this exact Redmi-to-Samsung failure was found. The common pattern of apps that work across brands is to start on a path that needs no negotiation (shared LAN, hotspot, or BLE) and treat Wi-Fi Direct as an upgrade that may not happen.

### Cited Findings
- A Nearby Connections maintainer says upgrading to Wi-Fi Direct or hotspot "depends on which medium the library thinks will work best" and is best effort; apps cannot force Wi-Fi Direct only; the initiator chooses the medium and sends an availability frame over the existing channel (BLE/Bluetooth/LAN). [Stack Overflow thread via kiwix mirror](https://kiwix.lema.org/stackoverflow.com_en_all_2023-11/questions/48730753/how-can-i-force-google-nearby-to-use-wifi-direct); [DeepWiki BWU manager page (third-party summary of google/nearby)](https://deepwiki.com/kidfromjupiter/nearby/3.4-bandwidth-upgrade-(bwu)-manager)
- Nearby's source can try more than one upgrade medium at once when `support_multiple_bwu_mediums` is on (same DeepWiki page).
- Samsung forum users report Wi-Fi Direct sharing works between Samsung phones but not to other brands; and "Quick Share may default to the regular Wi-Fi network rather than Wi-Fi Direct". [Samsung community](https://r2.community.samsung.com/t5/Others/Wifi-Direct-unusable-with-other-brand-devices/m-p/514752/highlight/true); [Samsung community](https://r2.community.samsung.com/t5/Others/Make-QuickShare-use-Wifi-Direct-instead-of-Wifi-Network/td-p/17845669)
- Competitor facts already in `alternatives.md`: LocalSend, KDE Connect, rquickshare, NearDrop use same-LAN HTTP; Xiaomi Share and Samsung Quick Share use Wi-Fi Direct after a Bluetooth handshake.
- Briar's hotspot code treats `createGroup` BUSY as "group already running" and uses `requestGroupInfo` (in `join_failure_causes.md` section 2).

### Inferences
- A Samsung-hosted group that a non-Samsung Android 12 phone cannot find would show up in Quick Share as a fallback to Bluetooth/LAN; users rarely see why, which is consistent with the lack of reports.

### Gaps
- No LocalSend, Send Anywhere or Xender issue about Redmi/Samsung Wi-Fi Direct was found; Nearby's exact medium priority order and its GO role logic were not verified (the DeepWiki pages are secondary summaries, not source).

---

## D. Which side should host?

### Takeaway
Pick the host from capability data exchanged before connecting, not from a fixed "older phone hosts" rule. The data in section A says the Redmi-hosts rule currently fails (1 of 56 owner sessions got a client), while the Samsung-hosts direction works only when the Redmi finds the group quickly. Keep a per-pair record of what actually worked.

### Cited Findings
- Hosting is cheap and reliable on both phones (group up in 120-350 ms). [local evidence]
- Android 13+ phones can create and join groups from the background with `NEARBY_WIFI_DEVICES`; Android 12 needs a foreground location context (see `findings_own_research.md` section 2). Invitations to an Android 12 phone need a dialog tap (section A).
- Android's own GO choice in negotiation looks at power, UI and service capabilities, per Android's guide; credential fast-join ignores intent. [paraphrase of Android guidance via a Nearby thread](https://kiwix.lema.org/stackoverflow.com_en_all_2023-11/questions/48730753/how-can-i-force-google-nearby-to-use-wifi-direct)

### Inferences
- Proposed rule, in order: (1) the phone with Android 13+ hosts when the other is Android 12 or lower, because it is background-capable, needs no dialog, and has a modern supplicant; (2) if the last result for this exact pair and direction was a failure, flip the roles for the next attempt; (3) both phones report over BLE/LAN before connecting: SDK int, `STA+AP` support, current STA frequency, whether 5 GHz is supported, and a short join-test result; (4) a host that has a 5 GHz STA uses that exact MHz so no channel switch is needed.
- Persistent history makes the choice self-correcting for a model pair such as M2010J19SI x SM-M356B.

### Gaps
- No source states which side is more robust in general. The recommendation is mine and rests on this one pair.

---

## E. Ranked fixes (no user action) with time budgets

### Takeaway
Fastest win: stop treating one long join as the plan. Start the transfer on whatever link already exists (same router, otherwise Bluetooth/BLE handshake plus LAN) and race a Wi-Fi Direct upgrade for at most about 3.5 s; abandon each individual join attempt after about 1.5 s because nothing succeeded later than 0.4 s in the counters. Then try cheap parameter changes (band AUTO or 5 instead of a fixed MHz) before giving up on Wi-Fi Direct for this pair.

### Cited Findings (these are the facts the fixes rest on)
- AOSP stops the join after 3 scans (about 1 s with a MHz frequency, about 3 s with a band or AUTO because the interval is 1 s). [hidl 1.4 p2p_iface.cpp](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/refs/heads/android12-release/wpa_supplicant/hidl/1.4/p2p_iface.cpp)
- A frequency in MHz restricts the scan to that one channel; band 5 scans all non-DFS 5 GHz channels twice then all; AUTO scans everything. (same)
- Redmi join durations: success 90-360 ms, otherwise only the app's cancels at about 2.0 s and 2.7 s. [local evidence]
- The Samsung's `GROUP_REMOVED` failures arrive at 0.9-1.0 s. [local evidence]
- `setGroupOperatingFrequency` and `setGroupOperatingBand` need API 29; both together are rejected. [WifiP2pConfig.java](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/framework/java/android/net/wifi/p2p/WifiP2pConfig.java)
- Wi-Fi Aware is not usable on the Redmi (null capabilities). [local evidence]

### Inferences
Ranked fixes, best first. Each says where in our code it goes.

1. **Race, do not wait (architecture; `TransferController`, `P2pJoin.join`).** Begin sending over the existing link at t = 0 (router LAN if both are on the same network, which is the default today; otherwise the BLE/LAN rendezvous you already use). In parallel run the Wi-Fi Direct upgrade with this budget: attempt A (exact MHz of the host's group, as today) up to 1.5 s, then `cancelConnect` and wait for idle; attempt B (`setGroupOperatingBand(GROUP_OWNER_BAND_5GHZ)`, no frequency) up to 3.5 s (its scan lasts about 3 s); attempt C (`GROUP_OWNER_BAND_AUTO`) only if A and B failed and the pair has never worked. Stop everything at 5 s total from the first `connect()` and keep the existing link. Switch over only at a file boundary or via resume (`PartialFileStore` already exists). If the link is not good, the user never waited.
2. **Fix the invite path (code; the "group invite flow").** On an Android 12 receiver the invite always needs a dialog tap, so do not use it for the Redmi. Use credential join for the Redmi and invitations only when the receiver is Android 13+ (and register `WifiP2pManager.addExternalApprover` there so the app can accept itself; documented in `WifiP2pServiceImpl`'s approver map). Time budget for an invite: 2 s, then fall back.
3. **Try wider scans before changing roles (code; `P2pJoin`).** The current join always passes a fixed 5765. Use A, then B, then C as in item 1. This costs nothing and distinguishes "wrong channel/dwell" from "GO not audible". Keep `enablePersistentMode(false)`. Do not set the device address to the GO's device MAC: the supplicant matches the address against the group's BSSID, which on most stacks differs from the P2P device address. This corrects the earlier suggestion in `join_failure_causes.md` section 6 item 5 for the join path. [inferred from hidl 1.4 `findBssBySsid`, which compares the passed address with `bss->bssid`]
4. **Role flip learned per pair (code; `PhoneLinkHost`, a small `P2pHistory` store).** After a failed direction, try the other phone as host once within the same overall 5 s budget. Persist (hostModel, joinerModel, band, ok/fail, ms) locally; use it as the first guess next time. Do not assume the Redmi is the safe host; the counters say it is not today.
5. **Move the group off ch153 as a diagnostic (code, one-off experiment).** With the Samsung hosting, force 2.4 GHz (`GROUP_OWNER_BAND_2GHZ`) and then 5 GHz low (`setGroupOperatingFrequency(5180)` or 5200 if the radio allows) and see whether the Redmi joins. If it does, the issue is channel-specific reception (5 GHz upper band) or Samsung's GO configuration on that channel. Expect MCC on a 1x1 non-DBS chip when the STA stays on 5765: throughput drops, and the Redmi vendor file allows MCC (`gEnableMCCMode=1`). Do not ship this as the default; use it as a fallback tier before router.
6. **Router is the guaranteed fallback and should be explicit (UI and `TransferController`).** Show "Using Wi-Fi network" within 1 s of choosing the receiver when both phones are on the same network, with a one-line "Faster direct link not available on this pair" if the Wi-Fi Direct race fails. This matches the existing measurements (Redmi sender over router 3-10 MB/s, so the Redmi-to-Samsung direction is the one that benefits most from fixing Direct).
7. **LocalOnlyHotspot (architecture; only after the PC scan test in section A item 4).** Samsung hosts a LocalOnlyHotspot, credentials sent over the existing channel, the Redmi joins with `WifiNetworkSpecifier`. It avoids P2P negotiation but still needs the Redmi to hear the AP, which is exactly what failed ("No devices found"). Try it only if the PC can see the Samsung's group and the Redmi's scan of a plain AP on 5765 works; prompt text on MIUI is unverified. Time budget: 4 s.
8. **Nearby Connections as an opt-in provider (architecture).** Least code and it already implements the "start on a safe medium, upgrade if possible" behaviour; costs: closed Play Services library, no control over the medium, phone-to-phone only. Best used as a fallback toggle, not the default. No speed numbers for this pair exist. [see also `alternatives.md`]
9. **Wi-Fi Aware: reject for now.** The Redmi's `mCapabilities` is null and it reports no NDI/NDP slots, so Aware phone-to-phone cannot include it. [local evidence]
10. **Evidence to capture while changing code.** Log, per attempt: host/joiner model, SDK, band/MHz requested, STA MHz on both, `connect()` result and reason, time to `CONNECTION_CHANGED`, which fallback ran. This confirms or kills cause 1 with real numbers in a day of testing.

Time budget summary (all start at the first `connect()`/`createGroup()`):
- 0 ms: transfer already running on the existing link (router) if one exists.
- 1.5 s: abandon attempt A (exact MHz). Normal successes finish in 0.4 s; the supplicant's own limit is about 1 s.
- 3.5 s: abandon attempt B (band 5; a scan sweep takes about 3 s).
- 5 s: stop all Wi-Fi Direct work for this pair, keep the existing link, record failure in `P2pHistory`; wait 24 h or an app update before trying that pair again automatically.
- Invite flow: 2 s, then credential join or fall back.
- Unconditional: any join still pending at 9 s must be cancelled with `cancelConnect()` + `removeGroup()` and a wait for idle (as `join_failure_causes.md` says, otherwise the service can stay in GroupCreating for up to 120 s).

### Gaps
- All time budgets are derived from this pair's counters and the AOSP constants; they have not been tried on other Android 12 phones.
- The effect of band AUTO on the Redmi's Qualcomm scanner (scan duration with `gActiveMaxChannelTime=40` over about 25 channels) is estimated, not measured.
- Whether the Redmi can hear the Samsung GO at all with a normal scan is still open; the PC-scan test and the Redmi logcat capture in section A decide between fixes 3/5 and fix 7.
