# Release Notes — 2026-12-16
## cwoc_server-20261216_1005
Omni View: all-day events in Chrono Anchored now show All Day on the Week, Month and Year timelines too (with the day or date), and the web logs each Chrono card's all-day state to the browser console for diagnosis. Web, mobile and app.
## cwoc_server-20261216_1001
Omni View: all-day items show the label All Day in the time column of Chrono Anchored (1 hr and Day), On Deck and Soon. Web, mobile and app.
## cwoc_server-20261216_0957
Omni View: On Deck now shows every task inside the chosen timeline, including tasks whose Start hasn't arrived yet, which appear greyed out like upcoming reminders. Web, mobile and app.
## cwoc_server-20261216_0936
Omni View: Blocked tasks no longer show in On Deck. Web, mobile and app.
## cwoc_server-20261216_0932
Omni View: both columns now scroll all the way down with an em of empty space below the last item. Web and mobile.
## cwoc_server-20261216_0929
Omni View: the On Deck toggle is now "Undated" (on = show tasks without dates, on by default; tooltip "Show the ones without dates"). Web, mobile and app.
## cwoc_server-20261216_0926
Omni View: Chrono Anchored shows the time on the 1 hr and Day timelines, the day and time on Week, and just the date on Month and Year. Section explanations now appear only when hovering (or long-pressing on the app) a section's header, not the whole section. Web, mobile and app.
## cwoc_server-20261216_0922
Omni View: a repeating reminder now shows only its soonest occurrence (Chrono Anchored still shows every occurrence); On Deck is ordered habits first, then dated tasks soonest to latest, then undated ones; the On Deck header has a Dated toggle (alarm day-circle style) that hides tasks without dates; hovering any section (long-press on the app) explains what it holds. Web, mobile and app.
## cwoc_server-20261216_0900
Omni View rebuilt: every chit shows in exactly one section. Reminders hold every unfinished Point in Time chit (greyed before its time, lit after), Chrono Anchored holds status-less events (all-day first), On Deck holds tasks you can work on now (late first, then by due date, priority and severity, skipping tasks with unfinished prerequisites), and Pinned Chits takes any pinned chit not shown elsewhere. New Timeline buttons (1 hr, Day, Week, Month, Year) control how far ahead every section looks. New default layout (left: On Deck, Chrono Anchored, Email; right: Reminders, Pinned Chits) applied to every saved layout once; Soon, Pinned Notes and Pinned Checklists remain optional sections. Web, mobile and app.
## cwoc_server-20261216_0630
Changing a chit's date mode (Start/End, Due, Point in Time, Perpetual) now carries the existing date and time into the new mode instead of resetting it. Web, mobile and app.
## cwoc_server-20261216_0618
Omni View: today's Point in Time chits now appear in Chrono Anchored (as 30-minute blocks), and repeating chits show today's occurrence there. Web, mobile and app.
## cwoc_server-20261216_0613
Point in Time chits can now repeat (daily, weekly, monthly, yearly or custom), with each occurrence shown as a single moment on the calendar and in drag, break-off and exception handling. Notifications on repeating chits now fire for every occurrence on the server and in the app, not just the first. The custom-repeat days of the week now use the same day circles as independent alarms (one shared builder, ordered by the week start day). Web, mobile and app.
