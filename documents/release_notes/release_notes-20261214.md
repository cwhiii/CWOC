# Release Notes — 2026-12-14
## cwoc_app-20261214_2042
App Omni View email section sorted newest first and paged with Previous/Next.
## cwoc_server-20261214_1733
The server now logs which field caused any 422 validation error (method, path, field, message) to the server log, to diagnose the email-archive save failure.
## cwoc_app-20261214_0817
Tapping an alert notification for an email chit now opens the email viewer. The app's received/sent email viewer now shows the full message at full width in one scroll: the header scrolls away, empty fields (CC/BCC) are hidden, and To is collapsed behind an expand icon on the From line.
## cwoc_server-20261214_0806
Alert cards: days of the week are now circles with the day's initial (off days faded and not bold), every top-row control and the day circles share one height, cards have a light gold border, and there's a bit more space between cards.
## cwoc_app-20261214_0806
Same on the app's independent cards: initial-letter day circles, one control height for every top-row control (compact name field, 🔁 loop and 🔊 sound buttons, ❌ delete), light gold borders, and more space between cards.
## cwoc_server-20261214_0754
Running and paused timers now survive a page refresh, on the independent board and in a saved chit's editor (state is kept in the browser; a running timer keeps counting from its end time). The alternating card shade is now a clearly darker brown so it's actually visible.
## cwoc_app-20261214_0754
The alternating independent-card shade is now a clearly darker brown, matching web.
## cwoc_server-20261214_0749
Alarm, timer, and stopwatch cards now alternate between the button brown and a lighter brown (independent board and the chit editor's alarm list), so stacked cards don't blend together.
## cwoc_server-20261214_0602
Reminders now fire on every web page (settings, people, help, and so on), not just the dashboard and the open chit's editor; the notification checker and toast moved to the shared alarm code, and a new shared-alerts.css styles the toast and sound pickers on every page.
## cwoc_app-20261214_0602
Habit "will be missed within" reminders on the app now count back from the end of the habit's current cycle (day, week, month, or year) like web, are skipped once the goal is met, and are re-queued for the next cycle right after they fire.
## cwoc_server-20261214_0546
Quick Reminders now save a standard "At point in time" notification (the same alert the editor creates), and reminders already saved in the old format are converted at startup. The dashboard and editor now share one notification timing function, so "At", end-date, and point-in-time notifications fire from the dashboard (they were ignored there) and "At" notifications fire in the editor.
## cwoc_app-20261214_0546
Notification timing on the app now uses one shared function that matches web: old-format Quick Reminders fire at their point in time, notifications with no target on point-in-time chits count from the point in time, and "Desktop" notifications no longer fire on the phone. App Quick Reminders save the same standard alert as web.
