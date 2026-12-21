# Project Plan

Jarvix - Your Autonomous AI Companion. An Android application for an autonomous AI companion featuring AI chat/voice interactions, task automation, intelligent assistance, futuristic dark theme UI matching the Jarvix branding (sleek dark design, blue/orange accent glow).

## Project Brief

# Project Brief: Jarvix - Universal Autonomous AI Companion

**Product Vision:** A Universal Autonomous AI Agent that is model-agnostic and app-agnostic. It understands natural language goals, plans step-by-step executions, interacts with Android UI like a human (tap, type, swipe), verifies steps, and recovers from failures. Includes Recursive Self-Improvement (RSI) and a futuristic dark theme UI matching Jarvix branding (sleek dark design, blue/orange accent glow).

## Features

1. **Multi-modal Natural Language Interface:** Supports multi-language text and voice input (Bengali, English, mixed) to understand high-level user goals and translate them into actionable plans.
2. **Autonomous Execution & Device Control:** Human-like phone control (launch apps, observe UI semantics, dispatch gestures) that executes multi-app workflows without hardcoded app integrations.
3. **Core Execution Loop with Verification:** A strict Plan -> Execute -> Observe -> Verify loop that respects OS permissions, verifies outcomes before proceeding, and recovers from failures.
4. **State Persistence & 5-Tier Memory:** Working, Episodic, Semantic, Procedural, and System memory engines ensuring long-running tasks are resumable.

## High-Level Tech Stack

* **Language:** Kotlin
* **UI Framework:** Jetpack Compose
* **Navigation & Adaptive Strategy:** Jetpack Navigation 3 (state-driven) and Compose Material Adaptive library.
* **Concurrency:** Kotlin Coroutines & Flow (for AI Orchestrator and Workflow Engine).
* **System Interaction:** Android AccessibilityService API (for observing UI semantics and dispatching human-like phone control gestures).
* **Local Persistence:** Room Database & Jetpack DataStore (explicitly required for the 5-Tier Memory Engine and long-running State Persistence).

## Implementation Steps

### Task_1_SetupUI: Set up project dependencies, Navigation 3, and futuristic dark theme (blue/orange accents) UI skeleton.
- **Status:** COMPLETED
- **Updates:** Dependencies for Compose, Navigation 3, Room, DataStore added. Dark theme with blue/orange accents created. Basic state-driven navigation graph set up using Navigation 3 NavDisplay.
- **Acceptance Criteria:**
  - Dependencies for Compose, Nav3, Room, DataStore added
  - Dark theme with blue/orange accents created
  - Basic navigation graph set up

### Task_2_MemoryEngine: Implement the 5-Tier Memory Engine using Room Database and Jetpack DataStore for state persistence.
- **Status:** COMPLETED
- **Updates:** Room entities and DAOs created for Working, Episodic, Semantic, and Procedural memory. SystemMemoryDataStore created using Jetpack DataStore. Database and CRUD operations implemented and verified.
- **Acceptance Criteria:**
  - Room database set up for 5-tier memory
  - DataStore implemented for system memory
  - Basic CRUD operations working

### Task_3_AccessibilityControl: Implement Android AccessibilityService to observe UI semantics and dispatch human-like gestures.
- **Status:** COMPLETED
- **Updates:** JarvixAccessibilityService implemented to observe UI nodes via onAccessibilityEvent. Added dispatchTap and dispatchSwipe methods using GestureDescription. Service declared in AndroidManifest.xml with appropriate configuration.
- **Acceptance Criteria:**
  - AccessibilityService declared in Manifest
  - Service can observe UI nodes
  - Service can dispatch tap and swipe gestures

### Task_4_AIOrchestrator_UI: Build the AI Orchestrator with Coroutines/Flow, multi-modal input UI (text/voice), and core execution loop.
- **Status:** COMPLETED
- **Updates:** AIOrchestrator ViewModel created with Coroutines/StateFlow for the Plan-Execute-Observe-Verify loop. ChatScreen updated with multimodal text/voice input UI and execution state display. Integrated with AccessibilityService via AccessibilityCommandBus using SharedFlow.
- **Acceptance Criteria:**
  - Input UI accepts text and voice
  - Core execution loop logic (Plan-Execute-Observe-Verify) implemented
  - Integrated with AccessibilityService

### Task_6_Remediation_And_Integration: Implement Phase A-D: Clean Gradle dependencies, setup DeviceController, ExecutionRouter, ShizukuDeviceAdapter, and MobileRunBridgeAdapter. Refactor AccessibilityService for real UI tree, upgrade AIOrchestrator, and fix Nav 3/Voice Input.
- **Status:** COMPLETED
- **Updates:** Completed Phase A-D remediation:
- **Acceptance Criteria:**
  - DeviceController and ExecutionRouter implemented
  - ShizukuDeviceAdapter and MobileRunBridgeAdapter integrated
  - AIOrchestrator uses real state machine without delays
  - JarvixAccessibilityService captures real UI tree

### Task_7_RunAndVerify: Phase E: Write unit tests for Orchestrator, Router, and Memory modules. Run and verify the complete MVP. Instruct critic_agent to verify stability, UI fidelity, and requirement alignment.
- **Status:** COMPLETED
- **Updates:** All unit tests passed (4/4 tests). Successfully deployed and verified on physical device (daonofhemzzprofm). Zero crashes, Dashboard UI, Navigation 3 bottom bar tabs, and Voice/Text Chat functionality verified working.
- **Acceptance Criteria:**
  - Unit tests for Orchestrator, Router, and Memory pass
  - App builds and runs successfully
  - App does not crash
  - Make sure all existing tests pass
- **Duration:** N/A

