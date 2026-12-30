# Manage downloaded movies on the PC

Android phone and TV **0.1.4** and the Windows x64 companion **1.0.3** support folder browsing and confirmed deletion over SMB, with automatic fallback to the paired companion. Use 1.0.3 when upgrading from Windows 1.0.2, which had a share-discovery issue. Both installers, their update signatures and the SHA-256 checksums are on the [published release](https://github.com/narenmicom/movie-downloader/releases/tag/windows-v1.0.3).

## Library behavior

Open **PC library** or **Settings → Manage storage** to browse the selected PC. The Windows companion owns the movie folder setting. If it is empty, a paired device can select a suggested folder, or someone at the PC can choose a different location. The companion saves the first valid choice and reuses it after restart.

The configured folder is the library root. Each folder shows its subfolders, supported video files ordered largest first, and free space on the drive. Movies copied there manually or no longer tracked by qBittorrent are included. Movie search checks filenames across the library and shows local matches with their paths above torrent results. If the PC is offline, online search can still continue.

### SMB and companion fallback

Windows 1.0.3 uses Windows Management Instrumentation (WMI) to discover existing disk shares. It chooses the closest ordinary share containing the configured folder and gives the paired app the share name and relative path. For example, if Windows shares `D:\Media` and the configured folder is `D:\Media\Family Movies`, the TV opens at `Family Movies`. Browsing stays within that folder even though the share includes its parent.

In **PC library → Windows share sign-in**, enter a Windows account with access to the share. A successful sign-in is saved in encrypted storage on that Android device. **Windows share (SMB)** identifies a signed SMB 2/3 connection. **Windows companion** identifies the paired connection used when there is no suitable share, the share is unreachable, or sign-in fails. Both routes support folder navigation. **Forget Windows sign-in** clears the device’s saved account.

**Delete file** shows the filename, size and folder before **Delete permanently**. Both routes recheck the selected file’s identity before deletion so a replacement or a same-named copy elsewhere is protected. The SMB account needs delete permission. A denied or uncertain deletion requires a refresh and a fresh selection. The app never replays that deletion through the fallback route. A successful deletion reloads the listing and free space.

## Verified for this release

| Environment | Passing checks |
| --- | --- |
| Windows runner | Created a real SMB share on a parent folder. The companion returned the expected share name and relative movie folder. The packaged MSI installed and uninstalled successfully. [Windows installer run](https://github.com/narenmicom/movie-downloader/actions/runs/52721250260) |
| Android phone and TV emulators with Samba | Both listed nested folders, rejected deletion on a read-only share and rejected a stale file selection. Deleting a nested movie preserved the same-named copy at the root. TV remote navigation also passed. [Phone and TV CI](https://github.com/narenmicom/movie-downloader/actions/runs/52721256157) |
| Phone emulator with the paired companion | An unavailable SMB share triggered fallback. The UI test cancelled a deletion, confirmed a subsequent deletion, browsed the surviving nested copy, and checked local search and offline PC behavior. [Companion handoff test](../../androidApp/src/androidTest/kotlin/HandoffTest.kt) |

## Pending physical Android TV and Windows PC checks

Use the published APK and MSI on the same home LAN. Set up a disposable movie folder with two same-named videos of different sizes, one at the root and one in a subfolder. Add an empty folder and leave a sibling folder outside the library root. Keep the companion running for both connection modes.

- [ ] **Install and pairing.** Install or upgrade both devices. For an upgrade, verify the saved PC pairing and movie folder survive. Open the same library from **PC library** and **Manage storage**.
- [ ] **Sign-in and TV remote.** Share the parent folder on Windows. Enter credentials with the TV remote and verify **Windows share (SMB)** appears. Use the D-pad, Select and Back to open the nested and empty folders and return to the library root. Confirm the sibling folder is inaccessible. Relaunch the app and check that the saved sign-in works.
- [ ] **Delete on the PC.** Cancel once and verify both copies still exist in Windows File Explorer. Then confirm deletion of the nested copy. Check the root copy survives, the TV listing refreshes and the displayed free space agrees with Windows within display rounding.
- [ ] **Permissions and changed files.** With a read-only Windows account, verify SMB browsing works and deletion is denied. With delete permission, replace a disposable file on the PC while its confirmation dialog is open on the TV. Confirm the replacement survives and the app requires a fresh selection.
- [ ] **Fallback and recovery.** Temporarily remove the test share while leaving the companion online. Refresh and verify **Windows companion** appears. Browse the same root and confirm deletion of a fresh disposable file. Restore the share, refresh and verify **Windows share (SMB)** returns. Take the PC offline and confirm the TV reports that the library is unavailable.

When recording results, include the TV model and Android version, Windows version, installed app versions, and the displayed connection mode for any failed step.
