# 10 — Internal Architecture Analysis

## 1. Multi-Process Architecture (`VERIFIED`)

Instead of running everything in a single heavyweight JVM process, Alexa isolates long-lived or crash-prone domains into **6+ dedicated OS processes** ([manifest_components_full.txt](file:///C:/Users/INDIA/Desktop/JarviX/JARVIX_ALEXA_REVERSE_ENGINEERING/evidence/manifest_components_full.txt)):

```mermaid
flowchart TB
    Main["Main Process (com.amazon.dee.app): RN/Hermes UI, Compose, Alexa+ ra, Calling, Matter"]
    AlexaProc[":alexa Process: AlexaService, AlexaUIActivity, TtaActivity, Pryon WakeWord, AudioProviderManager"]
    NLS[":alexa_accessory_nls Process: PhoneNotificationListenerService"]
    Auth[":alexa_authservice Process: MAPProxyService"]
    Leader[":alexa_leaderselection Process: LeaderSelectionService (Multi-app Arbitration)"]
    Presence[":AlexaPresenceForegroundService Process: BLE Presence Detection"]
    Accessory["Accessory Process (@0x7f14003e): AlexaAccessoryService, KotaJobScheduler"]

    Main <-->|"AIDL / Binder / ContentProvider"| AlexaProc
    Main <-->|"Broadcast / IPC"| NLS
    Main <-->|"Auth IPC"| Auth
    Main <-->|"IPC"| Accessory
```

**Why this matters for JarviX:** Isolating the persistent wake-word/voice service (`:alexa`) from the 118 MB React Native UI process prevents UI memory spikes from triggering OS LMK (Low Memory Killer) against the background assistant, and keeps the background voice process lighter when UI is closed.

---

## 2. Capability Agent & Directive Pattern (`VERIFIED`)

DEX and manifest inspection proves Alexa implements a **modular Capability Agent architecture** modeled on AVS (Alexa Voice Service):
- Every assistant skill/capability registers a dedicated `Service` accepting `com.amazon.alexa.ACTION_PROCESS_DIRECTIVE` (e.g., `AlertsCapabilityAgentService`, `NavigationCapabilityAgentService`, `LiveViewControllerCapabilityAgentService`, `ConversationCapability`, `PersonalityCapability`, `RecommendationCapability`, `ShortcutsCapabilityAgentService`, `RTVICapabilityAgentService`, `CommsCapabilityAgent`).
- A central assistant core (`com.amazon.alexa.assistant.*`, 4,874 DEX classes) dispatches `Directive` objects (`Directive$Header`, `Directive$Endpoint`, `DirectiveAttachment`) to matching handlers, tracks lifecycle/cancellation (`DirectiveCancellationReason`), and reports `ExceptionEncounteredError` back if execution fails.
- Notice `V2` services (`AlertsCapabilityAgentServiceV2`, `BenefitCapabilityV2`, `RTVICapabilityAgentServiceV2`, etc.) coexisting alongside V1 services — evidence of an ongoing **in-place migration** from legacy `AlexaService` (`:alexa` process) to the newer Kotlin-first `com.amazon.alexa.assistant.*` / `AssistantService` architecture in the main process!

---

## 3. Dependency Injection, Concurrency & Modularity (`VERIFIED`)

- **DI:** **Dagger 2** (`dagger.internal` 1,023 classes, `*_Factory` & `*_MembersInjector` across `dee.app.dependencies.*` and feature modules).
- **Concurrency:** **Kotlin Coroutines** (`1,206` classes, `Continuation` parameters in capability agents) coexisting with **RxJava 3** (`1,560` classes), legacy **RxJava 1** (`651` classes), and `AutoValue` (`1,292` classes).
- **React Native New Architecture Bridge (`VERIFIED` via REA `ev_3bd6832c...`):** `libalexamobilereactnative.so` exports `registerComponents`, `javaModuleProvider`, and `cxxModuleProvider` using **Fabric** and **TurboModules** (`LocationRequestTurboModuleDelegate`, `TapLatencyModule`), bridging JS UI to native Kotlin modules (`com.amazon.dee.app.elements.bridges.*`).
- **Multi-App Leader Selection (`OBSERVED`):** `com.amazon.leaderselection.LeaderSelectionService` + `leader_selection_registration.json` (`{"role":"CANDIDATE","version":"0.1.0"}`) arbitrates which Amazon app on a device handles voice/wake-word triggers when multiple Amazon apps (e.g., Shopping, Tablet Voice, Alexa) are installed.
