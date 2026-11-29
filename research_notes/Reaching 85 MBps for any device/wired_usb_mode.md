# Wired USB transfer mode for FastShare (Android<->Windows, Android<->Android), no dev mode / ADB / root

Research date: 2026-11-29. Labels used: **[measured]** = a number someone actually measured; **[claim]** = vendor/marketing/forum statement; **[estimate]** = my inference. Research was cut short by a tool usage limit partway through (about 19 tool calls), so several points are listed as gaps rather than confirmed.

## 1. Apple's wired AirDrop: what is known

### Takeaway
Wired AirDrop is real, but the premise that it is new in iOS 27 with ~300 MB/s on 10 Gbps USB is **not confirmed** by anything I found. Guides from October 2024 already describe it (the transfer sheet shows "Using Wired Connection"). The iOS 27 (WWDC 2026) AirDrop speed-up that the press covered is a wireless one, credited to the N1 chip (Wi-Fi 7 / BT 6). Apple has not published how the wired path works.

### Cited Findings
- Wired AirDrop works on current iPhone, iPad and Mac, "even on older devices such as the iPhone 11". It needs a USB-C, USB-C-to-Lightning or similar cable, and the iPhone/iPad sheet shows "Using Wired Connection". On Mac the label may not appear. In one test a paused transfer resumed after replugging the cable; in a repeat test it did not and showed "AirDrop Failed". Guide dated 2024-10-24 (per search snippets; page returned 403, not read in full). — [iDownloadBlog](https://www.idownloadblog.com/2024/10/24/how-to-use-wired-airdrop-iphone-ipad-mac/)
- iOS 27: Apple promised up to 80% faster AirDrop, credited to the N1 wireless chip in the iPhone 17 series. One real-world test sent a 3.5 GB video: iOS 27 to iOS 26 took 2 min 11 s, iOS 27 to iOS 27 took 41 s (69% faster) **[measured]**. That works out to about 85 MB/s **[estimate, from those figures]**. The test did not say whether a cable was used. — [gagadget](https://gagadget.com/en/714503-apple-promised-80-faster-airdrop-in-ios-27-real-world-tests-say-69/); [securityonline](https://securityonline.info/ios-27-airdrop-speed-increase/); [iphones.ru](https://www.iphones.ru/iNotes/airdrop-v-ios-27-rabotaet-na-69-bystree-chem-v-ios-26)
- Apple Community users report the cable does not always get used ("sometimes uses wired connection, sometimes doesn't") — [Apple Discussions](https://discussions.apple.com/thread/255776726). A German Apple Community post says a USB-C cable does not speed AirDrop up — [Apple Community DE](https://communities.apple.com/de/thread/256198384)
- unwire.hk (2025-06-16): a 30 GB wireless AirDrop took about 10 min 36 s (≈48 MB/s **[estimate]**). The USB-C transfer was described as faster and steadier, but I could not read the exact wired figure (the page returned 403). — [unwire.hk](https://unwire.hk/2025/06/16/wire-airdrop/tips-2/)
- iPhones.ru: about 70 s from an iPhone 13 Pro to a Mac over USB-C-to-Lightning, and about 60 s from an iPad 10 to a Mac over USB-C. File sizes were not visible in the snippet. — [iphones.ru](https://www.iphones.ru/iNotes/kak-peredavat-dannye-mezhdu-iphone-i-mac-na-maksimalnoy-skorosti)
- Port limits matter: base iPhone 15 / 15 Plus USB-C is USB 2.0 (480 Mbps) — [MacRumors](https://www.macrumors.com/2023/08/25/ipad-and-mac-usb-c-port-speeds). One iPhone 15 Pro Max user saw about 280–320 Mbps (≈35–40 MB/s) to a Mac over a USB 3 cable **[measured, anecdotal]** — [Apple Discussions](https://discussions.apple.com/thread/255171403?page=1)

### Inferences
- Wired AirDrop probably runs over the IP-over-USB network interface Apple devices already bring up when connected and trusted (the same link Finder/Xcode use), with AirDrop simply preferring that interface. This is **[estimate]**: no Apple document found. The design lesson for FastShare is the same either way: reuse the existing TCP/TLS protocol over a cable-backed network link, rather than writing a separate file protocol.
- Even Apple's wired path falls back to USB 2.0 speed on USB 2.0 ports. Phones with USB 2.0 ports cannot get above ~40 MB/s over a cable no matter the mechanism.

### Gaps
- No primary source for "~300 MB/s on 10 Gbps USB" or for iOS 27 specifically changing wired AirDrop. Treat that premise as unverified.
- No Apple doc or WWDC note on the wired transport (NCM vs Apple-private USB Ethernet vs Thunderbolt networking), or on whether a "Trust This Computer" prompt is required. I could not confirm the Trust prompt.

## 2. USB mechanisms a normal Android app can actually use

### Takeaway
Ranked by fit for "no dev mode, no ADB, no root":
- **(a) Android Open Accessory (AOA).** The other side is USB host and the phone runs in accessory mode. A normal app gets bulk endpoints through `UsbManager`/`UsbAccessory`. This is the mechanism Google's own cable "Restore" uses, and it can go far beyond 100 MB/s on USB 3 phones. Windows needs a driver step, though.
- **(b) USB tethering (RNDIS/NCM).** The user must toggle it in Settings; apps cannot start USB tethering. After that, FastShare's existing TCP stack works unchanged.
- **(c) USB host mode / OTG.** The host phone talks to the other phone, usually via AOA, for Android<->Android.
- **(d) MTP.** OS-driven, slow per file, and not under app control.

### Cited Findings
**Tethering (TetheringManager)**
- API 36 (Android 16) added a public `startTethering(TetheringRequest, Executor, StartTetheringCallback)`. But the only public type constant listed is `TETHERING_WIFI`; no public `TETHERING_USB`. The docs note "Requires TETHER_PRIVILEGED or ACCESS_NETWORK_STATE" on event-callback methods. — [developer.android.com TetheringManager](https://developer.android.com/reference/android/net/TetheringManager)
- AOSP Connectivity commit: tethering APIs now need TETHER_PRIVILEGED (WRITE_SETTINGS dropped); "public callers must be Device Owner or Carrier App". — [AOSP gerrit mirror](https://gerrit.omnirom.org/plugins/gitiles/android_packages_modules_Connectivity/+/2782b3bddf2d6a125b685c9919ab82e36d00d15a%5E%21/Tethering); [Make Tethering public API for DO/Carrier apps](https://gerrit.omnirom.org/plugins/gitiles/android_packages_modules_Connectivity/+/2f37e818512d2e8e4101913c6550ba3f92af721f%5E%21)
- VPNHotspot (an open-source tethering tool) needs root or a /system/priv-app install for restricted tethering features. — [VPNHotspot GitHub](https://www.github.com/Mygod/VPNHotspot)
- RNDIS vs NCM: "most if not all Android devices released before 2024, with the exception of Google Pixel 6 and newer, are still using RNDIS" (for driver-free Windows compatibility). Windows 11 has NCM support; Windows 10 and earlier do not. — [postmarketOS issue](https://gitlab.com/postmarketOS/pmaports/-/issues/1797); [postmarketOS blog 2023-10-29](https://postmarketos.org/edge/2023/10/29/rndis-ncm). Pixel uses CDC NCM, called "significantly more efficient" **[claim]** — [GL.iNet forum](https://forum.gl-inet.com/t/slow-usb-tethering-on-gl-sft1200-with-android-11-phone/66477)
- Tethering throughput: one user saw a phone's USB-C tethered to a router's USB 3 port "top out around 200 Mbps" (≈25 MB/s), while a USB-C Ethernet adapter reached full speed **[measured, anecdotal; router CPU may be the bottleneck]**. — [OpenWrt forum](https://forum.openwrt.org/t/android-tethering-usb-3-vs-ethernet-speeds/161868); router CPU limits — [GL.iNet forum](https://forum.gl-inet.com/t/gl-mt3000-beryl-ax-usb-tethering-extremely-slow-vs-wifi-repeater/68346)

**AOA (accessory mode)**
- Protocol: host sends vendor control request 51 (Get Protocol), then 52 (identity strings), then 53 (Start). The phone re-enumerates as VID 0x18D1, PID 0x2D00 (or 0x2D01 with ADB) and the host uses bulk endpoints. AOA v2 (Android 4.1+) adds audio/HID PIDs 0x2D02–0x2D05. — [AOA 1.0](https://source.android.com/docs/core/interaction/accessories/aoa); [AOA 2.0](https://source.android.com/docs/core/interaction/accessories/aoa2)
- In accessory mode the attached accessory is USB host and powers the bus, and the app uses `UsbManager`/`UsbAccessory` streams. — [USB accessory overview](https://developer.android.com/develop/connectivity/usb/accessory)
- **Throughput [measured by vendor, in kernel commit messages]:**
  - vivo commit in Android common kernel (`f_accessory.c`, bug 373314134) enables bulk streams; the commit message states "The 5Gbps peak rate increases from 350MB/s to 400MB/s. The 10Gbps peak rate is increased from 500MB/s to 600MB/s." — [android.googlesource.com kernel/common 1fe91f86](https://android.googlesource.com/kernel/common/+/1fe91f863a7f6adfb5a0670df464283a7a0647f6)
  - A related commit ("Optimize the problem of slow transfer rate in USB accessory mode") says that with **Google Restore** in USB 3.2 mode the rate was "only about 140MB/s at 5Gbps", and at 10 Gbps it rose "from 220MB/s to 500MB/s". Per search snippet only; page returned 404, not read. — [Evolution-X kernel_xiaomi_garnet 43bb9f8](https://git.evolution-x.org/Evolution-X-Devices/kernel_xiaomi_garnet/commit/43bb9f846dd3)
  - These commits show that Google's own phone-to-phone cable restore runs over AOA accessory mode, and that phone vendors tune it for throughput. That makes AOA the "official" high-speed cable path on Android.
- App-side tips **[claim, Stack Overflow]**: a single `bulkTransfer` call returned at most 16384 bytes, and calling it directly lost about 1–2% of transfers; replies recommend queued `UsbRequest`. — [SO mirror](https://kiwix.lema.org/stackoverflow.com_en_all_2023-11/questions/9108548/android-usb-host-bulktransfer-is-losing-data)

**USB host mode (phone-to-phone)**
- Host mode is supported on Android 3.1+. In host mode the phone powers the bus and enumerates the other device. Apps should declare `android.hardware.usb.host`, because not all devices support it. — [USB host overview](https://developer.android.com/develop/connectivity/usb/host)
- Phone-to-phone with one phone as host and the other in accessory mode is a known developer attempt; the Stack Overflow thread had no working solution posted. — [SO mirror](https://kiwix.lema.org/stackoverflow.com_en_all_2023-11/questions/57648478/android-to-android-data-transfer-using-usb)
- Consumer phone-to-phone over a USB-C cable via MTP (receiver set to "File transfer") already works with no app. — [Wondershare guide](https://mobiletrans.wondershare.com/android-transfer/how-to-transfer-large-files-between-android-phones-for-free.html)

**MTP**
- MTP slows down between files because of per-file protocol overhead **[claim, blog]**. — [DEV Community](https://dev.to/hiyoyok/why-mtp-batch-transfers-slow-down-between-files-4m63). Pixel 4's MTP implementation gave "sub-par transfer speeds" — [Android Authority](https://www.androidauthority.com/google-pixel-problem-usb-c-file-transfer-1075286)

### Inferences
- **Tethering is the lowest-effort path.** FastShare's existing LAN discovery and TCP/TLS transfer should work unchanged over the `rndis0`/`ncm` interface (Windows gets a 192.168.x address via the phone's DHCP) **[estimate]**. The app can only deep-link to the Settings tether screen; the user must flip "USB tethering" on every connect.
  - Side effects: Windows may route internet through the phone (metered data; FastShare could warn about this), and some carriers run entitlement checks.
  - Speed is capped by USB 2.0 on most mid-range phones, and RNDIS adds overhead: expect ~20–35 MB/s on USB 2.0 **[estimate]**.
- **AOA is the high-speed path, and it is how Google does it.** Requirements: a USB 3 phone port, and a host that can send control requests 51/52/53.
  - On Windows that is the problem (see section 5).
  - Android<->Android: the host-role phone's app can send 51/52/53 through `UsbDeviceConnection.controlTransfer` after the user grants `UsbManager.requestPermission`. No ADB is needed **[estimate, consistent with AOA spec + host API docs]**.
- Which phone becomes host with a C-to-C cable depends on Type-C dual-role toggling, so it is effectively random. The user can change it in Settings > USB preferences ("USB controlled by"). Apps cannot swap roles: `UsbPort` role-swap is a system API **[estimate; not verified in this session]**.

### Gaps
- Not confirmed: whether a third-party host-mode app can send AOA control requests to a phone whose USB mode is "charging only" (some builds may not answer AOA requests while locked or in "No data transfer" mode).
- No measured AOA throughput on a USB 2.0 phone. Bulk on High-Speed is usually ~35–40 MB/s **[estimate, general USB knowledge]**.
- No measured NCM vs RNDIS tethering numbers on Android 14–16 against a Windows host.
- Did not confirm which Android version, if any, switched mainstream (non-Pixel) devices to NCM tethering by default, or what "USB 3 data role" changes landed in Android 14–16.

## 3. Real throughput limits (USB 2.0 vs USB 3.x, storage)

### Takeaway
Both test phones (Redmi 9 Power and Galaxy M35) have **USB 2.0** ports, so a cable cannot beat ~35–40 MB/s on them. That is below a good Wi-Fi Direct / 5 GHz link. The 85 MB/s target is reachable over a cable only on phones with USB 3.x ports, which are mostly flagships.

### Cited Findings
- Redmi 9 Power: "USB Type-C 2.0, OTG" — [GSMArena](https://m.gsmarena.com/xiaomi_redmi_9_power-10616.php); [Gizmochina](https://www.gizmochina.com/product/xiaomi-redmi-9-power/)
- Galaxy M35: "USB Type-C 2.0, OTG" — [GSMArena](https://www.gsmarena.com/samsung_galaxy_m35-13006.php); Samsung India lists USB 2.0 — [Samsung IN](https://www.samsung.com/in/multistore/incs/feature.SM-M356BDBBINS); review confirms speed "capped at USB 2.0" — [TurboVS](https://www.turbovs.com/review/samsung-galaxy-m35-5g-4875)
- USB 2.0 = 480 Mbit/s, which is 60 MB/s theoretical — [MacRumors](https://www.macrumors.com/2023/08/25/ipad-and-mac-usb-c-port-speeds). An iPhone 15 Pro Max to Mac transfer measured about 280–320 Mbps (≈35–40 MB/s) **[measured, anecdotal]** — [Apple Discussions](https://discussions.apple.com/thread/255171403?page=1)
- On USB 3.x phones, AOA reaches 350–600 MB/s at peak **[vendor measured]** — [kernel commit](https://android.googlesource.com/kernel/common/+/1fe91f863a7f6adfb5a0670df464283a7a0647f6)
- Bundled cables can be the weak link: the S25 Ultra's in-box cable supports fast charging but not faster data, per MKBHD (cited on a forum) — [Android Central forum](https://forums.androidcentral.com/threads/wired-or-bluetooth-smart-switch.1087071/post-7287906)

### Inferences
- With USB 2.0 phones (most budget/mid-range devices, including both test phones), the main win from wired mode is **reliability and zero radio setup**, not speed. Expect ~30–38 MB/s via AOA and ~20–35 MB/s via tethering **[estimate]**.
- At USB 3 speeds, storage write (UFS 2.2 sustained writes, and scoped-storage/MediaStore overhead) becomes the next limit, probably well under 400 MB/s on mid-range phones **[estimate; no source found]**.

### Gaps
- No measured AOA or tethering MB/s on the specific test phones. Test on device.
- No list of 2025–2026 mid-range phones with USB 3 ports.

## 4. Existing apps and projects

### Takeaway
The big vendors (Google Restore, Samsung Smart Switch) ship cable modes. Google's runs on AOA. I found no open-source cable mode in LocalSend or KDE Connect, and the open-source AOA-on-Windows projects all require a driver swap or ADB.

### Cited Findings
- Google "Copy apps & data": a USB-C cable is the recommended option (per search snippets; pages not read). The snippet also claimed that on Pixel 8 and later the cable option is reached by tapping the copy screen five times. That sounds odd, so treat it as unverified. "Not all USB-C cables can transfer data". — [Pixel Help 7129955](https://support.google.com/pixelphone/answer/7129955?hl=en); [Android Help 13761358](https://support.google.com/android/answer/13761358). A 2024 teardown found "MultiTransportD2dTransport" (Wi-Fi plus cable at the same time); not confirmed shipped. — [9to5Google](https://9to5google.com/2024/05/06/android-data-transfer-restore-upgrades/); [TechRadar](https://www.techradar.com/computing/software/google-is-working-on-a-faster-android-setup-process-that-uses-wi-fi-and-a-cable)
- Google Restore uses accessory mode and reached about 140 MB/s (5 Gbps) and 220 MB/s, later 500 MB/s (10 Gbps), per a vendor kernel commit **[measured by vendor]**. — [Evolution-X mirror](https://git.evolution-x.org/Evolution-X-Devices/kernel_xiaomi_garnet/commit/43bb9f846dd3)
- Samsung Smart Switch, one 93 GB test on a Galaxy S21 Ultra (2023): Wi-Fi Direct about 6.9 MB/s, USB-C cable about 19.5 MB/s, PC about 17 MB/s **[measured, single blog]**. — [blog](https://askanythingonlinehere.blogspot.com/2023/03/samsung-smart-switch-2023-how-long-it.html). Samsung's cable instructions — [Samsung US](https://www.samsung.com/us/support/answer/ANS10001410)
- Open-source AOA host projects on Windows:
  - [winusb-usbaudio](https://github.com/nothingstopsme/winusb-usbaudio) puts the phone into accessory mode through the ADB interface, so it needs Developer options.
  - [android_open_accessory_lib](https://github.com/schroeder-/android_open_accessory_lib) ships a libusb INF because "Windows won't find a driver" for the accessory device.
  - [login-relay](https://github.com/clippycoder/login-relay) uses adb.
- gnirehtet (reverse tethering) needs ADB — [gnirehtet issue](https://www.github.com/Genymobile/gnirehtet/issues/520)

### Inferences
- Smart Switch's ~19.5 MB/s cable number means even a basic USB 2.0 implementation in FastShare could match or beat it.

### Gaps
- Did not verify whether LocalSend or KDE Connect have any cable mode (none known to me). scrcpy uses ADB, so it is excluded.
- Smart Switch's cable protocol is unknown (probably AOA or MTP plus a private channel). No source.

## 5. Windows side: drivers, libraries, permissions

### Takeaway
The hard blocker for Android<->Windows AOA: Windows binds a normal phone to its in-box MTP (WPD) driver, which a user-mode WinUSB/libusb app cannot use to send the AOA vendor control requests. After the switch, the accessory device (18D1:2D00) has **no driver**, and a stock phone has no Microsoft OS (WCID) descriptor that would auto-load WinUSB. FastShare would therefore need a one-time admin install of a WinUSB INF matched to the device IDs. Tethering, by contrast, needs no driver: RNDIS/NCM drivers ship with Windows.

### Cited Findings
- "libusb can only open devices that use the WinUSB driver, and Windows' stock phone driver (MTP) isn't one". After the switch, "Android Accessory Interface" (18D1:2D00–2D05) also needs WinUSB. Swapping the driver with Zadig "takes over" normal file transfer until the driver is restored. — [login-relay](https://github.com/clippycoder/login-relay)
- "At the first time your device is changed into open accessory, Windows won't find a driver" (the project ships `libusb_device.inf`). — [android_open_accessory_lib](https://github.com/schroeder-/android_open_accessory_lib); [INF](https://github.com/schroeder-/android_open_accessory_lib/blob/master/windows%20driver/libusb_device.inf)
- WinUSB is an in-box generic driver. Since Windows 8.1, Microsoft OS descriptors in device firmware make WinUSB load automatically, but that applies to a device's own firmware, not a stock Android phone. — [Microsoft WinUSB intro](https://learn.microsoft.com/en-us/windows-hardware/drivers/usbcon/winusb); [Wikipedia WinUSB](https://en.wikipedia.org/wiki/WinUSB); [libusb FAQ](https://github.com/libusb/libusb/wiki/FAQ); [avrdude wiki on libusb for Windows](https://github.com/avrdudes/avrdude/wiki/The-story-on-libusb-for-Windows)
- Windows 11 includes an NCM class driver, and RNDIS works in-box. — [postmarketOS](https://postmarketos.org/edge/2023/10/29/rndis-ncm); [MS Q&A on NCM class driver](https://learn.microsoft.com/en-za/answers/questions/1531925/difference-in-usb-ncm-class-driver-behavior-for-wi)

### Inferences
- A FastShare Windows AOA mode would need:
  1. A signed driver package (INF plus catalog) that installs WinUSB for `USB\VID_18D1&PID_2D00/2D01`, installed once with admin rights (pnputil or libwdi). Matching the accessory PID only, not the phone's MTP ID, avoids breaking Explorer file transfer.
  2. A way to send 51/52/53 to a phone held by the MTP driver. User mode cannot do this without replacing the driver for that phone's VID/PID, which breaks MTP. This is the main reason AOA on Windows is impractical for a consumer app **[estimate, consistent with sources]**.
- .NET options: LibUsbDotNet (wraps WinUSB/libusb-1.0), or direct WinUSB P/Invoke (`WinUsb_Initialize`, `WinUsb_ReadPipe`). Not verified this session.
- PC USB-C ports are normally host-only, so "PC as USB device" is not an option. USB4/Thunderbolt networking is PC-to-PC only **[estimate]**.

### Gaps
- Not tested: whether WPD/MTP pass-through (`IPortableDevice` SendCommand / MTP vendor extensions) could trigger AOA without a driver swap. Caveat: AOA requests 51/52/53 are USB vendor control transfers on endpoint 0, while WPD exposes MTP operations over bulk pipes. This is therefore unlikely to work and should not be presented as a promising workaround **[estimate]**.
- Driver signing cost and path (attestation signing via Microsoft Partner Center) for an open-source project: not researched.

## 6. User prompts on Android and how to minimize taps

### Takeaway
- **Tethering:** about 2–3 taps per connection: open the notification or Settings deep link, then the USB tethering toggle. It may also need the "USB preferences" mode chooser.
- **AOA (accessory side):** if the app declares a `USB_ACCESSORY_ATTACHED` intent filter matching FastShare's identity strings, it gets permission automatically once the user lets it handle the intent (documented). With the system's "use by default" choice remembered, later connects should need zero taps **[estimate: dialog wording and persistence not verified]**.
- **Host side (Android<->Android):** the same documented automatic permission applies via a `USB_DEVICE_ATTACHED` filter. Otherwise the app gets a `requestPermission` dialog.

### Cited Findings
- Accessory guide, quoted: "If your application uses an intent filter to discover accessories as they're connected, it automatically receives permission if the user allows your application to handle the intent." Otherwise the app must call `requestPermission()`, which shows a dialog, and the result arrives as `EXTRA_PERMISSION_GRANTED`. Page read on 2026-11-29. — [USB accessory overview](https://developer.android.com/develop/connectivity/usb/accessory)
- Host guide uses the same wording for devices: "If your application uses an intent filter to discover USB devices as they're connected, it automatically receives permission if the user allows your application to handle the intent." — [USB host overview](https://developer.android.com/develop/connectivity/usb/host)
- The exact dialog wording ("Open <app> to handle…", "Always open by default" checkbox) is from my memory of AOSP UsbConfirmActivity. I did not verify it this session **[unverified]**.
- AOA identity strings (manufacturer, model, version, URI, serial) sent via request 52 are what the phone matches against the app's accessory filter. If no app matches, it can offer the URI (e.g. a Play/GitHub link). — [AOA 1.0](https://source.android.com/docs/core/interaction/accessories/aoa)

### Inferences
- **Background, zero-tap goal:** with the "use by default" choice remembered, the `USB_ACCESSORY_ATTACHED` intent launches FastShare's activity, which can hand the accessory file descriptor to the foreground TransferService. Receiving can then run with no further taps, with the app otherwise closed. This matches the project's "receiver app closed" goal **[estimate]**. Tethering cannot be zero-tap.
- Android<->Android: once both phones have accepted the "always" defaults, plugging in the cable is the only action. The remaining random factor is which phone becomes host.

### Gaps
- Exact dialog text and whether "always" persists across reboots on Samsung One UI and HyperOS: not verified.

## 7. Recommended design

### Takeaway
1. Ship tethering-based "cable mode" first, because it needs no driver and no new protocol.
2. Add AOA for Android<->Android, since Google Restore already proves AOA is the high-speed cable path.
3. Treat AOA to Windows as blocked until a driver-free way to send the trigger exists.
4. On the USB 2.0 test phones, wired mode is about reliability, not 85 MB/s.

### Cited Findings
- Apps cannot start USB tethering: public callers must be Device Owner or Carrier App, and no public `TETHERING_USB` exists. — [TetheringManager](https://developer.android.com/reference/android/net/TetheringManager); [AOSP commit](https://gerrit.omnirom.org/plugins/gitiles/android_packages_modules_Connectivity/+/2782b3bddf2d6a125b685c9919ab82e36d00d15a%5E%21/Tethering)
- AOA peak rates of 350–600 MB/s on USB 3 **[vendor measured]** — [kernel commit](https://android.googlesource.com/kernel/common/+/1fe91f863a7f6adfb5a0670df464283a7a0647f6). Google Restore over accessory mode: 140 MB/s at 5 Gbps, 220 then 500 MB/s at 10 Gbps (per search snippet; page not read) — [Evolution-X mirror](https://git.evolution-x.org/Evolution-X-Devices/kernel_xiaomi_garnet/commit/43bb9f846dd3)
- Smart Switch cable about 19.5 MB/s **[measured, single blog]** — [blog](https://askanythingonlinehere.blogspot.com/2023/03/samsung-smart-switch-2023-how-long-it.html)
- Both test phones are USB 2.0 — [GSMArena Redmi 9 Power](https://m.gsmarena.com/xiaomi_redmi_9_power-10616.php); [GSMArena M35](https://www.gsmarena.com/samsung_galaxy_m35-13006.php)
- Windows AOA needs a WinUSB driver swap — [login-relay](https://github.com/clippycoder/login-relay); [android_open_accessory_lib](https://github.com/schroeder-/android_open_accessory_lib)
- Intent-filter launch grants USB permission automatically — [USB accessory overview](https://developer.android.com/develop/connectivity/usb/accessory)

### Inferences
1. **Phase 1, "Cable (tethering)" mode for Android<->Windows.**
   - The Android app shows a "Connect by cable" helper that deep-links to the tether settings.
   - The Windows app watches for a new RNDIS/NCM adapter and runs existing LAN discovery and TLS transfer on it, pinned to that interface.
   - No new protocol and no driver. Limits: user toggles every time; possible metered internet routing; ~20–35 MB/s on USB 2.0 phones **[estimate]**.
2. **Phase 2, AOA for Android<->Android.**
   - The host phone's app sends 51/52/53 to the peer.
   - The peer's FastShare is launched by the accessory intent, and the FastShare framing protocol runs over bulk endpoints with queued `UsbRequest`s and large buffers.
   - This is what Google Restore uses: 140–500 MB/s on USB 3, ~35–40 MB/s on USB 2.0 **[vendor measured / estimate]**.
3. **Phase 3 (optional), AOA for Windows** only if an MTP pass-through trigger works or a signed WinUSB INF for 18D1:2D00 can be shipped. Otherwise Windows stays on tethering.
4. **Be honest about the test phones.** Redmi 9 Power and Galaxy M35 are USB 2.0, so wired cannot reach 85 MB/s on them. Wired mode is about reliability and zero-pairing there; 85 MB/s-plus over a cable needs USB 3.x phones.

### Gaps
- Android<->Android over tethering: whether stock Android can act as a USB Ethernet host (cdc_ncm/rndis_host in GKI kernels) for another phone's tether is unverified. Without that, Phase 1 is Windows-only.
- Not checked: whether wired Android Auto (a well-known AOA user on stock phones) shows that AOA works with no developer mode and with the phone in "charging only" mode.
- No on-device measurements yet. Measure AOA and tethering MB/s Redmi -> M35 and phone -> PC before committing.
