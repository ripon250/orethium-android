# OTH Portfolio for Android 0.11.0

This optional native viewer tracks one **public** Orethium devnet address over a USB connection to a trusted computer. It is separate from the offline wallet. It cannot create a wallet, hold keys, approve a transaction or sign a message. Never paste a private key, recovery phrase, password or backup into this app.

## Verify build 23

Place the downloaded APK and signed `Orethium-0.11.0-Builds.json` in the same directory. From a trusted checkout with an independently confirmed public key pin run `node tools/verify-downloads.mjs ../downloads Orethium-Portfolio-0.11.0-android-debug.apk`, replacing the directory as needed. Check Android build code 23 and the signing identity before updating. The read-only companion needs network access to the forwarded local reader. It never needs a wallet unlock.

The address field checks exactly 61 ASCII characters after trimming. It preserves the mixed-case address and rejects oversized input before copying the text. This local format check does not establish account ownership.

## Connect your reader

1. Start the Orethium development node on your trusted computer. Obtain its 64-character genesis hash from your independent node operator or a trusted local record. For a fresh personal test network you control, the following PowerShell command displays the hash directly from your own node. Verify it before proceeding.

   ```powershell
   (Invoke-RestMethod http://127.0.0.1:19748/api/network).genesis
   ```

2. If a verified reader is already running at port 19749, use it. Otherwise, run these commands from the Orethium project directory in a second PowerShell window. Keep it open.

   ```powershell
   $env:OTH_GENESIS = Read-Host "Verified genesis hash"
   npm run reader
   ```

3. Install Android platform tools on the trusted computer. Enable USB debugging on a dedicated Android 9 or newer test device and authorize only this computer. Connect over USB. From the folder containing the APK, run the following commands. When multiple devices are connected, specify the intended device with `adb -s SERIAL` on every command.

   ```powershell
   adb devices
   adb install -r Orethium-Portfolio-0.11.0-android-debug.apk
   adb reverse tcp:19749 tcp:19749
   ```

4. Open **OTH Portfolio**. Enter the full mixed-case public address and the same independently checked genesis hash. Tap **Watch address**. Use a 0.10+ reader. The viewer shows the last checked block, latest nonce, changed signing authority, liquid, staked and vesting OTH, token locks and vesting, and the NFT count. The displayed OTH total includes unclaimed vesting and any OTH held in open buy orders reported by the 0.11 reader. Only available funds can be spent. Amounts show six or fewer fractional digits. **Refresh now** performs an immediate check. Automatic checks run five seconds after the previous check finishes while the app is active. They resume when the app returns to the foreground.
5. Tap **Forget** to clear the address and pin. Remove the bridge, unplug the device and turn off USB debugging when finished.

   ```powershell
   adb reverse --remove tcp:19749
   ```

## Trust and limitations

- The only Android permission is `INTERNET`. The app uses direct HTTP GET requests to `127.0.0.1:19749`, with redirects and proxies disabled. It accepts no configurable origin. The reader handles checksum validation of public addresses and verification of the chain.
- Every refresh checks `/api/status` for the pinned genesis hash, read-only mode, connected state, expected local devnet and currency before requesting `/api/portfolio/{address}`. It checks that the account, network and block tip match across all pages. A changed tip during pagination triggers a retry. The app hides balances on errors, including a lost USB connection. It rejects portfolios above 1,000 token holdings to bound memory use.
- The genesis check protects against accidental network mix-ups. It does not authenticate the USB host, the reader or other software on the device. A malicious local service can report a false balance. Trust both devices, avoid shared computers and use only test assets. The USB bridge can expose the public reader to other apps on the device while active.
- The app retains watch details only in memory. Process death requires reconnecting. A keyboard, clipboard or system screenshot can retain public data. The APK is locally debug-signed for testing.

## Build from source

Open this `companion` directory in Android Studio with JDK 17, Android SDK 36 and compatible Gradle 8.13. Run the app module or run `gradle :app:assembleDebug` from this directory using an installed Gradle. The debug output is under `app/build/outputs/apk/debug/`. No wallet files, keystore or production credentials are required.

## Check a local installation

Compare the displayed amounts with the public reader response, dividing raw amounts by 1,000,000. Change one digit of the trusted hash after tapping **Forget** and verify that the app shows a mismatch without displaying balances. Reconnect with the correct hash. Remove the USB reverse rule, refresh and verify the offline message. Restore the rule and wait for the next automatic refresh.

## Optional Android publisher workflow

