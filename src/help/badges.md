# Badges Page

- [What Are Badges?](#what-are-badges)
- [How Detection Works](#how-detection-works)
- [Badge Categories](#badge-categories)
- [Staleness Indicator](#staleness-indicator)
- [Dismissing Badges](#dismissing-badges)
- [Refresh](#refresh)
- [Complete Section](#complete-section)
- [Automatic Completion](#automatic-completion)
- [Android App — Offline Behavior](#android-app--offline-behavior)


The [Badges page](/frontend/html/badges.html) is a dedicated command center that consolidates all your active and complete trackable items in one place. Instead of scanning through emails to find tracking numbers, flight confirmations, or hotel bookings, the Badges page surfaces them automatically and keeps them organized by category.

Access the Badges page via the **🛡️ Badges** button in the sidebar, or press the Badges hotkey from the dashboard.

## What Are Badges?

A badge is a persisted record of a detected smart link — it represents a single trackable item (a package, a flight, a hotel booking, etc.) with its current status. When CWOC detects actionable content in your emails (tracking numbers, confirmation codes, booking references), it creates a badge that lives on the Badges page until the item reaches its end state.

Each badge shows:

- **Provider icon and name** — Which service detected the item (UPS, Delta, Marriott, etc.)
- **Detected code** — The tracking number, confirmation code, or reference ID
- **Last email subject** — The most recent email mentioning this code
- **Staleness indicator** — How long since the badge was last updated
- **Action button** — Opens the external tracking/management URL (e.g., "Track" for packages, "Manage" for hotels)
- **View Chit link** — Navigates to the source email in the [chit editor](/editor)
- **Dismiss button** — Manually removes the badge from the active view

## How Detection Works

Badge detection runs automatically whenever emails are ingested or synced. The system scans email text (subject, body, and sender) against a registry of detector patterns — the same smart link detectors configured in [Settings → Badges](/frontend/html/settings.html#badges).

- **Keyword gates** — Each detector first checks for category-specific keywords (e.g., "tracking", "shipped", "delivered" for packages)
- **Provider named** — UniUni, USPS, FedEx, DHL, Amazon, OnTrac and LaserShip numbers are only picked up when the email also names that carrier, so look-alike numbers and IDs in unrelated emails are ignored. UniUni codes must also contain at least 6 digits
- **Label required** — Codes without a unique format must directly follow a label, so ads, rewards offers and credit card mailers that merely mention a brand don't create badges:
  - Packages (FedEx, DHL, OnTrac, LaserShip): "Tracking number: …"
  - Flights: "Flight UA 1234" / "Flight #: DL 123" (uppercase airline code)
  - Hotels, rentals, restaurants: "Confirmation", "Reservation", "Booking", "Itinerary" or "Record locator" (with optional number/#/code)
  - Events: "Order", "Confirmation" or "Reservation"
  - Lyft: "Ride", "Receipt" or "Confirmation"; Walmart/Target: "Order #"
  - Letter-and-number codes must contain at least one digit
- **Billing emails skipped** — Emails about credit card payments, statements, autopay or co-branded rewards cards (e.g. a Wyndham Rewards card payment) never create Flight, Hotel, Rental, Event, Restaurant or Transit badges
- **Regex extraction** — If keywords match, a regex pattern extracts the specific code (tracking number, confirmation ID, etc.)
- **Deduplication** — If the same provider+code combination appears in multiple emails, the existing badge is updated rather than creating a duplicate. The badge's last_updated_at, last_email_subject, and source chit are refreshed to point to the most recent email

Configure which detectors are active, disable entire categories, or create custom detectors in [Settings → Badges](/frontend/html/settings.html#badges). Custom detectors let you define your own keyword gates, regex patterns, and URL templates for services not covered by the built-in set.

## Badge Categories

Badges are organized into eight categories. A category only appears when it has active badges; empty categories are hidden entirely, and "No active badges" is shown when every category is empty:

| Category | Providers |
|----------|-----------|
| 📦 Package | UPS, FedEx, USPS, DHL, Amazon, UniUni, OnTrac, LaserShip |
| ✈️ Flight | Airline confirmations |
| 🏨 Hotel | Marriott, Hilton, IHG, Hyatt, Airbnb, Booking.com, VRBO, Wyndham |
| 🚗 Rental | Enterprise, Hertz, Avis/Budget, Turo |
| 🎫 Event | Ticketmaster, Eventbrite, AXS, StubHub, SeatGeek |
| 🍽️ Restaurant | OpenTable, Resy |
| 🚕 Transit | Uber, Lyft |
| 📦 Order | Amazon, Apple, Best Buy, Walmart, Target |

Within each category, badges are sorted by most recently updated first.

## Staleness Indicator

Each badge displays a staleness indicator showing how long since its newest email was sent (the email's date, not when it was synced, so re-synced old mail doesn't look new):

- **⏱️ Xm** — Minutes since last update
- **⏱️ Xh** — Hours since last update
- **⏱️ Xd** — Days since last update

Hover over the indicator (or long-press on mobile/app) to see the exact date and time of the last update. The tooltip respects your 24-hour time preference from [Settings → General](/frontend/html/settings.html#general) (e.g., "May 28, 2026 14:30" vs "May 28, 2026 2:30 PM").

When a badge hasn't been updated in more than 7 days, the staleness indicator turns a warning color to signal potentially outdated information. Consider using the Refresh button to check for new emails that might update it.

## Dismissing Badges

Click the ✕ button on any badge card to dismiss it. Dismissed badges:

- Are removed from the active section immediately
- Appear in the Complete section (within your configured window) with a visual indicator showing they were manually dismissed
- Cannot be "un-dismissed" — if a new email arrives referencing the same code, a fresh badge will be created

Dismissal works on all platforms (web desktop, web mobile, and Android app).

## Refresh

The sidebar contains a **🔄 Refresh** button that:

1. Triggers an email check across all configured accounts (same as [Settings → Email](/frontend/html/settings.html#email) auto-check)
2. Waits for the check to complete
3. Re-fetches all badge data from the server
4. Re-renders the page with any new or updated badges

A spinner displays while the refresh is in progress.

## Complete Section

Below the active badges, the **Complete** section shows every finished badge of every kind: delivered packages, flights, stays, rentals, events and reservations whose date has passed, items whose newest email is more than 30 days old (undelivered packages, orders, undated reservations), and badges you dismissed. Like the categories, it is hidden when empty. The **Show Complete From Last** dropdown in the sidebar controls how far back this section looks. It takes effect as soon as you pick an option (no Apply button):

- **1 day** — Only badges completed in the last 24 hours
- **3 days** (default) — Badges completed in the last 3 days
- **1 week** — Last 7 days
- **1 month** — Last 30 days
- **1 year** — Last 365 days
- **All** — Every completed badge ever

Your selection is saved to [Settings](/frontend/html/settings.html) and persists across sessions and devices.

## Automatic Completion

Badges move from their category to the **Complete** section when their item is finished. Nothing is hidden outright; the Complete section's time window decides how far back finished badges are shown.

- **Flights, hotels, rentals, events, restaurants, rides** — Complete when the date of the thing passes. That date is the latest date mentioned in the email (check-out, return flight, event day), not the email's date, so a reservation made in May for July stays active until the July date
- **Packages** — Complete when a later email contains delivery keywords ("delivered", "delivery complete", "has been delivered"); future or negated wording such as "will be delivered" or "not delivered" is ignored
- **Anything without a date** (undelivered packages, orders, reservations whose email has no date) — Complete 30 days after its newest email

Old re-synced emails whose date is already more than 30 days past never create a badge.

Date-based completion runs on a background schedule (same interval as weather updates). You don't need to have the page open for completion to happen.

## Android App — Offline Behavior

The Android app includes a native Badges screen with full offline support:

- **Online** — Badge data is fetched from the server and cached locally in the app's database
- **Offline** — Cached badge data is displayed with a subtle "📡 Offline — showing cached data" banner
- **Dismiss while offline** — The dismiss action updates the local cache immediately (optimistic update) and queues the server request. When connectivity returns, the dismiss is sent to the server automatically
- **Auto-refresh on reconnect** — When the device comes back online, badge data is automatically refreshed from the server

The staleness indicator on the app uses long-press (instead of hover) to show the exact datetime tooltip, respecting your 24-hour time setting.

---

**See also:** [Email](/frontend/html/help.html#email) · [Settings → Badges](/frontend/html/settings.html#badges) · [Settings → Email](/frontend/html/settings.html#email) · [Mobile Sync](/frontend/html/help.html#mobile-sync)
