# Doctor Doom Android (MARK LVII — DOOM SPECIAL)

Native Kotlin + Jetpack Compose personal AI assistant built from `sonjinwoo10s-hash/DOOM-Android`, derived from upstream `ProjectJarvisTech/DOOM` (CC BY-NC 4.0, `Copyright (c) 2026 FatihMakes`).

## Current Architecture
- **UI & Theme:** Jetpack Compose + Material 3, adaptive `NavigationBar` / `NavigationRail`, HUD mask/reactor modes.
- **Local-First Command Core:** `ArabicNormalizer` + `LocalIntentClassifier` + `PlanValidator` + `PlanExecutor` execute simple Arabic (Egyptian/MSA) and English commands locally without cloud calls.
- **Cloud Planner (Complex Tasks Only):** Optional `CustomProviderClient` (HTTPS default; hardened SSRF/redirect guards; loopback HTTP allowed for local Ollama/llama.cpp) and optional Firebase AI Logic Gemini fallback.
- **Persistence & Security:** Room database with explicit `MIGRATION_1_2` (no destructive migration fallback), DataStore preferences, and Android Keystore encrypted provider API keys.
- **Accessibility & WhatsApp:** Explicit user-authorized `DoomAccessibilityService` and `WhatsAppAutomator` with accurate outcome states (`VERIFIED_SENT`, `COMPOSER_READY_USER_ACTION_REQUIRED`, `UNCERTAIN`, `FAILED`; never claims recipient delivery receipts).
- **Decoupled Voice & Wake-Word Pipeline (Option A — LiteRT + openWakeWord):**
  - **Standby:** `OpenWakeWordLiteRtEngine` + `AudioRecordFrameSource` (16 kHz mono PCM16, 80 ms chunks, VAD RMS pre-gate, multi-frame confirmation, cooldown, real TTS suppression + tail guard) using `com.google.ai.edge.litert:litert:1.4.2` (Apache 2.0, 16 KB page-size aligned).
  - **Honest `MODEL_MISSING` behavior:** Does **NOT** run Android `SpeechRecognizer` or cloud fallback in standby. Until real `.tflite` model binaries are installed, standby reports `MODEL_MISSING` and leaves the microphone off.
  - **Active Listening:** Single shared `SpeechRecognitionEngine` (used by both `DoomWakeService` and `DoomVoiceManager`), supporting Egyptian Arabic (`ar-EG`) and English (`en-US`), continuous mode until `"DOOM OFF"` / `"دوم اوف"` / `"خلاص يا دوم"`, bounded error backoff, and real `UtteranceProgressListener` TTS pause/resume.
  - **Future Holographic Avatar Contract:** `AvatarVisualPhase` (`STANDBY → WAKE_DETECTED → HOLOGRAM_APPEARS → SPEAKING_YES_SIR → ACTIVE_LISTENING → DISMISSING → STANDBY`) and `AvatarVisualBridge` are exposed on `DoomSpeechState` with zero 3D rendering or GPU overhead in standby.

## Missing Wake-Word Model Assets (Required for Real Offline Detection)
No `.tflite` model weights are bundled in this repository or APK. Place validated files in `app/src/main/assets/wakeword/` or app-private storage `files/wakeword/`:
1. `melspectrogram.tflite` (openWakeWord feature extractor, Apache 2.0)
2. `embedding_model.tflite` (Google Speech Embedding backbone, Apache 2.0)
3. `doom_en.tflite` (custom-trained English `"DOOM"` classifier head)
4. `ya_doom_ar.tflite` (optional custom-trained Egyptian Arabic `"يا دوم"` classifier head)

See `app/src/main/assets/wakeword/README.md` for exact tensor shapes and licensing notes. Avoid bundling openWakeWord's pre-trained CC BY-NC-SA 4.0 wake phrase heads for commercial distribution.

## Build & Verification Status
- **Not yet production-ready:** Physical Android 12+ ARM64 tablet testing has NOT been performed.
- **Automated unit/Robolectric tests:** Run `./gradlew :app:testDebugUnitTest`.
- **Debug build:** Run `./gradlew :app:assembleDebug`.

## Known Limitations
- Wake-word `.tflite` binaries are not yet trained or bundled (`MODEL_MISSING` until installed).
- Android `network_security_config.xml` blocks remote cleartext HTTP and allows loopback HTTP (`localhost`, `127.0.0.1`, `10.0.2.2`); private LAN HTTP servers (e.g., `192.168.x.x`) require HTTPS reverse proxy or explicit XML entry.
- Standard `HttpURLConnection` does not guarantee OS-level IP pinning against TOCTOU DNS rebinding across TLS SNI without a custom socket factory.
- Continuous background listening depends on Android 12+ foreground service policies, Doze, and OEM battery managers; operation after force-stop is not guaranteed.
- `res/raw/hello.wav` and `res/raw/videoplayback.mp4` inside the APK originate from the `com.google.firebase:firebase-ai:18.1.0` AAR dependency and must be retained.
- No bundled GGUF local LLM and no `WorkManager` background routine alarms.
- Future 3D Doctor Doom avatar renderer is intentionally not implemented in this phase.
