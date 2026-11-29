# Contributing to FastShare

Thanks for helping make FastShare better.

## Before you start

- Open an issue first for anything bigger than a small fix, so we can agree on the approach.
- Keep each pull request to one change.

## Making a change

1. Build and run the tests:

   ```powershell
   .\gradlew.bat testDebugUnitTest
   dotnet test windows/FastShare.sln
   ```

2. Add or update a test for what you changed. Bug fixes start with a test that fails without the fix.
3. Speed claims need a measurement on real devices (see [`docs/TESTING_AND_BENCHMARKS.md`](docs/TESTING_AND_BENCHMARKS.md)).
   Emulators can check behaviour, not Wi-Fi speed.
4. Keep the protocol compatible: new message fields are optional, so older Android and Windows builds keep working.

## Style

- Kotlin and C# follow the style of the code around them.
- User-facing text is short, plain and specific.

## License

By contributing, you agree that your contribution is released under the [MIT License](LICENSE).
