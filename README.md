# Sharetxt

A lightweight, fast, two-way synced text & link sharing app across **Web** and **Android** — built with zero bloated frameworks and backed by **Firebase Firestore**.

Share any text or URL silently from Android's Share Sheet without leaving the app you're using, and view, edit, or organize your notes live from any browser.

---

## Key Features

### Android App (Native Kotlin — Ultra-Lightweight)
- **Silent Share Sheet Capture:** Appears in Android's native Share menu (`text/plain`). Sharing text or a link queues it in the background, shows a quick confirmation toast, and closes immediately without interrupting your current app.
- **Zero-Bloat Native Build:** Written with pure built-in Android SDK Views, `HttpURLConnection`, `org.json`, and `JobScheduler` (no Jetpack Compose, WorkManager, or heavy Firebase SDK dependencies), resulting in a tiny minified APK and minimal RAM/battery footprint.
- **Offline Queue & Auto-Sync:** Notes saved offline are queued locally on the device and automatically uploaded via `JobScheduler` once internet connectivity returns.
- **Direct App-Opening Links:** Tapping URLs inside notes attempts to open installed native apps first (`FLAG_ACTIVITY_REQUIRE_NON_BROWSER` on Android 11+) before falling back to the browser.
- **Theme Engine Support:** Supports **System (Material You dynamic colors on Android 12+)**, **AMOLED Black**, **Dark**, and **Light** modes, plus an understated adaptive monochrome launcher icon.
- **Scrollable Composer & Smart UX:** Composer scrolls away naturally with a quick **Add note** header button when scrolled down, collapsible long notes (**View more** / **Show less**), optional note titles, inline editing, numbered list auto-continuation, copy, 2-step delete, and a **Lock** button to clear the saved access code.

### Web App (Vanilla HTML + CSS + JS)
- **Zero Build Step:** Pure `HTML`, `CSS`, and modular `JavaScript` loading the Firebase Web SDK directly from CDN — no `npm` or bundler required.
- **Real-Time Sync:** Uses Firestore `onSnapshot` listeners so new shares from mobile appear immediately without refreshing.
- **Zero Browser Residue:** Access codes and notes are kept strictly in tab memory — closing or refreshing the tab clears everything from memory and DevTools (`localStorage` stores only the selected UI theme).
- **Rich Everyday Utilities:** Optional note titles, inline editing, live search/filter, numbered list formatting (`1. List` helper + Enter auto-continuation), collapsible long notes, floating **↑ Add Note** scroll-to-top button, and **Light / Dark / AMOLED** theme toggle.

---

## Tech Stack

| Layer | Technology |
| :--- | :--- |
| **Web Frontend** | Vanilla HTML5, CSS3, ES Modules JavaScript |
| **Web Hosting** | Firebase Hosting (Static) |
| **Android App** | Kotlin, Native Android Views, `JobScheduler`, `HttpURLConnection` |
| **Database & Sync** | Cloud Firestore (Web Modular SDK + Firestore REST API v1 on Android) |
| **CI / APK Build** | GitHub Actions (`JDK 17` + `Gradle 8.11.1`, R8 minification & resource shrinking) |

---

## How It Works

```text
  Android Share Sheet ──► Local Pending Queue ──► JobScheduler ──► Firestore REST API
         (instant exit)      (offline-safe)          (background)         │
                                                                          ▼
  Web Browser (Tab) ◄────────── Real-Time onSnapshot ◄───────── Cloud Firestore
   (in-memory code)                                        workspaces/{code}/notes
```

1. **Access-Code-as-Workspace:** Notes are stored under `workspaces/{accessCode}/notes/{noteId}`. No login or account registration is required; entering the same code on Web and Android syncs the same space, while a different code opens an isolated space.
2. **Firestore Security Rules:** Collection listing on `workspaces` is disabled (`allow list: if false;`) so workspaces cannot be enumerated.
3. **Two-Client Sync:**
   - **Web** maintains a live `onSnapshot` stream while unlocked and displays honest sync status (`Synced`, `Syncing...`, `Offline`).
   - **Android** writes via Firestore REST `:commit` (with server `REQUEST_TIME`), updates via `PATCH` (`updateMask`), queries latest notes via `:runQuery`, and flushes any offline shares automatically when connectivity returns.

---

## Project Structure

```text
├── .github/workflows/build-apk.yml   # Cloud build workflow producing minified APK artifact
├── firebase.json                     # Firebase Hosting & cache header configuration
├── web/public/                       # Static web app (HTML, CSS, JS, Firebase config)
└── android/                          # Native Kotlin Android project
    └── app/src/main/
        ├── AndroidManifest.xml
        ├── java/com/sharenote/app/
        │   ├── MainActivity.kt       # Native UI, unlock gate, editor, links, themes
        │   ├── ShareActivity.kt      # Transparent Share Sheet receiver
        │   ├── SaveNoteJobService.kt # JobScheduler background uploader
        │   ├── NoteRepository.kt     # Firestore REST client & offline pending queue
        │   └── ThemeEngine.kt        # Material You / AMOLED / Dark / Light palettes
        └── res/                      # Adaptive monochrome icon, colors, shrink keep rules
```

---

## Self-Hosting Setup

1. **Create a Firebase Project** and enable **Cloud Firestore** + **Firebase Hosting**.
2. **Publish Firestore Rules:**
   ```js
   rules_version = '2';
   service cloud.firestore {
     match /databases/{database}/documents {
       match /workspaces/{workspaceId}/notes/{noteId} {
         allow read, write: if true;
       }
       match /workspaces/{workspaceId} {
         allow list: if false;
       }
     }
   }
   ```
3. **Configure Your Own Credentials:**
   - Update `.firebaserc` and `firebase.json` with your Firebase project ID and hosting site name.
   - Put your own Web SDK config into `web/public/firebase-config.js`.
   - Put your Firebase project ID and Web API key into `android/app/src/main/java/com/sharenote/app/NoteRepository.kt`.
4. **Deploy Web & Build APK:**
   - Deploy static web files with `npx firebase-tools deploy --only hosting`.
   - Push to GitHub to trigger `.github/workflows/build-apk.yml` and download the built APK from the **Actions** tab.
