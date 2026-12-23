# Amazon Alexa APK Reverse Engineering & JarviX Architecture Research Index

**Target Application:** Amazon Alexa (`com.amazon.dee.app`)  
**Analyzed Release:** `2.2.739222.0` (`versionCode: 967522205`, post date `2026-12-05`)  
**Target Variant:** `arm64-v8a`, `480-640dpi` (`xxhdpi` + `xxxhdpi`), Android 10+ (`minSdk 29`, `targetSdk 37`)  
**Research Purpose:** Architectural and functional reference for designing and evolving **JarviX** (Android AI Assistant)  
**Scope Constraint:** Static artifact analysis and architectural documentation only. No JarviX source code was modified, no original APK was altered, and no live runtime/emulator execution was performed.

---

## Confidence & Epistemic Labeling Convention

Every technical finding across all 23 documents uses one of four strict evidence labels:

| Label | Definition |
| :--- | :--- |
| **VERIFIED** | Directly confirmed across multiple static tools (e.g., `aapt2` manifest/resource dump + `rea` MCP inspection + DEX binary/ZIP inspection) with exact matching identifiers or hashes. |
| **OBSERVED** | Directly seen in a single static artifact (manifest XML, DEX class/string table, `.so` ELF exports, `.onnx` binary tokens, or JSON/JS assets) without runtime execution proof. |
| **INFERRED** | Technical conclusion derived from combining multiple observed static artifacts (e.g., inferring runtime pipeline flow from JNI signatures + service declarations + asset files). |
| **UNKNOWN** | Cannot be established statically from the APK (e.g., server-side LLM/NLU orchestration, private API request/response schemas behind Hermes bytecode or stripped native code, runtime memory/CPU curves, or live UI screenshots without an attached Android device). |

---

## Complete Document Index

