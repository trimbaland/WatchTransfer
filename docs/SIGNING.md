# Permanent signing: one-time setup

Android allows an in-place update only when the application ID and signing identity match and the version code is not older. The debug APKs are testing builds; their signing key can change across CI runs. The permanent signing workflow is ready but is **not enabled until you configure your own private key**.

1. Create a dedicated PKCS12 signing keystore on a trusted computer with JDK 17 or later. Enter a strong new password in the interactive prompt:
   ```sh
   keytool -genkeypair -keystore WatchTransfer-release.p12 -storetype PKCS12 -alias watchtransfer -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=WatchTransfer"
   ```
2. Keep a secure offline backup of the keystore and keep its password in a password manager. Never commit either, send them in chat, or publish them in a release. Loss of the key prevents seamless upgrades with the same app ID.
3. In GitHub repository Settings → Secrets and variables → Actions, add repository secrets named `WATCHTRANSFER_KEYSTORE_BASE64` (base64 encoding of the entire PKCS12 file, not the password) and `WATCHTRANSFER_KEYSTORE_PASSWORD` (the keystore password). On Windows PowerShell, the following puts the encoded key file in the clipboard without printing it; paste it into the private Actions secret, then clear the clipboard:
   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path .\WatchTransfer-release.p12))) | Set-Clipboard
   ```
4. In GitHub Actions, run **Sign a private WatchTransfer release** on main. Download the signed APK artifact only from a successful run. Retain the same key and password for all future versions. Review the public signing-certificate SHA-256 fingerprint on each signed run.
5. Since a permanent-key APK cannot update a debug-key installation, install the permanent build first if you have not installed any development build. If switching later, uninstall only the phone installer, then pair once. Subsequent updates with the same signing identity can preserve data and pairing.

CI validates the release build path using a throwaway key; that validation APK is discarded and must not be used. The permanent signing workflow only runs on manual dispatch on main and fails closed when secrets are missing. Protect main and review changes to workflows: repository workflows given secrets must be trusted. The actual permanent key remains the owner's responsibility. A signed build does not establish real Watch7 compatibility.

## Easier option for Windows (no secret copy/paste)

If GitHub CLI (`gh`) is installed, you can use it instead of the web secret forms. On your trusted PC, **outside the repository and any synced folder**, generate and back up the keystore as above. Run these in PowerShell from the directory containing it:

```powershell
gh auth login
gh secret list --repo trimbaland/WatchTransfer
```

Check the list first. If either of the two signing secrets already exists, stop: do not overwrite an existing signing identity. Otherwise, upload the key and then enter the same password you used for the keystore at the CLI's interactive secret prompt:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path .\WatchTransfer-release.p12))) | gh secret set WATCHTRANSFER_KEYSTORE_BASE64 --repo trimbaland/WatchTransfer
gh secret set WATCHTRANSFER_KEYSTORE_PASSWORD --repo trimbaland/WatchTransfer
gh secret list --repo trimbaland/WatchTransfer
```

Verify both names appear; never print their values. Then run the signing workflow from the Actions tab. This avoids transferring private signing material through chat, the clipboard, or command-line arguments. If one upload fails, retain the same keystore/password and complete only the missing secret. The signing workflow is prepared; the actual owner key is still unconfigured. Note that a signed APK artifact is not itself secret, and its accessibility depends on repository visibility.
