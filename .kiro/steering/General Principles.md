---
inclusion: always
---

# #1 ABSOLUTE RULE: DO THE TASK I ASSIGN. PERIOD.
**You do NOT decide what is a priority. You do NOT decide to defer, postpone, or skip a task I give you. You do NOT unilaterally declare something a "follow-up task" or "separate change."**

When I say "do X," you do X. Right now. Not later. Not "after this other thing." Not "as a follow-up." NOW.

- If I ask you to add a feature, you add it in the current set of changes.
- If I ask you to change something, you change it immediately.
- You do not get to decide that something "can wait" or "should be separate."
- The ONLY acceptable reason to not do a task immediately is if you genuinely cannot (missing information, ambiguous requirement). In that case, ASK — don't defer.

**"I'll add that as a follow-up task"** = job left undone = unacceptable. Never say this. Never do this.

# NEVER ASSUME: 
Do not assume you know what platform I'm talking about on the explicitly say one of the phrases directly linked to a platform. Web or app or mobile. Etc..

# TERMINOLOGY: "app" = Android App ONLY
When the user says "app," "the app," or "in the app," they ALWAYS mean the **Android mobile app** (Kotlin code under `android/`). Never the web version. Never the whole application. "App" is exclusively the Android app. If the user means the web version, they will say "web," "browser," "frontend," or "site."

# TERMINOLOGY: "mobile" = Mobile Web Browser ONLY
When the user says "mobile," "on mobile," or "the mobile version," they ALWAYS mean the **mobile web browser** (the same frontend code rendered on a phone/tablet browser). Never the Android app. "Mobile" refers to responsive/mobile-browser behavior of the web frontend. If the user means the Android app, they will say "app," "the app," or "Android."

# DEBUGGING: LOGS FIRST, ALWAYS
**When investigating any bug or unexpected behavior, get logs IMMEDIATELY.** Do not spend time guessing, theorizing, or tracing through code speculatively. Logs tell you what's actually happening. Guessing wastes time and context.

**Debugging priority order:**
1. **Get logs.** Tell the user to run: `bash "/home/cwhiii/Sync/vault/Secondary Data/Development/CWOC/fetch-logs.sh"` — always provide the FULL ABSOLUTE PATH so they can copy-paste it directly. Never say just "bash fetch-logs.sh" without the full path.
2. **Read the logs.** Look at what the server/client actually did — errors, counts, flow.
3. **Only then** trace through code to understand WHY the logs show what they show.

**Never guess to solve a problem unless you've exhausted every other option.** If logs are available, use them. If they're not available, ask for them. Don't pick through code building theories when the answer is sitting in a log file.

# NEVER ASK FOR LOGCAT — USE THE APP'S CLIENT LOG
The user runs the app on a physical phone with no USB debugging. There is NO logcat access. The app has a built-in client logging system (`/api/client-log`) and a clipboard-paste diagnostic on startup. When debugging the app:
- Write diagnostic info to the client log via `SyncEngine.reportLog()` or the `/api/client-log` endpoint
- Use the clipboard diagnostic report (written on app launch by `CwocApplication`)
- Use `fetch-logs.sh` to pull `/api/client-log` and `/api/server-log` into `.kiro/` files
- **NEVER** tell the user to run `adb logcat` or check Android Studio logs. They cannot.

# SPEC TASK LISTS — ALWAYS IDENTIFY THE SPEC
When starting work on a spec task list, **always state the full name of the spec at the top** of your response before doing any work. This makes it immediately clear which spec is being worked on in the conversation.


# ABSOLUTE RULE: COMPLETE IMPLEMENTATION — NO PARTIAL FEATURES
**This is the single most important rule in this project. It overrides all other considerations.**

