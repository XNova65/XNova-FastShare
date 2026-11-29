# App-level throughput bottlenecks (Android <-> Windows over Wi-Fi Direct) and USB alternatives

Context: app gets ~35-37 MB/s at the app level. Raw TCP on the same Wi-Fi Direct link reaches ~77 MB/s. The stack is Java SSLSocket (Conscrypt/BoringSSL, TLS 1.2/1.3, pinned certs) on Android and .NET SslStream on Windows, with 1 MiB chunks, inline SHA-256 per file computed while writing, and MediaStore pending entries on Android. Device: Galaxy M35 (SM-M356B, Exynos 1380). Research date: Nov 2026. Fetch tooling note: the context-mode fetch tool failed (missing module), so pages were pulled with curl.

## 1. TLS cost on mobile ARM and Windows (AES-GCM vs ChaCha20, record size, SSLSocket vs SSLEngine, SslStream)

### Takeaway
Published numbers put AEAD encryption on ARMv8 crypto-extension cores at hundreds of MB/s to GB/s per core, and SslStream on x64 near 1 GB/s. That is 10x or more above 37 MB/s, so TLS crypto is very unlikely to be the main cap. Cipher choice (AES-GCM vs ChaCha20) is a second-order tweak. Per-call overhead and copies in SSLSocket matter more, and so does doing TLS, hashing and disk I/O on one thread.

