# Views

- [Default View](#default-view)
- [Sidebar Layout](#sidebar-layout)


The top bar switches between six views: Calendar, Checklists, Alerts, Projects, Tasks, Notes, plus a [Global Search](/frontend/html/help.html#global-search) view (magnifying glass icon). An optional **Notebook** view combines Notes and Checklists into a single masonry grid. The **[Omni View](/frontend/html/help.html#omni-view)** (click "Omni" in the header or press `O`) provides a command-center dashboard fusing today's itinerary, pinned chits, and unread email. The **sidebar** (toggle by clicking the logo or the ☰ hamburger on mobile) provides date navigation, sorting, period selection, and filters.

## Default View

By default, the dashboard opens to the Calendar view when you first visit the site. You can change this in [Settings → Default View](/frontend/html/settings.html#default-view) to any of the available views: Calendar, Checklists, Tasks, Projects, Notes, Notebook, Email, Indicators, Alerts, Omni, or **Last Viewed**.

**Last Viewed** remembers whichever view (tab) you used most recently and opens to that view on your next visit. This tracks views only — not individual chits, editor states, or filter settings.

This setting only applies on a **fresh site entry** — when you navigate directly to the dashboard without any prior session state. It does not override the view you were on when returning from the chit editor, settings, or other pages (those always restore your previous position).

## Notebook View

The Notebook view combines Notes and Checklists into a single masonry column layout. It's hidden by default — enable it via the **Arrange Views** modal in [Settings → Views](/frontend/html/settings.html#views).

When you add Notebook to the active views, Notes and Checklists are automatically moved to the hidden area (since Notebook replaces both). Cards display a type badge (📝 for notes, ☑ for checklists, 📝☑ for both) so you can tell them apart at a glance.

**Hotkeys:** When Notebook is active, pressing `N` or `H` switches to Notebook (instead of Notes/Checklists). You can also press `B` to go directly to Notebook.

All interactions work the same as in the individual views: inline note editing (click), checklist item toggling, drag-and-drop items between checklists, and masonry column reordering (drag cards between columns).

## Sidebar Layout

The sidebar is organized top-to-bottom:

- **Date Navigation** — Year/month display, ◄/► arrows to move between periods, and a compact 📍 Today button to jump back to the current date
- **Create Chit** — Directly below the date arrows. Click to create, middle-click to open in a new window
- **Order** — Sort by title, dates, status, manual drag, random, or upcoming
- **Period** — Switch calendar period (Itinerary, Day, Week, Work Hours, X Days, Month, Year)
- **Filters** — Collapsible filter groups for text, status, priority, tags, people, and show/hide options
- **People & Settings** — Navigation to People and Settings pages
- **Clock, Weather, Reference, Help** — Four compact buttons at the bottom. Clock opens a modal. Weather opens the quick modal (Shift+click, or long-press on mobile and in the app, for the full page). Reference and Help open their respective overlays/pages

The Alerts and Projects views have a **View Mode** toggle in the sidebar. Projects switches between List and Kanban; Alerts switches between Chits (showing chits that have alerts) and Independent (a 3-column board for quick alarms, timers, and stopwatches not tied to any chit; order them by Manual or Time from the sidebar Order dropdown — see [Sorting](/frontend/html/help.html#filters)). The **Tasks** view has a **[Timeline](/frontend/html/help.html#timeline-view)** sub-mode that visualizes tasks as nodes with dependency lines on a horizontal scrolling canvas.

The **Checklists** and **Notes** views both use a masonry column layout on desktop — cards are arranged in multiple columns and can be dragged between columns to organize them. On mobile, they collapse to a single-column list with drag-to-reorder.

---

**See also:** [Omni View](/frontend/html/help.html#omni-view) · [Calendar](/frontend/html/help.html#calendar) · [Notes](/frontend/html/help.html#notes) · [Habits](/frontend/html/help.html#habits) · [Indicators](/frontend/html/help.html#indicators) · [Timeline View](/frontend/html/help.html#timeline-view) · [Maps](/maps) · [Email](/frontend/html/help.html#email) · [Global Search](/frontend/html/help.html#global-search) · [Trash](/frontend/html/trash.html) · [Kiosk](/frontend/html/help.html#kiosk)
