# Security Policy & Privacy Architecture

## Privacy-First Design

Sleepwell is designed as a **local-first** Android health application:

1. **Zero Central Tracking Server**: All Garmin biometric history, subjective check-ins, lifestyle tags, AI chat logs, and overnight `.m4a` audio clips remain exclusively in your phone's private Room SQLite database and app-private storage (`filesDir/snore_clips/`).
2. **Hardware-Backed Secret Vault**: All API credentials (Garmin Personal API Key, Garmin OAuth Bearer token, Cloudflare Worker `X-App-Auth-Token`, and per-provider AI API keys for Gemini / DeepSeek / Qwen / MiniMax / OpenAI / Custom) are encrypted via **Android Keystore AES-256-GCM** (`AES/GCM/NoPadding`). Sleepwell never writes secrets in plaintext and never exports secrets in JSON/ZIP backups.
3. **Zero-Exposure Gemini Proxy Option**: When using the optional Cloudflare Worker (`worker/`), your `GEMINI_API_KEY` stays server-side in Cloudflare Secrets and never enters the Android APK or device storage. The Worker enforces constant-time `X-App-Auth-Token` verification, pre-auth rate limiting, strict path/model allowlisting, and payload-size limits.
4. **Offline Snore Screening**: On-device 512-FFT DSP + Google YAMNet LiteRT + 13-band MFCC speaker matching runs 100% locally. Audio is only sent to the cloud if you explicitly trigger cloud multimodal audit while using a Gemini backend.
5. **Backup Safety**: ZIP imports enforce strict path-traversal rejection and a 30 MiB uncompressed byte cap (ZIP-bomb protection) inside an atomic database transaction.

## Reporting a Vulnerability

If you discover a security vulnerability, please **do not** open a public issue with exploit details. Report it via GitHub Security Advisories (`Security` -> `Advisories` -> `Report a vulnerability`) on this repository.

## Medical Disclaimer

Sleepwell is a personal wellness and sleep-coaching tool for informational purposes only. It is **not** a medical device and does **not** diagnose, treat, cure, or prevent sleep apnea (OSA) or any other medical condition. If repeated breathing pauses, gasps, or SpO2 drops are observed, please consult a qualified sleep specialist for clinical polysomnography (PSG).
