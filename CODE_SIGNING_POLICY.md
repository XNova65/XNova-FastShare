# Code signing policy

> Status: FastShare is applying to SignPath Foundation. Until this note is removed, Windows releases are not signed yet.

Free code signing provided by [SignPath.io](https://about.signpath.io), certificate by [SignPath Foundation](https://signpath.org).

## What is signed

The Windows installer, the portable app and the program files of FastShare, built by the release workflow in this repository (`.github/workflows/release.yml`) from the source code at the tagged commit. Nothing is signed by hand, and nothing built outside that workflow is signed.

Files from other open-source projects that FastShare bundles (for example Velopack) keep their own authors' signatures, or none; they are not signed with this certificate.

## Team and roles

| Role | Who |
|---|---|
| Committers and reviewers | [XNova65](https://github.com/XNova65) |
| Approvers (approve each release for signing) | [XNova65](https://github.com/XNova65) |

Every release is approved for signing by hand. Everyone with these roles uses multi-factor authentication on GitHub and SignPath.

## Privacy

See [PRIVACY.md](PRIVACY.md). FastShare sends nothing about you to anyone: files go directly between devices you choose (devices you haven't paired only after you accept), and the only internet request is the optional update check to GitHub.

## Reporting a problem

If you think a signed FastShare file is harmful or was not built from this repository, report it through [SECURITY.md](SECURITY.md) or to support@signpath.io.
