# Family movie downloads

Family members can find a movie on an Android phone or Android TV and start a download on a computer at home without visiting torrent websites.

Phones are expected to account for roughly 60–70% of use and TVs for about 30%. These are estimates.

## In scope

- Support touch controls on phones and remote controls on Android TV.
- Offer device setup on first launch. Users can skip it and go directly to Home to browse, search, and save personal bookmarks.
- Show releases in all languages on the home screen, newest first. Let users filter by language. Saved download preferences do not change this default order.
- Show Personal and Family as separate rows on the home screen. Each row has a View All action that opens the corresponding watchlist. Keep search and active downloads accessible from Home.
- Support multiple ways to search 1TamilMV. Use the Windows companion to manage Jackett as a second route. Search from the phone or TV with internet access even when the download computer is off.
- Provide separate Personal and Family bookmark buttons. One tap saves the movie to the chosen list without a popup. Personal bookmarks stay on each phone or TV.
- Sync the family watchlist through the Windows companion. Save offline edits locally until each phone or TV reconnects. Neither list requires a file selection or starts downloads automatically.
- Default to movie cards showing the title and any available poster and year from 1TamilMV. Selecting a card shows available versions grouped under that movie.
- Offer a detailed list with one entry per release. In both views, let people compare versions by file size, quality, and audio language when available.
- Keep Language, Quality, and Size visible above search results. Put Year, Subtitles, Video codec, and Release type under More Filters. Filter availability depends on the details available for each release.
- Default Search to Smart ranking. Show exact title matches before partial matches, then rank versions of the same movie by preferred language, quality, and availability. Let users change the sort order manually.
- Let users choose between recommendations, automatic selection, and manual selection. Save preferences for language, quality, maximum file size, and subtitles.
- Offer two optional sharing modes in Settings. Copy once transfers download preferences and leaves devices independent. Keep in sync automatically shares edits in both directions. If both devices edit the same preference, the latest edit wins.
- Share only audio language, quality, maximum file size, subtitle preference, and selection mode. Notifications, automatic retry, display settings, credentials, and pairing details stay on each device.
- Discover the Windows companion on the home network. Pair each phone or TV once by entering the six-digit PIN shown on the PC. The companion supports Windows only in the first version.
- Allow direct setup without the companion app by entering qBittorrent’s Web UI address, port, and credentials once.
- Show available download devices on the home network and let the user save a preferred device.
- If no destination is saved, pressing Download opens setup and preserves the selected movie and version. Continue automatically after a successful connection, subject to duplicate and storage checks.
- Tap Download once to submit a selected version. If another version is already downloading or complete in the family list on that computer, show it and ask before adding a second copy. Keep the existing version.
- If the preferred device is offline, keep the request queued and send it automatically when the app can reach that device again. Most households are expected to have one download device. Revisit backup destinations after the first version.
- Support only qBittorrent in the first version, both through the Windows companion and via direct setup. The computer running qBittorrent downloads and stores the movie.
- Only show and manage downloads added through the family app. If a requested torrent already exists as a personal download, leave it untouched.
- Keep movie details open after submission. Replace the Download button with progress, speed, and estimated time remaining during a transfer, or “Waiting for PC” while the computer is offline. See the [download status sketches](../sketches/download-status-sketch.html) for both states.
- Notify all paired phones and TVs when a family download finishes, including devices that did not request it.
- Enable automatic retry by default and let users turn it off in Settings. For recoverable failures, retry up to three times when enabled, then notify only the requesting phone or TV if the download still fails. If automatic retry is disabled, notify that device on the first failure. Always show the failure reason and a manual Retry button from the first failure.
- Organize Downloads as one scrollable screen with collapsible Active, Queued, Failed, and Completed sections on phones and TVs.
- Show Pause or Resume alongside Cancel on movie details. For a request still waiting on the phone or TV, Cancel removes the pending request. Cancelling never deletes files.
- When the destination lacks space, show the required and available space. Offer a smaller version if available, storage management, or a wait option that keeps the selected version queued.
- Offer file deletion only in Downloads. Any family member can delete a family download, regardless of who requested it. Before deleting files, ask for confirmation and explain that the movie will be removed from the shared computer for everyone.

## Search and availability

