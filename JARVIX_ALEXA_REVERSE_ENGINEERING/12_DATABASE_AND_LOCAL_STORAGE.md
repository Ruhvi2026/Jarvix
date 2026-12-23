# 12 — Database & Local Storage Analysis

## 1. Local Persistence Technologies (`VERIFIED`)

| Storage Layer | Technology / Library | Evidence in APK |
| :--- | :--- | :--- |
| **Encrypted Relational DB** | **SQLCipher** (`net.zetetic.database.sqlcipher.*` + `libsqlcipher.so`, 5.53 MB) | `SQLCipherMigrationHook`, `libsqlcipher.so` (`ev_2c6eb462...`) |
| **Structured Android DB** | **AndroidX Room** (`androidx.room.*` — 253 DEX classes) | `MultiInstanceInvalidationService` in `AndroidManifest.xml` (cross-process DB invalidation!) |
| **Typed Key-Value / Proto Store** | **Jetpack DataStore** (`androidx.datastore.*` — 732 classes + `libdatastore_shared_counter.so`) | `PreferenceDataStore`, `SharedPreferencesMigrationKt`, `PreferencesProto` |
| **Legacy Key-Value Store** | Android `SharedPreferences` | `rn_dev_preferences.xml`, `alexa_settings_preferences_uvr_available.xml` |
| **Media & HTTP Caching** | ExoPlayer / Fresco / OkHttp caches & FileProviders | `AudioContentCacheSizeMB` in `default_config.json`, 8 `FileProvider` declarations |

---

## 2. Multi-Process Data Sharing via ContentProviders (`VERIFIED`: 34 Providers)

Because Alexa runs across 6+ processes (`:alexa`, `:alexa_authservice`, `:feature`, `:alexa_accessory_nls`, etc.), it uses **AndroidX Room `MultiInstanceInvalidationService`**, **`libdatastore_shared_counter.so`** (multi-process DataStore synchronization), and **ContentProviders** to share state safely:

- **Voice & Wake-Word State:** `WakeWordModelContentProvider`, `SpeakerVerificationProfileProvider`, `SpeakerVerificationModelContentProvider`, `UvrEnrollmentStatusProvider`, `VoiceChatContentProvider` (permission-protected `READ_VOICE_CHAT_STATE`).
- **Feature Flags & Config:** `FeatureFlagContentProvider` (`:feature` process), `TriggerContentProvider`, `ConversationsSettingsProvider`, `PreferredNavigationAppSettingContentProvider`.
- **Comms & Contacts:** `ContactsProvider`, `CallingContentProvider`, `MessagingContentProvider`.
- **Identity & SSO:** `CrossAppContextProvider` (`exported="true"` for Amazon family SSO).
- **Scoped File Sharing (8 FileProviders):** `RaFileProvider`, `HhoFileProvider`, `GenericFileProvider` (x2), `RNShareFileProvider`, `RNCWebViewFileProvider`, `ImagePickerProvider`, `FileSystemFileProvider`.

---

## 3. Cloud Backup & Extraction Policy (`VERIFIED`)

- `AndroidManifest.xml` explicitly sets **`android:allowBackup="false"`**, preventing unencrypted Android Auto Backup from extracting SQLCipher keys, MAP auth state, voice profile metadata, or cached conversations to cloud backups.
- **Unknowns (`UNKNOWN`):** Exact Room `@Entity` table schemas, SQLCipher key-derivation/Keystore wrapping details, and specific DataStore proto definitions were not decompiled without JADX.
