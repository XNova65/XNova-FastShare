# FastShare LAN protocol v1

This protocol carries Android-to-Windows and Windows-to-Android transfers on a shared Wi-Fi network. It uses one authenticated TLS/TCP connection per transfer session and streams file bytes; it never buffers a whole file in memory.

## Session establishment

1. A receiver creates a random 128-bit session ID, a temporary TLS certificate, and a listening TCP endpoint.
2. Discovery advertises protocol version, session ID, device name, endpoint, certificate SHA-256 fingerprint, and a six-digit comparison code derived from the session ID and certificate fingerprint. No bearer secret is advertised.
3. The sender connects, checks the certificate fingerprint against discovery (or computes it during manual connection), and shows the comparison code. Both people confirm that the sender and receiver screens show the same code.
4. The sender sends `hello`; the receiver validates the current session ID and responds with `helloAck`.
5. The sender sends an `offer` containing filenames, MIME types, sizes, and file IDs. The receiver displays the complete offer and must send `decision(accepted=true)` before any file body is sent.

The listener and session ID expire when Receive mode ends. Only one active sender is accepted per receiver session.

## Control frame format

Each control frame is:

```text
4-byte unsigned big-endian JSON byte length
UTF-8 JSON object, 1 through 1,048,576 bytes
```

JSON property names are camelCase. `type` is required on every object. `protocolVersion` is `1` on `hello`. Unknown protocol versions, oversized frames, malformed JSON, duplicate file IDs, or invalid field types terminate the session with an error. File sizes, offsets, and raw body lengths are nonnegative 64-bit integers.

## Messages

