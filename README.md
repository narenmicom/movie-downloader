# Family Movies

One Android APK serves phones and Android TV. A Windows companion pairs over the home network and submits transfers to a separately installed qBittorrent 5.x. Use only material you have permission to download.

## Build

Use JDK 17 with the Android SDK (platform 35 and build tools 35). Set ANDROID_HOME or use local.properties. The wrapper pins Gradle 8.13.

```sh
./gradlew :shared:jvmTest :shared:testDebugUnitTest :windowsApp:test \
  :androidApp:lintDebug :androidApp:assembleDebug :windowsApp:windowsZip
# With disposable Android emulators attached
./gradlew :androidApp:connectedDebugAndroidTest
# On a Windows x64 build host with the MSI packaging tools
./gradlew :windowsApp:packageMsi
```

- Android debug APK lives under `androidApp/build/outputs/apk/debug/`. Install the same file on both devices. Use the phone or Leanback launcher.
- Extract `windowsApp/build/distributions/FamilyMovies-windows-x64.zip` on Windows x64. With Java 17 on PATH, launch `FamilyMovies.cmd`. The MSI packages its own runtime. Start at sign-in requires the installed build.
- The Android setup screen supports browsing before pairing. Direct qBittorrent requires a trusted HTTPS Web UI with an explicit port. These credentials grant broad access to qBittorrent outside the app. A direct connection cannot host family sync.

## Android screen architecture

Phone and TV share the screen ViewModels under `androidApp/src/main/kotlin/`. The home, search, details, bookmarks, downloads, setup, settings and library packages own their screen state and actions. Compose observes read-only state flows. The activity retains navigation and the selected release during setup. Room, the transfer queue and background workers continue to use the same repository. Catalog ViewModels accept a `CatalogReader` so tests can exercise topic resolution and cached responses without contacting a provider.

## Companion setup

1. Install and open qBittorrent separately. Automatic setup is opt-in and requires the standard Windows installation, a stopped process and a profile with no Web UI settings. It saves a backup next to the INI, creates a random login and restricts the Web UI to loopback. For an existing Web UI, use manual setup with the local port and credentials.
2. Choose a dedicated family directory on Windows, or pair first and choose one of the suggested Family Movies folders in **PC library** on Android. New requests wait for a folder. Windows can change the folder for future transfers at any time. Use `--setup` at launch to edit connection settings.
3. After connecting qBittorrent, select **Install Jackett** to run the interactive Windows installer through WinGet. Choose the Windows service to start it automatically. Select **Set up TamilMV** for an existing installation, or **Skip** to continue without fallback. The companion uses the local dashboard at 127.0.0.1:9117, adds TamilMV only when missing and checks its search capability before saving the key. For a password-protected dashboard, sign in there, add TamilMV, then paste the key into **Manual setup** and select **Test and save key**. **Manage Jackett** lets you retry, change the key or disable fallback while the companion runs. Only magnet-bearing results are usable.
4. Allow TCP 9443 and local DNS-SD on the private network only. Do not forward ports. Compare the entire SHA-256 fingerprint shown on both devices before submitting the two-minute PIN. Five failed guesses close pairing. Saved connections pin the certificate. When the IP changes on the same network adapter, the companion rebinds and advertises the new private IPv4 address. Android checks the saved certificate and PC identity before updating the address. If discovery is blocked, reconnect in setup. Direct connections keep the address you entered.
5. Keep the tray process running for sync, queued submissions and notifications. Adding another PC keeps the preferred download destination unless you select the new PC for future downloads. The first paired PC hosts family data. Settings can move it to a second paired PC with empty household data. Keep both online until activation. If interrupted after the source freezes, retry the same destination. Transferred identities get sync access only. Revoke migrated devices on the new host.

## PC library

Open **PC library** or **Manage storage** on the phone or TV to browse the selected PC’s movie folder. Select a subfolder to open it, or use Back or **Parent folder** to go up. Each folder lists its movies largest first. Search checks these filenames before querying the catalog. Direct qBittorrent connections only support transfer management.

If Windows already shares the movie folder or a parent folder on the LAN, the companion advertises the closest ordinary share. In **PC library**, choose **Windows share sign-in** and enter the Windows account with access to that share (for example, `FAMILY-PC\alex`) and its password. Android remembers a successful sign-in in encrypted storage on that device and uses signed SMB 2/3. **Forget Windows sign-in** removes the saved account. The Windows account needs delete permission to remove movies over SMB.

The library shows **Windows share (SMB)** or **Windows companion** above the folders. It uses the paired companion when a usable share or login is unavailable, including with older companions. An uncertain or denied deletion requires refreshing and selecting the file again.

Paired devices can permanently delete individual files here, including manually copied movies. Check the filename and folder before confirming. This deletes the selected file only. Use Downloads to manage the associated qBittorrent transfer.

