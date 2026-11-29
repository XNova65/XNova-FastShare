#!/usr/bin/env python3
"""Connect an Android phone to adb by scanning a QR code (Android 11 or newer, phone and computer on the same Wi-Fi).

    python tools/adb_qr_connect.py                 show a code, wait up to 2 minutes for the phone to scan it
    python tools/adb_qr_connect.py --timeout 300   wait up to 5 minutes
    python tools/adb_qr_connect.py --reconnect     no code: reconnect phones that were paired before (their address changed)

On the phone: Settings > Developer options > Wireless debugging > Pair device with QR code.

Needs adb, plus "pip install qrcode pillow" for the code. The pairing password is random, used once and never printed as
text. Pairing gives this computer debugging access to the phone: only scan a code you started yourself.

Exit status: 0 connected, 1 something went wrong, 2 nobody scanned in time.
"""
import argparse
import os
import secrets
import select
import shutil
import socket
import string
import struct
import subprocess
import sys
import tempfile
import time

PAIRING = "_adb-tls-pairing._tcp.local"
CONNECT = "_adb-tls-connect._tcp.local"
MDNS = ("224.0.0.251", 5353)


# ---- the code ----------------------------------------------------------------------------------------------------------

def new_pairing():
    """A fresh service name and password for one pairing."""
    letters = string.ascii_letters + string.digits
    pick = lambda count: "".join(secrets.choice(letters) for _ in range(count))
    return "adbqr-" + pick(10), pick(12)


def qr_payload(service, password):
    """The text Android's "Pair device with QR code" expects (the same one Android Studio shows)."""
    return f"WIFI:T:ADB;S:{service};P:{password};;"


# ---- finding phones on the network (mDNS). adb has its own search, but it can silently stop finding anything -----------

def _name(text):
    return b"".join(bytes([len(part)]) + part.encode() for part in text.split(".")) + b"\0"


def discovery_query():
    """One question for both kinds of service, asking each phone to answer us directly."""
    questions = b"".join(_name(kind) + struct.pack(">HH", 12, 0x8001) for kind in (PAIRING, CONNECT))
    return struct.pack(">HHHHHH", 0, 0, 2, 0, 0, 0) + questions


def _read_name(data, at):
    labels, end, jumps = [], None, 0
    while True:
        length = data[at]
        if length & 0xC0 == 0xC0:
            jumps += 1
            if jumps > 20:
                raise ValueError("a name that points to itself")
            end = at + 2 if end is None else end
            at = ((length & 0x3F) << 8) | data[at + 1]
            continue
        if length == 0:
            return ".".join(labels), at + 1 if end is None else end
        labels.append(data[at + 1:at + 1 + length].decode("utf-8", "replace"))
        at += 1 + length


def _parse(data):
    """(wireless-debugging instance names, {name: port}) in one reply. Anything malformed gives nothing."""
    instances, ports = set(), {}
    try:
        questions, answers, authority, extra = struct.unpack(">HHHH", data[4:12])
        at = 12
        for _ in range(questions):
            _, at = _read_name(data, at)
            at += 4
        for _ in range(answers + authority + extra):
            owner, at = _read_name(data, at)
            kind, _, _, size = struct.unpack(">HHIH", data[at:at + 10])
            at += 10
            if kind == 12 and owner in (PAIRING, CONNECT):
                instances.add(_read_name(data, at)[0])
            elif kind == 33:
                ports[owner] = struct.unpack(">H", data[at + 4:at + 6])[0]
            at += size
    except (IndexError, ValueError, struct.error):
        return set(), {}
    return instances, ports


def services_in(data):
    """{instance name: port} for the wireless-debugging services described in one reply."""
    instances, ports = _parse(data)
    return {name: ports[name] for name in instances if name in ports}


def _local_addresses():
    found = set()
    try:
        found.update(row[4][0] for row in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET))
    except OSError:
        pass
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.connect(MDNS)                       # sends nothing; shows which network card would be used
            found.add(probe.getsockname()[0])
    except OSError:
        pass
    return sorted(address for address in found if not address.startswith("127."))


def discover(seconds):
    """[(instance, ip, port)] of the wireless-debugging services that answer within [seconds]."""
    sockets = []
    for address in _local_addresses():
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.bind((address, 0))
            sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(address))
            sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 255)
            sockets.append(sock)
        except OSError:
            pass
    senders, ports = {}, {}
    try:
        until, ask_again = time.time() + seconds, 0.0
        while sockets and time.time() < until:
            if time.time() >= ask_again:
                for sock in sockets:
                    try:
                        sock.sendto(discovery_query(), MDNS)
                    except OSError:
                        pass
                ask_again = time.time() + 1.5
            for sock in select.select(sockets, [], [], 0.3)[0]:
                try:
                    data, (ip, _) = sock.recvfrom(9000)
                except OSError:
                    continue
                instances, found_ports = _parse(data)
                senders.update((name, ip) for name in instances)
                ports.update(found_ports)
    finally:
        for sock in sockets:
            sock.close()
    return [(name, ip, ports[name]) for name, ip in senders.items() if name in ports]


def pairing_address(found, service):
    """(ip, port) of the phone that scanned OUR code, or None. Other phones offering pairing are never touched."""
    return next(((ip, port) for name, ip, port in found if name == f"{service}.{PAIRING}"), None)


def connect_addresses(found, host=None):
    """[(ip, port)] offering a connection, only on [host] when given."""
    return sorted((ip, port) for name, ip, port in found if name.endswith(CONNECT) and host in (None, ip))


# ---- adb ---------------------------------------------------------------------------------------------------------------

