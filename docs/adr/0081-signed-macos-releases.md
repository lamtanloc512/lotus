# 81. Signed macOS releases

> Vietnamese reader copy: [0081-signed-macos-releases.vi.md](0081-signed-macos-releases.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-06
- **Status:** Accepted

## Context

Up to 0.1.2 the macOS apps were released unsigned, and macOS 15 blocks such an app at first launch: the user has to
find "Open Anyway" in System Settings or clear the quarantine flag in Terminal. An app signed with an Apple Development
identity is blocked too, since only a Developer ID signature with a notarization ticket passes Gatekeeper on another
Mac. Notarization asks for the hardened runtime, a secure timestamp and a signature on every binary in the bundle,
the native libraries inside the jars (Skia's, JWM's, Netty's) included. The signing keys must not reach the jobs that
build or test.

## Decision

- The release workflow signs in a job of its own, `sign-macos`, which runs after the tested builds, one per CPU on a
  Mac of that CPU, in the GitHub environment `release`: the only job that reads the certificate (`.p12`, base64) and
  the App Store Connect API key used to notarize. The secrets and how to make them are in CONTRIBUTING, Releasing.
- The job puts the certificate in a keychain of its own, made for the run and deleted after it, takes the
  "Developer ID Application" identity of team `MQT3MB6VWY` (no other team may sign), and runs `sign-app.sh`.
- `sign-app.sh` signs inside out with the hardened runtime and `Lotuspad.entitlements`: first the native libraries
  in the jars (extracted, signed, put back; a jar's own signature files dropped), then every Mach-O file and launcher
  script, the runtime's executable, and the bundle. A Developer ID signature carries the secure timestamp; others are
  made offline without one.
- A changed jar no longer matches the AOT cache made from it ([ADR 0051](0051-startup.md)), so `sign-app.sh` makes the
  cache again (`train-app.sh`, the same launch `build-app.sh` runs) before it signs the bundle.
- The app is sent to `notarytool` and must come back `Accepted` (else the job prints the notary's log and fails);
  the ticket is stapled, then `stapler validate` and `spctl --assess` must pass. The zip is made again with `ditto`,
  which keeps the signatures of the scripts, with the README beside the app.
- The release takes its macOS files only from `sign-macos`. Without the secrets the job warns and hands on the
  unsigned zip, so a release is never held back.

## Consequences

- A release opens on any Mac after the one question macOS asks of every downloaded app.
- A release takes longer: notarization waits for Apple, up to 30 minutes, and the AOT cache is made twice.
- Not yet checked on a Mac: the first tagged run with the secrets set is the test. If notarization rejects a file,
  its log in the run names it.
