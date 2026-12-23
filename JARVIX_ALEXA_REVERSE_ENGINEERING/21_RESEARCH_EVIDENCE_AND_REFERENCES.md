# 21 — Research Evidence & References

Every factual claim in this documentation package traces directly to the static artifacts, REA MCP evidence IDs, and local extraction outputs listed below.

---

## 1. Analyzed Input Artifacts (`VERIFIED`)

| File | Path | SHA-256 Digest |
| :--- | :--- | :--- |
| `base.apk` | `C:\Users\INDIA\Desktop\JarviX\New folder\base.apk` | `d2a9bc0990e9fc6034346c8edb5cb49900e95bee5bc9d04dd3cf4b10a3bda247` |
| `split_config.arm64_v8a.apk` | `C:\Users\INDIA\Desktop\JarviX\New folder\split_config.arm64_v8a.apk` | `c50b47e9a21b40c3e6a1dd15da63816c6dcd7d622abcfdea6418b41a46dee87e` |
| `split_config.xxhdpi.apk` | `C:\Users\INDIA\Desktop\JarviX\New folder\split_config.xxhdpi.apk` | Container verified via ZIP / `aapt2` |
| `split_config.xxxhdpi.apk` | `C:\Users\INDIA\Desktop\JarviX\New folder\split_config.xxxhdpi.apk` | Container verified via ZIP / `aapt2` |
| `info.json` | `C:\Users\INDIA\Desktop\JarviX\New folder\info.json` | Copied to [`apkm_info.json`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/extracted_assets/apkm_info.json) |

---

## 2. REA MCP Server Evidence Ledger (`rea-agents v7.2.0`)

| REA Operation | Target | Evidence ID (View / Parent) | Key Verified Output |
| :--- | :--- | :--- | :--- |
| `inspect_apk_signature` | `base.apk` | `ev_c8d503e1...` / `ev_f242227d...` | v2+v3 signing, cert SHA-256 `2f19adeb...`, Play source stamp |
| `inspect_apk_signature` | `split_config.arm64_v8a.apk` | `ev_e0ebff77...` / `ev_ab343cd5...` | Matching v2+v3 cert SHA-256 `2f19adeb...` |
| `inspect_artifact` | `base.apk` | `ev_3a752073...` / `ev_750e24fb...` | 6,916 nodes, 7,346 occurrences, zero integrity contradictions |
| `inspect_artifact` | `split_config.arm64_v8a.apk` | `ev_d87dfe62...` / `ev_4c345bb9...` | 52 nodes/occurrences |
| `project_android_application_graph` | `base.apk` | `ev_333120a3...` | 20 DEX components, `AndroidManifest.xml`, `resources.arsc`, 5 JS/HBC files |
| `inspect_native_exports` | `libpryon-lite-jni.so` | `ev_4d4b9776...` | 14 exports incl. `PryonLite2000_nativeInitialize/PushAudio/Wakeword*` |
| `inspect_native_exports` | `libpryon_lite-PRL2000.so` | `ev_1d715a96...` / `ev_922160ef...` | 837 exports incl. `PryonLiteWakeword_SetDetectionThreshold` |
| `inspect_elf_dependencies` | `libpryon_lite-PRL2000.so` | `ev_8fc5c068...` / `ev_b8328d81...` | 4 DT_NEEDED libs, `BIND_NOW`, 19 imports |
| `inspect_binary_hardening` | `libpryon_lite-PRL2000.so` | `ev_3e599383...` | NX enabled, Full RELRO, Stack Protector, Stripped, BTI/PAC off |
| `inspect_native_exports` | `libblueshift-audioprocessing.so` | `ev_36e24e49...` / `ev_8a524e19...` | 82 exports: `WebRtcVad_*`, `DnnScoring`, `AbstractVAD_*`, FFT/Mel/CMVN |
| `inspect_binary_hardening` | `libblueshift-audioprocessing.so` | `ev_b1f652f3...` | NX enabled, Full RELRO, Stack Protector, Stripped |
| `inspect_native_exports` | `libalexamobilereactnative.so` | `ev_3bd6832c...` | 37 exports: Fabric `registerComponents`, TurboModule `javaModuleProvider`/`cxxModuleProvider` |
| `inspect_elf_dependencies` & `inspect_native_exports` | `libapl-jni.so` | `ev_6e2096ba...`, `ev_3ad2ee46...` | 12,475 exports, `libjnigraphics.so` dependency |
| `inspect_native_exports` | `libonnxruntime4j_jni.so`, `librtcsc-jni.so`, `librtcmedia_webrtc_jni.so`, `libCHIPController.so` | `ev_f40c4d57...`, `ev_f4e67589...`, `ev_fc72dde8...`, `ev_07748469...` | Export counts (212 / 2,496 / 2,495 / 1,354) confirming JNI bridges |
| `inspect_elf_dependencies` | `libsqlcipher.so` | `ev_2c6eb462...` / `ev_b9816fe4...` | 4 DT_NEEDED libs, Full RELRO (`BIND_NOW`) |
| `analyze_javascript_application` | `res/raw/nativehost.js` | `ev_b2f9db62...` / `ev_7740ece9...` | Static JS AST & call-flow analysis |
| `inspect_file_strings` | `assets/smartfragments.bundle.hbc` | `ev_31cf0651...` / `ev_0dc6b0be...` | 10,283 strings (8,144 UTF-8, 2,139 UTF-16LE) |
| `inspect_apktool_client` | Apktool 3.0.3 | `ev_ddddc591...` | Verified `apktool.bat` launcher & version `3.0.3` |
| `decode_android_resources` | `base.apk` (Page 1 & Page 2) | `ev_38e6c2b1...` / `ev_3a80ac40...`, `ev_c667d83b...` / `ev_dc685d8b...`, `ev_84f1405a...` | 7,749 decoded files, all 3,930 strings (`ra_*`, `TTA_*`, `alexa_*`), manifest XML |
| `inspect_android_jni_bindings` | `base.apk` (`AbstractVAD`, `PryonLite2000`) | `ev_5e4a630e...` / `ev_9d3e15a6...`, `ev_cc677959...`, `ev_61fd5fe0...` | 3,790 JNI declarations (`OpusEncoder`, `OpusDecoder`, `AbstractVAD`, `PryonLite2000`, `APL`, `WebRTC`, `JSIInstaller`) |
| `list_adb_devices` | `adb.exe 37.0.3` | `ev_d1319b66...` | Confirmed 0 attached Android devices/emulators |

