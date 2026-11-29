# Beating Quick Share on total time (tap to finished), Android 5 GHz phones, as of 2026-11-27

Tags: **[measured]** = measured by us or by a named test (anecdotal ones say so). **[vendor claim]** = vendor, blog or forum assertion without a method. **[source code]** = constant or behaviour read in source. **[estimate]** = my arithmetic, not measured. No phone was touched and no adb command was run for this note.

Builds on, and does not repeat, [rivals_first_two_seconds.md](../Instant%20background%20transfer%20architecture/rivals_first_two_seconds.md) (discovery, upgrade order and triggers) and [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md) (radio ceilings, TCP, crypto, disk, compression).

Caveat for all google/nearby facts: files were downloaded from `main` on 2026-11-27. The Android Quick Share build inside Google Play services is closed. These facts describe the open C++ core. Flags have in-code defaults that production may override.

---

## 1. google/nearby: what does the data phase and connection setup actually do?

### Takeaway
The open-source data path is simple: 64 KiB default chunks, and one thread that reads, serializes, encrypts (AES-256-CBC + HMAC-SHA256), writes and flushes each frame before reading the next. I found no striping, no compression and no per-chunk app-level ack wait, so nothing in the open core gives Quick Share a data-phase technique that FastShare lacks, apart from not waiting for a receiver ack between files. The open sharing layer does queue attachments one at a time, advancing on the sender's own progress.