The development APKs remain signed with the local debug certificate. For an independently reviewed **unsigned** release APK, use `companion/release-apk.ps1` in PowerShell 7 on an isolated Windows signing computer. This script also supports the offline Android wallet and phone miner. It does not sign blockchain transactions.

1. Obtain the approved unsigned APK digest and expected publisher certificate SHA-256 digest independently. Keep the signing keystore outside the repository and downloads. Use trusted JDK 17 and Android SDK build tools with 16 KB alignment support. Run only the trusted signing tools in this session.
   Before loading any credentials, check the approved input on its own. Use your application's name in the example.

   ~~~powershell
   ./companion/release-apk.ps1 -Preflight -Name localwallet -UnsignedApk $path -InputSha256 $digest -BuildTools $buildTools -Jdk $jdkRoot
   ~~~

   This preflight rejects signed inputs, unexpected permissions and components, backup-enabled builds, misaligned files and ambiguous ZIP entries. It accepts ordinary single APKs without ZIP comments. A successful check reports Signed as false and produces no distribution APK.
2. Use your secret manager to set process variables `OTH_PUBLISH_STORE_PASS` and `OTH_PUBLISH_KEY_PASS`. Never put passwords or private keys in scripts, shell arguments or build logs. Clear the environment and close the signing session after use.
3. Pass `-Name` with one of `portfolio`, `localwallet` or `phoneminer`, `-UnsignedApk`, `-InputSha256`, `-PublisherSha256`, `-BuildTools` (SDK build-tools version directory), `-Jdk` (JDK root), `-KeyStore`, `-Alias` and a new `-OutputApk` path. Digests are 64 hexadecimal characters without separators.
4. Check the resulting APK and signing certificate digests independently before distribution. The tool checks the expected application ID, Build 23, SDK levels, permission, alignment and verified v3 signer. It rejects the local development certificate and refuses to overwrite an existing APK. A publisher-signed APK cannot replace a debug installation under the same package ID. Use a fresh test profile and preserve existing encrypted wallet backups.


## Check an installed Android build

Use a dedicated test phone with no real assets, a trusted computer, PowerShell 7, JDK 17, Android build tools and Android platform tools. Obtain the APK digest and signing certificate SHA-256 fingerprint independently. For development builds verify the signed download catalog first. Install the matching APK yourself, preserving a separately verified encrypted backup before an update. Connect by USB and authorize only your test computer. Use `adb devices` locally to select the device. Avoid sharing its serial.

From the trusted source root, set the variables for your local paths and pins. Run this command for the currently debug-signed wallet. Use `portfolio` or `phoneminer` with their corresponding pins and APK paths for the other applications. Omit `-AllowDevelopmentCertificate` for a publisher-signed build.

~~~powershell
./companion/qualify-android.ps1 -Name localwallet -Mode Physical -Serial $serial -Apk $apkPath -InputSha256 $catalogDigest -CertificateSha256 $trustedSigner -Jdk $jdkRoot -BuildTools $buildTools -Adb $adbPath -AllowDevelopmentCertificate
~~~

The script checks the APK version, SDK levels, allowed permission, alignment, v3 signature and the installed APK bytes. It does not install, replace or uninstall any application. Physical qualification requires Android 11 or newer, ARM64, a locked bootloader and a production system reporting green verified boot, file encryption and enforcing SELinux. The Build 23 test profile also requires an Android security patch dated within the last 120 days according to the computer's UTC clock. Unsupported or missing device properties stop this check. Installation requirements are unchanged.

For the offline wallet, a separate native check screen requests your consent. Run it only if you personally started this check. Approve encryption and decryption of disposable random bytes with two strong biometric prompts. The check uses a temporary Android Keystore AES key under its own alias and applies the same hardware authorization policy as optional wallet protection. Only the test key is removed. The screen does not initialize the wallet vault or access a backup. Enter the completion code shown after success within three minutes. A missing enrollment, cancellation, backgrounding during the exercise or unverified cleanup cannot yield a successful result. Existing wallet use does not require this exercise.

The completion code confirms a local operator observation. It is not remote attestation. A compromised host or operating system can falsify results. The check does not establish that the hybrid transaction keys are hardware resident. Device protection wraps a separate password-encrypted backup. Never enter a recovery phrase or wallet password in the qualification tool. Close the exercise and disable USB debugging after testing.

For isolated x86_64 emulator testing use `-Mode Emulator` with the dedicated emulator serial and optional `-Port` for a separate ADB server. This mode verifies installed packages only and always reports `HardwareCheck` as `not-run`.