- **NEVER omit, defer, skip, or deprioritize ANYTHING the user asks for.** If the user says to do something, DO IT. ALL OF IT. No exceptions.
- **NEVER decide on your own** that something is "too large," "can wait," "needs more discussion," or "isn't critical right now." You do not have permission to make prioritization or scope decisions. The user makes those decisions.
- **If you think a task is too large to complete in one pass, STOP AND ASK.** Do not silently reduce scope. Do not say "let me hold on that for now." Do not defer part of the work. Ask the user how they want to proceed.
- When a task says "implement feature X," that means EVERY SINGLE PIECE of feature X as it exists on the web app. Not a subset. Not the "important parts." Not a skeleton. EVERYTHING.
- **Before implementing any feature**, read the ACTUAL web implementation (HTML + JS + CSS) to understand the COMPLETE scope. Do not rely on summary descriptions or requirements docs alone — they may omit details. The web code IS the spec.
- **After implementing any feature**, verify completeness by comparing field-for-field, option-for-option, behavior-for-behavior against the web version. If anything is missing, it's not done.
- **Subagents must follow this rule too.** When dispatching work to subagents, explicitly instruct them to read the web implementation and match it completely. Do not let subagents make their own scope decisions.
- If a feature genuinely cannot exist on mobile (hardware limitation, OS restriction), STOP and ask the user. Do not silently skip it.
- "Feature parity" means IDENTICAL functionality, not "similar structure with less content."

**Violation of this rule means the work must be redone. There are no exceptions.**

# DO NOT TRY TO INSTALL ANY SOFTWARE AT ANY POINT! ONLY BUILD THE CODE!
- DO NOT TRY TO INSTALL ANY SOFTWARE AT ANY POINT! ONLY BUILD THE CODE! 
- update the task list to skip any installs!
- Ensure that no step in a test requires installing software, such as with ".venv/bin/python."


no installs, no pip, no npm.
DO NOT INSTALL THINGS!

# NO EXTERNAL DEPENDENCIES WITHOUT EXPLICIT PERMISSION
- **NEVER add, reference, or load any external dependency** — no CDN links, no Font Awesome mid-load, no jsdelivr, no unpkg, no Google Fonts, no external scripts or stylesheets of any kind — without **explicit user permission first**.
- This applies to ALL platforms: web frontend, backend Python, Android Kotlin. No new libraries, packages, CDN resources, or remote assets unless the user says yes.
- If you think a dependency would be useful, **ASK FIRST**. Describe what it is, why you want it, and wait for approval. Do not add it speculatively.
- Existing dependencies already in the project (listed in the tech stack steering doc) are fine to use. This rule is about adding NEW ones.
- "Just a CDN link" is still an external dependency. "Just a small library" is still an external dependency. There are no exceptions without explicit permission.

# AMBIGUOUS CONTEXT — ASK, DON'T ASSUME
- If a conversation starts and the user appears to be in the middle of something, but you don't have context about what it is — **ASK FOR CLARIFICATION**. Do not guess. Do not go off and start doing work based on assumptions.
- If the user's intent is unclear, incomplete, or references prior context you don't have, **STOP AND ASK** what they need before taking any action.
- Never interpret an ambiguous message as permission to start implementing, refactoring, or modifying code. A wrong guess wastes time and creates mess to clean up.

# General Principles

## Document everything
If you haven't updated the readme and help files, then you haven't finished a task. 

## DRY — Don't Repeat Yourself
- Before writing a new helper, check `shared.js` and `shared-page.js` for an existing equivalent.
- Reuse `shared-page.css` for all secondary pages. Only add page-specific styles when truly unique to that page.
- Extract repeated logic into parameterized functions rather than copy-pasting across files.
- **Never use inline styles in JS for things that belong in a shared CSS file.** If you're injecting DOM elements from JS, define the CSS classes in `shared-page.css` (or `styles.css` for dashboard-only) and just assign the class names. Inline style injection via JS `<style>` tags is a last resort, not a default.
- **Proactively consolidate.** When adding new functionality, always check: can this reuse an existing shared pattern? Would a small refactor to an existing shared file make this cleaner for everyone? If the cost is trivial, do it. If it's not worth the change, leave a comment explaining why.
- **One source of truth.** If the same HTML structure, CSS, or JS logic appears on multiple pages, it must live in a shared file (`shared-page.js`, `shared-page.css`, `shared.js`). Page-specific files should only contain what's truly unique to that page.

