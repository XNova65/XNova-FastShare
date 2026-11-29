# Android to Windows LAN Transfer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship bidirectional, resumable large-file transfers between the native Android app and a Windows companion over the same Wi-Fi network.

**Architecture:** Both apps implement a versioned binary control protocol over authenticated TLS/TCP. The receiver hosts a temporary service, presents a short-lived pairing identity, previews and accepts the manifest, streams files into private partial outputs, and publishes them after byte-count and SHA-256 verification. Local discovery has a manual-address fallback.

**Tech Stack:** Kotlin, Android Jetpack Compose, Android Keystore/SSL sockets, JUnit; C# WPF on .NET 10, `SslStream`, `TcpListener`, xUnit; PowerShell and ADB for Windows/emulator integration checks.

**Spec:** `docs/superpowers/specs/2026-11-03-android-windows-lan-transfer-design.md`

## Global Constraints

- Transfers are wireless over the same local Wi-Fi network; no USB or internet is required.
- Initial platform scope is Android ↔ Windows only; Android ↔ Android and macOS/Linux are later work.
- Android minimum SDK remains 26 unless implementation evidence requires a change.
- PC target is Windows 10/11 using WPF and .NET 10.
- Use one bounded sequential stream per file; do not add compression, channel forcing, or parallel transfer without benchmark evidence.
- Keep incomplete files private after a disconnect for resume; explicit cancellation deletes them.
- Verify the final expected byte count and SHA-256 before publishing a received file.
- Never claim a Wi-Fi speed improvement from emulator throughput alone.

## Review Focus

- Length/offset greater than 2 GiB: keep values 64-bit end-to-end and copy in bounded chunks.
- Empty and unknown-length source: send empty files correctly; reject unknown size with a clear message until it can be resolved.
- Unsafe and duplicate names: prevent traversal and create deterministic non-overwriting destination names.
- Disconnect and non-seekable Android source: resume only from a validated offset; explain when the provider forces a restart.
- Destination errors or revoked URI access: stop cleanly, preserve safe resumable data when possible, and never publish an unverified file.

---

### Task 1: Define and test the cross-platform protocol

**Files:**
- Create: `docs/protocol/FASTSHARE_V1.md`
- Create: `app/src/test/java/com/fastshare/android/protocol/ProtocolCodecTest.kt`
- Create: `windows/FastShare.Protocol.Tests/ProtocolCodecTests.cs`
- Create: `windows/FastShare.Protocol/` protocol records and framing
- Create: `windows/FastShare.sln`
- Modify: `app/build.gradle.kts` to add Kotlin/JUnit test dependencies
- Create: `windows/FastShare.Protocol.Tests/FastShare.Protocol.Tests.csproj`

**Interfaces:**
- Both platforms encode a control frame as a 4-byte unsigned big-endian JSON byte length followed by UTF-8 JSON; each control frame is at most 1 MiB. A `fileStart` body contains bounded 1 MiB chunks, each prefixed with a 4-byte big-endian length; zero terminates the body and allows the next control frame to signal completion or cancellation.
- `hello`: `type`, `protocolVersion`, `sessionId` (128-bit random ID), `senderDeviceId`, `senderName`.
- `offer`: `type`, `sessionId`, `files`; each file has `fileId`, `displayName`, `mimeType`, `sizeBytes` (Int64).
- `decision`: `type`, `sessionId`, `accepted`, optional `reason`.
- `fileStart`: `type`, `fileId`, `offsetBytes`, `lengthBytes` (Int64); `fileComplete`: `type`, `fileId`, `sha256`.
- `resume`: `type`, `sessionId`, `files`; each item has `fileId`, `offsetBytes` (Int64). `ack`, `cancel`, and `complete` carry `type`, `sessionId`, and the relevant file ID or result.
- All control messages use stable camelCase JSON property names; enum/string values are lowercase and unknown protocol versions are rejected.

- [ ] Write Kotlin and C# golden-fixture tests for matching JSON and length framing; cover max-length rejection, malformed JSON, and 64-bit values.
- [ ] Run both test suites and confirm the tests fail because the codec is not implemented.
- [ ] Implement matching frame codecs and protocol records in Kotlin and C#.
- [ ] Run both test suites and confirm all golden-fixture tests pass.

### Task 2: Build the Windows companion transfer engine

**Files:**
- Create: `windows/FastShare.Windows/FastShare.Windows.csproj`
- Create: `windows/FastShare.Windows/App.xaml` and `MainWindow.xaml`
- Create: `windows/FastShare.Windows/ViewModels/MainViewModel.cs`
- Create: `windows/FastShare.Windows/Networking/LanTransferServer.cs`
- Create: `windows/FastShare.Windows/Networking/LanTransferClient.cs`
- Create: `windows/FastShare.Windows/Storage/PartialFileStore.cs`
- Create: `windows/FastShare.Windows.Tests/` tests for framing, offset validation, naming, and hash verification

