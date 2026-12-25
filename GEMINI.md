### Workspace Rules & Preferences

- **Environment:** Windows OS. Use PowerShell for all scripts.
- **Workflow:**
  - **Local-First:** ALWAYS work locally (`localhost`) First by default.
  - **Deployment:** NEVER deploy to production (Netlify/Vercel) or push to GitHub unless explicitly instructed.
  - **Cloud Storage & Sync:** NEVER copy, upload, reference, or update Google Drive or OneDrive. All Google Drive and OneDrive sync is permanently discontinued.
  - **Device Updates:** ONLY update or install to the phone or connected physical device when explicitly told to do so by the user.
  - **Safety:** Always backup databases before risky migrations.
- **Aesthetics:** Prioritize "rich," "premium," and "dynamic" design (glassmorphism, animations, high-quality UI). Avoid generic/basic looks.
- **Android APK & OTA Builds:** NEVER say you cannot build an Android APK because this laptop lacks JDK/Android SDK. Build remotely on VPS `ra` (`~/youtube-build`, OpenJDK 21, `~/android-sdk`, `~/debug.keystore`) and publish to `/opt/kintracker-sync/updates/youtube/` following [OTA_RELEASE_RUNBOOK.md](docs/OTA_RELEASE_RUNBOOK.md).
- **Communication:** Be concise, helpful, and proactive. Always make links clickable.
