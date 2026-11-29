# Android-to-Android high-speed file sharing

**Research date:** 2 November 2026  
**Working name:** not chosen yet  
**Initial platform:** Android phone/tablet to Android phone/tablet

**Implementation status:** a compilable native MVP now exists in `app/`. It
implements public Wi-Fi P2P discovery/group formation, a sequential TCP file
stream, system file selection, and safe Downloads output. Application-level
pairing/authentication, resumable offsets, and background transfer execution
remain the next milestones.

## Executive recommendation

Build a native Kotlin Android app with a small, focused promise:

> Pick any files, see the other phone quickly, verify the person with a short code, and transfer locally at the fastest rate the two devices can sustain—with resume after interruption.

The first version should use **direct Wi-Fi P2P** as the experimental high-throughput path, with **Google Nearby Connections** as a compatibility fallback. Add a **local-network HTTPS transport** later for devices already on the same Wi-Fi network and for better resumability. Use the platform file picker and MediaStore rather than requesting broad storage access.

Raw Wi-Fi Direct is now the performance experiment because the supplied research correctly identifies that an abstraction can hide the selected medium. It must be implemented with a capability-first fallback: Android documents Wi-Fi Direct as high-speed, but OEM support, location/Wi-Fi permissions, group-owner negotiation, and connection lifecycle behavior vary substantially. Bluetooth remains discovery/control only, never bulk transport.

The product must not claim that it can universally beat AirDrop until the benchmark suite proves it on real device pairs. The supplied PDF contains useful optimization hypotheses, but several statements are not safe as implementation requirements: an app cannot guarantee Wi-Fi 7/MLO on a Wi-Fi Direct group, `transferTo()` is not guaranteed to become `sendfile()` on every Android kernel/provider, direct `fallocate()` is not generally available for arbitrary MediaStore destinations, and replacing platform TLS with a custom Noise protocol would increase security and maintenance risk before there is a measured bottleneck.

### Supplied PDF review

The PDF is incorporated as a set of experiments rather than unverified guarantees:

- **Use:** direct Wi-Fi P2P, 5 GHz preference where the public API supports it, large sequential I/O, socket buffer benchmarking, and archive batching for many small files.
- **Measure:** discovery time, group-formation time, negotiated band/standard, throughput, CPU, temperature, storage write speed, and failure rate.
- **Do not assume:** 6 GHz support, 320 MHz channels, MLO aggregation, 4 Gbps application throughput, zero-copy behavior, or a 13% AirDrop penalty on every device.
- **Security baseline:** use WPA2/WPA3 supplied by Wi-Fi P2P plus an application-level authenticated session. Start with platform TLS or Nearby's encrypted channel; consider Noise only after a reviewed protocol design and interoperability tests.
- **Compatibility:** never use hidden reflection APIs to force channels. API 29+ `WifiP2pConfig.Builder.setGroupOperatingBand()` is public, but forcing 5/6 GHz can fail and must fall back to automatic selection.

## What “beat AirDrop” should mean

It is not credible to promise a universal speed advantage before testing actual phone pairs. Wi-Fi chipset, antenna design, distance, thermal throttling, storage speed, radio interference, and OEM firmware can dominate the result.

Define a measurable scorecard instead:

| Metric | MVP target | How to measure |
|---|---:|---|
| Time from tap to peer shown | p50 ≤ 3 seconds | 30 repeated discovery trials per device pair |
| Time from peer selection to transfer start | p50 ≤ 2 seconds | Include consent and verification UI |
| Transfer success | ≥ 99% on supported test matrix | 100 transfers per pair and file class |
| Sustained throughput | Report median, not a promise | 1 GB and 10 GB files; report MB/s and variance |
| Resume | No restart after a dropped link | Interrupt at 10%, 50%, and 90% |
| Battery/thermal behavior | No unsafe temperature escalation | Record battery drain and device temperature |
| Privacy | Zero cloud bytes in nearby mode | Network capture and server-side telemetry audit |

The app wins if it is faster **end-to-end** for the target device pairs, not merely if its radio benchmark is higher. Discovery and recovery are part of the product experience.