- `hello`: `type`, `protocolVersion`, `sessionId`, `senderDeviceId`, `senderName`.
- `helloAck`: `type`, `protocolVersion`, `sessionId`, `receiverDeviceId`, `receiverName`.
- `offer`: `type`, `sessionId`, `files`; each file has `fileId`, `displayName`, `mimeType`, `sizeBytes`. Optional `previews` (see below).
- `linkAsk` (a device that isn't paired asks before any direct link): `type`, `sessionId`, `senderName`, `files` as in `offer`, and the same optional `previews`.

### Previews (optional)

`previews` is a list of `{ "name": <displayName of an offered file>, "jpeg": <base64> }`, so the person sees what they are accepting before Accept. Receivers that don't know the field ignore it, and receivers must accept offers without it.

- Senders include at most 3, only for photos and videos, and only to devices that will ask (not paired ones). Each is a JPEG at most 256 px on its longest side and at most 48 KB (49,152 bytes) before base64, written on one line. Senders never wait more than a moment for them, and leave them all out if the message would exceed the 1 MiB control frame.
- Receivers look at the first 3 entries only, and drop any entry that is not valid base64, is over 48 KB decoded, does not start with the JPEG start marker `FF D8 FF`, has no frame header or is larger than 256 x 256 px (or 0 px), or whose `name` does not match an offered file. Pictures are decoded off the UI thread with the size checked first. A bad preview is simply not shown; it never fails the offer.
- `decision`: `type`, `sessionId`, `accepted`, optional `reason`.
- `resume`: `type`, `sessionId`, `files`; each item has `fileId`, `offsetBytes`.
- `fileStart`: `type`, `fileId`, `offsetBytes`, `lengthBytes`. The body is a sequence of `4-byte unsigned big-endian chunk length` followed by that many file bytes. Chunks are at most 1 MiB. A zero chunk length ends the body; the next control frame is `fileComplete` or `cancel`.
- `fileComplete`: `type`, `fileId`, `sha256` (lowercase hexadecimal SHA-256 over the entire file).
- `ack`: `type`, `fileId`, `verifiedBytes`.
- `cancel`: `type`, `sessionId`, `reason`.
- `complete`: `type`, `sessionId`, `completedFileCount`.
- `error`: `type`, `code`, `message` (human-readable and safe to display).

### Lock the PC (optional)

A paired phone may ask a PC to lock Windows. It is the first and only frame on a new mutually authenticated connection; the PC answers once and closes.

- `lockPc`: `type`. Nothing else: the PC knows who asks from the certificate the phone proved during TLS.
- `lockPcResult`: `type`, `locked` (true when the PC is locked now), optional `reason`: `notPaired` (the certificate isn't a paired device; checked before anything else), `off` (the person turned off "Let my phones lock this PC"), `tooSoon` (at most one lock every 5 seconds), `failed` (Windows refused), or `alreadyLocked` with `locked: true` (the PC seemed locked already; it is locked again anyway, which does nothing, and shows no notice).

PCs that predate this message treat it as a bad `hello` and close the connection without an answer; phones then say the PC needs an update. The PC logs only the paired device's name and the outcome.

### Phone code (optional)

An Android phone can show a QR code so another phone sends to it with no pairing and no shared Wi-Fi. The code is the usual `fastshare://turbo?v=2&mode=recv&…` offer for a Wi-Fi Direct group the phone hosts, with optional extra query fields that older readers ignore:

- `freq`: the group's channel in MHz.
- `t`: the code's one-time token, 32 lowercase hexadecimal characters (128 random bits). It also marks the offer as a phone's code.
- `exp`: when the code expires, in Unix seconds. A code lasts 5 minutes. Scanners refuse one more than 2 minutes past `exp`, to allow for clock differences.

A sender that joined from such a code adds an optional `codeToken` (the code's `t`) to its `hello`. The receiver behind a code accepts only these first frames:

- a `hello` whose `codeToken` matches the code on screen;
- a `dataJoin` for the transfer that hello started.

Anything else is closed without an answer. That includes a `hello` without `codeToken` (an older phone), a token from an earlier code, an expired unused code, and every other request type. The first sender with the right token uses the code up. After that, only the same certificate is let in again, so a resumed send still works. The person still accepts or declines a sender that isn't paired. Normal LAN and direct-link receivers ignore `codeToken`.

## Resume and file safety

- The receiver reports the current private partial-file length as the resume offset. The sender must confirm that the source can seek there before sending `fileStart`.
- A resumed `fileStart.lengthBytes` is `sizeBytes - offsetBytes`; offsets outside `0..sizeBytes` are rejected.
- The receiver appends into a private partial file, checks the final length and full-file SHA-256, then atomically publishes it. On Android, publish through a pending Downloads MediaStore item; on Windows, rename a sibling partial file into the chosen destination.
- An unexpected disconnect retains private partial data and session metadata for reconnect. Explicit cancellation sends the zero chunk terminator followed by a `cancel` control frame, which removes the private partial session.
- File IDs are random. Display names are sanitized to a single safe filename; remote paths are never accepted. Duplicate names receive a deterministic numeric suffix.
- Empty files use `sizeBytes=0`, a `fileStart` with zero body length, and the SHA-256 of the empty byte sequence.

## Tap to Share (Android, NFC)

Phone to phone only. The receiving phone answers as a card (host card emulation, AID category `other`, only with the screen on and unlocked, only while its receiver runs); the sending phone reads it in reader mode. Nothing here replaces the session above: the send that follows uses the normal flow, pinned to the handed-over fingerprint, and a phone that isn't paired is still asked to accept.

- AID `F0 46 53 48 41 52 45` ("FSHARE" after F0).
- SELECT `00 A4 04 00 07 <AID> 00` → `46 53 <version>` (`"FS"`, currently 1) `90 00`.
- HANDOVER `80 10 00 00 20 <sender certificate fingerprint, 32 bytes> 00` → record `90 00`, or `69 85` when the receiver won't take files from that sender now (busy, receiver off, blocked, or "Only my devices" and not paired). Malformed commands get `67 00`, `6A 82`, `6D 00` or `6E 00`.
- Record v1, big-endian: version (1) · flags (1: bit 0 Wi-Fi address present, bit 1 can host a Wi-Fi Direct link) · device id (16) · session id (16) · certificate fingerprint (32) · one-time token (16) · [IPv4 (4) · port (2) if bit 0] · name length (1, at most 64) · name (UTF-8). At most 256 bytes; trailing bytes are ignored so later versions can append fields. The record holds only what the Wi-Fi beacon already announces: it must never carry a secret.
- The sender sends once per touch: a touched phone is ignored while a send to it runs and for 8 seconds after it ends.
