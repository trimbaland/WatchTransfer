# WatchTransfer v0.2 quality pass

## Critical review of v0.1

| Severity | Problem found | v0.2 change |
|---|---|---|
| High | First pairing only checked connection discovery once, before the watch might advertise its new connection port | Store pairing host and pending-first-connection state; handle late live discovery; distinguish pairing/connection ports |
| High | Saved discovery target could overwrite manually entered address | Explicit manual target takes precedence. An explicitly selected discovered service is refreshed by service name, not by guessing an IP/port |
| High | Connection success verified package path but not exact version | Require watch package-manager success with exit status, package path, exact installed package and long version code |
| High | Cancellation flag shared across operations; UI could hang or publish late success | Separate operation token, interrupt and disconnect, refuse late callbacks, report unknown result after package installation begins. Offer explicit restart if the transport does not respond |
| High | Same-model watch could be mistaken for remembered watch | Require match of previously verified model and serial (when the watch exposes serial), before transferring APK. Never pick an arbitrary discovered address |
| Medium | First screen had seven or more competing controls | One main contextual action. Advanced connection, re-pair and forget hidden under options. APK chooser remains available before pairing |
| Medium | Pair address was displayed even when discovered automatically | Show code first, automatically populate unique discovered pairing address, hide manual fields until needed |
| Medium | Missing identity file could still appear paired; APK was lost if process restarted | Check identity file; persist selected verified APK metadata against temporary cache file; retain selection if replacement fails |
| Medium | Untrusted or broken APK could reach transfer | Validate standalone signed archive, reject self APK; confirm Android package and version on watch. This is structural validation, not malware detection |
| Medium | Rapid progress events filled main-thread queue | Update heartbeat every chunk, post only distinct stage/percent |
| Low | No direct Android UI regression suite | Add instrumented Android tests using a narrow fake transport; real-emulator launch/dialog/font/relaunch smoke workflow |

## Test evidence and boundaries

Local standalone smoke tests exercise 89 assertions: protocol framing, fragmented ACKs, boundaries, exact success/error markers, action matrix, endpoint matching, identity matching, cancellation and exact version validation. Real Android source compilation and tests run in GitHub Actions. Instrumented Android tests exercise actual Activity views with a fake transport (not real ADB). Emulator smoke uses a real Android OS, but no Galaxy Watch. Record CI results per revision; no claim of hardware validation from fake transport.

## User journeys
- New user: one action **Pair my watch** → open pairing on watch → enter code → main wireless debugging screen → **Choose APK** → **Install on watch**.
- Returning user: share the APK, turn on wireless debugging; one primary **Install on watch** action when target found. If not found, **Find my watch**.
- Late discovery: automatic code address prefill and paired-host connection discovery.
- Several candidates: do not silently choose an unrelated target. Explicit selection/address fallback.
- Signature mismatch/low storage/unsupported APK: truthful explanation; no auto-uninstall or downgrade.
- User cancels before install: no install started. During install: outcome uncertain, check watch. Stalled library: explicit app restart.

Physical-device checklist remains in QA.md and is mandatory before production claims. Existing v0.1 CI debug builds may have a different signing key; user needs uninstall/reinstall of the PHONE installer only if Android refuses the update. Future stable private signing key remains needed. APKs installed on the watch are not automatically uninstalled. Separate tooling must not publish signing private keys in the repository.

## v0.2.0 build and regression evidence

Application source commit: `e19c11232a3e6e391f205053c1fa02b0c439b80d`.

- [Latest CI run](https://github.com/trimbaland/WatchTransfer/actions/runs/52123472502): build and lint passed; all 17 JVM unit tests passed, 89 standalone smoke assertions passed, and instrumentation explicitly reported `OK (10 tests)` on Android. The final separate screenshot smoke step was interrupted by an Android system dialog, **Pixel Launcher isn't responding**, which covered the otherwise launched WatchTransfer home screen. The workflow is consequently red; it is not an all-green end-to-end run.
- [Earlier CI run](https://github.com/trimbaland/WatchTransfer/actions/runs/52122566361): build and 8 instrumentation tests plus production-APK launch, pairing dialog, blank-code check, 130% text and relaunch smoke passed. The later source change centers the menu icon at fixed icon size; two additional instrumentation tests and their test fixture were added.
- Lint: 0 errors, 19 warnings (including SDK/localization, older test dependencies and upstream security compatibility notices).
- Final APK SHA-256: `b294e40c3a399290a31a1c36123e9907427432c86ee3761768a7698707a7d678`. ZIP integrity and ARM64 native pairing libraries verified.
- No physical phone/watch available in CI; actual wireless pairing, Wi-Fi interruptions and installed watch behavior remain unverified. Treat the APK as a personal pilot, not a production release.
