# Testing and Wi-Fi benchmarks

## Emulator interop

The emulator checks use ADB port forwarding so the Windows process can reach Android's receiver and ADB reverse forwarding so Android can reach Windows' receiver. They exercise TLS, framing, large 64-bit lengths, storage, and SHA-256 verification. They do not represent a Wi-Fi radio path.

Run both directions with a 2 GiB + 317 byte sparse file:

```powershell
.\tools\interop\run-android-windows.ps1 -Direction WindowsToAndroid
.\tools\interop\run-android-windows.ps1 -Direction AndroidToWindows
```

For a physical Wi-Fi test, connect an Android phone with USB debugging enabled for test installation/control, keep the phone and PC on the same Wi-Fi, and run:

```powershell
.\tools\interop\run-android-windows.ps1 -Direction WindowsToAndroid -Transport WiFi
.\tools\interop\run-android-windows.ps1 -Direction AndroidToWindows -Transport WiFi
```

The file bytes then travel directly over Wi-Fi; the script does not set up ADB port forwarding or reverse forwarding. The Wi-Fi mode also checks cross-platform device discovery. If Windows asks, allow FastShare on the Private network.

Pass output includes the direction and byte count. Logs also record elapsed transfer time and average MiB/s (`THROUGHPUT`); Android-to-Windows records the received file's SHA-256. These are ADB bridge measurements for regression checks, not Wi-Fi speed results. Logs are under `tools/interop/logs/`.

Latest emulator-bridge sample (one 2 GiB + 317 byte sparse-file run per direction; not a physical Wi-Fi benchmark):

| Direction | Endpoint measurement | Time | Average |
| --- | --- | ---: | ---: |
| Windows → Android | Windows sender | 16.914 s | 121.08 MiB/s |
| Windows → Android | Android receiver | 16.590 s | 123.45 MiB/s |
| Android → Windows | Windows receiver | 21.462 s | 95.43 MiB/s |

These single samples are useful for catching large regressions on the same emulator setup. The sparse file contains zeroes, and ADB forwarding adds its own behavior, so these values must not be used to estimate real Wi-Fi performance or compare with AirDrop.

## Turbo direct-link measurements

Devices: Samsung SM-M356B (Android 17) and a Windows PC with a Killer BE1750x Wi-Fi 7 adapter, linked over the PC's 5 GHz hotspot at close range on 2026-11-05. Every run is TLS-encrypted random data with SHA-256 verification. The clock starts at the first file byte and stops at the receiver's verified acknowledgement. These are single runs, not yet the three-run medians described below.

| Direction | Size | Time | Average |
| --- | ---: | ---: | ---: |
| PC to phone | 1 GB | 13.7 s | 73.2 MB/s |
| PC to phone | 5 GB | 61.2 s | 81.6 MB/s |
| Phone to PC | 1 GB | 16.5 s | 60.6 MB/s |
| Phone to PC | 5 GB | 67.9 s | 73.6 MB/s |

The PC-to-phone 1 GB file's SHA-256 was also compared independently on both devices and matched. Published real-world AirDrop figures are about 20 to 50 MB/s on other hardware; AirDrop and Quick Share have not been measured side by side on matching devices, so this is not a controlled comparison.

Run with `FastShare.InteropHost turbo-send <bytes>` or `turbo-receive <minutes>`, then start the debug app with the printed `turbo_uri` extra.

Tap-to-send with no QR code (devices found on the shared Wi-Fi, then upgraded to the direct link), one 1 GB run each: PC to phone 68.9 MB/s, phone to PC 54.5 MB/s. First byte arrived 22 s after the PC tap, which includes a test helper that takes about 12 s to press the phone's prompts. Run with `tap-send <bytes>` or `tap-receive <minutes>`.

## Physical Wi-Fi measurements

### First verified phone-to-PC Wi-Fi run (2026-11-04)

The direct Wi-Fi interop runner passed once in each direction on a Samsung SM-M356B running Android 17 and a Windows PC using a Killer Wi-Fi 7 adapter. The phone and PC were on the same local Wi-Fi network. ADB was used to install and control the test; file data used the direct Wi-Fi connection, with no ADB forward or reverse tunnel.

| Direction | Test file | Android endpoint | Windows endpoint | Result |
| --- | ---: | ---: | ---: | --- |
| Windows → Android | 2,147,483,965 bytes, sparse zero file | 143.564 s · 14.27 MiB/s | 152.128 s · 13.46 MiB/s | Passed; receiver verified file and sender received final acknowledgement |
| Android → Windows | 2,147,483,965 bytes, sparse zero file | 157.570 s · 13.00 MiB/s | 149.159 s · 13.73 MiB/s | Passed; receiver verified size and SHA-256 `b4fac2c0e0986575b0957f35695323e54df0963fe390e6232fc291054eb0037d` |

Logs are in `tools/interop/logs/76f16ac2a2ed49d1872d32c74c79c308/` and `tools/interop/logs/69ee211beb6a4d298de765758512ecd2/`. These are one-run sanity checks using sparse zero files; the access-point band and channel were not recorded, so the results are not a multi-run performance baseline or an AirDrop comparison.

Use a physical Android phone and the Windows PC on the same Wi-Fi access point. Keep both devices close to the access point, turn off VPNs, and avoid guest Wi-Fi. Run both `-Transport WiFi` tests above. Record the phone model, Android version, PC Wi-Fi adapter, access point, band, channel width, and approximate signal strength.

Use a local test file larger than 2 GiB with varied data so the result is not dominated by a highly compressible all-zero file. For each direction, run three transfers of the same file. Record each total time and the average speed shown by FastShare. After each transfer, compare the source and destination SHA-256 hashes. Report the median speed for each direction alongside every run and hash result.

| Direction | File size | Run 1 | Run 2 | Run 3 | Median | Hashes match |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| Windows → Android |  |  |  |  |  |  |
| Android → Windows |  |  |  |  |  |  |

Only compare against AirDrop when the tested Apple devices use the same access point and comparable file and signal conditions. Do not present emulator results as Wi-Fi speed measurements.
