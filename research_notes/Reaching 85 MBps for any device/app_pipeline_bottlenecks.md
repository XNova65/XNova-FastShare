# App-side pipeline bottlenecks for 85-150 MB/s (Android Kotlin + Windows C#), as of 2026-11-29

Method: about 15 new searches and fetches, plus earlier repo notes that were already sourced (cited as local links). Labels: **[measured]** means measured by us or by a cited benchmark on stated hardware. **[claim]** means a vendor, blog or forum statement. **[estimate]** means my own arithmetic.

Context from the brief [measured, owner]: sender read about 500 MB/s, SHA-256 about 700 MB/s, Redmi 9 Power receive write+hash about 250 MB/s, and transfers link-limited at 31-37 MB/s. The 2026-11-29 link test reached 42.1 MB/s of raw UDP between the two 433 Mbps phones, so that pair cannot reach 50 MB/s with any software — [link_ceiling_measured_2026-11-29.md](../Android%205GHz%20send%20speed/link_ceiling_measured_2026-11-29.md).

Correction to the brief: the Redmi 9 Power (M2010J19SI, Snapdragon 662) has **UFS 2.1/2.2 storage, not eMMC** — [GSMArena](https://m.gsmarena.com/xiaomi_redmi_9_power-10616.php), via [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md).

Budget used below [estimate]: to hold 150 MB/s, each stage must take less than 6.7 ms per MB on the thread that runs it. To hold 85 MB/s, each stage must take less than 11.8 ms per MB. When stages run one after another on one thread, their costs add up. When they run on separate threads with a bounded queue, only the slowest stage counts.

---

## 1. TLS throughput on phones and Windows (AES-GCM vs ChaCha20, SSLSocket overheads, kTLS, raw AEAD)

### Takeaway
On every ARMv8 phone with Crypto Extensions (`aes pmull` in /proc/cpuinfo, which both owner phones have), AES-GCM in BoringSSL runs at about 0.5 GB/s per little core and several GB/s per big core. TLS crypto therefore takes roughly 10-30% of one core at 150 MB/s and does not limit throughput. The real TLS-related risks are per-call overhead and copies in SSLSocket, and running TLS on the same thread as hashing and disk I/O. ChaCha20 helps only on SoCs without AES instructions (pre-2016 parts). kTLS is not reachable through Conscrypt, and swapping TLS for a hand-rolled AEAD on raw sockets would save only a copy or two.

### Cited Findings
- Cortex-A53-class cores (the Redmi's Kryo 260 Silver is A53-derived), OpenSSL `speed -evp -multi 4`, 16 KiB blocks: AES-128-GCM 16,128 Mbit/s, AES-256-GCM 13,720, ChaCha20-Poly1305 6,173 and SHA-256 8,193. That is about 504 / 429 / 193 / 256 MB/s per core [measured, TI SDK, 4 threads; per-core figure is my division] — [TI SPRAD45A](https://ti.com/document-viewer/lit/html/SPRAD45A/GUID-EF9CF063-8A42-4E76-9985-24F532FF1320) (via [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md))
- Cortex-A72 (RockPro64), OpenSSL 3.3, Phoronix: AES-256-GCM about 5.66 GB/s vs ChaCha20-Poly1305 about 4.88 GB/s. RK3399 (A72+A53), OpenSSL 3.1: AES-256-GCM about 4.85 GB/s vs ChaCha about 1.57 GB/s. Threading and block size are not stated, so these are probably multi-core [measured, uncontrolled] — [OpenBenchmarking 2412252](https://openbenchmarking.org/result/2412252-NE-MEHSSL87908), [OpenBenchmarking 2408259](https://openbenchmarking.org/result/2408259-NE-OPENSSL3179&gru)
- BoringSSL reworked its ARMv8 AES-GCM kernel and added an EOR3 (SHA3-extension) variant: up to +12%, +28% and +41% on three internal test systems. A Pixel 5a, which has only base AES+PMULL, is noted as lacking EOR3 — [BoringSSL commit b6f2b40](https://boringssl.googlesource.com/boringssl/+/b6f2b407f0994c15d455437eccf62d4fb30c904f)
- BoringSSL's dedicated ARMv8 ChaCha20-Poly1305 assembly raised seal throughput from 329.6 to 798.3 MB/s at 8 KiB (CPU not named) — [BoringSSL commit 53a87b7](https://boringssl.googlesource.com/boringssl/+/53a87b7c59e9bac97162c89cdd05eee2b3436d8b)
- Without AES instructions, ChaCha wins: Snapdragon S4 Pro AES-GCM 41.5 vs ChaCha20-Poly1305 130.9 MB/s (2014) — [Cloudflare](https://blog.cloudflare.com/do-the-chacha-better-mobile-performance-with-cryptography/). Where AES hardware exists, AES-GCM beats ChaCha by 24-236% (Graviton 3, Apple) — [Vardanian 2025](https://ashvardanian.com/posts/chacha-vs-aes-2025/)
- An old Raspberry Pi 3 B+ (A53) BoringSSL figure shows AES-128-GCM seal at only 19.3 MB/s at 8 KiB. The Pi 3's BCM2837 lacks the Crypto Extensions, which shows what the software fallback looks like — [search summary of SUPERCOP/BoringSSL results](https://bench.cr.yp.to/web-impl/aarch64-pi3bplus-crypto_aead-aes128gcmv1.html) [measured; the CE-absence explanation is general knowledge]
- Arm's aarch64cryptolib targets Cortex-A53/A55 as "LITTLE" cores for AES-GCM and requires the Armv8 Crypto Extensions — [aarch64cryptolib](https://awesome.ecosyste.ms/projects/github.com%2Farm-software%2Faarch64cryptolib)
- Conscrypt's engine-based socket core "borrowed liberally" from Netty/netty-tcnative and is claimed to perform on par with Netty. Old JMH results between the FD socket and the engine socket are mixed (for example, 4096 B no-channel: 1.04 B vs 0.999 B ops/s; 512 B with channel: 242 M vs 285 M). The engine lazily creates a direct buffer for JNI calls — [Conscrypt commit 7b60118](https://android.googlesource.com/platform/external/conscrypt/+/7b60118b) [measured, old, units as reported]
- Conscrypt wraps BoringSSL and ships benchmark code, but I found no published SSLSocket MB/s figure for any phone — [AOSP Conscrypt](https://source.android.com/docs/core/ota/modular-system/conscrypt), [Conscrypt benchmark-android](https://android.googlesource.com/platform/external/conscrypt/+/852abb91e93b0b8aec7e7f8e2f9f39a5be97c73f/benchmark-android/)
- wolfSSL TLS 1.3 throughput study: write plaintext just under the 16,384-byte max record per call for the best AES-GCM throughput — [wolfSSL](https://www.wolfssl.com/?p=30867)
- kTLS is a TCP upper-layer protocol that handles only symmetric record crypto after a userspace handshake. Its documentation is present in Android's kernel tree — [kernel.org TLS](https://docs.kernel.org/7.0/networking/tls.html), [Android kernel/common tls.rst](https://android.googlesource.com/kernel/common/+/b44e46bb047d1/Documentation/networking/tls.rst). I found no source saying Conscrypt or BoringSSL-on-Android uses kTLS (search returned nothing) [gap, see below]
- .NET: an SslStream benchmark moved 32 MiB in 32.08 ms, which is about 1 GB/s (laptop i5, .NET Core era, cipher not stated) — [rzikm, QUIC in .NET](https://rzikm.github.io/quic-in-net-road-to-stability) [measured; MB/s is my arithmetic]
- LocalSend user report: Android->PC about 6 MB/s with encryption vs about 75 MB/s without. The thread says transfers are not on a separate thread yet, and speed rose to 21 MB/s while the user scrolled the UI — [LocalSend #1321](https://github.com/localsend/localsend/issues/1321) [claim]. The README lists "Speed too slow when receiving on Android" as a known issue and suggests disabling encryption — [LocalSend README](https://github.com/localsend/localsend)

### Inferences
- **Cost at target speed [estimate]:** on an A53-class little core, AES-GCM is about 2 ms/MB, so 150 MB/s needs about 30% of one little core. On A76/A78/X-class big cores (Dimensity, Exynos 1380, Tensor) the same AES-NI-class path is multi-GB/s, so it needs under 10%. Decrypt on the receiver costs the same. TLS is not the limit at 85-150 MB/s on any phone with `aes` in /proc/cpuinfo. Snapdragon 662, Exynos 1380, Dimensity 7xxx/8xxx/9xxx and all Tensor chips are ARMv8.0+ cores with Crypto Extensions; check `/proc/cpuinfo` at runtime rather than assume.
- **LocalSend's 6 vs 75 MB/s gap is not raw crypto cost.** BoringSSL on any Crypto-Extensions core is two orders of magnitude faster. The cause is the encryption path running inline on the UI/isolate thread plus Dart/HTTP stack copies. That supports the "separate thread per stage" rule rather than "drop TLS".
- **SSLSocket overheads to control:** (1) write 64 KiB-1 MiB per `write()` call so Conscrypt fills full 16 KiB records and pays JNI once per call. (2) Do not wrap SSLSocket's OutputStream in a small BufferedOutputStream (8 KiB default would split into 8 KiB records). (3) Read with a 64 KiB+ buffer on the receiver. (4) Keep one TLS writer thread per connection. TLS 1.3 record overhead is about 22 B per 16 KiB (0.13%).
- **Bigger records:** TLS 1.3 caps plaintext at 16 KiB. The record_size_limit extension can only shrink records, so larger records are not an option. The cap is not a problem at 1 GB/s-class crypto.
- **kTLS:** not reachable from an app through Conscrypt (no evidence of support). Even if it were, it saves one user-kernel copy (about 1-2 ms/MB on a little core [estimate]), which matters little at 150 MB/s.
- **Raw AEAD over plain sockets** (for example AES-GCM framing on a `SocketChannel` with `FileChannel` reads into direct buffers) could remove the SSLSocket stream copy and allow `writev`-style gathering. The expected gain is about 5-10% CPU on a little core [estimate], at the cost of handshake, key schedule and replay safety you would have to build and audit yourself. Not worth it before profiling shows SSLSocket at more than 30% of a core.
- **Windows:** SslStream (SChannel, AES-NI) at about 1 GB/s per connection is about 7x above 150 MB/s, so it is not a limit. Use 64 KiB-1 MiB `WriteAsync` calls and `Memory<byte>` to avoid copies.

### Gaps
- No published Conscrypt SSLSocket MB/s on a real phone (Snapdragon 662, Exynos 1380, Dimensity, Tensor). No per-core single-thread AES-GCM figure for A55/A78/X-series from a trustworthy source. Phoronix figures are unlabelled for thread count.
- I could not confirm whether any Android kernel enables CONFIG_TLS, or whether BoringSSL/Conscrypt on Android can use kTLS.
- Microbenchmark to close the main gap [estimate]: on each phone, time `Cipher.getInstance("AES/GCM/NoPadding")` and an SSLSocket loopback pair moving 1 GiB at 1 MiB writes, pinned to little vs big cores.

---

## 2. TCP over Wi-Fi: buffers, Nagle, parallel streams, congestion control, A-MPDU

### Takeaway
Android autotuning already allows 6.7-8 MiB send buffers on the owner's phones, and Windows autotuning is on by default. Socket buffers are therefore not the limit at 150 MB/s with Wi-Fi RTTs of 1-5 ms; the bandwidth-delay product is only about 0.15-0.75 MB. Single-flow loss to PHY comes from ACK airtime, A-MPDU size and CUBIC reacting to wireless loss. Parallel streams (2, at most 4) help mostly on Wi-Fi Direct/P2P links, by about 0-25%. BBR is not selectable on stock phones.

### Cited Findings
- Redmi (kernel 4.19): `tcp_wmem = 262144 524288 6710886`, `tcp_rmem = 524288 1048576 8808040`, `cubic`, available `reno cubic`. Samsung M35 (5.15): `tcp_wmem = 2097152 4194304 8388608`, `tcp_rmem = 2097152 4194304 16777216`, `cubic` [measured, owner] — [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md)
- Google raised the Pixel (gs201) TCP wmem max to allow high TX throughput over Wi-Fi. Its test note says Wi-Fi TCP throughput reached 700 Mbps in HE80 with the default window — [AOSP gs201 commit fda5286d](https://android.googlesource.com/device/google/gs201/+/fda5286d)
- Android sets per-network buffer triples via `net.tcp.buffersize.*` properties (six values: read min/init/max, write min/init/max) — [/e/OS system_core commit](https://gitlab.e.foundation/e/os/android_system_core/-/commit/5be1f622addbe10e60144b420d5255f40535577a)
- The Linux `tcp_rmem`/`tcp_wmem` triples bound autotuning, and `rmem_max`/`wmem_max` cap explicit `setsockopt` values — [Red Hat RHEL 10 tuning guide](https://docs.redhat.com/en/documentation/red_hat_enterprise_linux/10/html/network_troubleshooting_and_performance_tuning/tuning-tcp-connections-for-high-throughput)
- Android default congestion control is CUBIC. GKI builds BBR but keeps CUBIC as the default — [Stony Brook IMC'22](https://www3.cs.stonybrook.edu/~anshul/imc22_bbr.pdf), [AOSP GKI commit](https://android.googlesource.com/kernel/common/+/28b9d508133cb40052bd633b00ec9ee9e3343d3e%5E%21/)
- Stock-Android Wi-Fi Direct (SMUFF, NSDI'24): 655 Mbps line rate, CUBIC TCP only 442 Mbps (67%). Their buffer orchestration reached 94.7% of practical line rate — [USENIX NSDI'24](https://www.usenix.org/conference/nsdi24/presentation/wang-chengke) [measured, one testbed]
- TACK (SIGCOMM'20) cut ACKs by more than 90% and raised WLAN goodput by up to 28%, so ACK airtime is a real single-flow tax — [par.nsf.gov 10186617](https://par.nsf.gov/servlets/purl/10186617)
- A-MSDU/A-MPDU aggregation gave more than 3x throughput in a TU Delft study. CWNP estimates a 5x+ drop without aggregation — [TU Delft](https://repository.tudelft.nl/file/File_00a2340b-07e6-424b-908b-7030bc6b41ad?preview=1), [CWNP](https://cwnp.com/the-wise-article-series-wi-fi-subtleties-explained-parameters-that-matter)
- Wi-Fi single vs multiple iperf3 streams: about 300 vs 600-700 Mbps in one report (wired 900 either way) — [HPE Airheads](https://airheads.hpe.com/discussion/wifi-tcp-iperf-throughput-1-stream-vs-multiple-streams-with-very-different-throughput) [claim]
- Sustained Wi-Fi TCP goodput is about 65-70% of PHY in ideal conditions (peak 80%) and 33-50% typically — [Meter](https://d.meter.com/resources/wifi-throughput-expectations-and-limitations) [claim, vendor]
- Our own 2026-11-29 run: raw UDP 42.1 MB/s (78% of 433 Mbps) vs FastShare 31-37.5 MB/s on the same pair. FastShare with extra streams peaked at 39.3 [measured, owner] — [link_ceiling_measured_2026-11-29.md](../Android%205GHz%20send%20speed/link_ceiling_measured_2026-11-29.md)

### Inferences
- **The 85-150 MB/s target needs the radio first [estimate].** 85 MB/s TCP needs about 1.05-1.3 Gbps PHY at 65-80% efficiency: 2x2 HE80 (1201 Mbps) at its best, or 2x2 160 MHz (1733/2402 Mbps). 150 MB/s needs 2x2 HE160 (2402 Mbps) or Wi-Fi 7. No software change gets a 1x1 433 Mbps phone above about 43 MB/s.
- **Buffers:** BDP at 150 MB/s with 3 ms RTT is about 0.45 MB, well under the 6.7-8 MiB autotune max. Do not call `setSendBufferSize`/`setReceiveBufferSize` on Android: it disables autotuning and is capped by `wmem_max`. If you must, use 4 MiB and read it back. On Windows, leave `ReceiveBufferSize` unset and check `netsh int tcp show global` for `autotuninglevel=normal`.
- **Nagle:** set `TCP_NODELAY` (`socket.tcpNoDelay = true`; `Socket.NoDelay = true`). With 1 MiB writes it has no bulk effect but removes up to 40 ms stalls on control frames and the last chunk.
- **Keep the send queue full:** any pipeline stall (serial hash, disk wait, per-chunk ACK wait) lets the driver send small A-MPDUs and lowers MAC efficiency. Overlapping stages raises radio efficiency, not just CPU headroom. This is the main reason the app-to-raw gap (31-37 vs 42 MB/s) exists.
- **Per-chunk application ACKs** cost one RTT per chunk unless there is a window. Use a credit window of at least 8-16 MiB in flight, or no per-chunk ACK at all (cumulative ACK every 32-64 MiB).
- **Parallel streams:** worth 2 streams on P2P/Wi-Fi Direct links, where CUBIC under-fills (SMUFF 67%). On a clean infrastructure 5 GHz link expect 0-5%. Above 4 streams there is no gain, plus more contention and RAM. Each stream needs its own TLS session and writer thread, which also spreads crypto over cores (a small plus on little-core phones).
- **BBR:** not available to apps (`tcp_available_congestion_control` lacks it, and `TCP_CONGESTION` only picks allowed algorithms).

### Gaps
- No controlled Android measurement of 1/2/4 TCP streams on 2x2 HE80/HE160 links. No measurement of A-MPDU sizes during our transfers (needs root/driver logs).
- I did not verify the exact `net.tcp.buffersize.wifi` defaults on current stock Android; only device-specific values were found.

---

## 3. Storage: MediaStore / scoped storage vs app-private, FUSE and passthrough, fsync, fallocate

### Takeaway
Sequential 1 MiB writes through MediaStore/FUSE are fast enough on UFS phones: 179 MB/s with fsync and 450-860 MB/s cached on the Redmi, even without passthrough. FUSE passthrough applies only to devices that launched on Android 12+ with an android12-5.4/5.10+ kernel. The real storage risks at 85-150 MB/s are eMMC phones (about 100-200 MB/s sequential write), per-chunk fsync, per-file MediaStore publish costs, and thermal/low-free-space slowdowns. Write once, fsync at most once per file, preallocate, and keep MediaStore work off the critical path.

### Cited Findings
- Android 12 FUSE passthrough lets the FUSE daemon hand the kernel a lower-filesystem file reference at open, so later read/write (including read_iter/write_iter and mmap) skip the daemon until close. Supported in android12-5.4, android12-5.10 and later. Devices that upgraded from Android 11 to 12 cannot support it (frozen kernels). Enabled by `persist.sys.fuse.passthrough.enable=true`, and logcat shows "Using FUSE passthrough" — [AOSP FUSE passthrough](https://source.android.com/docs/core/storage/fuse-passthrough)
- AOSP: FUSE "might see reduced bandwidth" vs direct access, "especially with random read operations". The regressions are most visible on mid/low-end devices — [AOSP FUSE passthrough](https://source.android.com/docs/core/storage/fuse-passthrough)
- Google's tuned Pixel 2 test: sequential FUSE read about equal to direct, sequential write slightly slower, random I/O up to about 2x slower — [AOSP scoped storage](https://source.android.com/devices/storage/scoped) (via [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md))
- Redmi (Android 12 upgraded from 11, kernel 4.19, so no passthrough, UFS), dd 256 MiB: `/data/local/tmp` 442 MB/s, or 194 MB/s with fsync. `/sdcard/Download` (FUSE) 512 MB/s, or 179 MB/s with fsync. `/sdcard` by block size, 128 MiB: 4 KiB 447, 64 KiB 865, 256 KiB 700, 1 MiB 626 MB/s. Samsung M35 (Android 17, kernel 5.15, UFS 2.2): 4 KiB 245, 64 KiB 481, 256 KiB 531, 1 MiB 462 MB/s [measured, owner, page-cache dominated] — [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md)
- Storage class figures: eMMC 5.1 is rated about 250 MB/s read / 125 MB/s write. One measured average gives eMMC 5.1 200, UFS 2.1 250 and UFS 3.1 700 MB/s write. UFS 2.2 is rated up to 290-450 MB/s write, and Samsung eUFS 3.1 is rated 1200 MB/s write — [rfwireless-world](https://www.rfwireless-world.com/terminology/emmc-vs-ufs), [sogi.com.tw](https://www.sogi.com.tw/articles/flash_memory/6254668), [Lexar whitepaper](https://lexarenterprise.com/wp-content/uploads/2025/09/LE_WP_UFS-Embedded-Memory-Performance-Comparison_r2.pdf), [Samsung newsroom](https://news.samsung.com/us/samsung-begins-mass-production-of-the-fastest-storage-for-flagship-smartphones/) [claim/spec; sources disagree]
- MediaStore insert/publish measured at about 50-80 ms per item [measured, owner] — [stack_tuning.md](../Fast%20local%20file%20transfer%20methods/stack_tuning.md)
- Syncthing: per-file fsync + temp + rename + DB dominate small-file throughput. Syncthing on Android 10-11 had very slow I/O under scoped storage — [Syncthing forum fsync](https://forum.syncthing.net/t/impact-of-f-sync-on-performance/13264), [Syncthing forum Android 10](https://forum.syncthing.net/t/how-to-deal-with-abysmal-i-o-performance-on-android-10/18406/5)
- LocalSend's receive slowness on Android is tied to its SAF stream path (README links a saf_stream issue) — [LocalSend README](https://github.com/localsend/localsend) [claim]

### Inferences
- **Who can be disk-limited at 85-150 MB/s [estimate]:** UFS 3.x flagships, no (700-1200 MB/s). UFS 2.1/2.2 mid-range, only with per-chunk fsync or after the SLC cache fills on multi-GB files (sustained UFS 2.x writes past the cache can drop to about 150-250 MB/s; unmeasured). eMMC 5.1 budget phones, yes: 100-200 MB/s raw, and below 150 MB/s once FUSE + hash + fsync are added. But eMMC phones almost never have 2x2 160 MHz radios, so in practice the radio limits them first.
- **Passthrough matters little for sequential 1 MiB writes.** Our non-passthrough Redmi already does 500+ MB/s cached through FUSE. It matters for small writes (4 KiB: 447 vs 865 MB/s at 64 KiB) and for random access, which is relevant if parallel streams write at scattered offsets. Use 1 MiB positional writes, not small ones.
- **Two good receive paths:**
  - (a) MediaStore direct: insert with `IS_PENDING=1`, `openFileDescriptor(uri, "rw")`, then `FileOutputStream(fd).channel` or `Os.pwrite` at offsets. Preallocate with `Os.posix_fallocate(fd, 0, size)`. Write from a dedicated writer thread. Call one `fd.sync()` at the end (cost: 256 MiB in about 1.3 s on the Redmi), then `IS_PENDING=0`.
  - (b) App-private staging file under `getExternalFilesDir`/`filesDir` (no FUSE daemon on `/data/data`), then publish. Publishing needs a copy into MediaStore unless the destination is the same volume via rename, and on Android 11+ apps cannot rename into public collections directly, so (b) costs a full second write. Prefer (a) for big files and (b) for many small files, published in the background with 2-4 workers.
- **fsync:** never per chunk. Once per file at most, before flipping IS_PENDING, and optionally skip it for speed with a resume journal instead.
- **fallocate:** cheap and required for parallel range-split streams. A small (0-5%) sequential gain, unmeasured here.
- **Windows:** `FileStream` with a 1 MiB buffer, `FileOptions.Asynchronous | SequentialScan`, `SetLength(total)` up front, and no `WriteThrough`. NVMe/SATA SSDs are far above 150 MB/s, while HDD target folders (about 100-200 MB/s) can be the limit. Defender scans at close, so do not reopen for hashing.

### Gaps
- No measured MediaStore write throughput on an eMMC phone, on a UFS 3.1 phone, or with FUSE passthrough on vs off. No public benchmark paper quantifying Android FUSE sequential-write overhead was found (search returned only AOSP docs).
- No data on sustained-write (post-SLC-cache) speeds for UFS 2.2 phones on multi-GB files, or on thermal throttling of storage.

---

## 4. Hashing: SHA-256 with ARMv8 SHA extensions vs BLAKE3/xxHash, and whether a separate hash is needed

### Takeaway
With ARMv8 SHA2 instructions (`sha2` flag, present on both owner phones), SHA-256 via Conscrypt/BoringSSL runs at roughly 250 MB/s per A53-class little core and much faster on big cores. Our measured 700 MB/s fits that picture. On a big core, SHA-256 is not a limit at 150 MB/s if it runs on its own thread. The authenticity question has a clear answer: TLS 1.3 AEAD already authenticates every byte on the wire, so a per-file SHA-256 adds nothing for in-transit integrity. It is needed only for end-to-end file identity, resume across connections and disk-corruption checks, and those can be served by a cheaper or per-block scheme.

### Cited Findings
- A53-class SHA-256 at 16 KiB blocks, 4 threads: 8,193 Mbit/s (about 256 MB/s per core). At 1 KiB blocks it is only 868 Mbit/s, so SHA-256 throughput collapses with small update buffers [measured] — [TI SPRAD45A](https://ti.com/document-viewer/lit/html/SPRAD45A/GUID-EF9CF063-8A42-4E76-9985-24F532FF1320)
- On-device `sha256sum` of 256 MiB on the Redmi: 0.31 s user + 0.42 s sys, 1.54 s wall [measured, owner] — [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md)
- Owner app measurement: SHA-256 about 700 MB/s; receive write+hash about 250 MB/s on the Redmi [measured, brief]
- BLAKE3: I found no phone or Cortex-A NEON GB/s figure. Upstream NEON in blake3 1.4.0 implements only the 4-way parallel hash path, not single-block compress. A third-party note says the SIMD win comes from 4-chunk parallelism — [blake3 1.4.0 blake3_neon.c](https://docs.rs/crate/blake3/1.4.0/source/c/blake3_neon.c), [spg-crypto docs](https://docs.rs/spg-crypto/latest/src/spg_crypto/lib.rs.html). On Apple M4, a native Rust BLAKE3 was about 5.4x faster than BouncyCastle (relative, managed benchmark) — [CryptoHives M4 benchmarks](https://cryptohives.github.io/Foundation/packages/security/cryptography/benchmarks/macos-arm64-apple-m4/hash.html). A Raspberry Pi study claims BLAKE3 is about 14x SHA-256 at 16 KB, but citing other work and using Python — [TCSJ 2025](https://tcsj.utc.edu.vn/index.php/tcgtvt/article/download/2372/1382) [claim, weak]
- TLS records already authenticate the stream; the file hash serves resume, identity and disk checks only — [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md) [inference in an earlier note, consistent with the TLS 1.3 AEAD design]

### Inferences
- **At 150 MB/s on a little core, SHA-256 needs about 60% of a core [estimate].** On big cores (Kryo 260 Gold/A73-class and newer) it needs about 15-25%. Run the hasher on its own thread and feed it 1 MiB slices (never under 64 KiB). Conscrypt's `MessageDigest` is the default provider on Android and uses BoringSSL's SHA2-instruction path. Do not use BouncyCastle or a pure-Kotlin SHA.
- **Do you need SHA-256 at all? [inference]** For corruption in flight: no, because AEAD tags fail the record. For a malicious peer: no, because the peer is authenticated by the TLS handshake and pinning. It is still useful for (1) resume across sessions (did the partial file on disk change?), (2) verifying the disk write after the fact (rare corruption), and (3) dedupe/identity. Options in order of cost:
  1. Keep SHA-256, but hash the same buffer you write (no re-read), on a separate thread. Cost: about 0 wall time if overlapped.
  2. Per-block SHA-256 (8-16 MiB blocks) in a manifest. Same CPU, but enables parallel streams, resume at block granularity and early abort.
  3. Replace it with a non-cryptographic checksum (xxHash3/CRC32C, the latter hardware-accelerated by the `crc32` flag present on both phones) for disk/resume checks, relying on TLS for authenticity. Saves most of the hash CPU.
  4. BLAKE3 via JNI/Rust: likely faster than SHA-256 only on wide big cores with 4-way NEON, and it adds a native dependency. Unproven on phones, so not first choice.
- **Recommendation [estimate]:** keep SHA-256 (option 1+2) on mid-range and flagship phones. It is off the critical path once overlapped. Consider CRC32C/xxHash only if profiling on a little-core-only phone shows the hasher thread saturated.
- **Windows:** `IncrementalHash.CreateHash(HashAlgorithmName.SHA256)` uses CNG, with SHA-NI on recent Intel/AMD CPUs (multi-GB/s, general knowledge). Not a limit.

### Gaps
- No trustworthy BLAKE3 or xxHash3 throughput figures for Cortex-A55/A78 phones. No single-thread SHA-256 MB/s via Java `MessageDigest` on a phone big core vs little core in public sources (only our own app number).

---

## 5. What LocalSend, Warpinator, Syncthing, croc and Nearby/Quick Share do, and their measured top speeds

### Takeaway
None of the open-source peers has published controlled 85+ MB/s phone figures. Desktop tools on gigabit Ethernet reach 65-110 MB/s. Phone results are 6-75 MB/s and mostly limited by in-line encryption on one thread, SAF/FUSE receive paths and per-file overhead. Samsung/Google Quick Share over Wi-Fi Direct measures about 33-42 MB/s in informal tests. The bar for "beating" them is pipeline overlap and a good radio link, not exotic crypto.

### Cited Findings
- **LocalSend** (Flutter/Dart, HTTPS, one POST per file): Android->PC about 6 MB/s encrypted vs about 75 MB/s unencrypted, attributed to transfers not yet running on a separate thread — [LocalSend #1321](https://github.com/localsend/localsend/issues/1321). The README lists "Speed too slow" when receiving on Android (saf_stream) as a known issue, with workarounds "use 5 GHz" and "disable encryption" — [LocalSend README](https://github.com/localsend/localsend). One POST per file, no batching — [LocalSend protocol](https://github.com/localsend/protocol). Phone-to-phone 6.4 MB/s encrypted in a user report — [disroot thread](https://scribe.disroot.org/post/633392) [claims]
- **Syncthing** (Go, TLS 1.3, block-based): gigabit LAN reports range from a few MB/s to about 65-70 MB/s after fixes, about 110 MB/s at best. One user saw 300-390% CPU at 25-30 MiB/s. Per-file fsync, DB and temp+rename dominate small files — [Syncthing forum 300 GB](https://forum.syncthing.net/t/slow-lan-performance-transferring-a-single-300gb-file/2715), [LAN vs public](https://forum.syncthing.net/t/lan-vs-public-syncing/2271), [sync over LAN slow](https://forum.syncthing.net/t/sync-over-lan-is-very-slow/11889) [measured, uncontrolled]
- **croc** (Go, PAKE + AES-GCM, parallel streams via `--multi`, optional compression): one user saturated gigabit at about 107 MB/s with compression and saw about 54 MB/s in other runs. A factsheet implies about 14-20 MB/s for 100 MB on LAN — [croc #602](https://www.github.com/schollz/croc/issues/602), [Jeff Geerling comments](https://jeffgeerling.com/node/3304), [a4ltw factsheet](https://a4ltw.github.io/otg/en/factsheets/Croc.Analysis.pdf) [claims, conflicting]
- **Warpinator** (gRPC over TLS; Android port by slowscript): the README has an "Improving transfer speeds" section that starts with compression. The only throughput figure found is an unsourced "up to 100 MB/s" — [Warpinator](https://awesome.ecosyste.ms/projects/github.com%2Flinuxmint%2Fwarpinator), [positioniseverything](https://www.positioniseverything.net/warpinator-share-files-across-the-lan/) [claim, weak]
- **Quick Share / Nearby**: Galaxy S20/Note 20 moved 1.1 GB in about 26 s over Wi-Fi Direct (about 42 MB/s) — [PhoneArena](https://www.phonearena.com/news/samsung-galaxy-s20-note-20-ultra-quick-share-large-file-video-transfer_id122661). Galaxy S6->Note 9: Wi-Fi Direct 54.7 MB/s vs Quick Share about 33 MB/s — [disroot](https://scribe.disroot.org/post/633392) [measured, informal]. Vendor-style ranges (20-200 MB/s) are uncited — [MobileTrans](https://mobiletrans.wondershare.com/android-transfer/quick-share-vs-nearby-share.html) [claim]
- QUIC is a poor bulk path here: MsQuic reached about 53% of optimized TCP+TLS at 25 Gbit/s — [arXiv 2310.09423](https://arxiv.org/pdf/2310.09423) (via [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md))

### Inferences
- The fastest reported numbers (croc about 107 MB/s, Syncthing about 110 MB/s, LocalSend 75 MB/s unencrypted) all come from parallel or overlapped designs on PCs or on links where the radio is the limit. The slow ones share serialized encrypt-on-one-thread or per-file handshakes. FastShare's planned shape (reader / hasher / TLS writer threads, a 1 MiB bounded queue, 1-4 TLS connections, framed multi-file stream) already matches the techniques of the fastest tools.
- To claim "faster than Quick Share" credibly, compare on the same phone pair and link. Quick Share's informal 33-42 MB/s is in the same range as our 31-37.5 MB/s on 433 Mbps radios, and both are capped by the radio.

### Gaps
- No controlled, same-hardware benchmark of LocalSend vs Warpinator vs Quick Share vs Syncthing on a 2x2 Wi-Fi 6 phone. No published Nearby Connections (BANDWIDTH_HIGH, Wi-Fi Direct/hotspot medium) MB/s from Google.

---

## Cross-stage summary for the report writer (all [estimate] unless marked)

| Stage | Little core (A53/A55) | Big core (A76-X4) | Windows | Limit at 150 MB/s? | Fix |
|---|---|---|---|---|---|
| Read (FileChannel from SAF/MediaStore fd) | 500 MB/s [measured, owner] | 1+ GB/s | NVMe GB/s | No | reader thread, 1 MiB direct buffers, read-ahead |
| TLS AES-GCM (Conscrypt / SslStream) | about 0.4-0.5 GB/s/core [measured, TI] | multi-GB/s | about 1 GB/s/conn [measured, rzikm] | No, if on its own thread | 64 KiB-1 MiB writes, no small BufferedOutputStream, 1 writer thread per conn |
| TCP / Wi-Fi | — | — | — | **Yes: the radio** (needs >= 2x2 HE80/160) | NODELAY, autotune, deep in-flight window, 2 streams on P2P |
| Write (MediaStore/FUSE) | UFS: 179-860 MB/s [measured, owner]; eMMC about 100-200 | UFS 3.1: about 700-1200 | SSD GB/s; HDD 100-200 | Only on eMMC or with per-chunk fsync | writer thread, fallocate, 1 MiB pwrite, one fsync at end |
| SHA-256 | about 256 MB/s/core [measured, TI]; app 700 MB/s [measured, owner] | 1+ GB/s | GB/s (SHA-NI) | Borderline on little cores only | own thread, hash the write buffer, per-block manifest, or CRC32C |
| Serialized (all on one thread) | 1/(sum of costs) ≈ 60-100 MB/s on a little core | about 250+ MB/s | — | **Yes on mid-range** | overlap all stages with a bounded queue |
