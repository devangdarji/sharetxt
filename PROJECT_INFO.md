# Sharenote — Project Info

## Firebase Project
- **Project Name:** `sharenote`
- **Project ID:** `sharenotedevapp`
- **Project Number:** `670205788098`
- **Plan:** Spark (No-cost / $0/month)
- **Hosting URL:** https://sharetxt.web.app (site: `sharetxt`)

## Registered Apps
### Web App (`sharenotedevapp`)
- **App ID:** `1:670205788098:web:7f1f0c7bbef96de9a7205b`
- **Auth Domain:** `sharenotedevapp.firebaseapp.com`
- **Config File:** [firebase-config.js](web/public/firebase-config.js)

### Android App
- **Recommended Package Name:** `com.sharenote.app`
- **Config:** Add Android app in Firebase Console -> download `google-services.json` -> store its contents in GitHub Secret `GOOGLE_SERVICES_JSON` (do not commit to Git).

## Firestore Setup Checklist
1. **Build -> Firestore Database -> Create database** (Production mode, nearest region).
2. Publish Firestore Security Rules:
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
3. Pick a random secret `WORKSPACE_ID` (e.g., UUID) and add it to GitHub Secret `WORKSPACE_ID` for the Android APK build, and enter it once in the web UI.