---

## 3. Local Evidence & Extracted Assets in Workspace

- [`evidence/jni_bindings_amazon.txt`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/jni_bindings_amazon.txt) — 954 Amazon/Pryon/Blueshift/APL/Opus/WebRTC JNI method declarations extracted via JADX `rea_native_declarations`.

- [`evidence/manifest_parsed.json`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/manifest_parsed.json) — Structured manifest tree (87 activities, 13 aliases, 142 services, 93 receivers, 34 providers, 119 permissions, 35 custom permissions, 75 queries).
- [`evidence/manifest_components_full.txt`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/manifest_components_full.txt) & [`evidence/manifest_highlights.txt`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/manifest_highlights.txt) — Complete component attributes, deep links, and metadata.
- [`evidence/resources_summary.json`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/resources_summary.json) — Resource counts, 3,424 colors, 68 fonts, 338 Alexa layouts, key strings.
- [`evidence/dex_summary.json`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/dex_summary.json) & [`evidence/alexa_urls_sample.txt`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/alexa_urls_sample.txt) — 148,387 DEX class inventory, package histograms, and 465 extracted URLs.
- [`evidence/network_security_config_prod.txt`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/network_security_config_prod.txt) & [`evidence/base_badging.txt`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/base_badging.txt) — TLS domain configs and `aapt2` badging output.
- [`extracted_assets/`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/extracted_assets/) — `app_icon.png`, `apkm_info.json`, `assets/solver.js`, `assets/parser_templates.json`, `assets/exit_intent_vocab.json`, `assets/fallbackAssetMapping.json`, `res/raw/cvf_dark_theme.js`, `res/raw/nativehost.js`.
