# Live Caption

![Android](https://img.shields.io/badge/Android-10%2B%20(API%2029%2B)-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Gradle](https://img.shields.io/badge/Gradle-9.3.1-02303A?style=for-the-badge&logo=gradle&logoColor=white)
![Material Design](https://img.shields.io/badge/Material%20Design-757575?style=for-the-badge&logo=materialdesign&logoColor=white)

Live Caption is an Android app that captures internal device playback audio from media and games, translates speech in real time, and displays subtitles in a floating overlay on top of other apps. It follows a bring-your-own-API-key (BYOK) model with support for real-time WebSocket streaming and REST speech-to-text plus LLM translation pipelines.

## Features

- Captures internal playback audio (`USAGE_MEDIA` and `USAGE_GAME`) using Android `AudioPlaybackCapture` at 16 kHz, 16-bit mono PCM in 40 ms chunks, with RMS silence detection to avoid sending silent audio stretches.
- Supports four configurable AI providers with saved per-provider API keys, model overrides, and a built-in connection tester in Settings (`Uji Koneksi`) before starting a session.
- Translates live audio into Indonesian (`id`) or English (`en`), switchable from both the main dashboard and the floating overlay controls.
- Includes four translation style presets (`Santai / Fansub`, `Natural`, `Formal`, `Eksplisit`) per target language, plus a custom system prompt editor up to 2,000 characters.
- Displays a floating cinema-style overlay where tapping reveals quick controls (auto-hides after 4 seconds), dragging the top handle moves the window, dragging the bottom bar resizes the subtitle box (position and height persist), and silence clears active captions to a compact idle indicator after 4.5 seconds. The control layout adapts automatically between portrait and landscape orientations.
- Provides a live preview card on the main screen to tune subtitle text size (12 to 28 sp), background opacity (0% to 100%, default 78%), source transcript line visibility, 6 caption text colors (Putih/White, Kuning/Yellow, Biru/Cyan, Hijau/Mint, Merah Muda/Pink, Oranye/Amber), and Light, Dark, or System themes.

## Supported Providers

| Provider | Transport | Default Translation Model | Default STT Model | Custom Base URL |
| :--- | :--- | :--- | :--- | :--- |
| **Gemini Live** | WebSocket (`BidiGenerateContent`) | `models/gemini-4-live-translate` | None (end-to-end audio) | No |
| **OpenAI Realtime** | WebSocket (`wss://api.openai.com/v1/realtime`) | `gpt-4o-realtime-preview` | `gpt-4o-mini-transcribe` | No |
| **Groq** | REST (`https://api.groq.com/openai/v1`) | `llama-3.3-70b-versatile` | `whisper-large-v3-turbo` | No |
| **OpenAI-Compatible** | REST (default `https://api.openai.com/v1`) | `gpt-4o-mini` | `whisper-1` | Yes (`http://` or `https://`) |

Notes on audio handling per transport:
- **OpenAI Realtime** resamples captured 16 kHz mono PCM16 audio to 24 kHz PCM16 before streaming over WebSocket.
- **Groq** and **OpenAI-Compatible** buffer voiced audio into WAV chunks (up to 4 seconds per utterance) and run transcription followed by chat completion translation.

## Tech Stack

![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Android](https://img.shields.io/badge/Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Android Studio](https://img.shields.io/badge/Android%20Studio-3DDC84?style=for-the-badge&logo=androidstudio&logoColor=white)
![Gradle](https://img.shields.io/badge/Gradle-9.3.1-02303A?style=for-the-badge&logo=gradle&logoColor=white)
![Material Design](https://img.shields.io/badge/Material%20Design-757575?style=for-the-badge&logo=materialdesign&logoColor=white)
![Kotlin Coroutines](https://img.shields.io/badge/Kotlin%20Coroutines-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![OkHttp 4.12](https://img.shields.io/badge/OkHttp-4.12.0-2E6FF2?style=for-the-badge)
![Gemini Live](https://img.shields.io/badge/Gemini%20Live-8E75B2?style=for-the-badge&logo=googlegemini&logoColor=white)
![OpenAI Realtime](https://img.shields.io/badge/OpenAI%20Realtime-412991?style=for-the-badge)
![Groq](https://img.shields.io/badge/Groq-F55036?style=for-the-badge)

## Requirements

- Android 10 (API 29) or higher (`minSdk = 29`, `targetSdk = 34`, `compileSdk = 36`).
- An API key for one of the supported providers, or a compatible self-hosted/third-party OpenAI-style endpoint.
- To build from source: Android Studio supporting AGP 9.1.1 / Gradle 9.3.1, and JDK 21 (configured in `gradle/gradle-daemon-jvm.properties`; compiles with Java 11 bytecode target).

## Getting Started

### Build from source

1. Clone the repository:

   ```bash
   git clone https://github.com/Laleilish/LiveCaption.git
   cd LiveCaption
   ```

2. Open the project in Android Studio, or build a debug APK with the Gradle wrapper:

   ```bash
   # macOS / Linux
   ./gradlew assembleDebug

   # Windows (PowerShell / CMD)
   .\gradlew.bat assembleDebug
   ```

3. Run the unit tests:

   ```bash
   # macOS / Linux
   ./gradlew testDebugUnitTest

   # Windows (PowerShell / CMD)
   .\gradlew.bat testDebugUnitTest
   ```

### First-time setup in the app

1. Open Settings via the gear icon or the AI Engine summary card (`Mesin AI & Perilaku`).
2. Select a provider, paste your API key, and optionally adjust the model names, Base URL (for OpenAI-Compatible), or translation style and system prompt.
3. Tap **Uji Koneksi** to verify the credentials and endpoint before saving.
4. Return to the main screen and grant the requested permissions: audio recording, display over other apps, and notifications (on Android 13+).
5. Choose your target language (`ID` or `EN`), adjust the subtitle appearance in the live preview, tap **Mulai Live Caption**, and accept Android's media projection prompt to start capturing playback audio.

## Permissions & Privacy

| Permission | Purpose |
| :--- | :--- |
| `INTERNET` | Connects directly to the configured AI provider API endpoint. |
| `RECORD_AUDIO` | Required by Android alongside `MediaProjection` to initialize internal playback audio capture. |
| `SYSTEM_ALERT_WINDOW` | Renders the floating subtitle overlay on top of video players and games. |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Keeps audio capture and live subtitle translation active while you switch to another app. |
| `POST_NOTIFICATIONS` | Displays the ongoing foreground service notification on Android 13+. |

- API keys are stored locally on the device in `live_caption_secrets` SharedPreferences and are explicitly excluded from Android cloud backup and device-to-device transfer in `app/src/main/res/xml/backup_rules.xml` and `app/src/main/res/xml/data_extraction_rules.xml`.
- Captured audio goes directly from your device to the provider endpoint you configure. There is no intermediary backend server.

## Project Structure

```text
app/src/main/java/com/livecaption/app/
├── MainActivity.kt                  # Main dashboard, permissions flow, live subtitle preview
├── SettingsActivity.kt              # Provider configuration, connection testing, prompt editor
├── CaptionService.kt                # Foreground service coordinating capture, client, and overlay
├── OverlayManager.kt                # Floating window, drag/resize gestures, portrait/landscape dock
├── AudioCaptureManager.kt           # AudioPlaybackCapture loop and RMS silence gating
├── AudioUtils.kt                    # 16 kHz to 24 kHz resampling and WAV header encoding
├── LiveTranslateClient.kt           # Session config and client interface
├── LiveTranslateClientFactory.kt    # Provider client instantiation
├── GeminiLiveTranslateClient.kt     # Google AI Studio BidiGenerateContent WebSocket client
├── OpenAiRealtimeTranslateClient.kt # OpenAI Realtime WebSocket client
├── OpenAiCompatibleTranslateClient.kt # Groq & OpenAI-compatible REST STT + chat client
├── TranslateProvider.kt             # Provider definitions, defaults, and transport flags
├── TranslationStyle.kt              # Translation style preset enum
├── CaptionColor.kt                  # Subtitle color options
├── ApiConfig.kt                     # Preset instructions and provider prompt wrappers
├── ApiConnectionTester.kt           # Pre-flight WebSocket and REST connection tests
└── PreferencesManager.kt            # App preferences and local API key storage
```

## Known Limitations

- Android's `AudioPlaybackCapture` API only captures audio from apps that allow playback capture (`USAGE_MEDIA` and `USAGE_GAME`). Apps that opt out or enforce DRM protection (such as some streaming services) block internal audio capture at the OS level, so no subtitles will appear for those apps.
- The application UI copy is currently in Indonesian, while subtitle translation output supports both Indonesian and English.
