<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/banner-dark.png">
  <source media="(prefers-color-scheme: light)" srcset="docs/assets/banner-light.png">
  <img alt="FastShare: files at the speed of your Wi-Fi" src="docs/assets/banner-dark.png" width="full">
</picture>

<br/>

<p align="center">
  <a href="#speed"><img src="docs/assets/btn-speed.png" alt="Speed" height="38"></a>
  <a href="#how-it-works"><img src="docs/assets/btn-how.png" alt="How it works" height="38"></a>
  <a href="docs/protocol/FASTSHARE_V1.md"><img src="docs/assets/btn-docs.png" alt="Docs" height="38"></a>
  &nbsp;
  <a href="https://github.com/XNova65/XNova-FastShare/releases/latest"><img src="docs/assets/btn-download.png" alt="Download" height="38"></a>
</p>

<p align="center">
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white">
  <img alt="Windows 10 and 11" src="https://img.shields.io/badge/Windows-10%20%7C%2011-0078D4?style=flat-square&logo=windows11&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white">
  <img alt=".NET 10" src="https://img.shields.io/badge/.NET-10-512BD4?style=flat-square&logo=dotnet&logoColor=white">
  <a href="LICENSE"><img alt="MIT license" src="https://img.shields.io/badge/license-MIT-8A6CFF?style=flat-square"></a>
</p>

FastShare moves files between **Android phones** and **Windows PCs** over a private, direct Wi-Fi link: no router in the
middle, no cloud, no cable and no account. Tap a nearby device, the other side accepts, and the file goes straight
across at the full speed of the two radios. It receives with the app closed, verifies every file and picks up where it
left off if the connection drops. MIT licensed.

```text
● you tap "My PC"                  Send ▸ choose files ▸ tap a device
│
● they tap Accept                  your own devices accept on their own
│
● private 5 GHz Wi-Fi Direct link  up to 4 encrypted connections at once
│
✓ saved and checked                SHA-256 verified, resumable
```

**Tap, accept, done. That's the whole flow.**

<p align="center">
  <img src="docs/assets/demo.gif" alt="A real recording: a Windows PC sends a 1.05 GB file to a Galaxy M35 over the direct link at about 74 MB/s" width="100%">
  <br/>
  <sub>Real recording, not sped up: a 1.05 GB file from a Windows 11 PC to a Galaxy M35 over the direct link in 14 s (about 74 MB/s).</sub>
</p>

<br/>

# Send files like they're next to you.

<a id="how-it-works"></a>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/fig-how-dark.png">
  <source media="(prefers-color-scheme: light)" srcset="docs/assets/fig-how-light.png">
  <img alt="How a file travels: sender, accept, private link, receiver" src="docs/assets/fig-how-dark.png">
</picture>

- **Direct link, not the router.** Phones and PCs open a private Wi-Fi Direct link on 5 GHz for the transfer, and both keep their normal Wi-Fi.
- **Anyone can send, you decide.** Your paired devices send without asking. Anyone else needs one tap on **Accept**, and then gets the same fast link.
- **Works with the app closed.** A liquid progress bar floats over whatever you're doing while files arrive.
- **Nothing is trusted blindly.** Every connection is pinned TLS 1.3, and every file is checked with SHA-256 before it is saved.
- **Big transfers survive.** A dropped link resumes where it stopped instead of starting again.
- **Every file looks like itself.** Photos and videos show the picture, APKs show the app's own icon, PDFs show the first page; anything else gets a clear icon for its type.
- **Updates itself.** Both apps check this repository's Releases. The PC downloads quietly and restarts into the new version with one click; the phone shows Update and Android asks once to confirm.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/fig-routes-dark.svg">
  <source media="(prefers-color-scheme: light)" srcset="docs/assets/fig-routes-light.svg">
  <img alt="Which route your files take: phone to phone and phone to PC use the direct Wi-Fi link and fall back to the router; a paired PC with no shared Wi-Fi is woken over Bluetooth, then the direct link carries the files" src="docs/assets/fig-routes-dark.svg" width="100%">
