# Android to Windows LAN Transfer Design

## Intent

Build a fast, dependable way to move large files in both directions between an Android phone and a Windows PC over Wi-Fi, with no USB cable. Both devices join the same Wi-Fi network; transfers stay on the local network and work without cloud storage or internet access. The user wants a practical AirDrop-like experience with large-file speed as the first priority.

## Current project

The repository contains a Kotlin Android app with a Compose UI, Wi-Fi Direct discovery/group setup, and a sequential TCP file stream. Wi-Fi Direct connects Android devices, so it cannot serve the requested Windows peer. The stream code uses a fixed 256 KiB buffer and has not been benchmarked on real hardware. The Android research document already recommends a local-network HTTPS path for cross-device transfers.

## Goals

- Send files Android to Windows and Windows to Android over the same Wi-Fi network.
- Keep the large-file path streaming: do not load whole files into memory or impose an application-level file-size cap.
- Show selected files, receiver approval, transfer progress, current speed, and a clear success or failure result on both platforms.
- Support files larger than 2 GiB with 64-bit sizes and offsets.
- Keep incomplete files private until the complete transfer is verified; support resuming an interrupted transfer when the source can seek.
- Authenticate each temporary transfer session, encrypt it, and require the receiver to approve incoming files.
- Measure throughput on real phone/PC pairs before changing buffer and socket settings or claiming a speed advantage.
- Provide a Windows build and straightforward setup instructions alongside the Android APK.

## Non-goals

- Android-to-Android transfer in this milestone; it can be added later.
- macOS or Linux desktop clients.
- Internet, cloud, or relay transfers.
- Hidden Android APIs, radio-channel forcing, Wi-Fi 7/MLO assumptions, custom cryptography, or automatic compression.
- A universal claim that the app is faster than AirDrop without comparative device measurements.

## Constraints and defaults

- The Android client remains native Kotlin/Jetpack Compose and keeps the existing min SDK 26 unless implementation evidence requires a change.
- The PC companion targets Windows 10/11. This is the selected desktop platform because the workspace and user device are Windows.
- Use .NET 10 WPF for the Windows UI; .NET 10 is the current LTS release available in the environment.
- Both devices connect wirelessly to the same local Wi-Fi network. A router or local hotspot may provide that network; the app itself will not create a Wi-Fi Direct group. USB transfer is out of scope.
- Receiver-side transfer service is temporary and stops when the session ends.
- TCP is the bulk transport. Control messages carry file metadata; file bytes stream sequentially. Parallel streams are not enabled without benchmark evidence.
- Pairing uses local service discovery with a manual address/QR fallback. Each receive session has a random session ID and an ephemeral TLS certificate. Both screens show a short comparison code derived from the session ID and certificate fingerprint; the user checks the codes match before the receiver explicitly accepts the offered file list.
- Use a platform TLS implementation with per-session credentials or certificate pinning. Do not invent a cryptographic protocol.
- The receiver stores to Downloads on Android and to a user-selected directory on Windows. Partial files are finalized only after the expected byte count and SHA-256 digest match.
- An unexpected disconnect preserves incomplete data privately so the transfer can resume. Explicit cancellation deletes the incomplete files and session state.
- Unit and emulator checks can validate protocol behavior and UI. Emulator throughput is not a substitute for measurements over phone Wi-Fi radios.

## Approaches considered

1. **Native Android app plus native Windows companion (chosen).** Keep the Android app in Kotlin and add a Windows WPF app. Both implement the same small, documented local transfer protocol. This gives control over streaming, receiver approval, progress, and recovery; it requires installing the Windows companion.
2. **Android app plus a PC browser page.** Avoids a desktop installation but depends on browser lifecycle and file handling, making long transfers and recovery less predictable.
3. **Android-only Wi-Fi Direct.** Reuses the current prototype but cannot connect to a Windows PC, so it does not meet the chosen platform requirement.

The user selected the native Windows companion and same-Wi-Fi connection model.

## Product flow

