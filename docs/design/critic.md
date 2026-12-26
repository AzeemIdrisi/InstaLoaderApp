# Critic findings to apply over the spec

## Must fix

- Define the target lookup. The graft list contradicts itself ('no resolve() call' versus 'best-effort resolve call'), yet the spec depends on a lookup for: 'Post by @natgeo' / 'Reel by @nasa' / 'Highlight by @nasa' headlines (a /p/, /reel/ or /stories/highlights/ link carries no username), avatar, post count, 'Private', 'No account named', 'doesn't follow it', and the 'Saves to .../natgeo' line. Decide who performs it (which engine or a Kotlin call), when (on paste, share or IME Go only, never per keystroke, because each lookup spends Instagram's request budget), and the fallback when it is skipped or fails: headline 'Post' / 'Reel' / 'Highlight', supporting text the short link, button stays enabled. History rows take the owner name from the engine's Started event.
- Add a 'resolving link' state. /share/... and instagr.am links do not reveal the target type until a redirect is followed. Target row: 'Instagram link' / 'Checking link…'; button 'Download' enabled (the type is resolved inside the job) or disabled until resolved. Pick one and write the offline variant.
- Reconcile engine update with the restart graft everywhere. The winner still says 'Used from the next download' in the version line, flow 6 step 5, the 'updating while a job runs is allowed' rule and the reset Snackbar. A Chaquopy interpreter cannot reload an imported package, so write one rule: after update or reset the row reads 'Installed. Restart app to use.' with 'Restart now'; the pending state persists across screens (Settings main row: 'Restart to finish update'); 'Reset to built-in versions' follows the same rule.
- Unify what 'open' means. After the graft, a row tap opens Download details, but the concept line ('each one tap from its folder'), the finish Snackbar action 'Open', the Complete notification tap ('opens the folder') and History 'Saved: Tap opens the folder' still open the folder. Make all four open Download details, with 'Open folder' as its first button, and rewrite the concept line. State whether Queue rows also open Details (the graft says 'every Downloads row' in one item and 'every History row' in another).
- Fix skip-memory versus deleted files. Skip-existing uses the Room saved_items table, not the disk. If the user deletes files in a file manager and taps 'Download again', they get 'Nothing new' and no files. Either check that the files still exist before skipping, or make 'Download again' ignore saved_items for that job. Also state whether 'Clear history' and 'Remove from history' clear saved_items; the dialog copy currently promises nothing either way.
- Drive 'Needs login' from EngineCapabilities, not from target type. The plan's own risk note says gallery-dl and yt-dlp generally need cookies for Instagram, and hashtags and tagged posts need login in Instaloader. As written, a logged-out user on gallery-dl sees 'Download', taps, and gets a failure every time. Add a Home message '{engine} needs a login for this.' with button 'Log in', and show 'Needs login' on the affected choices-sheet rows and target rows.
- Protect the single primary button from changing action under the thumb. The label changes after async lookups ('Download' becomes 'Log in' when a profile turns out private). Rule: async results may only disable the button or change it after the user's next interaction, or taps are ignored for 300 ms after an async label change. Remove liveRegion from the button itself (it would announce on every keystroke as text flips between recognised and not); keep the live region on the message block only.
- Fix the input field contract. (a) A field that 'grows to 3 lines' is multi-line, and most keyboards then show Enter instead of Go; use singleLine or intercept newline. (b) Bare usernames ('natgeo'), which the current app accepts, must still parse as a profile; the placeholder implies '@' is required. (c) KeyboardType.Uri hides '@' and '#' on the first layer of common keyboards; use Text with autocorrect off and no capitalisation. (d) With no floating label the field has no TalkBack name once filled; add a semantic label 'Instagram link, username or hashtag'. (e) State that the field is not auto-focused on open.
- Cap what stacks between the field and Recent. With the grafts, a profile can show target row + 'Saves to' line + 'Downloaded 12 Dec' line + choices row + message block: five items with no dominant one, pushing Recent off screen. Rule: target row (its supporting text carries 'Downloaded 12 Dec. Only new files will be saved.'), choices row, at most one message block. Move 'Saves to' into the Details screen and the choices sheet footer.
- Remove 'Everything' from the hashtag choices sheet (a hashtag has no end) and define the sheet's dismissal rule: changes apply live and 'Done' only closes, or swipe-down discards. Today 'Done' is disabled when nothing is ticked but the sheet can still be swiped away, leaving Home with an empty selection and an enabled 'Download'.
- Resolve double controls for the same value. Save location has radios 'One folder per account / Everything in one folder' while Advanced has a 'Folder name' template; the graft adds file-name preset radios beside a 'File name' template. State that the radios write the template, where the preset radios live (Save location, under 'Folders'), and what the radio group shows when the template was edited by hand ('Custom').
- Fix three token contradictions. (1) Unfocused field outline in outlineVariant fails the spec's own 3:1 control contrast rule; use `outline`. (2) Tokens say the destructive confirm button uses `error` as container, Components says `error` text; pick the text button. (3) Delete the fixed duration list (100/200/300/400 ms) and the easing list; the graft makes motionScheme the single source, and leaving both invites drift.
- Write the Android 9-and-below and Android 10 storage flows. On API 24 to 28 the default folder needs WRITE_EXTERNAL_STORAGE: specify when it is asked (after the first Download tap), the denied state (message block 'Storage access is needed to save files.' + button 'Allow access') and the permanently denied state ('Open settings'). On API 24 to 29 'All files access' does not exist, so the custom-folder dialog copy and flow 7 step 3 are wrong there.
- Fix background-execution rules that the copy promises but Android refuses. (1) After the 6-hour dataSync timeout, a notification 'Resume' action cannot start the service again until the user opens the app; the action must open Downloads > Queue and resume from there. (2) 'Waiting for connection' inside a foreground service burns the same 6-hour budget; stop the service and re-queue with a network-constrained job. (3) 'Interrupted (app closed ...)' must not include swiping the app from recents; say so.
- Choose between each pair of conflicting graft strings so the builder does not: engine note ('Choose an engine that works with your link, then go back.' vs 'Choose an engine that can download profiles.'), nothing-new status ('Nothing new to download' vs 'Nothing new. All {n} files were already saved.'), saving sub-state ('Saving files…' vs 'Moving files to your Downloads folder...'), 'Interrupted' vs 'Download paused', Details as pushed screen vs sheet with grid.

