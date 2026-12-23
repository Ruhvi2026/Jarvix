# 06 — Voice Assistant Architecture Analysis

This is one of the highest-value subsystems for **JarviX**. Static analysis via REA ELF export inspection and DEX indexing reveals a **hybrid local + cloud voice pipeline** combining lightweight on-device DSP/ML with cloud streaming AVS/Alexa+ services.

---

## 1. End-to-End Voice Pipeline (`OBSERVED` + `INFERRED`)

```mermaid
flowchart LR
    Mic["Android AudioRecord / Mic"] --> DSP["libblueshift-audioprocessing.so (DC Offset, Preemphasis, Povey, FFT, CMVN)"]
    DSP --> Pryon["libpryon_lite-PRL2000.so (Wake Word: Alexa)"]
    DSP --> Silero["Silero VAD v6.2 (silero_vad_6_2.onnx via ONNX Runtime)"]
    Pryon -->|WakeWordIndices + DialogGate| Handoff["WakeWordVoiceChatMicHandoff"]
    Handoff --> Stream["Cloud ASR / NLU Stream (AVS / Helix)"]
    Silero -->|Endpoint / Speech End| Stream
    Stream -->|SpeakDirective + Media + APL| Exec["Directive Dispatch & SpeechSynthesizer"]
    Exec --> Playback["MediaPlaybackService / AudioTrack"]
    Playback -->|Barge-In / Wake Word| Pryon
```

---

## 2. On-Device vs. Cloud Component Split (`VERIFIED`)

| Stage | Execution Location | Concrete APK Evidence |
| :--- | :---: | :--- |
| **Audio Capture** | **Local (Device)** | `com.amazon.alexa.voice.pryon.asr.AudioCapturer`, `RECORD_AUDIO`, `AlexaService` (`0x8a` FGS mic) |
| **DSP Front-End** | **Local (Device)** | `libblueshift-audioprocessing.so` (`RemoveDcOffsetFlt`, `PreemphasizeFlt`, `PoveyWindowFnFlt`, `SplitRadixRealFft_Compute`, `SampleToMelEnergiesFlt`, `applyCMVNS`) |
| **Wake-Word Detection** | **Local (Device)** | `libpryon_lite-PRL2000.so` + `libpryon-lite-jni.so` (`PryonLite2000`), models `V_1400KB.en-US.alexa.bin` (0.37 MB) & `X_OTG.en-US.alexa.bin` (0.20 MB) |
| **Voice Activity Detection (VAD)** | **Local (Device)** | Dual: (1) `SileroVoiceActivityDetector` + `silero_vad_6_2.onnx` (2.22 MB ONNX); (2) `AbstractVAD` WebRTC+3-layer DNN in `libblueshift-audioprocessing.so` |
| **Exit / Stop Intent Detection** | **Local (Device)** | `exit_intent_model_int8.onnx` (0.61 MB quantized GRU) + `exit_intent_vocab.json` (5,000 tokens) |
| **Cloud ASR / NLU / LLM / TTS** | **Remote (Cloud)** | Regional AVS / Helix / Gateway endpoints (`avs-alexa-na/eu/fe.amazon.com`, `api.amazonalexa.com`, `metis-preview.amazon.com/api/chat`) |
| **Directive Execution & Audio Playback** | **Local (Device)** | `AssistantService`, `MediaPlaybackService`, `SpeechSynthesizerCapabilityAgent`, `AlertsCapabilityAgentService` |

---

## 3. Wake-Word Engine Lifecycle (`VERIFIED` via REA `ev_4d4b9776...`)

Exported JNI functions in `libpryon-lite-jni.so` map directly to `com.amazon.pryon.android.asr.PryonLite2000`:
1. `nativeInitialize(...)` — loads binary model (`V_1400KB.en-US.alexa.bin` fallback or OTA model downloaded by `DavsWakeWordDownloadManager` from `/v2/deviceArtifacts/`).
2. `nativeGetSamplesPerFrame(...)` & `nativeGetAttributes(...)` — negotiates PCM frame buffer size with `AudioCapturer`.
3. `nativeWakewordSetDetectionThreshold(...)` & `nativeWakewordEnableKeyword(...)` — configures sensitivity & active keyword dynamically.
4. `nativePushAudio(...)` — streams PCM frames continuously during hands-free listening (`WakeWordDialogGate` prevents duplicate triggers while dialog is active).
5. `nativeDestroy(...)` — releases native engine handle on pause/teardown.
- **Speaker Verification / Voice ID (`OBSERVED`):** `WakeWordModelUserParams`, `SpeakerVerificationProfileProvider`, and `UtterancesUploadToMlisJobIntentService` (`https://mlis.amazon.com/v1`) enable personalized wake-word verification.

---

## 4. Audio Focus, Session Handoff & Barge-In (`OBSERVED` / `INFERRED`)

- **Audio Session & Routing:** `MODIFY_AUDIO_SETTINGS`, `MODIFY_AUDIO_ROUTING`, `com.amazon.permission.AUDIO_FORCE_USE`, `AlexaAudioProviderManagerService`, and `ExternalMediaPlayerBroadcastReceiver` manage coexistence with music apps and Bluetooth SCO/A2DP headsets (`IOComponentsBluetoothCapabilityAgentService`).
- **Voice Chat Mic Handoff:** `WakeWordVoiceChatMicHandoff` transitions the microphone smoothly from passive wake-word capture to active speech recognition without dropping initial audio frames (`SpeechInitiator$WakeWordIndices` passes pre-roll wake-word boundary offsets so cloud ASR knows where "Alexa" ended and the command began).
- **Audio Cues for State Clarity:** Dedicated bundled cues (`res/raw/updated_ui_wakesound.ogg`, `updated_ui_endpointing.ogg`, `avs_med_state_privacy_mode_on.mp3`, `alexa_app_system_state_error_generic_1.mp3`) immediately confirm wake, end-of-speech, mute, and error states without waiting on UI frames.
- **Barge-In & Interruption (`INFERRED`):** Presence of `DirectiveCancellationReason`, `ExpectSpeech` directives, and continuous wake-word/VAD gating indicates the client can abort active `SpeechSynthesizer` playback when a new wake-word or local exit intent fires.
- **OEM Hardware Offload (`OBSERVED`):** Queries `com.quicinc.voice.activation` (Qualcomm Voice Activation), `com.motorola.motoalexa`, `com.magiear.handsfree.assistant`, and `WakeWordContentProvider` (`com.amazon.tahoe.permission.WAKE_WORD_CONTENT_PROVIDER_READ`) for DSP-offloaded hardware wake word on supported phones.
