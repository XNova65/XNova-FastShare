# Wi-Fi Direct (Wi-Fi P2P) between Windows 10/11 and Android: throughput, setup time, failure modes, mitigations

Research caveat: about 15 tool calls. Public, citable, independent numbers for Windows<->Android Wi-Fi Direct are scarce. Many questions end in Gaps. Nothing below is invented; items without a source are labelled Inferences.

## 1. Real-world throughput (5/2.4/6 GHz) and what limits it

### Takeaway
I found no independent, controlled MB/s measurement of Windows<->Android Wi-Fi Direct. Evidence is anecdotal: about 10 Mbit/s to 30-40 MB/s for Quick Share-style links, with large variance from drivers and setup. The documented limiting factor is radio concurrency: chips that time-share when STA and AP/P2P sit on different channels lose performance badly.

### Cited Findings
- Windows HCK expects an 802.11 device to sustain 50-65% of theoretical maximum TCP throughput. Its Wi-Fi Direct performance tests run NTttcp and report Mbps, so divide by 8 for MB/s. This is a certification target, not a field measurement. [MS HCK WiFi Direct Data Performance Tests](https://learn.microsoft.com/ja-jp/previous-versions/windows/hardware/hck/dn247504(v=vs.85)); the HCK test parameters include PhyType n/ac, ChannelWidth 20/40/80 and spatial streams (default 2) [NoAP SingleChannel test](https://learn.microsoft.com/en-us/previous-versions/windows/hardware/hck/dn247370(v=vs.85))
- The Wi-Fi Alliance says the Wi-Fi Direct spec supports both 2.4 GHz and 5 GHz. Simultaneous connection to a Wi-Fi Direct group and an infrastructure network is an optional feature, so it is device dependent. (The wi-fi.org "How fast is Wi-Fi Direct?" page returned 404 when fetched. Both statements come from search-result summaries only, so treat them as unverified.) [Wi-Fi Alliance](https://www.wi-fi.org/node/6480)
- Android Authority (Oct 2024), Quick Share for Windows: about 30-40 MB/s once the phones created a hotspot, versus 60-80 KB/s at first. The author could not tell whether Wi-Fi Direct was used and noted that the Nearby library did not support Wi-Fi Direct on Windows. This is an independent single-reviewer anecdote, not a controlled test. (Page returned 403 on direct fetch; figures come from search summary.) [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451)
- Samsung community, S23 Ultra to Galaxy Book 3: one user measured about 10 Mbit/s on a 6 GB file, others 72-100 MB/s. One user attributed the difference to Windows Defender. These are user reports; Samsung publishes no Mbps figure, and a "200 Mbps max" figure in a forum post is unsourced marketing. [Samsung community](https://r2.community.samsung.com/t5/Tech-Talk/Samsung-s-Quick-share-finally-arrived-for-Every-Windows-PC/m-p/14107991)
- Samsung says Quick Share on Windows needs Intel Wi-Fi driver 22.50.07 or higher or a Qualcomm Galaxy Book from 2020 or later. This is a vendor statement and shows Wi-Fi chip and driver support gates the fast path. [Samsung Quick Share](https://www.samsung.com/my/apps/quick-share/)
- A GrapheneOS forum post reports a Wi-Fi Direct app at about 6.4 MB/s. This is anecdotal, via search summary. [GrapheneOS forum](https://discuss.grapheneos.org/d/7937-bluetooth-file-transfer-from-windows-1011)
- The Windows Club says Windows falls back to Bluetooth when the Wi-Fi Direct link is unstable. Suggested fixes include forcing 5 GHz, disabling MIMO power save, and resetting the Microsoft Wi-Fi Direct Virtual Adapter. This is a low-quality how-to source. [The Windows Club](https://www.thewindowsclub.com/nearby-sharing-file-transfer-is-slow-in-windows)
- Android's own docs: some chips put the radio in time-sharing mode when STA and AP are on the same band but different channels, causing a "severe drop in performance". The fix is Channel Switch Avoidance, which moves the AP to the STA's channel or to a different band. This is documented for STA/AP (hotspot), and the same physics applies to P2P GO. [AOSP STA/AP concurrency](https://source.android.com/devices/tech/connect/wifi-sta-ap-concurrency)
- The wpa_supplicant list (2016, community, not Android-specific) says drivers commonly advertise "#channels <= 1" combinations: STA and P2P concurrently only on the same channel. A random P2P channel pick cannot work when the STA is already associated. [hostap list](https://lists.infradead.org/pipermail/hostap/2016-October/036489.html)
- The Stellenbosch thesis found Wi-Fi Direct suited to content sharing, more sensitive to range and more energy hungry than standard Wi-Fi. It is old (Android 4.x era) and the abstract has no numbers. [Stellenbosch](https://scholar.sun.ac.za/items/16b704e4-8ed3-4e87-a73b-7e37e45f6dad)
- Android 10+ (API 29) lets the group owner choose its band or frequency: `WifiP2pConfig.Builder.setGroupOperatingBand` (2 GHz, 5 GHz, 6 GHz or AUTO) and `setGroupOperatingFrequency`. This is the main knob for matching the phone's infrastructure channel or forcing 5/6 GHz. [WifiP2pConfig.Builder](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig.Builder)

### Inferences
- A realistic planning range for a good 5 GHz 11ac/ax link is tens of MB/s (about 30-40 MB/s best observed), versus about 20 MB/s on the owner's router. The gain is real but uncertain, and a bad driver or fallback can produce under 10 MB/s.
- If the phone's STA is on a different channel than its P2P group, a single-radio chip may time-share and roughly halve both links. Matching the P2P group to the STA channel (or running them on different bands if the chip is dual-band simultaneous) is the likely best case. I found no measured number for the penalty.
- DFS is likely a risk: P2P groups on DFS channels incur radar-detection waits. This is not sourced here.

### Gaps
- No independent MB/s for 2.4/5/6 GHz Windows<->Android P2P with named hardware. No 6 GHz P2P measurements. The arXiv 2604.07889 multi-group Android paper (Samsung A10, Android 11) was not read beyond its abstract, so its throughput data is unconfirmed.
- No measurement of how much a phone's internet Wi-Fi throughput drops when P2P starts.
- GO CPU limits: no source found.

## 2. Why Windows discovery/connect is slow, and what the HRESULTs mean

### Takeaway
Both HRESULTs are generic Win32 device errors surfaced from the Wi-Fi Direct stack, not documented Wi-Fi Direct codes. There is no official Microsoft guidance on timing, and Microsoft staff say very little is visible from the Windows side.

### Cited Findings
- 0x80070288 = ERROR_DEVICE_ENUMERATION_ERROR (648): "The device encountered an error while applying power or reading the device configuration. This may be caused by a failure of your hardware or by a poor connection." [Win32 error codes 500-999](https://learn.microsoft.com/en-us/windows/win32/debug/system-error-codes--500-999-)
- 0x8007001F = ERROR_GEN_FAILURE (31): "A device attached to the system is not functioning." [Win32 error codes 0-499](https://learn.microsoft.com/en-us/windows/win32/debug/system-error-codes--0-499-)
- A Stack Overflow UWP post reports 0x80070288 intermittently when connecting to Android, plus "No element found", with an unconfirmed answer suggesting manifest capabilities (internetClient, internetClientServer, proximity). The poster's code retried recursively on failure. [SO 49999790 mirror](https://windows-hexerror.linestarve.com/q/so49999790-is-there-a-connection-error-when-using-wifi-to-transfer-files-directly-under-uwp)
- Another thread reports FromIdAsync timeout-style failure 0x800705B4 on devices that were also connected to an access point. [SO 55538155 mirror](https://windows-hexerror.linestarve.com/q/so55538155-wi-fi-direct-uwp-timeouts-exception-from-hresult-0x800705b4)
- Microsoft Q&A: FromIdAsync on an already-paired device failed after app restart; the poster's only workaround was unpair then re-pair. A Microsoft moderator said UWP apps cannot build a persistent P2P connection: the connection (and virtual adapter) ends when the app closes. A moderator also reported that, with the sample against an Android phone, restart then DeviceWatcher then FromIdAsync did work for them. So behavior is device dependent. [MS Q&A 48975](https://learn.microsoft.com/en-us/answers/questions/48975/persistent-wifidirect-p2p-connection)
- Microsoft Q&A (2024): FromIdAsync sometimes fails with no explanation. The reply was that very little is visible from the Windows side and to add your own logging. No ETW guidance was given. [MS Q&A 1521556](https://learn.microsoft.com/en-ie/answers/questions/1521556/how-i-get-the-relevant-logs-when-the-wifi-direct-a)
- API facts: only one app can be connected to a Wi-Fi Direct device at a time, and the Proximity capability is required. [WiFiDirectDevice](https://learn.microsoft.com/en-us/uwp/api/windows.devices.wifidirect.wifidirectdevice)
- `WiFiDirectConnectionParameters` exposes `GroupOwnerIntent` (short), `PreferenceOrderedConfigurationMethods` and `PreferredPairingProcedure` (GroupOwnerNegotiation or Invitation). [WiFiDirectConnectionParameters](https://learn.microsoft.com/en-us/uwp/api/windows.devices.wifidirect.wifidirectconnectionparameters)
- Windows Mobile Hotspot and the legacy Wi-Fi Direct GO cannot run at once, and Mobile Hotspot takes precedence over all Wi-Fi Direct scenarios. [MS driver docs, Wi-Fi Direct](https://learn.microsoft.com/en-us/windows-hardware/drivers/partnerapps/wi-fi-direct)

### Inferences
- Because 0x288 and 0x1F are generic driver or hardware errors, they most plausibly mean the Wi-Fi adapter's P2P role failed to bring up (the adapter is busy, a P2P device interface is stale, or GO negotiation or invitation was rejected). That is a hypothesis, not confirmed.
- Retrying on a freshly created phone group likely forces a full rescan on Windows because the old device-interface ID is gone. The Q&A evidence (stale paired entries, unpair/re-pair workaround) points to stale state as a failure cause. The app's own teardown/recreate of the phone group may therefore cause both the rescan and the failures.
- The 10 s cost per failed attempt is consistent with an internal connect timeout. I found no documented value.

### Gaps
- No Microsoft documentation of discovery or connect timing, or of these two HRESULTs in the Wi-Fi Direct context.
- Nothing found on the pairing-procedure effect on setup time (invitation versus negotiation) or an ETW provider for Wi-Fi Direct diagnostics.

## 3. Avoiding or hiding setup

### Takeaway
Options exist (persistent group on Android, Windows as GO via advertiser/legacy AP, Mobile Hotspot), but I found no measurements of the time saved. Most evidence is API-level.

### Cited Findings
- Android: `WifiP2pConfig.Builder.enablePersistentMode(true)` (API 29) saves the group configuration (default false). `createGroup(channel, config, listener)` accepts a predefined SSID, passphrase, band or frequency. `setNetworkName` plus `setPassphrase` lets the group be re-created with known credentials, otherwise a peer MAC is required. [WifiP2pConfig.Builder](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig.Builder)
- Android `WifiP2pManager`: a group created with `createGroup` can serve legacy Wi-Fi devices as an access point (details via `requestGroupInfo`). If a device is already in a group, a `connect()` request sends an invitation rather than starting a new negotiation. `discoverPeersOnSpecificFrequency` (API 33) exists, gated by `isChannelConstrainedDiscoverySupported()`. [WifiP2pManager](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pManager)
- Android Wi-Fi Direct docs: discovery stays active until a connection is initiated or a group is formed. discoverPeers, discoverServices and requestPeers need Location mode on. [Android Wi-Fi Direct guide](https://developer.android.com/develop/connectivity/wifi/wifi-direct)
- AOSP: the Wi-Fi Direct device address is kept if a persistent group is saved, otherwise randomized at interface creation. The group (interface) address is randomized on every connection. Randomized addresses may therefore make Windows treat a recreated group as a new device. [AOSP Wi-Fi Direct](https://source.android.com/docs/core/connect/wifi-direct)
- Windows as GO: `WiFiDirectAdvertisement.IsAutonomousGroupOwnerEnabled` (default false) and `WiFiDirectLegacySettings` (IsEnabled, SSID, passphrase) make Windows start a GO that behaves as an access point so non-Wi-Fi-Direct devices, including a phone using ordinary Wi-Fi join, can connect with TCP/UDP. [MS driver docs](https://learn.microsoft.com/en-us/windows-hardware/drivers/partnerapps/wi-fi-direct); [IsAutonomousGroupOwnerEnabled](https://learn.microsoft.com/en-us/uwp/api/windows.devices.wifidirect.wifidirectadvertisement.isautonomousgroupownerenabled?view=winrt-19041); [WiFiDirectLegacySettings.IsEnabled](https://learn.microsoft.com/cs-cz/uwp/api/windows.devices.wifidirect.wifidirectlegacysettings.isenabled?view=winrt-19041)
- Windows Mobile Hotspot (Windows 10 1607+) and legacy GO are mutually exclusive. [MS driver docs](https://learn.microsoft.com/en-us/windows-hardware/drivers/partnerapps/wi-fi-direct)
- Android Authority observed a Quick Share-style transfer start slow (60-80 KB/s) then jump to 30-40 MB/s after a hotspot link came up. This suggests an "immediate start on existing transport then upgrade" design, which is what the project's last question proposes. [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451)

### Inferences
- Keeping the phone's group alive between sends (do not call removeGroup), using a persistent group with a fixed network name and passphrase, and a fixed band and frequency avoids new randomized addresses and should let Windows reuse the device interface instead of rescanning. This matches the observed rescan when the group is recreated, but is untested here.
- Windows as autonomous GO or legacy AP removes Windows' discovery step: the phone joins an SSID known in advance (a normal Wi-Fi join, usually faster than P2P discovery). Android 10+ can join via `WifiNetworkSpecifier` or `WifiNetworkSuggestion`. Join prompts and loss of the phone's internet are the likely costs. Not sourced.
- Android: `connect()` invitation to an existing group is likely quicker than a fresh negotiation, per the docs' invitation wording.

### Gaps
- No measured connect time for persistent versus fresh groups, or for the legacy AP path.
- No source on Windows 11 treatment of randomized P2P addresses, on GroupOwnerIntent=0 versus 15 effects, or on whether Android 12-17 changed persistent-group behavior.
- No LocalSend, KDE Connect or Feem issue found that documents Wi-Fi Direct setup timing.

## 4. How concurrent STA + P2P works and its cost

### Takeaway
Concurrency is optional hardware capability. When supported, it usually requires the P2P group on the same channel as the STA, otherwise the radio time-shares or the connection is refused.

### Cited Findings
- Wi-Fi Alliance: simultaneous infrastructure plus Wi-Fi Direct is optional. [Wi-Fi Alliance](https://www.wi-fi.org/node/6480) (search summary only)
- Driver combinations often permit STA plus P2P only on a single channel ("#channels <= 1"). [hostap list](https://lists.infradead.org/pipermail/hostap/2016-October/036489.html)
- AOSP: same band but different channel can put the radio into time-sharing with a severe performance drop. Chips mitigate via channel switch avoidance. [AOSP](https://source.android.com/devices/tech/connect/wifi-sta-ap-concurrency)
- Microsoft's HCK has dedicated tests for P2P throughput with a simultaneous infrastructure STA connection (the "PreAP" tests), so Windows certifies this scenario. [PreAP5 SingleBand MultiChannel](https://msdn.microsoft.com/en-us/library/windows/hardware/dn293607.aspx)

### Inferences
- When the phone is on router 5 GHz channel X, forcing the P2P group to the same frequency (`setGroupOperatingFrequency`) is the safest way to avoid time-sharing. The PC must also support that channel, and DFS channels may be restricted.
- Expect the phone's internet Wi-Fi to share airtime with the P2P link during a transfer. The phone's internet may stall on single-radio chips.

### Gaps
- No measured internet-throughput drop. No data on how Android 12-17 or specific Pixel/Samsung/Qualcomm/MediaTek chips handle dual-channel concurrency.

## 5. Practical strategy: start on router Wi-Fi, migrate to Wi-Fi Direct

### Takeaway
No published cost/benefit threshold exists. The numbers below are derived from this project's own measurements and are inferences.

### Cited Findings
- Project measurements (from the task brief, not a public source): router about 20 MB/s; Wi-Fi Direct discovery 5-43 s; a failed first attempt costs 10 s.
- Public analogues: Android Authority saw Quick Share-style transfers start on a slow path and speed up once a better link was up. [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451)

### Inferences
- Break-even bytes: with router speed R = 20 MB/s, Wi-Fi Direct speed D, and setup time T, migrating pays off when remaining bytes B > T x R x D / (D - R). If D = 40 MB/s and T = 10 s, B > 400 MB. If T = 43 s, B > 1.7 GB. If D = 30 MB/s and T = 10 s, B > 600 MB. Because the router transfer continues during setup, the true break-even is lower (the router keeps sending while P2P comes up). Only B > (T_remaining) x R matters if the router transfer is paused for the switch. Migrate only if the link is up, a probe shows a materially faster link, and remaining bytes exceed about 10-20 s of router transfer at D.
- Practical rules: (a) begin on the router immediately; (b) bring up P2P in the background with a hard timeout (about 15 s; a failed attempt costs about 10 s); (c) probe throughput for about 1 s before migrating; (d) split the file queue so new files go over P2P and in-flight files finish where they are; (e) keep the group alive after success, with a short idle timeout, so later sends skip setup; (f) back off after 0x288/0x1F failures and avoid hot retry loops (the SO example's recursive immediate retry is an anti-pattern).
- Running P2P bring-up concurrently with a router transfer on a single-radio phone may slow the router transfer (see section 4).

### Gaps
- No empirical validation of any threshold. Needs measurement on the owner's hardware.
