# v0.3 — one-tap returning install

Goal: after first pairing, share or choose a standalone signed APK, then tap **Install on watch**. Discovery and connection are part of the same bounded operation. A successful install moves the main action to **Choose another APK**; deliberate reinstall remains in More options.

## Reliability rules

- The user's Install tap is mandatory. File import and ambient discovery never initiate installation.
- Wait up to 15 seconds for a safe live discovery candidate. After 3 seconds, try the last verified private IP/port only if a stored verified watch serial is available. Match model and serial before sending any bytes.
- If a network-related connection attempt fails, refresh discovery and retry once. Do not retry authentication, TLS errors, identity/verification failures, transfer errors, package-manager failure or any uncertain install. Manual address attempts do not go through an automatic discovery retry.
- Stop the pending search immediately when cancelled, when the activity goes into the background, or when the search expires. Ignore stale callbacks. An already authorized transfer may finish while backgrounded; cancellation remains best effort.
- A six-digit pairing code submitted before discovery is ready may wait up to eight seconds for a unique pairing address. Ambiguous advertisements require explicit manual input. Dismissal or backgrounding clears pending code.
- Remember last verified APK and endpoint only after successful installation and package/version verification. If a new APK fails import, keep the earlier selection.
- Failure or timeout preserves pairing plus APK. No forced re-pair, silent uninstall, downgrade, unexpected install, or guessed network scan.
- UI smoke checks handle only the specific separate Pixel Launcher ANR observed on a CI emulator, retaining screenshots; WatchTransfer crashes or ANRs must still fail testing.

## Testing

100 local protocol/flow assertions. GitHub Actions runs 19 JVM unit tests, 21 Android instrumentation tests and real Android screenshot/UI smoke. New tests cover late discovery, ambiguous discovery, cancellation, actual search deadline, bounded reconnect, authentication failure, last known address, wrong-identity guard, late/ambiguous pairing and post-install next action. Instrumented watch transport is simulated. Physical S24 + Galaxy Watch7 testing still required; firmware/network-specific behavior cannot be verified in CI. Debug signing is not stable across CI runs. Use trusted private Wi-Fi and trusted APKs.
