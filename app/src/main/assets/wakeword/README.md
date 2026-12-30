# Expected Local Acoustic Wake-Word Models (openWakeWord / LiteRT)

NO `.tflite` model binaries are bundled in this APK yet.
Until the required files below are placed here (or imported into app-private storage `files/wakeword/`),
DOOM's standby engine reports `MODEL_MISSING` honestly and does **not** fall back to Android `SpeechRecognizer`.

## Required Shared Backbones (Apache 2.0)
1. `melspectrogram.tflite`
   - Input: `[1, 1280]` float32 (80 ms chunk of 16 kHz mono PCM16 samples cast to float32)
   - Output: mel frames with 32 mel bins (openWakeWord convention: scaled via `x / 10.0 + 2.0`)
2. `embedding_model.tflite`
   - Input: `[1, 76, 32, 1]` float32 (sliding window of 76 mel frames × 32 bins)
   - Output: `[1, 1, 1, 96]` (or `[1, 96]`) float32 Google Speech Embedding vector

## Phrase Classifier Heads (Independently Validated)
3. `doom_en.tflite` — English wake phrase `"DOOM"`
   - Input: `[1, N, 96]` float32 (typically `N = 16` embeddings; read dynamically from tensor metadata)
   - Output: `[1, 1]` float32 wake probability score in `[0.0, 1.0]`
4. `ya_doom_ar.tflite` — Egyptian Arabic wake phrase `"يا دوم"` (optional)
   - Input: `[1, N, 96]` float32 (read dynamically from tensor metadata)
   - Output: `[1, 1]` float32 wake probability score in `[0.0, 1.0]`

## Licensing Guidance
- Do NOT bundle openWakeWord's pre-trained CC BY-NC-SA 4.0 wake phrase heads if you intend commercial distribution.
- Train custom `doom_en.tflite` and `ya_doom_ar.tflite` heads using synthetic Piper TTS positive samples plus negative/confusable speech and background noise.
- Never download `.so`, `.jar`, or `.dex` executable binaries at runtime.
