# 17 — Limitations & Technical Findings

In strict adherence to evidence accuracy, every boundary and unresolved item of this investigation is documented below.

---

## 1. Environment & Tooling Limitations (`VERIFIED`)

| Constraint | Impact on Research | Mitigation Applied |
| :--- | :--- | :--- |
| **No Live Android Device / Emulator (`adb devices` = empty)** | Live runtime UI screenshots, dynamic CPU/RAM/battery telemetry, live logcat, and runtime network packet captures **could not be obtained** (`REA_ADB_PATH` configured with `adb 37.0.3`, `list_adb_devices` confirmed 0 attached devices). | Documented UI structure, colors, fonts, animations, and layouts statically from `resources.arsc`, `aapt2`, Apktool 3.0.3, and `res/raw`. |
| **Apktool 3.0.3 Configured & Verified** | Enabled full resource decoding (`decode_android_resources`, 7,749 decoded files, all 3,930 strings, carrier MCC tables, and readable `AndroidManifest.xml`). | Integrated into [`21_RESEARCH_EVIDENCE_AND_REFERENCES.md`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/21_RESEARCH_EVIDENCE_AND_REFERENCES.md) and docs `07` / `14`. |
| **JADX MCP 0.8.0 Resource Ceiling on 3.88 GB RAM Host** | `inspect_android_jni_bindings` (`rea_native_declarations`) succeeded and recovered 3,790 JNI declarations (`OpusEncoder`, `AbstractVAD`, `PryonLite2000`, `APL`), whereas full-APK `inspect_android_package` (`load_apk` across 20 DEX + full resources) exceeded the initial 1 GB JVM heap and 180s timeout at 2560 MiB on a 3.88 GB physical RAM host. | Configured `REA_JADX_HEAP_MIB=2560` and `REA_JADX_OPERATION_TIMEOUT_MS=600000` in `mcp_config.json` for follow-up sessions; combined JADX JNI output with direct DEX binary parsing (`148,387` classes) and REA ELF/ZIP/JS/Signature tools. |
| **Hermes Bytecode v96 (`index.bundle.hbc` 118.31 MB)** | Compiled Hermes HBC bytecode obscures React Native screen names, Redux/state stores, and JS-side API routes. | Inspected RN native TurboModule/Fabric exports (`libalexamobilereactnative.so`), manifest deep links, `smartfragments.bundle.hbc` strings, and plain JS assets (`solver.js`, `nativehost.js`, `cvf_dark_theme.js`). |
| **Obfuscated Native Symbols in `libpryon_lite-PRL2000.so`** | Internal C++ wake-word neural network architecture is hashed (`_33_...`) in the ELF symbol table. | Verified public JNI boundary via `libpryon-lite-jni.so` (`PryonLite2000_nativeInitialize/PushAudio/...`) and model files (`V_1400KB.en-US.alexa.bin`). |
| **No Private/Unauthorized Extraction Attempted** | Server-side AI models, prompt templates, private auth flows, and encrypted SQLCipher table contents remain **`UNKNOWN`**. | Clearly separated `VERIFIED` / `OBSERVED` static facts from `INFERRED` flows and `UNKNOWN` backend details. |

---

## 2. Specific Unverified Items (`UNKNOWN`)

1. Exact audio sample rate, channel count, and Opus/PCM encoding parameters negotiated inside `SpeechRecognizer` / `SpeechSynthesizer` Java method bodies.
2. Exact Room `@Entity` column schemas and SQLCipher passphrase derivation flow in `com.amazon.deecomms.common.database.*`.
3. Exact React Native route tree inside `index.bundle.hbc` beyond the 60+ deep-link path patterns declared in `DeeplinkActivity`.
4. Exact wire schemas (Protobuf/Ion/JSON) exchanged with `metis-preview.amazon.com/api/chat` and `avs-alexa-na.amazon.com`.
5. Live battery drain (mAh/hr) of `PryonLite2000` continuous microphone capture on modern Android devices.
