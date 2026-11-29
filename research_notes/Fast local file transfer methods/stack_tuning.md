# Tuning the software stack (TLS/TCP/disk/hash) of a LAN file-transfer app on Android and Windows

Scope note: ~20 searches/fetches. Primary measurements for Conscrypt, SslStream, MediaStore insert cost and Defender-on-copy were NOT found; those are flagged as gaps. "Rule of thumb" items are labelled. Project baseline from the brief: 40 MB phone->PC = 20 MB/s (160 Mbit/s); read 61 ms, network 1975 ms, hash 32 ms of 2072 ms.

## Where is the 20 MB/s bottleneck? (framing, read first)

### Takeaway
Of 2072 ms, 95% is "network" (1975 ms). Hash is 1.5%, read 3%. TLS/chunk/hash tuning cannot give more than a few percent here; the ceiling is the Wi-Fi link or the socket/CPU path while sending, so measure raw TCP first. Phone-class 2x2 Wi-Fi 6 at 80 MHz should reach about 700-930 Mbit/s (88-116 MB/s), i.e. 4-5x the measured 20 MB/s.

### Cited Findings
- Lab baseline: two-stream phone to four-stream router, Wi-Fi 6, 80 MHz, 5 ft: about 931 Mbit/s down / 918 Mbit/s up (protocol not stated in snippet) — [IFIP Networking 2024](https://dl.ifip.org/db/conf/networking/networking2024/1571003562.pdf)
- Anecdotal 2x2 80 MHz phone TCP: 650-900 Mbit/s (iPhone, personal blog); upper 700s to low 800s Mbit/s (iPhone 13 Pro, OpenWrt forum) — [tymscar](https://blog.tymscar.com/posts/wifi7speedhunt/), [OpenWrt forum](https://forum.openwrt.org/t/belkin-rt3200-linksys-e8450-wifi-ax-discussion/94302?page=337)
- Rule of thumb: TCP goodput about 0.65 x PHY rate (e.g. ~780 Mbit/s from a 1.2 Gbit/s link) — [Cisco](https://bxin.cisco.com/c/en/us/support/docs/wireless-mobility/wireless-lan-wlan/212892-802-11ac-wireless-throughput-testing-and.html)
- LocalSend users report 6 MB/s with encryption on, rising to 21 MB/s when the user scrolled the UI list (single anecdote; suggests UI/main-thread/CPU-governor effects on transfer loops) — [LocalSend issue](https://fr.github.com/localsend/localsend/issues/1300)
- Unmanaged FIFO queues on home routers hurt BBR/cubic behavior on Wi-Fi 6; router matters — [arXiv 2512.18259](https://arxiv.org/html/2512.18259v1)

### Inferences
- 160 Mbit/s is typical of a 2.4 GHz link, 20/40 MHz 5 GHz, a poor RSSI/MCS, a phone in power-save/low-latency-mode mismatch, a congested/router-bridged path (PC on Wi-Fi too, so airtime is spent twice), or a CPU-bound Java send loop. Because crypto at the ARMv8 level is multi-hundred MB/s per core (see TLS section), a CPU limit from TLS alone is unlikely on a modern phone, but a limit from small writes/GC/one slow core is possible.
- Action 1 (cheap, decisive): run iperf3 (Termux or an iperf app) phone->PC on the same router, 1 and 4 streams, `-w 4M`. If iperf3 also gives ~160-200 Mbit/s the stack is already at the link limit and only radio-level changes (5 GHz 80 MHz, PC on Ethernet, Wi-Fi Direct/hotspot) help. If iperf3 gives 500+ Mbit/s, the app has a 3-5x software loss and sections below apply. Also log per-chunk write() time and CPU per thread.
- Make sure the phone holds `WifiManager.WifiLock` (WIFI_MODE_FULL_HIGH_PERF / LOW_LATENCY) and a partial WakeLock during transfer (rule of thumb; not benchmarked here).

### Gaps
- No iperf numbers for the user's actual phone/router; no Android-specific controlled study of phone Wi-Fi TCP ceilings was found.

## TLS cost: AES-GCM vs ChaCha20, Conscrypt/SslStream limits, record size, TLS1.3, resumption

### Takeaway
On any phone with ARMv8 Crypto Extensions and any x86 PC with AES-NI, AES-GCM beats ChaCha20-Poly1305 (1.5-3x); either way single-core throughput is 0.3-5 GB/s native, far above 100 MB/s Wi-Fi, so TLS is not the bottleneck unless the stack uses a slow path. Do not drop encryption or invent a weaker cipher; pin TLS 1.3 with AES-128/256-GCM preferred and keep the pipeline so crypto, disk and socket overlap.

### Cited Findings
- Single-core AEAD throughput (ring crate/BoringSSL kernels, MB/s, range = ~100 B to ~1 KB messages; large buffers are higher). AES-256-GCM encrypt vs ChaCha20 encrypt: Graviton 2 (ARMv8.2) 292-1065 vs 168-503; Graviton 3 470-1926 vs 249-778; Graviton 4 563-2436 vs 280-895; Apple M2 Pro 661-3131 vs 327-1088; Ice Lake 577-2617 vs 396-1158; Zen 4 652-3040 vs 456-1410; Zen 5 862-3731 vs 467-1580. AES speedup 24% to 236% — [Vardanian 2025](https://ashvardanian.com/posts/chacha-vs-aes-2025/). Server/Apple cores, not phone SoCs; phone big cores (Cortex-X/A7xx) are in the Graviton 2-3 class (inference).
- Older data when phones lacked AES instructions: Snapdragon S4 Pro AES-GCM 41.5 MB/s vs ChaCha20-Poly1305 130.9 MB/s; OMAP4460 24.1 vs 75.3 MB/s (2014). That is why ChaCha exists for mobile — [Network World summary of Google data](https://www.networkworld.com/article/925334/byod-google-speeds-up-encrypted-web-communications-in-chrome-on-android.html), [Cloudflare](https://blog.cloudflare.com/do-the-chacha-better-mobile-performance-with-cryptography/)
- Conscrypt exposes AES/GCM and ChaCha20/Poly1305 and ships Android benchmark code, but I found no published Conscrypt throughput results — [Conscrypt CAPABILITIES](https://android.googlesource.com/platform/external/conscrypt/+/79117043/CAPABILITIES.md), [benchmark-android](https://android.googlesource.com/platform/external/conscrypt/+/852abb91e93b0b8aec7e7f8e2f9f39a5be97c73f/benchmark-android/)
- Binding/stack quality matters: Rust bindings of several crypto libs ran 3x slower than the ring kernels — [Vardanian 2025](https://ashvardanian.com/posts/chacha-vs-aes-2025/); an old OpenJDK thread saw AES-GCM over SSL at ~5 MiB/s vs ~100 MiB/s for CBC (JDK 7 era, no intrinsic) — [OpenJDK net-dev](https://mail.openjdk.org:443/pipermail/net-dev/2014-January/008195.html)
- wolfSSL TLS 1.3 throughput guidance: send plaintext just under the maximum record size (16384 bytes default) per application-data write for best AES-GCM throughput — [wolfSSL](https://www.wolfssl.com/?p=30867)
- .NET Framework SslStream relies on the Windows SChannel for ciphers/crypto (and .NET on Windows still uses SChannel); no SslStream Gbps benchmark found — [Microsoft Q&A](https://learn.microsoft.com/en-us/answers/questions/1303812/does-net-4-x-support-tls-ciphers-outside-of-schann); .NET 10 networking post exists (not readable in this session) — [devblogs](https://devblogs.microsoft.com/dotnet/dotnet-10-networking-improvements/)
- QUIC stacks encrypt per packet and trail TCP+TLS at high rates: MsQuic reached ~53% of an optimized TCP+TLS (TCPLS) on 25 Gbit/s NICs; open-source QUIC did not match TCP+TLS at 10 Gbit/s; up to 45% reduction vs TCP+TLS+HTTP/2 — [par.nsf.gov 10637806](https://par.nsf.gov//servlets/purl/10637806), [arXiv 2310.09423](https://arxiv.org/pdf/2310.09423)

### Inferences (rules of thumb, not measured on target)
- Required crypto rate for 1 Gbit/s Wi-Fi is 125 MB/s, about 5-30% of one big core for AES-GCM at >1 GB/s with intrinsics; for the 20 MB/s case it is <3% CPU. Even a pessimistic Conscrypt at 300 MB/s is not the limit. Verify with a 5-line Conscrypt microbenchmark: encrypt a 1 MiB buffer with `AES/GCM/NoPadding` 200 times and report MB/s on the target phone.
- Cipher choice: prefer TLS_AES_128_GCM_SHA256 (fastest, enough security) then AES_256_GCM; keep ChaCha as fallback for old phones lacking AES (rare Android 12+). Jdk/Conscrypt on Android orders ciphers by hardware support automatically; do not force ChaCha.
- Record size: TLS records are max 16 KiB plaintext. A 1 MiB write is split into 64 records; per-record overhead (~22 B for TLS1.3 = 0.13%) is negligible. Keep application writes >=64 KiB (so the stack fills 16 KiB records and avoids small-packet tail records); chunk size above 256 KiB brings no gain. 1 MiB chunks are fine for pipelining; smaller (256 KiB) reduces latency to first byte and hash/disk pipeline stalls.
- TLS 1.3 vs 1.2: handshake 1-RTT vs 2-RTT; on LAN RTT ~2-5 ms that is <10 ms saved. Session resumption saves a few ms plus signature CPU (ECDSA P-256 sign ~0.1-1 ms; RSA-2048 sign ~1-3 ms on phone, rule of thumb). Worth it only for many short connections (many-file mode with per-file connections, or the reconnect-after-prompt flow). Prefer one long-lived connection or 2-4 reused ones over resumption.
- Skipping encryption for bulk data: don't. Safe-ish middle path: keep TLS but use AES-128-GCM; confidentiality of LAN traffic is the product's core. A custom faster cipher would be slower than AES-GCM on hardware anyway (table above).
- One TLS stream is CPU-limited to one core; the data above shows that limit (>=300-1000 MB/s per core) is ~3-10x above Wi-Fi 6 ceiling, so parallel connections are not needed for crypto.
- QUIC: no gain on LAN; skip (see TCP section).

### Gaps
- No Conscrypt-on-Android, no SslStream/SChannel Gbit/s benchmarks, no phone-SoC AEAD tables for Snapdragon 8-series/Tensor; run own microbenchmarks.
- Did not verify whether Android 12-17 Conscrypt negotiates TLS 1.3 by default for SSLSocket (believed yes since Android 10; not sourced here).

## TCP: buffers, autotuning, congestion control, parallel streams, Wi-Fi Direct, QUIC

### Takeaway
On LAN the bandwidth-delay product is tiny (e.g. 1 Gbit/s x 5 ms = 625 KB; Wi-Fi bufferbloat can push RTT to 20-50 ms -> 2.5-6 MB), so 1-4 MiB buffers are enough and fixed SO_RCVBUF may even disable Windows autotuning. Android uses CUBIC (BBR compiled but not default); a single stream is usually enough if the link is clean, and parallel streams give gains mainly where loss/collisions make single-flow CUBIC under-fill the link.

### Cited Findings
- Android default congestion control is CUBIC, same as upstream Linux; BBR is not deployed on Android; GKI enabled CONFIG_TCP_CONG_BBR but keeps CUBIC default — [Stony Brook IMC22 BBR paper](https://www3.cs.stonybrook.edu/~anshul/imc22_bbr.pdf), [AOSP GKI commit](https://android.googlesource.com/kernel/common/+/28b9d508133cb40052bd633b00ec9ee9e3343d3e%5E%21/). App cannot select congestion control without root on stock Android (TCP_CONGESTION sockopt allows only algorithms in `tcp_allowed_congestion_control`; inference).
- On Wi-Fi 6, losses from collisions/fading cause CUBIC to back off unnecessarily (main argument for BBR) — [arXiv 2512.18259](https://arxiv.org/html/2512.18259v1)
- Windows receive-window autotuning is on by default; levels: disabled = 64 KB fixed, normal ~16 MB, experimental ~1 GB (blog-grade source). Congestion provider default is reported as CUBIC from Windows 10 1809/Server 2019 on, but sources conflict; verify with `netsh interface tcp show global` — [oneuptime 2026](https://oneuptime.com/blog/post/2026-03-20-configure-tcp-auto-tuning-windows/view), [TechTarget](https://techtarget.com/searchwindowsserver/tip/Explore-the-Cubic-congestion-control-provider-for-Windows), [ESnet fasterdata](https://fasterdata.es.net/host-tuning/ms-windows-2/)
- Parallel streams on Wi-Fi: one forum report: 1 stream ~300 Mbit/s, multiple ~600-700 Mbit/s over Wi-Fi, wired 900 Mbit/s regardless (anecdote) — [HPE Airheads](https://airheads.hpe.com/discussion/wifi-tcp-iperf-throughput-1-stream-vs-multiple-streams-with-very-different-throughput); academic: parallel TCP helps in lossy/heterogeneous networks, too many streams reduce throughput — [arXiv 1609.01374](https://arxiv.org/pdf/1609.01374), [arXiv 1707.06826](https://arxiv.org/pdf/1707.06826)
- Wi-Fi Direct on Android: NSDI'24 SMUFF reports a Wi-Fi Direct file-transfer service reaching up to 94.7% of practical line rate (+22.6% vs baseline) after orchestrating on-device buffer management, i.e. the stock stack leaves ~20% on the table — [USENIX NSDI 24](https://www.usenix.org/conference/nsdi24/presentation/wang-chengke). A 2026 stock-Android multi-group Wi-Fi Direct study got only ~19.7 Mbit/s peak (multi-group setup; not representative) — [arXiv 2604.07889](https://arxiv.org/pdf/2604.07889)
- Nearby Connections Point-to-Point strategy prioritizes bandwidth and upgrades from BLE/BT to Wi-Fi LAN / hotspot / Wi-Fi Direct; no Mbit/s figures found — [Google strategies](https://developers.google.com/nearby/connections/strategies), [Sorbonne paper](https://hal.sorbonne-universite.fr/hal-04225102/document)

### Inferences
- Recommended values: Android sender `setSendBufferSize(2-4 MiB)` (kernel clamps to `net.core.wmem_max`, often 1-4 MiB on Android; read back `getSendBufferSize()` and log it). Windows receiver: do NOT set SO_RCVBUF if autotuning works (setting disables autotuning); if set, use 4 MiB. `TCP_NODELAY` on is fine with 64 KiB+ writes (no Nagle interaction since segments are full; matters only for the final partial write and acks/headers) - keep it on for control messages.
- Single vs multi-stream: first confirm with iperf3 -P 1 vs -P 4. Expected (rule of thumb): clean 5 GHz 80 MHz, strong RSSI -> single stream reaches 90-100% of multi; marginal link/bufferbloat -> 2 streams +10-40%, 4 streams ~+5% more, >4 no gain or worse. Implement N=2 as an opt-in range-split of a large file (each stream owns a byte range, receiver writes at offset, per-range hash) only after iperf shows >20% gain; cost is complexity and more airtime contention.
- Phone is usually limited by a single uplink PHY at low MCS; upload (phone->PC) is often slower than download on phone chipsets (rule of thumb); test both directions.
- Don't use QUIC/Nearby Connections for the LAN bulk path: no throughput advantage, MsQuic <=53% of TCP+TLS at 25G; Nearby has no published speeds and closed-source dependency.
- Wi-Fi Direct/hotspot ("direct link") removes router hop and doubles airtime efficiency vs phone->AP->PC (two Wi-Fi hops if PC is also wireless); expected 1.5-2x vs router-bridged when both ends are wireless (rule of thumb, not measured here).

### Gaps
- No controlled Android measurement of single vs parallel TCP on Wi-Fi 5/6; no measured Windows 11 default congestion provider; no measured Wi-Fi Direct vs infrastructure throughput on the same phones; Android per-OEM wmem_max unknown.

## Disk I/O: Android MediaStore/PFD/SAF, Windows FileStream/Defender/NTFS

### Takeaway
Writing through MediaStore on Android 10+ goes through MediaProvider's FUSE daemon (with passthrough from Android 12 on supported kernels) and can cost slightly more on sequential writes and up to ~2x on random IO per Google; for large files write sequentially via the ParcelFileDescriptor with 256 KiB-1 MiB buffers and no fsync until the end. Biggest disk-side win on Windows is avoiding the post-receive re-read (hash inline) and keeping Defender scan out of the critical path.

### Cited Findings
- Google test on a tuned Pixel 2: sequential reads via FUSE roughly equal to direct; FUSE slightly slows sequential writes and can make random IO up to ~2x slower — [AOSP scoped storage](https://source.android.com/devices/storage/scoped)
- FUSE passthrough (Android 12+): after open approved by MediaProvider, reads/writes go straight to the lower filesystem until close; needs android12-5.4/5.10+ kernels; delivered to upgraded devices through the MediaProvider mainline module only where kernel supports it. Legacy `/sdcard` path access is noticeably slower for I/O-heavy work — [AOSP FUSE passthrough](https://source.android.com/docs/core/storage/fuse-passthrough)
- Google suggests bulk ContentProvider APIs (bypass FUSE) or app-private external storage for performance-sensitive work — [AOSP scoped storage](https://source.android.com/devices/storage/scoped)
- Syncthing's slow-small-file experience: dominated by per-file fsync, temp file + rename, per-file DB/hash work; disabling fsync turned "a few files per second" to tens of thousands in seconds on btrfs (user reports); adding connections/hashers did not help — [Syncthing forum: fsync impact](https://forum.syncthing.net/t/impact-of-f-sync-on-performance/13264), [Sending many small files](https://forum.syncthing.net/t/sending-many-small-files-performance-problem/21072), [Slow sync on TCP LAN](https://forum.syncthing.net/t/slow-synchronization-on-a-tcp-lan-connection/22756)
- Syncthing on Android 10-11 had very slow I/O due to scoped-storage/FUSE; users said improved in Android 12 (unverified) — [Syncthing forum](https://forum.syncthing.net/t/how-to-deal-with-abysmal-i-o-performance-on-android-10/18406/5)
- Defender real-time scanning: AV-Comparatives includes Defender in file-copy performance tests, exact per-product timings not extracted — [AV-Comparatives Apr 2026](https://av-comparatives.org/tests/performance-test-april-2026/)

### Inferences (rules of thumb)
- Android large file: open once via `contentResolver.openFileDescriptor(uri,"w")`, wrap in `FileOutputStream(pfd.fileDescriptor).channel`, write with direct/heap ByteBuffer of 256 KiB-1 MiB (page-cache write ~1-2 GB/s; UFS 3.1 sequential ~1 GB/s, eMMC 5.1 ~150-250 MB/s: disk is not the limit at <=116 MB/s except on eMMC with fsync). Do not `fsync` per chunk; call `pfd.getFileDescriptor().sync()` once before clearing IS_PENDING (or skip: a lost power during pending item is recoverable). Use a writer thread with a bounded queue (e.g. 8 x 1 MiB) so socket read, hash and disk write overlap.
- Avoid double copies: no `transferTo` from SSLSocket (userspace TLS decrypts into heap anyway); `FileChannel.transferTo` to a plain socket only helps sending cleartext. Read file with `FileChannel.read` into a direct ByteBuffer then hand the same array to hash and `SSLOutputStream.write` (one copy to TLS record buffer is unavoidable).
- SAF/DocumentFile is much slower for queries (binder + cursor per child) but streaming through its PFD is the same speed; avoid `DocumentFile.listFiles`/`findFile` in hot paths. MediaStore insert ~50-80 ms/item is the user's measurement; no independent number found.
- Many small files: insert/publish cost is per-item binder + FUSE + scan, so (a) write to app-private storage, (b) publish on parallel threads (4 is reasonable; MediaProvider is a single process so expect diminishing returns beyond 4-8), (c) use `ContentResolver.bulkInsert` / batch `applyBatch` with IS_PENDING=0 for already-written files (AOSP commit notes bulk insert gave good gains but introduced bugs, so test on 12-16) — [AOSP-derived commit](https://gitlab.e.foundation/e/os/android_frameworks_base/-/commit/c8e4924b570bbbcab42e7410ce474401f035891e) — (d) show "received" in UI before publish completes and publish in the background (a foreground-service task).
- Windows receiver: `new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None, 1<<20, FileOptions.Asynchronous | FileOptions.SequentialScan)` plus `fs.SetLength(total)` preallocation (reduces NTFS fragmentation/extents; avoids tail-latency growth; known good practice, rule of thumb). Do not use `WriteThrough` (forces disk-commit per write, large slowdown). Write to `name.part` in the destination folder then `File.Move` (same-volume rename is metadata-only, O(1)); never copy across volumes at the end. Compute SHA-256 inline from the buffers just written (memory-hot), not by re-reading, which costs a second full pass (file read at 2-3 GB/s NVMe ~15-20 ms/40 MB if cached; ~0.5-2 s for multi-GB uncached).
- Defender: real-time scan triggers on file close of new files; large files scan after close and may block rename/open by other processes. Options: write into a folder the user is able to exclude (opt-in note in settings), or accept the close-time scan, but do not re-open the file for hash (extra scan/IO). Scanning cost not benchmarked here.

### Gaps
- No Android MediaStore insert latency published; no UFS/eMMC scoped-storage write benchmarks; no Defender overhead number for received 40 MB files; no verified `bulkInsert` behavior with IS_PENDING on Android 12-17.

## Hashing: SHA-256 hardware acceleration, BLAKE3/xxHash, pipelines

### Takeaway
Hash cost is already 32 ms per 40 MB (~1.2 GB/s), so keep SHA-256 (hardware accelerated on ARMv8 SHA2 extension and x86 SHA-NI) computed inline in the read/receive loop; BLAKE3 is faster on large inputs but gains no wall-clock at Wi-Fi speeds and breaks interoperability/standard tooling.

### Cited Findings
- Your measurement: 32 ms for 40 MB (≈1.25 GB/s) (brief).
- CPython issue on a laptop with SHA ext. and AVX-512: OpenSSL SHA-256 1816 MB/s vs BLAKE3 AVX2 4898 MB/s vs AVX-512 8754 MB/s (single thread) — [bugs.python.org msg415948](https://bugs.python.org/msg415948)
- BLAKE3 authors' claim ~10x faster than SHA-2 on large files compared on CPUs without SHA instructions — [InfoQ](https://www.infoq.com/news/2020/01/blake3-fast-crypto-hash)
- Hardware SHA-256 is near single-thread BLAKE3 on small buffers (<=4 KB) and BLAKE3 pulls ahead on large inputs; no ARMv8 GB/s figures found — [ndn-rs](https://quarmire.github.io/ndn-rs/wiki/deep-dive/why-blake3.html), [mojoauth](https://mojoauth.com/security-guides/sha-256-vs-blake3) (secondary)

### Inferences
- Hash only matters if it is serialized after the transfer. Hashing while streaming (current sender) costs ~1.5% of time; on a 116 MB/s link at 1.2 GB/s it uses ~10% of one core. Do the Windows receiver hash inline on the write buffer (same pass), or on a worker thread with a bounded channel of buffers, so verification finishes within ms of the last byte; eliminates the post-completion re-read.
- Since TLS (AEAD) already authenticates every record, the app-level hash only protects against disk/app bugs and gives end-to-end resume/dedup identity. For "trusted fast path", it can be computed lazily per file or per 4-16 MiB block (tree of block hashes) to allow resume and parallel range streams.
- Use `MessageDigest.getInstance("SHA-256")` via Conscrypt provider (uses BoringSSL, with ARMv8 SHA intrinsics) rather than a pure-Java impl; on .NET use `IncrementalHash`/`SHA256` (OS-backed; SHA-NI via CNG/OpenSSL where available). Update with the same 256 KiB-1 MiB buffer.
- xxHash/BLAKE3 only if profiling shows hash >5% of wall time on low-end phones (A53/A55-class cores without SHA2 ext, ~100-200 MB/s SHA-256 in software, rule of thumb) - then BLAKE3-NEON is the alternative; needs a native lib on Android.
- Sender: hash in the read thread is fine; a separate thread only if read+hash >70% of one core. Double-buffer: reader thread fills buffer N+1 (read + update hash) while sender thread encrypts/writes buffer N (2-4 buffers, bounded queue).

### Gaps
- No ARMv8 SHA-256 vs BLAKE3 GB/s on phone SoCs; no .NET IncrementalHash SHA-NI benchmark.

## Many small files, batching and what real apps do

### Takeaway
Per-file costs (round-trip ack, fsync, rename, MediaStore insert 50-80 ms) dominate; fix them by streaming all files in one framed stream with one final ack, writing privately, and publishing off the critical path on a small pool.

### Cited Findings
- LocalSend v2 protocol: one HTTP POST per file (`POST /api/localsend/v2/upload?sessionId=&fileId=&token=`), binary body; no documented batching/tar mode — [LocalSend protocol](https://github.com/localsend/protocol)
- Syncthing: per-file temp+rename+fsync+DB updates are the bottleneck for many small files; maintainers/users say extra connections do not help — [Syncthing forum](https://forum.syncthing.net/t/sending-many-small-files-performance-problem/21072), [Bulk updates](https://forum.syncthing.net/t/bulk-updates/17666)
- Google's guidance for FUSE overhead: use bulk ContentProvider APIs — [AOSP scoped storage](https://source.android.com/devices/storage/scoped)

### Inferences
- Design: a single "bundle" session: manifest (all names, sizes, optional hashes) up front, then a framed stream `[fileId,len,data]` back-to-back without per-file acks; the receiver ack is one message at the end (or windowed every 64 MiB for progress/resume). Removes N x RTT (N x ~3-10 ms on Wi-Fi) and N x TLS-layer flush. Tar is not required; length-prefixed frames give the same effect and allow parallel writers.
- Receiver (Android): write files into a private staging dir by a writer thread (fast, no FUSE), then publish with a pool (4) in the background; target = at most ~1 s of delay after transfer for 20 files, with total publishing bounded by items/4 x 60 ms (e.g. 100 files ~1.5 s). Consider grouping many small images into a user-visible folder only when finished.
- Receiver (Windows): per-file writes are cheap (~0.1-1 ms plus Defender open/close scan); no fsync; rename at end of each file.
- rsync/Nearby/KDE Connect/Warpinator details not researched (gap): rsync pipelines file lists and streams without per-file acks over a single connection (from general knowledge, unsourced).

### Gaps
- No benchmarks for LocalSend/Warpinator/KDE Connect small-file speed; no Nearby Connections small-file results.

## Latency tricks

### Takeaway
Few sourced numbers exist; the design levers are overlapping the prompt with connection setup, reusing connections, and avoiding discovery waits. Gains are measured in tens to hundreds of ms, tiny compared with transfer time for large files but significant for many-small-file or single-photo cases.

### Cited Findings
- Nearby Connections upgrades bandwidth after an initial low-bandwidth channel is established (BLE/BT then Wi-Fi), a "start small, upgrade" model with initiator-chosen medium — [DeepWiki BWU manager (secondary)](https://deepwiki.com/kidfromjupiter/nearby/3.4-bandwidth-upgrade-(bwu)-manager), [Google overview](https://developers.google.com/nearby/connections/overview)
- LocalSend uses one HTTPS server per device with a prepare-upload / accept / upload sequence — [LocalSend protocol](https://github.com/localsend/protocol)

### Inferences (unsourced design suggestions)
- Pre-connect: while the receiver user is viewing the accept prompt, the sender already opens TCP+TLS and pre-reads/hashes the first 1-4 chunks, so transfer starts as soon as "accept" arrives (saves 1 RTT + handshake ~10-50 ms, plus first-chunk read).
- Trusted (previously paired, certificate-pinned) peers: auto-accept option removes human latency (seconds), the biggest latency item by far; pinned certs already avoid CA/OCSP work.
- Keep a warm TLS connection for 30-60 s after a transfer, or use TLS 1.3 resumption tickets for repeat sends; 0-RTT early data is not worth replay risk for file metadata.
- Discovery: cache last-known IP of peer and try it in parallel with mDNS/NSD; Android NsdManager resolve can take 100s of ms to seconds; use UDP broadcast/multicast beacon or QR/IP direct as fast path.
- Keep Wi-Fi in high-performance mode (WifiLock) and a foreground service so the CPU is not throttled on screen-off; scrolling the UI sped LocalSend up 3.5x in one report, suggesting power management matters.

### Gaps
- No measured discovery latencies (mDNS/NSD) or connection-warm benefits were found.

## Prioritized actions with expected gains (synthesis of the above; estimates are rules of thumb)

### Takeaway
First measure iperf3 to decide whether software or radio is limiting; then do the cheap pipeline fixes and the small-file protocol change, which are the only software items with large measured/likely wins.

### Cited Findings
- (see sections above for sources of individual facts)

### Inferences
1. iperf3 baseline (0 code): decides everything. If link-limited (~160-200 Mbit/s), software tuning yields <5%; switch band/width, Ethernet for the PC, or Wi-Fi Direct (up to ~1.5-2x, unmeasured).
2. Windows receiver: hash inline, remove post-write re-read: saves a full file read (tens of ms per 40 MB cached; seconds for multi-GB) with no downside.
3. Bundle protocol for many small files, no per-file ack, background publish: 5-20x on 100+ small files (MediaStore 60 ms x N / 4 threads remaining off critical path; estimate).
4. Pipeline: reader -> (hash) -> TLS writer on separate threads with 2-4 x 256 KiB-1 MiB buffers; receiver reader -> writer thread. Gains 0-15% where currently serialized.
5. TLS: pin TLS 1.3, AES-128-GCM first; expect no change on current phones but protects older ones; microbenchmark Conscrypt once.
6. Buffers: 2-4 MiB send; leave Windows receive autotuning on; verify with `getsockopt`/`netsh interface tcp show global`.
7. Optional: 2 parallel range streams after iperf shows >20% gain; skip QUIC and Nearby for the LAN bulk path.

### Gaps
- Items 3 and 4 expected gains are estimates; no benchmark of the exact stack was found.
