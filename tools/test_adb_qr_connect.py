"""Tests for the parts of adb_qr_connect that don't need a phone. Run: python -m unittest discover -s tools"""
import struct
import unittest

import adb_qr_connect as tool


def name_bytes(name):
    return b"".join(bytes([len(p)]) + p.encode() for p in name.split(".")) + b"\0"


def record(name, kind, data):
    return name + struct.pack(">HHIH", kind, 1, 120, len(data)) + data


def reply(instance, service, port):
    """A discovery answer as phones send it: the second record points back at the first with a 2-byte pointer."""
    header = struct.pack(">HHHHHH", 0, 0x8400, 0, 1, 0, 1)
    service_name = name_bytes(service)
    label = bytes([len(instance)]) + instance.encode()
    pointer_to_service = struct.pack(">H", 0xC000 | len(header))
    ptr = record(service_name, 12, label + pointer_to_service)
    instance_at = len(header) + len(service_name) + 10
    srv = record(struct.pack(">H", 0xC000 | instance_at), 33, struct.pack(">HHH", 0, 0, port) + name_bytes("Android.local"))
    return header + ptr + srv


class QrPayload(unittest.TestCase):
    def test_it_is_the_format_android_reads(self):
        self.assertEqual("WIFI:T:ADB;S:fastshare-ab12;P:s3cretpass;;", tool.qr_payload("fastshare-ab12", "s3cretpass"))

    def test_every_run_gets_its_own_name_and_password(self):
        first, second = tool.new_pairing(), tool.new_pairing()
        self.assertNotEqual(first, second)
        for service, password in (first, second):
            self.assertRegex(service, r"^adbqr-[A-Za-z0-9]{10}$")
            self.assertRegex(password, r"^[A-Za-z0-9]{12}$")


class Discovery(unittest.TestCase):
    def test_the_instance_and_its_port_are_read_from_a_reply(self):
        packet = reply("adbqr-XYZ", "_adb-tls-pairing._tcp.local", 42067)
        self.assertEqual({"adbqr-XYZ._adb-tls-pairing._tcp.local": 42067}, tool.services_in(packet))

    def test_noise_from_other_devices_is_ignored(self):
        self.assertEqual({}, tool.services_in(reply("printer", "_ipp._tcp.local", 631)))
        for junk in (b"", b"\0" * 5, struct.pack(">HHHHHH", 0, 0x8400, 0, 9, 0, 0) + b"\xc0"):
            self.assertEqual({}, tool.services_in(junk))

    def test_a_pointer_loop_does_not_hang(self):
        header = struct.pack(">HHHHHH", 0, 0x8400, 0, 1, 0, 0)
        self.assertEqual({}, tool.services_in(header + struct.pack(">H", 0xC000 | 12) + b"\0" * 20))

    def test_the_question_asks_for_both_kinds_with_a_direct_answer(self):
        question = tool.discovery_query()
        self.assertEqual(2, struct.unpack(">H", question[4:6])[0])
        self.assertIn(name_bytes("_adb-tls-pairing._tcp.local") + struct.pack(">HH", 12, 0x8001), question)
        self.assertIn(name_bytes("_adb-tls-connect._tcp.local") + struct.pack(">HH", 12, 0x8001), question)


class Picking(unittest.TestCase):
    FOUND = [
        ("adb-AAA._adb-tls-connect._tcp.local", "10.0.0.5", 40001),
        ("adbqr-mine._adb-tls-pairing._tcp.local", "10.0.0.7", 42000),
        ("adb-BBB._adb-tls-connect._tcp.local", "10.0.0.7", 40002),
        ("studio-other._adb-tls-pairing._tcp.local", "10.0.0.9", 43000),
    ]

    def test_only_the_phone_that_scanned_our_code_is_paired(self):
        self.assertEqual(("10.0.0.7", 42000), tool.pairing_address(self.FOUND, "adbqr-mine"))
        self.assertIsNone(tool.pairing_address(self.FOUND, "adbqr-someone-else"))

    def test_after_pairing_that_same_phone_is_connected(self):
        self.assertEqual([("10.0.0.7", 40002)], tool.connect_addresses(self.FOUND, "10.0.0.7"))

    def test_without_a_host_every_phone_offering_a_connection_is_listed(self):
        self.assertEqual([("10.0.0.5", 40001), ("10.0.0.7", 40002)], tool.connect_addresses(self.FOUND))


class AdbDevices(unittest.TestCase):
    def test_only_ready_devices_count(self):
        text = "List of devices attached\n10.0.0.7:40002\tdevice\nabc123\tunauthorized\nemulator-5554\toffline\n\n"
        self.assertEqual(["10.0.0.7:40002"], tool.ready_devices(text))


if __name__ == "__main__":
    unittest.main()
