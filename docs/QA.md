# Product design and quality gate

## User problems → acceptance criteria

| Problem | Product response | Acceptance |
|---|---|---|
| Separate, changing pairing and connection ports | Two service types and distinct inputs | Pair on one port, connect on another; toggle debugging and rediscover new port |
| Repetitive setup | Persist identity in no-backup app storage | Reopen app, turn on debugging; reconnect without code if watch retains pairing |
| APK is inconvenient to find | Storage Access Framework and share receiver | Download and share .apk from Files; display package and version |
| Transfer progress falsely reassuring | Sync ACK → install → package-path check | Interrupt before ACK; never say installed. Transfer reaching 100% alone is not sufficient |
| Failure hard to understand | Troubleshooting and install error mapping | Wrong code, offline watch, signature mismatch, wrong CPU, low storage all yield actionable message |
| Accidental destructive update | No uninstall or downgrade path | Signature mismatch leaves existing app untouched |

## Automated checks

Source tests cover endpoint and 6-digit code validation; exact success parsing; byte-level SEND/DATA/DONE framing and 64 KiB chunk boundary; exact data length; ACK, FAIL and disconnected paths; cancellation and suspicious staging path; error guidance. CI also compiles and lints the Android app. The v0.2 standalone smoke harness passed 89 assertions using the executor’s Java compiler module; the new Android unit and instrumentation suites cover additional cases. No Android SDK/Gradle is installed in the development executor, so CI is required for Android compilation and lint. The protocol-level tests do **not** prove TLS pairing, live discovery, Android lifecycle or real watch installs. Android emulator tests cover UI and lifecycle with simulated watch transport. See [QA-v0.2.md](QA-v0.2.md) for the expanded test scope.

## Physical-device QA checklist (release blocking)

- [ ] Fresh install on Galaxy S24; share APK and open from Files; selecting non-APK fails without affecting previous selection.
- [ ] Galaxy Watch7: enable debugging, open Pair new device. Verify unique discovered pairing IP prefill; enter expired code and confirm failure, then correct code and success.
- [ ] Return to main debugging screen; discover connection port that differs from pairing port. Confirm device model shown after connection; phone/non-watch target rejected.
- [ ] Install an original small watch-face or watch app APK; compare on-device app/version with selected one.
- [ ] Install newer same-signature version; preserve app data.
- [ ] Try incompatible signature, downgrade and phone-only incompatible APK; no silent uninstall.
- [ ] Turn wireless debugging off/on; port changes; restart phone app; saved identity reconnects without pairing code.
- [ ] Try multiple discovered ADB devices; require target selection.
- [ ] Block mDNS using guest network; manual current connection address works if peer traffic is allowed; document if not.
- [ ] Interrupt Wi-Fi mid-transfer and during installation; show failure or uncertainty, never false confirmation. Cancel while pairing / transferring / installing.
- [ ] Test app backgrounding, rotation, file picker, process death, low phone/watch storage, large APK. No stale install confirmation.
- [ ] Forget pairing; remove key from watch; expect new pairing code on next use.
- [ ] Android 17 S24: verify NSD and permissions, including any local-network permission changes.
- [ ] Verify native pairing dependency on arm64 and dependency licenses. Establish stable signing before repeat pilot upgrades.

## Known tradeoffs

This uses platform DNS-SD service discovery instead of a LAN scan, a manual current-address fallback, and a foreground Activity instead of background installation. If a provider/library call hangs, cancel/disconnect is best effort and a restart may be needed. Temporary APK cleanup is best effort if the watch disconnects. Connected endpoint is only a candidate until actual ADB authentication and the watch hardware-feature check. Exact service IDs can change after forgetting/re-pairing; manual selection is intentional. No biometric gate, server pinning, automatic install resume, split APK support or background service yet.

Trust: a wireless ADB identity grants debugging access; keep it in app-private storage, do not publish it, and revoke it on-device when no longer needed. The underlying ADB library has an unaudited trust model. Scope is user-owned devices on trusted local Wi-Fi. Build uses pinned library versions but dependency provenance and license review remain release gates.