**Interfaces:**
- `LanTransferServer.StartAsync(CancellationToken) -> Task<ReceiverSession>` binds only during Receive mode; `ReceiverSession` contains device ID/name, random session ID, TLS certificate fingerprint, IPv4 address, port, and comparison code derived from the session ID and certificate fingerprint.
- `LanTransferClient.SendAsync(PeerEndpoint, IReadOnlyList<SelectedFile>, IProgress<TransferProgress>, CancellationToken) -> Task<TransferResult>` streams files without whole-file buffering. Stable file IDs are retained for the same selected files during a live receiver session so retries can resume.
- `PeerEndpoint` contains host, port, session ID, and the expected certificate fingerprint. No bearer secret is sent over LAN discovery.
- `PartialFileStore.OpenPartialAsync(sessionId, fileId, offset, CancellationToken)` validates the offset against the current partial file length before appending.
- UI state includes `Idle`, `Receiving`, `AwaitingApproval`, `Sending`, `Completed`, and `Failed`.

- [ ] Write failing unit tests for safe output names, offset bounds, resume truncation/rejection, and checksum mismatch cleanup.
- [ ] Run the Windows tests and confirm expected failures.
- [ ] Implement `PartialFileStore` and Windows streaming server/client with 64-bit counts and a bounded buffer.
- [ ] Run tests to verify partial file retention on disconnect, deletion on cancel, and atomic finalization after verification.
- [ ] Implement the WPF Send/Receive UI with receiver approval, progress, current speed, cancel, and a user-selected destination directory.
- [ ] Build `FastShare.Windows` and launch it on the host.

### Task 3: Add LAN transport and safe large-file I/O to Android

**Files:**
- Create: `app/src/main/java/com/fastshare/android/network/LanTransferServer.kt`
- Create: `app/src/main/java/com/fastshare/android/network/LanTransferClient.kt`
- Create: `app/src/main/java/com/fastshare/android/network/TransferTls.kt`
- Create: `app/src/main/java/com/fastshare/android/network/PartialFileStore.kt`
- Create: `app/src/test/java/com/fastshare/android/network/TransferCodecTest.kt`
- Modify: `app/src/main/java/com/fastshare/android/MainViewModel.kt`
- Modify: `app/src/main/java/com/fastshare/android/MainActivity.kt`
- Modify: `app/src/main/java/com/fastshare/android/model/TransferModels.kt`
- Modify: `app/src/main/AndroidManifest.xml`

**Interfaces:**
- `LanTransferServer.start(receiverName, destination, callbacks)` presents a session and accepts only after user approval.
- `LanTransferClient.send(endpoint, files, callbacks)` resumes from a server-validated 64-bit offset when the source supports seeking.
- `PartialFileStore` stores incomplete data privately and publishes it to Downloads only after final length/hash verification.
- Main UI exposes Send, Receive, receiver approval, peer list/manual IP, progress/speed, cancel, and resume state; Wi-Fi Direct controls are not presented in this milestone.

- [ ] Write failing tests for 64-bit exact-copy behavior, partial reads, early EOF, offset validation, and safe filename handling.
- [ ] Run the Kotlin unit tests and confirm expected failures.
- [ ] Implement exact-length streaming using `Long` remaining-byte counters and bounded chunks; remove all `remaining.toInt()` before `minOf` truncation paths.
- [ ] Implement TLS session setup, protocol parity, progress callbacks, cancellation, private partial retention, and verified Downloads publication.
- [ ] Replace the Wi-Fi Direct UI path with the LAN Send/Receive flow and add manual endpoint fallback.
- [ ] Run unit tests, lint, and debug build.

### Task 4: Connect discovery, pairing, and resume across platforms

**Files:**
- Modify: Android LAN networking and Compose peer/pairing UI
- Modify: Windows LAN networking and WPF pairing UI
- Modify: `docs/protocol/FASTSHARE_V1.md`
- Create: protocol integration tests shared as JSON fixtures under `protocol/testdata/`

**Interfaces:**
- Receiver advertisement includes `protocolVersion`, `deviceId`, `displayName`, `ip`, `port`, random `sessionId`, certificate fingerprint, and comparison code; it contains no bearer secret.
- Sender manifest is shown to receiver before transfer; receiver returns `Accept` or `Reject` before file bytes are sent.
- After reconnect, receiver reports a verified partial offset; sender resumes only if the source can seek to that offset.
- Discovery is best-effort; manual IP/port entry always works.

- [ ] Add failing end-to-end protocol tests for discovery response parsing, accept/reject, wrong session nonce, and resume offset mismatch.
- [ ] Implement local discovery and manual endpoint entry on both clients; keep discovery session-scoped and expiring.
- [ ] Implement matching receiver approval, cancel, reconnect, and resume behavior on both platforms.
- [ ] Verify both directions against golden fixtures and reject unsupported protocol versions.

### Task 5: Validate builds, emulator flows, and throughput reporting

**Files:**
- Modify: `README.md`
- Create: `docs/TESTING_AND_BENCHMARKS.md`
- Optional: `tools/benchmark/` generated-file and throughput runner

- [ ] Start both available API 36 Android emulators and install the debug APK on each.
- [ ] Exercise Windows-to-Android and Android-to-Windows session flows through the local emulator/host network, including approval, rejection, cancellation, disconnect, and resume.
- [ ] Transfer generated files covering empty, multi-file, and greater-than-2-GiB cases where disk capacity permits; compare SHA-256 on both sides.
- [ ] Run `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug` and `dotnet test windows/FastShare.sln` plus `dotnet publish windows/FastShare.Windows -c Release -r win-x64 --self-contained true`.
- [ ] Document emulator limitations and a repeatable two-physical-device Wi-Fi benchmark procedure with median MB/s, duration, integrity, and device/network details.
- [ ] Re-read the spec and verify each requirement against code, tests, and the Windows/Android artifacts.
