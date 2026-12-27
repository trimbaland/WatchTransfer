# v0.4 — interruption recovery and direct connection fallback

- Record the package, requested version, local filename, identified target and endpoint durably before sending any bytes. A process/activity restart or a lost connection after install begins retains the record; the main action becomes Check installation.
- Verification-only recovery does not call install or transfer. It checks the saved watch identity, then the exact requested package and long version code. A positive check means the version is present; it does not prove a new install occurred (same-version APKs may already exist).
- A complete listing that does not contain the requested version offers Check again and explicit Retry installation, contingent on the user confirming the previous attempt is finished. Malformed or incomplete listings preserve the recovery record and cannot authorize retry.
- A confirmed pre-install failure or explicit Package Manager rejection (complete nonzero shell status, explicit Failure) is safe to retry after the user corrects the issue.
- The manual connection option is directly available after discovery timeout or a failed connection. Enter the current address once and deliberately choose Connect & install or Connect & check.
- The primary action always matches state: Pair, Choose APK, Install, Check installation, or Choose another APK. A new share cannot replace an unresolved install unless the user dismisses it first.
- The optional private release-signing workflow is configured, with ephemeral-key QA in CI. Permanent signing still requires secure GitHub Actions secrets; do not mistake debug or throwaway-key builds for stable signed releases.

Test plan: 118 JVM smoke assertions, 22 JVM unit tests, 32 Android instrumentation tests, production APK launch and 130% font smoke. New recovery tests include real activity recreation, cache disappearance, incorrect watch identity, missing version, incomplete verification, rejection, pre-install transfer failure, direct manual fallback, Retry confirmation, and new share protection. Physical phone and watch pairing/network/installation remain untested.

## Verified results

Source commit: `bbadee8da61612a6555722f93d279729906f553b`.

[GitHub Actions run 52128902635](https://github.com/trimbaland/WatchTransfer/actions/runs/52128902635) completed successfully.

| Check | Result |
|---|---|
| Local JVM smoke checks | 118/118 passed |
| Android JVM unit tests | 22/22 passed |
| Android 14 emulator instrumentation | 32/32 passed |
| Emulator launch, pairing dialog, invalid code, 130% font and relaunch | Passed |
| Debug APK assembly and archive integrity | Passed |
| Release signing with disposable QA key and apksigner verification | Passed |
| Android lint | 0 errors, 24 warnings |

Debug APK SHA-256: `e28903e1cfd87a5a896c00f9745d8c31bcc610768e82d3cf976874c75ab8c9aa`.

The emulator tests exercise simulated watch transport, not an actual Galaxy Watch7 over Wi-Fi. Physical Galaxy S24/Watch7 pairing, network interruptions and installation still require real-device acceptance testing. The permanent user-owned signing key has not been provisioned; the debug APK is only for testing.
