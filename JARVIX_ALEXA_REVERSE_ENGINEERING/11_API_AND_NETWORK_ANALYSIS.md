# 11 — API & Network Analysis

## 1. Observed Endpoints & Domains (`VERIFIED`)

Sources: `res/xml/network_security_config_prod.txt`, `res/raw/default_config.json`, and 465 URLs extracted from DEX string tables ([alexa_urls_sample.txt](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/alexa_urls_sample.txt)).

| Service / Subsystem | Observed Host / Endpoint | Protocol / Notes |
| :--- | :--- | :--- |
| **AVS Voice & Directives** | `avs-alexa-na.amazon.com`, `avs-alexa-eu.amazon.com`, `avs-alexa-fe.amazon.com` (+ `-13-` variants) | HTTPS / HTTP2 streaming voice & directive downchannel |
| **Alexa Mobile API & Artifacts** | `api.amazonalexa.com`, `api.eu.amazonalexa.com`, `api.fe.amazonalexa.com` (`/v2/deviceArtifacts/`) | REST APIs + DAVS wake-word/artifact downloads |
| **Device Gateway (A2Z)** | `alexa.na.gateway.devices.a2z.com`, `alexa.eu.gateway.devices.a2z.com`, `alexa.fe.gateway.devices.a2z.com` | Regional device & Alexa+ gateway |
| **Alexa+ / Conversational AI** | `https://metis-preview.amazon.com/api/chat` (`OBSERVED` in DEX) | Chat / conversational endpoint (`metis-preview`) |
| **Alexa Mobile Web / SPA** | `https://alexa.amazon.com/spa/index.html`, `pitangui.amazon.com`, `layla.amazon.com`, `seamus.amazon.com`, `alexa.amazon.in` | Regional web portal & deep-link surfaces |
| **Comms & Messaging (ACMS)** | `https://alexa-comms-mobile-service-na.amazon.com` | Contacts, presence, messaging (`default_config.json`) |
| **VoIP / SIP Signaling** | `sips:prod.amcs-tachyon.com:443` | Encrypted SIP over TLS (`libpjsua2.so`) |
| **Media Storage (Messages/Sounds)** | `https://project-wink-mss-na.amazon.com` | Voice messages, announcements, sound effects |
| **APL Assets CDN** | `https://arl.assets-v2.apl-alexa.com/packages/%s/%s/document.json` | Remote APL layouts, icons, styles, viewport profiles |
| **Speaker Verification (MLIS)** | `https://mlis.amazon.com/v1`, `mlis.amazon.eu/v1`, `mlis.amazon.co.jp/v1` | Voice ID enrollment utterance upload |
| **Remote Config (ARCUS)** | `https://arcus-uswest.amazon.com` | Dynamic feature & endpoint segmentation (`default_config.json`) |
| **Device Setup / FFS / Pairing** | `https://dss-na.amazon.com`, `https://devicepairing.amazon.com`, `https://credential-locker-service.amazon.com` | Wi-Fi locker, Echo setup, SoftAP (`10.201.126.241`, `192.168.11.1`) |
| **Amazon Drive / Photos** | `https://drive.amazonaws.com/drive/v1/` & `v2/` | Ambient mode / background photo sync |
| **Telemetry & Crash Reporting** | `https://det-ta-g7g.amazon.com/DETLogServlet`, `https://event.prod.bugsnag.alexa-mobile.amazon.dev` | Amazon DET telemetry & self-hosted Bugsnag endpoint |
| **3P Attribution & Maps** | `https://api.branch.io/`, `https://api.mapbox.com/sdk-sessions/v1` | Branch deep links & Mapbox telemetry |

---

## 2. Networking Stack (`VERIFIED`)

| Component | Usage in APK | Evidence |
| :--- | :--- | :--- |
| **OkHttp 3** | Primary HTTP/HTTP2 transport (`OkHttpClientWrapper`, Fresco `OkHttpNetworkFetcher`, Bugsnag OkHttp tracing) | `dex_summary.json` (`okhttp` classes) |
| **Retrofit 2** | Typed REST service interfaces (`retrofit2.*`) | `dex_summary.json` |
| **Ktor Client** | Kotlin multiplatform/modern HTTP/WebSocket client (`io.ktor.client.request` — 426 classes) | `dex_summary.json` |
| **AWS IoT MQTT (Paho)** | Real-time IoT pub/sub & smart-home messaging (`AWSIotMqttSubscriptionStatusCallback`, `org.eclipse.paho.client.mqttv3`) | `dex_summary.json` |
| **WebRTC & PJSIP** | Low-latency audio/video calling, smart-home camera live view, RTVI (`org.webrtc`, `libjingle_peerconnection_so.so`, `libpjsua2.so`, `librtcsc-jni.so`) | `split_config.arm64_v8a.apk`, DEX |
| **Firebase Cloud Messaging (FCM)** | Push notifications & wakeups (`FirebaseMessageHandler`) | `AndroidManifest.xml` |
| **Serialization** | Jackson (`808` classes), `kotlinx.serialization` (`377`), Protobuf, Amazon Ion (`359`), Coral (`2,142`) | `dex_summary.json` |

---

## 3. Limitations (`UNKNOWN`)

Exact JSON/Protobuf request payloads, HTTP headers, WebSocket frame schemas, and retry/backoff constants inside obfuscated/compiled bytecode or Hermes `index.bundle.hbc` were not extracted without JADX decompilation or runtime packet capture.