**Search routes.** 1TamilMV is the confirmed catalog. [Jackett](https://github.com/Jackett/Jackett) can query it through a separate service and return standardized Torznab results. Its TamilMV integration uses the same upstream search endpoint as the site. This adds another way to access the catalog, without guaranteeing fresh results during a site outage. No additional catalog has been selected.

**Proposed fallback.** Search directly from Android first so the PC can be off. On a connection or parsing failure, ask the paired Windows companion to try its local Jackett instance once if available. A valid empty result ends the search. Keep the original source and torrent identity across routes. Never silently substitute a different release. Test direct access with the PC off, Jackett with direct access failing, and both routes with the upstream unavailable.

**Cached results and background refresh.** If direct search fails and Jackett is unavailable or also fails, immediately show matching results saved on this phone or TV with the last successful refresh time. Preserve the current query and filters. With no matching cache, show “Search unavailable” and Retry. Automatically refresh in the background when connectivity returns, subject to Android scheduling. If the source fails while the device remains online, retry with backoff. Only a successful response replaces cached data. Refreshing never changes a queued selection.

**Search cache retention.** Expire each result set seven days after its last successful refresh. Reading cached results or failing to refresh them does not restart the clock. Treat expired results as a cache miss and remove them during cleanup. Preserve personal bookmarks, the family watchlist and queued downloads independently.

**1TamilMV feasibility.** A read-only desktop check of the [site’s search client](https://www.1tamilmv.de/search/assets/js/search.js?v=1776518562) and two public topic pages supports a two-step design. Search returns topic IDs and titles. Fetch the selected topic to resolve individual versions. The [Jackett integration](https://github.com/Jackett/Jackett/blob/master/src/Jackett.Common/Indexers/Definitions/TamilMV.cs) was reviewed in source code. A running instance has not been tested.

**Search reliability.** With the site’s default request settings, “Killer” returned 43 total results, “Big Buck Bunny” returned a valid empty result and “Vikram” returned HTTP 525. A separate request using Jackett’s parameters also returned 525. Show source failures separately from successful empty searches. These samples do not establish an uptime rate. Avoid promising full-catalog version filtering from topic titles alone.

**Version evidence.** Across two topics, 11 of 11 attachment names matched the corresponding magnet display names and had distinct torrent identifiers. All 11 included size and language text. Six had an explicit numeric resolution or 4K label. Labels are claims from the source. File contents, actual size, audio tracks, posters, seed counts and availability were not verified. Keep unknown values visible and avoid automatic selection when a required preference cannot be verified.

**Queue proposal.** Save the exact magnet reference, torrent identifier, provider name, provider-specific release ID and chosen label locally. Match by identity and display name, never by row order alone. If the selected release cannot be resolved safely, ask the user to choose again. No torrent was submitted or downloaded. Delayed handoff, Android phone and TV access and behavior on the home network still need testing with an authorized sample.

**Use only 1TamilMV for artwork and movie details.** No TMDB integration or additional metadata API key is required. A missing poster should leave the title and available release details readable.

Search must work while qBittorrent is offline. One option is for Android to query supported sources directly. Check that each source provides usable download links and file sizes. [qBittorrent’s Web API](https://github.com/qbittorrent/qBittorrent/wiki/WebUI-API-%28qBittorrent-5.0%29) supports submitting requests and checking progress.

**Keep the queue on the requesting phone or TV for the first version.** Most requests happen at home. The app retries automatically when it can run and reach the preferred computer on the home network. A phone away from home or a powered-off TV can delay submission. Android may delay background retries. Once the computer accepts the request, it can download independently.

[Android WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent) is one option for retries across restarts. Local queuing needs no hosting subscription.

## Choosing a version

**Select a version, then press one Download button.** On phones and TVs, selecting a row changes the selection without starting a download. The button shows the selected size when known and the destination. The [movie details sketches](../sketches/movie-details-sketch.html) illustrate the same layout with the PC online and offline. The offline label “Queue” is proposed. The example movie and sizes are fictional.

- **Smart recommendation.** Highlight the best match and let the user choose another version.
- **Automatic selection.** Preselect a matching version using saved preferences so one press of Download submits it. If no match can be confirmed, ask the user to choose before queuing anything.
- **Manual selection.** Show all available versions and let the user choose each time.

**Check for duplicates in all three modes.** Recheck queued requests when the computer reconnects. If another version appeared while offline, hold the request for confirmation. If the exact torrent is already in the family list, show its status instead of submitting it again.

## Watchlist sync

The first Windows companion paired during household setup automatically becomes the primary PC for the family watchlist and shared preferences. Users can change the primary PC later in Settings. Pairing another PC or changing the preferred download destination leaves the primary PC unchanged. A direct qBittorrent connection cannot host family sync. Each participating phone or TV pairs with that PC for sync. If someone saves a movie on a phone while the PC is off, the phone sends the edit when it can reach the companion again. The TV receives the change on its next sync. The phone and TV do not need to be online together.

**Changing the primary PC.** Both Windows companions must be online. When the user changes the primary PC in Settings, automatically transfer the family watchlist and shared preferences. If either PC is unavailable, keep the current primary and offer Retry. Personal bookmarks, download destinations, queued downloads and movie files stay where they are.

**Automatic reconnection.** Trusted phones and TVs reconnect to the new primary for family sync without entering a new PIN. Devices that were offline during migration reconnect when they return, even if the old PC has since shut down. Revoked devices remain blocked. The switch leaves existing download pairings unchanged.

Manual qBittorrent setup alone supports personal bookmarks and download management. Sharing a watchlist requires pairing with the companion. Personal bookmarks and pending download requests stay on the originating device.

## Finding and pairing devices

The [device setup sketches](../sketches/device-setup-sketch.html) show discovery, PIN entry, troubleshooting, and manual connection using sample data. Both setup paths are available on phones and TVs.

**Companion setup.** The phone or TV lists computers announced on the home network using [Android network service discovery](https://developer.android.com/reference/android/net/nsd/NsdManager). Select the PC and enter its six-digit PIN. The app remembers the pairing for future sessions. Discovery alone does not grant access.

**Manual setup.** Connect directly using qBittorrent credentials when the companion is absent or discovery is blocked. Both paths use the same preferred device and local queue rules.

**First launch.** Show device setup once. Choosing “Browse movies first” opens Home without pairing. If discovery finds no computers, offer troubleshooting, another scan, and manual setup.

**First download after skipping setup.** Return to movie details with the selection intact. If setup succeeds, continue the download. If setup is cancelled, leave the selection in place without queuing a request. A saved computer that is temporarily offline still uses the normal queue.

## Proposed Windows companion

**Confirmed prerequisite.** Users install qBittorrent independently. If it is missing, the companion pauses setup and offers “Check again” after installation. The companion does not download or run the qBittorrent installer.

The [Windows companion sketches](../sketches/windows-companion-sketch.html) show first launch, pairing and system tray controls. Automatic setup is the default. With explicit permission, the companion enables the Web UI for local access on this PC, configures credentials and tests the connection. Guided manual setup is always available and walks the user through enabling the Web UI, entering credentials and testing the connection. Paired phones and TVs use a temporary six-digit PIN. The qBittorrent credentials stay on the PC for this setup path.

**Optional Jackett integration.** During Windows setup, recommend Jackett for search fallback. Install it only if the user selects “Install Jackett”. Skipping or failing this step leaves pairing and download management available. The companion helps configure and manage Jackett for 1TamilMV. Keep its API key on the PC and exclude it from logs and result links. Phones and TVs use their existing pairing. Direct Android search remains available without Jackett. The [official installer](https://github.com/Jackett/Jackett#installation-on-windows) supports a Windows service. Test installation, configuration, permissions, status checks and recovery on Windows before promising unattended setup.

**Family download folder.** Choose one dedicated folder during Windows setup. Users can change it later in the companion. Folder changes apply only to future downloads. Active and completed downloads stay in their original locations. Check free space on the drive containing the destination folder. Leave qBittorrent’s default location for unrelated downloads unchanged.

**Companion startup.** By default, the companion starts silently in the system tray at Windows sign-in. Users can disable “Start at sign-in” from the tray menu. If qBittorrent is installed but closed when the companion starts, the companion launches it automatically, minimized. If it is already running, the companion connects to the existing instance.

From the system tray, users can open the companion, pair a device, manage paired devices, toggle startup at sign-in or exit. Exiting leaves qBittorrent running. Paired access and shared watchlist and preference sync resume when the companion restarts. Manual connections remain independent.

**Paired devices.** Show each phone or TV’s name, connection status and last-seen time. Windows users can rename a device or revoke its access. Revocation ends that device’s companion session and requires fresh pairing for future access. It leaves separately configured direct qBittorrent credentials unchanged.

## Protecting personal downloads

**Filter family downloads in the app for both setup paths.** The app checks that a download belongs to the family list before displaying it or acting on it, including deletion. This approach assumes trusted household devices. The [qBittorrent Web API](https://github.com/qbittorrent/qBittorrent/wiki/WebUI-API-%28qBittorrent-5.0%29) supports filtering by tag, but direct credentials still grant broader access outside the app.

## Out of scope for the first version

Family members handle playback separately. The app and Windows companion will not stream movies, launch external players, or set up network file sharing.

## Home navigation

The [phone and TV sketches](../sketches/home-sketch.html) show the two agreed watchlist rows with sample movies. The layout proposes bottom tabs on phones and a left menu on TV. Keep search visible on the phone home screen and in the TV menu. Highlight the focused movie on TV so remote users can see what pressing OK will open.

## Search screen

The [Search sketches](../sketches/search-sketch.html) show the same fictional query in both views. Movies groups versions by title and year. Releases shows each version separately. Both phones and TVs start in Movies and can switch to Releases.

**Smart ranking** applies to Search only. For example, searching for “Vikram” places “Vikram” in 720p above “Vikram Vedha” in 1080p even when the user prefers 1080p. A missing seed count means availability is unknown. Manual choices include Best match, Newest first, and Most seeders when counts are available.

The proposed layout filters individual versions before grouping, so each movie card counts only matching versions. Switching views preserves the query and filters.

## Downloads screen

The [Downloads sketches](../sketches/downloads-sketch.html) show the agreed collapsible sections with sample data. The proposed layout shows counts beside each heading and starts with Completed collapsed. On TV, selecting a movie reveals controls beside the list. Both layouts show free space and a Manage action for the destination drive.

Distinguish requests waiting on this phone or TV from downloads already queued on the PC. If the destination drive cannot be checked, show that space is unknown.

**Lost contact with the PC.** A transfer may still be running. Refresh its status when the connection returns before attempting recovery. Waiting for the PC does not consume the three retries.

## Proposed Settings screen

The [Settings sketches](../sketches/settings-sketch.html) group devices, download preferences, notifications, and storage in one scrolling list on phones. On TV, the remote selects a category on the left and changes its settings on the right. Storage links to Downloads for file management.

The [sharing sketch](../sketches/share-preferences-sketch.html) shows both sharing modes. The proposed flow uses the Windows companion. The sender selects a paired device and a sharing mode. The recipient reviews changed values and can accept or decline. Both modes transfer only the five download preferences. Watchlist sync operates separately.

## Proposed download flow

With the PC asleep, a family member searches on a phone, chooses a version, and taps Download. The phone saves the selection and shows “Waiting for PC.” On reconnection, the phone checks for duplicates and available space on the destination drive. If the user chooses to wait for space, the app retries the original version when it fits. Once qBittorrent accepts it, other devices can see the family download, even if the phone leaves home.

For paired devices, the Windows companion could relay download commands to qBittorrent and keep its credentials on the PC. Manual connections would use the Web API directly.

## Technical architecture

**Confirmed stack.** Native Kotlin on Android phones and TVs, Kotlin Multiplatform (KMP) for shared logic, and Kotlin/JVM with Compose Desktop for Windows.

**Single repository.** Keep the phone and TV interfaces, Windows companion and shared KMP code in one repository. Build and release Android and Windows independently. Test shared changes against both targets and check that a new release still works with the previously released counterpart.

**Android packaging.** Follow [Android’s single-app recommendation](https://developer.android.com/training/tv/get-started/create). Use one application ID and release version. Produce one signed APK for direct family installs. Use separate phone and TV launcher activities with `LAUNCHER` and `LEANBACK_LAUNCHER` respectively. Mark Leanback and touchscreen hardware as optional. Before release, install and upgrade the same APK on a phone and a TV, verify the correct interface opens and complete the TV flow using only the remote.

**Public distribution.** Plan one public, open-source GitHub repository with public release notes, Android APKs and Windows installers. Keep signing keys, credentials and household data out of the repository and release assets. Choose an open-source license before publication.

**Updates and offline installation.** Phones, TVs and the Windows companion each check [public GitHub Releases](https://docs.github.com/en/rest/releases/releases) automatically without a GitHub login. Android devices can check while the PC is offline. When an update is available, notify the user and wait for approval before downloading the installer or starting installation. Dismissing the prompt leaves the current version running and downloads nothing. If GitHub is unreachable, local features remain available. Family members can also share the same installers directly for offline installation and upgrades. Keep the Android signing identity consistent across both paths.

**Android phone and TV.** Use native Kotlin for both Android interfaces. Share search, ranking, queue and network logic between phone and TV in the Android project. Build touch screens with Jetpack Compose and remote-controlled screens with [Compose for TV](https://developer.android.com/training/tv/playback/compose). Room stores personal bookmarks, pending requests, cached search results and refresh times, cached family data and unsent edits. DataStore holds local preferences. Protect tokens and manual credentials with Android Keystore-backed encryption.

**Independent search.** Android separates the catalog identity from the access route. Android handles direct search and calls the paired companion for fallback. The Windows adapter communicates with Jackett locally. Each adapter returns normalized movie and release data with source identifiers and explicit unknown fields. Before building the full UI, verify search, version matching, size extraction and usable download references on a phone and TV with the PC off. Distinguish source failures from zero results. If direct access fails, revisit the search design before committing to a backend. No hosted service is planned.

**Shared module.** Phone and TV use the same Android target. Add a [Kotlin Multiplatform module](https://kotlinlang.org/docs/multiplatform/multiplatform-share-on-platforms.html) with Android and desktop JVM targets. Share the qBittorrent client used by direct Android connections and the companion, API models, family download checks, sync rules and common tests. Keep Android discovery, background scheduling and secure storage on Android. Keep Windows startup, credential storage and process management on Windows.

**Windows companion.** Use [Compose Desktop](https://kotlinlang.org/docs/multiplatform/compose-desktop-components.html) for setup and tray controls and Ktor for the local HTTPS API. Validate automatic qBittorrent configuration, tray behavior, sign-in startup, credential storage, firewall access and [Windows packaging](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html) on Windows.

**Windows data.** Each companion stores its own pairings and download receipts in SQLite. Only the primary PC stores the family watchlist and shared preference changes. Keep qBittorrent credentials in Windows Credential Manager. The companion contacts qBittorrent on loopback. qBittorrent owns transfers and files.

**Connection paths.** Discover the companion using DNS-SD. Request [Android local network access](https://developer.android.com/privacy-and-security/local-network-permission) at device setup where required. Denial leaves internet search and personal bookmarks available. Authenticate pairing with a short-lived, rate-limited PIN using an established secure pairing protocol. Bind subsequent connections to the paired PC identity and issue a revocable token per device. Manual mode connects directly to the [qBittorrent Web API](https://github.com/qbittorrent/qBittorrent/wiki/WebUI-API-%28qBittorrent-5.0%29) and bypasses the companion. It cannot provide companion sync or revocation.

**Download API.** Submit a stable request ID, selected release and target device ID to `POST /v1/downloads`. Return the existing receipt on replay. Check ownership, duplicates and free space before adding. Reconcile uncertain submissions against qBittorrent by torrent hash before retrying. Never claim a matching personal torrent. Read status through `GET /v1/downloads`. Recheck the family tag on every action. Keep cancellation separate from confirmed file deletion.

**Recovery.** Save the request locally before submission. Retry on app open and reconnect, with [WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work) for deferred background work. Offline waiting does not consume retries. Refresh progress while visible and notify once when completion is observed. A sleeping TV may receive that update later.

**Sync API.** On the primary PC, exchange pending edits and changes since the last acknowledged revision through `POST /v1/sync`. Keep removal records so offline devices cannot restore deleted bookmarks by replaying stale data. Copy once sends a snapshot. Two-way sharing resolves each of the five settings separately by latest edit. Never sync credentials or the local download queue.

**First end-to-end check.** Use an authorized sample torrent. Queue it while the PC is off, restart Android, reconnect, simulate a lost acknowledgement and verify exactly one family transfer. Confirm a personal torrent remains untouched. Repeat on TV using only the remote.
## Proposed database architecture

Use [Room for Kotlin Multiplatform](https://developer.android.com/kotlin/multiplatform/room) over SQLite on Android and Windows JVM. Each installation has its own database. Share record types and validation rules in Kotlin. Give Android and Windows separate schemas and migrations because they own different data. Exchange changes through the paired companion API. Never share a database file over the network.

### Phone and TV

| Tables | Keys and purpose |
| --- | --- |
| `destinations` | Stable destination ID, display name, connection mode, last address and credential reference. Store the preferred download ID and primary sync PC ID separately in device settings. |
| `movies`, `releases` | A movie can have many releases. Give each a stable ID. Store source references, torrent identity and optional size, language and quality. Title alone cannot identify a movie. |
| `searches`, `search_results` | A query and its filters map to ordered result IDs. Expire each set seven days after a successful refresh. Delete unreferenced metadata only. |
| `personal_bookmarks` | One row per saved movie on this installation. Never send these rows to Windows. |
| `download_requests` | One UUID per request. Save the destination ID, selected release snapshot, state, retry count, last error and next attempt before contacting the PC. A preference change cannot redirect an existing request. |
| `family_watchlist`, `shared_preferences` | Local copies scoped to the household. Store watchlist membership per movie and a separate version per shared setting. Keep device-only settings in DataStore. |
| `outbox`, `sync_state` | Pending edits have unique operation IDs. Bind pending edits and the last applied revision to a stable household ID so a change of primary PC preserves them. Store an offline edit and its pending operation in one transaction. |

### Windows companion

| Tables | Keys and purpose |
| --- | --- |
| `paired_devices` | Device ID, public identity key, access scope, display name, last seen and revocation time. Reject revoked devices before reading or writing household data. |
| `family_watchlist` | Movie ID, display metadata, membership, revision and removal record. Keep enough metadata to show a saved title after Android cache expiry. |
| `preference_shares`, `preference_values` | Track participating devices, mode and acceptance. Copy once sends a snapshot. Continuous sync tracks each allowed field separately with edit time and a device ID for ties. |
| `applied_operations`, `changes` | Deduplicate incoming operation IDs. Assign increasing revisions to accepted changes. Return only changes the requesting device may see. |
| `request_receipts`, `family_transfers` | Each request ID has one receipt. Multiple receipts may refer to one family transfer identified by destination and torrent hash. Keep the original save path. Read progress and current ownership from qBittorrent. |

### Windows database backups

**Confirmed.** Each Windows companion automatically backs up its own database locally once a day. Retain the seven most recent successful backups. Users can select a dated backup and restore it manually in the companion. Backups exclude movie files and queues held on phones and TVs. Local copies cannot protect against loss of the drive holding them.

**Proposed safeguards.** If the PC misses a scheduled backup, run it when the companion next starts. Verify each new snapshot before pruning older copies. A failed backup leaves the last seven good copies intact. Show the last successful backup time and any error.

Before restoring, show the backup date and warn that newer changes may be lost. Verify the snapshot belongs to this PC and household. Preserve current revocations and primary PC status. If trust cannot be verified, require fresh pairing. Reconcile transfers against qBittorrent without resubmitting old requests. Refresh synced devices from the restored state while preserving pending local edits.

### Failure and recovery checks

- **PC offline.** Persist the selected version through an Android restart. Waiting for the PC consumes no retries. A queued request stays on the originating device until accepted.
- **Lost acknowledgement.** Reserve a receipt before submission. If a crash leaves the outcome uncertain, check qBittorrent by hash and family tag before resending. A personal match blocks submission. Direct mode has no companion receipts and must reconcile against qBittorrent itself.
- **Offline edits.** Apply incoming changes and advance the local revision together. Retain unacknowledged edits. A replayed save cannot undo a later removal. A deliberate new save after seeing the removal can restore the movie.
- **Cache expiry and upgrades.** Test that expiring results and upgrading either app preserve bookmarks, pending edits and queued releases. Keep credentials in platform-protected storage. Do not place credentials in sync records or logs.
- **Primary PC offline.** With PC A hosting family sync and PC B selected for downloads, verify a new download reaches B while A is offline. Keep family edits locally until A reconnects. Changing download destination must never move the family list or redirect pending edits.

**Proposed migration safeguards.** Copy the household ID, revision history, removal records and processed operation IDs with the shared data. Stage and verify the copy before switching. Keep only one PC able to accept writes. If interrupted, resume from the last confirmed step. Offline phones and TVs retain their edits and replay them once after authenticating with the new primary. Test interruptions before and after the switch and a TV reconnecting with an unsent edit.


**Proposed trust handoff.** Transfer authorized device public keys and revocation records over an authenticated channel. The old primary signs a handoff naming the household, new primary identity and next migration number. The new PC retains this proof for returning devices. Verify the handoff against the previously trusted identity before issuing fresh sessions. Keep private keys and PC-specific credentials on their original devices. Test an offline TV, a revoked phone and an unrelated PC advertising the same name.

## Proposed companion API

Use versioned JSON over HTTPS on the home network. Android calls the chosen download PC for transfers and the primary PC for family sync. These can be different computers. Direct qBittorrent mode uses its existing Web API and has no companion session.

### Pairing and access

Discovery advertises the PC name, service address and API version. Treat these as hints. During an active pairing window, use an established PIN-authenticated pairing protocol to verify the PC and device identities before trusting the connection. The exact library and handshake still need validation on Android and Windows. Limit attempts, expire the PIN after use and never log it.

After pairing, verify the saved PC identity even if the IP address changes. Issue short-lived sessions after proof of device identity. Check revocation and access scope on every request. A migrated family sync identity alone cannot manage downloads on the new PC. Keep qBittorrent and Jackett credentials on Windows in companion mode. Never expose a generic proxy, arbitrary file paths or remote shell commands.

### Proposed endpoints

All paths below start with `/v1`. Only the pairing exchange and device authentication can start without a session. All other calls require the appropriate paired device session.

| Method and path | Caller sends | Companion returns or does |
| --- | --- | --- |
| `POST /pairings`, `POST /sessions` | Pairing protocol messages or proof from a paired device | Continue the exchange or issue a device session with granted scopes and expiry |
| `GET /capabilities` | Session | PC ID, supported features, primary role, qBittorrent availability and free bytes on the destination drive when known |
| `POST /search` | Title query and optional page cursor | Normalized Jackett results and next cursor. Report source failures separately from empty results |
| `POST /downloads` | Request UUID, destination ID, movie identity, selected release and torrent hash | Reserve a receipt, check duplicates and storage, then submit once. Return the request state and transfer ID when known |
| `GET /requests/{id}` | Request UUID | Latest receipt so a client can recover after a timeout |
| `GET /downloads` | Optional page cursor | Family transfers with stable IDs, state, bytes, speed and estimated time when known |
| `POST /downloads/{id}/actions` | Operation UUID and pause, resume or cancel | Apply the action once. Cancel keeps files |
| `DELETE /downloads/{id}/files` | Operation UUID in a header and the expected transfer revision | After explicit user confirmation, recheck ownership and revision before deleting that transfer’s files. Never accept a path |
| `POST /sync` | Household ID, last revision and pending edits with unique IDs | Primary PC acknowledges accepted edits and returns authorized changes, next revision and whether more changes remain |

Keep device revocation and backup restore in the Windows interface. Handle migration through a separate authenticated exchange between both PCs. Details of that exchange remain open.

### Hybrid progress updates

**Confirmed.** Use an authenticated WebSocket while a phone or TV displays live progress from a companion. Close it when no progress view is visible. In the background, use periodic WorkManager refreshes while transfers remain active. Android may defer these checks, so completion notifications can arrive later.

**Proposed recovery.** Open `/v1/downloads/events` over WSS with the same family access checks as the REST API. Send a current snapshot on connection followed by ordered changes. On a gap, reconnect or TV wake, fetch a fresh snapshot. If the stream fails while HTTPS still works, poll `GET /v1/downloads` until the stream recovers. Stop on revocation. Manual connections poll the qBittorrent Web API directly.

**Failure notifications.** Keep failure alerts separate from family completion events. Match the failed transfer to the originating device’s request receipt. Other paired devices can see the failure in Downloads without receiving an alert. Waiting for an offline PC is not a failure.

**Family completion notifications.** Each companion records completion events for family transfers. Every paired phone and TV with access to that PC checks for missed events on reconnect and during periodic background refresh, even if it has no local requests. Exclude revoked devices and personal transfers. Respect local notification permissions.

Store the last observed completion per transfer on each device to prevent duplicate notifications after reconnecting. Check that a download completed while a TV slept appears on wake, a lost stream recovers without stale progress and repeated snapshots produce only one notification.

### Retry and error behavior

Return a stable error code, a user-facing reason and whether retry is safe. Keep secrets, raw magnet links and personal transfer details out of errors and logs.

- **Lost response.** If request A times out, read its receipt. A pending receipt returns 202. A completed submission returns its existing transfer ID. Replaying A with different input returns 409. If the result is uncertain, reconcile with qBittorrent before adding again.
- **Duplicate or low space.** Return 409 with a distinct reason. Include available and required bytes when known. A different version requires explicit confirmation. An exact family match opens its current status. Never expose or adopt a personal transfer.
- **Expired or revoked access.** On 401, renew the session once. On 403, stop and show the access problem. Never silently switch to direct credentials.
- **Unavailable PC or source.** Connection loss leaves the request waiting. Respect retry delays on 429 and temporary 503 responses. Keep the existing three-retry limit for recoverable download errors. Never replay file deletion automatically after a timeout.

**Acceptance checks.** Verify pairing expiry, revocation during a session, duplicate submissions from two devices, lost acknowledgements, cancellation without deletion, stale deletion requests, sync with the wrong PC and an unavailable Jackett service.

## Proposed project structure

Start with three Gradle modules in one repository. Both apps depend on `:shared`. Neither app depends on the other. The shared library has no UI or application entry point. This follows the [Android KMP library guidance](https://developer.android.com/kotlin/multiplatform/plugin).

| Module | Packages and responsibilities |
| --- | --- |
| `:shared` | `model` for movie, release and transfer types. `contract` for versioned API messages and errors. `qbittorrent` for the shared Web API client. `rules` for duplicate checks, family filtering, retry decisions and sync conflicts. |
| `:androidApp` | `ui.phone` and `ui.tv` for launchers and navigation. Feature packages for home, search, details, downloads, bookmarks, setup and settings. Android owns direct search, the companion client, local queue, cache, discovery, background work and notifications. |
| `:windowsApp` | `ui` for Compose Desktop setup and tray controls. `server` for Ktor routes and sessions. `integration` for local qBittorrent setup and Jackett. `household` for sync, migration and backups. `platform` for Windows startup, credentials and process control. |

### Application architecture

Use MVVM with one-way data flow and selective Clean Architecture boundaries. Follow [Android architecture recommendations](https://developer.android.com/topic/architecture/recommendations) for screen state and repositories.

- **UI.** Each Android screen has a ViewModel that exposes immutable state through `StateFlow` and accepts user actions. Phone and TV share that logic. Keep navigation, focus and touch behavior in the UI. Use the same state pattern for Windows screens. Background services run independently of windows.
- **Data.** Repositories own reads and writes. Room owns pending requests, qBittorrent owns live transfer status and the primary companion owns shared household data. Screens observe repository updates without calling databases or APIs directly.
- **Business rules.** Use dedicated use cases for complex or reused workflows such as submitting a download, reconciling a lost response and merging offline edits. Simple reads can go straight from a ViewModel to a repository. Put portable rules in KMP and platform-specific coordination in the relevant app.
- **Testing.** Inject dependencies through constructors. Test shared rules with fake repositories, screen state transitions with simulated responses and persistence with restart tests. Verify that tapping Download and a background retry use the same submission rules and create one transfer.

### Dependencies and conventions

- Keep portable code in `shared/src/commonMain` and its tests in `commonTest`. Use `androidMain` and `jvmMain` only for platform-specific implementations needed by shared code.
- Use Kotlin coroutines and Flow for asynchronous state, kotlinx.serialization for JSON and Ktor Client for shared HTTP calls. Keep Ktor Server in Windows. Each app owns its Room schema and migrations. Keep WorkManager, DataStore and Android UI libraries in Android.
- Share screen state and actions between phone and TV. Keep touch handling and remote focus in their respective interfaces. Keep feature packages together until a separate build or testing need justifies another module.
- Pin compatible dependency versions in `gradle/libs.versions.toml` and commit the Gradle wrapper. Keep signing material and local credentials outside source control. Use fictional data and authorized sample torrents in tests.

### Build and release checks

Run shared tests on both targets after shared changes. Build one Android APK and test both launchers. Build the [Windows installer](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html) on Windows and smoke-test tray startup and pairing. Version Android and Windows independently. Test each release against the previous counterpart, including a lost acknowledgement and an older client receiving an unknown optional field. Verify these jobs once the project exists.

## Engineering defaults

- Use constructor injection with a small dependency container per app. Keep interfaces at boundaries such as storage, network and clocks. Use Kotlin formatting conventions, ktlint and Android Lint. Record non-obvious tradeoffs in short decision notes.
- Use Kotlin Test, coroutine test dispatchers and Ktor MockEngine for deterministic tests. Exercise the companion with Ktor testApplication. Use Compose UI tests for touch and remote navigation. Check Room schema exports into version control and test upgrades with existing data.
- Run GitHub Actions on pull requests. Check formatting, unit tests, Android lint and builds, and Windows JVM tests. Run phone and TV emulator checks before release. Build and smoke-test the installer on Windows. Use read-only permissions for ordinary checks. Keep signing and publishing separate from pull requests.
- Maintain one OpenAPI contract for the companion and test compatibility with recorded synthetic examples. Add optional fields within v1. Introduce a new major API version for breaking changes.
- Limit companion access to the home network. Use authenticated HTTPS for paired connections. Prefer HTTPS for manual connections and never silently downgrade. Keep credentials, pairing codes, search terms and magnet links out of logs.
- Verify update signatures before installation. Publish only after approval, with separate Android and Windows release tags, checksums, release notes and a selected open-source license. Preserve offline installation.

## Implementation roadmap

1. **Check the risky integrations first.** Set up the three modules and basic checks. Test direct search on Android phone and TV with Windows off. Check a valid empty response, a source outage and a matching release. On Windows, test qBittorrent setup, optional Jackett, secure pairing and a packaged tray app. Record any unsupported behavior before relying on it.
2. **Prove one complete download.** Pair a phone, select an authorized sample, queue it with the PC offline, restart the app and reconnect. Simulate a lost response. Verify one family transfer, no changes to personal torrents and completion on Windows. Repeat by TV remote and test manual qBittorrent separately.
3. **Complete discovery and download management.** Add home, search, details, ranking, filters, cached fallback, device settings and grouped downloads. Test storage limits, duplicates, retries, revocation, completion alerts on paired devices, failure alerts on the requester and confirmed deletion of disposable files only.
4. **Complete family sync and recovery.** Add both watchlists, preference sharing, multi-PC selection, migration and backups. Test concurrent offline changes, a sleeping TV, an interrupted primary switch, seven-backup rotation and restore without restoring revoked access.
5. **Prepare release candidates.** Verify clean installs, upgrades, mixed app versions and user-approved updates. Produce a signed APK and Windows installer when signing credentials are available. Record device coverage, unresolved issues and release steps. Public posting is a separate action.

**V1 limits.** No playback, hosted queue or automatic switch to another download PC. A request stays on its originating device until accepted. Direct search and Jackett share an upstream dependency. If both fail and no matching cache exists, show a retry option. Changing the primary PC requires both PCs online. Local backups alone cannot recover a lost drive.
