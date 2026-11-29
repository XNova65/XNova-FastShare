# Data-phase throughput engineering: Android <-> Windows 11 and Android <-> Android (as of 2026-11-25)

Scope and method. About 30 searches/fetches plus read-only on-device measurements over adb on the owner's two phones (Redmi M2010J19SI, Android 12, kernel 4.19.157; Samsung SM-M356B, Android 17, kernel 5.15.197). Tags: **[measured]** = measured by us or in a cited benchmark on stated hardware; **[claim]** = vendor/blog/forum assertion or unverified; **[estimate]** = my arithmetic or rule of thumb, not measured. Prior notes in this repo (`Fast local file transfer methods/stack_tuning.md`, `our_measurements.md`, `Router free Android PC transfer/wifi_direct_throughput.md`) were reused where already sourced; they are linked as local sources. Correction to the brief: the Redmi M2010J19SI is the Redmi 9 Power with a **Snapdragon 662** (4x Kryo 260 Gold + 4x Kryo 260 Silver), not a Helio G80; storage is UFS 2.1 (64 GB) / UFS 2.2 (128 GB) — [GSMArena](https://m.gsmarena.com/xiaomi_redmi_9_power-10616.php), [Xiaomi India specs](https://www.mi.com/in/redmi-9-power/specs/). `/proc/cpuinfo` on the device confirms flags `aes pmull sha1 sha2 crc32` [measured].

---

## 1. Realistic ceilings: what the radio allows, and which of the 30+ / 60+ MB/s targets are realistic

### Takeaway
Sustained TCP goodput on a clean Wi-Fi link is about 65-70% of PHY rate (peak ~80%), and 33-50% in ordinary conditions. That gives about 35-43 MB/s for a 1x1 80 MHz phone (433 Mbps PHY), 70-87 MB/s for 2x2 80 MHz Wi-Fi 5, and 140-170 MB/s for 2x2 160 MHz Wi-Fi 5. So "30+ MB/s phone<->phone" is realistic on 1x1 only if the link is direct and clean (it sits at 70-85% of the ceiling); "60+ MB/s PC<->phone" needs a 2x2 (or 160 MHz) link at both ends and is not achievable with a 1x1 phone such as the Redmi.

