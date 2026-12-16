# ID Vault

Android app (Android 11+) that keeps photos and details of ID cards encrypted on the phone. Personal use.

## Build and install
1. Install Android Studio, then **Open** this folder. Let it sync and accept any SDK downloads (API 35).
2. On the phone: enable Developer options and USB debugging, then plug it in.
3. Press **Run**. Or *Build > Build APK(s)* and copy the APK to the phone.

Tests: `gradlew.bat :core:test`

Status: the `core` module (encryption, storage, backup, OCR parsing) is compiled and tested.
The `app` module has **not been compiled yet**; expect to fix some errors on the first build.

## Security design
- A random 256-bit data key encrypts each card with AES-256-GCM (card id bound as associated data).
- That key is stored wrapped by your passphrase (Argon2id, 64 MiB, 3 passes) and by a random recovery key.
- Fingerprint unlock keeps another wrapped copy under an Android Keystore key that needs a fingerprint per use.
- Backup is a single authenticated blob; it does not reveal how many cards it holds.
- No INTERNET permission, Android cloud backup off, screenshots blocked, photos never written unencrypted.
- The vault locks when you leave the app.

## Limits
- Not independently audited.
- Lose both passphrase and recovery key and the data is gone.
- An old backup still opens with the passphrase and recovery key it was made with.
- A compromised or rooted phone can read data while the vault is unlocked.
- While a file picker is open the vault stays unlocked (locks on return after 2 minutes).
- Passphrases and photos pass through app memory and cannot be reliably wiped there.

## Check after the first build
- `INTERNET` is absent from the merged manifest.
- The saved photo matches the on-screen frame.
- Back up, clear app data, restore.

## Build on GitHub (no Android Studio)
1. Create an empty **private** repository and push this folder to its `main` branch.
2. Repository *Settings > Secrets and variables > Actions*, add:
   - `KEYSTORE_BASE64`: contents of `..\id-card-vault-signing\release.base64.txt`
   - `KEYSTORE_PASSWORD`: contents of `..\id-card-vault-signing\password.txt`
3. *Actions > Build APK > Run workflow*. Download the `id-vault-apk` artifact, unzip it, install the APK on the phone.

Keep the signing folder: without the same key an update cannot be installed over the app.
