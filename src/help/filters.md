# Filtering & Sorting

- [Filters](#filters)
- [Sorting](#sorting)


## Filters

The sidebar provides multiple filter types that combine with AND logic:

- **Filter Text** — Free-text search across title, notes, tags, status, people, location, and priority
- **Status** — Multi-select: Any, ToDo, In Progress, Blocked, Complete, Rejected
- **Priority** — Multi-select: Any, Low, Medium, High
- **Tags** — Multi-select with search. Favorites appear first
- **People** — Multi-select from contacts assigned to chits
- **Show** — Toggle visibility of Pinned, Archived, Snoozed, Unmarked chits, and Hide Past-Due

When any filter is active, a "✕ Clear All" button appears. If the current tab has custom filters configured ([Settings → Custom Filters & Sorting](/frontend/html/settings.html#custom-filters)), the "Clear" button resets to those custom defaults. A "🔄 Defaults" button also appears to quickly restore the saved custom filter state.

## Sorting

The Order section in the sidebar provides sort options: Title, Start Date, Due Date, Updated, Created, Status, Manual (drag-to-reorder), Random/Shuffle, and Upcoming (due soon first, completed at bottom). Click the ▲/▼ button to toggle ascending/descending. Each view remembers its own sort, and your choice (plus any manual drag order) is saved to your account, so it is the same on desktop, mobile, and the Android app.

**Independent alerts:** In the [Alerts view](/frontend/html/help.html#views) in Independent mode, the Order dropdown has just two options:
- **Manual** — drag cards to reorder each column (Alarms, Timers, Stopwatches). On mobile and in the app, long-press a card and drag.
- **Time** — alarms run from earliest to latest in the day (00:00 → 23:59), ignoring which days they repeat; alarms at the same time sort by name. Timers sort shortest to longest. Stopwatches have no time, so they keep their manual order and stay draggable.

---

**See also:** [Views](/frontend/html/help.html#views) · [Tags](/frontend/html/help.html#tags) · [Global Search](/frontend/html/help.html#global-search) · [Settings](/frontend/html/settings.html)
