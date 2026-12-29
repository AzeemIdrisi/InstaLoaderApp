# Design spec (winner: task-first)

## Concept

The bottom button is always the next step. Home is one field and one full-width button pinned in the thumb zone; the button reads "Paste link", then "Download", or the one fix that is blocking ("Log in", "Change engine"). Everything else on Home is the result: the running job and the last three downloads, each one tap from its folder. Downloads holds the full list, Settings holds everything that is not needed per download, and anything a first-time user would not understand sits behind "Advanced".

## Tokens

All tokens live in `:core:designsystem` (`AppTheme`, `Spacing`, `AppShapes`, `AppTypography`). No raw dp, colour or text style in feature modules.

SPACING (4dp base, 7 steps)
- xxs 4: icon-to-text inside chips, progress bar to its caption
- xs 8: between related lines, between buttons in a row
- sm 12: list row vertical padding, gap between leading media and text
- md 16: screen horizontal margin (compact width), card padding, gap between blocks
- lg 24: screen horizontal margin (medium/expanded width), gap between sections
- xl 32: gap above a section header after a long list
- xxl 48: empty-state top offset
- Fixed sizes: touch target min 48x48; primary button height 56; list row min height 56 (one line), 72 (two lines), 88 (three lines); thumbnail 56; avatar 40; icon 24; top bar 64; content max width 600 on Home/Settings, 840 on Downloads.

SHAPE (M3 scale, used as is)
- extraSmall 4: text field in dialogs, progress track ends
- small 8: snackbar, menus
- medium 12: thumbnails
- large 16: Home input field, Now card, message block
- extraLarge 28: bottom sheets (top corners), dialogs
- full: buttons, chips, avatar, nav indicator
No other radii. No borders except `outlineVariant` 1dp on OutlinedTextField and HorizontalDivider.

TYPE (system Roboto, M3 default metrics; 7 roles only)
- headlineSmall 24/32 w400: Home prompt "Download from Instagram", empty-state titles
- titleLarge 22/28 w400: TopAppBar titles, sheet titles
- titleMedium 16/24 w500: row headline, card headline
- titleSmall 14/20 w500: section headers ("Now", "Recent", settings groups), colour `onSurfaceVariant`
- bodyLarge 16/24 w400: input text, dialog body
- bodyMedium 14/20 w400: supporting text, helper text, messages
- labelLarge 14/20 w500: buttons, tabs, nav labels
Counts and sizes use tabular figures (`fontFeatureSettings = "tnum"`). No bold overrides, no ALL CAPS, no letter-spacing changes. Text never truncates state: headline max 1 line with ellipsis, supporting text wraps to 2 lines (unlimited at font scale above 1.3).

COLOUR (semantic roles only; `Color.White`, `InstaPink`, `InstaPurple`, `InstaOrange` deleted)
- Dynamic colour on API 31+ (default on, switch in Appearance). Fallback: full light and dark schemes generated from seed #1976D2 with Material Theme Builder (tonal spot). Every role defined; dark `primary` is tone 80, not the seed.
- `surface`: every screen background
- `surfaceContainer`: navigation bar / rail
- `surfaceContainerHigh`: Now card, message block, bottom sheet
- `surfaceContainerHighest`: thumbnail placeholder, progress track
- `primary` / `onPrimary`: the one primary button per screen, progress indicator, selected radio/checkbox/switch
- `secondaryContainer` / `onSecondaryContainer`: nav indicator, tonal buttons
- `onSurface`: headlines, input text. `onSurfaceVariant`: supporting text, icons, section headers
- `error`: error icon and error supporting text. `errorContainer` / `onErrorContainer`: not used for whole cards; only the destructive confirm button uses `error` as container
- `outlineVariant`: dividers, text field outline (unfocused); `primary` when focused
- Status is never colour alone: every status has an icon and words.

ELEVATION
- Tonal only. Level 0 everywhere; no `ElevatedCard`, no shadows on content. Shadows appear only where M3 puts them by default: ModalBottomSheet, AlertDialog, Menu, Snackbar. TopAppBar switches to `surfaceContainer` when content scrolls under it (`TopAppBarDefaults.pinnedScrollBehavior`).

ICONS
- Material Symbols Rounded, 24dp, weight 400, fill 0; fill 1 only for the selected nav item. Imported as vector drawables in `:core:designsystem` (no `material-icons-extended`).
- Set: home, download, settings, content_paste, link, close, person, image, movie, auto_stories (story), star (highlight), tag, folder_open, more_vert, refresh, error, wifi_off, lock, check_circle, schedule (queued), pause_circle (interrupted), arrow_back, chevron_right, warning, shield (privacy), delete, content_copy, info.
- No emoji, no icon inside a coloured square.

MOTION
- Use `MaterialTheme.motionScheme` (Expressive): `fastSpatial` for button label/size changes and row insert/remove, `defaultSpatial` for sheets and screen transitions, `fastEffects` for colour and alpha.
- Fixed durations where a tween is needed: 100ms (fade of supporting text, icon swap), 200ms (button label crossfade, row insert/remove), 300ms (target row expand, card to row), 400ms (screen push/pop, max anywhere). Easing: enter EmphasizedDecelerate (0.05, 0.7, 0.1, 1), exit EmphasizedAccelerate (0.3, 0, 0.8, 0.15), on-screen change Emphasized (0.2, 0, 0, 1).
- Only four animations exist: (1) primary button label crossfade, (2) target row and choices row expand under the field, (3) list item placement in Now/Recent/Queue/History (`animateItem`), (4) determinate progress. Navigation uses Navigation 3 defaults with predictive back.
- Reduced motion (`Settings.Global.ANIMATOR_DURATION_SCALE == 0`): all of the above become instant; indeterminate progress stays (it carries state).

## Home

STRUCTURE (compact width, top to bottom)
1. Prompt: "Download from Instagram", headlineSmall, 16dp side margin, baseline aligned with other tabs' TopAppBar title (64dp block). No app bar, no actions, no logo.
2. Input: `OutlinedTextField`, shape large, min height 56, grows to 3 lines, `bodyLarge`. Leading icon `link`. Trailing `close` IconButton ("Clear") only when not empty. No floating label. Placeholder: "Link, @username or #hashtag". Keyboard: `KeyboardType.Uri`, `ImeAction.Go` (Go = primary button). Stays enabled while a download runs.
3. Target row (only when the text parses): two-line `ListItem`, 72dp. Leading: avatar 40 (profile) or type icon 24 in a 40 box. Headline: target name. Supporting: type and what is known.
4. Choices row (profile and hashtag only): two-line `ListItem`, whole row clickable, trailing `TextButton` "Change". Opens the choices sheet.
5. Message block (only when something blocks or warns): `surfaceContainerHigh`, shape large, 16 padding, icon 24 + title (titleMedium) + one sentence (bodyMedium). No button inside; the primary button carries the action.
6. "Now" section (only while a job is running or waiting): header titleSmall "Now", then one Now card.
7. "Recent" section: header "Recent" + trailing `TextButton` "See all" (goes to Downloads > History). Up to 3 `DownloadRow`s.
8. Primary button, pinned to the bottom of the content area above the nav bar: `Button` (filled), full width minus 16 margins, height 56, 16 above the nav bar, `imePadding` so it rides above the keyboard. Icon 20 + label.
Sections 3 to 7 scroll; 1, 2 and 8 do not.