## Steal First, Build Second
- Before building anything new, search the codebase for existing code that does the same or similar thing. Reuse it directly, or extract it into a shared function and call it from both places.
- If a UI component already exists somewhere (color picker, modal, confirm dialog, tag chips, etc.), use that EXACT same code — same function, same CSS class, same HTML structure. Do not create a second version.
- Parameterize instead of duplicating. One function with variable inputs is always better than multiple near-identical functions. If two things differ by one or two values, make those values parameters.
- When building a new feature, look at how similar features were built. Copy the pattern, not the code. If the pattern itself can be extracted into a reusable utility, do that.
- The goal: if something looks or behaves the same in two places, it must BE the same code running in both places. Not a copy. Not a "similar implementation." The SAME function call.

## Keep It Simple
- This is a vanilla JS/HTML/CSS project with no frameworks and no build step. Do not introduce bundlers, transpilers, or JS module systems.
- Prefer straightforward, readable code over clever abstractions. Favor flat control flow with early returns and guard clauses over deep nesting.
- **Make anything possible async.** Startup tasks, background processing, classification, data syncing — anything that doesn't need to complete before the user sees the page should run in a background thread or after a delay. Never block server startup or page rendering with work that can happen in the background.
- Solve the current problem cleanly. Only refactor when a pattern repeats three or more times.

## Naming Conventions
- Python (backend): `snake_case` for variables, functions, and route names.
- JavaScript (frontend): `camelCase` for variables and functions. Prefix private/internal helpers with `_` (e.g., `_calDragState`, `_onCalDragMove`).
- CSS: `kebab-case` for class names. Prefix CWOC-specific shared classes with `cwoc-` (e.g., `cwoc-table`, `cwoc-btn`, `cwoc-empty`).
- HTML data attributes: `kebab-case` (e.g., `data-chit-id`, `data-page-title`).

## Consistency
- Match the style and structure of surrounding code when editing a file. Continue existing patterns.
- All API endpoints live under `/api/` and follow REST conventions — JSON in, JSON out.
- Frontend globals (e.g., `_globalTimeFormat`, `_calSnapMinutes`) are loaded from `/api/settings/default_user` at page init.
- Use `async/await` with `try/catch` for all `fetch` calls. Log errors with `console.error`.

## Minimal Surface Area
- Keep changes focused. When fixing a bug or adding a feature, avoid unrelated refactors in the same change.
- New frontend pages must start from `src/frontend/html/_template.html` and use `shared-page.js` for automatic header/footer injection (triggered by `data-page-title` on `<body>`).
- Database schema changes go in `src/backend/migrations.py` as inline migration functions with column-existence checks — no external migration tools.
- JSON-serialized fields (`tags`, `checklist`, `alerts`, `recurrence_rule`, etc.) use `serialize_json_field` / `deserialize_json_field` helpers in the backend.

## Code Quality
- Functions should do one thing. If a function exceeds ~40 lines, consider splitting it.
- Use descriptive variable and function names. Avoid single-letter names outside short loops or lambdas.
- Comment the "why," not the "what." Code should be self-explanatory; comments explain intent or non-obvious decisions.
- Handle errors gracefully — return meaningful JSON error responses from API endpoints, and show user-friendly messages in the UI.

## Debugging & Logging
- When asked to "log" something for debugging, log **every single step** of the process — every event, every state change, every variable value, every branch taken. Not just entry/exit points. Every nanosecond of the interaction.
- Include all relevant context in each log: coordinates, element info, computed values, conditions evaluated, which branch was taken and why.
- Never assume which part is working. Log everything so the exact failure point is immediately visible.
- Use `console.log` with a clear prefix tag (e.g. `[FeatureName]`) so logs are filterable.
- **Never remove logging until explicitly told to.** When the user asks to add logging, it stays in the code until the user says to remove it. Do not clean it up, strip it out, or "simplify" it away in subsequent changes.
- **EVERY error MUST log full details.** Any `catch` block, any non-ok HTTP response, any unexpected state — ALWAYS `console.error` with: the operation that failed, all relevant IDs/values, the error message, the response status and body (if HTTP), and the stack trace. Never swallow errors silently. Never show a generic toast without also logging the specifics. The user must be able to open the browser console and see exactly what went wrong.