## Competitor and platform findings

### Quick Share

Google's official Android guidance says Quick Share uses Bluetooth to discover nearby devices and a direct local Wi-Fi connection for the file transfer. It supports photos, videos, documents, and other common file types; nearby transfers have no fixed maximum size stated by Google. The recipient accepts each transfer, connections are temporary, and received Android files go to `Downloads/Quick Share` or an appropriate media location.

Its strengths are OS-level distribution and familiarity. The opportunity is to offer a more explicit transfer engine: predictable pairing, visible throughput, pause/resume, transfer history, and better diagnostics when a device is not discovered.

### LocalSend

LocalSend is the most important open-source reference implementation. Its app uses a REST API over HTTPS on the local network, and its protocol uses discovery plus a metadata preparation step before uploading files. The protocol supports per-file SHA-256, file tokens, cancellation, and parallel file calls. The project reports support across Android, iOS, Windows, macOS, Linux, and Fire OS.

Useful lessons:

- Separate discovery, metadata approval, and binary transfer.
- Give each file an ID and a one-time token.
- Verify file size and checksum after transfer.
- Keep a manual IP/fallback path when multicast discovery fails.
- Use a generated certificate/fingerprint for local HTTPS.

Its limitation for this project is that a same-LAN architecture does not solve the “two phones are not on the same network” case without creating a hotspot or using another peer-to-peer medium.

### Send Anywhere, SHAREit, Xender, PairDrop, and browser tools

These products demonstrate demand for QR/PIN pairing, cross-device convenience, and large-file workflows. Cloud or relay-backed products are useful when devices are remote, but they add upload time, data cost, server trust, and file-size/account constraints. Browser-based tools are convenient but are more vulnerable to background throttling, tab suspension, and mobile browser lifecycle limits.

The initial product should be offline-first and Android-native. Remote/internet sharing is a separate product surface and should not be allowed to complicate the nearby transfer path.

## Transport decision

### Compatibility fallback: Nearby Connections

Nearby Connections is a Google Play services API for advertising, discovering, authenticating, and exchanging data between nearby devices without internet access. Google documents that it combines Bluetooth, BLE, and Wi-Fi, upgrades to a higher-bandwidth medium, provides encrypted connections, and supports full-duplex communication. It remains the compatibility path for devices where direct P2P is unavailable or unreliable, but it should not be the only performance path because the selected medium is controlled by the framework.

Payload types:

- `BYTES`: control metadata only; Google documents a 32 KiB limit.
- `FILE`: preferred for ordinary large files; Google documents files of any size and minimal copying to the network interface.
- `STREAM`: useful for data generated on the fly.

Use the `P2P_POINT_TO_POINT` strategy when this fallback is enabled. Both devices should advertise and discover so either side can initiate a session. Display a human-readable device alias and an authentication code before accepting the transfer.

### Secondary: local-network HTTPS

When both phones are already on the same Wi-Fi network, advertise a local service using NSD/mDNS and expose a small HTTPS server. This path gives the app direct control over:

- HTTP range requests and resume offsets;
- per-file parallelism;
- explicit TCP socket timeouts;
- transfer diagnostics;
- interoperability with a future desktop/web client.

Use an ephemeral self-signed certificate per install/session, pin its SHA-256 fingerprint during the pairing flow, and require a one-time session token on every request. Do not fall back to unauthenticated HTTP in the native app.

### Optional later: Wi-Fi Aware

Wi-Fi Aware is available on Android 8.0/API 26 and later on capable hardware. Android documents that it can discover services and create a bidirectional direct Wi-Fi connection without an access point, with higher throughput and longer range than Bluetooth. It also has device/resource availability constraints and can conflict with Wi-Fi Direct, SoftAP, or tethering.

Treat it as an optional optimization after the baseline is measured. It is not present on every Android device, so it cannot be the only path.

### Primary MVP transport: public Wi-Fi Direct APIs

