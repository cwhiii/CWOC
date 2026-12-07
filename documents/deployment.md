# CWOC Deployment Guide

How to build the Android app and push server updates. Both scripts live in the project root's `android/` folder and the repo root respectively.

---

## 1. Building the Android App

The build tool is **`android/build-apk.sh`**. It performs a **full clean build** (`./gradlew clean assembleDebug`) every run and captures all output to `android/build-output.txt`.

### Run it

```bash
cd "/home/cwhiii/Sync/vault/Secondary Data/Development/CWOC/android"
bash build-apk.sh
```

- Takes several minutes (clean build compiles everything from scratch).
- It auto-locates the Android SDK (`~/Android/Sdk`) and Gradle if env vars aren't set.
- It generates the Gradle wrapper if `gradlew` is missing.

### Check the result

- Full log: `android/build-output.txt`
- Success: `BUILD SUCCESSFUL` near the bottom.
- Failure: look for lines starting with `e: file://` — those are the Kotlin compile errors with file/line references.

### The built APK

```
/home/cwhiii/Sync/vault/Secondary Data/Development/CWOC/android/app/build/outputs/apk/debug/app-debug.apk
```

### Install on the phone

Install **over the existing app** (update in place — never uninstall). Transfer the APK to the phone (or fetch it from the sync'd folder) and open it; Android will prompt to update.

> Use a **clean build** (which this script always does) whenever Room DAOs, entities, or Hilt-annotated classes change. The script handles this automatically.

---

## 2. Pushing a Server Update

The deploy tool is **`cwoc-push.sh`** in the repo root. It rsyncs `src/`, `documents/`, and `install/` to the server (`root@192.168.1.111:/app`), then restarts the `cwoc` service with an upgrade-page swap, bytecode-cache clear, and companion-service checks (Tailscale, ntfy, Nginx, Restic).

### Run it

```bash
cd "/home/cwhiii/Sync/vault/Secondary Data/Development/CWOC"
bash cwoc-push.sh
```

You'll be prompted for the SSH password **once** (it uses SSH ControlMaster multiplexing — subsequent SSH/rsync calls in the run reuse the connection).

### Options

| Flag | What it does |
|------|--------------|
| (none) | Push files + restart service |
| `-v` | Verbose — list copied files, show recent logs after restart |
| `--follow` | Push + restart + live-tail the service log (Ctrl+C to stop) |
| `--no-restart` | Push files only, skip the service restart |
| `-h` | Help |

### What it does, in order

1. Rsync `src/`, `documents/`, `install/` → `/app` (excludes `__pycache__`, `.DS_Store`, `*.pyc`)
2. Ensure `cryptography` package in the server venv
3. Enable the upgrade page (users see a friendly message instead of 502 during restart)
4. Clear Python bytecode cache
5. Stop old process (force-kill if graceful stop times out)
6. Start new process (with one automatic retry + journal dump on failure)
7. Restore the normal 502 page
8. Check companion services (Tailscale, ntfy, Nginx, Restic)
9. Print the deployed version (reads `/app/src/VERSION`)

### After the push

The script prints the deployed version — verify it matches the `src/VERSION` you intended to ship. If it reports **DEPLOY FAILED**, the code arrived but the service crashed; the journalctl output in the log shows the error.

---

## 3. Deploying Both (server + app changes)

1. Push the server first: `bash cwoc-push.sh`
2. Build the app: `bash android/build-apk.sh`
3. Install the fresh APK over the existing app on the phone.

---

## Quick Reference

| Task | Command |
|------|---------|
| Build app (clean) | `cd android && bash build-apk.sh` |
| APK output | `android/app/build/outputs/apk/debug/app-debug.apk` |
| Build log | `android/build-output.txt` |
| Push server | `bash cwoc-push.sh` (repo root) |
| Watch server logs live | `bash cwoc-push.sh --follow` |
| Pull client/server logs | `bash fetch-logs.sh` (repo root) |
