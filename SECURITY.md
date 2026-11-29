# Security policy

FastShare moves people's files, so security reports get priority.

## Reporting a problem

Please **don't open a public issue** for a security problem. Use GitHub's
**[private vulnerability reporting](../../security/advisories/new)** for this repository instead.

Include what you found, the steps to reproduce it, and the Android, Windows and FastShare versions involved.
You'll get an answer within a few days.

## What FastShare protects

- Every connection uses TLS 1.3 pinned to the other device's certificate.
- Every received file is checked with SHA-256 before it is saved.
- Devices that aren't paired need the receiver to tap Accept, and that permission covers only those files from that
  device, for two minutes.
- Files from devices that aren't paired are marked on Windows, so SmartScreen and Office warn before they open.
