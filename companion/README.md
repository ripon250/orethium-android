# OTH Portfolio for Android 0.11.0

This optional native viewer tracks one **public** Orethium devnet address over a USB connection to a trusted computer. It is separate from the offline wallet. It cannot create a wallet, hold keys, approve a transaction or sign a message. Never paste a private key, recovery phrase, password or backup into this app.

## Verify build 18

Place the downloaded APK and signed `Orethium-0.11.0-Builds.json` in the same directory. From a trusted checkout with an independently confirmed public key pin run `node tools/verify-downloads.mjs ../downloads Orethium-Portfolio-0.11.0-android-debug.apk`, replacing the directory as needed. Check Android build code 15 and the signing identity before updating. The read-only companion needs network access to the forwarded local reader. It never needs a wallet unlock.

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