WIREFRAME: empty field, with history
```
+--------------------------------------+
|                                      |
| Download from Instagram              |
|                                      |
| +----------------------------------+ |
| | @ Link, @username or #hashtag    | |
| +----------------------------------+ |
|                                      |
| Recent                      See all  |
| [img] @natgeo                        |
|       50 files · Today 10:32         |
| [img] Reel by @nasa                  |
|       1 file · Yesterday             |
| [ ! ] #sunset                        |
|       Connection lost         Retry  |
|                                      |
|                                      |
| +----------------------------------+ |
| |           Paste link             | |
| +----------------------------------+ |
+--------------------------------------+
|   Home      Downloads     Settings   |
+--------------------------------------+
```

WIREFRAME: profile recognised
```
| Download from Instagram              |
| +----------------------------------+ |
| | @ instagram.com/natgeo       (x) | |
| +----------------------------------+ |
| (av) @natgeo                         |
|      Profile · 1,204 posts           |
| Posts, Reels                 Change  |
| Newest 50 of each · any date         |
|                                      |
| Recent                      See all  |
| ...                                  |
| +----------------------------------+ |
| |            Download              | |
| +----------------------------------+ |
```

WIREFRAME: running
```
| +----------------------------------+ |
| | @ Link, @username or #hashtag    | |
| +----------------------------------+ |
| Now                                  |
| +----------------------------------+ |
| | [img] @natgeo               (x)  | |
| |       12 of 50 · 34 MB           | |
| | ==========--------------------   | |
| | 2 more waiting                   | |
| +----------------------------------+ |
| Recent                      See all  |
| [img] Reel by @nasa                  |
|       1 file · Yesterday             |
| +----------------------------------+ |
| |           Paste link             | |
| +----------------------------------+ |
```

PRIMARY BUTTON: one button, label follows state (200ms crossfade)
- Field empty: "Paste link" (icon content_paste). Reads the clipboard on tap only (no clipboard toast on open). Clipboard empty or not text: Snackbar "Nothing to paste. Copy a link in Instagram first."
- Target recognised, engine can handle it, nothing running: "Download" (icon download).
- Same, but a job is running or waiting: "Add to queue".
- Text not recognised: "Download", disabled.
- Target needs login and user is logged out: "Log in" (opens Login; returns to Home with the field intact).
- Login expired: "Log in again".
- Default engine cannot handle the target type: "Change engine" (opens Settings > Download engine; returns with the field intact).
After Download / Add to queue: field clears, keyboard hides, the job appears under "Now". No snackbar.

CLIPBOARD SUGGESTION
- API 31+: on resume, read only `ClipDescription` (no content read). If it classifies as a URL (`getConfidenceScore(TextClassifier.TYPE_URL) > 0.5`) and the field is empty, the button label is "Paste copied link". Below API 31 the label is always "Paste link". Content is read only on tap.

TARGET ROW COPY (parsing is local and instant; avatar and counts load after, the button does not wait)
- Profile: "@natgeo" / "Profile · 1,204 posts" (while loading: "Profile"; private: "Profile · Private")
- Post: "Post by @natgeo" / "Post" (after lookup: "Post · 4 photos")
- Reel: "Reel by @nasa" / "Reel"
- Story: "Story by @nasa" / "Story · Needs login"
- Highlight: "Highlight by @nasa" / "Highlight · Needs login"
- Hashtag: "#sunset" / "Hashtag"
- Loading details: supporting text shows a 96x12 placeholder bar (`surfaceContainerHighest`), no spinner. TalkBack: "Loading details".

CHOICES ROW COPY
- Profile: headline lists ticked items, e.g. "Posts, Reels"; supporting "Newest 50 of each · any date" or "Everything · since 1 Dec 2026".
- Hashtag: headline "Newest 50 posts"; no supporting line.
- Last-used choices are remembered and pre-applied.

CHOICES SHEET (`ModalBottomSheet`, title titleLarge "What to download")
```
+--------------------------------------+
|                 ----                 |
| What to download                     |
| [x] Posts                            |
| [x] Reels                            |
| [ ] Stories            Needs login   |
| [ ] Highlights         Needs login   |
| [ ] Tagged posts                     |
|                                      |
| How many                             |
| [ Newest ][ Everything ]             |
| +------------------+                 |
| | 50               |  of each        |
| +------------------+                 |
|                                      |
| Only since                Any date > |
|                                      |
| +----------------------------------+ |
| |               Done               | |
| +----------------------------------+ |
+--------------------------------------+
```
- Rows are 56dp whole-row checkboxes (`Modifier.toggleable`, role Checkbox). "Needs login" is trailing bodyMedium `onSurfaceVariant`, shown only when logged out.
- "How many": `SingleChoiceSegmentedButtonRow` "Newest" | "Everything". "Newest" shows a number field (numeric keyboard, 1 to 9999, default 50). Out of range: "Enter a number from 1 to 9999."
- "Only since": row opens `DatePickerDialog` (future dates disabled). Dialog buttons: "Any date" (clears), "Cancel", "OK".
- Nothing ticked: "Done" disabled, helper "Pick at least one."
- Hashtag variant shows only "How many" and "Only since".
- Types the default engine cannot do are disabled with trailing text "Not available with {engine}".

MESSAGE BLOCK COPY (title / sentence / primary button)
- Not recognised (shown as field supporting text in `error`, not a block): "Enter an Instagram link, @username or #hashtag."
- Other site: "This link isn't from Instagram."
- Unsupported by engine: "{engine} can't download {profiles|photo posts|stories|highlights|hashtags}." / "Your download engine is {engine}. Pick another one in Settings." / "Change engine"
- Needs login, logged out: "{Stories|Highlights} need a login." / "Instagram only shows these to logged-in accounts." / "Log in"
- Private profile, logged out: "This account is private." / "Log in with an account that follows it." / "Log in"
- Private profile, logged in, not following: "This account is private." / "@{me} doesn't follow it, so nothing can be downloaded." / button stays "Download", disabled
- Login expired: "Your Instagram login has expired." / "Log in again to continue." / "Log in again"
- Account not found: "No account named @{name}." / "Check the spelling." / "Download" disabled
- Offline (icon wifi_off): "You're offline." / "The download will start when you're back online." / "Add to queue"
- Rate limited recently (a job failed with RateLimited in the last 30 min): "Instagram is limiting requests." / "Wait a while before starting more downloads." / "Download" stays enabled
Only one block shows at a time, in the priority order above.