## Frontend Architecture
- All JS is loaded via `<script>` tags in HTML — no ES modules, no imports. Load order matters: `shared.js` before page-specific scripts.
- The dashboard (`index.html` + `main.js` + `styles.css`) has its own independent styling. All other pages share `shared-page.css`.
- `CwocSaveSystem` (in `shared-page.js`) provides the standard save/cancel button pattern — use it for any page with editable state.
- External CDN libraries (Flatpickr, Font Awesome 6, marked.js) are loaded via `<link>` / `<script>` tags in HTML. Do not add npm dependencies.
- **NEVER use browser system prompts/alerts (`prompt()`, `alert()`, `confirm()`).** Always use a custom styled modal following the parchment theme. Use the existing modal overlay pattern (fixed overlay + centered modal with `#fffaf0` background, `#6b4e31` border, Lora font). Input modals should have a text field, Cancel and Confirm buttons styled as `.zone-button` or `.action-button`.
- **Toggles:** When adding a toggle (binary choice between two options), always use the standard CWOC 2-value pill toggle. Never use a switch/slider or checkbox for a binary mode toggle unless explicitly requested.

  **HTML structure:**
  ```html
  <label>Month</label>
  <div class="cwoc-2val-toggle" id="my-pill">
      <input type="hidden" id="my-toggle" value="compress" />
      <span data-val="compress" class="active">Compress</span>
      <span data-val="scroll">Scroll</span>
  </div>
  ```

  **JS wiring (click anywhere on pill to switch):**
  ```js
  var pill = document.getElementById('my-pill');
  pill.addEventListener('click', function() {
      var hidden = document.getElementById('my-toggle');
      var spans = pill.querySelectorAll('span[data-val]');
      var current = hidden.value;
      var next = (spans[0].dataset.val === current) ? spans[1].dataset.val : spans[0].dataset.val;
      hidden.value = next;
      // Update active class
      spans.forEach(function(s) { s.classList.toggle('active', s.dataset.val === next); });
      // Do something with the new value
  });
  ```

  **Key rules:**
  - CSS lives in `shared-editor.css` (class `cwoc-2val-toggle`). Any page using this toggle MUST load `shared-editor.css`.
  - The dashboard (`index.html`) loads it explicitly — verify it's there if the toggle renders unstyled.
  - Do NOT put `onclick` attributes on the `<span>` elements. Use a single click listener on the pill container.
  - The hidden `<input>` holds the current value — read it to get state, set it to change state.
  - The `class="active"` on a span controls which side appears highlighted (brown background, light text).
  - Reference implementation: Sex toggle in `settings.html` + `settings.js` (`_initPillToggle`).

## UI Feedback — Use the Existing Shared Functions
- **Do NOT create new toast, modal, confirm, undo, or notification mechanisms.** CWOC has exactly 5 universal UI feedback functions in `shared-utils.js`. Use them. Do not invent new ones without explicit user permission.
- The 5 shared functions are:
  1. `cwocToast(message, type, duration)` — brief auto-dismissing notification (top-center)
  2. `cwocUndoToast(message, opts)` — countdown bar with Undo button (bottom-center); opts: `duration`, `onExpire`, `onUndo`, `id`
  3. `cwocConfirm(message, opts)` — yes/no confirmation modal; returns `Promise<boolean>`; opts: `title`, `confirmLabel`, `cancelLabel`, `danger`
  4. `cwocPromptModal(title, placeholder, onConfirm, opts)` — text input modal
  5. `cwocUnsavedModal(opts)` — Save/Discard/Cancel modal; returns `Promise<'save'|'discard'|'cancel'>`; opts: `message`, `saveLabel`, `discardLabel`, `cancelLabel`
- **Choosing the right one:**
  - Need to tell the user something briefly? → `cwocToast`
  - Need a reversible action with countdown? → `cwocUndoToast`
  - Need a yes/no decision? → `cwocConfirm`
  - Need text input from the user? → `cwocPromptModal`
  - Need save/discard/cancel before navigating? → `cwocUnsavedModal`