### Cited Findings
- Redmi M2010J19SI is Wi-Fi 5, connected on 5 GHz: `Link speed 433 Mbps, Max Supported Tx/Rx Link speed 433 Mbps, RSSI -38` from `dumpsys wifi` = 1x1 VHT80 MCS9 [measured, this session, adb dumpsys wifi].
- Meter (Wi-Fi vendor) states: under ideal conditions single-client throughput is about 65-70% of PHY rate, peak up to 80%; in real conditions 33-50% of PHY rate. TCP/IP+Ethernet overhead is ~5% and the rest is management frames, half-duplex operation, CSMA/CA backoff, ACKs and contention — [Meter](https://d.meter.com/resources/wifi-throughput-expectations-and-limitations)
- Cisco rule of thumb used in the earlier notes: TCP goodput ~0.65 x PHY (e.g. ~780 Mbps from a 1.2 Gbps link) — [Cisco 802.11ac throughput testing](https://www.cisco.com/c/en/us/support/docs/wireless-mobility/wireless-lan-wlan/212892-802-11ac-wireless-throughput-testing-and.html) (page returned HTTP 403 to my fetch; figure comes via the earlier note [stack_tuning.md](../Fast%20local%20file%20transfer%20methods/stack_tuning.md))
- Standard 802.11ac PHY rates (1 SS 80 MHz MCS9 SGI = 433 Mbps; 2 SS = 867 Mbps; 2 SS 160 MHz = 1733 Mbps) — [O'Reilly 802.11ac: A Survival Guide, ch.2](https://oreilly.com/library/view/80211ac-a-survival/9781449357702/ch02.html) [claim; not re-read this session]
- Lab: two-stream phone to four-stream Wi-Fi 6 router, 80 MHz, 5 ft: ~931 Mbps down / 918 Mbps up (~116 / 115 MB/s) — [IFIP Networking 2024](https://dl.ifip.org/db/conf/networking/networking2024/1571003562.pdf) [measured, protocol not stated]
- Anecdotes for 2x2 80 MHz phones: 650-900 Mbps TCP (personal blog), upper 700s to low 800s Mbps (iPhone 13 Pro, OpenWrt forum) — [tymscar](https://blog.tymscar.com/posts/wifi7speedhunt/), [OpenWrt forum](https://forum.openwrt.org/t/belkin-rt3200-linksys-e8450-wifi-ax-discussion/94302?page=337) [measured, uncontrolled]
- Old single-stream 11ac phone: 238 Mbps TCP at 15 ft, 235 at 30 ft, 193 at 75 ft (Galaxy S4, 2013) — [Network World](https://www.networkworld.com/article/680780/wireless-802-11ac-gigabit-wi-fi-starts-to-show-potential-limits.html) [measured, dated]
- A 1x1 11ac forum case: ~450 Mbps iperf UDP vs ~200 Mbps default-window TCP on a 433-class link — [Huawei/forum summary via search](https://consumer.huawei.com/en/support/content/en-us15773174) [claim, anecdote]
- Stock-Android Wi-Fi Direct pilot (SMUFF, NSDI'24): line rate 655 Mbps in their setup, CUBIC TCP achieved only 442 Mbps (67%); QUIC and other commercial solutions worse; SMUFF's buffer orchestration reached up to 94.7% of practical line rate (+22.6% vs baseline) — [USENIX NSDI 24](https://www.usenix.org/conference/nsdi24/presentation/wang-chengke) [measured, one testbed]
- Earlier repo measurement: P2P raw TCP 77 MB/s (~616 Mbps) with app-level 35-37 MB/s on the same link, while the phone's STA link said 433 Mbps — [wifi_direct_throughput.md](../Router%20free%20Android%20PC%20transfer/wifi_direct_throughput.md) [measured, owner]

### Inferences
Ceilings (TCP goodput in MB/s, MB/s = Mbps/8), computed from the PHY rates above and Meter's 65-70% (ideal) / 80% (peak) / 33-50% (typical) bands [estimate]:

| Link | PHY | Ideal 65-70% | Peak 80% | Typical 33-50% |
|---|---|---|---|---|
| 1x1 VHT80 (Redmi) | 433 Mbps = 54 MB/s | 35-38 | 43 | 18-27 |
| 2x2 VHT80 | 867 Mbps = 108 MB/s | 70-76 | 87 | 36-54 |
| 2x2 HE80 (Wi-Fi 6) | 1201 Mbps = 150 MB/s | 98-105 | 120 | 50-75 |
| 2x2 VHT160 | 1733 Mbps = 217 MB/s | 141-152 | 173 | 72-108 |

- **Phone<->phone direct, both 1x1 (e.g. Redmi involved): 30+ MB/s realistic but near the top of the band.** One radio hop, half duplex, ceiling 35-43 MB/s. Our measured 24-33 MB/s is 56-94% of that. Expect to gain at most +10-25% from software; going meaningfully above 35-38 MB/s needs both phones to be 2x2 or 160 MHz.
- **Phone<->phone via router: radio-limited, not software.** Every byte crosses the air twice (phone->AP->phone), so ceiling ~ half of the direct figure = ~18-21 MB/s ideal; measured 10-16 MB/s is 50-90% of that. Only a direct link (Wi-Fi Direct/hotspot) fixes it.
- **PC<->phone 60+ MB/s: realistic only when the phone is 2x2 (or Wi-Fi 6 80 MHz).** For 2x2 VHT80 the ideal band is 70-76 MB/s, peak 87. Not achievable with the 1x1 Redmi regardless of software (its cap is ~35-43 MB/s even with a perfect PC).
- Wi-Fi 6 2x2 160 MHz PCs (AX200/AX210-class) can sustain >100 MB/s with a matching phone, at which point crypto, disk and the single-threaded send loop (section 4 and 5) become the limiting factors.
- The earlier note's "raw TCP 77 MB/s" cannot come from a 433 Mbps PHY (433 x 0.8 = 43 MB/s max). The P2P group link must have negotiated a faster PHY (2x2 and/or 160 MHz) than the STA link reported; treat the STA "433" figure as irrelevant for P2P ceilings and read the P2P link's own rate (`iw dev p2p-wlan0-0 station dump` on a rooted/debug device) before drawing conclusions.

### Gaps
- No controlled Wi-Fi 5/6 TCP-vs-PHY dataset for phones; figures are vendor rules of thumb and forum anecdotes. Samsung M35's NSS/width was not read (the phone was disconnected from Wi-Fi when I queried it).

---

## 2. Which of our current numbers look limited by software rather than radio

### Takeaway
Router numbers (10-16 MB/s) are radio-limited (double airtime). Phone<->phone 24-33 MB/s is within ~10-25% of a 1x1 ceiling, so mostly radio, but its low end plausibly includes a serialized read->hash->encrypt->send pipeline. The most suspicious number is phone->PC 59 vs PC->phone 71 MB/s (a 17% asymmetry on the same link) and the old 77 raw vs 35-37 app gap on P2P: those are where software loss is most likely. Settle it with one 5-minute test: iperf3 raw TCP in both directions on the same link, then compare.

### Cited Findings
- On-device per-core crypto (Cortex-A53 class, which the Redmi's Kryo 260 Silver cores derive from): OpenSSL `speed -evp -multi 4` on 4x A53 (AM62x): AES-128-GCM 16,128 Mbit/s, SHA-256 8,193 Mbit/s, ChaCha20-Poly1305 6,173 Mbit/s at 16 KiB blocks, i.e. about **504, 256 and 193 MB/s per core** if scaling is linear — [TI SPRAD45A Table 2-4](https://ti.com/document-viewer/lit/html/SPRAD45A/GUID-EF9CF063-8A42-4E76-9985-24F532FF1320) [measured, TI SDK, 4 threads; per-core is my division]
- Our earlier measurement for a 40 MB router transfer: network 1975 ms, read 61 ms, hash 32 ms of 2072 ms total — [our_measurements.md](../Fast%20local%20file%20transfer%20methods/our_measurements.md) [measured, owner]
- Redmi storage (UFS): 256 MiB sequential write via `dd bs=1M` to `/data/local/tmp` = 442 MB/s (page cache) and 194 MB/s with fsync; to `/sdcard/Download` (FUSE) = 512 MB/s without and 179 MB/s with fsync; cached read 1.8 GB/s [measured, this session].

### Inferences
- **Serialization penalty model [estimate].** If read, hash, encrypt and send run back-to-back in one thread, throughput = 1 / (1/L + c), with L the link rate and c the CPU time per MB. On an A53-class core, AES-GCM ~2.0 ms/MB + SHA-256 ~3.9 ms/MB + copies/JNI ~1-2 ms/MB = c ~ 7-8 ms/MB. At L = 36 MB/s (27.8 ms/MB) the app would deliver 1/(27.8+8) = ~28 MB/s, a 22% loss that would reproduce the low end of our 24-33 MB/s range. Overlapping the stages (2-4 threads, bounded queue) recovers it. At L = 60 MB/s the same model gives 1/(16.7+8) = 40 MB/s, a 33% loss, so overlap matters more as links get faster.
- **Phone->PC (59) vs PC->phone (71) [estimate].** Same antennas and channel, so a 17% asymmetry is partly radio (phone TX power, uplink aggregation) and partly the phone-side sender doing read+SHA+AES serially while the PC sender (SslStream on AES-NI) is cheap. Test: iperf3 `-c` then `-R`. If iperf3 phone->PC gives ~70 MB/s, the 12 MB/s gap is software.
- **77 raw vs 35-37 app (older P2P measurement, ~2x gap)** was definitely software (or the measurement was at different times/conditions); it is the largest known software loss and should be re-measured after the current 1 MiB chunk/pipeline changes.
- Storage is **not** a limit anywhere: 180-200 MB/s sustained on the weakest phone vs 30-70 MB/s needed. Hash and AES are not limits **if overlapped**.
- Router 10-16 MB/s: radio (two hops) plus AP; nothing in the data phase will materially change it.

### Gaps
- No iperf3 on these phones yet. No per-stage timing (read / hash / encrypt / socket write / ack wait) on the 24-33 MB/s phone<->phone path. Recommended: log `System.nanoTime()` deltas per 1 MiB chunk for each stage and CPU time per thread.

---

## 3. TCP tuning (Android and Windows), single vs parallel streams

### Takeaway
Defaults are already near right: Android autotuning allows 6.7-8 MiB send buffers, Windows autotuning is on by default, Nagle is irrelevant for 64 KiB+ writes (but cheap to disable), BBR is not selectable on these phones (only reno/cubic available). The single-flow gap to PHY on Wi-Fi comes from MAC/ACK overhead, aggregation size and CUBIC reacting to wireless loss, not from buffer sizes. Parallel streams (2, max 4) are a measure-first option worth ~0-25% on P2P links and are poor value on a clean link.

### Cited Findings
- Redmi (kernel 4.19.157): `tcp_wmem = 262144 524288 6710886`, `tcp_rmem = 524288 1048576 8808040`, `wmem_max = 8388608`, `rmem_max = 16777216`, congestion control `cubic`, `tcp_available_congestion_control = reno cubic` [measured, this session].
- Samsung M35 (kernel 5.15.197): `tcp_wmem = 2097152 4194304 8388608`, `tcp_rmem = 2097152 4194304 16777216`, `wmem_max = 16777216`, `rmem_max = 33554432`, `cubic`, available `reno cubic` [measured, this session]. So BBR is not available to an app on either phone; there is no stock path to switch congestion control.
- Android default congestion control is CUBIC; GKI enables CONFIG_TCP_CONG_BBR but keeps CUBIC as default — [Stony Brook IMC22](https://www3.cs.stonybrook.edu/~anshul/imc22_bbr.pdf), [AOSP GKI commit](https://android.googlesource.com/kernel/common/+/28b9d508133cb40052bd633b00ec9ee9e3343d3e%5E%21/)
- Kernel sysctl docs: `wmem_default`/`wmem_max` are the default/maximum socket send buffer in bytes — [kernel.org sysctl/net](https://docs.kernel.org/next/admin-guide/sysctl/net.html)
- Windows autotuning: levels disabled (64 KB), normal (~16 MB), experimental (~1 GB); `netsh int tcp set global autotuninglevel=normal`; Windows 8+ can lower the level via heuristics (`netsh int tcp show heuristics`); disabling autotuning is a compatibility workaround not a speed fix — [Microsoft netgeeks blog](https://learn.microsoft.com/en-us/archive/blogs/netgeeks/a-word-about-autotuninglevel-tcp-receive-auto-tuning-level-explained), [ESnet fasterdata](https://fasterdata.es.net/host-tuning/ms-windows-2/), [pureinfotech](https://pureinfotech.com/disable-window-auto-tuning-fix-slow-internet-speeds-windows-10/)
- ACK overhead on Wi-Fi is large: TACK (SIGCOMM 2020) cut ACKs by >90% and raised goodput by up to 28% on commodity WLAN — [par.nsf.gov 10186617](https://par.nsf.gov/servlets/purl/10186617) [measured]
- MAC aggregation matters: A-MSDU/A-MPDU gave >3x throughput in a TU Delft study; CWNP estimates a 5x+ drop without aggregation — [TU Delft](https://repository.tudelft.nl/file/File_00a2340b-07e6-424b-908b-7030bc6b41ad?preview=1), [CWNP WiSE](https://cwnp.com/the-wise-article-series-wi-fi-subtleties-explained-parameters-that-matter)
- Parallel streams: CWNP says raise the TCP window and use several streams when measuring Wi-Fi, with a lab figure (AirTight) vs window size and stream count — [CWNP WiSE](https://cwnp.com/the-wise-article-series-wi-fi-subtleties-explained-parameters-that-matter) [measured, chart not extractable]; HPE forum: 1 iperf3 stream ~300 Mbps vs ~600-700 Mbps with several, wired 900 either way — [HPE Airheads](https://airheads.hpe.com/discussion/wifi-tcp-iperf-throughput-1-stream-vs-multiple-streams-with-very-different-throughput) [claim, anecdote]; ath10k 80 MHz ad-hoc: UDP 300 Mbps vs TCP ~30 Mbps, reply says CUBIC is broken with ath10k and Reno fixes it — [ath10k list](https://lists.infradead.org/pipermail/ath10k/2016-April/007341.html) [measured, 2016, driver bug]
- Academic: parallel TCP helps in lossy/heterogeneous paths, too many streams hurt — [arXiv 1609.01374](https://arxiv.org/pdf/1609.01374), [arXiv 1707.06826](https://arxiv.org/pdf/1707.06826)

### Inferences
- **Android sender**: leave autotuning on (max 6.7-8 MiB already). If you call `setSendBufferSize`, Linux then stops autotuning that socket and doubles the value (tcp(7)/socket(7) semantics, general knowledge, not re-verified here); use 2-4 MiB and read back `getSendBufferSize()`. Expected gain: 0-5% (ramp-up of first ~100-300 ms on short transfers is the only real win). Samsung's 2 MiB initial wmem already starts big; Redmi starts at 256 KB so its first second ramps slower.
- **Receiver Windows**: do not set `Socket.ReceiveBufferSize` unless autotuning proves broken (setting it pins the window; general knowledge). Verify with `netsh interface tcp show global`. On Android receivers also leave rcvbuf alone (Redmi rmem max 8.8 MB is ample).
- **Nagle**: `NoDelay = true` / `TCP_NODELAY` on all sockets; with 64 KiB+ writes the effect is nil for data but removes a 40 ms worst case on the tail write and small control frames. Gain ~0% bulk, up to tens of ms on handshake/ack frames.
- **MTU/aggregation**: you cannot change the Wi-Fi MTU (1500) or A-MPDU limits from an app. What you can do is keep the socket send queue non-empty so the driver can build full A-MPDUs; an app that stalls between chunks (serial hash/encrypt) shrinks aggregates and lowers MAC efficiency. This is the mechanism by which pipeline overlap raises radio efficiency, not just CPU use (inference from the aggregation studies above).
- **Why one stream stops below PHY**: per-frame ACK airtime (TACK: up to 28% goodput), CUBIC backing off on wireless loss/collision (SMUFF: 67% of line rate on Wi-Fi Direct), phone power-save timing, and driver/firmware queueing. Parallel streams do not remove ACK airtime and add contention, so expect gains mainly where CUBIC under-fills: P2P/Wi-Fi Direct links.
- **Parallel streams expectation [estimate]**: clean 5 GHz, strong RSSI: 0-5%; P2P or marginal link: +10-25% for 2 streams, +0-5% more for 4, no gain or loss beyond 4. Measure first with `iperf3 -P 1/2/4` (phone<->PC and phone<->phone). Implement as 2 range-split streams each carrying disjoint 8-16 MiB blocks (receiver writes at offset into a preallocated file via positional write; per-block SHA-256 in a manifest so out-of-order arrival is fine; resume = bitmap of verified blocks). Risks: more RAM for reorder buffers, two TLS sessions (2x handshake, 2x crypto threads), resume/hash complexity, and a half-duplex medium so streams fight for airtime.
- **BBR**: not obtainable on these phones (`tcp_available_congestion_control` lacks it) and `TCP_CONGESTION` can only pick allowed algorithms. Windows 11 default provider reported as CUBIC; do not depend on it.

### Gaps
- No controlled Android-to-PC measurement of 1 vs 2 vs 4 TCP streams on Wi-Fi 5/6; the numbers above are anecdotes and lab-chart reads. The exact SMUFF ceiling/line-rate figures were taken from the indexed paper text and should be confirmed against the PDF before quoting.

---

## 4. TLS and hashing overhead (Conscrypt, SslStream, AES-GCM vs ChaCha20, SHA-256)

### Takeaway
On any phone with ARMv8 Crypto Extensions (both of the owner's phones report `aes pmull sha1 sha2`), AES-GCM is ~500 MB/s and SHA-256 ~256 MB/s per A53-class core at 1.4 GHz, so a weak phone spends about 6% (AES) + 12% (SHA) of one core at 30 MB/s and about 12% + 23% at 60 MB/s. Neither is a bottleneck if they run on a thread separate from the socket loop; they become one only if serialized or if the device lacks AES/SHA2 instructions, in which case ChaCha20-Poly1305 is ~3x faster for TLS.

### Cited Findings
- Cortex-A53 class, OpenSSL, 16 KiB blocks, 4 threads: AES-128-GCM 16,128 Mbit/s; AES-256-GCM 13,720; SHA-256 8,193; ChaCha20-Poly1305 6,173; at 1 KiB blocks AES-128-GCM is 14,772 and SHA-256 only 868 — [TI SPRAD45A](https://ti.com/document-viewer/lit/html/SPRAD45A/GUID-EF9CF063-8A42-4E76-9985-24F532FF1320) [measured]. Note SHA-256 collapses for small buffers: update with 64 KiB+ buffers.
- Redmi (Snapdragon 662) and Samsung M35 CPU features: `aes pmull sha1 sha2 crc32` (+ `asimddp`, `atomics` on Samsung) [measured, /proc/cpuinfo, this session].
- On-device `sha256sum` of a 256 MiB file on the Redmi (toybox in Android): 0.31 s user + 0.42 s sys CPU, 1.54 s wall [measured, this session; implementation of toybox hash not verified, wall time includes I/O; read as "at least ~800 MB/s CPU-side", hardware SHA2 likely].
- Pre-ARMv8-crypto phones: Snapdragon S4 Pro AES-GCM 41.5 MB/s vs ChaCha20-Poly1305 130.9 MB/s; OMAP4460 24.1 vs 75.3 MB/s (2014) — [Network World](https://www.networkworld.com/article/925334/byod-google-speeds-up-encrypted-web-communications-in-chrome-on-android.html), [Cloudflare](https://blog.cloudflare.com/do-the-chacha-better-mobile-performance-with-cryptography/)
- BoringSSL dedicated ARMv8 ChaCha20-Poly1305: seal 329.6 -> 798.3 MB/s at 8 KiB (CPU not named) — [BoringSSL commit 53a87b7](https://boringssl.googlesource.com/boringssl/+/53a87b7c59e9bac97162c89cdd05eee2b3436d8b)
- Server/Apple cores for scale: AES-256-GCM 470-1926 MB/s (Graviton 3) vs ChaCha 249-778; AES wins 24-236% where AES hardware exists — [Vardanian 2025](https://ashvardanian.com/posts/chacha-vs-aes-2025/)
- wolfSSL TLS 1.3 guidance: send plaintext just under the max record size (16384) per write for best AES-GCM throughput — [wolfSSL](https://www.wolfssl.com/?p=30867)
- Conscrypt wraps BoringSSL; Android does not guarantee a provider for a given algorithm — [AOSP Conscrypt](https://source.android.com/docs/core/ota/modular-system/conscrypt), [developer.android.com cryptography](https://developer.android.com/privacy-and-security/cryptography). Conscrypt ships benchmark code but I found **no published Conscrypt/SSLSocket MB/s figures** — [Conscrypt benchmark-android](https://android.googlesource.com/platform/external/conscrypt/+/852abb91e93b0b8aec7e7f8e2f9f39a5be97c73f/benchmark-android/)
- Old JSSE data point: AES-GCM over SSL ~5 MiB/s vs ~100 MiB/s CBC, JDK 7 without intrinsics (not Android, not current) — [OpenJDK net-dev](https://mail.openjdk.org:443/pipermail/net-dev/2014-January/008195.html)
- .NET `SslStream` on Windows uses SChannel; no SslStream Gbps benchmark found — [Microsoft Q&A](https://learn.microsoft.com/en-us/answers/questions/1303812/does-net-4-x-support-tls-ciphers-outside-of-schann), [SslStream best practices](https://learn.microsoft.com/dotnet/core/extensions/sslstream-best-practices)
- LocalSend user: 6 MB/s with encryption rising to 21 MB/s when the UI list was scrolled (suggests CPU governor/main-thread effects, not crypto) — [LocalSend #1300](https://github.com/localsend/localsend/issues/1300), [#1321](https://github.com/localsend/localsend/issues/1321)

### Inferences
- **Required CPU at the target rates [estimate]**, A53-class core (1.4 GHz TI figure; Kryo 260 Silver runs ~1.8 GHz and Gold ~2.0 GHz on A73-class cores, so these are conservative): 30 MB/s -> AES 6% + SHA 12% = 18% of one core; 60 MB/s -> 12% + 23% = 35%. Receiver does AES decrypt + SHA verify: same cost. At 100+ MB/s on a Redmi-class core the combination (AES + SHA ~ 5.9 ms/MB) would need ~60% of a core before any I/O, so keep them on separate threads.
- **Pipeline** (Kotlin): `reader (FileChannel/PFD, 1 MiB direct ByteBuffer) -> hasher thread (SHA-256 update in 64 KiB+ slices) -> TLS writer thread (SSLSocket write, 64 KiB-1 MiB per call)`, bounded queue of 4 x 1 MiB. Expected gain 10-25% on 1x1 links and 25-35% at 60 MB/s (model in section 2). On C#: same shape with `System.Threading.Channels` and `IncrementalHash` (OS-backed SHA, SHA-NI where present) so hashing is off the socket path.
- **Hash once, not twice**: sender hash during read; receiver hash from the write buffer in the same pass (no re-read). TLS records already authenticate the stream; the file hash serves resume/identity/disk-corruption checks only, so a per-block (8-16 MiB) Merkle-ish scheme costs the same CPU and enables resume and parallel streams.
- **Cipher choice**: pin TLS 1.3, prefer `TLS_AES_128_GCM_SHA256` on devices whose `/proc/cpuinfo` has `aes`; BoringSSL/Conscrypt normally prefers ChaCha on clients without AES hardware, so do not force a cipher. Only devices without the AES flag (pre-2016 SoCs) gain from ChaCha (~3x in the 2014 data). Both owner phones have AES, so no change is expected. Do not drop encryption: even a pessimistic 300 MB/s Conscrypt rate exceeds the Wi-Fi ceilings for 1x1 and 2x2 80 MHz.
- **Record size**: keep application writes >= 16 KiB (ideally 64 KiB-1 MiB so the stack fills full 16 KiB records). Chunks larger than 256 KiB bring no crypto benefit; 1 MiB is right for pipelining. Per-record TLS 1.3 overhead is ~22 B/16 KiB = 0.13%.
- **Microbenchmark to run (5 lines)**: encrypt 1 MiB with `Cipher.getInstance("AES/GCM/NoPadding")` 200 times and `MessageDigest.getInstance("SHA-256")` over the same buffer, on the Redmi, big core pinned vs little core; confirms Conscrypt actually hits hardware paths. This is the one missing data point in the public record.
- **QUIC / Nearby Connections for bulk**: skip; MsQuic reached ~53% of optimized TCP+TLS at 25 Gbit/s — [par.nsf.gov 10637806](https://par.nsf.gov//servlets/purl/10637806), [arXiv 2310.09423](https://arxiv.org/pdf/2310.09423).

### Gaps
- No published Conscrypt SSLSocket or OkHttp-over-Conscrypt MB/s on Snapdragon 662 / Helio G80 / any phone; no published SslStream Gbps on Windows 11. The per-core figures above come from a TI A53 SDK table, not a phone. Helio G80 (the brief mentions it) was not researched since the owner's Redmi turned out to be Snapdragon 662.

---

## 5. File I/O (Android and Windows)

### Takeaway
Storage is not the bottleneck on either side at these speeds: the weakest phone writes 180-200 MB/s sustained (UFS, fsync included) and 450-860 MB/s into page cache through the FUSE path, with no meaningful penalty for write sizes 64 KiB and up. The software wins are: no per-chunk fsync, one `sync` at the end (or none), preallocate, avoid re-reading for hash, keep Defender's close-time scan off the critical path, and avoid per-file MediaStore work during the transfer.

### Cited Findings
- Redmi (Android 12, kernel 4.19, UFS, `/dev/block/sda11`) [measured, this session, dd of zeros; page-cache dominated unless stated]: `/data/local/tmp` 256 MiB write 442 MB/s, with `conv=fsync` 194 MB/s; `/sdcard/Download` (FUSE) with `conv=fsync` 179 MB/s, without 512 MB/s; cached read 1.8 GB/s. `/sdcard` write by block size, 128 MiB: 4 KiB 447, 64 KiB 865, 256 KiB 700, 1 MiB 626 MB/s.
- Samsung M35 (Android 17, kernel 5.15) same test [measured, this session]: 4 KiB 245, 64 KiB 481, 256 KiB 531, 1 MiB 462 MB/s. So 4 KiB writes are ~2x slower on this phone; >=64 KiB is flat.
- Google: FUSE (scoped storage) performs well for cacheable data but introduces regressions on external storage "especially visible in mid and low-end devices", from kernel/user switches; passthrough in Android 12 gives near-direct performance but devices upgraded from Android 11 to 12 cannot support it because kernels are frozen — [AOSP FUSE passthrough](https://source.android.com/docs/core/storage/fuse-passthrough). The Redmi is an upgraded device on kernel 4.19, so it is a FUSE (non-passthrough) case; its measured 179-512 MB/s says the penalty for sequential 1 MiB writes is negligible.
- Google test on a tuned Pixel 2: sequential read via FUSE ~equal to direct, sequential write slightly slower, random I/O up to ~2x slower; Google suggests bulk ContentProvider APIs or app-private storage for performance-sensitive work — [AOSP scoped storage](https://source.android.com/devices/storage/scoped)
- Syncthing: per-file fsync/temp+rename/DB dominates small-file sync; disabling fsync turned a few files/s into tens of thousands (btrfs, user reports); extra connections/hashers did not help — [forum: fsync impact](https://forum.syncthing.net/t/impact-of-f-sync-on-performance/13264), [many small files](https://forum.syncthing.net/t/sending-many-small-files-performance-problem/21072); Syncthing on Android 10-11 had very slow I/O under scoped storage — [forum](https://forum.syncthing.net/t/how-to-deal-with-abysmal-i-o-performance-on-android-10/18406/5)
- Windows Defender: performance mode on a Dev Drive defers scanning until after file open completes and scans asynchronously; Microsoft claims up to 30% better build times (Dev Drive + performance mode vs Windows 11 22H2) — [Windows blog](https://blogs.windows.com/windowsdeveloper/2023/06/01/dev-drive-performance-security-and-control-for-developers/), [Defender performance mode](https://learn.microsoft.com/en-us/defender-endpoint/microsoft-defender-endpoint-antivirus-performance-mode). I found no Microsoft figure for the per-file scan cost of a received 40 MB file; AV-Comparatives covers file-copy impact generally — [AV-Comparatives Apr 2026](https://av-comparatives.org/tests/performance-test-april-2026/).
- MediaStore insert/publish measured by the owner at ~50-80 ms per item — [stack_tuning.md](../Fast%20local%20file%20transfer%20methods/stack_tuning.md) [measured, owner]; bulk insert gives gains but has had bugs — [AOSP-derived commit](https://gitlab.e.foundation/e/os/android_frameworks_base/-/commit/c8e4924b570bbbcab42e7410ce474401f035891e)

### Inferences
**Android receiver**
- Open once with `contentResolver.openFileDescriptor(uri, "w")` (with `IS_PENDING=1`), wrap in `FileOutputStream(pfd.fileDescriptor).channel`, write 1 MiB direct buffers sequentially from a dedicated writer thread (queue of 4-8 buffers). No per-chunk fsync. Call `fd.sync()` once at the end only if you want crash-safety (measured cost: ~1.3 s per 256 MiB on the Redmi, i.e. 180-200 MB/s) before flipping `IS_PENDING=0`; otherwise skip. Expected gain from removing per-chunk fsync: large (fsync-per-chunk would cap you at ~the 190 MB/s fsync rate or far worse for small ones); from sequential 1 MiB vs 64 KiB writes: ~0% (flat above 64 KiB).
- Preallocate: `Os.posix_fallocate(fd, 0, size)` / `RandomAccessFile.setLength` cuts ext4/f2fs extent growth and enables positional writes for parallel streams; gain small for sequential (0-5%), required for range-split streams. Not benchmarked here.
- Zero-copy: `FileChannel.transferTo` -> `SSLSocket` is not possible (TLS runs in user space); `transferTo` only helps cleartext sockets. On the sender, use `FileChannel.read` into a direct `ByteBuffer`, hash, then write to the TLS stream (one unavoidable copy into the TLS record buffer). Android's `sendfile` does not apply with Conscrypt.
- Reads from MediaStore/SAF URIs: `openFileDescriptor(uri,"r")` then `FileInputStream(fd).channel` gives the same sequential speed as direct; avoid `DocumentFile.listFiles/findFile` in hot paths (binder + cursor per child; general knowledge).
- Read-ahead: reader thread fills buffer N+1 while sender writes buffer N (double/quad buffering); measured reads are 1.8 GB/s cached so the reader is never the limit, but the overlap removes the serialization penalty (section 2).
- Chunk size: 1 MiB is fine; 256 KiB lowers first-byte latency and memory; 4 MiB brings nothing. Keep write calls >=64 KiB.
- Storage tiers [estimate]: UFS 2.1 (Redmi) ~180-200 MB/s with fsync [measured]; eMMC 5.1 phones ~100-250 MB/s sequential [claim, general knowledge]; UFS 3.x ~1 GB/s. Only an eMMC phone with fsync and a >100 MB/s link could be disk-limited.

**Windows receiver/sender**
- `new FileStream(path + ".part", FileMode.CreateNew, FileAccess.Write, FileShare.None, 1 << 20, FileOptions.Asynchronous | FileOptions.SequentialScan)` then `SetLength(total)` (preallocate; reduces fragmentation), write the same 1 MiB buffer you hashed, `File.Move` to final name on the same volume. Do **not** use `WriteThrough`. For reading to send, `FileOptions.SequentialScan | Asynchronous` with 1 MiB buffer or `RandomAccess.ReadAsync`. Gain: removing the post-receive re-read for SHA-256 saves one full pass (~15-20 ms/40 MB cached; 0.5-2 s per multi-GB uncached) [estimate].
- Defender: real-time scan of a newly written file happens at close, so the last-byte-to-visible delay grows with file size; do not reopen the file for hashing (second scan + I/O). Options: write `.part` into a user-chosen folder that may be excluded (opt-in setting) or on a Dev Drive (async scan), otherwise accept the close-time scan. Expected effect on the data phase itself: small to none; on time-to-usable: up to ~1 s per ~hundreds of MB [estimate, unmeasured].
- NTFS sequential write on any NVMe/SATA SSD is multiples above 100 MB/s, not a limit at Wi-Fi rates; HDD target folders would be (flag it).

### Gaps
- My dd numbers are page-cache dominated bursts and sequential zero data; app-level MediaStore throughput with real content, thermal state and low free space (the Redmi `/data` is 89% full) was not measured, and f2fs/ext4 garbage collection under a full disk can lower sustained write speed. No eMMC measurement. No Defender per-file scan cost measurement.

---

## 6. Many small files

### Takeaway
Per-file costs (ack round trip, open/create, rename, fsync, MediaStore publish at ~50-80 ms each, Defender close-scan) dominate once files are small. Stream all files in one framed stream with a manifest up front and one final ack; write privately and publish to MediaStore from a small pool after or alongside the transfer. Single-stream tar-like streaming is the known winner in benchmarks.

### Cited Findings
- One Linux copy-method comparison: tar over netcat 58.5 +- 2.0 MB/s, far faster than per-file methods because tar and network run in parallel — [Warwick SSH speed tests](https://ejbrambley.warwick.ac.uk/sshspeedtest.html) [measured, wired Linux, not Wi-Fi]
- Per-file overhead comes from metadata, syscalls and per-file sessions, so bundling into one stream avoids it; but tar extraction is single-threaded and can itself be the bottleneck — [Databricks](https://databricks.com/blog/2022/01/26/creating-a-faster-tar-extractor.html), [NetApp KB](https://kb.netapp.com/on-prem/ontap/da/NAS-KBs/Why_file_transfer_speeds_of_small_vs_large_files_could_be_different)
- LocalSend v2 sends one HTTP POST per file with no batching mode — [LocalSend protocol](https://github.com/localsend/protocol)
- Syncthing per-file temp+rename+fsync+DB is the limiter; adding connections did not help — [Syncthing forum](https://forum.syncthing.net/t/sending-many-small-files-performance-problem/21072)
- The owner's measured MediaStore insert/publish cost is ~50-80 ms/item — [stack_tuning.md](../Fast%20local%20file%20transfer%20methods/stack_tuning.md)

### Inferences
- Frame format `[fileId, offset, len, data]` back-to-back after one manifest (names, sizes, optional per-file hash); no per-file ack; one cumulative ack per 32-64 MiB for progress/resume; one final ack. Removes N x (RTT ~3-10 ms on Wi-Fi + TLS flush). Expected: 100 files of 100 KB ~ 10 MB total: per-file protocol with 8 ms ack + 60 ms publish ~ 100 x 68 ms = 6.8 s vs ~0.4 s transfer + background publish for streaming [estimate]. 1000 small files (say 1 KB-1 MB) over a 30 MB/s link: per-file ack/handshake model adds ~5-20 s and serial MediaStore publish adds ~60 s; framed streaming + 4-thread publish adds <1 s on the wire and ~15 s of background publish (60 ms x 1000 / 4) [estimate]. So 1000 small files should take about the same wire time as one large file of equal bytes, with publish decoupled.
- Android receiver: write each file into a staging directory in app-private storage (no FUSE), then publish with 4 parallel workers in the background (foreground service stays alive); show "received" immediately; keep the final user-visible location filled only after rename/insert. Consider `bulkInsert`/`applyBatch` for already-written files (test on Android 12-17). Writer handles one open file at a time for ordered frames, or a small pool when frames interleave.
- Windows receiver: per-file write ~0.1-1 ms plus Defender open/close scan; no fsync; rename at end of each file; create directories lazily; keep `.part` for resume at file granularity.
- Resume: record `(fileId, bytesVerified)` per file; for the stream keep a manifest checkpoint every N MiB.
- Sender: pre-read next files while sending (read-ahead across file boundaries) so the pipe never drains between small files.

### Gaps
- No measured speed for 1000 small files vs one large file on Wi-Fi for any of LocalSend/Syncthing/Quick Share; the quantification above is arithmetic from the owner's 60 ms MediaStore figure and typical ack RTT, not an experiment. A 5-minute experiment (1000 x 100 KB vs 1 x 100 MB) on the real app would close it.

---

## 7. Wi-Fi power management, wake locks, Doze, thermal (Android) and adapter settings (Windows)

### Takeaway
On Android, `WIFI_MODE_FULL_HIGH_PERF` is deprecated from API 34 and silently becomes `WIFI_MODE_FULL_LOW_LATENCY`, which disables Wi-Fi power save but, per AOSP, only takes effect when the app is in the foreground with the screen on; with the screen off you get no guarantee, so a screen-off transfer may run in power-save radio mode unless the device vendor honors the lock. A foreground service exempts the app from Doze network suspension, and a partial wake lock keeps the CPU running. On Windows, the Device Manager "allow the computer to turn off this device" box does not affect Wi-Fi power saving per Intel; the real knobs are the adapter's advanced properties and power-plan wireless setting.

### Cited Findings
- `WIFI_MODE_FULL_HIGH_PERF` deprecated in API 34 and automatically replaced by `WIFI_MODE_FULL_LOW_LATENCY` "with all the restrictions documented on that lock"; deprecation is due to power dissipation — [WifiManager reference](https://developer.android.com/reference/android/net/wifi/WifiManager) (fetched and read this session)
- Low-latency mode is active only when Wi-Fi is enabled with internet access, the app holds a Wi-Fi lock and is in the foreground, and the screen is on; the framework disables power save explicitly; vendors must update the WLAN driver and HAL (`NL80211_CMD_SET_POWER_SAVE`), otherwise the lock may have no effect — [AOSP Wi-Fi low latency](https://source.android.com/docs/core/connect/wifi-low-latency)
- Doze suspends network access, ignores wake locks, and defers alarms; the system does not apply it to an app that has a process in the foreground as an activity or foreground service — [Doze and App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby) (fetched and read this session). The doc cautions to use foreground services only for tasks the user expects to run immediately.
- Intel: the Device Manager "Allow the computer to turn off this device to save power" box has no effect on Wi-Fi power management (it governs suspend/hibernate), default checked recommended; recent Windows 10/11 builds can hide advanced power options; MIMO power save (SMPS) keeps one antenna idle; "Maximum Performance" power mode favors throughput — [Intel 000005879](https://www.intel.com/content/www/us/en/support/articles/000005879/wireless.html), [Dell Intel Wi-Fi settings](https://www.dell.com/support/kbdoc/en-ws/000132395/change-intel-advanced-wi-fi-adapter-settings-to-improve-slow-performance)
- Forum reports of MIMO power save changes helping only temporarily (anecdote) — [Intel/Dell thread summary via search](https://www.intel.com/content/www/us/en/support/articles/000005879/wireless.html)
- LocalSend reports speed improved when the user scrolled the list (UI activity changes CPU frequency/idle behavior) — [LocalSend #1321](https://github.com/localsend/localsend/issues/1321) [claim, single anecdote]

### Inferences
- **Android recipe**: foreground service (type `dataSync` or the appropriate type for your target SDK) + `PARTIAL_WAKE_LOCK` + a `WifiLock` created with `WIFI_MODE_FULL_LOW_LATENCY` (API 29+; on API 34+ HIGH_PERF maps to it anyway). Release all three the moment the transfer ends. Expected: the Wi-Fi lock matters most for latency and for avoiding AP-side buffering at the radio's doze cycle; for bulk throughput on a continuously busy link the radio is awake anyway, so the gain is mostly in the first ~100-500 ms and in avoiding stalls when traffic is bursty (pipeline stalls let the radio doze). Estimated 0-10% bulk, larger for bursty traffic.
- **Keep-screen-on is not required for CPU or Doze** (foreground service + wake lock suffice), but the AOSP doc implies the low-latency Wi-Fi lock is conditional on screen on; test screen-off throughput separately (the phones must be tested in the background per project rule), and if it drops, a transient `FLAG_KEEP_SCREEN_ON` activity is the only documented way to engage low-latency mode.
- **OEM battery savers/thermal**: OEM task killers can still throttle or kill foreground services (Xiaomi/MIUI "battery saver", autostart limits); prompt the user to exempt the app. Thermal throttling is unlikely at 30-60 MB/s transfers lasting under ~1 minute but plausible for multi-GB transfers on a Snapdragon 662 (11 nm) [estimate]; the pipeline's CPU use (18-35% of one core, section 4) keeps heat low, which is an argument for AES-GCM+SHA hardware paths over software. No sourced measurement of throttling during transfers was found.
- **Windows adapter**: set "Preferred Band" to 5 GHz (or 6 GHz), "Channel Width for 5GHz" to Auto/80/160 MHz, "MIMO Power Save Mode" to No SMPS, "Throughput Booster" to Enabled, "Roaming Aggressiveness" to Lowest, power mode to Maximum Performance, and the power plan's "Wireless Adapter Settings -> Power Saving Mode" to Maximum Performance. Setting names are from Dell/Intel and vary by adapter/driver; changing them requires admin and should be surfaced as guidance, not forced by the app. Expected gain: 0 on a healthy link; up to +20-50% if the adapter was in SMPS/power-save (anecdotal; the forum evidence is inconsistent). Gains from forcing 160 MHz depend on the AP and phone also supporting it.
- **Band/width**: 80 MHz on 5 GHz is the realistic default for phones; 160 MHz needs DFS-free channels and support on both ends, and the Android API gives an app no width control for Wi-Fi Direct (wpa_supplicant auto-selects 160 MHz when the driver supports it, per the earlier note) — [wifi_direct_throughput.md](../Router%20free%20Android%20PC%20transfer/wifi_direct_throughput.md), [AOSP wpa_supplicant_8 commit](https://android.googlesource.com/platform/external/wpa_supplicant_8/+/44b08ec%5E%21/).

### Gaps
- No measurement of throughput with vs without a Wi-Fi lock, or with screen off vs on, on these phones. No Xiaomi-specific data on foreground-service throttling. No measured Windows adapter-setting deltas.

---

## 8. Compression (when it pays, speeds, how Quick Share decides)

### Takeaway
On-the-fly compression pays when `compress rate >= link rate x compression ratio` and the data is compressible (docs, text, code, logs, uncompressed APK/zip contents like `.dex`/`.so`; ratio ~2-3x with LZ4/zstd-1). It does nothing for already-compressed media (JPEG/HEIC/MP4/ZIP/APK, ratio ~1.0). On a 30 MB/s 1x1 link a phone core running LZ4 at ~100+ MB/s should turn 30 MB/s of wire into 50-90 MB/s of effective throughput for text; zstd-1 compresses better but is slower on weak cores. I found no phone-SoC benchmark and no source for how Quick Share decides.

### Cited Findings
- zstd's own README table (desktop-class machine; CPU line not captured in my fetch), Silesia corpus: zstd 1.5.7 -1 ratio 2.896, 510 MB/s compress, 1550 MB/s decompress; zstd --fast=4 2.146, 665 / 2050; lz4 1.10.0 2.101, 675 / 3850; snappy 520 / 1500; zlib -1 2.743, 105 / 390 — [zstd README](https://github.com/facebook/zstd/blob/dev/README.md) [measured, desktop]
- Arm Neoverse (server) lzbench: zstd 1.5.5 -2 compresses about 138 MB/s on Silesia dickens at ratio shown, level 3 ~97 MB/s — [Arm learning path](https://learn.arm.com/learning-paths/servers-and-cloud-computing/snappy/compression/) [measured, server-class]
- lzbench is the standard tool to measure on-device (NDK build, pin to big/little cores) — [lzbench](https://github.com/inikep/lzbench)
- Vendor figures for Quick Share: ~20 MB/s Wi-Fi Direct (vendor page), ~33 MB/s in a two-Samsung 1.21 GB test vs 54.7 MB/s plain Wi-Fi Direct (forum), 30-40 MB/s Windows (Android Authority) — [MobileTrans](https://mobiletrans.wondershare.com/android-transfer/quick-share-vs-nearby-share.html), [Android Authority](https://androidauthority.com/quick-share-for-windows-wifi-direct-3494451). **No source documents whether Nearby Connections/Quick Share compresses payloads.**

### Inferences
- Phone cores are slower than the desktop in the table [estimate]: an A53-class core at 1.8 GHz is roughly 6-8x slower than a 4.9 GHz desktop core on LZ4-style code, so LZ4 compress ~80-150 MB/s and zstd-1 ~50-100 MB/s on Redmi little cores; Kryo 260 Gold (A73-class) perhaps 2x that. Run lzbench on the Redmi to replace these guesses.
- **Break-even [estimate]**: with link L, ratio r, compress rate C, effective throughput = min(L x r, C) while the compressor core is not shared with crypto. L=30, r=2.1 (LZ4): needs C >= 63 MB/s -> likely met on the Redmi (net ~+50-70% for text). L=70 (2x2): needs C >= 147 MB/s -> only big cores or LZ4 with 2 worker threads; otherwise compression makes it slower. So: compress only when L x r < measured C x 0.7.
- **Adaptive decision (cheap, robust)**: classify by extension/MIME (skip jpg, jpeg, heic, webp, png, mp4, mkv, mov, mp3, aac, zip, apk, 7z, rar, pdf-with-images); for the rest compress each 256 KiB block with LZ4, send raw if `compressed > 0.9 x raw`, set a per-block flag, and disable after 4 consecutive incompressible blocks. Compression occurs before encryption (never after; ciphertext is incompressible) and before the hash decision must be made explicit: hash the original bytes so verification is independent of compression.
- Expected gains: text/docs/source 1.5-2.5x on 1x1; APK/media 0%; mixed folder depends on share. CPU cost adds ~30-60% of a little core at 30 MB/s so budget it on its own thread; skip when battery saver or thermal state is high.
- zstd decompress (1.5 GB/s desktop) is cheap on the receiver; LZ4 decompress even cheaper, so receiver-side cost is a non-issue for either.

### Gaps
- No phone/Snapdragon 662 lzbench numbers; no source on Quick Share/LocalSend/Warpinator compression policy; no measured text-vs-media share in typical user transfers.

---

## 9. How LocalSend / Syncthing / rsync / iperf3 / Nearby results compare on Android

### Takeaway
There is no published, controlled Android benchmark of TLS socket throughput (OkHttp, Netty, raw SSLSocket). Public speed data are anecdotes: LocalSend 6-21 MB/s on a phone with UI-dependent variance, Quick Share 20-40 MB/s, Syncthing limited by per-file overhead, iperf3 unavailable as a baseline in any source for these phones. Our 59-71 MB/s PC<->phone figure is already above everything published for consumer file-transfer apps found.

### Cited Findings
- LocalSend Android: 6 MB/s with encryption, 21 MB/s when scrolling the transfer list; maintainers note sending isn't in a separate thread yet (#491) — [LocalSend #1321](https://github.com/localsend/localsend/issues/1321), [#1300](https://github.com/localsend/localsend/issues/1300)
- Quick Share / Nearby: figures ~20-40 MB/s from vendor/forum/press; Windows Quick Share starts at KB/s then upgrades to 30-40 MB/s via hotspot; Nearby Connections is medium-agnostic and upgrades from BLE/BT to the fastest available medium — [Android Authority](https://androidauthority.com/quick-share-for-windows-wifi-direct-3494451), [Nearby README](https://github.com/google/nearby/blob/main/connections/README.md). I did not find chunk or buffer sizes in `google/nearby` via GitHub code search (only chunk-offset plumbing in `outgoing_payload_manager.h`/`internal_payload.h`); the actual constants remain unverified.
- Syncthing: slow on Android 10-11 due to scoped storage FUSE, small-file slowness from fsync/rename/DB — see section 5/6 links
- iperf3 on a phone: official guidance is to read the receiver line on a 60 s run and compare the same phone/settings across places — [DEV Community](https://dev.to/chamav/measuring-real-lan-speed-from-a-phone-with-iperf3-3644)

### Inferences
- The relevant baseline for the owner is **their own iperf3**, not published app numbers: iperf3 -c phone->PC and -R, 1 and 4 streams, 60 s, same SSID and direct link. Any app result below ~85% of the matching iperf3 number is software loss.
- rsync, KDE Connect, Warpinator and Nearby small-file behavior were not benchmarked in sources found here; rsync's streaming file-list pipeline is the model for the batch protocol in section 6 (general knowledge, unsourced).

### Gaps
- No open benchmark of OkHttp/Netty/raw SSLSocket on Android; no LocalSend/Syncthing/rsync figures on UFS 2.1-class phones.

---

## 10. Prioritized implementation checklist (Kotlin and C#) with expected gains

### Takeaway
Do the measurement first (iperf3 vs app), then the pipeline overlap, then the per-file protocol and publish changes; everything else is a low-single-digit gain or an opt-in. The radio caps the rest: ~35-43 MB/s for any 1x1 link and ~70-87 MB/s for 2x2 VHT80.

### Cited Findings
- (See the sections above for the source of each number; this section is the synthesis.)

### Inferences
Expected gain column is [estimate] unless marked [measured]. "Where" = A (Android/Kotlin) or W (Windows/C#).

| # | Item | Where | Expected gain | Evidence / note |
|---|---|---|---|---|
| 0 | Run `iperf3` raw TCP (-c and -R, -P 1/2/4, 60 s) phone<->PC and phone<->phone on the direct link; log per-stage ms per 1 MiB chunk in the app | A,W | decides everything; finds the 59 vs 71 and 77 vs 35 gaps | Sections 1-2 |
| 1 | Overlap read -> SHA-256 -> TLS write -> (receiver) TLS read -> write -> hash on separate threads with 4 x 1 MiB bounded queues | A,W | +10-25% on 1x1 (24-33 -> ~30-36 MB/s); +25-35% at 60 MB/s on weak phones; ~0% on strong CPUs | Model in section 2; TI A53 per-core cost |
| 2 | Hash from the buffer being written (receiver) / being sent (sender); no re-read; SHA-256 update with >=64 KiB slices (`MessageDigest` on A, `IncrementalHash` on W) | A,W | saves 1 full pass (15-20 ms/40 MB cached, 0.5-2 s per multi-GB uncached); avoids small-block SHA collapse (868 vs 8193 Mbit/s at 1 KiB vs 16 KiB [measured, TI]) | Section 4/5 |
| 3 | Frame all files in one stream with manifest first, no per-file ack, one final ack; stage privately; publish to MediaStore in a 4-thread background pool | A,W | 1000 small files: ~60+ s -> wire time + ~15 s background publish; 5-20x on 100+ files | Sections 5-6 |
| 4 | Writes >=64 KiB (1 MiB), no per-chunk fsync, one `sync()` at the end or none, `posix_fallocate`/`SetLength` | A,W | ~0% sequential (flat above 64 KiB [measured]); avoids tail stalls and fragmentation; required for parallel ranges | Section 5 |
| 5 | Foreground service + partial wake lock + `WIFI_MODE_FULL_LOW_LATENCY` lock (API 29+; HIGH_PERF maps to it on API 34+) for transfer duration only | A | 0-10% bulk, avoids radio-doze stalls on bursty traffic; screen-off behavior must be tested | Section 7 |
| 6 | `TCP_NODELAY` on; leave Android autotuning on; if setting buffers use 2-4 MiB and read back; do not set Windows `ReceiveBufferSize` | A,W | 0-5% (first 100-300 ms ramp) | Section 3; Redmi wmem max 6.7 MB, Samsung 8-16 MB [measured] |
| 7 | TLS 1.3 pinned, AES-128-GCM preferred; leave ChaCha as automatic fallback only for no-AES devices | A,W | ~0% on both owner phones; ~3x crypto speed only on pre-2016 SoCs | Section 4 |
| 8 | Optional: 2 parallel range streams (8-16 MiB blocks, positional writes, per-block hashes, bitmap resume), only if iperf3 `-P 2` beats `-P 1` by >15% | A,W | +10-25% on P2P/marginal links; ~0-5% on clean 5 GHz | Section 3; complexity/risk listed |
| 9 | Adaptive per-block LZ4 for compressible types, raw for media/APK/zip; compress before encrypt; hash originals | A,W | text/docs 1.5-2.5x effective on 1x1; media/APK 0%; costs 30-60% of a little core | Section 8; must benchmark on device first |
| 10 | Windows: write `.part` in the destination folder, rename on same volume; offer opt-in Defender exclusion or Dev Drive path; surface adapter-setting guidance (5 GHz, SMPS off, max performance) | W | data-phase ~0; time-to-usable lower by up to ~1 s per few hundred MB; adapter settings 0 to +20-50% only if misconfigured | Sections 5, 7 |
| 11 | Wi-Fi Direct/hotspot "direct link" for large transfers; router only for small ones | A,W | 1.5-2x vs router when both ends are wireless (radio effect, not software) | Section 1 |
| 12 | Pre-connect during the accept prompt: open TCP+TLS and pre-read/pre-hash the first 1-4 chunks | A,W | saves ~10-50 ms handshake + first read per transfer | From earlier notes [stack_tuning.md](../Fast%20local%20file%20transfer%20methods/stack_tuning.md), unmeasured |
| 13 | Run the 5-line Conscrypt AES-GCM + SHA-256 microbenchmark (big vs little core) and `lzbench` on the Redmi | A | closes the two biggest evidence gaps | Sections 4, 8 |

Realism verdict for the user's targets [estimate from sections 1-4]:
- 30+ MB/s phone<->phone direct: realistic on 1x1 only with a clean direct link and item 1 applied (ceiling 35-43 MB/s; current 24-33).
- 60+ MB/s PC<->phone: realistic only when the phone side is 2x2 (current 71 MB/s PC->phone is at the 2x2 VHT80 ideal band of 70-76 MB/s; 59 MB/s phone->PC has ~15-30% headroom to check with iperf3). Not achievable with the Redmi (1x1 [measured]) as one end.
- Via router: 10-16 MB/s is at the double-airtime ceiling; no software item will raise it.

### Gaps
- Every gain figure in this table is an estimate except where marked; none can be confirmed until item 0 (iperf3) and per-stage timing are run on the real devices.