### Cited Findings
- Default max transmit packet size is **65,536 bytes**; max allowed read frame is **1,048,576 bytes** [source code], flags at lines 138-142. — [nearby_connections_feature_flags.h](https://github.com/google/nearby/blob/main/connections/implementation/flags/nearby_connections_feature_flags.h)
- The sender's chunk size is the minimum of the endpoints' `GetMaxTransmitPacketSize()`; the base channel returns that default ("if the medium never define it's chunk size"). I found no override in the `.cc` or `.h` files of the Wi-Fi LAN, Wi-Fi Direct and hotspot channels. — [outgoing_payload_manager.cc](https://github.com/google/nearby/blob/main/connections/implementation/outgoing_payload_manager.cc), [base_endpoint_channel.cc](https://github.com/google/nearby/blob/main/connections/implementation/base_endpoint_channel.cc)
- Send loop: `SendPayloadLoop` calls `DetachNextChunk` (file read), then `SendPayloadChunk`, and repeats in a `while` loop inside one task on `file_payload_executor_`, a `SingleThreadExecutor`. All FILE payloads share that executor. — [outgoing_payload_manager.cc](https://github.com/google/nearby/blob/main/connections/implementation/outgoing_payload_manager.cc)
- `BaseEndpointChannel::Write` does, in sequence: encrypt under the crypto mutex, write the 4-byte length, write the data, `Flush()`. — [base_endpoint_channel.cc, ~lines 196-245](https://github.com/google/nearby/blob/main/connections/implementation/base_endpoint_channel.cc)
- Receive loop: `EndpointManager::HandleData` reads a frame, parses/decrypts it and dispatches it; `ProcessDataPacket` calls `AttachNextChunk` (the file write) inline. — [endpoint_manager.cc](https://github.com/google/nearby/blob/main/connections/implementation/endpoint_manager.cc), [incoming_payload_manager.cc](https://github.com/google/nearby/blob/main/connections/implementation/incoming_payload_manager.cc)
- Sharing layer: `SendPayloads` calls `SendNextPayload()` once, which sends one attachment. — [outgoing_share_session.cc](https://github.com/google/nearby/blob/main/sharing/outgoing_share_session.cc)
- The service calls `SendNextPayload()` again when the current attachment's in-progress transferred bytes equal its total (around line 2515). — [nearby_sharing_service_impl.cc](https://github.com/google/nearby/blob/main/sharing/nearby_sharing_service_impl.cc)
- A received `PAYLOAD_ACK` is only logged ("safe-to-disconnect"). — [payload_manager.cc](https://github.com/google/nearby/blob/main/connections/implementation/payload_manager.cc)
- The encryption context is `securegcm::D2DConnectionContextV1`. — [endpoint_channel.h](https://github.com/google/nearby/blob/main/connections/implementation/endpoint_channel.h)
- Despite the "securegcm" name, each frame gets a sequence number, is wrapped in a `DeviceToDeviceMessage` protobuf and is signcrypted. — [d2d_connection_context_v1.cc](https://github.com/google/ukey2/blob/master/src/main/cpp/src/securegcm/d2d_connection_context_v1.cc)
- Signcryption is **AES_256_CBC with HMAC_SHA256** [source code]. — [d2d_crypto_ops.cc](https://github.com/google/ukey2/blob/master/src/main/cpp/src/securegcm/d2d_crypto_ops.cc). A reverse-engineered implementation describes the same wire format (AES-CBC, PKCS7, HMAC-SHA256). — [NearDrop PROTOCOL.md](https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md)
- Handshake is UKEY2 with `P256_SHA512`. — [encryption_runner.cc](https://github.com/google/nearby/blob/main/connections/implementation/encryption_runner.cc)
- "Multiplex" frames carry traffic "on a virtual socket"; this is multiplexing, and I found no splitting of one file across sockets. The Bluetooth multiplex flag defaults to false. — [multiplex_frames.proto](https://github.com/google/nearby/blob/main/proto/mediums/multiplex_frames.proto), [feature flags](https://github.com/google/nearby/blob/main/connections/implementation/flags/nearby_connections_feature_flags.h)
- A text search for "compress" in the data-path files I downloaded (payload managers, payload factory, endpoint manager/channel, encryption runner, flags, Wi-Fi channel/BWU files, wire-format protos) found nothing. — [connections/implementation](https://github.com/google/nearby/tree/main/connections/implementation)
- Third-party sender rquickshare reads **512 KiB** per file chunk, reading and sending in the same loop (`encrypt_and_send` per chunk). — [outbound.rs](https://github.com/Martichou/rquickshare/blob/master/core_lib/src/hdl/outbound.rs)
- Android sends `KEEP_ALIVE` every 10 s and expects the same back (reverse engineering). — [NearDrop PROTOCOL.md](https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md)
- Who hosts: the device that runs `InitiateBwuForEndpoint` hosts the upgraded medium and waits for the incoming socket (code comment); role switch exists. — [bwu_manager.cc](https://github.com/google/nearby/blob/main/connections/implementation/bwu_manager.cc). In the sharing layer the receiver calls the upgrade after Accept for payloads of at least 1,000,000 bytes. — [incoming_share_session.cc](https://github.com/google/nearby/blob/main/sharing/incoming_share_session.cc)
- The Wi-Fi Direct handler starts the group owner through the platform medium and then copies the medium's reported frequency into the credentials. — [wifi_direct_bwu_handler.cc](https://github.com/google/nearby/blob/main/connections/implementation/mediums/wifi_direct/wifi_direct_bwu_handler.cc)

### Inferences
- **Flow control** in this path is TCP backpressure on a blocking write.
- **Many files:** file N+1 is queued after the sender's own progress shows file N complete. That is a local callback hop, and I saw no wait for a receiver ack, so the gap should be much shorter than a network round trip plus receiver finalization (not measured; this is the Windows/ChromeOS sharing layer). FastShare currently waits for an ack after every file (section 4), so open-core Quick Share is structurally better for 500 photos.
- **Hosting:** in the open sharing layer the receiver normally hosts the fast link (unless role-switched). This may not hold on phone-to-phone Android or Samsung builds.
- **Crypto cost:** CBC+HMAC is a two-pass scheme. The HMAC alone is a SHA-256 pass over every byte, comparable to FastShare's whole-file SHA-256, and TLS AES-GCM plays the role of the CBC pass. FastShare does an extra SHA-256 on top of GCM on each side, so total per-byte crypto work is likely of the same order. I did not measure either and have no AES-CBC phone figure. FastShare's sender can overlap the hash with the send; the open Nearby sender cannot.
- **Do not expect a software data-rate win over Quick Share to be large.** On the same radio and medium both are probably close to link-limited. Setup time, link choice and reliability are where totals will differ. This is untested.

### Gaps
- Closed Android build: production chunk size, socket buffer sizes, thread layout, and Java-side socket options.
- How the Android platform picks the Wi-Fi Direct/hotspot frequency (the platform medium is not in what I read).
- Per-frame UKEY2/D2D CPU cost on phones: no measurement found.
- NearDrop's protocol document does not state a chunk size.

---

## 2. How fast are Quick Share and AirDrop in independent 2024-2026 measurements?

### Takeaway
**I found no controlled, independent 2024-2026 measurement of Quick Share phone-to-phone on named mid-range 1x1 or 2x2 phones, and no tap-to-first-byte measurement for either product.** Any "we beat Quick Share" statement must come from our own head-to-head runs.

### Cited Findings
- Earlier sourced numbers (details and caveats in [rivals_first_two_seconds.md](../Instant%20background%20transfer%20architecture/rivals_first_two_seconds.md) section 2): Samsung S20-era Quick Share 1.1 GB in 26 s, about 42 MB/s [measured, one outlet, old flagship] — [PhoneArena](https://www.phonearena.com/news/samsung-galaxy-s20-note-20-ultra-quick-share-large-file-video-transfer_id122661)
- Windows-Android Quick Share, 435 MB in 12 s, about 36 MB/s [measured, single reviewer; not phone-to-phone] — [Beebom](https://beebom.com/how-phone-link-file-transfer-windows-android)
- Xiaomi Share about 20 MB/s for one file and about 10 MB/s for 100 photos [vendor claim; Xiaomi's own feature, not a Quick Share test] — [Xiaomi FAQ](https://www.mi.com/global/support/faq/details/KA-717266/)
- AirDrop, M2 MacBook Air to iPhone 13, 2026, one tester: 1 ft apart 6 MB in 1 s, 1 GB video in 27 s (about 37 MB/s), 5 GB mixed folder in 1 min 59 s (about 42 MB/s). At 13 ft: 2 s, 1 min 37 s, 5 min 13 s (about 10 and 16 MB/s). The author says the 5 GB folder failed twice before succeeding, with a chair between the devices [measured, anecdotal, "approximate"; page does not make clear which distance run the failures belong to; MB/s is my division]. — [Setapp](https://setapp.com/how-to/use-airdrop-on-mac)
- AirDrop iOS 27 beta, 3.5 GB video: 41 s between two iOS 27 devices (about 85 MB/s), 2 min 11 s from iOS 27 to iOS 26 (about 27 MB/s) [measured, one YouTuber, two transfers, beta] — [Gagadget](https://gagadget.com/en/714503-apple-promised-80-faster-airdrop-in-ios-27-real-world-tests-say-69/)
- AirDrop iPhone 14 Pro Max to MacBook Pro, 28 GB in 576 s, about 49 MB/s [measured, forum] — [MacRumors](https://forums.macrumors.com/threads/file-transfer-speed-tests-between-the-iphone-14-pro-max-and-2021-16-mbp-usb-vs-airdrop.2361180)
- "Quick Share about 25 MB/s" recurs on comparison pages with no test conditions; treat as untraceable [vendor claim]. — [androidguias](https://en.androidguias.com/quick-share-vs-airdrop-quien-gana-la-batalla-real/)
- A blog lists Galaxy S26 Ultra/S25 figures (about 86 MB/s Galaxy to Galaxy, about 39 MB/s to iPhone). I saw only a search summary and could not verify the method; do not use it as a target [vendor claim]. — [basiccalc](https://basiccalc.com/blog/samsung-quickshare-benchmarks)

### Inferences
- **"Match AirDrop" is not one number.** The anecdotes span about 10 to 85 MB/s depending on distance and hardware generation. About 37-49 MB/s on older hardware is at or above the clean 1x1 80 MHz ceiling (35-43 MB/s [estimate], data_phase_throughput.md section 1). So with a 1x1 phone at one end we should not promise parity with a good AirDrop run; 85 MB/s needs a link far beyond 1x1.
- Our M35-sending 29-33 MB/s is in the same range as the older Quick Share anecdotes, but devices and conditions differ, so it is no evidence either way.

### Gaps
- Quick Share on mid-range 1x1 / 2x2 phones, including Galaxy M35 and Redmi 9 Power: nothing usable found.
- Setup time (tap to first byte) for Quick Share or AirDrop: nothing found.
- No peer-reviewed 2024-2026 comparison surfaced (limited searching; not an exhaustive literature review).
- Spatial stream count and P2P PHY rate of the M35 link are still unread (data_phase_throughput.md section 1).

---

## 3. Where is total time lost for 10 MB, 400 MB, 4 GB and 500 photos?

### Takeaway
10 MB is all setup (the router wins), 100-400 MB is decided by whether and when the direct link is used, 4 GB by the data rate, and 500 photos by the data rate plus a per-file stall that FastShare adds itself. With a reliable 3-4 s phone link the 250 MB Auto threshold is high for the M35 as sender, but once the cost of a failed link is included, the right value depends heavily on a failure rate we have not measured.

### Cited Findings
- Phone-to-phone direct link is used only when the total is at least `DIRECT_LINK_THRESHOLD` = 250 MB in Auto, or 64 MB in Direct mode; smaller sends use the router. The justifying comment says a direct link "takes 8-40 s to form and slows the router send while it forms". — [TransferController.kt lines 54-60, 1264-1275](../../app/src/main/java/com/fastshare/android/TransferController.kt)
- For a phone receiver, `deliver()` calls `sendOverPhoneLink` and returns if it handled the send; the file goes only after the join (or the hosted-link fallback). I saw no parallel router start on this path. The router-first-then-`handOff()` logic is in `sendWhileLinking`, which is reached only for non-phone receivers. — [TransferController.kt lines 1130-1196, 1270-1282](../../app/src/main/java/com/fastshare/android/TransferController.kt)
- Before the sender joins, the path may wait up to 3 s for an earlier hold/server to wind down, makes a request to the receiver, then sleeps `PHONE_JOIN_SETTLE_MILLIS` = 1,000 ms before joining. A failed join falls back to hosting the link on the sender. — [TransferController.kt lines 1471-1546, 1630](../../app/src/main/java/com/fastshare/android/TransferController.kt)
- Failure path waits: the sender's join budget is `JOIN_MILLIS` = 8,000 ms (extended by any reset time) before it falls back to hosting. — [P2pJoin.kt](../../app/src/main/java/com/fastshare/android/turbo/P2pJoin.kt), [TransferController.kt lines 1524-1542](../../app/src/main/java/com/fastshare/android/TransferController.kt)
- Hosting makes up to 5 attempts to open a group (each has its own internal waits), then invites the peer with a 5 s connect timeout and a 10 s read timeout. A link marked broken is skipped for 30 minutes. — [TransferController.kt lines 1560-1629](../../app/src/main/java/com/fastshare/android/TransferController.kt), [PhoneInviteClient.kt](../../app/src/main/java/com/fastshare/android/turbo/PhoneInviteClient.kt)
- `deliver()` calls `maybeHoldLink` (pre-forming a link at send time) only when the receiver is not a phone. — [TransferController.kt line 1223](../../app/src/main/java/com/fastshare/android/TransferController.kt)
- Owner figures supplied for this task [measured, owner]: direct link 29-33 MB/s with M35 sending, 11-15 MB/s with Redmi sending; link ready about 3-4 s after Send, 8.5 s with a retry. Router 10-16 MB/s [measured, owner] — [data_phase_throughput.md](../Instant%20background%20transfer%20architecture/data_phase_throughput.md). The router figure is not known per direction.

### Inferences
Model [estimate]: M35 sending at 31 MB/s direct, router 13 MB/s, link 3.5 s (8.5 s retry). Ignores accept time and about 0.3 s of handshake unless stated.

| Payload | Router | Direct, wait for link (retry) | Link already up | Dominant cost |
|---|---|---|---|---|
| 10 MB | about 1.1 s incl. handshake | about 4.1 s | about 0.6 s | setup |
| 200 MB | 15.4 s (current Auto choice) | 10.0 s (15.0) | 6.5 s | link choice |
| 400 MB | 31 s | 16.4 s (21.4), current | 12.9 s | link setup 21% (40% with retry) |
| 4,000 MB | 308 s | 132.5 s (137.5), current | 129 s | data rate (setup about 3%) |
| 500 photos, assumed 1,500 MB | 115 s plus per-file stall | 52 s plus 5-20 s stall | 48 s plus 5-20 s | data rate, then per-file |

- **Break-even size** for waiting: S* = L / (1/Rrouter − 1/Rdirect). With L = 3.5 s and Rdirect = 31: **about 52 MB at router 10, 78 MB at router 13, 116 MB at router 16 MB/s**. With an 8.5 s retry at router 13: about 190 MB.
- **With failure risk.** If a link attempt fails with probability p and costs T_fail before falling back to the router, waiting pays only when S > (L + p/(1-p) x T_fail) / (1/Rrouter - 1/Rdirect). From the code constants, a typical join-fails-then-invite-fails path is about 20-25 s [estimate]; the theoretical worst case with repeated group-open attempts is much longer. With T_fail = 25 s and **illustrative** p = 10%: about 93 MB at router 10, **141 MB at router 13, 208 MB at router 16**. With p = 5% at router 13: about 108 MB. This simple model ignores a failed join rescued by hosting (slower, but still direct), and the 30-minute broken-link note, which stops repeat cost only when it is set.
- **Redmi sending is different.** Direct 11-15 overlaps router 10-16, so the link may add 3.5 s for no gain (400 MB: about 34 s direct vs about 31 s at router 13). Measure router speed in that direction before changing anything. A single global threshold is wrong; keep a measured rate per peer and direction.
- **10 MB:** FastShare on a shared router has a plausible structural advantage, because the open Quick Share flow starts on BLE/Bluetooth with a UKEY2 handshake before payload moves (upgrading at 1 MB or more in the sharing layer). The closed Android build could behave differently. Prompt/accept time will swamp both unless auto-accept is equal.
- **Per-file stall (5-20 s for 500)** assumes 10-40 ms per file for ack turnaround, thread and buffer setup, file open and receiver finalization. It is not measured. MediaStore publishing of files up to 8 MiB is already off the ack path; at 50-80 ms per item over 4 threads (about 50-80 files/s if it scales linearly, not verified) it should keep up with about 10 photos/s arriving.
- **Verification** is hash-while-streaming on both sides (section 4), so there is no end-of-file re-read on a fresh transfer. Resume does re-hash the saved prefix.
- **Discovery** happens before the tap in the proposed timing, so it is outside tap-to-finished. Measure it separately as "share sheet open to target visible", because users feel it.

### Gaps
- No per-phase timing of our own for each size; the table is a model.
- No Quick Share phase timings, so the table cannot say who wins at 400 MB or 4 GB.
- Whether forming a phone-to-phone link slows a concurrent router send by an amount that matters is not quantified.

---

## 4. Which speed techniques are worth it, given what FastShare already does?

### Takeaway
The usual advice is mostly done already: large chunks, sender read/hash off the socket thread, hash while streaming, parallel small-file publishing, and Wi-Fi and wake locks. The real gaps I saw are the per-file stop-and-wait, no pre-formed or router-first path to another phone, and a single-threaded receiver loop whose cost should be read from existing logs before anyone changes it.

### Cited Findings
Already implemented (do not rebuild):
- 1 MiB chunks. — [FileChunkCodec.kt](../../app/src/main/java/com/fastshare/android/protocol/FileChunkCodec.kt)
- Sender `ReadAhead` thread reads and SHA-256 hashes into a 4 x 1 MiB pool while another thread writes to TLS; the hash goes in `fileComplete`; per-file log "Send timing: total/read/network/hash". — [LanTransferClient.kt lines 199-262, 357-423](../../app/src/main/java/com/fastshare/android/network/LanTransferClient.kt)
- Receiver hashes the chunk it just wrote, writes large files straight into a pending MediaStore item, sends files up to 8 MiB in multi-file batches to private storage and publishes them on 4 threads (1 on Android 9); log "Receive timing: network/write/hash". — [LanTransferServer.kt lines 97, 466-605](../../app/src/main/java/com/fastshare/android/network/LanTransferServer.kt), [PartialFileStore.kt](../../app/src/main/java/com/fastshare/android/network/PartialFileStore.kt)
- TLS 1.3/1.2, `tcpNoDelay`, explicit 4 MiB send and receive buffers. — [TransferTls.kt lines 118-121](../../app/src/main/java/com/fastshare/android/network/TransferTls.kt), [LanTransferServer.kt lines 275-278](../../app/src/main/java/com/fastshare/android/network/LanTransferServer.kt)
- Wi-Fi locks (low-latency and high-perf modes) and partial wake locks. — [TransferService.kt lines 139-153](../../app/src/main/java/com/fastshare/android/TransferService.kt), [LanTransferServer.kt line 234](../../app/src/main/java/com/fastshare/android/network/LanTransferServer.kt)
- Resume by per-file offsets, and hand-off between links mid-file. — [LanTransferClient.kt lines 72-90, 181-196](../../app/src/main/java/com/fastshare/android/network/LanTransferClient.kt)

- The hosted phone link asks first for the **router's current channel, which the code accepts in either 2.4 GHz or 5 GHz**, then for the 5 GHz band, then auto. If all fail, it creates a plain group with no band or channel request; a code comment says some phones (a Redmi, Android 12) refuse a configured group. The logs include the resulting frequency. — [PhoneLinkHost.kt](../../app/src/main/java/com/fastshare/android/turbo/PhoneLinkHost.kt)

Gaps visible in the code:
- After each file the sender writes `fileComplete` and **blocks reading the ack** before the next `fileStart`. — [LanTransferClient.kt lines 265-272](../../app/src/main/java/com/fastshare/android/network/LanTransferClient.kt)
- Each file gets a new `ReadAhead` (new thread, four new 1 MiB arrays) and a new `openInputStream`; there is no read-ahead across file boundaries. — [LanTransferClient.kt lines 203-221, 399-401](../../app/src/main/java/com/fastshare/android/network/LanTransferClient.kt)
- The receiver does socket read (including TLS decrypt), file write and SHA-256 **on one thread**. For files over 8 MiB, finalization (clearing `IS_PENDING`) goes through `store.finalize` before the ack. — [LanTransferServer.kt lines 531-611](../../app/src/main/java/com/fastshare/android/network/LanTransferServer.kt), [PartialFileStore.kt lines 133-166](../../app/src/main/java/com/fastshare/android/network/PartialFileStore.kt)

### Inferences
- **Correction to the earlier model.** data_phase_throughput.md section 2 estimates serial throughput as 1/(1/L + c). That assumes the link idles while the CPU works. With multi-MiB kernel socket buffers, the kernel can keep moving queued data while the app thread hashes or writes, so a serial loop is bounded nearer min(L, 1/c) unless the buffer drains (sender) or fills (receiver). With c of about 8 ms/MB, 1/c is about 125 MB/s [estimate]. So **splitting the receiver may gain only 0-10% at 30 MB/s**. It can matter more if FUSE/MediaStore writes stall for long stretches or at 60+ MB/s.
- **Redmi sending at 11-15 is unexplained.** Its sender is already pipelined, and the receiver in that test is the other phone (presumably the M35), so a slow Redmi receive loop is not the cause. Read "Send timing": if `network` is close to `total`, the socket is the limit (radio, driver, TLS encrypt, or the peer not draining; check the peer's "Receive timing"). If `network` is small, read/hash is the limit (they run in parallel with sending, so compare read+hash with total). Also compare the STA channel with the P2P group channel. A single radio serving two different channels would have to time-share, which is a hypothesis to test. **Another hypothesis:** the group is on 2.4 GHz, either because the router channel is 2.4 GHz (requested first) or because the plain-group fallback let Android choose. Read the "phone link group up on N MHz" log line and note which phone hosted. Neither is shown to be the cause. iperf3 on the same link separates radio from app.
- **Many small files:** send without waiting, consume acks on a reader thread (bounded window, for example 32 files or 64 MiB), reuse one buffer pool and reader thread, and pre-open the next file. Keep per-file hashes, so integrity and resume stay. The receiver already processes frames in order. The compatibility risk is low if gated by protocol version, but cancel, hand-off and mid-stream error handling need tests.
- **Parallel streams:** the open Quick Share core shows no striping, so 2 streams could be a real edge, but only if the radio has headroom. Gate on `iperf3 -P 2` beating `-P 1` by more than 15%.
- **Zero-copy:** not applicable through user-space TLS (data_phase_throughput.md section 5).
- **Larger TLS records:** writes are already 1 MiB. The separate 4-byte header write in `FileChunkCodec.write` probably makes one tiny extra TLS record per MiB; negligible.
- **Socket buffers:** the explicit 4 MiB setting pins buffers and, on Linux, disables autotuning for that socket (general TCP knowledge, not re-verified). A/B it; expect about 0-5%.
- **Compression:** no gain for photos, video or other already-compressed data.
- Side observation, not a speed item: `bodyOpen` in `LanTransferClient.send` is declared false and, in the file as read, never set true, so the cancel write in the `InterruptedException` handler is unreachable.

### Gaps
- No "Send timing"/"Receive timing" log values were available to me, so no bottleneck is confirmed.
- No iperf3 baseline and no channel/PHY readout for the P2P link.
- Whether trusted-device auto-accept and receiver-closed wake-up work phone-to-phone was not checked here.

---

## 5. How do we benchmark FastShare against Quick Share fairly on two phones?

### Takeaway
Time both apps from one external video that shows both screens, with the same files, positions, network state and accept policy. Run at least 5 repetitions per cell in alternating order, and record which radio path each app really used.

### Cited Findings
- Open-core upgrade preference puts Wi-Fi LAN above Wi-Fi Aware, Wi-Fi Direct and hotspot. — [medium_selector.h](https://github.com/google/nearby/blob/main/connections/medium_selector.h)
- FastShare's phone link is requested from a discovered `NearbyReceiver` over the network before the join. — [TransferController.kt lines 1517-1527](../../app/src/main/java/com/fastshare/android/TransferController.kt)
- A single-reviewer Windows test saw Quick Share start near 60-80 KB/s on Bluetooth and rise to 30-40 MB/s once a Wi-Fi link came up, so the path can change mid-transfer. — [Android Authority](https://www.androidauthority.com/quick-share-for-windows-wifi-direct-3494451)
- A logcat filter has the form `tag:priority`; tag names can be discovered from live output. I found no source documenting Quick Share's tags or log lines. — [Android logcat docs](https://developer.android.com/tools/logcat)

### Inferences
Proposed protocol (my design; commands not run or verified on these phones). **Project rule:** the agent must not use the owner's phone screens or force-stop apps, so the owner performs the taps or explicitly schedules a test session.

**Conditions** (report separately, never pool):
1. **A, shared router:** both phones on the same 5 GHz AP. Hypothesis from the open-core order: Quick Share may stay on the router. Verify it.
2. **B, no shared network:** Wi-Fi on, neither phone joined to a network. Forces a direct medium. From the code, FastShare's phone link may not work here because the request needs a reachable receiver; if so, record a failure and treat it as a feature gap.
3. **C, optional:** receiver screen off/locked with both apps not opened by the user (the core use case). Report apart from the screen-on runs.

**Controls:** both directions (M35 to Redmi, Redmi to M35); 1 m line of sight with taped positions, plus an optional 5 m set; phones flat and untouched; same AP and fixed channel; same charging state, battery above 50%, battery saver off; cool-down after multi-GB runs; note battery temperature; check free space (the Redmi was 89% full in the earlier note); keep normal background services as users would have them and write down what is running. On the M35, set Samsung's "Share with Apple devices" to one value (off is the suggested baseline) for every run, and record it with Quick Share's visibility and data-usage settings on both phones. Samsung says that option can disconnect Wi-Fi when Quick Share opens ([Samsung support](https://www.samsung.com/ae/support/mobile-devices/wi-fi-connection-is-disconnected-or-drops-when-enabled-share-with-apple-devices-option-while-using-quick-share/), read earlier only as a search summary; see also [SamMobile](https://www.sammobile.com/opinion/keeping-quick-share-airdrop-disabled-my-galaxy-phone/), an opinion piece).

**Payloads:** 10 MB single file; 400 MB single file; 4 GB single file; 500 real JPEG/HEIC photos (one fixed set; record exact bytes). Use incompressible data for single files. Delete received copies between runs. Spot-check SHA-256 on arrival.

**Accept policy:** primary comparison with zero receiver taps in both apps (Quick Share own-account devices, FastShare trusted pairing), if both support it. If either cannot, a person taps Accept in both, and report "prompt visible to Accept" separately and also subtract it.

**Timing (primary):** one external camera, 60 fps, framing both screens, started before the tap. Start from the same state: the share sheet already open and the target visible. Mark:
- T0: finger touches the target.
- T1: prompt or "incoming" appears on the receiver.
- T2: first non-zero progress.
- T3: sender shows done.
- T4: receiver shows the complete file or all 500 files saved (check what each UI's "done" means; FastShare's sender can finish before small files finish publishing).

**Headline = T4 − T0.** Also report T2 − T0 (setup), bytes / (T4 − T2) (effective data rate, including tail), and T4 − T3.
Do not use on-device screen recording for the primary numbers: the two clocks differ and the encoder loads the phones being tested.

**Logs (secondary, over USB; avoid wireless adb because it shares the radio):**
- `adb -s <serial> logcat -b all -v epoch > run.log` on both phones. On a first pilot run, search the capture for nearby/sharing/p2p tags and lines around the video's T0-T4, and only then fix the filter. Do not assume tag names.
- Record each phone's clock offset against the PC (`adb shell date +%s.%N`) before merging logs.
- FastShare's own "Phase:", "Send timing" and "Receive timing" lines give the internal split.

**Path check, sampled mid-transfer, for every app and condition:** `adb shell dumpsys wifip2p` (group, role), `adb shell dumpsys wifi` (STA frequency, link speed, RSSI), `adb shell ip addr` (which p2p/ap/wlan interfaces have addresses), and per-interface byte counters before and after (`/proc/net/dev`, if readable) to see which interface carried the payload. A USB cable and charging must be the same in all runs. Do a few runs without logging or sampling to check they do not change the timing.

**Repetitions and reporting:** at least 5 valid runs per app x size x direction x condition (10 for 10 MB, where variance in setup dominates). Use ABBA ordering (FastShare, Quick Share, Quick Share, FastShare) so drift affects both. Report median, IQR or min-max, all raw runs, failure and retry counts, medium, channel and PHY rate. A failure stays in the table with a stated timeout (for example 5 minutes, longer for 4 GB); do not drop it. Separate "cold" (first send after both phones have been idle for 10 minutes or more) from "warm" (within the link-hold window). Claim a win only if the medians differ clearly beyond the run-to-run spread.

**Suggested minimum pass:** condition A and B, both directions, 10 MB and 400 MB with 5+ runs first; add 4 GB and 500 photos after the pilot confirms timing marks and paths.

### Gaps
- Quick Share's log tags and messages on these builds: unknown.
- Whether the M35 and Redmi Quick Share versions allow zero-tap own-device receive in the same way: not checked.
- Output of the `dumpsys` and `/proc/net/dev` checks on these Android 12 and 17 builds: not verified.

---

## 6. What should we build, in what order, to win on total time?

### Takeaway
First measure with logs that already exist. Then fix when and whether the direct link is used (threshold, pre-forming, router-first), diagnose the slow Redmi-sending direction, and remove the per-file stall. Pure data-path tuning comes after these.

### Cited Findings
- Code basis for items 1-3, 5 and 7: [TransferController.kt](../../app/src/main/java/com/fastshare/android/TransferController.kt), [LanTransferClient.kt](../../app/src/main/java/com/fastshare/android/network/LanTransferClient.kt), [LanTransferServer.kt](../../app/src/main/java/com/fastshare/android/network/LanTransferServer.kt)
- Rival baseline for item 5: the open Nearby sender streams on one sequential executor. — [outgoing_payload_manager.cc](https://github.com/google/nearby/blob/main/connections/implementation/outgoing_payload_manager.cc)
- Android's low-latency Wi-Fi lock is documented as active only with the app in the foreground and the screen on, relevant to screen-off runs. — [AOSP Wi-Fi low latency](https://source.android.com/docs/core/connect/wifi-low-latency)

### Inferences
All gains are **[estimate]**, using the section 3 model. They are not additive.

| Rank | Build | Expected gain | Effort / risk |
|---|---|---|---|
| 0 | Pilot head-to-head (section 5) plus read "Phase", "Send timing", "Receive timing"; iperf3 `-P 1` and `-P 2` on the direct link; check STA vs P2P channel | No speed gain; decides items 2-8 and whether we beat Quick Share at all | Low |
| 1 | Replace the fixed 250 MB phone threshold with a per-peer, per-direction S* that includes link-up time L, both rates, the observed failure rate p and failure cost T_fail (section 3). M35 sending at router 13-16: about 80-120 MB if p = 0; about 140-210 MB at an illustrative p = 10%, T_fail = 25 s | 200 MB at router 13: 15.4 to 10.0 s (35%) if the link never fails; expected about 13.0 s (about 16%) at p = 10%; about break-even or worse at router 16. Nothing or negative if direct is no faster than router (possible for Redmi sending) | Small code change, but **not risk-free**: a failed join plus failed hosting can cost about 20-25 s or more before the router starts. Count p over real attempts first; keep the threshold high where p is unknown, unless item 4 removes the wait |
| 2 | Pre-form or hold the phone link before the tap (on share sheet open or target visible), with a short expiry; also try shortening the 1 s settle and any wind-down wait using measured join success | Up to 3-4 s per direct send (8.5 s in retry cases). 400 MB: 16.4 to 12.9 s (21%). With a warm link, direct also wins at much smaller sizes. 4 GB: about 3% | Medium. Battery; radio hopping while forming can slow router traffic; must not disturb the receiver. The settle exists because immediate joins stalled on the Redmi |
| 3 | Fix Redmi-sending 11-15 MB/s, as diagnosed by item 0 (hypotheses: hosted group on 2.4 GHz through the router-channel or plain-group path, channel mismatch, group-owner choice, CPU/TLS, driver power save, source reads) | Unknown. If it reached 26 MB/s (not shown to be possible), 400 MB would drop from about 34 to 19 s | Diagnosis low; fix unknown, could be hardware |
| 4 | Router-first plus `handOff()` for phone receivers (reuse the PC logic; skip hand-off for small remainders) | 400 MB, normal link: only about 0-1.5 s better than waiting. In the 8.5 s retry case about 3 s (21.4 to about 18.4 s). Progress starts at once, and a failed link costs far less | Medium-high. Group forming and router traffic share one radio; the code comment reports slowdown. A/B it. Item 2 gives more if it works reliably |
| 5 | Streaming multi-file protocol: no per-file ack wait, bounded ack window, one persistent reader and buffer pool, pre-open next file | 500 photos: about 5-20 s of about 53-72 s; near zero for one large file. Closes a structural gap with the open Quick Share sender | Medium. Protocol version gate; test cancel, resume, hand-off, errors |
| 6 | 2-stream range or file striping, only if iperf3 `-P 2` beats `-P 1` by more than 15% | 0-25% data rate (earlier estimate). 4 GB at +20%: about 132 to 112 s | High. Resume and ordering complexity |
| 7 | Split the receiver into socket-read thread and write+hash thread with a bounded queue, only if "Receive timing" shows write+hash a large share and throughput follows it | Likely 0-10% at 30 MB/s; possibly more on stalling storage or faster links. Cheap insurance, not the headline win | Low-medium |
| 8 | A/B: remove the explicit 4 MiB socket buffers; test screen-off throughput against screen-on | 0-5% for buffers; screen-off effect unknown | Low |
| 9 | Per-block compression for compressible types only | 0% for photos and video; possibly large for text | Defer |

**Conditional blocker, no shared network:** from the code reading in section 5, phone-to-phone FastShare needs a receiver reachable over the network to request or invite a link. If the pilot confirms that it cannot send in condition B, then closing that gap (discovery, wake-up and link credentials without a shared network) ranks above items 1-9 for that use case, because there is no total time to compare. This note did not design it; see [receiver_wakeup.md](../Instant%20background%20transfer%20architecture/receiver_wakeup.md) (not re-read for this note).

Where we can plausibly win, to be proven by the benchmark:
- **Up to tens of MB on a shared router:** avoid direct-link setup entirely and make trusted receive zero-tap.
- **100 MB to 1 GB:** a link that is already up, and that rarely fails, is the main controllable advantage.
- **4 GB and above:** data rate and medium decide; expect rough parity on equal links unless striping helps or Quick Share picks a worse path.
- **500 photos:** we are likely disadvantaged until item 5 is done.
- **Matching AirDrop:** about 40 MB/s is the top of the clean 1x1 range; the 85 MB/s iOS 27 anecdote is not a realistic target with a 1x1 phone at either end.

### Gaps
- No gain above has been measured.
- It is unknown whether Android permits reliable link pre-forming from the share sheet in the background on both phones; see the Wi-Fi Direct findings and other notes in `research_notes/Instant background transfer architecture/`.
- Quick Share's real per-size totals on these two phones are unknown until item 0.
