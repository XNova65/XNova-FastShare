# Why an Android phone sends over Wi-Fi Direct at under half the speed it receives: causes, tests, fixes (as of 2026-11-27)

## 1. Ranked likely causes, the test for each, and the vendor-neutral fix

### Takeaway
No single cause is proven. Today's app logs show [measured] that the slow Redmi sender spends over 99% of the data phase inside the TLS socket write, while file read, sender hashing, and the M35's storage write and hashing are not the limit. That timer includes TLS encryption, so TLS CPU is not excluded by the logs alone. My best candidates [inferred] are the Redmi's transmit path (radio TX rate, retries, airtime, or P2P-client power management), then sender-side TCP/driver queueing. One raw TCP and UDP test plus an owner-role swap separates most of the candidates.

Tags: [measured] = a measurement (ours or a cited one); [documented] = official docs or source code; [inferred] = my reasoning. The ranking itself is [inferred]. I ran no adb command and touched no phone.

### Cited Findings
- [measured, from the research brief; I did not see raw logs] Redmi 9 Power (client) to M35 (group owner), 400 MB: 10.5-15 MB/s over 8 runs on 5745 MHz (same channel as the home router), 19-24 MB/s on an earlier day on channel 153. M35 to Redmi: 29-33 MB/s on the same channel. PHY 433 Mbps, one spatial stream.
**Today's logcat captures (2026-11-27).** Source: files already saved on the PC by the other test, in `C:\Users\sampa\AppData\Local\Temp\claude\f9efe2734547a230\ade4a675-68a5-4091-9dc2-895fbfb36c2b\scratchpad\runlogs\` (temporary location; copy it somewhere durable). I only read the files. I used the per-run files `RUN2`-`RUN8` and `CASE1`-`CASE5`; I do not know whether conditions differ between the two labels, and the file set does not map one-to-one onto the brief's "8 runs".
- [measured] Redmi sends (9 runs: RUN2-RUN8, CASE1, CASE3): data phase 28.6-38.8 s. Sender "network" (TLS write, including blocking) is over 99% of it. Read is 0.71-0.80 s and hash 0.46-0.49 s, on the parallel thread.
- [measured] M35 receiving those runs: "network" (waiting for bytes plus TLS decrypt) is 97-98%; write 0.33-0.44 s plus hash 0.38-0.43 s, about 2-3% together.
- [measured] M35 sends (6 runs: RUN2, RUN7, RUN8, CASE2, CASE4, CASE5): 13.4-16.1 s, sender "network" over 99%. Redmi receiving: "network" 92-94%, write 0.42-0.53 s, hash 0.43-0.48 s. The first of these (RUN2) was captured about an hour before the Redmi-send RUN2, and several others are not interleaved one-to-one.
- [measured] In every one of those runs whose logs I parsed for roles, **the receiver was the group owner and the sender was the client**, in both directions, with the group on 5745 MHz. (A brief "GO" entry on the sender just before joining is the app's reset step.) So the M35 sends fast as a client.
- [measured] The Redmi's P2P interface is `p2p0`; the M35's is `p2p-wlan0-0`.
- [measured] Both phones log both lock acquisitions (`lockMode=3` and `lockMode=4`). The Redmi log also shows touch events on FastShare's activity in a send run, so screen-on foreground is likely [inferred]; effective lock mode was not logged.
- [measured] An M35 capture shows its **station** link at 5745 MHz with TX link speed 390 Mbps in one sample and 351 in another (maximum 433). This is not the P2P link rate.
- [measured] On the Redmi, Xiaomi's `MiuiFastConnectService` restarted a BLE scan during the transfer window in CASE3 and RUN5 (a roughly 60 s cycle). A `com.huaqin.sarcontroller` component is also active. Neither line shows any effect on Wi-Fi.

**Code facts.**
- [documented] The phone-to-phone join returns the group owner address as `gateway` with `network = null`. `sendOverTurbo` is called with `host = gateway`, so the socket uses ordinary routing to the owner's P2P address ([TransferController.kt](../../app/src/main/java/com/fastshare/android/TransferController.kt), [P2pJoin.kt](../../app/src/main/java/com/fastshare/android/turbo/P2pJoin.kt)). If the join fails, other paths follow (host a group instead, or shared Wi-Fi).
- [documented] The send loop reads and hashes on a `FastShare-ReadAhead` thread (4 x 1 MiB buffers). The sending thread does TLS plus the socket write. The app already logs `Send timing ... read, network, hash`; "network" includes TLS encryption ([LanTransferClient.kt](../../app/src/main/java/com/fastshare/android/network/LanTransferClient.kt)).
- [documented] The receive loop reads/decrypts, writes to storage and hashes serially on one thread ([LanTransferServer.kt](../../app/src/main/java/com/fastshare/android/network/LanTransferServer.kt)).
- [documented] Both ends request 4 MiB send and receive buffers and set `TCP_NODELAY`. On the Wi-Fi Direct path (`network == null`) the sender sets buffers after connecting ([TransferTls.kt](../../app/src/main/java/com/fastshare/android/network/TransferTls.kt)).
- [documented] The app takes both `WIFI_MODE_FULL_LOW_LATENCY` and `WIFI_MODE_FULL_HIGH_PERF` ([TransferService.kt](../../app/src/main/java/com/fastshare/android/TransferService.kt)).

### Inferences

**Ranking** [inferred]

| # | Cause | For | Against / unknown | Confirms | Rules out | Vendor-neutral fix |
|---|---|---|---|---|---|---|
| 1 | Sender's radio TX: low TX MCS, retries, TX power limit, Bluetooth coexistence, airtime shared with router/neighbour traffic | 12 MB/s is 96 Mbps, 22% of the 433 Mbps PHY. A 19-24 vs 10.5-15 swing between days suggests environment or radio state (valid only if the code did not change). RX being fast says little about TX | No TX PHY rate or retry data. "433" is a link-speed reading, probably of the STA link, not the P2P TX rate | UDP uplink also slow; sniffer shows low MCS or many retries; Bluetooth off or moving the phones changes speed | UDP uplink reaches about 28-35 MB/s | Stop own BLE scan/advertise and P2P discovery during data; let the faster-transmitting role or route be chosen by measured history |
| 2 | P2P-client power management, and/or owner absence periods (NoA) | AOSP, including the android12-release branch, turns P2P power save back on for the client after DHCP; the Wi-Fi lock acts on the station interface only (section 2) | **Main counter-evidence:** logs show the M35 also sends as a client and is fast, so client role alone does not explain the gap; it would need Redmi-specific handling. OEM firmware may differ from AOSP | Redmi as owner sends much faster; idle ping from client to owner is spiky; `ss` RTT is high during sends; light owner-to-client traffic raises uplink speed | Role swap and downlink keep-alive change nothing | Choose the owner per device pair from measured speed (the app already has a "sender hosts" path); test a small downlink keep-alive |
| 3 | Sender TCP: cwnd collapse from loss, or queue starvation (TCP Small Queues) limiting aggregation | Kernel 4.19 mainline limits and a published ath10k uplink test show a large per-flow effect (section 2) | qcacld source orphans or copies TCP buffers, which releases the TSQ charge, so TSQ is probably **not** the limit on this Redmi. More relevant to other drivers | TCP much slower than UDP; `-P 4` far above `-P 1`; `TCP_INFO` shows small cwnd or retransmits | `-P 1` equals `-P 4` equals UDP | 2-4 streams with adaptive enable; do not change anything else without the A/B |
| 4 | `LOW_LATENCY` Wi-Fi lock lowers throughput on the sender | Android documents "throughput may be reduced" | Applies only with screen on and app in foreground; both phones take it; no chipset-specific number found. If today's runs were screen-on and foreground (likely, not logged for both), low latency was the active mode on both phones. The product case (app closed, screen off) runs under a different lock state | A/B in **both** states (foreground screen-on, and background screen-off): no lock vs HIGH_PERF only vs both, alternating, 5 or more runs each | No difference | Use HIGH_PERF only for bulk on API 33 and below; on API 34+ A/B no lock vs low-latency |
| 5 | Multi-channel concurrency (STA and P2P time-slicing) | Costs airtime when channels differ | Today the group was on the router's channel and was still slow. Not supported for today's runs | STA frequency differs from group frequency on either phone | Same primary frequency on both interfaces of both phones | `setGroupOperatingFrequency(staFrequency)` (already done) and log the result |
| 6 | `SO_SNDBUF` set explicitly | It does disable send autotuning, and is capped by `wmem_max` | On the Redmi `wmem_max` = 8 MiB, so 4 MiB becomes 8 MiB, above the 6.7 MB autotune maximum. Not a cap here | `sndbuf_limited` is large; read-back is small | Read-back about 8 MiB and `sndbuf_limited` about 0 | Remove both setters (or A/B) and log read-back values. Cheap protection for other brands |
| 7 | CPU: TLS, SHA-256, copies | Little cores or background cpuset could slow a thread | The Redmi decrypts, writes and hashes serially at 29-33 MB/s when receiving; sending already overlaps hashing | One thread near 100% of a core | All send threads well under one core | None needed unless measured |
| 8 | Receiver-limited: the M35 cannot drain the link when it receives (one serial loop: read/decrypt, write, hash) | The receiver's loop is serial, and a stalled reader would also show up as a blocked sender | M35 write plus hash is only 2-3% of the time [measured]. Its "network" bucket mixes waiting and decrypting, so receive-thread CPU, kernel receive cost and M35 radio RX are not separated | M35 receive thread near one full core; `rwnd_limited` high on the sender | M35 receive threads well under a core and `rwnd_limited` about 0; raw iperf3 into the M35 equally slow points to the link instead | Overlap decrypt with write/hash only if measured |

**Order of work** [inferred]. Interleave A/B runs (ABABAB), at least 5 each, same positions, because day-to-day variance is about 2x.

**First, at zero cost: read the two timing lines the app already writes** (done above for today's captures; repeat for every new run).
- Sender: `Send timing ... total, read, network, hash`. "network" is time inside the TLS write: encryption **plus** blocking on the socket.
- Receiver: `Receive timing ... total, network, write, hash`. "network" is time waiting for bytes **plus** decryption.
- Both "network" values close to total: read, sender hashing and receiver storage/hashing are ruled out as the main limit [measured for today's runs]. Look at TCP, the radio, or per-thread TLS CPU, which these timers cannot separate.
- A large receiver write+hash share would mean the receiver contributes (not the case today).

0. **Prove the path (not a cause, a 1-minute guard).** 10-16 MB/s is also the two-hop router band recorded in the [earlier note](../Instant%20background%20transfer%20architecture/data_phase_throughput.md) [measured there]. Log `socket.localAddress`, `socket.inetAddress` and the log phases; or compare byte deltas:
   `adb shell cat /proc/net/dev` before and after (the 400 MB must appear on `p2p0` on the Redmi or `p2p-wlan0-0` on the M35, not `wlan0`), and `adb shell ip route get 192.168.49.1` (use the owner's real address; shell routing can differ from the app's UID routing). Also check that no figure blends a router phase and a direct-link phase.
1. **State dump on both phones during a send** (availability of fields varies by OEM):
   ```
   adb shell dumpsys wifip2p                 # group frequency, owner, interface
   adb shell dumpsys wifi | grep -iE "frequency|link speed|rssi|WifiLock|OpMode|power ?save|latency"
   adb shell dumpsys bluetooth_manager       # active scans, advertisers, A2DP
   adb shell cat /proc/net/snmp              # Tcp: OutSegs, RetransSegs (delta)
   adb shell cat /proc/sys/net/ipv4/tcp_limit_output_bytes
   adb shell cat /proc/sys/net/core/wmem_max /proc/sys/net/ipv4/tcp_wmem
   adb shell ss -tin                          # may be blocked on production builds; verify
   adb shell top -H -b -n 5 -d 2 -p $(adb shell pidof com.fastshare.android)
   adb shell cat /proc/<pid>/task/<tid>/stat /proc/<pid>/cpuset
   adb logcat -d | grep -iE "wpa_supplicant|P2P.*(PS|NoA)|wlan:"
   ```
2. **iperf3 matrix** (static arm64 build run from `/data/local/tmp`, server on the other phone, bound to the P2P address, while the app or a test harness keeps the group up):
   ```
   iperf3 -s                                                  # on the peer
   iperf3 -c <peer> -t 20                                     # TCP, 1 stream, autotuned
   iperf3 -c <peer> -t 20 -w 4M                               # explicit buffer
   iperf3 -c <peer> -t 20 -P 2     (then 4, 8)
   iperf3 -c <peer> -t 20 -u -b 100M   (then 200M, 300M)      # read the receiver's rate and loss
   iperf3 -c <peer> -t 20 -R                                  # reverse over the same link
   ```
   Repeat with the group owner swapped. The shell process holds no app Wi-Fi lock, so record the lock state for each run.

   Reading it: raw TCP also about 12 MB/s means TLS, hashing and Java code are not the cause. UDP also slow means radio, driver or power management (causes 1, 2). UDP fast and TCP slow means TCP or ACK latency (2, 3). `-P 4` scaling means a per-flow limit (3). A role swap that fixes it means client-role handling (2).
3. **In-app, no adb, works on any brand** [inferred; fields are documented in the [4.19 uapi header](https://github.com/torvalds/linux/blob/v4.19/include/uapi/linux/tcp.h)]:
   - Create the plain `Socket` first, get its descriptor with `ParcelFileDescriptor.fromSocket`, and call `getsockopt(TCP_INFO)` from a small NDK function once per second. Log `tcpi_snd_cwnd`, `tcpi_rtt`, `tcpi_total_retrans`, `tcpi_notsent_bytes`, `tcpi_delivery_rate`, `tcpi_busy_time`, `tcpi_rwnd_limited`, `tcpi_sndbuf_limited`. Bounds-check the returned length: old kernels return a shorter struct. Whether every OEM's SELinux policy allows this needs a device test.
   - `busy_time` far below elapsed time: the app is not feeding the socket. High `sndbuf_limited`: cause 6. High `rwnd_limited`: receiver. Busy but neither limited, with small cwnd, high RTT or retransmits: network, power save or radio.
   - Take `Debug.threadCpuTimeNanos()` around `FileChunkCodec.write` and compare with the wall time already logged. CPU close to wall means TLS/copies; CPU far below wall means blocked on the socket.
   - Log `socket.sendBufferSize` and `receiveBufferSize` after setting them, plus group frequency, STA frequency, role, screen and foreground state.

### Gaps
- No TX MCS, retry, P2P power-save state or TCP statistics exist yet for these runs. Nothing here is a confirmed root cause.
- I found no reliable way for an unrooted app, or necessarily for adb shell, to read the P2P link's TX MCS and retry counts. A monitor-mode capture on a laptop (filter on the sender's MAC; radiotap MCS, retry bit, power-management bit, NoA in beacons) is the dependable method.
- All parsed runs used "receiver owns the group", so no run shows the Redmi sending as owner. Direction and each phone's role are still tied together until that swap is run.
- I did not establish whether FastShare's BLE scan or advertising is active during the data phase. Excerpts of three send logs showed no FastShare Bluetooth lines, which does not exclude a scan started earlier.
- The Redmi's station frequency during these runs was not read directly from its system state; 5745 comes from the app's offered-channel/group lines and the brief.

## 2. STA + P2P concurrency, Wi-Fi power save, and what an app can control

### Takeaway
AOSP explicitly re-enables P2P power save on the client interface after DHCP, and the public Wi-Fi lock path drives the primary station interface only, with no public control of P2P power save. Same-channel operation avoids channel hopping but still shares airtime, and today's results do not fit a multi-channel explanation.

### Cited Findings
- [documented] AOSP `WifiP2pServiceImpl` calls `mWifiNative.setP2pPowerSave(iface, false)` before DHCP (`IPC_PRE_DHCP_ACTION`) and `setP2pPowerSave(iface, true)` after it (`IPC_POST_DHCP_ACTION`), on the IP-client path (main branch, about lines 5598-5609 and 6037-6049) — [AOSP WifiP2pServiceImpl](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/p2p/WifiP2pServiceImpl.java)
- [documented] The same toggle exists in the **Android 12** release branch, in `GroupCreatedState` (about lines 2944-2953: off on pre-DHCP, on after DHCP) — [AOSP android12-release WifiP2pServiceImpl](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/android12-release/service/java/com/android/server/wifi/p2p/WifiP2pServiceImpl.java). This is AOSP, not MIUI's actual build.
- [documented] `WifiLockManager` applies lock modes to `getPrimaryClientModeManager()` (the station role), through `setPowerSave` and `setLowLatencyMode`. Low latency disables power save and, where supported, sets a driver latency mode. `setPowerSave` happens only if an OEM overlay allows locks to control chip power save. No lock is effective when station Wi-Fi is not connected — [AOSP WifiLockManager](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/WifiLockManager.java)
- [documented] In that code, low latency is chosen when the screen is on and a foreground app holds it (with a screen-off exemption for some apps); otherwise high-perf applies if held. From Android 14, if the device config deprecates high-perf, a high-perf request is converted to low-latency — [AOSP WifiLockManager](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/WifiLockManager.java)
- [documented] `WIFI_MODE_FULL_LOW_LATENCY`: active only when connected to an access point, screen on, app in foreground; "Throughput may be reduced"; scanning may be less frequent. With both locks held, low latency applies in foreground with screen on, high-perf otherwise. `HIGH_PERF` is deprecated at API 34 and replaced by low latency with its restrictions — [WifiManager reference](https://developer.android.com/reference/android/net/wifi/WifiManager)
- [documented] Android says low-latency mode explicitly disables power save and that other optimisations are implementation specific — [AOSP Wi-Fi low latency](https://source.android.com/docs/core/connect/wifi-low-latency)
- [documented] `WifiP2pConfig.Builder.setGroupOperatingFrequency` exists (API 29) and is mutually exclusive with setting a band — [WifiP2pConfig.Builder](https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig.Builder). The app already tries the router frequency first ([PhoneLinkHost.kt](../../app/src/main/java/com/fastshare/android/turbo/PhoneLinkHost.kt)).
- [documented, vendor forum; search summary, page not fetched] Wi-Fi Direct has owner power-save schemes: opportunistic power save (owner sleeps only when its clients sleep) and Notice of Absence (owner announces absences, during which clients may not transmit) — [TI E2E](https://e2e.ti.com/support/wireless-connectivity/wi-fi-group/wifi/f/wi-fi-forum/302670/wl12xx-wifi-direct-p2p-go-opportunistic-power-save-protocol)
- [documented, patent text; search summary] When station and P2P use different channels, the radio time-divides between them and performance can fall sharply compared with same-channel — [US 11223929](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/11223929)
- [documented, local note dated 2026-11-25] A repo note recorded the Redmi station on 5765 MHz and 55 of 56 Samsung-hosted fast group events with group and station both on 5765 — [redmi_join_failure.md](../Instant%20background%20transfer%20architecture/redmi_join_failure.md)
- [documented, vendor statement for a different model, POCO C71] Xiaomi says Bluetooth activity can interfere with 5 GHz Wi-Fi through a platform-level limitation and suggests turning Bluetooth off for large transfers — [Xiaomi support](https://www.mi.com/uk/support/faq/details/KA-561673/)

### Inferences
- [inferred] Today's group and router were both on 5745, so if both phones' stations really were on 5745 this is same-channel concurrency and MCC is out. If channel 153 on the earlier day was off the router's channel, MCC would predict the faster result to be slower, the reverse of what happened. If the router itself was on 153 then (as the repo note suggests for its date), both days were same-channel. Either way MCC does not explain the ordering. Verify both phones' STA frequencies, since a phone may be on a different band or BSSID.
- [inferred] 5745 and 5765 sit in the same 80 MHz block with different primary channels. Neighbour and router load on that block can differ by day and affects a sender's channel access.
- [inferred] Mechanism for cause 2: a dozing client can still wake to transmit, but TCP ACKs coming down may be buffered at the owner until the client is awake. That adds RTT and bursts, which shrinks throughput. When the client mostly receives, steady downlink tends to keep it awake. This is a hypothesis, not shown for qcacld.
- [inferred] An app cannot call the P2P power-save setter, so its levers are indirect: choose the owner; keep light downlink traffic during sends (for example a 100-byte datagram or application ping from receiver to sender every 10-20 ms, A/B tested, since it costs airtime and power); avoid its own scans.
- [inferred] On an Android 14+ sender with the app closed or screen off (this product's core case), per the public docs the high-perf request maps to low-latency (in AOSP this is gated by the `isHighPerfLockDeprecated()` device-config flag). Where it does, the lock is then inactive unless an exemption applies, so no lock protection should be assumed. If the station is disconnected from any router, locks do nothing on any version per the code and docs.

### Gaps
- `WifiLockManager` was read from the current main branch only (the P2P power-save toggle was also checked on android12-release). MIUI and One UI builds were not inspected; OEMs patch this stack.
- Whether disabling station power save also disables P2P-client power save in qcacld, MediaTek, Samsung or Unisoc firmware: no source found.
- No peer-reviewed measurement of Android P2P-client uplink with power save on vs off, or of SCC vs MCC on Snapdragon 662, was found.

## 3. TCP on the sender: SO_SNDBUF, TCP small queues, BQL, CUBIC, aggregation

### Takeaway
Setting `SO_SNDBUF` locks the buffer and is clamped to `wmem_max` before doubling; on this Redmi that gives 8 MiB and is not a bottleneck, but leaving it unset is the safer cross-device default. TCP Small Queues has a documented history of crippling Wi-Fi uplink on single flows, but whether it bites depends on the driver, and qcacld source suggests it releases the charge early.

### Cited Findings
- [documented] The kernel doubles the `SO_SNDBUF` value; the maximum allowed value comes from `wmem_max` — [socket(7)](https://man7.org/linux/man-pages/man7/socket.7.html)
- [documented] Linux 4.19: `val = min(val, sysctl_wmem_max)`, set `SOCK_SNDBUF_LOCK`, `sk_sndbuf = max(val*2, minimum)` — [net/core/sock.c v4.19](https://github.com/torvalds/linux/blob/v4.19/net/core/sock.c)
- [documented] With `SOCK_SNDBUF_LOCK`, `tcp_should_expand_sndbuf` returns false: no send autotuning — [tcp_input.c v4.19](https://github.com/torvalds/linux/blob/v4.19/net/ipv4/tcp_input.c)
- [measured, earlier repo note] Redmi: `wmem_max` 8388608, `tcp_wmem` max 6710886, CUBIC (only reno and cubic available). M35: `wmem_max` 16777216, `tcp_wmem` max 8388608 — [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md)
- [documented] 4.19 TSQ: per-socket queued limit = `max(2*skb->truesize, sk_pacing_rate >> sk_pacing_shift)`, capped by `tcp_limit_output_bytes` ("two packets / or ~1 ms"). The comment names Wi-Fi A-MPDU as a case needing more queued bytes — [tcp_output.c v4.19](https://github.com/torvalds/linux/blob/v4.19/net/ipv4/tcp_output.c)
- [documented] Mainline default `tcp_limit_output_bytes`: 262144 in 4.19, 1048576 in 5.15 — [tcp_ipv4.c v4.19](https://github.com/torvalds/linux/blob/v4.19/net/ipv4/tcp_ipv4.c), [tcp_ipv4.c v5.15](https://github.com/torvalds/linux/blob/v5.15/net/ipv4/tcp_ipv4.c), [ip-sysctl v5.15](https://github.com/torvalds/linux/blob/v5.15/Documentation/networking/ip-sysctl.rst). The phones' actual values have not been read.
- [documented] Upstream let drivers change `sk_pacing_shift` so Wi-Fi could queue more for aggregation — [Dumazet patch](https://patchwork.ozlabs.org/project/netdev/patch/1510281664.2849.143.camel@edumazet-glaptop3.roam.corp.google.com/); tests across hardware found 4-8 ms of queued data best — [LWN, TCP small queues and Wi-Fi aggregation](https://lwn.net/Articles/757643/)
- [measured, author's test; seen only as a search summary, page not fetched] mac80211 shift 8 improved ath9k one-hop TCP throughput about 3x — [Høiland-Jørgensen patch](https://lore.kernel.org/all/20180202151105.30043-1-toke@toke.dk/); the mac80211 default later became 7 — [stable backport](https://lkml.rescloud.iu.edu/1902.3/01140.html)
- [measured, 2018, Qualcomm engineer, QCA6174A with ath10k] ARM device uplink by pacing shift: 9: about 200 Mbps; 8: 288; 7: 454 (5 streams); 6: 500 (5 streams); the post does not state the stream count for the 8 and 9 rows. x86, VHT80 TCP uplink, shift 6, limit 262144: 1 stream 336 Mbps, 2: 558, 3: 584, 4: 602, 5: 598. With the limit raised to 2621440: 1 stream 598, 2: 601 — [ath10k patch series](https://patchwork.kernel.org/series/6511/mbox/)
- [documented, older kernel/msm 4.4 tree] qcacld comments say uplink TCP throughput drops heavily unless the socket buffer is orphaned early. `hdd_skb_orphan` calls `skb_orphan` or `skb_unshare` depending on build and flow control — [qcacld wahoo tx_rx](https://android.googlesource.com/kernel/msm/+/android-msm-wahoo-4.4-oreo-m4/drivers/staging/qcacld-3.0/core/hdd/src/wlan_hdd_tx_rx.c)
- [documented, SM8250 LineageOS tree, **not** the Redmi's SM6115 kernel] `hdd_skb_orphan` orphans when `tx_flow_low_watermark > 0` (or for TCP with `tx_orphan_enable`), otherwise calls `skb_unshare` — [qcacld sm8250 tx_rx](https://github.com/LineageOS/android_kernel_qcom_sm8250/blob/lineage-20/drivers/staging/qcacld-3.0/core/hdd/src/wlan_hdd_tx_rx.c)
- [documented] `skb_unshare` on a cloned buffer copies it and consumes the original — [skbuff.h v4.19](https://github.com/torvalds/linux/blob/v4.19/include/linux/skbuff.h)
- [documented, same SM8250 tree] When TX packet rate crosses `tcp_tx_high_tput_thres` and `enable_tcp_limit_output` is set, the driver signals a high/low TX level to user space or the Wi-Fi HAL to change TCP output limits — [qcacld sm8250 wlan_hdd_main.c](https://github.com/LineageOS/android_kernel_qcom_sm8250/blob/lineage-20/drivers/staging/qcacld-3.0/core/hdd/src/wlan_hdd_main.c)
- [documented] `tcp_autocorking` (default on) coalesces small consecutive writes while an earlier packet is still queued; `tcp_slow_start_after_idle` (default on) times out cwnd after an idle period of one RTO — [ip-sysctl v5.15](https://github.com/torvalds/linux/blob/v5.15/Documentation/networking/ip-sysctl.rst)
- [measured, one testbed, via earlier note] On stock-Android Wi-Fi Direct, CUBIC reached 442 of 655 Mbps (67%) — [NSDI'24](https://www.usenix.org/conference/nsdi24/presentation/wang-chengke)

### Inferences
- [inferred] Redmi arithmetic: request 4 MiB, `min(4, 8) * 2` = 8 MiB. On a device whose `wmem_max` is much smaller than the request, the same code pins the send buffer at twice `wmem_max`, possibly far below what autotuning would reach via `tcp_wmem`. So the vendor-neutral default is not to set it, or to set it only after a measured win. Always log the read-back.
- [inferred] The same logic argues against setting `SO_RCVBUF`. On the server it is set after `accept`, after window scaling was negotiated. Neither explains a sender-only 2x gap by itself.
- [inferred] With an unchanged 1 ms TSQ budget, a flow at 12-15 MB/s would hold only about 12-20 KB (roughly 8-14 full frames) below TCP, plus the two-skb floor. That permits only small aggregates and can be self-reinforcing. Raising `SO_SNDBUF` cannot lift this budget.
- [inferred] In qcacld, TCP transmit skbs are normally clones, so either branch (`skb_orphan`, or `skb_unshare` making an ownerless copy) releases the socket's queued-byte charge. That weakens TSQ as the Redmi's limit. It holds only if the Redmi's build uses this path, including for the P2P-client interface. Other drivers (full-MAC, no orphan, no shift update) may still be limited, so keep TSQ in the cross-vendor list.
- [inferred] An unprivileged app cannot change `tcp_limit_output_bytes` or the pacing shift. Its practical way to get more per-connection queue budget is more connections.
- [inferred] 1 MiB application writes keep the socket fed. `TCP_NODELAY` matters little for bulk. The 4-byte chunk header is written separately, so it likely becomes its own tiny TLS record once per MiB; harmless, though prefixing it into the same buffer is trivial.

### Gaps
- BQL: I found no source on byte queue limits in qcacld or other phone Wi-Fi drivers. Not assessed.
- The Redmi's exact driver source/config, its `tcp_limit_output_bytes`, and whether its firmware or HAL applies the dynamic TCP-limit update to P2P-client TX: unknown.
- No Android measurement of explicit vs autotuned `SO_SNDBUF` on a Wi-Fi uplink was found.

## 4. One vs several TCP streams

### Takeaway
Parallel streams can give anywhere from nothing to about +80% on a Wi-Fi uplink, depending on whether a per-flow limit exists. Test with iperf3 first; the result is also a diagnosis.

### Cited Findings
- [measured, ath10k x86 VHT80 uplink, limit 262144] 1 to 2 streams: 336 to 558 Mbps (+66%), 4 streams: 602 (+79%); with the limit raised, one stream reached 598 — [ath10k patch series](https://patchwork.kernel.org/series/6511/mbox/)
- [measured, anecdote, uncontrolled, via earlier note] About 300 Mbps with one stream vs 600-700 with several over Wi-Fi — [HPE Airheads](https://airheads.hpe.com/discussion/wifi-tcp-iperf-throughput-1-stream-vs-multiple-streams-with-very-different-throughput)

### Inferences
- [inferred] A large gain from `-P 4` indicates a per-flow limit (TSQ, buffer, cwnd/loss), though it does not say which one; `TCP_INFO` separates them. No gain with a slow total indicates the shared radio, driver or CPU limit.
- [inferred] Vendor-neutral design: try 2 streams (maximum 4), split by file ranges, only when measured single-stream goodput is far below what the pair has achieved before; keep it per device pair and direction. Cost: extra TLS sessions, positional writes, and resume/hash changes. A per-block hash manifest handles out-of-order arrival.

### Gaps
- No controlled phone-to-phone 1/2/4-stream Wi-Fi Direct measurement was found.

## 5. CPU: can TLS, hashing and Java copies cap a Cortex-A73/A53 phone near 12 MB/s?

### Takeaway
Very unlikely in normal operation. The same phone does the receive-side crypto, hashing and writing serially at more than twice the failing send speed.

### Cited Findings
- [measured, TI A53 SDK, not a phone; via earlier note] About 500 MB/s per core AES-128-GCM and 256 MB/s SHA-256 with large blocks; SHA-256 is much slower with 1 KiB blocks — [TI SPRAD45A](https://ti.com/document-viewer/lit/html/SPRAD45A/GUID-EF9CF063-8A42-4E76-9985-24F532FF1320)
- [measured, earlier repo note] Both phones report `aes pmull sha1 sha2` CPU features — [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md)
- [documented] Upstream Conscrypt defaults to the engine socket (`org.conscrypt.useEngineSocketByDefault` defaults to `"true"`) — [SSLUtils.java](https://android.googlesource.com/platform/external/conscrypt/+/refs/heads/main/common/src/main/java/org/conscrypt/SSLUtils.java)
- [documented] Its output stream loops `engine.wrap` into a packet buffer and writes to the underlying socket once per iteration — [ConscryptEngineSocket.java](https://android.googlesource.com/platform/external/conscrypt/+/refs/heads/main/common/src/main/java/org/conscrypt/ConscryptEngineSocket.java)

### Inferences
- [inferred] 12 MB/s allows about 83 ms of CPU per MB. AES plus SHA at the figures above cost about 6 ms per MB, and SHA runs on a different thread when sending. A CPU limit would need something pathological (software crypto, a throttled or tiny cpuset, contention).
- [inferred] A 1 MiB write becomes about 64 TLS records of up to 16 KiB, likely one socket write each: under about 1,000 writes per second at 12-15 MB/s. This is not a plausible 12 MB/s limit. Changing to 16 KiB application writes should not help; keep large writes.
- [measured limit of the evidence] The app's send timer includes TLS encryption, so today's logs do not separate TLS CPU from socket blocking (section 1).
- [inferred] Receive success is strong but not absolute evidence: send and receive use different kernel and driver paths (TX can cost more, and qcacld may copy each skb). Check kernel `sys` time and softirq/driver threads in `top -H`, not just app threads. Check CPU placement with screen off and app closed.
- [inferred] Confirm with `top -H`, `Debug.threadCpuTimeNanos()`, and the iperf3 comparison. If plain-TCP iperf3 matches the app's rate, TLS/hash/copies are ruled out.

### Gaps
- No published Conscrypt `SSLSocket` MB/s figure for Snapdragon 662-class phones; no per-thread CPU measurement of these runs. The platform Conscrypt build on these two phones was not checked.

## 6. Chipset- and OEM-specific uplink problems (qcacld / Snapdragon 662 / MIUI; MediaTek, Exynos, Unisoc)

### Takeaway
I found no report that confirms a Snapdragon 662 or MIUI-specific uplink-only slowdown. Driver behaviour does differ (TCP buffer ownership, pacing shift, power save, dynamic TCP tuning), so the app should measure and adapt rather than branch on brand.

### Cited Findings
- [documented] qcacld contains explicit uplink TCP workarounds and, in the SM8250 tree, throughput-threshold-driven TCP tuning (section 3) — [qcacld wahoo](https://android.googlesource.com/kernel/msm/+/android-msm-wahoo-4.4-oreo-m4/drivers/staging/qcacld-3.0/core/hdd/src/wlan_hdd_tx_rx.c), [qcacld sm8250](https://github.com/LineageOS/android_kernel_qcom_sm8250/blob/lineage-20/drivers/staging/qcacld-3.0/core/hdd/src/wlan_hdd_main.c)
- [documented, vendor statement, POCO C71 and not the Redmi 9 Power] Bluetooth can interfere with 5 GHz Wi-Fi — [Xiaomi](https://www.mi.com/uk/support/faq/details/KA-561673/)
- [documented, search summary only, patches not fetched] Broadcom `brcmfmac` patches added `skb_orphan` and a pacing shift of 8 to fix TX batching: the same class of problem exists in another vendor family (this is the upstream driver, not Android `bcmdhd`) — [2018 patch comment](https://patchwork.kernel.org/comment/22296293), [2020 patch](https://lore.kernel.org/20200624091608.25154-3-wright.feng@cypress.com/)

### Inferences
- [inferred] Dynamic, threshold-based TCP tuning can create a slow state that never crosses the threshold. If run-to-run speeds are bimodal, log `tcp_limit_output_bytes` during fast and slow runs. I have no evidence this happens on the Redmi.
- [inferred] One-antenna 5 GHz phones with Bluetooth active (earbuds, watch, own BLE scan/advertise) deserve a Bluetooth-off A/B. FastShare itself has BLE scan (low-power mode) and low-latency advertising code ([BleLink.kt](../../app/src/main/java/com/fastshare/android/turbo/BleLink.kt)); confirm both are stopped during the data phase. Also confirm no peer discovery or `startScan` runs during data ([P2pJoin.kt](../../app/src/main/java/com/fastshare/android/turbo/P2pJoin.kt), [P2pHost.kt](../../app/src/main/java/com/fastshare/android/turbo/P2pHost.kt)).
- [inferred] TX-specific factors that a good RX result cannot exclude: conducted TX power limits by regulatory domain or proximity (SAR), thermal state, antenna orientation and hand position. Compare cool vs warm phone, flat on a table vs held, and swapped orientation.

### Gaps
- Nothing reliable and specific found for MediaTek, Exynos or Unisoc Wi-Fi Direct uplink slowness; no `bcmdhd` or MediaTek `gen4m` source was read. The M35's Wi-Fi chip and driver were not verified.
- Targeted XDA/Reddit searches for LocalSend or `google/nearby` uplink-only reports on these chips were not completed within the research budget.

## 7. Does the choice of group owner change sender throughput?

### Takeaway
It can plausibly, because AOSP treats client and owner differently for power save and drivers treat them as different interface modes, but I found no measurement. It is the cheapest high-value experiment because the app already supports "sender hosts".

### Cited Findings
- [documented] The client-side DHCP handling toggles P2P power save (off during DHCP, on afterwards) — [AOSP WifiP2pServiceImpl](https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/java/com/android/server/wifi/p2p/WifiP2pServiceImpl.java)
- [documented] qcacld has distinct P2P-client and P2P-owner device modes; client mode is initialised with the station adapter code — [qcacld wlan_hdd_main.c, wahoo tree](https://android.googlesource.com/kernel/msm/+/android-msm-wahoo-4.4-oreo-m4/drivers/staging/qcacld-3.0/core/hdd/src/wlan_hdd_main.c)
- [documented] The app's normal phone-to-phone flow has the receiver offer a group and the sender join it; `sendOverHostedLink` is the fallback where the sender hosts. A phone that once refused a join is remembered and hosts from then on — [TransferController.kt](../../app/src/main/java/com/fastshare/android/TransferController.kt)

### Inferences
- [inferred, from the measured roles in section 1] Each sender was the client, so the M35 transmits well as a client and the Redmi does not. That points to something specific to the Redmi-to-M35 transmit side (Redmi radio, driver or client power management, or how this M35 behaves as owner).
- [inferred] Run the 2x2: {Redmi sends, M35 sends} x {sender is owner, receiver is owner}, interleaved. Record group frequency each time, because a different owner may pick a different channel.
- [inferred] Vendor-neutral policy: remember goodput by (peer, direction, role, channel). If one role is repeatably at least 30% faster, use it next time, with join reliability as a hard constraint and occasional re-probing. No model-name allowlist is needed.

**Fix list in priority order** [inferred]: (1) add instrumentation (path, roles, frequencies, buffer read-back, `TCP_INFO`, thread CPU time); (2) quiet the app's own radio work during data; (3) A/B the Wi-Fi lock modes; (4) A/B removing both socket buffer setters; (5) A/B owner role and add adaptive role choice; (6) A/B a downlink keep-alive; (7) add 2-stream transfer only if the stream test shows a real gain. None is guaranteed to reach 29-33 MB/s; if raw UDP from the Redmi is also about 12 MB/s, app changes to TCP, TLS or hashing will not fix it.

### Gaps
- No published Android measurement comparing owner-send with client-send throughput was found.