</picture>

# See it on your devices

<p align="center">
  <img src="docs/assets/hero.png" alt="The Windows app sending at full speed while FastShare on an Android phone receives, both with the ring and circle of light" width="100%">
</p>

### Android

<p align="center">
  <img src="docs/assets/screens-android.png" alt="Android: send screen, receiving at full speed, received and verified, updates and about" width="100%">
</p>

<sub>Pick files and a nearby device · receiving at full speed · every file verified · updates and about</sub>

### Windows

<p align="center">
  <img src="docs/assets/screens-windows.png" alt="Windows: send page, received and verified, my devices, settings" width="100%">
</p>

<sub>Drop files to send, each with its real icon · updates and about · your own devices · settings</sub>

# Which FastShare do I need?

| | You get | Runs on |
|---|---|---|
| [**Path 1: Android app**](#path-1-android-app) | Send and receive with phones and PCs, in the background | Android 8.0 or newer |
| [**Path 2: Windows app**](#path-2-windows-app) | Drag and drop to phones, receive in the tray, browse from the phone | Windows 10 or 11, x64 |
| [**Path 3: From source**](#path-3-build-from-source) | Build, change and test everything yourself | Android Studio, .NET 10 SDK |

# Quickstart

## Path 1: Android app

Download `FastShare.apk` from the **[latest release](https://github.com/XNova65/XNova-FastShare/releases/latest)**,
open it and allow the install. Open FastShare once and allow nearby devices; after that it receives on its own.
New versions show up in **Settings → Updates** and as a notification; Android asks you to confirm each install.

## Path 2: Windows app

Download `FastShare-win-Setup.exe` from the **[latest release](https://github.com/XNova65/XNova-FastShare/releases/latest)**
and run it. Drop files on the window, or choose a phone and send. FastShare updates itself in the background and asks
before it restarts into a new version.

## Path 3: Build from source

```powershell
git clone https://github.com/XNova65/XNova-FastShare.git
cd XNova-FastShare

.\gradlew.bat assembleDebug                      # Android  →  app/build/outputs/apk/debug/app-debug.apk

dotnet publish windows/FastShare.Windows/FastShare.Windows.csproj -c Release -r win-x64 `
  --self-contained true -p:PublishSingleFile=true -o dist/windows   # Windows  →  dist/windows/
```

| Command | What it checks |
|---|---|
| `.\gradlew.bat testDebugUnitTest` | Android unit tests |
| `dotnet test windows/FastShare.sln` | Windows app and protocol tests |
| [`docs/TESTING_AND_BENCHMARKS.md`](docs/TESTING_AND_BENCHMARKS.md) | Real-device speed tests |

<a id="speed"></a>

# Speed

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/fig-speed-dark.png">
  <source media="(prefers-color-scheme: light)" srcset="docs/assets/fig-speed-light.png">
  <img alt="Measured speed: 89 MB/s PC to phone, 31 to 37.5 MB/s phone to phone, 5 to 15 MB/s through the router" src="docs/assets/fig-speed-dark.png">
</picture>

The slower radio of the two devices sets the ceiling. A single-antenna Wi-Fi 5 phone tops out near 40–45 MB/s in any
app; FastShare reaches about 87–89% of that raw limit on our test pair. Two Wi-Fi 6 devices with two antennas go far
beyond it. The full measurements and research are in [`reports/`](reports).

### Tested devices

Real sends on real devices, timed by the receiver. Your pair isn't here? [Tell us how it went](https://github.com/XNova65/XNova-FastShare/issues/new?template=device_report.yml),
whether it worked or not, and it goes in this table.

| From | To | Direct link | Speed |
|---|---|---|---|
| Windows 11 PC (Intel BE200, Wi-Fi 7) | Galaxy M35 (Android 17) | Yes, every time | 74–89 MB/s (1.05 GB in 14 s) |
| Galaxy M35 | Windows 11 PC (Intel BE200) | Yes | 58 MB/s |
| Galaxy M35 | Redmi 9 Power | Yes, every time (about 2.5 s to set up) | 33–37 MB/s |
| Redmi 9 Power | Galaxy M35 | Yes; the first try sometimes stalls and the retry links (3 s usually, 6–8 s when it stalls) | 31–36 MB/s |
| Redmi 9 Power on 2.4 GHz Wi-Fi | Galaxy M35 on 5 GHz | Yes, the link itself runs on 5 GHz | 13–18 MB/s |
| Any two phones on different Wi-Fi networks | | Not yet: both need the same Wi-Fi to find each other | |

Both phones here have one-antenna Wi-Fi 5 radios, which is why phone to phone tops out in the 30s.

## Docs, protocol and research

The wire format is in [`docs/protocol/FASTSHARE_V1.md`](docs/protocol/FASTSHARE_V1.md). Design notes live in
[`docs/`](docs), and every speed decision is backed by a report in [`reports/`](reports).

# FAQ

<details>
<summary><b>Does it need the internet or an account?</b></summary>
<br/>
No. Devices find each other on the local network and move files over a direct Wi-Fi link. Nothing leaves your devices.
</details>

<details>
<summary><b>Can someone send me files without asking?</b></summary>
<br/>
Only devices you paired yourself. Everyone else needs you to tap Accept, and that permission covers only those exact
files, from that device, for two minutes. Turn on "Only my devices" to refuse strangers completely.
</details>

<details>
<summary><b>Is it really faster than Quick Share or AirDrop?</b></summary>
<br/>
On the same hardware, all three are limited by the Wi-Fi radio. FastShare gets close to that limit and works across
Android and Windows. The numbers above are measured, not promised.
</details>

<details>
<summary><b>What happens if the connection drops?</b></summary>
<br/>
The transfer stops cleanly and resumes from where it stopped next time. Incomplete files stay private until they finish.

A resumed file is still checked whole: the receiver runs SHA-256 over every byte, the ones saved before the drop and
the new ones, and compares it with the sender's. If it doesn't match, the saved bytes are thrown away so no retry can
build on them.

A device that isn't paired gets a fresh two minutes after a drop to try again, for the same files only. Anything new
needs a new Accept.
</details>

<details>
<summary><b>How do updates work?</b></summary>
<br/>
Both apps check this repository's Releases once a day. The Windows app downloads the update in the background and
restarts into it when you click. The Android app downloads the APK, checks it against GitHub's SHA-256, and Android asks
you to confirm the install. Releases are built and signed automatically when a version tag is pushed.
</details>

<details>
<summary><b>Does it work on iPhone?</b></summary>
<br/>
Not today. FastShare is built for Android and Windows.
</details>

## Project layout

| Folder | What's inside |
|---|---|
| [`app/`](app) | Android app, Kotlin and Jetpack Compose |
| [`windows/`](windows) | Windows app, protocol library and tests, .NET 10 and WPF |
| [`docs/`](docs) | Protocol, design notes, benchmarks |
| [`reports/`](reports) | Speed and link research |
| [`tools/`](tools) | Helper scripts, such as connecting a phone for debugging by QR code |

## Citation

If you use FastShare in your research or project, please cite:

```bibtex
@software{fastshare2026,
  author    = {XNova65},
  title     = {FastShare: Direct Wi-Fi file sharing between Android and Windows},
  year      = {2026},
  publisher = {GitHub},
  url       = {https://github.com/XNova65/XNova-FastShare}
}
```

<br/>

<div align="center">

**Tap a device. It's already there.**

<br/>

Made with ❤️ by **[XNova65](https://github.com/XNova65)** · [MIT License](LICENSE)

</div>
