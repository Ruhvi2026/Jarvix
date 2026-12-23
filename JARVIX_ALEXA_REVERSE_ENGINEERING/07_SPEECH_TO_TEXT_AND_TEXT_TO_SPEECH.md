# 07 — Speech-to-Text (STT) & Text-to-Speech (TTS) Analysis

## 1. Speech-to-Text (STT / ASR) Architecture (`OBSERVED` / `INFERRED`)

- **No Android OS `SpeechRecognizer` Dependency (`VERIFIED`):** Unlike typical Android apps, Alexa does **not** rely on Google's `android.speech.SpeechRecognizer` (`RecognizerIntent` is absent from manifest components). Instead, it runs its own native audio capture + DSP + streaming AVS pipeline (`com.amazon.alexa.assistant.capability.speechrecognizer.*`).
- **Local Endpointing via Dual VAD (`VERIFIED`):**
  1. **Silero VAD v6.2 (`silero_vad_6_2.onnx`, 2.22 MB):** Executed via ONNX Runtime (`libonnxruntime.so` + `ai.onnxruntime.*`). Uses STFT (`stft.forward_basis_buffer`) and reparameterized 1D convolution blocks (`encoder.0..2.reparam_conv`) to accurately detect end-of-speech (`endpointing`) locally, minimizing trailing silence latency.
  2. **Blueshift WebRTC + DNN VAD (`libblueshift-audioprocessing.so`):** `WebRtcVad_Process` + 3-layer DNN scoring (`Java_com_amazon_blueshift_bluefront_android_vad_AbstractVAD_isSpeech`) with configurable LRT threshold (`setDNNThreshold`) and digital silence detection (`checkDigitalSilence`).
- **Local Exit-Intent Classifier (`VERIFIED`):** `exit_intent_model_int8.onnx` (0.61 MB INT8 quantized Embedding + GRU) paired with `exit_intent_vocab.json` (5,000 English tokens like `stop`, `mute`, `exit`, `cancel`, `quiet`, `privacy`) classifies whether an utterance terminates continuous conversation locally before invoking heavier cloud flows.
- **Text-Based Input (`TTA`, `VERIFIED`):** `com.amazon.alexa.voice.tta.TtaActivity` (`SHOW_ALEXA_TYPE_UI`) bypasses microphone capture entirely and sends typed text utterances directly to the assistant dialog backend, surfacing explicit error states (`TTA_error_lost_connection`, `TTA_error_http_error_issue`, `TTA_error_server_issue`).

---

## 2. Text-to-Speech (TTS) & Response Playback (`OBSERVED` / `INFERRED`)

- **Cloud-Synthesized TTS via `Speak` Directives (`VERIFIED`):** `SpeechSynthesizerCapabilityAgent` consumes `SpeakDirectivePayload` (containing audio stream/attachment + `SpeakDirectivePayload$Caption` text/metadata for synchronized UI captions).
- **Audio Playback Engine (`VERIFIED`):** Uses **AndroidX Media3** (`androidx.media3` — 2,752 classes) and **ExoPlayer2** (`com.google.android.exoplayer2` — 1,675 classes) alongside `MediaPlaybackService` (`foregroundServiceType=0x02`) and Android `MediaSession` controls.
- **Accessory & Notification TTS (`OBSERVED`):** `com.amazon.alexa.accessory.frames.service.TtsManager` and `AccessoryTtsStateManager` manage short local/synthesized audio announcements (`accessory_mute_tts.mp3`, `accessory_unmute_tts.mp3`) for connected wearables (e.g., Echo Frames) and incoming phone notifications (`AnnounceWithContentCapabilityAgentService`).
- **Live Calling Captioning (`OBSERVED`):** Layouts `fiesta_call_captioning_toggle_on` / `off` indicate real-time transcription/caption toggles in call UIs.

---

## 3. Audio Codec & Streaming Native Bindings (`VERIFIED` via JADX `rea_native_declarations`)

Using REA `inspect_android_jni_bindings` (`ev_cc677959...`, [`jni_bindings_amazon.txt`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/jni_bindings_amazon.txt)), native audio codec and VAD wrappers were directly verified:
- **Opus Compression (`com.amazon.opus.OpusEncoder` & `OpusDecoder`):**
  - `nativeInitEncoder(sampleRate, channels, application)`, `nativeSetBitrate(int)`, `nativeSetComplexity(int)`, `nativeUseVbr(int)`, `nativeEncodeShorts(short[], int, byte[])`, `nativeDecodeShorts(byte[], short[], int)`.
  - Confirms Alexa supports configurable **VBR Opus encoding** client-side to compress microphone speech frames before cloud streaming.
- **Blueshift VAD (`com.amazon.blueshift.bluefront.android.vad.AbstractVAD`):**
  - `createVAD(boolean)`, `isSpeech(ByteBuffer, short[], int)`, `setDNNThreshold(ByteBuffer, float)`, `setWebRtcMode(ByteBuffer, int)`, `setWebRtcCustomizedMode(...)`.

## 4. Remaining Unknowns (`UNKNOWN`)

- Exact runtime bitrate/complexity integers passed into `OpusEncoder.nativeInitEncoder` / `nativeSetBitrate`, and exact downstream `Speak` attachment audio container parameters (not recovered without full Java method-body decompilation).
- Server-side ASR acoustic/language models and neural TTS voice synthesis engines reside entirely in the cloud.
