# v0.5 — second-install reliability

Ollie's real-world report: the first APK installed; wireless debugging was switched off and back on. WatchTransfer was still listed as paired, but the second APK did not send or connect. Exact low-level error unavailable. Pairing authorization and current wireless ADB connection endpoints are separate; an address/port can change without revoking authorization.

## Fixes

- Replace one-shot, serialized DNS-SD resolution with API 34 continuous service-information callbacks. Track address and port updates and independent service registrations; ignore callbacks from old discovery generations. Use all valid private IPv4 addresses instead of discarding advertisements when IPv6 is returned first.
- Recognize AOSP-style service names containing the verified watch serial even if the random suffix, IP, and port all change. Live model/serial checks still gate every APK transfer. No arbitrary device or port scanning.
- On failed connection, prefer an untried address (including any update received while connecting), then allow one delayed retry per previously tried endpoint; maximum three connection attempts per explicit action. Retry transient identification I/O failures before sending any bytes, not wrong-device/authentication/installation errors. Preserve pairing and selected APK. Bound the raw TCP reachability probe to 2.5 seconds and the library's ADB handshake wait to 8 seconds; the upstream library's subsequent socket construction is still not independently bounded.
- Manual address available while searching, without waiting to time out or re-pairing. Authentication failures offer current address and pairing guidance without erasing keys. Keep the remembered service when a manually entered address succeeds.
- Copy connection report records only attempt counts, phases, exception class names, and discovery counts. No IP, serial, PIN, APK contents, or remote shell output. No automatic upload.
- Existing interrupted-install journal, exact version verification and no automatic resend after install starts are unchanged.

## Acceptance and regression tests

- Complete first transfer, share new APK, then second transfer after DNS-SD name/IP/port rotation — one verified install per tap, zero re-pairings.
- Retry freshly changed endpoint received while earlier connection is still in progress.
- Temporarily unreachable same endpoint, then successful delayed retry.
- Failed identification before any APK bytes, then reconnect.
- Repeated failure is bounded; authentication and wrong-watch failures do not install or erase pairing.
- Manual address immediately accessible during search; redacted report verified.
- Real Android libadb TCP/STLS/TLS 1.3 handshakes against a local test peer requiring the saved client certificate over three independent connections. This is a genuine transport test, not a physical Watch7 or an actual Wear OS adbd server.
- 125 local JVM smoke assertions passed; full CI gates 25 JVM unit tests, 40 Android instrumentation tests, APK build, lint, throwaway-key release signing, UI smoke.

Physical acceptance: on the S24 and Watch7, install one APK; turn off wireless debugging; turn it on again (do not Pair new device); select and install a second APK. Repeat with watch sleep/wake and Wi-Fi network reconnect. Expected: no re-pairing and no duplicate installs. If it fails, Share the copied connection report (More options → Copy connection report). Wi-Fi client isolation and watch-side radio availability are outside app control.

Reference: Android Developers ADB documentation and AOSP adb_wifi.md describe mDNS discovery and ADB service instance names; Android API 34 NsdManager documents continuous service-info callbacks.

## Verified evidence

Source commit `a5f81c82bc304423b573dad8d9058a7b4ee6160f`. [GitHub Actions run 52182598502](https://github.com/trimbaland/WatchTransfer/actions/runs/52182598502) — both jobs passed.

| Check | Result |
|---|---|
| Local JVM smoke | 125/125 passed |
| JVM unit tests | 25/25 passed |
| Android 14 emulator instrumentation | 40/40 passed |
| Second APK after name/IP/port rotation | Passed (zero new pairing calls, one install per action) |
| Three real libadb TCP/STLS/TLS connections with the retained certificate | Passed (loopback test peer) |
| Android UI launch, pairing dialog, blank code, large font and relaunch | Passed |
| APK build, archive integrity, ARM64 native libraries, v0.5 manifest and DEX | Passed |
| Release signing with disposable QA key | Passed |
| Android lint | 0 errors, 26 warnings |

Debug APK SHA-256: `bf95cbdfe49cb0da5db2f457d87ae0b205d556f56ae993ca96b7d7ee92b1ddcd`.

An earlier build failed lint on a fabricated callback error code; fixed before the successful run. The emulator's unrelated Pixel Launcher ANR was captured and dismissed by the existing narrow smoke-test handler. No physical Watch7 test was performed; Wi-Fi discovery updates are exercised through the production selection path with synthetic devices and the real Android address-list API, not actual watch broadcasts. The signing key for debug CI builds can differ from a previous installation; the permanent signing workflow still requires the owner's signing secrets.