Raw Wi-Fi Direct can provide a fast socket, but the app must handle permissions, discovery broadcasts, group formation, group-owner selection, socket setup, and OEM-specific behavior. The MVP handles these explicitly. It requires `NEARBY_WIFI_DEVICES` on newer Android versions and may require location mode on older API levels for discovery. The receiver first attempts a public API 29+ 5 GHz group and falls back to automatic band selection; it never uses hidden reflection.

## Proposed architecture

```text
Compose UI
  |
TransferViewModel / app state
  |
TransferCoordinator
  |-- DiscoveryRepository
  |     `-- NearbyConnectionsDiscovery
  |     `-- LanNsdDiscovery
  |
  |-- PairingRepository
  |     `-- Nearby authentication code
  |     `-- QR/PIN fallback
  |
  |-- TransferRepository
  |     `-- NearbyPayloadTransfer
  |     `-- LanHttpsTransfer
  |
  |-- TransferJournal (Room or SQLite)
  |     `-- session, file, offset, status, checksum, error
  |
  `-- UserInitiatedTransferService / foreground execution
        `-- notification, cancellation, lifecycle recovery
```

Recommended implementation choices:

- Kotlin, Jetpack Compose, coroutines, and StateFlow.
- A single transfer state machine shared by both transports.
- Room for durable transfer sessions and resumable offsets.
- `ContentResolver` and `ParcelFileDescriptor` for source URIs.
- `MediaStore` with `IS_PENDING=1` for received media; finalize only after checksum verification.
- Storage Access Framework for general documents and folders.
- No compression by default. Compressing already-compressed video/photos wastes CPU and can reduce throughput.
- Hash on a worker thread. Start with SHA-256 for interoperability; benchmark BLAKE3 later if a native implementation is introduced.

## Transfer protocol

The app should have one application-level manifest regardless of transport.

### Session manifest

```json
{
  "protocol": 1,
  "sessionId": "uuid",
  "senderDeviceId": "stable-install-id",
  "receiverDeviceId": "stable-install-id",
  "files": [
    {
      "fileId": "uuid",
      "displayName": "video.mp4",
      "relativePath": "optional/folder/video.mp4",
      "mimeType": "video/mp4",
      "size": 10737418240,
      "sha256": "optional-precomputed-hash"
    }
  ],
  "createdAt": "2026-11-02T00:00:00Z"
}
```

Rules:

1. The receiver sees names, sizes, types, and thumbnails before accepting.
2. Never trust a remote path. Reject absolute paths, path separators in a filename, `..`, NUL, and control characters.
3. Sanitize duplicate names deterministically, for example `photo (1).jpg`.
4. Write to an app-private partial file or a pending MediaStore row.
5. Persist the last verified offset, not merely the last bytes received.
6. Verify the final byte count and checksum before publishing the file.
7. Rename/finalize atomically only after verification.
8. Cancel removes partial files unless the user explicitly chooses to keep a resumable session.

### Nearby transfer behavior

For MVP, send the manifest as a small `BYTES` payload, then use `FILE` payloads. Record the Nearby payload ID and file ID in the journal. If a connection drops, the UI should report exactly which files completed and offer retry. Resume can be implemented in the next iteration by creating a temporary source segment beginning at the saved offset, while the receiver appends it to the partial file.

### LAN transfer behavior

Use a receiver-hosted upload API modeled on the LocalSend preparation flow:

1. `POST /v1/session/prepare` with the manifest and one-time session token.
2. Receiver returns accepted file IDs and upload tokens.
3. `PUT /v1/files/{fileId}` streams bytes with `Content-Length` and an optional `Content-Range`.
4. `POST /v1/session/cancel` cancels and cleans up.
5. `GET /v1/session/status` exposes verified offsets for resume.

Each request must include the pinned TLS connection, session token, and file token. Rate-limit failed token/PIN attempts and expire sessions quickly.

## Security and privacy requirements

### Pairing

- Require explicit receiver acceptance.
- Show the same short authentication code on both devices, or allow QR scanning as an alternative.
- Do not use a device MAC address as a permanent identity.
- Generate a random installation ID and a display alias; allow the user to change the alias.
- Make “visible to everyone nearby” a temporary mode with an automatic timeout.

### Transport and data

- Wi-Fi P2P supplies link-layer protection, but this MVP's socket protocol is still a prototype. Add an authenticated TLS or reviewed Noise session before treating it as suitable for sensitive files.
- Nearby Connections supplies encrypted connections when the compatibility fallback is used; retain the user-visible authentication step to prevent the wrong nearby phone from receiving data.
- LAN mode uses TLS with certificate pinning plus a session token.
- Do not send files through a server in nearby mode.
- Do not collect filenames, thumbnails, hashes, device names, or transfer contents for analytics.
- If opt-in diagnostics are added later, collect only timing/error codes and anonymize device model data.
- Hash the finished file and compare with the sender manifest where available.
- Never unzip received archives automatically.

### Android storage

- Use Photo Picker for images and videos wherever possible; it grants access to selected media without broad library access.
- Use `ACTION_OPEN_DOCUMENT`/Storage Access Framework for arbitrary files and folders.
- On Android 13+, avoid broad `READ_EXTERNAL_STORAGE`; use Photo Picker or granular permissions only when a feature genuinely requires them.
- Store received photos/videos through MediaStore and mark them pending until verified.
- Store arbitrary received documents under a user-visible Downloads subfolder through the appropriate system API.

## Permission and lifecycle plan

Nearby Connections permissions vary by API level. The official setup guidance currently lists:

- legacy Wi-Fi and Bluetooth permissions on older API levels;
- Bluetooth scan/advertise/connect on Android 12/API 31+;
- `NEARBY_WIFI_DEVICES` on Android 13/API 33+;
- legacy location permissions where required by older Wi-Fi APIs;
- `POST_NOTIFICATIONS` on Android 13/API 33+ if transfer progress is shown as a normal notification.

Request permissions just before the user starts discovery, explain the reason in product language, and handle denial with a clear settings action. Do not request location if the selected implementation does not derive location and the API level does not require it.

Transfers that continue after the activity is left should run as a visible user-initiated operation. Android 14/API 34+ requires foreground-service types to be declared for foreground services, and Android 15 requires network work to be lifecycle-aware or run as an appropriate user-visible task. Keep the service short-lived and stop it as soon as all transfers finish.

## MVP user experience

### Send flow

1. Home screen has one prominent **Send files** action and a recent-transfers list.
2. System picker opens; user selects files, media, or a folder.
3. App starts a 30-second nearby visibility window.
4. Nearby Android devices appear as cards with alias, model, and signal/connection status.
5. User taps a device.
6. Both devices show the same four- or six-digit verification code.
7. Receiver accepts and sees a preview list, total size, and destination.
8. Transfer screen shows current speed, moving average, ETA, per-file progress, pause/cancel, and connection quality.
9. Completion screen offers **Open**, **Share**, and **Send more**.

### Receive flow

1. A receive request displays sender alias, file count, total size, and optional previews.
2. User accepts or rejects.
3. Files are written safely to the selected/default destination.
4. A completion notification links to the received files.

### Recovery states

The UI must distinguish:

- Bluetooth/Wi-Fi disabled;
- missing runtime permission;
- no peer discovered;
- peer rejected;
- authentication mismatch;
- receiver storage full;
- connection dropped;
- checksum mismatch;
- app/device went to background;
- file was changed or permission to the source URI expired.

Avoid the generic error “transfer failed.” Every error needs a next action.

## Benchmark plan

### Device matrix

Start with at least:

- one recent Google Pixel;
- one recent Samsung Galaxy;
- one recent Xiaomi/Redmi or OnePlus;
- one low/mid-range Android device;
- Android 10, 12, 13, 14, and 15+ where available;
- one pair with Google Play services and one pair representing the intended no-GMS limitation if that market matters.

### Test files

- 100 MB random binary file;
- 1 GB random binary file;
- 10 GB video or archive;
- 10,000 small files;
- mixed media batch;
- a single file larger than available free space to test preflight rejection.

### Test conditions

Run each case at 0.5 m, 3 m, and 10 m; with screen on and screen locked; with both devices charging and on battery; with Wi-Fi already connected and disconnected; and with a crowded 2.4 GHz/5 GHz environment. Record:

- discovery time;
- authentication time;
- time to first byte;
- throughput over time;
- total elapsed time;
- CPU, memory, temperature, and battery delta;
- retries and failure cause.

Compare against Quick Share and LocalSend using the same device pair and file. Do not compare advertised maximum speeds.

## Delivery roadmap

### Milestone 0 — project foundation

- Native Kotlin Android project.
- Compose shell and navigation.
- Device alias and settings.
- Permission coordinator.
- Fake transfer repository for UI development.

### Milestone 1 — working nearby MVP

- Nearby advertise/discover/connect.
- Authentication code and accept/reject.
- Single and multi-file `FILE` payloads.
- Progress, cancel, and completion.
- Safe receiving to Downloads.
- Transfer journal and basic retry.

### Milestone 2 — reliability

- Preflight free-space check.
- SHA-256 verification.
- Partial-file cleanup and retry.
- Background user-visible transfer execution.
- Device matrix benchmark harness.
- Manual troubleshooting screen.

### Milestone 3 — resumability and local network

- Resume offsets.
- NSD discovery.
- TLS local HTTP transport.
- QR fallback and manual pairing.
- Parallel file scheduling with a measured concurrency limit.

### Milestone 4 — product differentiation

- Share-sheet integration.
- Quick Settings tile.
- Favorites/trusted-device shortcuts with explicit revocation.
- Optional Wi-Fi Aware transport when supported.
- Open protocol documentation and desktop client planning.

## Decisions to lock before implementation

Recommended defaults:

- **Language:** Kotlin
- **UI:** Jetpack Compose
- **Minimum API:** 26 for the first release, subject to device-market validation
- **Target API:** current Play requirement at implementation time
- **Primary nearby transport:** public Wi-Fi P2P plus a sequential TCP stream
- **Compatibility fallback:** Nearby Connections `P2P_POINT_TO_POINT`
- **Later fallback:** local HTTPS over NSD-discovered LAN
- **Identity:** random installation ID plus editable alias
- **Pairing:** Nearby authentication code, with QR fallback later
- **Storage:** Photo Picker/SAF for source selection; MediaStore/Downloads for destination
- **Cloud:** none for nearby mode
- **Analytics:** opt-in, aggregate timing only

## Research sources

Official/platform sources:

- [Google Nearby Connections overview](https://developers.google.com/nearby/connections/overview)
- [Nearby Connections Android setup and permissions](https://developers.google.com/nearby/connections/android/get-started)
- [Android Wi-Fi Direct](https://developer.android.com/develop/connectivity/wifi/wifi-direct)
- [Android Wi-Fi Aware](https://developer.android.com/develop/connectivity/wifi/wifi-aware)
- [Android 13 behavior changes: nearby Wi-Fi devices](https://developer.android.com/about/versions/13/behavior-changes-13#nearby-wifi-devices-permission)
- [Android foreground services](https://developer.android.com/develop/background-work/services/fgs)
- [Android 14 foreground-service requirements](https://developer.android.com/about/versions/14/behavior-changes-14#fgs-types)
- [Android Photo Picker](https://developer.android.com/training/data-storage/shared/photopicker)
- [Android shared media storage](https://developer.android.com/training/data-storage/shared/media)
- [Android notification runtime permission](https://developer.android.com/develop/ui/views/notifications/notification-permission)
- [Official Quick Share Android guide](https://www.android.com/intl/en_in/quick-share/with-android/)

Open-source reference implementations:

- [LocalSend application](https://github.com/localsend/localsend)
- [LocalSend protocol](https://github.com/localsend/protocol)
- [Nearby Connections protocol notes](https://nearby.xlythe.com/protocol)

## Bottom line

The strongest first product is a **native, offline-first, Android-to-Android transfer app** that gives direct Wi-Fi P2P a measured high-throughput path, with Nearby Connections available for compatibility. The app should compete on time-to-success, recovery, privacy, and large-file ergonomics. A real benchmark on representative phones is required before making a claim that it is faster than Quick Share or AirDrop.
