# FastShare Direct Link ("Turbo") Design

## Intent

The user wants Android ↔ Windows transfers in both directions that clearly beat Apple AirDrop on speed. The user handed design and technology choices to the builder ("do whatever we want to beat AirDrop"), asked for deeper internet research, and asked for UI design to be done in Figma.

## What the research and measurements showed (2026-11-05)

Test devices: Samsung Galaxy M35 (SM-M356B, Android 17, Wi-Fi 6 2x2) and the Windows PC (Intel/Killer BE1750x Wi-Fi 7). Home router: Wi-Fi 5 (802.11ac) on 5 GHz channel 149, 433 Mbps link.

| Path | Phone → PC | PC → phone | Notes |
|---|---:|---:|---|
| Router LAN, raw TCP (`nc`) | 17.9 MB/s | — | every byte crosses the air twice |
| Router LAN, FastShare v1 (TLS + SHA-256) | 13.7 MiB/s | 13.5 MiB/s | earlier recorded runs |
| **PC Mobile Hotspot 5 GHz, raw TCP** | **58.7 MB/s** | **47.1 MB/s** | phone linked as 802.11ax, 1080–1200 Mbps PHY |
| AirDrop real-world (published tests) | 20–50 MB/s | | MacRumors 28 GB test ≈ 49 MB/s best case; Setapp ≈ 38–43 MB/s |
| Quick Share / LocalSend (published) | 20–100 MB/s | | LocalSend often throttled by encryption overhead |

Conclusion: the router hop, not the app, is the main bottleneck. A **direct phone↔PC Wi-Fi link** more than triples throughput on the same hardware and already exceeds typical AirDrop numbers. The app must also stop wasting ~20% on its own pipeline so direct-link speed reaches the user.

Sources: MacRumors AirDrop test thread; Setapp AirDrop speed test; Android Authority/HowToGeek on Quick Share for Windows (Wi-Fi Direct/hotspot); Microsoft Learn `TetheringWiFiBand`, `NetworkOperatorTetheringManager`, `WiFiDirectAdvertisementPublisher`; Android `WifiNetworkSpecifier` and STA/STA concurrency docs; google/nearby Windows `wifi_hotspot_medium` (uses `WiFiDirectAdvertisementPublisher`); LocalSend GitHub speed issues.

## Goals

- **Turbo (direct link) mode** for both directions: the Windows PC hosts a private 5 GHz Wi-Fi link; the phone joins it only for the transfer; no router involved.
- Keep the existing same-Wi-Fi LAN mode as an automatic fallback.
- Make the app pipeline fast enough that it reaches ≥ 85% of raw-link throughput (target ≥ 45 MB/s phone→PC and ≥ 40 MB/s PC→phone on the test pair).
- Show live speed and a final "average MB/s" so the win is visible.
- Keep v1 guarantees: TLS with pinned fingerprint and comparison code, receiver approval, private partial files, SHA-256 verification, resume, cancellation.
- Redesign the screens (Android + Windows) in Figma first, then implement them.

## Non-goals / anti-goals

- No root, no hidden Android APIs, no reflection channel forcing, no custom cryptography.
- No cloud/relay.
- Do not claim "faster than AirDrop" in the product without the measured numbers next to the claim.
- Turbo must never leave the user's phone or PC stuck off their normal network: the link is torn down and the phone's request released after every transfer, success or failure.

## Decisions

### Direct link

1. **Windows host, primary:** `NetworkOperatorTetheringManager` (Mobile Hotspot) with `TetheringWiFiBand.FiveGigahertz` when `IsBandSupported`, else Auto. Generate a fresh random SSID suffix and 16-char passphrase per session; restore the user's previous hotspot configuration (SSID, passphrase, band) and on/off state when the session ends. Proven at 47–59 MB/s.
2. **Windows host, fallback:** `WiFiDirectAdvertisementPublisher` with `LegacySettings` (the approach Google Nearby uses on Windows) when the PC has no internet profile or tethering is unavailable. Band is chosen by the driver.
3. **Android join:** `WifiNetworkSpecifier` (API 29+) + `ConnectivityManager.requestNetwork`; all transfer sockets are created with `network.socketFactory` so the phone keeps its normal internet route. One system approval dialog is expected per join. API 26–28 falls back to LAN mode.
4. **Credential handoff:** the PC shows a QR code: `fastshare://turbo?v=2&ssid=…&psk=…&host=…&port=…&sid=…&fp=…`. The phone scans it with the camera (in-app scanner via ML Kit/ZXing-free CameraX analyzer — builder's choice; must work offline). If phone and PC already see each other on the LAN, the PC sends the same Turbo offer over the existing pinned TLS session so no QR is needed ("Boost to Turbo").
   **No deep link in release builds.** An exported `fastshare://` link would let any app or web page make the phone join a network of the attacker's choosing, so Turbo starts only from the in-app QR scanner. Debug builds accept a `turbo_uri` intent extra for ADB testing. The phone still asks before accepting incoming files; scanning a code does not auto-accept.
5. **Teardown:** release the `NetworkCallback` on Android; stop/restore hotspot on Windows; timeout of 10 minutes idle.

### Transfer pipeline (protocol v2, v1 still accepted)

- Larger I/O: 1 MiB chunks, 4 MiB socket buffers kept, buffered direct writes; receiver writes via `FileChannel` into a private partial file pre-sized with `setLength` where the destination allows.
- Hashing moved off the I/O thread (pipeline: read → hash+send on separate threads with bounded queue), or per-block hashing; builder's choice, verified by benchmark.
- Optional parallel connections (1–4) for large files; default chosen from benchmark on the test pair. Only enable if it measurably helps.
- TLS 1.3 kept; ECDSA P-256 session key instead of RSA-2048 for faster handshakes.

### UI

Designed in Figma first (Android phone frames + Windows window). Key screens: Home (Send / Receive, Turbo status), Pair (QR on PC; scanner on phone; comparison code), Incoming approval, Transfer in progress (big live MB/s, progress, Turbo badge), Done (avg MB/s, time, "verified"). Dark-first, high-contrast, single accent.

## Measuring success

Repeat on the test pair: 3 runs × 2 GiB random-data file per direction, both LAN and Turbo, record median MB/s in `docs/TESTING_AND_BENCHMARKS.md`. Turbo median must beat 50 MB/s phone→PC to call it "beats typical AirDrop".

## Left to the builder

Scanner library, exact pipeline threading, parallel-connection default, visual details within the Figma design.