## Missing states

- Home: link type unknown until redirect resolved (share links, instagr.am).
- Home: owner unknown for post, reel and highlight links (no lookup, lookup failed, logged out).
- Home: the same target is already running or waiting. Show 'Already in the queue.' and make the button 'View queue' instead of adding a duplicate.
- Home: login expired while the target does not need login. State that the expired cookies are not sent and the job runs logged out; Settings row shows 'Login expired'.
- Home: login validity check before a login-only download. Put it inside the job's 'Starting…' state so the button never waits on the network.
- Home: per-download choice conflicts with Settings > Files to save (Reels ticked while Videos is off; everything ticked yields nothing). One line in the sheet: 'Videos are turned off in Settings, so reels will be skipped.'
- Home: remembered choices include a type the newly selected engine cannot do (after 'Change engine'). Untick silently and show the disabled row reason.
- Home: clipboard still holds the link that was just downloaded, so the button reads 'Paste copied link' forever. Remember the last pasted clip (ClipDescription timestamp, API 26+) and fall back to 'Paste link'.
- Home: share arrives while text is already typed, while a sheet or dialog is open, or while Login is pushed. Define replace-and-pop behaviour.
- Home: rate-limit message with an empty field. State that it shows only when a target is recognised.
- Home: foreground service start refused (battery restriction, background start). Row: 'Couldn't start. Open the app and tap Resume.'
- Queue: cancelling a waiting item (label 'Remove from queue', no History entry, Snackbar 'Removed' + 'Undo').
- Queue: discarding an interrupted job. The wireframe shows only 'Resume' and no way to remove it; the badge then never clears.
- Queue: the last job finishes while the user is on the Queue tab. The row disappears into History; show the empty state with a 'See history' button.
- Downloads: top-bar overflow menu when the list is empty (hide the menu, do not show a single disabled item).
- Downloads: History longer than a few hundred rows (paging) and date headers for previous years ('12 December 2025').
- Details screen: files moved or deleted outside the app (placeholder tile + 'Some files were moved or deleted.'), grid still loading, job with zero files, jobs with thousands of files (paged grid), video tiles (needs a video frame decoder, show a play glyph).
- Details screen: running job (grid fills as files land) versus failed-before-first-file (no grid, Problems list first).
- Errors missing from the closed set: Instagram checkpoint or challenge mid-download ('Instagram wants you to confirm this account.' + 'Open Instagram login'), LoginExpired as a distinct code, Python or engine failed to start ('The download engine didn't start.' + 'Retry', and 'Reset engines' when an overlay is installed), StorageFull, FolderUnavailable.
- Login web view: no WebView provider or WebView disabled on the device; Instagram refuses embedded browsers or shows 'open in app' (intent:// links must be swallowed); cookie-consent page; TLS error page; username lookup fails after the session cookie appears (Snackbar 'Logged in' without a name); 'Finishing login…' between cookie detected and Screen C; rotation and process death mid-login.
- Login Screen C, expired: state whether 'Switch account' stays. Only 'Check login' hidden and 'Log out' kept are specified.
- Login: upgrade from v2. The password-based session is gone; first open after upgrade must show the account as 'Not logged in' with no error, and migrated settings must be confirmed (custom folder, removed options).
- Engine update: update needs a newer Python or new dependencies than the app bundles ('This update needs a newer version of the app.', no button); PyPI unreachable while online (distinct from offline: 'Couldn't reach pypi.org. Try again.'); update cancelled mid-download; restart pending after leaving the page.
- Save location: SD card or non-primary volume picked (the audit says the picker silently does nothing today); picked folder not writable; all-files access granted but picker cancelled; folder changed while jobs wait ('Used for new downloads.').
- Notifications: 'Download results' channel switched off by the user while permission is granted (the Queue line must cover this, not only the permission).
- Wide screens: Home's 'Change engine' and 'Log in' pushes on an expanded window (single 600dp pane over both Home panes, or inside the left pane); Downloads detail pane when the selected row is removed.
- Offline at first run with nothing queued and the field empty: no message (state it, so nobody adds a banner).

## Confusing points

- Engine version line mixes two ideas: 'Built in' (where it came from) and 'Up to date' (freshness). Instaloader shows 'Up to date', yt-dlp 'Built in', gallery-dl neither. Use one pattern: 'Version {v}' always; add 'Update to {new}' button only when one exists; show 'Built in' only after a reset.
- 'Stop when caught up' sits next to 'Already saved files are always skipped'. A user cannot tell what the switch adds. Move it to Advanced and explain the trade: faster, but stops at the first post already saved.
- 'Files to save' contains a 'Repeat downloads' group, which is not about files.
- 'Interrupted' uses a pause icon while the spec lists user pause as 'considered and not added'. The icon promises a pause control that does not exist.
- 'Cancel' Snackbar offers 'Resume', then the History row says 'Cancelled' with no action. After the Snackbar goes, the only path is menu > 'Download again'. Add inline 'Resume' on cancelled rows that kept files, or drop 'Resume' from the Snackbar.
- Login Screen A: text says the risk row 'sits directly above the button', but the wireframe puts the privacy row there.
- Cookies import help sentence is unreadable ('TextButton below the import button on wide screens only is not used; instead...'). Rewrite as one rule: a bodyMedium line under the import button, always visible.
- Choices row has two click targets for one action (whole row clickable plus trailing TextButton 'Change'). TalkBack gets two stops. Make 'Change' plain label text inside the single clickable row.
- Now card is clickable to Downloads > Queue and contains '{n} more waiting' as a second clickable going to the same place.
- 'Newest 50 of each' implies the limit applies to stories and highlights, which have no meaningful count. Say the limit covers posts, reels and tagged posts.
- 'Posts' and 'Reels' overlap on Instagram (reels appear in the posts grid). State whether ticking both downloads reels twice, and how the total in '12 of 50' is computed.
- 'Retry' after 'Change engine' and 'Download again' do not say which engine runs. State: always the current default engine; Details shows the engine each attempt used.
- Type rule 'labelLarge: nav labels' and 'no other roles' conflicts with M3 components that use labelMedium (navigation bar), labelSmall (badge) and the date picker's own roles. Restate as: app-authored text uses the seven roles; M3 components keep their defaults.
- Home prompt is headlineSmall (24) while the other tabs' titles are titleLarge (22), 'baseline aligned'. The title visibly changes size between tabs. Use one role for all three.
- Home wireframes draw '@' as the field's leading icon; the spec says `link`.
- Settings main row says 'System theme'; the Appearance page says 'System default'.
- Thumbnail shape: tokens say 'medium 12: thumbnails', the graft adds circle and tonal circle by type. Three leading shapes in one list look uneven, and the headline already states the type ('@', 'Reel by', '#').
- About gets a 'Notifications' row that opens system settings. Users look for that in Settings, not About; make it a main Settings row with value 'On' / 'Off'.
- Medium width: content capped at 600 and start-aligned beside the rail leaves up to 160dp of dead space on one side only. Centre the column in the remaining width.
- Downloads opens on Queue or History depending on content, so the same tap lands in different places on different days. Acceptable, but then the nav badge is the only cue; say so, or always open History when nothing is running.

## Copy fixes

- Tip: in Instagram, tap Share, then InstaLoaderApp. -> Tip: you can also share a post from Instagram straight to this app. (Instagram's share labels vary; do not quote them.)
- Waiting · next -> Up next
- Download paused (notification title) -> Download interrupted (same word as the row)
- Wait a while before starting more downloads. -> Try again in a few minutes.
- Saved 1 file from reel by @nasa (Snackbar, flow 1) -> Saved reel by @nasa (same string as the notification)
- Cancelled. {n} files kept. (n = 0) -> Cancelled.
- Newest 50 of each · any date -> Newest 50 of each (omit the date part when no date is set)
- Only since / Any date -> Posted since / Any date
- Your download engine is {engine}. Pick another one in Settings. -> Choose a different engine to download this. (The button already says where.)
- The engine is the tool that fetches files from Instagram. One engine is used for every download. Not sure? Keep Instaloader. -> The engine is the tool that does the downloading. If you're not sure, keep Instaloader.
- Choose an engine that works with your link, then go back. -> Choose an engine that can download {type}. (One string; drop the other variant.)
- Version {new} · Installed. Used from the next download. -> Version {new} installed. Restart the app to use it.
- Engines reset (Snackbar) -> Engines reset. Restart the app to finish.
- Moving files to your Downloads folder... -> Saving files… (one string, real ellipsis character)
- Nothing new to download -> Nothing new. All {n} files were already saved. (Use the short form only when n is unknown.)
- Log in with Instagram -> Log in on instagram.com (it is a web page, not a sign-in service)
- Import a cookies file -> Use a cookies.txt file instead
- Logged in · checked just now -> Logged in (a relative time goes stale while the screen is open)
- Your login stays on this phone, stored encrypted. It is never sent to the developer. + You type your password on Instagram's own page. This app does not read or store it. -> You log in on Instagram's own page. The app never sees your password, and your login stays on this phone. (One row, not two.)
- Everything stays on this phone. The app talks only to Instagram and, for engine updates, to pypi.org. -> Everything stays on this phone. The app connects only to Instagram (and Facebook, if you log in that way) and to pypi.org for engine updates.
- Clear history? / This only clears the list. Your files are not deleted. -> Clear history? / Your files are not deleted. Files you already have will still be skipped next time.
- Allow access to all files? (shown on Android 10 and below) -> Allow storage access? / Android needs this to save to a folder you choose.
- Browser identity -> User agent (advanced users search for this word; keep the helper sentence)
- Stop when caught up / When you download a profile again, stop at the first post you already have. -> Stop at the first saved post / Faster for profiles you download often. Older posts you skipped before are not picked up.
- System theme (Settings row value) -> System default
- Go to Home (Queue empty state) -> See history
- Private account (logged in, not following; no action) -> Private. @{me} doesn't follow this account.
- Interrupted at {done} of {total} (total unknown) -> Interrupted after {done} files
- Cancel download (TalkBack label on a waiting row) -> Remove from queue
- Downloads (nav item, TalkBack) -> Downloads, {n} in progress

## Decoration to cut

- 'Saves to Downloads/InstaLoaderApp/natgeo' line on Home: restates a Settings value on every download. Show it in Download details and the choices sheet instead.
- Section header 'Now' above a single card: the card is self-evident. Keep 'Recent' only.
- '{n} more waiting' as a separate clickable inside the clickable Now card: make it plain text.
- Queue empty-state button 'Go to Home': duplicates the nav item one thumb-width away.
- 'Check login' row on Screen C: validity is already checked on open and before login-only downloads.
- Third notice row on Login (grafted): merge the two privacy rows into one; three notices plus title, body and helper line push the button down at large font.
- 'Free space' info row on Save location: show the low-storage warning only when under 500 MB; otherwise nothing.
- Lock icon beside the host in the web login bar: the app cannot vouch for the page. Show the host text alone.
- Type-encoded thumbnail shapes (circle / rounded square / tonal circle): keep circle for accounts and rounded square for everything else.
- 'Details' item in the History row menu once a row tap opens Details.
- Trailing 'Change' TextButton on the choices row (duplicate target); keep the word as text.
- Long-press to copy the version in About: hidden gesture. Make the row tap copy, with Snackbar 'Copied'.
- Engine page intro: four sentences above the radios. Two are enough (see copy fix).
- '· any date' suffix on the choices summary when no date is set.
- Tabular-figure font feature as a token: keep only if the device font supports it; do not add a custom font for it.

## Implementation risks

- Material 3 Expressive APIs. The repo is on Compose BOM 2024.12.01 (material3 1.3.x) with no motionScheme. MaterialExpressiveTheme and MaterialTheme.motionScheme were introduced under ExperimentalMaterial3ExpressiveApi; confirm their status in the BOM pinned in P1. Safer: expose motion through one `AppMotion` object in :core:designsystem that wraps motionScheme, so an API change touches one file.
- Navigation 3 has no built-in deep links or per-tab stacks. Notification taps (History row Details, Login, Settings > Engine) and 'return to the same row' need hand-built back stacks. Safer: one `navigateTo(destination)` function that builds the synthetic stack, unit-tested per notification action.
- ListDetailPaneScaffold with Navigation 3 needs the adaptive-navigation3 scene strategy; confirm it is stable in the pinned versions. Safer fallback: single-pane on all widths for 3.0, with a 600/840 max content width.
- NavigationSuiteScaffold has no snackbarHost slot and its default layout choice changes between material3 versions. Safer: pass layoutType explicitly from window size class, and nest a Scaffold inside whose bottomBar is the pinned primary button; the Snackbar then sits above the button and content padding is correct without the hand-written 'button height + 32'.
- Rail 'items centred vertically' is not configurable in older NavigationSuiteScaffold versions. Safer: accept the default top alignment.
- imePadding on the pinned button inside a scaffold that already handles the navigation bar double-counts insets. Safer: consumeWindowInsets on the content, and hide the navigation bar while the keyboard is open.
- ImeAction.Go is ignored by many keyboards on multi-line fields. Safer: singleLine = true (long links scroll), or maxLines = 3 with newline intercepted as the action.
- ClipDescription.getConfidenceScore throws IllegalStateException unless getClassificationStatus() is CLASSIFICATION_COMPLETE. Safer: check the status, else fall back to 'Paste link'. On API 24 to 30 there is no clipboard toast, so content can be read on window focus to give the same suggestion.
- ModalBottomSheet with a number field: keyboard handling inside the sheet is unreliable and the pinned 'Done' can be covered. Safer: replace the number field with choices '10 / 50 / 200 / Custom', where Custom opens the existing ValueDialog.
- DatePickerDialog with three buttons ('Any date', 'Cancel', 'OK') overflows at font scale 200%, and the calendar clips on short screens. Safer: put 'Any date' as a row in the sheet (clears the value) and keep two dialog buttons; switch to DisplayMode.Input when height is under 600dp.
- Two-line title (title + host) in a 64dp TopAppBar clips at large font. Safer: host text in its own row under the app bar, next to the progress bar.
- Reduced motion: Compose already applies the system animator scale to animations. With scale 0 an indeterminate indicator may freeze, which contradicts 'indeterminate progress stays'. Safer: when scale is 0, replace indeterminate bars with the status text alone ('Starting…').
- Opening a folder with ACTION_VIEW on a document URI works on stock DocumentsUI and fails on several OEM builds. Safer: Details file grid as the main path; 'Open folder' tries the document URI, then DownloadManager.ACTION_VIEW_DOWNLOADS, then the 'Copy path' state.
- Thumbnails of files the app saved: readable without permission on API 29+ only while the app owns the MediaStore rows; on API 24 to 28 read permission is needed. Video tiles need a frame decoder (Coil video). Safer: store a small JPEG thumbnail per job in app storage at save time and use that for rows; decode originals only in the Details grid.
- Instagram web login inside a WebView: Instagram and Facebook can refuse embedded browsers (the '; wv' user-agent marker), 'Log in with Facebook' is commonly blocked in WebViews, and login pages fire intent:// links to the Instagram app. Safer: strip the wv marker, cancel non-http(s) navigations, and if Facebook login is blocked show 'Facebook login doesn't work here. Use your Instagram password or a cookies file.'
- Host shown in the login bar must come from the committed URL (onPageCommitVisible / WebView.getUrl after commit), not the URL being loaded, or it can show instagram.com over another page.
- Foreground service limits: restarting a dataSync service after onTimeout throws ForegroundServiceStartNotAllowedException until the app is opened. Safer: on API 34+ run downloads as a user-initiated data transfer job (no 6-hour cap, built-in network constraint); keep the foreground service for API 24 to 33.
- 'Restart now' kills the process that hosts the foreground service and Python. Safer: enable it only when the queue is empty, persist a 'restart pending' flag, and relaunch the launcher activity before exiting.
- PyPI overlay may need a newer Python or new dependencies than the bundled runtime. Safer: read requires_python and requires_dist from the PyPI JSON before offering 'Update to {v}'.
- All-files access gives path access, but the system folder picker returns a tree URI; converting it to a path fails for SD cards and some providers. Safer: accept only primary-storage trees, reject others with '{folder} can't be used. Choose a folder on internal storage.'
- outlineVariant on the text field and tabular figures on non-Roboto system fonts (Samsung, Xiaomi) may not render as specified. Safer: `outline` for the field; treat tnum as best effort.
- System contrast (API 34+): dynamic schemes follow it automatically, the #1976D2 fallback does not. Safer: export standard, medium and high contrast schemes from Material Theme Builder and select with UiModeManager.getContrast().
- DownloadRow 'merged semantics plus custom actions plus visible buttons' yields duplicate TalkBack actions. Safer: clearAndSetSemantics on the row with a built content description (spell out units, no '·') and custom actions; hide the inner buttons from accessibility.
- Notification.ProgressStyle is API 36+ and promoted 'live update' treatment needs a separate permission. Safer: plain setProgress on all versions for 3.0.
