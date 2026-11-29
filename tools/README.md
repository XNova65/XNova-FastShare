# Connect a phone by scanning a QR code

For Android 11 or newer, with the phone and the computer on the same Wi-Fi. Needs `adb` and `pip install qrcode pillow`.

**Windows:** double-click `connect-phone.bat`.
**Any system:** `python tools/adb_qr_connect.py`

On the phone: **Settings > Developer options > Wireless debugging > Pair device with QR code**, then point the camera at the code.

| You want | Command |
|---|---|
| More time to scan (default 120 s) | `python tools/adb_qr_connect.py --timeout 300` |
| Reconnect a phone paired before (for example after its address changed) | `python tools/adb_qr_connect.py --reconnect` |
| No picture, only the code in the terminal | `python tools/adb_qr_connect.py --no-window` |

It exits with 0 when connected, 1 on an error, 2 when nobody scanned in time. It searches the network itself, because
`adb`'s own search can stop finding phones.

Pairing gives the computer debugging access to the phone. Only scan a code you started yourself, and turn Wireless
debugging off on the phone when you no longer need it.

Tests: `python -m unittest discover -s tools`