## Missed completions

The companion checks family transfers every 15 seconds while running and records completions seen in live snapshots. A paired device can collect missed notifications after sleep even if the transfer later leaves qBittorrent. Each device acknowledges its own notifications after saving the delivery state. Android notification permission is required. Turning off completion alerts in Settings dismisses pending alerts on the next refresh. Direct mode can report only transfers still visible in qBittorrent. A transfer removed between observations may go undetected.

## Storage and recovery

Android uses Room for durable state, cached pages and the edit outbox, with Keystore-backed encrypted preferences for credentials. WorkManager handles deferred checks. The companion uses SQLite under the current user's LocalAppData, Windows DPAPI for the connection configuration and a local PKCS12 server identity. Protect the entire directory. Seven verified daily snapshots rotate locally. Restore imports shared watchlist and preference records only, preserving current device authorization, receipts and PC role. It rejects snapshots from another migration epoch.

A family tag, per-transfer generation, movie tag and hash distinguish ownership. Cancellation keeps data. Deleting an entire transfer and its files requires explicit confirmation in Downloads. qBittorrent has no atomic compare-and-delete operation. Do not manually reassign tags, replace torrents or reuse the family directory for personal data while commands are in flight.

## Tests and release gates

Pull requests run Kotlin formatting, unit tests, Android lint and builds. Separate API 34 phone and Android TV emulators exercise touch and remote navigation. The phone job also checks pairing, incremental sync, PC library operations and offline handoff against a disposable companion. Run `./gradlew checkKotlinFormat` locally to check Kotlin sources and Gradle scripts. Use `./gradlew formatKotlin` to apply the same formatter.

The emulator CI jobs also browse a disposable signed Samba share, check a read-only share and verify that deleting a nested movie preserves a same-named copy. Windows CI checks discovery against a temporary Windows share.

The default tests use synthetic data, loopback Ktor, TLS and a mock Web API. The opt-in Android bridge test runs separate instrumentation processes across a companion outage. With a fresh disposable AVD and adb on PATH, set FAMILY_DISPOSABLE_AVD to its serial and run `scripts/emulator-handoff.sh`. It uses port 19443, leaves the test installation on that AVD and never clears a device. The TEST_QB_TEMP override is only for an isolated developer fixture with a synthetic loopback seeder on port 59390. Never point tests at a personal profile.

## In-app updates

Phone, TV and Windows check the public GitHub releases at startup and daily. **Settings → App updates** on Android and **Check for updates** in the companion or tray run a manual check. Android also schedules a daily background check when notifications are allowed. Choose **Later** to dismiss an offer. **Download and install** verifies the installer signature before opening the system installer. Android may first ask you to allow installations from Family Movies. Windows closes the companion when setup opens. Start the installed companion after setup.

Install the first update-enabled build manually. Keep using the same Android signing certificate, including for offline installs. The update signature is separate from Android and Windows platform signing.

### Preparing an update

1. Bump the relevant version in `shared/src/commonMain/resources/family-releases.properties`. Increment `androidCode` for every new APK. Build the APK or Windows MSI using the commands above.
2. On the signing machine, run the matching command with Python 3 and OpenSSL. The APK needs its Gradle output metadata alongside it. Keep the private RSA key outside the repo at `~/.config/family-movies/update-signing.pem` or set `FAMILY_UPDATE_KEY` to its location. Back it up securely. Installed clients trust the public key shipped with them.

```sh
python3 scripts/prepare-update.py androidApp/build/outputs/apk/debug/androidApp-debug.apk
python3 scripts/prepare-update.py "windowsApp/build/compose/binaries/main/msi/Family Movies-1.0.1.msi"
```

3. Review the installer, its detached signature and checksum in `build/updates/<tag>/`. After approval, attach all three files to a stable GitHub release using the printed tag (`android-vX.Y.Z` or `windows-vX.Y.Z`). Drafts, prereleases and releases missing either the installer or signature are ignored. The signature covers the UTF-8 prefix `family-movies/EXT/X.Y.Z\n` with one trailing newline followed by the installer bytes. Choose a license and production signing identities before public distribution.

The API inventory is in [openapi.yaml](openapi.yaml). Both clients use OkHttp for shared JVM and Android transport. Ktor serves the Windows API. Family sync sends changes since the device’s last saved revision, including bookmark removals. Older companions and devices use full snapshots. Restore, migration and changes to preference-sharing scope trigger a fresh snapshot.

## Remaining work

The requested SMB folder browsing, confirmed file deletion and companion fallback are implemented on phone and TV. On Windows, the movie folder or a parent folder must already be shared. The installer checks share discovery on a real Windows SMB share before publishing a build artifact.

Remaining validation includes a physical Android TV paired with a household Windows PC, large household syncs, concurrent edits during migration, DHCP changes, live Jackett searches and upgrades from prior production installations.