NOW CARD
- `surfaceContainerHigh`, shape large, 16 padding. Thumbnail 56 (first saved file, else type icon). Headline: target name. Supporting: "{done} of {total} · {size}" or, when the total is unknown, "{done} files · {size}". Trailing `IconButton` close, label "Cancel download". `LinearProgressIndicator` 4dp, determinate when the total is known, else indeterminate. Last line only if the queue is longer than one: "{n} more waiting" (clickable text, goes to Downloads > Queue).
- Sub-states (supporting text): "Starting…", "Waiting for connection" (icon wifi_off, indeterminate stops), "Saving files…" (publishing to Downloads), "Stopping…" (after cancel, close button disabled).
- Cancel: no dialog. Snackbar "Cancelled. {n} files kept." with action "Resume" (re-queues; already saved files are skipped).
- Tap card: opens Downloads > Queue.

RECENT ROWS: see DownloadRow in Downloads. Finishing a job moves it from Now to the top of Recent (placement animation) and shows Snackbar "Saved {n} files from {target}" with action "Open".

EMPTY STATE (no history, nothing running): the Recent section is replaced by two bodyMedium lines, `onSurfaceVariant`, 48dp below the field:
"Your downloads will show up here."
"Tip: in Instagram, tap Share, then InstaLoaderApp."
No illustration.

OTHER STATES
- Shared in from another app: field pre-filled, target row shown, button "Download" has focus. If the app was on another tab, it switches to Home.
- Process death / rotation: field text, choices and scroll are saved (`rememberSaveable`), the job state comes from Room.
- Notification permission (API 33+): requested once, right after the first "Download" tap. Denied: downloads still run; nothing is shown again.

## Downloads

STRUCTURE
- `TopAppBar` title "Downloads". Trailing `more_vert` menu: on Queue "Cancel all"; on History "Clear history".
- `PrimaryTabRow`: "Queue" | "History". Opens on Queue when it is not empty, otherwise History. Swipe between tabs.
- Each tab is a `LazyColumn` of `DownloadRow`, 840 max width, `animateItem` placement.
- Nav bar item "Downloads" shows a numeric `Badge` with the number of unfinished jobs; hidden at 0. This is the only badge in the app.
- Queue = not finished (running, waiting, waiting for connection, interrupted). History = finished (saved, partly saved, failed, cancelled).

WIREFRAME: Queue
```
+--------------------------------------+
| Downloads                        (:) |
|      Queue      |      History       |
|      =====                           |
+--------------------------------------+
| [img] @natgeo                   (x)  |
|       12 of 50 · 34 MB               |
|       ==========----------------     |
| [ # ] #sunset                   (x)  |
|       Waiting · next                 |
| [img] Reel by @nasa             (x)  |
|       Waiting · 2 ahead              |
| [ || ] @nasa                         |
|       Interrupted at 80 of 200       |
|                              Resume  |
+--------------------------------------+
|   Home      Downloads(3)  Settings   |
+--------------------------------------+
```

WIREFRAME: History
```
| Downloads                        (:) |
|      Queue      |      History       |
|                        =======       |
+--------------------------------------+
| Today                                |
| [img] @natgeo                    (:) |
|       50 files · 128 MB · 10:32      |
| [img] @bbcearth                  (:) |
|       46 of 50 saved · 4 failed      |
|                        Retry failed  |
| Yesterday                            |
| [ ! ] Story by @nasa             (:) |
|       Needs login                    |
|                              Log in  |
| [img] Reel by @nasa              (:) |
|       1 file · 12 MB · 18:04         |
| [ - ] #sunset                    (:) |
|       Cancelled · 12 files kept      |
```

ROW ANATOMY (`DownloadRow`, used on Home and here)
- Leading 56x56, shape medium: first saved file as thumbnail; otherwise the type icon on `surfaceContainerHighest`. Failed: `error` icon in `error`. Interrupted: `pause_circle`. Cancelled: `close` in `onSurfaceVariant`.
- Headline (titleMedium, 1 line): "@natgeo", "Post by @natgeo", "Reel by @nasa", "Story by @nasa", "Highlight by @nasa", "#sunset".
- Supporting line (bodyMedium, `onSurfaceVariant`; `error` colour only for failures): status text below.
- Progress (running only): `LinearProgressIndicator` under the supporting line.
- Inline action (only when there is a recovery step): `TextButton`, end-aligned on its own line below the text (keeps 48dp target and survives 200% font).
- Trailing: Queue `IconButton` close ("Cancel download"); History `IconButton` more_vert ("More options"). Home Recent rows have no trailing icon.
- Engine name is not on the row. It is in Details, and in the status text only when the engine is the cause.
- Date group headers in History: titleSmall "Today", "Yesterday", then "12 December".