| # | Document | Focus Area |
| :--- | :--- | :--- |
| 00 | [00_README_AND_ANALYSIS_INDEX.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/00_README_AND_ANALYSIS_INDEX.md) | Master index, scope, epistemic rules, and workspace layout |
| 01 | [01_APPLICATION_PROFILE.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/01_APPLICATION_PROFILE.md) | Package identity, SDK versions, ABIs, locales, tech stack, and signing summary |
| 02 | [02_APK_STRUCTURE_AND_MANIFEST.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/02_APK_STRUCTURE_AND_MANIFEST.md) | Split APK layout, 20 DEX files, 49 `.so` libs, manifest components, `<queries>`, metadata |
| 03 | [03_COMPLETE_FEATURE_INVENTORY.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/03_COMPLETE_FEATURE_INVENTORY.md) | Evidence-verified catalog of Alexa's primary, secondary, hidden, and settings features |
| 04 | [04_SCREEN_AND_UI_UX_ANALYSIS.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/04_SCREEN_AND_UI_UX_ANALYSIS.md) | Hybrid RN+Compose+XML UI, 338 Alexa layouts, colors, typography, states, screenshot gap |
| 05 | [05_NAVIGATION_AND_USER_WORKFLOWS.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/05_NAVIGATION_AND_USER_WORKFLOWS.md) | Deep links, App Links, home screen widgets, Quick Settings, text sharing, and flows |
| 06 | [06_VOICE_ASSISTANT_ANALYSIS.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/06_VOICE_ASSISTANT_ANALYSIS.md) | End-to-end voice lifecycle, Pryon wake word, Silero VAD, DSP, barge-in, directives |
| 07 | [07_SPEECH_TO_TEXT_AND_TEXT_TO_SPEECH.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/07_SPEECH_TO_TEXT_AND_TEXT_TO_SPEECH.md) | Streaming ASR, TTA text fallback, SpeechSynthesizer, accessory TTS, exit-intent GRU |
| 08 | [08_ANDROID_SYSTEM_INTEGRATION.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/08_ANDROID_SYSTEM_INTEGRATION.md) | Notifications, Telecom, Bluetooth/Companion, Media3, Location, CameraX, Matter |
| 09 | [09_PERMISSIONS_AND_BACKGROUND_SERVICES.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/09_PERMISSIONS_AND_BACKGROUND_SERVICES.md) | All 119 permissions, 35 custom permissions, 20 FGS declarations, WorkManager/JobService |
| 10 | [10_INTERNAL_ARCHITECTURE_ANALYSIS.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/10_INTERNAL_ARCHITECTURE_ANALYSIS.md) | Multi-process topology, CapabilityAgent pattern, DI, React Native New Arch + Compose |
| 11 | [11_API_AND_NETWORK_ANALYSIS.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/11_API_AND_NETWORK_ANALYSIS.md) | Regional AVS/Alexa endpoints, ARCUS remote config, OkHttp/Ktor/WebRTC/SIP, TLS |
| 12 | [12_DATABASE_AND_LOCAL_STORAGE.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/12_DATABASE_AND_LOCAL_STORAGE.md) | SQLCipher, Room, DataStore, ContentProviders, and FileProviders |
| 13 | [13_AUTHENTICATION_AND_SECURITY.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/13_AUTHENTICATION_AND_SECURITY.md) | Amazon MAP SDK, BiometricPrompt, Credential Manager, NetworkSecurityConfig, ELF hardening |
| 14 | [14_AI_ASSISTANT_BEHAVIOUR.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/14_AI_ASSISTANT_BEHAVIOUR.md) | Alexa+ (`ra`), RTVI multimodal capture, LayoutSolver cards, exit-intent & error UX |
| 15 | [15_THIRD_PARTY_SDK_AND_DEPENDENCIES.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/15_THIRD_PARTY_SDK_AND_DEPENDENCIES.md) | Complete dependency inventory from 148,387 DEX classes and 49 native `.so` files |
| 16 | [16_PERFORMANCE_AND_RESOURCE_ANALYSIS.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/16_PERFORMANCE_AND_RESOURCE_ANALYSIS.md) | APK/DEX/asset/native bloat breakdown and comparison against JarviX design targets |
| 17 | [17_LIMITATIONS_AND_TECHNICAL_FINDINGS.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/17_LIMITATIONS_AND_TECHNICAL_FINDINGS.md) | Explicit static-only boundaries, missing JADX/device tooling, and open unknowns |
| 18 | [18_JARVIX_FEATURE_ADOPTION_MATRIX.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/18_JARVIX_FEATURE_ADOPTION_MATRIX.md) | Adopt / Redesign / Reject matrix tailored to JarviX Standard & Power Editions |
| 19 | [19_JARVIX_TECHNICAL_RECOMMENDATIONS.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/19_JARVIX_TECHNICAL_RECOMMENDATIONS.md) | Concrete Android architecture, Silero VAD, directive bus, and OSS alternatives |
| 20 | [20_JARVIX_IMPLEMENTATION_REQUIREMENTS.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/20_JARVIX_IMPLEMENTATION_REQUIREMENTS.md) | Component, permission, frontend, and backend specs preserving existing JarviX code |
| 21 | [21_RESEARCH_EVIDENCE_AND_REFERENCES.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/21_RESEARCH_EVIDENCE_AND_REFERENCES.md) | REA Evidence IDs, SHA-256 digests, local evidence dumps, and extracted asset paths |
| 22 | [22_FINAL_REVERSE_ENGINEERING_REPORT.md](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/22_FINAL_REVERSE_ENGINEERING_REPORT.md) | Executive synthesis, key findings, research gaps, and JarviX next steps |

---

## Subfolder Organization

- [`evidence/`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/) — Structured outputs generated during analysis (`manifest_parsed.json`, `manifest_components_full.txt`, `manifest_highlights.txt`, `resources_summary.json`, `dex_summary.json`, `alexa_urls_sample.txt`, `base_badging.txt`, `network_security_config*.txt`).
- [`extracted_assets/`](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/extracted_assets/) — Extracted non-executable reference assets (`app_icon.png`, `apkm_info.json`, `assets/exit_intent_vocab.json`, `assets/parser_templates.json`, `assets/fallbackAssetMapping.json`, `assets/solver.js`, `res/raw/nativehost.js`, `res/raw/cvf_dark_theme.js`).
