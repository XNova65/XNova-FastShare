# Our own measurements (this repo, owner's hardware, 2026-11-24)

Measured live with the real apps over adb on the owner's setup. Windows 11 PC (MS234, Wi-Fi 192.168.0.106) and two phones on the same 5 GHz router SSID: Samsung SM-M356B (Android 17, 192.168.0.105) and Redmi M2010J19SI (Android 12, 192.168.0.102). All transfers verified byte-identical by SHA-256.

## Results

| Test | Result |
|---|---|
| Phone -> PC, 40 MB, "Wi-Fi only" mode (router Wi-Fi) | Network 1975 ms, read 61 ms, hash 32 ms, total 2072 ms = about 20 MB/s. Launch to done about 6 s (2.6 s of that is the LAN scan). |
| Phone -> PC, 40 MB, "Fastest" (always Wi-Fi Direct) mode, original code | About 60 s tap to done. The phone waited up to 40 s ("Linking...") for a Wi-Fi Direct link before sending anything. On the PC, Wi-Fi Direct discovery took 5-43 s, connect attempts failed with HRESULT 0x80070288 and 0x8007001F, the phone tore down and rebuilt its group between sends ("ending a leftover Wi-Fi Direct link", "replacing a stale held link"). |
| Same, after capping the wait at about 40 ms per MB (2 s for 40 MB) | Total 25 s. Wait 2 s, then the router send ran at only about 2.4 MB/s (17 s for 40 MB) because the PC was still forming the Wi-Fi Direct link at the same time on the same Wi-Fi radio. Router send alone is 8x faster (2 s). So link formation throttles the normal transfer. |
| PC -> phone, 3 files 34 MB total, over an already-held Wi-Fi Direct link (192.168.49.x) | Done in 3.9 s (including about 2 s to bring the link up). MIME types correct. SHA-256 identical. |
| PC -> phone, offered 5 TB sparse file | Phone refused before any prompt with "Not enough space on the receiver" (new free-space check works). |
| Wi-Fi Direct first-link formation observed on the PC | 5-9 s when the phone was freshly visible, 26 s and 43 s on other runs, with 10 s failed first attempts. The code comment says the first link after PC start can take up to about 30 s and later ones 2-4 s. |

## Settings found
- Samsung phone was set to "Fastest" (always Wi-Fi Direct). PC was "Auto". Auto only uses a link at 100 MB or more (original constant); now 250 MB, and Fastest 64 MB.
- The app proactively forms a Wi-Fi Direct link to a paired PC when it is on screen (design: "so transfers start at full speed"), which competes with early sends for the Wi-Fi radio.

## Code facts
- Phone->PC send path: deliver() in TransferController.kt. Windows: TurboCoordinator.cs / WifiDirectLink.cs.
- Wi-Fi Direct on Windows uses WiFiDirectDevice.FromIdAsync with GroupOwnerIntent=0 (phone is group owner).
- Phone-to-phone path (Android to Android) is marked "in progress" in the last commit and was NOT measured here: the second phone could not be driven in these tests.
- Link speeds the app itself states in the UI: router about 15 MB/s, Wi-Fi Direct up to about 75 MB/s.
- Break-even math: waiting W seconds for a 75 MB/s link only beats sending at 20 MB/s when W < size x (1/20 - 1/75) = 0.037 s per MB. So 40 MB saves about 1.5 s at most; 1 GB saves about 37 s.