STATUS TEXT AND ACTIONS
Queue
- Running: "{done} of {total} · {size}" / unknown total "{done} files · {size}". Action: none.
- Starting: "Starting…"
- Waiting: "Waiting · next" or "Waiting · {n} ahead"
- Waiting for connection: "Waiting for connection"
- Interrupted (app closed, phone restarted, Android's 6-hour limit): "Interrupted at {done} of {total}". Action "Resume".
- Stopping: "Stopping…"
History
- Saved: "{n} files · {size} · {time}". Tap opens the folder.
- Partly saved: "{saved} of {total} saved · {failed} failed". Action "Retry failed".
- Cancelled: "Cancelled · {n} files kept" (or "Cancelled").
- Failed, by cause (text / action):
  - LoginRequired: "Needs login" / "Log in"
  - Login expired: "Login expired" / "Log in again"
  - Private: "Private account" / "Log in" (logged out) or none (logged in, not following)
  - RateLimited: "Instagram is limiting requests. Try again later." / "Retry"
  - Network: "Connection lost" / "Retry"
  - NotFound: "Not found. It may have been removed." / none
  - Unsupported: "{engine} can't download this" / "Change engine"
  - Storage full: "Not enough storage space" / "Retry"
  - Folder access lost: "Can't save to {folder}" / "Allow access"
  - Unknown: "Something went wrong" / "Retry"
- "Log in" and "Change engine" return to the same row afterwards; the user then taps "Retry", which has replaced the action once the cause is fixed.

ROW TAP
- History, has files: open the folder (`ACTION_VIEW` on the folder document URI; one file: open that file; if no app handles it, open the system Downloads view). TalkBack click label "Open folder".
- History, no files / Queue: open the Details sheet.

HISTORY MENU (`DropdownMenu`): "Open folder", "Download again", "Copy link", "Details", "Remove from history".
- "Remove from history": Snackbar "Removed. Files were not deleted." action "Undo".
- "Download again": queues with the same choices; saved files are skipped.

DETAILS SHEET (`ModalBottomSheet`, title = row headline): label/value rows (bodyMedium label `onSurfaceVariant`, bodyLarge value): "Link", "Type", "Chosen" (e.g. "Posts, Reels · newest 50 of each"), "Engine" ("Instaloader 4.14.2"), "Started", "Finished", "Saved to", "Files" ("46 saved, 4 failed"). If failed items exist: list "Failed items" with one reason each. Buttons: `FilledTonalButton` "Open folder"; `TextButton` "Copy error details" (only when something failed; copies link, engine, version, error code, raw message; Snackbar "Copied").

TOP BAR MENUS
- "Cancel all": dialog "Cancel all downloads?" / "Files already saved are kept." / "Keep downloading" · "Cancel all".
- "Clear history": dialog "Clear history?" / "This only clears the list. Your files are not deleted." / "Cancel" · "Clear".

EMPTY / LOADING
- Queue empty: icon `download` 48 `onSurfaceVariant`, headlineSmall "Nothing downloading", bodyMedium "Start a download from Home.", `FilledTonalButton` "Go to Home".
- History empty: icon `folder_open`, "No downloads yet", "Finished downloads are listed here."
- Loading from Room (under 300ms normally): show nothing for 300ms, then 3 placeholder rows; never a full-screen spinner.
- Offline with queue: one line pinned under the tabs, bodyMedium with `wifi_off` icon: "You're offline. Downloads continue when you're back online."

## Settings

MAIN PAGE (`TopAppBar` "Settings"; `LazyColumn` of two-line `ListItem`s, leading icon, supporting line = current value, no chevrons, no cards)
```
+--------------------------------------+
| Settings                             |
+--------------------------------------+
| (dl) Download engine                 |
|      Instaloader                     |
| (pe) Instagram account               |
|      Not logged in                   |
| (fo) Save location                   |
|      Downloads/InstaLoaderApp        |
| (im) Files to save                   |
|      Photos, videos                  |
| (pa) Appearance                      |
|      System theme                    |
| ------------------------------------ |
| (tu) Advanced                        |
|      File names, network             |
| (in) About                           |
|      Version 3.0.0                   |
+--------------------------------------+
```
Row states: account "Not logged in" / "@name" / "Login expired" (`error` colour); engine row adds " · update available"; save location shows "Access needed" in `error` when All-files access was revoked.
Every sub-page: `TopAppBar` with back arrow and the page title; content max width 600.
Text and number values open an `AlertDialog` with one field, live validation, "Cancel" / "Save". Nothing is written per keystroke.

1. DOWNLOAD ENGINE
```
+--------------------------------------+
| <-  Download engine                  |
+--------------------------------------+
| The engine is the tool that fetches  |
| files from Instagram. One engine is  |
| used for every download. Not sure?   |
| Keep Instaloader.                    |
|                                      |
| (o) Instaloader                      |
|     Profiles, posts, reels, stories, |
|     highlights, hashtags             |
|     Version 4.14.2 · Up to date      |
|                                      |
| ( ) gallery-dl                       |
|     Profiles, posts, reels, stories, |
|     highlights, hashtags             |
|     Version 1.30.2                   |
|     [ Update to 1.31.0 ]             |
|                                      |
| ( ) yt-dlp                           |
|     Reels and video posts only.      |
|     Needs login for most links.      |
|     Version 2026.11.04 · Built in    |
| ------------------------------------ |
| Instaloader options                  |
| Check for updates                    |
|   Last checked today, 10:30          |
| Reset to built-in versions           |
+--------------------------------------+
```
(Version numbers are examples.)
- Each engine is one whole-row radio item (`Modifier.selectable`, role RadioButton, min 72dp). Line 2 is generated from `EngineCapabilities`, not hard-coded. Line 3 is version + state. The update button is a `FilledTonalButton` inside the row with its own 48dp target and TalkBack label "Update {engine} to {version}".
- Changing engine applies to the next download. If jobs are waiting: Snackbar "Used for new downloads. Waiting downloads keep {old engine}."
- Version line states: "Version {v} · Built in" / "Version {v} · Up to date" / "Version {v}" + button "Update to {new}" / "Downloading {new}… {pct}%" (LinearProgressIndicator in row, button becomes "Cancel") / "Checking the download…" / "Version {new} · Installed. Used from the next download." / error line in `error` + button "Try again".
- Update errors: offline "You're offline. Connect to check for updates." · failed check "The download didn't pass the safety check, so it wasn't installed." · broken after install "Version {new} didn't work, so the built-in version was restored." · no space "Not enough storage space to update."
- "Instaloader options" (label follows the selected engine; row hidden when that engine has no options).
- "Check for updates": while running, supporting text "Checking…" with a 24dp `CircularProgressIndicator` trailing; result "Everything is up to date" or "{n} update(s) available".
- "Reset to built-in versions": dialog "Reset engines?" / "Downloaded updates are removed and the versions that came with the app are used." / "Cancel" · "Reset". Disabled with supporting text "Nothing to reset" when no updates are installed.
- Updating or resetting while a job runs is allowed; the new version is used from the next download.

2. INSTAGRAM ACCOUNT: opens the Login screen (see Login).

3. SAVE LOCATION
- Radio "Downloads/InstaLoaderApp" / helper "Default. No permission needed."
- Radio "Another folder" / helper = chosen path, or "Needs access to all files." Selecting it starts the custom-folder flow (see Flows). Trailing `TextButton` "Change" when a folder is set.
- Group "Folders": radio "One folder per account" (default; helper "Downloads/InstaLoaderApp/natgeo") · radio "Everything in one folder".
- Info row "Free space" / "{n} GB".
- `FilledTonalButton` "Open download folder".
- States: access revoked: message block "Access to {folder} was turned off." / "Downloads to this folder will fail until access is allowed." + buttons "Allow access" · "Use default folder". Folder missing (SD card removed): "{folder} isn't available." + "Choose folder" · "Use default folder".
- Removed: preset chips (Pictures, Documents, Movies).

4. FILES TO SAVE
Group "Media"
- Switch "Photos" (default on)
- Switch "Videos" (default on). If both are off: inline error "Turn on photos or videos." and the last switch turned off flips back.
Group "Extras"
- Switch "Captions" / "Save each caption as a text file." (off)
- Switch "Comments" / "Needs login. Makes downloads slower." (off)
- Switch "Location info" / "Save the place a post was tagged with." (off)
- Switch "Post details" / "Save a data file (JSON) next to each post." (off)
Group "Repeat downloads"
- Switch "Stop when caught up" / "When you download a profile again, stop at the first post you already have." (off)
(Already saved files are always skipped; no setting.)
- Options the default engine ignores are disabled with helper "Not available with {engine}".

5. APPEARANCE
- Radio group "Theme": "System default" · "Light" · "Dark"
- Switch "Use wallpaper colors" / "Match the colors of your wallpaper." (Android 12+ only; row absent below; default on)

6. ADVANCED (one page, three groups; intro line bodyMedium: "You don't need to change these.")
Group "File names"
- Value row "Folder name" / current template → dialog, field + helper "Use {profile} for the account name." + live "Example: natgeo"
- Value row "File name" / current template → dialog + live "Example: 2026-12-27_10-32-05.jpg". Invalid template: "This name has a part that isn't recognised: {token}."
- Value row "Caption file" / current template
Group "Network"
- Value row "Retries" / "3" → dialog, numeric, 1 to 10. Helper "How many times to retry a failed request."
- Value row "Timeout" / "300 seconds" → dialog, numeric, 10 to 600
- Value row "Browser identity" / "Default" → dialog, helper "The user agent sent to Instagram. Leave empty for the default."
Group "{Engine} options" (same page as Engine > "{Engine} options"; only for the selected engine)
- Instaloader: Value row "Post filter" / "None" → dialog, helper "Example: not is_video or likes > 100", validated on Save ("This filter isn't valid: {reason}") · Value row "Story filter" / "None" · Switch "Higher-quality photos" / "Asks for the versions the iPhone app gets. Needs login." · Switch "Video cover images" / "Also save the preview image of each video." · Switch "Compress post details" / "Save the data file as .json.xz."
- gallery-dl, yt-dlp: no options in 3.0 (row hidden).
Bottom: `TextButton` "Reset all settings" → dialog "Reset all settings?" / "Your login, downloads and history are kept." / "Cancel" · "Reset".

7. ABOUT
- "Version" / "3.0.0 (build)" (long-press copies)
- "Source code" / "github.com/AzeemIdrisi/InstaLoaderApp" (opens browser)
- "Report a problem" (opens the GitHub issues page)
- "Open-source licenses"
- "Privacy" / "Everything stays on this phone. The app talks only to Instagram and, for engine updates, to pypi.org."
- Footer bodyMedium `onSurfaceVariant`: "Made by Azeem Idrisi". Developer credit appears only here.

HIDDEN OR GONE FROM SETTINGS
- Moved to Home's choices sheet: Posts, Reels, Stories, Highlights, Tagged, Max count.
- Under Advanced: file name templates, retries, timeout, user agent, post/story filters, iPhone support, video thumbnails, JSON compression.
- Deleted: Quiet mode, Slide range, Title pattern, Story metadata pattern, Sanitize paths (always on), Resume downloads (always on), Resume prefix, Check resume expiry, IGTV, Profile picture toggle (saved with Posts), location presets.

DEVIATION FROM PLAN TO CONFIRM: the plan lists Naming and Network as top-level sub-pages and says fields save on blur. This spec folds both into Advanced and uses Save dialogs. Same data, fewer top-level rows.

## Login

ENTRY POINTS: Settings > Instagram account; Home primary button "Log in" / "Log in again"; row action "Log in" in Downloads; notification action "Log in". Always a pushed screen; back returns to where the user came from with state intact.

SCREEN A: account, logged out
```
+--------------------------------------+
| <-  Instagram account                |
+--------------------------------------+
|                                      |
| Log in to Instagram                  |
| Optional. Needed for stories,        |
| highlights and private accounts      |
| you follow.                          |
|                                      |
| (!) Instagram can restrict or ban    |
|     accounts used for downloading.   |
|     Use a spare account.             |
|                                      |
| (s) Your login stays on this phone,  |
|     stored encrypted. It is never    |
|     sent to the developer.           |
|                                      |
|                                      |
| +----------------------------------+ |
| |      Log in with Instagram       | |
| +----------------------------------+ |
|        Import a cookies file         |
+--------------------------------------+
```
- Title headlineSmall; body bodyLarge `onSurfaceVariant`.
- Risk notice treatment: two plain rows, icon 24 + bodyMedium text, 16 apart. No card, no fill, no "Important, read before logging in" heading. Icon `warning` uses `error` colour; icon `shield` uses `onSurfaceVariant`. Text is `onSurface`. The risk row comes first and sits directly above the button, so it is read before acting. No acknowledgement checkbox or dialog.
- Buttons pinned to the bottom: `Button` "Log in with Instagram" (56dp), `TextButton` "Import a cookies file".

SCREEN B: web login (full-screen, no bottom bar)
```
+--------------------------------------+
| (x)  Log in                          |
|      (lock) instagram.com            |
| ==========---------------------      |
+--------------------------------------+
|                                      |
|        [ Instagram web page ]        |
|                                      |
+--------------------------------------+
```
- `TopAppBar`: close icon ("Cancel login"), title "Log in", second line bodyMedium with `lock` icon and the current host, so the user can see the page is Instagram's. `LinearProgressIndicator` under the bar while a page loads.
- Navigation is limited to instagram.com and its login-related hosts (facebook.com for "Log in with Facebook"); any other link opens in the browser.
- Two-factor codes, "Save login info" and checkpoint pages are handled by Instagram's own page.
- Success (session cookie present): screen closes on its own, Screen C shows, Snackbar "Logged in as @{name}".
- Page fails to load: full-area state, icon `wifi_off`, "Can't reach Instagram", "Check your connection.", `FilledTonalButton` "Try again".
- System back goes back inside the web page first, then closes.
- Close with nothing entered: closes. Nothing is saved.

SCREEN C: account, logged in
```
+--------------------------------------+
| <-  Instagram account                |
+--------------------------------------+
| (av)  @myspare                       |
|       Logged in · checked just now   |
|                                      |
| Check login                          |
| Switch account                       |
| Log out                              |
|                                      |
| (!) Instagram can restrict or ban    |
|     accounts used for downloading.   |
+--------------------------------------+
```
- Avatar 56, name titleLarge, status bodyMedium.
- Rows are 56dp `ListItem`s. "Log out" text in `error`.
- "Check login": status becomes "Checking…" with a 24dp `CircularProgressIndicator`; then "Logged in · checked just now", or the expired state.
- "Switch account": opens Screen B; the old login is replaced only after the new one succeeds.
- "Log out": dialog "Log out?" / "Your saved login is deleted from this phone. Downloaded files are kept." / "Cancel" · "Log out". Then Screen A, Snackbar "Logged out".

STATES
- Checking on open: status "Checking login…"; rows enabled.
- Expired: status in `error`: "Login expired". Primary `Button` "Log in again" pinned at the bottom; rows "Check login" hidden, "Log out" kept.
- Offline: status "Can't check right now. You're offline." Saved login untouched.
- Logged in from a cookies file: status "Logged in from a cookies file".
- Jobs running during log out: allowed; the dialog body adds "Downloads that need login will stop."

COOKIES FILE IMPORT
- Opens the system file picker (`OpenDocument`, text/plain and */*).
- While reading and verifying: Screen A buttons disabled, text under the buttons "Checking the file…".
- Success: Screen C, Snackbar "Logged in as @{name}".
- No Instagram login in the file: dialog "This file can't be used" / "It has no Instagram login in it. Export cookies for instagram.com while logged in, then try again." / "OK".
- Login in the file is expired: dialog "This login has expired" / "Log in to Instagram in your browser, export the file again, then import it." / "OK".
- Unreadable file: dialog "Can't read this file" / "Choose a cookies.txt file." / "OK".
- Help: `TextButton` below the import button on wide screens only is not used; instead the picker button's long description (TalkBack hint and a bodyMedium line under it): "For people who export cookies from a desktop browser."

## Notifications

CHANNELS
- "Download progress": importance LOW (silent, no peek). Foreground service notification.
- "Download results": importance DEFAULT.
Channel names appear in system settings exactly as written. Small icon: monochrome `download` glyph. Accent colour: `primary`.
Permission (API 33+): asked once after the first "Download" tap. If denied, the app works and the foreground notification stays hidden by the system; results are still shown in-app.

PROGRESS (ongoing, one notification for the whole queue)
- Title: "Downloading {target}" e.g. "Downloading @natgeo"
- Text: "{done} of {total}" (unknown total: "{done} files")
- Sub text (when more are waiting): "{n} more waiting"
- Progress bar: determinate when the total is known, else indeterminate. API 36+: `Notification.ProgressStyle`.
- Action: "Cancel" (cancels the running job only).
- Tap: opens Downloads > Queue.
- Variants: "Waiting for connection" / text "{target} will continue when you're back online." (indeterminate off) · "Saving files…" while publishing to the folder.
- Updates are throttled to at most one per second; `setOnlyAlertOnce(true)`.

COMPLETE (one per job; grouped under a summary "{n} downloads finished" when more than 3)
- Title: "Saved {n} files from {target}" (one file: "Saved {target}", e.g. "Saved reel by @nasa")
- Text: folder shown as "Downloads/InstaLoaderApp/natgeo"
- Large icon: thumbnail of the first file.
- Tap: opens the folder. No action buttons. Auto-cancel.

PARTLY SAVED
- Title: "Saved {saved} of {total} from {target}"
- Text: "{failed} couldn't be downloaded."
- Actions: "Retry failed", "Open folder". Tap: Downloads > History, that row's Details.

FAILED
- Title: "Couldn't download {target}"
- Text and single action by cause:
  - Needs login: "Log in to download this." / "Log in"
  - Login expired: "Your Instagram login has expired." / "Log in again"
  - Private: "This account is private." / "Log in" (logged out only)
  - Rate limited: "Instagram is limiting requests. Try again later." / "Retry"
  - Connection: "The connection was lost." / "Retry"
  - Not found: "It may have been removed." / no action
  - Unsupported: "{engine} can't download this." / "Change engine"
  - Storage full: "Not enough storage space." / "Retry"
  - Folder access: "Can't save to {folder}." / "Allow access"
  - Unknown: "Something went wrong." / "Retry"
- Tap: Downloads > History.

INTERRUPTED (Android's time limit, `onTimeout`, or process killed and restored)
- Title: "Download paused"
- Text: "{target} stopped at {done} of {total}."
- Action: "Resume". Tap: Downloads > Queue.

CANCELLED: no notification (the user did it).

ENGINE UPDATE: no notification. Updates only run with the Engine page open.

## Flows

1. FIRST RUN
1. App opens on Home. No onboarding, no permission prompt, no login prompt.
2. Field is empty; button reads "Paste link". Under the field: "Your downloads will show up here." and "Tip: in Instagram, tap Share, then InstaLoaderApp."
3. User copies a link in Instagram, returns, taps "Paste link" (on Android 12+ the label already reads "Paste copied link").
4. Target row appears; button reads "Download". Tap.
5. Android 13+: notification permission dialog (system). Either answer continues.
6. Field clears; "Now" card shows progress. Files land in Downloads/InstaLoaderApp with no storage permission.
7. On finish: Snackbar "Saved 1 file from reel by @nasa" with "Open"; the row is first under "Recent".
Taps from copied link to saved file: 2.

2. SHARE FROM INSTAGRAM
1. In Instagram: Share > InstaLoaderApp (`ACTION_SEND text/plain`).
2. App opens (or comes forward) on Home, field filled with the link, target row shown, button "Download".
3. One tap. From here identical to flow 1 step 6.
- App already downloading: button reads "Add to queue".
- Shared text has no Instagram link: field filled with the text, field error "This link isn't from Instagram."
- Shared text has several links: the first Instagram link is used.
- Download does not start automatically: the user always sees what will be downloaded first, and profiles need choices.

3. PROFILE DOWNLOAD WITH CHOICES
1. Type "@natgeo" or paste a profile link.
2. Target row: "@natgeo" / "Profile" then "Profile · 1,204 posts" when loaded. Choices row shows the last-used choices, e.g. "Posts, Reels" / "Newest 50 of each · any date".
3. Happy with the defaults: tap "Download". Done.
4. Otherwise tap the choices row. Sheet "What to download": tick types, pick "Newest" + number or "Everything", optionally "Only since" a date. "Done".
5. Choices row updates. Tap "Download".
6. If "Stories" or "Highlights" is ticked while logged out: message "Stories need a login." and the button reads "Log in". After login the user returns to Home with field and choices intact; the button reads "Download". Alternative: untick them in the sheet.
7. Progress in "Now": "12 of 50 · 34 MB". The total counts all chosen types.
8. Partly failed: row "46 of 50 saved · 4 failed" with "Retry failed".

4. UNSUPPORTED ENGINE
1. Default engine is yt-dlp. User pastes a profile link.
2. Target row shows the profile. Message block: "yt-dlp can't download profiles." / "Your download engine is yt-dlp. Pick another one in Settings." Button reads "Change engine". Nothing starts; no other engine is tried.
3. Tap: Settings > Download engine is pushed on top of Home (Home tab stays selected). User picks "Instaloader".
4. Back: Home still has the link; message gone; button reads "Download".
- Detected only while running (yt-dlp on a photo-only post): the job fails with "yt-dlp can't download this" and action "Change engine"; after changing, the row's action is "Retry".

5. LOGIN-REQUIRED RECOVERY
A. Before starting (stories, highlights, known-private profile): Home message + "Log in" as in flow 3 step 6.
B. During a download (Instagram demands login mid-run, or the login expired):
1. The job stops at once (it does not grind through the remaining posts). Saved files are kept.
2. Notification "Couldn't download @natgeo" / "Log in to download this." with action "Log in". In-app: row "Needs login" (or "Login expired") with action "Log in" ("Log in again").
3. Tap: Login screen. User logs in on the Instagram web page; screen closes.
4. Back on the row, the action is now "Retry". Tap: the job is queued again and skips files already saved.
C. Rate limited: row "Instagram is limiting requests. Try again later." with "Retry". Home shows the rate-limit message for 30 minutes; downloads are not blocked.

6. ENGINE UPDATE
1. Settings > Download engine. On open, versions are checked if the last check is older than 24 hours ("Checking…").
2. An engine with an update shows the button "Update to {version}".
3. Tap: "Downloading {version}… 40%" with a progress bar; button "Cancel".
4. "Checking the download…" (SHA-256 against the index).
5. "Version {version} · Installed. Used from the next download."
6. Failure cases, each with "Try again": offline, safety check failed, not enough space.
7. If the new version fails to load on the next download: that download runs on the built-in version, and the engine row shows "Version {new} didn't work, so the built-in version was restored."
8. "Reset to built-in versions" > confirm > all rows read "Built in". Snackbar "Engines reset".

7. CUSTOM FOLDER (supporting flow)
1. Settings > Save location > "Another folder".
2. Dialog "Allow access to all files?" / "Android requires this to save to a folder you choose. The app only writes to that folder." / "Not now" · "Continue".
3. System "All files access" screen. On return with access granted, the folder picker opens.
4. Folder picked: the radio shows the path. Snackbar "Saving to {folder}".
5. Access not granted or picker cancelled: selection returns to the default; Snackbar "Still saving to Downloads/InstaLoaderApp".

## Components

All in `:core:designsystem`, stateless, with `@Preview` for light, dark, font scale 2.0 and 320dp width.

- `AppScaffold(selectedTab, queueCount, content)`: wraps `NavigationSuiteScaffold`; bar on compact, rail on medium and expanded. Three items with labels always visible. Variants: bar, rail.
- `PrimaryActionButton(label, icon, enabled, onClick)`: filled `Button`, 56dp, full width, label crossfade on change. Variants: pinned (Home, Login) and inline (landscape, panes). One per screen.
- `LinkField(value, onValueChange, onClear, error)`: the Home input. `OutlinedTextField`, shape large, leading link icon, clear button, error supporting text.
- `TargetRow(target, details)`: avatar or type icon, name, supporting text. Variants: loading details (placeholder bar), loaded, private.
- `ChoiceSummaryRow(headline, supporting, onClick)`: two-line clickable row with trailing "Change".
- `ChoicesSheet(state, capabilities, loggedIn, onChange, onDone)`: checkbox rows, segmented "Newest | Everything", number field, date row. Variants: profile, hashtag.
- `MessageBlock(icon, title, body, tone)`: `surfaceContainerHigh`, shape large, no button. Tones: info (icon `onSurfaceVariant`), problem (icon `error`). Text colour is the same in both.
- `NowCard(job, queueCount, onCancel, onClick)`: running-job card. Variants: determinate, indeterminate, waiting for connection, saving, stopping.
- `DownloadRow(item, action, trailing, onClick)`: thumbnail, headline, status line, optional progress, optional inline `TextButton`. Variants by status: running, waiting, interrupted, saved, partly saved, failed, cancelled. Trailing: none (Home), cancel (Queue), menu (History).
- `Thumbnail(model, fallbackIcon, size)`: 56 or 40, shape medium, placeholder on `surfaceContainerHighest`. Circular variant for avatars.
- `SectionHeader(title, action?)`: titleSmall with optional trailing `TextButton`; 16 top, 8 bottom.
- `EmptyState(icon, title, body, action?)`: icon 48, headlineSmall, bodyMedium, optional `FilledTonalButton`. Start-aligned on compact, centred in panes.
- `SettingsNavRow(icon, title, value, valueIsError)`: two-line `ListItem`, whole row clickable.
- `SettingsSwitchRow(title, helper, checked, enabled, disabledReason)`: whole-row `toggleable`, role Switch, merged semantics.
- `SettingsRadioRow(title, helper, selected, trailing?)`: whole-row `selectable`, role RadioButton; optional trailing slot (engine update button, "Change").
- `SettingsValueRow(title, value, onClick)`: opens `ValueDialog`.
- `ValueDialog(title, value, helper, example, keyboard, validate, onSave)`: one field, live validation, "Cancel" / "Save" (disabled while invalid).
- `ConfirmDialog(title, body, confirmLabel, destructive)`: `AlertDialog`; destructive confirm uses `error` text.
- `EngineRow(engine, selected, capabilitiesText, versionState, onSelect, onUpdate)`: radio row + version line + update button/progress. Variants: built in, up to date, update available, downloading, checking, installed, failed.
- `NoticeRow(icon, text, iconTone)`: icon 24 + bodyMedium, for the two login notices.
- `DetailsSheet(item)`: label/value list + actions.
- `StatusLine(icon, text)`: one-line inline status (offline strip under the Downloads tabs).
- `AppSnackbarHost`: single host in `AppScaffold`; messages carry an optional action; shown above the pinned button.
- `ErrorText.forError(EngineError, context)`: not a composable; the single mapping from error code to title, sentence and action, used by Home, rows and notifications so copy never drifts.

Strings: every label above is a string resource; plurals for file counts ("1 file" / "{n} files", "1 more waiting" / "{n} more waiting").

## Removed

From Home
- Blue hero header with rounded bottom (`HomeHeroHeader`), app logo in a translucent circle, tagline and subtitle "…with full Instaloader options": decoration and marketing text above the task; pushes the field down.
- Feature pills "Profiles / Posts / Hashtags" (`FeaturePill`): not interactive, tell the user nothing they need.
- Login and Settings icon buttons in the header: Settings is a tab; Login is offered only when it is needed.
- `HomeInputCard` wrapper: elevated card, icon in a blue square, title "What do you want to download?" and hint: three labels for one field. Replaced by one prompt and one placeholder.
- 3-line-minimum text area: a link is one line.
- "Detected: Profile" chip in solid primary with white text: looks like a button, does nothing. Replaced by the target row.
- Separate "Start download" and full-width "Cancel" buttons: replaced by the one state-driven button and a cancel icon on the running job.
- Developer credit on the main screen (`DeveloperCredits(compact = true)`): moved to About.
- Snackbar that clears the finished/error card after about 4 seconds: results now persist as rows.
- Negative 14dp offset overlap between header and card.

From the progress card
- Percentage plus "x / y" plus three "Done / Left / Failed" stat tiles plus "Current item" file name: four readouts of one number. Replaced by "{done} of {total} · {size}" and one bar. Failed count appears only when it is not zero, in the result.
- Phase-coloured card backgrounds with white text.

From Settings
- The single 40-control scrolling page. Replaced by seven short pages.
- Two-line top bar "InstaLoaderApp / Settings".
- Profile content switches and Max count: moved to Home, per download.
- Jargon labels: "sidecar slides", "JSON resume checkpoints", "Resume prefix", "Check resume expiry", ".json.xz", "Sanitize paths", "Quiet mode", "iPhone support", "Fast update", "BBD".
- Deleted settings: Quiet mode (dead), Slide range, Title pattern, Story metadata pattern, Sanitize paths (always on), Resume downloads / prefix / expiry check (always on, automatic), IGTV (Instagram retired it), Profile picture toggle.
- Storage preset chips and the elevated location card; the hint that asks for all-files access for the default folder.
- "Reset to defaults" outlined button mid-page: now "Reset all settings" at the end of Advanced, with confirmation.
- Developer credits block at the bottom of Settings: now About.
- Text fields that write on every keystroke.

From Login
- Username, password and two-factor fields and "Verify 2FA": replaced by Instagram's own web login.
- Warning card with nested sub-cards, white icons and the title "Important, read before logging in": replaced by two plain notice rows.

From the theme
- `InstaPink`, `InstaPurple`, `InstaOrange`, `BrandAccent` and every `Color.White` / `.copy(alpha = …)`.
- Partial colour schemes (8 roles) and `dynamicColor = false` default.
- `ElevatedCard` everywhere; per-call `RoundedCornerShape(18/24/28)` literals; `fontWeight` overrides.

Considered and not added (to keep the app small): user pause, Wi-Fi-only switch, delete-files action, in-app media viewer, onboarding screens, automatic start on share, per-download engine picker.

## Accessibility adaptive

ACCESSIBILITY
- Targets: every interactive element at least 48x48dp; icon buttons 48 with 24 icon; inline `TextButton`s sit on their own line so they never shrink.
- Whole-row controls: switches, checkboxes and radios use `Modifier.toggleable` / `selectable` on the row with the correct `Role`; the inner control has `onCheckedChange = null`. One TalkBack focus stop per row: "Photos, on, switch".
- Merged semantics: `DownloadRow` reads as one item: "@natgeo, 12 of 50, 34 megabytes, downloading". Row actions are exposed as custom accessibility actions ("Cancel download", "Retry", "Open folder", "More options") as well as visible buttons.
- Labels: every icon button has a content description; decorative icons and thumbnails have none. The clear button says "Clear", the Now card close says "Cancel download".
- State changes: the primary button label change, the message block and finished/failed results are announced with `liveRegion = Polite`. Progress is not a live region; it exposes `progressBarRangeInfo` and is read on focus.
- Headings: the Home prompt, section headers and group titles are marked `heading()`.
- Contrast: text 4.5:1 and icons/controls 3:1 in both themes, checked for the fallback schemes; dynamic schemes rely on M3 role pairs only (no alpha-dimmed text). Disabled content uses M3 defaults.
- Colour independence: failure, interruption and offline each have an icon and words.
- Font scale 200%: no fixed-height text containers; rows use min height; supporting text wraps; the pinned button grows in height; at font scale 1.3 or more the History time moves to its own line. Home scrolls fully, including under the pinned button (bottom content padding = button height + 32).
- Reduced motion: when the animator scale is 0, all transitions are instant and placement animations are off.
- Keyboard and switch access: logical focus order field > target > choices > button; Enter in the field triggers the primary button; visible focus indicators (M3 default).
- Errors are text next to the thing that failed and are also announced; no error is shown only as a colour or only as a Snackbar.
- WebView login: zoom enabled, text scaling follows the system font scale.
- RTL: all paddings start/end; icons `arrow_back` and `chevron_right` auto-mirror.

ADAPTIVE (window size classes; `NavigationSuiteScaffold` + Material 3 adaptive panes)
- Compact width (under 600dp): bottom `NavigationBar`, single column, 16 margins, primary button pinned.
- Medium width (600 to 839dp): `NavigationRail` (labels shown, items centred vertically), 24 margins, content column capped at 600 and start-aligned next to the rail. Sheets become max 640 wide, centred.
- Expanded width (840dp and up): rail + two panes.
  - Home: left pane 400 to 480 wide with prompt, field, target, choices, message and the button inline directly under them (not pinned); right pane with "Now" and "Recent" (10 rows instead of 3).
  - Downloads: `ListDetailPaneScaffold`; list left, Details of the selected row right (replaces the Details sheet). Empty detail pane: "Select a download to see details."
  - Settings: `ListDetailPaneScaffold`; categories left, selected page right; Download engine selected by default.
  - Login: web login shown in a centred 600 wide, full-height surface.
```
+----+----------------+----------------+
| Ho | Download from  | Now            |
| me | Instagram      | [img] @natgeo  |
|    | +------------+ |  12 of 50      |
| Do | | link…      | |  =====-------  |
| wn | +------------+ | Recent         |
|    | (av) @nasa     | [img] Reel by… |
| Se | Posts, Reels   | [img] #sunset  |
| tt | [  Download  ] | [img] @bbc…    |
+----+----------------+----------------+
```
- Compact height (under 480dp, phone landscape): rail instead of bar; Home's button is inline under the field block instead of pinned; the prompt drops to titleLarge; everything scrolls.
- Foldables: panes split at the hinge (`ListDetailPaneScaffold` handles the fold); tabletop posture gets no special layout. State survives fold/unfold through `rememberSaveable` and ViewModels.
- Insets: edge-to-edge; content pads for system bars, display cutout and IME; the rail pads for the cutout in landscape.
- Large screens with a keyboard: Ctrl+V on Home pastes into the field even when it is not focused; Enter starts the download.