### Cited Findings
- Exynos 1380 = 4x Cortex-A78 @ 2.4 GHz + 4x Cortex-A55 @ 2.0 GHz, ARMv8.2-A — [GSMArena](https://m.gsmarena.com/samsung_details_exynos_1380_chipset-news-57669.php); [Nanoreview](https://nanoreview.net/ru/soc/samsung-exynos-1380)
- CPU-Monkey lists AES, SHA1 and SHA2 ISA extensions for the Exynos 1380 (secondary spec site; no real /proc/cpuinfo dump found) — [CPU-Monkey](https://www.cpu-monkey.com/en/cpu-samsung_exynos_1380)
- BoringSSL commit adding a dedicated ChaCha20-Poly1305 for Armv8 (AArch64): seal throughput went from 329.6 to 798.3 MB/s at 8192 B (2.42x), from 331.9 to 814.9 MB/s at 16384 B, and from 285.9 to 639.4 MB/s at 1350 B. The commit page does not name the CPU — [BoringSSL commit 53a87b7](https://boringssl.googlesource.com/boringssl/+/53a87b7c59e9bac97162c89cdd05eee2b3436d8b)
- An older (circa 2016) BoringSSL commit shows ChaCha20-Poly1305 on various unspecified ARM/x86 machines at 180-717 MB/s for 8 KB records, and ~23-38 MB/s for 16-byte records. Per-record overhead dominates when records are tiny (OLDER) — [BoringSSL commit 35be688](https://boringssl.googlesource.com/boringssl/+/35be6880788d90bc2a93de5295391b001a8a6a46)
- OpenSSL 3.6 on an Apple M4 Pro (ARM64): AES-128-GCM about 10.3 GB/s at 8 KB and 10.9 GB/s at 16 KB, but only 166 MB/s at 16 B. Desktop-class core, shown here for the shape of the curve vs block size — [voluntas gist](https://gist.github.com/voluntas/fd279c7b4e71f9950cfd4a5ab90b722b)
- x86 laptops (OpenSSL 1.1.1, 2018-2020 MacBooks): AES-128-GCM about 6.5-7.0 GB/s at 8-16 KB. 2014 Haswell: about 3.1 GB/s (OLDER) — [voluntas gist](https://gist.github.com/voluntas/fd279c7b4e71f9950cfd4a5ab90b722b)
- Secondary write-up: AES-GCM is "extremely fast" on cores with AES+PMULL. ChaCha20-Poly1305 is more competitive on small cores or ones without AES. It also says to measure end-to-end because memory copies, TLS configuration and network-stack overhead can hide raw crypto gains — [macmyths](https://macmyths.com/cryptography-libraries-on-arm64/)
- .NET SslStream benchmark (Skylake i5-6300HQ laptop): a 32 MB transfer took ~32 ms over loopback (~1 GB/s). This is a personal-blog experiment by a .NET networking team member, not an official figure — [rzikm blog](https://rzikm.github.io/quic-in-net-road-to-stability)
- Conscrypt issue tracker has open/closed items on Java AES-GCM performance design (#697), on engine-based SSLSocket vs the FD-based socket (#65, #891), and on memory leaks with `setUseEngineSocketByDefault(true)` (#835). There is no published SSLSocket throughput number — [Conscrypt #697](https://github.com/google/conscrypt/issues/697); [#65](https://github.com/google/conscrypt/issues/65); [#835](https://github.com/google/conscrypt/issues/835)
- LocalSend (HTTPS by default) recommends "Disable encryption on both devices" when speed is too slow. A user measured LocalSend at 6.4 MB/s phone-to-phone with encryption, vs 54.7 MB/s for raw Wi-Fi Direct — [LocalSend README](https://github.com/localsend/localsend); [Lemmy thread](https://scribe.disroot.org/post/633392)

### Inferences
- Even taking the weakest ARM figure (~330 MB/s ChaCha20 for 8 KB records pre-2023 asm) and assuming the A78 has AES/PMULL (very likely for ARMv8.2), one core should do TLS at well over 300 MB/s. That is under ~10-25% of one core's time at 77 MB/s. TLS crypto alone does not explain halving 77 to 37 MB/s.
- TLS 1.3 / 1.2 records cap at 16 KB plaintext. The curves above show throughput plateaus at 8-16 KB, so full-size records are fine. The risk is the app making many small `write()` calls (e.g. writing headers or small slices separately), which yields small records with per-record JNI and syscall overhead. Writing 1 MiB per call to SSLSocket lets Conscrypt emit max-size records. Wrapping the SSLSocket stream in a small `BufferedOutputStream` (default 8 KB) would split writes and should be avoided or sized 64 KB+.
- Prefer AES-128-GCM (or let BoringSSL negotiate; it puts AES-GCM first when hardware AES is present). Forcing ChaCha20 on an AES-capable A78 is unlikely to help.
- The Windows side (.NET SslStream on x64 with AES-NI) is not a plausible bottleneck at 77 MB/s.

### Gaps
- No published `bssl speed` / `openssl speed` numbers specifically on Exynos 1380 / Cortex-A78 for AES-GCM. Recommend running a microbenchmark on-device: `Cipher.getInstance("AES/GCM/NoPadding")` from the Conscrypt provider over 16 KB buffers.
- No published Conscrypt SSLSocket vs SSLEngine throughput comparison on Android found.

## 2. SHA-256 hashing speed (ARMv8 SHA2 extensions, x64 SHA-NI) and pipelining

### Takeaway
Hardware SHA-256 runs at roughly 0.6 GB/s (Cortex-A53) to ~3.8 GB/s (Cortex-A78, OpenSSL). On x64 it is ~1.8 GB/s with SHA-NI. Hashing is cheap compared to 77 MB/s, but it does add latency to a serial read→hash→write loop. Moving it to its own thread (or hashing the buffer while the next network read proceeds) removes it from the critical path.

### Cited Findings
- OpenSSL 3.6 SHA256 on a Cortex-A78 board (Radxa Dragon Q6A, 1.96 GHz per the result): ~3.83 GB/s (OpenBenchmarking; block size not stated) — [OpenBenchmarking result](https://mail.openbenchmarking.org/result/2512147-NE-TESTBENCH20&export=html)
- Go sha256-simd: Cortex-A53 @ 1.2 GHz with ARMv8 SHA2 instructions ≈ 638 MB/s on 1 MB blocks — [sha256-simd fork](https://github.com/johanna-herrmann/sha256-simd-blake3)
- x64: ~500 MB/s software vs ~1.8 GB/s with SHA-NI on an i7-10700K (secondary blog, no methodology) — [codegenes](https://www.codegenes.net/blog/are-there-in-x86-any-instructions-to-accelerate-sha-sha1-2-256-512-encoding/)
- Linux kernel: interleaving two SHA-256 streams with SHA-NI gives +4% (Ice Lake server) to +38% (Sapphire/Emerald Rapids) throughput — [kernel commit bc6d6a41](https://mirrors.lzu.edu.cn/git/linux-nf/-/commit/bc6d6a4172a7fa599fe66f16e9a2c1cdc6983207)
- Conscrypt crypto primitives are backed by BoringSSL. Switching AOSP signapk to Conscrypt sped up signing 10-30% — [AOSP build commit (mirror)](https://gitlab.e.foundation/e/os/android_build/-/commit/9667b18f2300e4bf0f33d3aef51d2f48bcb6778b). AOSP's DigestBenchmark compares OpenSSL-backed vs BouncyCastle digests over 8 KB inputs — [DigestBenchmark.java](https://android.googlesource.com/platform/libcore2/+/refs/heads/main/benchmarks/regression/DigestBenchmark.java)
- LocalSend protocol supports an optional per-file `sha256` in `/prepare-upload` that the receiver may verify — [LocalSend protocol](https://raw.githubusercontent.com/localsend/protocol/main/README.md)

### Inferences
- At ≥600 MB/s, hashing 1 MiB costs ≤1.7 ms. At 77 MB/s, receiving 1 MiB takes ~13.6 ms. Hashing on its own adds ≤~12% to a serial loop, so it does not by itself halve throughput.
- Make sure `MessageDigest.getInstance("SHA-256")` resolves to the AndroidOpenSSL/Conscrypt provider (the default on Android), not BouncyCastle.
- On .NET use `IncrementalHash.CreateHash(HashAlgorithmName.SHA256)` (CNG-backed, uses SHA-NI where present) and not a managed implementation.
- The halving pattern (77 to ~37 MB/s) matches a fully serial pipeline in which network receive and the local work (hash + write/FUSE + TLS) each take about the same time per chunk: 1/(1/77 + 1/x) = 37 gives x ≈ 71 MB/s. That suggests the disk/MediaStore write path (plus hash) is what runs at ~70 MB/s. Overlapping the stages, not making any one of them faster, is the main lever. This is an inference that needs on-device timing per stage.

### Gaps
- No direct published Conscrypt `MessageDigest` SHA-256 MB/s on Android, and nothing specific to Exynos 1380.

## 3. Buffers, socket options, parallel streams, pipelining, fsync

### Takeaway
Use a producer/consumer pipeline: a network-reader thread fills a pool of ~1 MiB buffers into a bounded queue (depth 4-8), and a writer thread hashes and writes them. Leave SO_RCVBUF/SO_SNDBUF unset so kernel autotuning works, or set them large and deliberately. Avoid fsync per chunk; sync once at file end. Use parallel TCP streams only if a single stream cannot fill the link after pipelining.

### Cited Findings
- Linux kernel docs: calling `setsockopt(SO_RCVBUF)` **disables receive-buffer autotuning** for that socket, and the tcp_rmem max is then ignored. The same applies to SO_SNDBUF / tcp_wmem. Explicit values are still capped by net.core.rmem_max / wmem_max — [kernel doc patch](https://kunit.googlesource.com/linux/+/53025f5efd5a1c14fca75c479b11d97d9dd958a5%5E%21); [Eric Dumazet commit](https://lab.nexedi.com/kirr/linux/-/commit/1d1be91254bbdd189796041561fd430f7553bb88)
- AOSP framework sets per-network TCP buffers. Wi-Fi default `config_wifi_tcp_buffers` = rmem 524288 / 1048576 / 2097152 and wmem 262144 / 524288 / 1048576 (min/def/max, bytes). Ethernet = rmem max 3 MiB, wmem max 2 MiB. OEMs can override this; Samsung's values were not verified — [AOSP core/res config.xml](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/res/res/values/config.xml)
- LocalSend: the maintainer said in-transfer UI work slowed transfers because "the transfer is not running in a separate thread yet". Sending was multithreaded from v1.16.0 and receiving-side multithreading was targeted for v1.18.0. A user saw 6 MB/s jump to 21 MB/s when the UI was being scrolled (CPU frequency effect) — [LocalSend #1321](https://github.com/localsend/localsend/issues/1321); [LocalSend #491](https://github.com/localsend/localsend/issues/491)
- LocalSend's Android receive speed is a "known issue" tied to `saf_stream` (Flutter SAF bytes over method channel); an open issue asks to move to JNI for performance — [saf_stream #4](https://github.com/flutter-cavalry/saf_stream/issues/4)
- Quick Share vs raw Wi-Fi Direct (Galaxy S6 to Note 9, 1.21 GB file): raw Wi-Fi Direct 54.7 MB/s vs Quick Share ~33 MB/s (single user anecdote) — [Lemmy thread](https://scribe.disroot.org/post/633392)

### Inferences
- With rmem max 2 MiB on Wi-Fi and a sub-5 ms RTT on Wi-Fi Direct, BDP at 77 MB/s is ~0.4 MB, so autotuned defaults should suffice. Do not set small SO_RCVBUF values (e.g. 64-256 KB) from Java; that turns autotuning off. On Windows, .NET sockets autotune too, so leave them unless measured otherwise.
- TCP_NODELAY matters little for bulk 1 MiB writes. It matters for small control and ack messages in the protocol. If the app does per-chunk application-level ACKs (stop-and-wait), that alone can roughly halve throughput. Use a window of several in-flight chunks or no per-chunk ACK at all.
- Buffer sizing: 64 KB-1 MiB app reads are fine. Avoid 8 KB `BufferedInputStream` wrappers around the SSL stream. Reuse buffers (pool) to avoid GC churn of 1 MiB allocations on ART.
- Parallel TCP streams (striping one file over 2-4 SSL connections) can help when one core is the limiter (TLS + copy on one thread). Do pipelining first: it is simpler and keeps file writes sequential.
- fsync: call `FileDescriptor.sync()` / `FileChannel.force()` once at end of file, not per chunk. Per-chunk fsync on UFS can stall.

### Gaps
- No measured Android-specific data on whether Samsung One UI overrides `config_wifi_tcp_buffers` for P2P interfaces.
- No published Nearby Connections internal chunk/buffer sizes found.

## 4. Android storage write path: MediaStore/FUSE vs direct, UFS 2.2 on Galaxy M35

### Takeaway
The M35's UFS 2.2 sustains ~447 MB/s sequential write in PCMark, far above 77 MB/s, so the raw flash is not the limit (until the SLC cache fills or storage is near-full). The writer path matters: ContentResolver/MediaStore streams go through the MediaProvider FUSE daemon. Without FUSE passthrough, plain FUSE writes can drop to a fraction of native speed.

### Cited Findings
- Galaxy M35 (Exynos 1380) PCMark for Android Storage 2.0 medians: internal sequential write **447 MB/s**, sequential read 479 MB/s, random write 49 MB/s, random read 39 MB/s — [UL Benchmarks](https://benchmarks.ul.com/hardware/phone/Samsung+Galaxy+M35+review)
- M35 storage is UFS 2.2, 128/256 GB — [91mobiles](https://www.91mobiles.com/samsung-galaxy-m35-256gb-price-in-india?ty=specs); [GSMArena](https://m.gsmarena.com/samsung_galaxy_m35-13006.php)
- Android 11 made FUSE (MediaProvider daemon) the default for emulated storage. FUSE "introduces performance regressions" for external storage I/O, especially uncached/random. Android 12 added FUSE passthrough (android12-5.4/5.10+ kernels; devices launching on 12+) so that after open, reads and writes go directly to the lower FS. Upgraded-from-11 devices cannot support it — [AOSP FUSE passthrough](https://source.android.com/docs/core/storage/fuse-passthrough)
- Kernel FUSE passthrough patch benchmark (RAM block device): sequential write ~95 MiB/s plain FUSE vs 1068 MiB/s passthrough vs 1322 MiB/s native. LPC talk: FUSE can be <30% of direct-access performance — [LKML patch v12](https://lore.kernel.org/all/YBFtXqgvcXW5fFCR@google.com/T/); [LPC 2021 PDF](https://lpc.events/event/11/contributions/1048/contribution.pdf)

### Inferences
- The M35 launched on Android 14, so it should be eligible for FUSE passthrough. Passthrough is decided per open by MediaProvider, and whether it applies to a MediaStore `IS_PENDING` item opened via `openOutputStream`/`openFileDescriptor("w")` from the owning app is not documented.
- Practical mitigation: open with `contentResolver.openFileDescriptor(uri, "w")` and write via `FileOutputStream(pfd.fileDescriptor).channel` (`FileChannel`) with large (≥1 MiB) writes. Avoid `openOutputStream` wrapped in small buffers. Writing to app-specific storage (`getExternalFilesDir`) or a direct path, then a MediaStore insert/move at the end, is an alternative if the FUSE path proves slow in profiling.
- Near-full storage: UFS write speed degrades when free space is low (less SLC cache, more GC). No M35-specific numbers were found.
- Writing at 447 MB/s takes ~2.3 ms per MiB. Even at a 3x FUSE penalty that is ~7 ms vs 13.6 ms receive time per MiB at 77 MB/s, which fits the "serial pipeline" inference in section 2.

### Gaps
- No AndroBench numbers for the M35. No measured MediaStore-vs-direct-path write throughput on One UI 6/7. No data on sustained-write (SLC cache exhaustion) or near-full behaviour for the M35's UFS 2.2 part.

## 5. How LocalSend / Quick Share structure transfers

### Takeaway
LocalSend uses HTTPS (self-signed, fingerprint-pinned) with one POST upload per file and an optional SHA-256. Its public speed problems came from single-threaded Dart isolates and the Flutter SAF bridge, not from TLS math. Quick Share/Nearby uses BLE/Bluetooth discovery plus a Wi-Fi Direct/hotspot upgrade. Users report ~30-40 MB/s, below raw Wi-Fi Direct on the same phones. So this app's ~37 MB/s is already on par with Quick Share; reaching ~70 MB/s needs a better-pipelined design than those apps use.

### Cited Findings
- LocalSend protocol v2: `POST /api/localsend/v2/prepare-upload` (metadata, optional `sha256`), then `POST /api/localsend/v2/upload?sessionId&fileId&token` with the raw file body. In HTTPS mode the fingerprint is the SHA-256 of the cert — [LocalSend protocol](https://raw.githubusercontent.com/localsend/protocol/main/README.md)
- LocalSend: sending multithreaded since v1.16.0, receiving multithreading planned for v1.18.0 — [LocalSend #491](https://github.com/localsend/localsend/issues/491)
- Quick Share tests: ~33 MB/s vs 54.7 MB/s raw Wi-Fi Direct (anecdote) — [Lemmy thread](https://scribe.disroot.org/post/633392). Secondary blogs quote 20-50 MB/s — [anexplorer](https://anexplorer.io/de/transfer/share-without-internet); [Wondershare](https://mobiletrans.wondershare.com/android-transfer/quick-share-vs-nearby-share.html) (vendor blogs, low reliability). Quick Share for Windows Wi-Fi Direct coverage — [Android Authority](https://androidauthority.com/quick-share-for-windows-wifi-direct-3494451) (page content not extractable via curl; the search snippet reported ~30-40 MB/s)

### Inferences
- Neither project publishes throughput-tuning notes. The lessons that carry over: keep the transfer off the UI thread, avoid cross-runtime byte bridges, and avoid per-chunk sync points.

### Gaps
- Nearby Connections internals (payload chunk size, encryption layer, which is UKEY2 + AES) and its throughput tuning are not documented in sources found.

## 6. USB alternatives (Galaxy M35 SM-M356B)

### Takeaway
The M35's Type-C port is **USB 2.0** only. Practical USB 2.0 payload ceilings are ~30-40 MB/s, so every USB path (tethering, ADB, MTP) is at or below the current 37 MB/s Wi-Fi Direct app speed and well below the 77 MB/s link. USB is a fallback for reliability or no-radio situations, not a speed upgrade on this phone.

### Cited Findings
- Galaxy M35: USB Type-C 2.0, OTG — [GSMArena](https://m.gsmarena.com/samsung_galaxy_m35-13006.php); [DeviceBeast](https://devicebeast.com/phones/galaxy-m35)
- USB 2.0 practical ceiling: ~25-35 MB/s (vendor doc), ~40 MB/s (Mozilla wiki estimate) — [D-Robotics doc](https://d-robotics.github.io/rdk_doc/en/Advanced_development/linux_development/hardware_unit_test/test_usb); [Mozilla wiki](https://wiki.mozilla.org/Special:MobileDiff/272555)
- One user test over a USB 2.0 phone port (Redmi Note 4, Android 6, adb 1.0.40; OLDER, 2018): USB tethering 33 MB/s, `adb push` 7 MB/s, `adb reverse` TCP 5.1 MB/s. Another commenter got ~22 MB/s `adb push` on Android 7+ over USB 2.0. Android N made adb push/pull ~3x faster — [V2EX](https://www.v2ex.com/t/515462)
- ADB with USB 3: ~200 MB/s `adb push`, ~340 MB/s with experimental `ADB_BURST_MODE=1` (Google dev doc). Not applicable to the USB 2.0 M35 — [AOSP adb delayed_ack.md](https://android.googlesource.com/platform/packages/modules/adb/+/842d331f/docs/dev/delayed_ack.md)
- Tethering protocols: Pixel 6+ uses CDC-NCM; most other pre-2024 Android devices still use RNDIS. Windows 10/11 have inbox NCM drivers. NCM advantages over RNDIS are claimed but not measured in the sources found. Windows tethering anecdotes range from 25-60 Mbps to ~260 Mbps (internet-bound, not local throughput) — [Nothing community](https://nothing.community/d/57757-migrate-usb-tethering-from-rndis-to-cdc-ncm-for-native-macos-windows-support); [GL-iNet forum](https://forum.gl-inet.com/t/slow-usb-tethering-on-gl-sft1200-with-android-11-phone/66477)
- MTP: one blog example shows 45 MB/s dropping to 30 MB/s at file boundaries in batch transfers. Many small files are very slow over MTP. These are vendor/blog anecdotes — [dev.to](https://dev.to/hiyoyok/why-mtp-batch-transfers-slow-down-between-files-4m63); [AnandTech forum](https://forums.anandtech.com/threads/whats-a-fast-reliable-way-to-transfer-a-large-of-files-between-phones.2453679/post-37815574)

### Inferences
- The best USB option for this app is USB tethering. It gives an IP link, so the existing TLS/TCP protocol runs unchanged, at an expected ~25-35 MB/s. It cannot be enabled programmatically by a normal app (user toggle), and Samsung's RNDIS vs NCM choice on One UI was not verified.
- ADB forward/reverse requires developer mode and is slower (5-22 MB/s). It is not suitable for end users.
- MTP is the OS-native fallback at a similar ~30-40 MB/s ceiling, with no app control.

### Gaps
- No measured USB tethering / MTP numbers specifically for the Galaxy M35. No controlled NCM vs RNDIS benchmark on Windows. Unverified whether One UI 6/7 on the M35 uses NCM or RNDIS.