1. On the receiving device, the user opens Receive, starts a temporary session, and sees the device name plus a pairing code/QR or local address.
2. On the sending device, the user finds or enters that receiver, verifies the pairing information, and selects files.
3. The receiver reviews names and sizes and accepts or rejects the transfer.
4. The sender streams each file. Both apps show progress, speed, and the current filename. The user can cancel.
5. An unexpected disconnect preserves the partial file privately. On reconnect, the apps reconcile the receiver's offset and continue from there. Explicit cancellation removes the partial file and session state.
6. The receiver publishes files only after size and SHA-256 checks succeed; errors explain whether the file can resume or must restart.

## Architecture

- **Android:** Existing Compose UI and ViewModel remain the app entry. Replace the Wi-Fi Direct-only connection assumption with a LAN session/discovery layer and a transport-neutral transfer state. Use a small repository for session state and resumable metadata. The receiver exposes the same protocol endpoint that the Windows PC uses.
- **Windows:** Add a separate WPF project using .NET 10. A view model owns discovery, session lifecycle, file selection, transfer progress, cancellation, and destination handling. The Windows receiver exposes the same protocol endpoint as Android.
- **Protocol:** Define versioned control messages for discovery/session setup, file manifest, accept/reject, status/offset, cancel, and completion. Transfer file bodies as bounded streaming writes over authenticated TLS. Use 64-bit lengths and offsets, generated file IDs, sanitized display names, random session IDs, per-file SHA-256, and resumable ranges. Never advertise a bearer secret over LAN discovery.
- **Discovery and fallback:** Use local service discovery when supported. Always expose a manual IP/port or QR route for networks that block multicast. Expire receiver sessions and credentials.
- **Storage:** On Windows, write to a temporary file in the selected destination directory and atomically rename after verification. On Android, use a pending Downloads MediaStore entry or a supported document provider destination; retain resumable partial state privately when a destination cannot safely append.
- **Performance:** Start with one sequential stream per file and a bounded buffer. Keep socket options configurable inside the implementation for benchmark runs. Measure discovery-to-start latency, sustained throughput, completion/integrity, and resume behavior; tune only from measured results.

## Security and reliability requirements

- The apps accept only the protocol version they implement and validate manifest counts, sizes, IDs, tokens, and filenames before creating output.
- Never trust a peer-supplied path. Reject traversal, separators, NUL, and control characters in filenames.
- Do not write received bytes to a visible final file before the transfer is accepted and verified.
- Bind receiving services only for an active session, require a fresh random session ID, and use TLS with an explicit peer fingerprint/comparison-code verification step.
- Preserve incomplete files privately after an unexpected disconnect for resume. Clean them up when the user explicitly cancels.
- Handle unknown source sizes, zero-length files, duplicate names, source mutation, disk-full conditions, revoked SAF access, and files whose source cannot seek.

## Testing and success measures

- Unit-test protocol framing, 64-bit lengths/offsets, filename safety, resumable offset validation, and integrity verification on both platforms.
- Run end-to-end sender/receiver tests between the Windows app and Android emulators for both directions, including empty files, multiple files, disconnect/resume, cancellation, and bad credentials.
- Build and launch the Android app on the two available API 36 emulators and launch the Windows app on this host.
- Test performance with generated large files and report file size, device pair, Wi-Fi setup, median MB/s, transfer duration, and integrity result. Emulator results are labeled as protocol smoke tests only. Final radio-performance claims require physical Android hardware.
- Success means both directions complete verified transfers over the same Wi-Fi, files over 2 GiB are handled without integer overflow, and speed/recovery are visible and measurable. A particular MB/s target is left to the benchmark results because the user's phones, PC, router, and Wi-Fi conditions are not yet known.

## Calls left to the builder

- Choose concrete Kotlin server/client libraries that work with the existing Android dependency set and with Android's supported API range.
- Choose a Windows mDNS implementation or a simpler LAN discovery mechanism, while preserving manual connection fallback.
- Define exact wire schemas and version negotiation before implementing either client.
- Choose whether resumable state uses Room or a smaller durable store, based on the amount of session data.
- Add only dependencies required by the chosen implementation and document their licensing.

## Decisions settled with the user

- The initial milestone covers Android-to-Windows and Windows-to-Android on the same Wi-Fi network; Android-to-Android is a later milestone.
- Use a native Windows companion app.
- Keep partial data privately after an unexpected disconnect so the transfer can resume; delete it on explicit cancellation.