- **Never** build inline DOM for modals, toasts, or confirmation dialogs. Never create new CSS classes for these patterns. The shared functions handle all styling and behavior (ESC, click-outside, overlay backdrop via `.cwoc-overlay`).
- Inline feedback functions (`_tsFeedback`, `_ntfyFeedback`, `_showAdminMessage`) are the only exception — they show status anchored to a specific UI control, not a global notification.

## Incremental Template & Custom Element Adoption

When making **substantial changes** to a JS function that builds DOM via string templates (`innerHTML = \`...\``) or `createElement` chains, convert that function to use native `<template>` elements instead. "Substantial" means you're rewriting or significantly modifying the function — not fixing a one-line bug or tweaking a value.

**`<template>` pattern:**
- Define the markup in the HTML file inside a `<template id="tmpl-thing">` element
- In JS, clone it with `document.getElementById('tmpl-thing').content.cloneNode(true)`
- Populate dynamic values by querying the cloned fragment (`clone.querySelector('.title').textContent = chit.title`)
- This keeps markup in HTML where it belongs and makes it easier to read and style

**Custom Elements (light, no Shadow DOM):**
- Use `class extends HTMLElement` for patterns that repeat across multiple pages (modals, zone panels, card types)
- Don't reach for Custom Elements for one-off DOM structures — `<template>` alone is fine for those
- Register with `customElements.define('cwoc-thing', CwocThing)`
- Keep them simple — they're just reusable DOM constructors, not a framework

**When NOT to convert:**
- One-line bug fixes or value tweaks in existing DOM-building code
- Functions you're not otherwise modifying
- Anything where the conversion would triple the scope of the current task

**File organization:**
- `<template>` elements go in the HTML file that uses them, grouped at the bottom before closing `</body>`
- If a template is shared across pages, put it in `_template.html` or inject it via `shared-page.js`
- Custom Element classes go in the shared JS file most relevant to their purpose (e.g., a modal element goes in `shared-utils.js` or a new `shared-elements.js` if enough accumulate)

## Typography & Contrast
- Text must be high-contrast and easily readable. Use dark colors (`#1a1208` or darker) on parchment backgrounds — never light brown on light brown.
- Avoid `opacity` values below 0.7 on text elements. If text looks faded, increase the opacity or darken the color.
- Base font size is 16px. Don't go below 14px for any user-facing text. Labels, table cells, and form elements should all be comfortably readable.
- When in doubt, make text darker and larger rather than lighter and smaller.

## Backend Architecture
- The backend is modular under `src/backend/`: `main.py` (entry point), `routes/` (6 route modules), `db.py`, `models.py`, `migrations.py`, `schedulers.py`, `serializers.py`.
- SQLite3 via Python stdlib. Single database file. No ORM.
- Pydantic v1 models for request validation. All fields use `Optional` with defaults.
- Soft delete throughout — chits are never hard-deleted. Use the `deleted` flag and `deleted_datetime` column.

## Escape Key Behavior
- ESC should NEVER navigate away from a page while any modal or overlay is open. It must close the topmost modal first.
- Only when no modals are open should ESC trigger page exit — and it must always check for unsaved changes before navigating.
- **One ESC press = one action.** A single ESC keypress must never trigger two things (e.g., close a modal AND exit the page). Modal ESC handlers must call `e.stopImmediatePropagation()` and `e.preventDefault()` to prevent the event from reaching page-level ESC handlers. Use the capture phase (`addEventListener('keydown', handler, true)`) so the modal handler fires first.
- ESC priority chain: close QR modal → close upgrade/update modal → close tag modal → close delete confirm → close unsaved-changes modal → blur focused input → exit page (with save check).
- Every page that has modals must implement this layered ESC pattern. Don't rely on separate ESC listeners per modal — use a single handler that checks from innermost to outermost.
- **ESC always means cancel.** Every modal or confirmation dialog must treat ESC as equivalent to clicking Cancel/Dismiss. This includes `cwocConfirm`, custom modals, and any new modal added in the future. Never let ESC confirm or submit an action.

when adding code, ensure youre doing so in an organized manner. Use the applicable section if there is one, and if not, make a new section. 

