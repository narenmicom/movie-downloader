# Manage downloaded movies on the PC

Users want to see which downloaded movies are still on their configured PC and remove files to free up space.

## In scope

- Add a dedicated PC library tab to Android’s main navigation. Open the same view from Manage storage.
- If the PC has no configured movie folder, let the user choose one from either the Windows companion or the paired mobile app. Once configured, both apps use the saved PC folder and skip folder selection during setup.
- Use the PC folder the user chooses during setup as the library root. For example, selecting D:\Family Movies makes that folder and all its subfolders the library.
- Include all movie files there, including movies added manually and movies qBittorrent has stopped tracking.
- Show the free space on the drive that holds the configured folder and refresh it after deletion.
- List the largest files first. Show each filename, file size, and folder path so users can distinguish copies.
- Ask for confirmation before permanently deleting a selected movie from the PC. Canceling leaves the file in place.
- When a user searches for a movie, check the selected PC’s library first and show matching files, including manually added movies, so the user can see which copies are already available on disk. Then search torrents automatically and display those results below the library matches.

## Proposed design

Open the library for the currently selected PC and show its name and configured folder. The Windows companion owns that folder setting, scans the files, and reports free space. Pairing must work before a folder is chosen so the phone can make the first selection.

When the user confirms deletion, the companion checks that the selected file is still the same file inside the configured folder, then deletes only that file. If the PC is offline or the file has changed, show the outcome and require a fresh selection before retrying. After a successful deletion, reload the list and free space.

For manually added files, use the filename and year when available. Show uncertain matches with their paths. If the library is unavailable, say so and continue the online search.

## Implementation steps and checks

1. **Make folder setup work from either app.** Let the companion accept pairing before folder selection. Keep a saved folder on upgrade. When no folder is configured, let either app set it and have the companion save the first valid choice. Check fresh setup from each app, restart with a saved folder, and simultaneous selections.
2. **List movies from the PC’s disk.** Have the companion scan the selected folder recursively and return movie files with their sizes and folder paths, plus available space on the drive. Check nested folders, manually copied movies, duplicate filenames, an empty folder, and a link pointing outside the selected folder.
3. **Connect the Android library.** Add the PC library tab and route Manage storage to it. Check that both entry points show the selected PC, the same free space, and the same largest-first list. Switch PCs and disconnect one to verify the app identifies an unavailable library.
4. **Verify permanent deletion end to end.** Show the filename, size, and path before confirmation. Test with disposable files on Windows. Cancel must retain both same-named copies in different folders. Confirm must remove only the selected copy and refresh the list and free space. Also check a replaced file and a disconnected PC. Run the relevant Gradle checks before committing the implementation.
5. **Check the library first in movie search.** Search for a manually added movie and verify its local copy appears first and torrent results appear underneath without another tap. Also test a missing title, similar titles with different years, and an offline PC.
