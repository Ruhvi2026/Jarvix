# 13 — Authentication & Security Architecture

> **Research Boundary:** This section documents observable authentication mechanisms, transport policies, and binary hardening postures strictly for architectural understanding and JarviX defensive design. No credentials were extracted, no protection was bypassed, and no vulnerability scanning was performed.

---

## 1. Identity & Authentication Mechanisms (`VERIFIED`)

| Mechanism | Components Observed | Architectural Role |
| :--- | :--- | :--- |
| **Amazon MAP SDK (Mobile Auth Platform)** | `com.amazon.identity.auth.device.*` (1,226 classes), `AuthPortalUIActivity`, `MAPProxyService` (`:alexa_authservice`), `CrossAppContextProvider`, `BootstrapSSOService` | Handles OAuth2 / Login with Amazon (LWA), token refresh, isolated auth process (`MAPIsolateApplication=true`), and cross-app Amazon SSO (`BOOTSTRAP_SSO`). |
| **Chrome Custom Tabs OAuth Flow** | `CustomTabProxyActivity` (`com.amazon.mobile.identity.verification://amazon.com/CloseInAppBrowser`) | Secure external browser OAuth portal flow without exposing credentials to an embedded WebView. |
| **AndroidX Credential Manager & Google Sign-In** | `androidx.credentials.*` (503 classes), `CREDENTIAL_MANAGER_QUERY_CANDIDATE_CREDENTIALS`, `SignInHubActivity` | Modern OS Passkey / saved-credential integration. |
| **Biometric Authentication** | `androidx.biometric.BiometricPrompt`, `USE_BIOMETRIC`, `USE_FINGERPRINT` | Local user verification gate (e.g., voice purchasing or sensitive profile actions). |
| **Authenticated Request Signing** | `AlexaRequestAuthenticator`, `MAPAuthenticatedURLConnectionFactory`, `NetworkModule_ProvideCookieAuthInterceptorFactory` | OkHttp / URLConnection interceptors injecting MAP bearer tokens / cookies automatically. |
| **Device Provisioning Crypto** | `AuthenticatedEcdheTrustNegotiator`, `UnauthenticatedJPAKETrustNegotiator`, `BouncyCastle` (3,465 classes) | ECDHE and J-PAKE key exchange during Echo/Matter BLE & SoftAP onboarding (`com.amazon.whisperjoin.*`). |

---

## 2. Transport & Network Security (`VERIFIED`)

From [network_security_config_prod.txt](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/network_security_config_prod.txt):
- **Global HTTPS Enforcement:** `<base-config cleartextTrafficPermitted="false">` trusting only `system` CAs (`mozilla_rootca_certs.crt` also bundled for embedded stacks like PJSIP/native TLS).
- **Scoped Local Cleartext Exceptions:** Only `10.201.126.241` and `192.168.11.1` allow cleartext HTTP — strictly for direct Wi-Fi SoftAP onboarding with headless Echo hardware before cloud registration.
- **Debug Overrides:** `<debug-overrides>` trusts `user` certificates (ignored in release builds unless `android:debuggable="true"`).

---

## 3. Native Binary & IPC Hardening (`VERIFIED` via REA `inspect_binary_hardening`)

| Control | Observed State | Evidence |
| :--- | :--- | :--- |
| **ELF Stack & Memory Protections** | `NX` enabled, `Full RELRO` (`PT_GNU_RELRO` + `BIND_NOW`), `Stack Protector` (`__stack_chk_fail`), Stripped (`SHT_SYMTAB` absent) | Verified on `libpryon_lite-PRL2000.so` (`ev_3e599383...`) and `libblueshift-audioprocessing.so` (`ev_b1f652f3...`) |
| **ARM64 BTI / PAC** | Disabled (`aarch64_bti_pac: disabled`) | Observed in REA binary hardening output |
| **IPC Permission Guards** | 35 custom permissions mostly `signature` (`0x2`) or `signature|privileged` (`0x3`) | Protects wake-word, directive processing (`SEND_ALEXA_DIRECTIVE`), RTVI capture (`BIND_CAPTURE_CONTROLLER`), and auth SDK activities |
| **Backup Protection** | `android:allowBackup="false"` | Prevents ADB/cloud extraction of SQLCipher DBs and auth caches |
| **Unusual Exported Surface (`OBSERVED`)** | `IntentionalCrashActivity` (`exported="true"`), `CallingContentProvider` (`exported="true"`, no read/write perm declared) | Worth noting as defensive hygiene for JarviX: keep test/diagnostic activities out of release manifests |