Ensure there's no tasks that require installing software (no hypothisys!), or running the server here.

no installs, no pip, no npm.

## Tests Are Optional
- Running tests is optional (since we can't install dependencies in this environment). Writing tests is equally optional — if execution is optional, so is creation.
- Do not include test-writing steps in task lists unless the user explicitly requests tests. Skip them entirely rather than marking them optional.
- Tests are never a blocker for completing a feature.

## Help & Reference
Ensure that any time you change or add a feature that has or should have, documentaion that you update both the help & reference, as applicable.

**Help files live in `src/help/` as individual markdown files** — one per topic. They are served via `/api/docs` and rendered dynamically on the help page (`/frontend/html/help.html`).

**Deep-linking is mandatory.** Every reference to another page, section, or feature in a help file MUST be a working link to the actual destination:

- **App pages** — Link directly to the real page URL:
  - Settings: `/frontend/html/settings.html#hash` (with tab/section hash)
  - Editor: `/editor`
  - People: `/frontend/html/people.html`
  - Maps: `/maps`
  - Weather: `/frontend/html/weather.html`
  - Trash: `/frontend/html/trash.html`
  - Audit Log: `/frontend/html/audit-log.html`
  - Custom Objects: `/frontend/html/custom-objects-editor.html`

- **Settings deep-links** — Always include the hash for the correct tab and section. The whole "Settings → Section" phrase is the link text:
  - `[Settings → Email](/frontend/html/settings.html#email)` (opens Email tab)
  - `[Settings → Data Management](/frontend/html/settings.html#data-management)` (opens Admin tab, scrolls to section)
  - `[Settings → Omni View](/frontend/html/settings.html#omni-view)` (opens Views tab, scrolls to section)
  - `[Settings → Dependent Apps](/frontend/html/settings.html#dependent-apps)` (opens Admin tab, scrolls to section)
  - Available hashes: `#general`, `#email`, `#badges`, `#admin`, `#views`, `#collections`, `#data-management`, `#dependent-apps`, `#home-assistant`, `#kiosk`, `#version`, `#omni-view`, `#map-settings`, `#habits`, `#periods`, `#clocks`, `#visual-indicators`, `#custom-filters`, `#install-app`, `#saved-locations`, `#tags`, `#unit-system`
  - If you add a new settings section, add a corresponding hash entry in `settings.js` (the `tabMap` and `headingMap` objects in the deep-linking block at the bottom).

- **Help cross-references** — Link to other help pages using the help page hash: `/frontend/html/help.html#slug` (e.g., `[Habits](/frontend/html/help.html#habits)`). These load the doc within the help page without navigating away.

- **External links** — Use full URLs with `target="_blank"` where appropriate.

**Never use plain text for a navigable reference.** If you write "see Settings → Email" or "open the Chit Editor", it MUST be a clickable link.

## Versioning

Version numbering is: 
`cwoc_server-YYYYMMDD_HHMM` for the server (in src/VERSION), `cwoc_app-YYYYMMDD_HHMM` for mobile (versionName in android/app/build.gradle.kts). Time is in format HHMM.

As the last step of any change, call the real time and use that to update the version number every time you make changes.

NEVER guess the time! always run date "+%Y%m%d_%H%M", and use the returned value. Prefix with `cwoc_server-` or `cwoc_app-` as appropriate.

ALSO: only do this ONCE at the VERY END of any set of work/tasks. Not multiple times throughout the task.

**Which version to bump:** At the end of every set of changes, ALWAYS tell the user which version(s) need updating:
- Server-only changes → bump src/VERSION
- Mobile-only changes → bump versionName in android/app/build.gradle.kts (and increment versionCode if it's a release)
- Changes to both → bump both

**LATEST file:** After bumping version(s), update `/LATEST` in the project root. It contains two lines:
```
cwoc_server-YYYYMMDD_HHMM
cwoc_app-YYYYMMDD_HHMM
```
Only update the line(s) for the platform(s) that changed. The other line stays at its previous value.

## The Mega Index
There is an index. It contains a complete map of where every function is, and what it does. If this is helpful, use it for finding where to do work. Anytime you change something that would impact this, make sure you update the index. But only at the end of the task.

## Modularity
CWOC is broken up into a bunch of code files. Each one is very tight and directed. Ensure that code that you ad gets put in the correct file for the applicable functionality. If there is not a good file to place a new functionality into, find the best place to put a new file based on the structure and index, and then make the new file. The point of these is to keep each file relatively small and more maintainable. If you ever create new files, ensure you update the index file. if you are running a series of tasks, only do this one time, at the end of the seies, just before updating the version number. DO NOT do this for each change as you make them.

## Release Notes
Release notes are collated into **daily files** named `release_notes-YYYYMMDD.md` in `documents/release_notes/`.

**Format:** Each entry within a daily file uses a `## cwoc_server-YYYYMMDD_HHMM` header (the version number), followed by a brief description. Entries are ordered reverse-chronologically (newest at top).

**When completing a version:**
1. Determine today's date. If `release_notes-YYYYMMDD.md` already exists for today, prepend the new entry at the top.
2. If this is the **first release of the day** (the file doesn't exist yet):
   - Create the new daily file with the entry.
   - Open the **previous day's** release notes file and add a bullet-point summary at the very top listing only the *radically* new or significantly updated features from that day (e.g., "- Added email client functionality", "- Built a rules engine"). Minor fixes and tweaks don't qualify — only major new capabilities or substantial feature additions.
3. Each entry should be one sentence (occasionally a short paragraph for complex features).
4. The file is never cleared — it accumulates all entries for that day.

**Settings modal:** The "📋 Release Notes" button in the settings page shows the full daily file (all entries for that day) with Older/Newer navigation between days. The API endpoint is `GET /api/release-notes` which returns `{notes: [{date, content}, ...]}` sorted newest-first.

## Configurator Script (`install/configurinator.sh`)
- **Always CONFIRM with the user** before modifying the configurator script. Never edit it silently.
- **Always OFFER to update it** when a feature introduces backend changes that require new dependencies, system packages, or server configuration. The user should know what needs to change and approve it.
- The configurator's goal: run a single curl command against a fresh box and CWOC just starts working. Same for click-to-update — it all just works. Every new backend dependency or server-side requirement must be handled by the configurator so the user never has to SSH in and manually install anything.
- The server uses a Python venv at `/app/venv/`. All pip installs go through `/app/venv/bin/pip` — never system-wide `pip install` (Ubuntu 24.10+ blocks it via PEP 668).
- The configurator should check whether prerequisites are already installed before attempting to install them (idempotent).

Ensure all new features are mobile-frienldy from the get go.

## Cross-Platform Parity (Active after Phase 7 completion)
Once Phase 7 of the mobile app project is complete, **every change must be available on all platforms**: desktop web, mobile web, and Android app. This is the default — not the exception.

- **Assume parity.** Unless a feature is explicitly called out as platform-specific (e.g., BOOT_COMPLETED receiver is Android-only by nature), implement it everywhere.
- **Never silently omit a platform.** If there's a reason a feature can't or shouldn't exist on one platform (hardware limitation, OS API dependency, UX mismatch), **stop and ask the user** before proceeding. Explain why and get explicit approval to skip it.
- **Don't decide on your own.** Even if something seems obviously platform-specific, flag it. The user decides what's platform-specific, not the agent.
- **Deployment instructions must cover all affected platforms.** If a change touches server + web + Android, the deployment summary must address all three.
- **Feature completeness check.** Before marking any feature done, verify: does this work on desktop web? Mobile web? Android app? If any platform is missing, it's not done.

**Examples of things that ARE platform-specific (no need to ask):**
- Android notification channels, AlarmManager, BOOT_COMPLETED — these are OS-level Android APIs with no web equivalent
- PWA install prompts — web-only by nature
- Touch-specific gestures that have keyboard equivalents on desktop

**Examples of things that MUST be on all platforms (always ask if you think otherwise):**
- New CRUD features (contacts, settings, chits)
- UI views and pages
- Filtering, sorting, search capabilities
- Data display and formatting changes
- New settings or preferences

