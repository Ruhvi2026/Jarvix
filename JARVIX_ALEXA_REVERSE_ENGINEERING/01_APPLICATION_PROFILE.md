# 01 — Application Profile

## 1. Identity & Build Metadata (`VERIFIED`)

Sources: `New folder/info.json`, `aapt2 dump badging base.apk` ([base_badging.txt](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/base_badging.txt)), REA `inspect_apk_signature` (`ev_c8d503e1...`).

| Attribute | Value | Confidence |
| :--- | :--- | :--- |
| **Application Name** | `Amazon Alexa` | VERIFIED |
| **Package Name** | `com.amazon.dee.app` | VERIFIED |
| **Version Name** | `2.2.739222.0` | VERIFIED |
| **Version Code** | `967522205` | VERIFIED |
| **Post / Build Timestamp** | `2026-12-05 18:46:22` (APKM metadata) | OBSERVED |
| **Application Class** | `com.amazon.dee.app.android.AndroidAlexaApplication` | VERIFIED |
| **App Component Factory** | `androidx.core.app.CoreComponentFactory` | VERIFIED |
| **Minimum SDK** | API `29` (Android 10) | VERIFIED |
| **Target SDK** | API `37` (Android 17 preview/codename `'17'`) | VERIFIED |
| **Compile SDK** | API `37` (`platformBuildVersionCode='37'`, `platformBuildVersionName='17'`) | VERIFIED |
| **Supported Screens** | `small`, `normal`, `large`, `xlarge` (`supports-any-density: true`) | VERIFIED |
| **Bundle Format** | Android App Bundle split APK set (`.apkm` extracted splits) | VERIFIED |
| **Base APK SHA-256** | `d2a9bc0990e9fc6034346c8edb5cb49900e95bee5bc9d04dd3cf4b10a3bda247` | VERIFIED |

---

## 2. Split Configuration & Hardware Targets (`VERIFIED`)

| Split File | Role | Size (Disk) | Key Contents |
| :--- | :--- | :---: | :--- |
| `base.apk` | Core manifest, DEX code, assets, fallback resources | 330.02 MB | 20 DEX files, `assets/index.bundle.hbc`, ONNX models, Pryon models |
| `split_config.arm64_v8a.apk` | 64-bit ARM native libraries | 138.48 MB | 49 `.so` ELF64 AArch64 shared libraries |
| `split_config.xxhdpi.apk` | 480 dpi visual resources | 2.61 MB | 642 files (`res/` drawables + `resources.arsc`) |
| `split_config.xxxhdpi.apk` | 640 dpi visual resources | 3.10 MB | 640 files (`res/` drawables + `resources.arsc`) |

- **ABI Support (`VERIFIED`):** Exclusively `arm64-v8a` in this bundle (`requiredSplitTypes="base__abi,base__density"`).
- **Locale Coverage (`VERIFIED`):** 78 base language codes in `info.json` and 140+ locale qualifiers in `base.apk` (`bn`, `bn-IN`, `hi`, `hi-IN`, `ta-IN`, `te-IN`, `mr-IN`, `kn-IN`, `ml-IN`, `en-IN`, `en-US`, `en-GB`, `ja-JP`, `zh-CN`, etc.).

---

## 3. Programming Languages & Frameworks (`VERIFIED` / `OBSERVED`)

| Layer | Technologies Identified | Evidence Source |
| :--- | :--- | :--- |
| **Native Android Core** | **Kotlin** (Coroutines, Serialization, Reflect) + **Java** | `dex_summary.json`: `kotlin.reflect` (2,014), `kotlinx.coroutines` (1,206), `kotlinx.serialization` (377) |
| **Modern Native UI** | **Jetpack Compose + Material 3** | `androidx.compose` (20,366 classes), Material Icons (11,409), `m3_*` / `m3expressive_*` XMLs |
| **Legacy Native UI** | Android Views, AppCompat, Material Components, ConstraintLayout | 730 `res/layout/` XMLs, `androidx.appcompat`, `androidx.constraintlayout` |
| **Cross-Platform UI** | **React Native (New Architecture: Fabric + TurboModules) + Expo + Hermes** | `assets/index.bundle.hbc` (118.31 MB, HBC v96), `libalexamobilereactnative.so`, `libhermes.so`, `expo.modules` (1,695 classes) |
| **Card / Multimodal UI** | **APL (Alexa Presentation Language)** + Dynamic JS Grid Solver | `libapl-jni.so` (6.35 MB), `com.amazon.apl.android` (792 classes), `assets/solver.js` |
| **Native C/C++ Engine** | NDK `libc++_shared.so`, ONNX Runtime, Pryon Lite, WebRTC, PJSIP, SQLCipher, Matter CHIP | `split_config.arm64_v8a.apk` (49 `.so` files, 138.1 MB uncompressed) |
| **Hybrid Web Views** | Android WebView / Chrome Custom Tabs + JS theme bridges | `res/raw/cvf_dark_theme.js`, `res/raw/nativehost.js`, `CustomTabProxyActivity` |

---

## 4. APK Signing Posture (`OBSERVED` via REA `inspect_apk_signature`)

- **Base APK (`ev_c8d503e1...`):** Signed with **APK Signature Scheme v2** and **v3** (strongest scheme: `v3`), with `v1` absent and `source_stamp` present (`https://play.google.com/store`, `STAMP_TYPE_DISTRIBUTION_APK`).
- **Certificate SHA-256:** `2f19adeb284eb36f7f07786152b9a1d14b21653203ad0b04ebbf9c73ab6d7625` (identical across `base.apk` and `split_config.arm64_v8a.apk`, `ev_e0ebff77...`).
- **Limitation (`UNKNOWN`):** Static inspection verifies digest self-consistency across bytes, not cryptographic chain trust against Amazon's private key or Play Store provenance.
