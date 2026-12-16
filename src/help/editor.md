# Chit Editor

- [Zone Prefill](#zone-prefill)
- [Timezone Picker](#timezone-picker)
- [Alerts Zone](#alerts-zone)
- [Independent Alerts Board](#independent-alerts-board)
- [Task Zone](#task-zone)
- [Prerequisites](#prerequisites)
- [Checklist Zone](#checklist-zone)
- [Notes Zone](#notes-zone)


Collapsible zones: Title, Dates & Times, Task, Location, Tags, People, Notes, Checklist, Alerts, Health Indicators, Color, Projects, Habits. The 🎯 Habit button in the Task zone header toggles habit mode (see [Habits](/frontend/html/help.html#habits)). An "📜 [Audit Log](/frontend/html/audit-log.html)" button at the bottom links to the filtered [audit log](/frontend/html/audit-log.html) for the current chit. 📱 QR button generates data or link QR codes.

The **Options menu** (⋮ button in the editor header) provides quick access to: Hide in Calendar, Mark as Reminder, Nest into Thread, Audit Log, QR Code, Make Email, Print Chit, Snooze, Archive, and Delete. The **😴 Snooze** option opens a modal with preset durations (15 min, 30 min, 1 hour, 4 hours, 8 hours, 1 day, 3 days, 1 week) plus a custom date/time picker for snoozing until any specific moment. Snoozed chits are hidden from all views until the snooze expires.

When creating a new chit, the [editor](/editor) pre-opens zones based on which view you came from — see [Zone Prefill](#zone-prefill) below for the full mapping. If you have a default saved location, it's auto-applied to new chits. Creating from the [Indicators view](/frontend/html/help.html#indicators) auto-sets Point in Time to the current date/time and marks the chit Complete.

## Zone Prefill

When you tap the FAB to create a new chit from a C CAPTN view, the [editor](/editor) automatically pre-opens the most relevant zones and places focus where you're most likely to start typing. This eliminates the extra step of manually expanding zones.

**Zone prefill only applies to new chits.** Editing an existing chit always opens with its saved zone state — no prefill behavior occurs.

| Source View | Zones Pre-Opened | Auto-Focus / Highlight |
|---|---|---|
| [Calendar](/frontend/html/help.html#calendar) | Dates | Title field |
| Checklists | Checklist | First checklist input (keyboard opens on mobile) |
| [Notes](/frontend/html/help.html#notes) | Notes | Notes textarea (keyboard opens on mobile) |
| Tasks | Task + Dates | Due date field highlighted |
| Projects | Projects + Checklist | Title field |
| Alerts | Alerts | Title field |
| [Indicators](/frontend/html/help.html#indicators) | Indicators | Title field |

**Key behaviors:**

- Non-mapped zones remain collapsed but can be expanded manually by tapping their header
- From the **Tasks** view, the date mode is automatically set to "Due" and the due date field receives a pulsing highlight. The highlight clears on first interaction (tap or focus)
- From **Notes** and **Checklists**, the on-screen keyboard opens automatically on mobile and Android so you can start typing immediately
- If you come from a non-C CAPTN view (Settings, People, Maps, etc.), the Calendar mapping is used as the default
- This behavior is consistent across web desktop, mobile web, and the Android app

## Repeat
**Switching date modes keeps your date and time.** Changing between Start/End, Due, Point in Time and Perpetual copies the current date and time into the new mode (Start/End uses its start; Due and Point in Time use their single value). Switching from Due to Start/End makes the due date and time the start, and the reverse.

The **Repeat** checkbox appears under every date mode except None, including **Point in Time**. See [Recurrence](/frontend/html/help.html#recurrence) for patterns, the day circles used for weekly custom repeats, and how reminders fire for each occurrence. Email chits cannot repeat.
## Timezone Picker

The Dates & Times zone includes a **Set timezone** link for anchoring a chit to a specific IANA timezone. This keeps the common case (floating chits) uncluttered while giving you quick access when needed.

- The "Set timezone" link appears whenever a date mode other than "None" is active
- Clicking it reveals a searchable timezone dropdown — type to filter the list
- Selecting a timezone anchors the chit: its times are locked to that timezone and displayed converted to your local time
- A **✕** clear button reverts the chit to floating and collapses the picker back to the link
- When editing an already-anchored chit, the picker is shown pre-filled (no link needed)
- Changing the date mode to "None" hides the picker and link automatically

**Location-based suggestions:** When you set a location on a chit and the geocoded timezone differs from your current timezone, a suggestion prompt appears offering to anchor the chit to the location's timezone. Accept to set it, or dismiss to keep the chit floating. The suggestion won't appear if the chit already has an explicit timezone.

For full details on floating vs anchored chits, timezone settings, and display behavior, see [Timezones](/frontend/html/help.html#timezones).

## Alerts Zone

Add notifications, alarms, timers, and stopwatches. Each alarm has a time, days, and optional "Delete chit after dismissal" checkbox — when checked, dismissing the alarm soft-deletes the chit.
**Ephemeral Alarm (🗑):** each alarm has a 🗑 button between its time and the ❌ delete button (on web, mobile, and the app; in the app, long-press it for the explanation). **New alarms start with no repeat days and Ephemeral on**, everywhere you create one (the chit editor, the independent alerts board, Quick Alert, and the app). An alarm with no repeat days rings at the next time its clock time comes round (today if it hasn't passed, otherwise tomorrow); setting a time never adds a repeat day. Grey means off, red means on; click it to switch. when you **Dismiss** the alarm (the Dismiss button, ESC, **Go to Chit**/**Go to Alerts**, cancelling its snooze, or the phone notification's Dismiss), that alarm removes itself. Snoozing keeps it; it is removed when you finally dismiss it. The server does the removal, so dismissing on any device works, but that device has to be online.

With several CWOC tabs open in one browser, the tab you are using (visible and focused) plays the alarm sound, and every other tab shows the alarm silently. If all tabs are in the background, the last one you used rings. Dismissing or snoozing in any tab (or on any device) closes it everywhere. Only the alarm goes; the chit stays. On the [Independent Alerts Board](#independent-alerts-board) the independent alarm is deleted. Selecting a repeat day turns Ephemeral off and locks the button. Removing the last repeat day unlocks it but leaves it off; click it to turn it back on. Hover the button (long-press in the app) for an explanation of its current state. If "Delete chit after dismissal" is also on, the chit is deleted as usual.

Notifications fire relative to a chit's date/time fields. The first dropdown selects the direction: **At** (fires exactly at the target time), **Before**, **After**, or **Desktop** (fires next time the page is opened). For Before/After, a number and unit (minutes/hours/days/weeks) appear to set the offset. A target dropdown then shows the available reference points based on the active date mode: start/end for Start/End mode, due for Due mode, or point for Point in Time mode. For habit chits, a **Will Be Missed Within** option appears as the primary choice — set a number and unit to be notified when the habit goal hasn't been met and the cycle end is approaching (e.g., "will be missed within 2 hours"). This automatically suppresses when the goal is already met. The **Before** option is also available for habits, targeting "end of [day/week/month/year]" based on the habit's cycle frequency, with a "disable if done" checkbox to suppress when the goal is met.

**Weather Notifications:** When a chit has a location (and weather data has been fetched), the notification direction dropdown includes a **Weather Condition** option alongside Desktop, At, Before, and After. Select it to configure a weather-based alert: choose a condition (high above/below, low above/below, rain, snow, hail, or wind gusts over a threshold). Temperature thresholds use your configured unit system (°F or °C); wind uses mph or km/h. When the forecast for the chit's date meets the condition, a notification fires on the dashboard and in the editor.

Alarms trigger system notifications with sound on all platforms (macOS, Linux, Android) via the browser Notification API. On Android and Linux Firefox, the device will also vibrate. If sound cannot autoplay due to browser restrictions, a tap or keypress will unlock audio playback. Grant notification permission when prompted for full functionality.

Dismissing or snoozing an alarm anywhere stops it everywhere: every open browser tab, other computers and phones, and the [Android app](/frontend/html/help.html#install-app). This works both ways — dismiss an alarm's notification on the phone and the web alarm stops too. While an alarm is ringing, the web page and the app also check the server once a second, so it stops within about a second even if a tab was in the background or the live connection dropped. A device that was offline catches up when it reconnects (web checks every 30 seconds when nothing is ringing).

The Android app rings both chit alarms and independent alarms (the Alarms column of the independent alerts board). Independent alarms you create, edit, or delete on web reach the phone right away while it is connected, and the phone reschedules them after a reboot. Tapping an independent alarm's notification opens the Alarms tab.

**Notification timing** is the same on the dashboard, in the editor, and on the [Android app](/frontend/html/help.html#install-app): **At** fires exactly at the target; **Before**/**After** add the offset; the target can be start, end, due, or point in time (if no target is chosen: due when only a due date is set, otherwise start, then due, then point in time). **Desktop** notifications fire when a desktop page opens and never on the phone; weather notifications follow the forecast. Habit **Will Be Missed Within** notifications count back from the end of the habit's current cycle (day, week, month, or year) and repeat every cycle until the goal is met — on web and on the app. On web, notifications are checked on every page (dashboard, editor, settings, people, and so on), not just the dashboard; a chit open in the editor is checked with its unsaved changes.

**Quick Alerts** — press `!` on any page (or long-press the + button in the Android app) and pick **R** Reminder, **A** Alarm, **T** Timer, or **S** Stopwatch. A Quick Reminder creates a normal chit with a point in time and one standard notification set to **At point in time** — exactly what you'd get by adding that notification in the editor, so it fires everywhere and can be edited like any other.

Every alarm, timer, and notification has its own 🔊 button — greyed out while it uses the default sound, colored once it has its own. Click it to show the sound picker: "Default (…)" follows [Settings → Sounds](/frontend/html/settings.html#sounds), or pick any sound from your library, or **Upload new…**. Click it again to hide the picker.

**Alarm cards** are three lines: (1) **On/Off** and the 🔊 sound button on the left, the time centered (a compact box sized for "22:22"), and ❌ delete at the right edge; (2) the alarm's name; (3) the days of the week as circles showing each day's initial (hover for the full name) — tap to turn a day on or off: **green** with bold black text when on, **grey** with red text and faded when off. All top-row controls and the day circles share one height, and every card has a light gold border. A new alarm starts with **no time** (and no days) and won't ring until you set a time — adding one with **+** opens the time picker right away. Likewise, adding a **timer** with **+** puts you straight into its duration (the hours box is selected, and phones show the number keyboard). Setting the time turns on today if no day is chosen. See [Sounds](/frontend/html/help.html#sounds) for volume, ramp-up, and phone ringtones.

## Independent Alerts Board

Switch to the **Independent** view mode in the Alarms tab sidebar to access a 3-column board for quick alarms, timers, and stopwatches that aren't connected to any chit. Click the **+** button in each column header to add a new item — it appears at the **top** of its column (the board scrolls up to show it), with Manual and Time sorting alike. The board scrolls when it holds more than fits on screen. Cards use the same brown as the dashboard buttons, with light text, so they stand out from the view; every other card is a darker brown so stacked cards are easy to tell apart. Edit names, times, and durations inline — changes save automatically on blur. An alarm's 🗑 **Ephemeral Alarm** button deletes the alarm after it is dismissed (see [Alerts Zone](#alerts-zone)). Delete items with the ❌ button — an **Undo** toast appears for 5 seconds so you can bring it back (on web and the app). Alarm and timer cards each have their own 🔊 sound button (see [Sounds](/frontend/html/help.html#sounds)). Timers and stopwatches have Start/Pause, Reset, and Lap controls just like in the chit editor. Timers and stopwatches start immediately when created — no save step needed. Running and paused **timers survive a page refresh** (on the independent board and in a saved chit's editor): a running timer keeps counting down from where it was, and one that finished while the page was closed is cleared (its notification was still sent).

## Task Zone

Status (ToDo, In Progress, Blocked, Complete, Rejected), Priority (High, Medium, Low), Severity (Critical, Major, Normal, Minor), and **Availability** (Busy, Free, or unset). The **🎯 Habit** button is always visible in the Task zone header (even when collapsed) — click it to toggle habit mode on/off. When a chit is shared with other users, an **Assignee** dropdown appears after Severity, listing only the users the chit is currently shared with. Removing a shared user from the People zone automatically updates the Assignee options.

The Availability field maps to the iCal TRANSP property for calendar exports: Busy = OPAQUE, Free = TRANSPARENT.

In the [Tasks view](/frontend/html/help.html#views), status is shown with matching icons: ● ToDo, ⟳ In Progress, ⊘ Blocked, ✓ Complete, ✕ Rejected.

## Prerequisites

Below the Assignee field in the Task zone, a **Prerequisites** section lets you select other chits that must be completed before this chit can proceed. Click **+ Add** to open a searchable picker showing all chits (those without a status are greyed out with a warning). Selected prerequisites appear as a colored list showing each prerequisite's title and current status.

- **Auto-blocking** — When any prerequisite is not "Complete", the chit's status is automatically set to "Blocked"
- **Auto-unblocking** — When the last incomplete prerequisite is marked Complete (or removed), the chit's status resets to "ToDo"
- **Manual override** — You can manually change status away from Blocked, but a warning confirms the override
- **Circular dependency protection** — The system prevents adding a prerequisite that would create a circular chain (A→B→A)
- **⛓️ indicator** — Chits with incomplete prerequisites show a ⛓️ chain icon on their cards in all views
- **Cascade** — When a chit is marked Complete, any chits that had it as their last incomplete prerequisite are automatically unblocked

## Checklist Zone

The checklist zone header includes a **Data** menu (⋮) with clipboard and management actions:

- **Paste as list items** — Reads your clipboard and creates each line as a new checklist item. Recognizes markdown checklist syntax (`- [ ]` / `- [x]`), bullet points, numbered lists, and plain lines. Indentation is preserved as nesting levels.
- **Upload file as list items** — Import any text file (`.md`, `.txt`, `.csv`, etc.) as checklist items. Each line becomes an item, with the same parsing as Paste (markdown checklists, bullets, numbered lists, indentation). Supports undo.
- **Copy incomplete to clipboard** — Copies all unchecked items to your clipboard as markdown checklist lines (`- [ ] item`), preserving indentation.
- **Delete checked/unchecked items** — Bulk remove completed or incomplete items.
- **Clean up empty items** — Remove items with no text.
- **Move to note** — Converts all checklist items to markdown in the Notes zone.
- **Send to another chit** — Transfer checklist items to a different chit.
- **Print checklist** — Open a print dialog for the checklist.
- **Auto-save toggle** — Enable/disable automatic saving on checklist changes.

Additionally, the header has **Undo/Redo** buttons (↺/↻) and the **🏁 Auto-Complete** cycle: Off → Auto-Complete (marks chit "Complete" when last item is checked) → Auto-Complete + Archive (also archives the chit) → Off.

### Inline Editing

Click any checklist item text to edit it inline. While editing:

- **Enter** — Split the item at the cursor and create a new item below
- **Shift+Enter** — Insert a newline within the item (multi-line items)
- **Tab** / **Shift+Tab** — Indent / outdent the item
- **Cmd+[** / **Cmd+]** — Indent / outdent (single item)
- **Cmd+Shift+(** / **Cmd+Shift+)** — Indent / outdent item and all children
- **Arrow Up/Down** — Navigate to previous/next item
- **Escape** — Stop editing

Empty items are preserved during editing and navigation. Use "Clean up empty items" from the Data menu to remove them in bulk.

### Markdown Hotkeys

While editing a checklist item, the same markdown formatting shortcuts available in the Notes zone work here too:

- `Ctrl+B` / `Cmd+B` — Bold (`**text**`)
- `Ctrl+I` / `Cmd+I` — Italic (`*text*`)
- `Ctrl+K` / `Cmd+K` — Link (`[text](url)`)
- `Ctrl+E` / `Cmd+E` — Inline Code (`` `text` ``)
- `Ctrl+Shift+X` / `Cmd+Shift+X` — Strikethrough (`~~text~~`)
- `Ctrl+Shift+7` / `Cmd+Shift+7` — Numbered List
- `Ctrl+Shift+8` / `Cmd+Shift+8` — Bullet List
- `Ctrl+Shift+.` / `Cmd+Shift+.` — Blockquote
- `Ctrl+Shift+1/2/3` / `Cmd+Shift+1/2/3` — Heading H1/H2/H3
- `Ctrl+Shift+-` / `Cmd+Shift+-` — Horizontal Rule

Select text first, then press the shortcut to wrap it in the formatting markers. Without a selection, delimiters are inserted at the cursor.

### Format Toolbar

A format toolbar appears whenever you're editing a checklist item or typing in the "Add new item" input. It provides the same formatting buttons as the Notes zone:

**Desktop:** The toolbar appears inline at the top of the checklist zone with buttons for Bold, Italic, Strikethrough, Link, Heading (H1/H2/H3 dropdown), Bullet List, Numbered List, Blockquote, Code, and Horizontal Rule.

**Mobile:** A bottom-pinned toolbar appears above the keyboard with a scrollable row of formatting buttons, matching the Notes zone mobile toolbar pattern.

**Android App:** A compact formatting row appears below the editing text field with the same set of buttons.

### Checkbox Animation

When you check off an item, it animates: the text gets a strikethrough, the row briefly highlights green, then fades out and moves to the Completed section. This provides clear visual feedback that the item was marked done.

### Multi-Select

Select multiple items for batch operations:

- **Click the right-edge strip** on any item to select/deselect it
- **Ctrl+Click** / **Cmd+Click** on an item row to toggle selection
- **Shift+Click** to select a range from the last selected item

When items are selected, a toolbar appears with batch actions:

- **All** — Select all unchecked items
- **Check** — Mark all selected items as checked
- **Delete** — Delete all selected items (with confirmation)
- **Move** — Move all selected items to another chit
- **Copy** — Copy all selected items to clipboard as markdown checklist lines
- **Indent / Outdent** — Adjust indentation of all selected items
- **✕** — Clear the selection

### Copy Item

Each item has a 📋 icon (visible on hover, always visible on touch devices) to copy its text to the clipboard. Tapping it copies the item's raw text content and shows a brief confirmation toast.

### Send to Another Chit

Each item has a 📤 icon (visible on hover) to send it to another chit. The popup shows the 3 most recently edited chits for quick access, plus a search button for the full list. Actions:

- **📋 Copy** — Duplicate the item (and children) to the target chit
- **📤 Move** — Move the item (and children) to the target chit, with an **undo** toast
- **Copy/Move to New** — Create a brand new chit pre-populated with the item
- **Enter key** — When a chit is selected in the search modal, pressing Enter triggers Move (the default action)

The chit list is pre-cached for instant popup loading.

## Notes Zone

The notes zone provides a **markdown editor** with a format toolbar and render toggle. Write in markdown and switch between edit and rendered views. The underlying data is standard markdown.

**Format Toolbar:** Above the editor, buttons for Bold, Italic, Strikethrough, Link, Headings (H1/H2/H3), Bullet List, Numbered List, Blockquote, Inline Code, and Horizontal Rule. On desktop, the toolbar sits at the top of the zone body.

**Mobile Toolbar:** On mobile, the format toolbar is pinned to the bottom of the screen (above the keyboard), matching the Android app layout. From left to right: Data menu (⋮), Preview/Edit toggle, Undo, Redo, then a scrollable row of formatting buttons (Bold, Italic, Strikethrough, Link, Heading dropdown, Bullet List, Numbered List, Block dropdown with Blockquote/Code/Horizontal Rule). The Data menu includes Copy to clipboard, Download as file, Upload file as note, Send to another chit, Move to checklist, and Share. In preview mode, formatting buttons are disabled.

**Keyboard Shortcuts:**

- `Ctrl+B` / `Cmd+B` — Bold
- `Ctrl+I` / `Cmd+I` — Italic
- `Ctrl+K` / `Cmd+K` — Link
- `Ctrl+E` / `Cmd+E` — Inline Code
- `Ctrl+Shift+X` / `Cmd+Shift+X` — Strikethrough
- `Ctrl+Z` / `Cmd+Z` — Undo
- `Ctrl+Shift+Z` / `Cmd+Shift+Z` — Redo

**No-Selection Formatting:** All formatting buttons work with or without text selected. With a selection, the formatting wraps the selected text. Without a selection, the formatting delimiters are inserted at the cursor position (e.g., `****` with cursor between for bold).

**Chit Link Autocomplete:** Type `[[` to trigger an autocomplete dropdown showing matching chit titles. Use Arrow keys to navigate, Enter to select, Escape to dismiss. The selected title is inserted as `[[title]]`.

**Expand to Modal:** Click the Expand button in the zone header to open a full-screen editing modal (desktop only — on mobile the zone already fills the screen). Click "Done" to save changes back to the main editor.

**Data Menu (⋮):** The Data button in the zone header opens a dropdown with:

- **Copy to clipboard** — Copies the full notes text
- **Download as file** — Saves notes as a `.md` file named after the chit title
- **Upload file as note** — Import any text file (`.md`, `.txt`, `.csv`, `.json`, `.xml`, `.log`, code files, etc.) into the notes field. If notes are empty, the file content is loaded directly. If notes already have content, you're prompted to Append (adds below existing notes with a horizontal rule separator) or Replace (overwrites entirely, with confirmation)
- **Send to another chit** — Transfer notes content to a different chit
- **Move to checklist** — Convert note lines to checklist items

The **← Checklist** button appends all checklist items to the notes as markdown checklist lines (`- [ ] item` / `- [x] item`). Both conversions are additive — they don't remove existing content from either zone.

Use `[[chit title]]` to link to other chits. In rendered mode, these become clickable links that open the referenced chit.

---

**See also:** [Chits](/frontend/html/help.html#chits) · [Quick Edit](/frontend/html/help.html#quick-edit) · [Recurrence](/frontend/html/help.html#recurrence) · [Tags](/frontend/html/help.html#tags) · [Habits](/frontend/html/help.html#habits) · [Attachments](/frontend/html/help.html#attachments)
