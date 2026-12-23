# Sleepwell Android App (v2.0)

Native Kotlin + Jetpack Compose Android application (`minSdk = 26`, `targetSdk = 35`).

## Module Layout

- `audio/` — Low-power foreground `NightAudioMonitorService`, zero-alloc 512-FFT `SnoreDetector` (SFM noise rejection, apnea silence-to-gasp state machine, 13-band MFCC voiceprint), on-device `YamnetAudioClassifier` (Google AI Edge LiteRT `assets/yamnet.tflite`), zero-alloc `AacAudioEncoder`, and `PcmRingBuffer` (15s apnea pre-roll).
- `data/` — `GarminPersonalApiAdapter` (CN & Global incremental sync), hardware-backed `SecurePreferencesStore` (Android Keystore AES-256-GCM), multi-provider `GeminiProxyClient` (Gemini Worker / Gemini Direct / DeepSeek / Qwen / MiniMax / OpenAI / Custom OpenAI-compat + SSE streaming), `GeminiAdvisorService`, Room v3 `SleepPulseDatabase` with lossless `MIGRATION_2_3`, and ZIP-bomb-hardened `BackupManager`.
- `engine/` — `DeterministicAnalysisEngine` (Readiness 0–100, cold-start guards, `ln(RMSSD)` SWC, HR curve shape, Symptom Radar, exponential sleep debt, SRI, chronotype, ODI3/OSA risk, ACWR daytime load), `AudioTimelineAligner` (arousal transition preservation), `MicroTagParser`, `CoachTimePlanner`.
- `ui/` — Dual Warm Pastel Light & OLED Bedtime Dark `SleepPulseTheme`, touch-scrubbable charts, `SleepHypnogramOverlayChart`, IME-safe in-Activity `CoachChatOverlay`, `TodayAdvisorScreen`, `NightAndTagsScreen`, `TrendsScreen`, and `SettingsScreen`.
- `worker/` & `widget/` — WorkManager incremental sync & morning brief, AlarmManager bedtime/caffeine reminders, and Jetpack Glance home widget.

## Build & Test

```bash
# Run all JUnit tests (Deterministic engine, FFT/apnea/MFCC, Garmin adapter, multi-provider AI, backup, markdown)
gradle testDebugUnitTest

# Build Debug APK
gradle assembleDebug

# Build minified Release APK (optional signing via keystore.properties or SLEEPWELL_KEYSTORE_* env vars)
gradle assembleRelease
```

### Release Signing (Never Commit Keys!)

Create `android-app/keystore.properties` (git-ignored):

```properties
storeFile=/absolute/path/to/your-release.jks
storePassword=your-store-password
keyAlias=your-key-alias
keyPassword=your-key-password
```