def find_adb():
    found = shutil.which("adb")
    if found:
        return found
    exe = "adb.exe" if os.name == "nt" else "adb"
    roots = [os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"),
             os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk"),
             os.path.expanduser("~/Library/Android/sdk"), os.path.expanduser("~/Android/Sdk")]
    for root in roots:
        path = os.path.join(root or "", "platform-tools", exe)
        if root and os.path.isfile(path):
            return path
    return None


def run_adb(adb, *args, timeout=30):
    try:
        done = subprocess.run([adb, *args], capture_output=True, text=True, errors="replace", timeout=timeout)
        return (done.stdout + done.stderr).strip()
    except (subprocess.TimeoutExpired, OSError) as error:
        return f"adb failed: {error}"


def ready_devices(listing):
    """Serials that "adb devices" shows as ready (not unauthorized or offline)."""
    rows = (line.split() for line in listing.splitlines()[1:])
    return [row[0] for row in rows if len(row) == 2 and row[1] == "device"]


def connect(adb, host, port, say):
    serial = f"{host}:{port}"
    run_adb(adb, "connect", serial)
    if serial in ready_devices(run_adb(adb, "devices")):
        model = run_adb(adb, "-s", serial, "shell", "getprop", "ro.product.model")
        say(f"CONNECTED: {model} at {serial}")
        return True
    return False


# ---- the two things the tool does --------------------------------------------------------------------------------------

def show_code(payload, window):
    """Prints the code in the terminal and, if possible, opens it as a picture. Returns the picture's path or None."""
    try:
        import qrcode
    except ImportError:
        raise SystemExit('This needs the "qrcode" package:  pip install qrcode pillow')
    code = qrcode.QRCode(error_correction=qrcode.constants.ERROR_CORRECT_M, box_size=14, border=4)
    code.add_data(payload)
    code.make(fit=True)
    try:
        sys.stdout.reconfigure(encoding="utf-8")
        code.print_ascii(invert=True)
    except (AttributeError, UnicodeError):
        print("(this terminal can't draw the code; use the picture)")
    if not window:
        return None
    try:
        picture = code.make_image(fill_color="black", back_color="white")
        handle, path = tempfile.mkstemp(prefix="adb-qr-", suffix=".png")
        os.close(handle)
        picture.save(path)
        if os.name == "nt":
            os.startfile(path)
        else:
            subprocess.Popen(["open" if sys.platform == "darwin" else "xdg-open", path],
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        return path
    except Exception as error:                    # the terminal code above still works
        print(f"(couldn't open the picture: {error})")
        return None


def pair_with_code(adb, timeout, window, say):
    service, password = new_pairing()
    picture = show_code(qr_payload(service, password), window)
    try:
        say("On the phone: Settings > Developer options > Wireless debugging > Pair device with QR code")
        say(f"Waiting up to {timeout} s for the phone to scan it...")
        deadline, next_note = time.time() + timeout, time.time() + 15
        address = None
        while not address and time.time() < deadline:
            address = pairing_address(discover(min(3.0, max(0.5, deadline - time.time()))), service)
            if not address and time.time() >= next_note:
                say(f"  still waiting, {max(0, int(deadline - time.time()))} s left")
                next_note += 15
        if not address:
            say(f"TIMED OUT after {timeout} s: no phone scanned the code. Run again for a new one.")
            return 2
        host, port = address
        say(f"Scanned by the phone at {host}. Pairing...")
        answer = run_adb(adb, "pair", f"{host}:{port}", password, timeout=60)
        if "Successfully paired" not in answer:
            say("PAIRING FAILED: " + answer.replace(password, "***")[:300])
            return 1
        say("Paired. Connecting...")
        until = time.time() + 45
        while time.time() < until:
            if any(connect(adb, ip, at, say) for ip, at in connect_addresses(discover(3), host)):
                return 0
        say("Paired, but could not connect. Use the 'IP address & port' on the Wireless debugging screen: adb connect IP:PORT")
        return 1
    finally:
        if picture:
            try:
                os.remove(picture)
            except OSError:
                say(f"Delete the picture yourself (it is still open, and works only once): {picture}")


def reconnect(adb, timeout, say):
    say(f"Looking for phones with Wireless debugging on (up to {timeout} s)...")
    deadline = time.time() + timeout
    while time.time() < deadline:
        found = connect_addresses(discover(min(4.0, max(0.5, deadline - time.time()))))
        done = [connect(adb, ip, port, say) for ip, port in found]
        if any(done):
            return 0
        if found:
            say("Found a phone, but it has not paired with this computer. Run without --reconnect and scan the code.")
            return 1
    say("TIMED OUT: no phone with Wireless debugging was found on this network.")
    return 2


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--timeout", type=int, default=120, help="seconds to wait for the phone (default 120)")
    parser.add_argument("--reconnect", action="store_true", help="reconnect phones paired before, without a code")
    parser.add_argument("--no-window", action="store_true", help="only draw the code in the terminal")
    args = parser.parse_args(argv)
    if not 5 <= args.timeout <= 3600:
        parser.error("--timeout must be between 5 and 3600 seconds")
    adb = find_adb()
    if not adb:
        print("adb was not found. Install Android platform-tools, or add it to PATH.")
        return 1
    say = lambda text: print(text, flush=True)
    try:
        if args.reconnect:
            return reconnect(adb, args.timeout, say)
        return pair_with_code(adb, args.timeout, not args.no_window, say)
    except KeyboardInterrupt:
        say("Stopped.")
        return 1


if __name__ == "__main__":
    sys.exit(main())
