# WatchTransfer

A phone-first APK installer for Galaxy S24 → Galaxy Watch7 (Wear OS). Original app built around the authenticated wireless ADB protocol. No PC, companion app, account, analytics or cloud upload.

**Status: v0.5.0 reconnect candidate.** Source implementation and protocol tests are provided; 125 local JVM smoke assertions passed. Android CI build is configured. Physical pairing/installation on an S24 and Watch7 is not yet verified. Do not treat this as a production release.

## Quick start

1. Install the WatchTransfer Android APK on the phone.
2. On the watch, enable Developer options: Settings → About watch → Software information → tap Software version repeatedly. Open Developer options and enable ADB debugging and Wireless debugging. Allow the network.
3. On both devices, use the same trusted Wi-Fi. On the watch, open **Pair new device**. On the phone tap **Pair my watch**; enter the six-digit code. Enter the pairing address manually only if one pairing service is not discovered automatically.
4. Return to the watch's main Wireless debugging screen. WatchTransfer will discover the current connection address. You do not need to wait for discovery before tapping Install. If automatic reconnection fails, the app offers **Enter watch address** directly. Use the IP:port on that main screen.
5. Choose a standalone watch APK (or share from Files to WatchTransfer). Tap **Install on watch** once. It discovers the watch automatically, tracks current addresses, tries the last verified address if discovery is slow, and retries pre-transfer connection failures with fresh addresses or a delayed retry. Wait for **Installed on your watch**. After verification, the main button becomes **Choose another APK**.
6. Turn wireless debugging off when done. Next time only enable it and tap Install on watch with the next APK. Wireless debugging may advertise a different port after toggling; WatchTransfer follows the current advertisement and matches the previously verified serial. Pair again only if the saved pairing actually fails.

If there is more than one discovered target, select the address shown on your own watch. An unknown target is never chosen just because it is first in the list. Manual IPv4 fallback supports common private networks; IPv6-only and public IPs are out of scope.

## Build

GitHub Actions builds and lints the debug app, runs pure workflow and instrumented Android UI tests, and attempts a real emulator smoke test. See the [Actions tab](https://github.com/trimbaland/WatchTransfer/actions). On a local machine with JDK 17, SDK 35 and Gradle 8.10.2:

```sh
bash tests/run-smoke.sh
gradle :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

Use the APK artifact from a **successful** run, not just a source commit. CI debug APKs can be signed differently on different runs: an update could require removing the previous debug build, which also removes its pairing and install history. Use the [permanent signing workflow](docs/SIGNING.md) before regular updates. Never commit a keystore.

## Why this app is different

- Distinct pairing and connection addresses, discovered with DNS-SD, with no guessed network port.
- Continuous DNS-SD updates, IPv4 preference within dual-stack advertisements, exact service-name and stored-serial reconnect, bounded retry with a fresh-address preference, and a direct manual fallback while discovery runs. Local, redacted connection report (More options → Copy connection report).
- Files/share flow, package metadata preview, explicit confirmation.
- Byte progress, file-sync ACK, then actual package manager install result and exact package and version verification. 100% transfer is not success.
- Safe update via `pm install -r`; no automatic uninstall, downgrade or data clearing.
- Plain-language signature, ABI, split package and storage errors.
- Watch-only feature check before transfer; no arbitrary command UI.
- Cancel is best effort; if Android began installing, the final state can be uncertain. Tap **Check installation** to query the requested version without resending the APK.

Read [v0.5 reconnect QA](docs/QA-v0.5.md), [v0.4 recovery and QA](docs/QA-v0.4.md), [v0.3 simplification and QA plan](docs/QA-v0.3.md), [design and test plan](docs/QA.md) and [third-party notes](app/src/main/assets/third-party-notices.txt).

## Boundaries

Wireless-debugging enablement and the first pairing-code approval cannot be removed by an ordinary phone app. Android/Wear OS controls these settings. Auto-discovery is network-dependent. This build supports single standalone APKs only, not APKS/XAPK or split packages. It uses libadb-android, which is not independently security audited; its TLS implementation accepts self-signed server certificates. Only pair/install on a trusted local network using the address displayed on your watch; turn debugging off afterward. Never sideload an untrusted APK.
