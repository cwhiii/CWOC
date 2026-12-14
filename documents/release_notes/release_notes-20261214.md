# Release Notes — 2026-12-14
## cwoc_server-20261214_0602
Reminders now fire on every web page (settings, people, help, and so on), not just the dashboard and the open chit's editor; the notification checker and toast moved to the shared alarm code, and a new shared-alerts.css styles the toast and sound pickers on every page.
## cwoc_app-20261214_0602
Habit "will be missed within" reminders on the app now count back from the end of the habit's current cycle (day, week, month, or year) like web, are skipped once the goal is met, and are re-queued for the next cycle right after they fire.
## cwoc_server-20261214_0546
Quick Reminders now save a standard "At point in time" notification (the same alert the editor creates), and reminders already saved in the old format are converted at startup. The dashboard and editor now share one notification timing function, so "At", end-date, and point-in-time notifications fire from the dashboard (they were ignored there) and "At" notifications fire in the editor.
## cwoc_app-20261214_0546
Notification timing on the app now uses one shared function that matches web: old-format Quick Reminders fire at their point in time, notifications with no target on point-in-time chits count from the point in time, and "Desktop" notifications no longer fire on the phone. App Quick Reminders save the same standard alert as web.
