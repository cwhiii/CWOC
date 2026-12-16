# Omni View

- [Activating](#activating)
- [Sections](#sections)
- [Timeline](#timeline)
- [Layout Configuration](#layout-configuration)
- [Filter Locking](#filter-locking)
- [Bundle Omni View Toggles](#bundle-omni-view-toggles)
- [Hotkey Changes](#hotkey-changes)


The Omni View is a command-center dashboard that fuses today's itinerary, pinned chits, and unread email into a single actionable view. It shows what's relevant *right now* without switching between tabs.

## Activating

- **Click "Omni"** — The word "Omni" in the header (*Omni Chits*) is a clickable button. Click it to switch to the Omni View
- `O` — Press the O hotkey from the dashboard to activate the Omni View
- **Exit** — Click any C CAPTN tab to leave the Omni View and return to that tab's content

## Sections
The Omni View displays configurable sections in a two-column layout (single column on mobile and the app). **Each chit appears in only one section.** The first rule below that matches decides where it goes, and the Pinned sections come last.
- **HST Bar** — A horizontal strip timeline of today. Shows a progress fill up to the current time, with chit icons at their scheduled positions and weather forecast icons at their predicted hours. Click a chit icon for quick-edit; click a weather icon for the weather modal
- **Weather Bar** — Today's weather summary for your default location
- **📧 Email** — The newest unread inbox emails from every email account, regardless of bundle, 3 at a time (or your Omni email count) with Previous/Next paging. Email cards support all standard actions (swipe, mark read, reply)
- **📢 Reminders** — Every [Point in Time](/frontend/html/help.html#recurrence) chit that is not Complete or Rejected, oldest first. A **repeating** reminder shows only its soonest occurrence (pressing ✔ completes that occurrence and the next one appears); [Chrono Anchored](#sections) still shows every occurrence of a repeating event. A reminder whose time has passed stays (lit, "since 2:00 PM") until you press its ✔ **Mark Complete** button. A reminder still to come shows greyed ("at 2:00 PM") when its time falls inside the [timeline](#timeline) you chose
- **⏰ Chrono Anchored** — Events (chits with Start/End and **no Status**) that are happening now or start inside the timeline, with time-until badges (e.g., "in 45m", "in 3d"). **All-day** events come first and show the label **All Day** in place of a time (on every section that shows times). The time column follows the [timeline](#timeline): **1 hr** and **Day** show the time, **Week** shows the day and time ("Tue 3:00 PM"), **Month** and **Year** show the date with no time ("Dec 23"). All-day events show **All Day** instead of a time on every timeline ("All Day", "Tue All Day", "Dec 23 All Day"). An event leaves the section when it ends
- **🔜 On Deck** — What you can work on now. A chit with an unfinished Status (anything except Complete or Rejected) that is not **Blocked** and has no unfinished [prerequisite](/frontend/html/help.html#editor) shows here when it has no date, or has a Due date inside the timeline (or already late), or its Start is inside the timeline (Start means "can't do before", so a task whose Start hasn't arrived yet is shown **greyed out**, like an upcoming reminder, and lights up when its Start arrives). A chit with a Due date but no Status shows here too. Habits due today show here with a 🔥 streak counter; habits whose cycle ends later inside the timeline show here as well (or in Soon, when Soon is turned on). Order: **habits first**, then tasks **with a date**, soonest to latest (late ones are the earliest and have a red border), then tasks **without a date**; ties go by Priority, then Severity. The **Undated** button in the section header (green = on, same look as the alarm day circles; hover or long-press: "Show the ones without dates") shows or hides the tasks that have no date (on by default)
- **🗓 Soon** — Optional, off by default. When turned on, it takes the On Deck items that are due after today (and habits not due today) so On Deck holds only late, today and undated items
- **📌 Pinned Chits** — Any pinned chit that doesn't appear in another section (so a pinned chit with no date or time), shown as a checklist, a note, or just its title. Overdue tasks get the red border
- **📝 Pinned Notes** and **☑ Pinned Checklists** — Optional, off by default. If you turn one on, pinned notes (or checklists) go there instead of Pinned Chits, so no chit is shown twice. A pinned chit with neither a note nor a checklist stays in Pinned Chits (or in Pinned Notes when Pinned Chits is off)
**Hover over a section's header** (long-press the header on the app) to see a short explanation of what it holds. Empty sections are automatically hidden. Repeating chits show the occurrences that fall inside the timeline.
## Timeline
Above the **Order** tool in the sidebar (on the app, at the top of the Omni View) is a row of buttons: **1 hr**, **Day**, **Week**, **Month**, **Year**. It sets how far ahead every section looks and is remembered between visits (default: **Day**).
- **1 hr** — the next hour. **Day** — the rest of today. **Week** — 7 days. **Month** — 30 days. **Year** — 365 days
- Overdue and undated tasks always show, whatever you pick. Hide them with the sidebar filters if you don't want them
- Past reminders always show until you complete them
## Layout Configuration

Configure the Omni View layout in **[Settings → 🔮 Omni View](/frontend/html/settings.html#omni-view)**:

- **Drag to reorder** — Drag section cards to change their display order
- **Width toggle** — Set each section to half-width (one column) or full-width (spans both columns)
- **Visibility toggle** — Show or hide individual sections

The default layout is: HST Bar and Weather (full width); **left column** On Deck, Chrono Anchored, Email; **right column** Reminders, Pinned Chits. Soon, Pinned Notes and Pinned Checklists are available as optional sections. When this layout was introduced, every saved layout was reset to this default once; change it again any time in Settings.

## Filter Locking

The Omni View starts with a base filter (what is on deck, happening, due, pinned, or unread in the inbox) that cannot be removed. Standard sidebar filters (status, tags, priority, people, text) narrow results further on top of this base.

- **🔒 Lock Filters** — When the Omni View is active, a 🔒 button appears in the sidebar filter section. Click it to save the current filters as Omni View defaults. Next time you open the Omni View, these filters are pre-applied
- **Clear Defaults** — Remove locked filter defaults from [Settings → Omni View](/frontend/html/settings.html#omni-view)

## Bundle Omni View Toggles

**Note:** the Omni View email section no longer depends on these toggles. It always shows the newest unread inbox emails from every account. The toggles remain for now but have no effect on that section.

- **Bundle editor modal** — Each bundle has an "Include in Omni View" checkbox in its create/edit modal
- **[Settings → Omni View](/frontend/html/settings.html#omni-view)** — Lists all bundles with Omni View checkboxes for quick toggling

## Hotkey Changes

The Omni View introduced the following hotkey reassignments:

- `O` — Omni View (previously Sort/Order)
- `S` — Sort/Order submenu (previously Settings)
- `F9` — Settings (previously unused)

---

**See also:** [Views](/frontend/html/help.html#views) · [Calendar](/frontend/html/help.html#calendar) · [Email](/frontend/html/help.html#email) · [Keyboard Shortcuts](/frontend/html/help.html#hotkeys)
