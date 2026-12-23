# Jarvix Standard & Power Edition — Distribution and Release Plan

**Document type:** Engineering, release, website and distribution implementation plan  
**Project:** Jarvix Android AI Agent  
**Recommended strategy:** Standard Edition on Google Play + independently distributed Power Edition APK  
**Power APK hosting:** GitHub Releases  
**Download website:** GitHub Pages initially; optional custom domain later  
**Priority:** Free-first, secure signing, clear user consent, preserve existing Jarvix functionality  
**Status:** Planning only — no Gradle flavor, APK, website, release, signing key or Play listing has been created by this document.

---

## 1. Executive recommendation

Use two genuinely separate Android applications built from a shared codebase where practical:

1. **Jarvix Standard** — the Google Play distribution. It contains features that have been designed and reviewed for Google Play compliance, such as conversation, AI provider configuration, voice/STT, memory, the in-app WebView Browser Agent, remote browser capabilities, and approved integrations.
2. **Jarvix Power** — an independently installed application distributed from a dedicated Jarvix website, with its own package ID, signing identity, release process, permission onboarding and update path. It may include advanced device-control capabilities only after their Android and distribution-policy requirements have been reviewed.

The two editions may share reusable source modules, backend account services and user-approved memory/preferences. They must remain separate apps with separate permission boundaries.

**Do not implement the proposed OBB-style APK download/installation from inside the Play Store Standard app.** Do not make Standard download, install, enable, remotely control or act as an installer/launcher for Power. Do not use OBB, Play Asset Delivery, Dynamic Feature Delivery, downloaded DEX/JAR/native code or interpreted scripts to conceal or activate functionality that would not be allowed in the Play edition.

A separately hosted APK is a distribution mechanism, not a Google Play policy exemption. Power must be a genuinely standalone product, with its own transparent website, user-initiated installation, permission disclosures and compliance review. Google Play may still assess linked experiences, promotion, functionality and developer behavior. Obtain written policy guidance before release; this plan is not a guarantee of Play approval.

---

## 2. Product boundaries

### 2.1 Jarvix Standard — Google Play

Planned feature scope, subject to policy review:

- AI conversation and provider configuration.
- AI Provider Manager with supported cloud/local options.
- Bengali, English, Banglish and other supported STT options.
- Existing Memory foundations and user-controlled data management.
- Embedded WebView Browser Agent.
- Optional remote Headless Browser service such as a secured Playwright runner.
- Approved API integrations and supported Android intents.
- User-configurable preferences and non-executable skill/configuration data where policy permits.
- Task history, progress, pause/cancel and diagnostics for supported work.

Standard must not contain or download a hidden Power APK, dynamically load restricted executable code, or use a remote companion to perform prohibited automation on its behalf.

### 2.2 Jarvix Power — independent website distribution

Potential feature scope, subject to Android rules and distribution review:

- Advanced Android device-control functionality.
- AccessibilityService, only with proper declaration, clear disclosure, user enablement and permitted use.
- Optional Shizuku integration, only after explicit user-granted permission.
- Cross-app interaction within supported Android capabilities and policy boundaries.
- Advanced Browser + Phone Agent orchestration.
- The same AI Provider Manager/Memory contracts through a properly secured shared backend, if desired.

Power must not bypass Android permission prompts, app/account restrictions, or legal/platform controls. Sideloading does not make prohibited behavior automatically permissible.

### 2.3 Shared features and strict separation

May be shared through common source modules or backend APIs:

- AI provider/model preferences (not raw secrets in logs or shared plaintext storage).
- Account identity and user-approved profile preferences.
- User-approved memory summaries and task metadata.
- Entitlements/version information and public release metadata.

Must remain edition-specific:

- Android package identity.
- APK signing key.
- Manifest permissions and services.
- Device-control execution capability.
- Installation/update lifecycle.
- Local sensitive data and permissions.

**Do not let Standard send device-control commands to Power as a way to perform actions that Standard itself is not allowed to perform.** Shared account/memory synchronization is different from remote-control delegation.

---

## 3. GitHub and website distribution setup

### 3.1 Recommended repository layout

Use separate source and distribution repositories, or a clearly separated website folder if repository permissions and release automation are simpler that way.

Suggested layout:

```text
GitHub Organization / User
│
├── Jarvix                         # Main Android source repository
│   ├── app/                       # Android app source
│   ├── core/                      # Reusable AI, memory, voice, planner modules
│   ├── device-common/             # Shared device contracts, if appropriate
│   ├── device-power/              # Power-only device control code
│   ├── browser-agent/             # Browser domain and runtime contracts
│   ├── docs/
│   └── .github/workflows/         # CI and release workflows
│
├── Jarvix-Power-Website           # GitHub Pages source
│   ├── index.html
│   ├── installation.html
│   ├── privacy.html
│   ├── releases.html
│   ├── security.html
│   └── assets/
│
└── Jarvix-Power-Releases          # Optional release-only repository
    └── GitHub Releases            # Signed APK assets + checksums + notes
```

A third repository is optional. It is acceptable to publish Power APKs as GitHub Releases from the main repository, provided public source/release configuration does not expose secrets and release assets are clearly named. Keep the Pages source and release asset organization understandable.

### 3.2 GitHub Releases — APK storage

For each stable Power release, publish:

- `Jarvix-Power-vX.Y.Z.apk` (or ABI-specific APKs only if the build genuinely requires them).
- `SHA256SUMS.txt` containing the APK SHA-256 hash.
- `release-notes.md` or GitHub Release notes.
- Version/build metadata: version name, version code, package ID, min SDK, target SDK, supported architectures, file size, build commit.
- A short, human-readable permission-change summary.

Do not upload an unsigned APK. Do not publish signing keystores, passwords, API keys, service-account JSON or other secrets.

GitHub Releases is the binary artifact host. It is not the installer; Android Package Installer remains responsible for installation.

### 3.3 GitHub Pages — download website

Start with GitHub Pages at a repository/user Pages URL. A custom domain can be connected later, but is not required for the first release.

Website pages:

1. `index.html` — product overview and latest stable release.
2. `installation.html` — step-by-step Android installation and update instructions.
3. `releases.html` — version history and release notes.
4. `privacy.html` — data collection, memory, AI/cloud usage, accessibility and telemetry disclosures.
5. `security.html` — signing identity, checksum verification, vulnerability reporting and fake-APK warning.
6. `support.html` — support contact and troubleshooting (can be part of another page initially).

Website requirements:

- Responsive mobile-first design.
- Clearly distinguish Standard and Power.
- Display exact package ID and version.
- Show minimum Android version and supported CPU architectures.
- Show APK size and SHA-256 checksum.
- Link directly to the exact GitHub Release asset.
- Provide installation/update guide.
- Explain why Accessibility/Shizuku permissions are requested in Power, if included.
- Include privacy policy and support route.
- Never claim Google Play approval for Power unless it is actually approved.
- Never call the website a Google Play extension or an official Play Store plugin.

### 3.4 Custom domain

Not required initially. Begin with GitHub Pages to avoid hosting expense. Add a custom domain only when the product identity and release process are stable. Configure HTTPS, DNS records, domain ownership and renewal reminders. Keep the GitHub Pages URL as a documented fallback.

---

## 4. APK installation and update flow

### 4.1 Intended user-initiated flow

```text
User opens Jarvix Power Website
          |
          v
Reads product, version and permission details
          |
          v
Taps Download Power APK
          |
          v
Browser downloads APK from GitHub Release
          |
          v
User opens the downloaded APK
          |
          v
Android may ask to allow this install source
          |
          v
Android Package Installer shows confirmation
          |
          v
User taps Install
          |
          v
Power Edition is installed as a separate app
          |
          v
User opens Power and completes onboarding
          |
          v
Power explains required permissions and user enables them in Android Settings
```

### 4.2 What must not be promised

- Do not promise a silent/background APK installation.
- Do not automatically install after download.
- Do not attempt to bypass Android's Package Installer confirmation.
- Do not ask users to disable Play Protect or other device protections.
- Do not use `REQUEST_INSTALL_PACKAGES` in Standard simply to install Power.
- Do not treat a download notification as proof that installation succeeded.

A normal consumer app cannot silently install another APK on ordinary non-managed devices. The user must open the installer and confirm, and Android may require the user to allow that browser/file source to install unknown apps.

### 4.3 Update flow

For Power updates:

1. Website shows the current installed version (if the user checks manually) and latest release.
2. User downloads the new signed APK.
3. Android validates the signature and package identity during update.
4. User confirms update in Package Installer.
5. Existing app data is retained when package ID and signing certificate match and the update is otherwise compatible.

If the signing key changes, the update may fail and users may need a clean reinstall, which can lose local data. Protect the key and test update paths.

### 4.4 Installation troubleshooting

Website should explain common errors:

- “App not installed”: incompatible SDK/ABI, signature mismatch, downgrade, or package conflict.
- “Unknown apps not allowed”: user must permit the chosen browser/file manager as an install source if they choose to proceed.
- “Package appears invalid”: re-download and verify hash; do not encourage disabling device protection.
- Existing Standard app: Power must have a distinct application ID so both can coexist.

---

## 5. Android project / Gradle architecture

### 5.1 Build variants

Use Gradle product flavors or separate application modules only after inspecting the actual current Gradle configuration and source tree. Product flavors are one possible route; separate modules may provide a cleaner manifest/dependency boundary.

Illustrative configuration only:

```kotlin
android {
    flavorDimensions += "edition"

    productFlavors {
        create("standard") {
            dimension = "edition"
            applicationId = "<verified.standard.applicationId>"
        }
        create("power") {
            dimension = "edition"
            applicationId = "<new.unique.power.applicationId>"
        }
    }
}
```

Do not copy these placeholders literally. First inspect the real current `namespace`, `applicationId`, Gradle Plugin, Kotlin version and package identity.

### 5.2 Source-set separation

Suggested:

```text
app/src/main/                 # Common UI/core features safe for both editions
app/src/standard/              # Standard manifest/resources/configuration
app/src/power/                 # Power manifest/resources/configuration
```

Critical checks:

- Standard merged manifest must not declare the Power AccessibilityService or restricted device-control components.
- Standard must not package the Power-only code or dependency transitively.
- Power merged manifest includes only the permissions/services it actually uses.
- Both builds retain correct app labels, icons, deep links, update channels and provider configuration.
- Verify manifest merging output in CI; do not rely only on source manifest inspection.

### 5.3 Package IDs and app coexistence

- Standard keeps its verified current package ID if no migration is planned.
- Power receives a new unique package ID, e.g. an organization-controlled `...power` ID.
- Both may be installed simultaneously.
- Do not share Android app sandbox, private database files or Keystore aliases between apps.
- Use a secure server API for approved shared data. Do not use shared external storage as a credential or memory database.

### 5.4 Dependencies

- Keep common dependencies in common modules/source sets.
- Add Accessibility/Shizuku dependencies and services only to Power where possible.
- Keep browser WebView dependency in Standard if Standard provides the in-app Browser Agent; Power may reuse the same module if needed.
- Keep `uiautomator` and other instrumentation libraries in `androidTest`, not production runtime.
- Do not add a full desktop Playwright/Chromium bundle to the Android APK.
- Pin dependency versions and verify compatibility before upgrades.

---

## 6. Signing, versioning and release security

### 6.1 Separate signing identities

- Standard Play app uses its own Play App Signing identity / configured upload key as required by the Play Console setup.
- Power uses a separate long-lived signing key protected outside the repository.
- Never commit keystore files or passwords to GitHub.
- Store CI signing secrets in protected GitHub Actions secrets or an appropriate secure release system.
- Restrict access to release/signing secrets.
- Create an offline, encrypted backup of the Power signing key and document recovery custody.

### 6.2 Version strategy

Define a consistent version scheme, for example:

- Version name: `1.0.0`, `1.0.1`, `1.1.0`.
- Version code: monotonically increasing integer per application ID.
- Include build commit and build timestamp in release metadata.

Standard and Power can have different version codes because they are separate applications. Document compatible Shared Backend API versions.

### 6.3 Artifact verification

For every Power release:

1. Build from a tagged commit.
2. Sign with the Power release key.
3. Verify APK signature with Android SDK `apksigner`.
4. Verify package ID/version/SDK/ABI using Android build tools.
5. Generate SHA-256 checksum.
6. Test a fresh install and an in-place update from previous stable Power version.
7. Upload APK + checksum + release notes.
8. Confirm website points to the correct asset.

Do not publish release if the signature/package/version checks fail.

---

## 7. Shared AI and Memory backend

A shared backend is optional for the first release, but recommended if the user wants consistent AI settings and user-approved memory across both apps.

### May be shared

- Account ID and authentication.
- AI provider preferences (not exposed provider secrets).
- User-selected model configuration.
- User-approved memory summaries.
- Task summary/history metadata.
- Feature entitlement and release metadata.

### Must not be shared as remote device-control delegation

- Standard must not invoke Power to perform actions Standard is not permitted to perform.
- Do not expose a backend endpoint that turns Standard into a remote controller for Power's AccessibilityService.
- Do not relay arbitrary tap/swipe/type commands from Standard to Power.
- Do not treat the two apps' permissions as interchangeable.

Use TLS, scoped tokens, account-level access checks, revocation, data export/delete controls and sensitive-data redaction.

---

## 8. Google Play policy review checklist

This section is a compliance gate, not a claim of approval.

Before submitting Standard:

- [ ] Standard's core functionality is accurately described in the Play listing.
- [ ] Standard merged manifest contains no unnecessary AccessibilityService or install-package permission.
- [ ] Standard contains no hidden Power APK downloader/installer.
- [ ] Standard does not dynamically load restricted executable code.
- [ ] Standard does not remotely delegate prohibited phone automation to Power.
- [ ] All third-party SDKs and backend functionality are disclosed and compliant.
- [ ] Data Safety form matches actual collection/sharing/retention.
- [ ] Privacy policy describes AI/cloud processing, audio, screen data and memory accurately.
- [ ] Store screenshots and listing do not misrepresent restricted functionality.
- [ ] Linked websites and linked apps have been reviewed for policy implications.
- [ ] Accessibility declarations are reviewed if any Accessibility API use remains in Standard.
- [ ] Written guidance from Google Play policy support is obtained for any ambiguous linked-product model.

Before publishing Power outside Play:

- [ ] Power is a genuinely standalone app with its own identity and functionality.
- [ ] Android Developer Verification / applicable off-Play registration requirements at release time are checked for the target country/device ecosystem.
- [ ] Power's Accessibility use is transparently described and limited to supported purposes.
- [ ] User explicitly enables AccessibilityService in Settings.
- [ ] Shizuku access is explicitly user-granted.
- [ ] Website clearly states Power is not distributed through Google Play unless it later becomes approved there.
- [ ] Signing identity, checksum, privacy policy, permission explanation and support details are published.
- [ ] No instructions tell users to disable Play Protect or security safeguards.

**Important:** Separate APK hosting does not exempt Power from Android platform requirements, applicable law, third-party app terms or distribution rules. Nor does it guarantee that Standard's Play distribution is unaffected if the products are materially linked. Seek written policy guidance before relying on the separation.

---

## 9. CI/CD and release automation

### 9.1 Continuous Integration

For every pull request:

- Run unit tests.
- Run lint/static analysis.
- Build Standard debug variant.
- Build Power debug variant.
- Inspect merged manifests for forbidden/unintended components.
- Check dependency/license report.
- Run automated tests for app IDs and variant-specific permissions.

### 9.2 Power release workflow

On a protected version tag:

1. Checkout exact tag/commit.
2. Build Power release APK.
3. Sign using protected Power signing secrets.
4. Verify signature and APK metadata.
5. Generate SHA-256 file.
6. Run release smoke tests.
7. Create GitHub Release with APK and checksum.
8. Update website's latest-release metadata or fetch the release through a stable build-time process.
9. Publish release notes and known issues.

Keep signing secrets and release permissions protected. Do not have pull-request jobs expose signing credentials.

### 9.3 Website release automation

- GitHub Pages deployment from a protected branch.
- Website obtains release metadata only from the project's trusted release source.
- Validate asset name and URL before publishing.
- If latest release metadata cannot be fetched, show a safe fallback to the Releases page rather than an invented version/download URL.
- Never serve a stale APK while labelling it as the latest release.

---

## 10. Website UI requirements

### Landing page

- Jarvix Power branding and concise product description.
- “Download Power Edition” button linking to the exact GitHub Release APK.
- Current version, release date, APK size, Android minimum version, ABI.
- SHA-256 checksum and verification help.
- Clear distinction from Jarvix Standard on Google Play.
- Explicit note that Power is installed separately and is not a Google Play add-on.

### Installation page

1. Download APK.
2. Open the downloaded file from notification or file manager.
3. If Android asks, allow installation from that source only if the user chooses to proceed.
4. Review Android Package Installer details and tap Install.
5. Open Power.
6. Read permissions onboarding.
7. Enable only permissions the user understands and wants.

Never describe the process as silent or background installation.

### Release page

- Latest stable and previous releases.
- Change log.
- Required Android version.
- SHA-256 checksum.
- Signing/package metadata.
- Known limitations and rollback guidance.

### Privacy and security page

- AI provider/cloud processing.
- Audio/STT handling.
- Accessibility screen data use.
- Memory storage and deletion.
- Logs/diagnostics.
- Third-party services.
- Permission rationale.
- Security contact/reporting procedure.

---

## 11. Testing checklist

### Build and package identity

- [ ] Standard and Power install side by side.
- [ ] Standard and Power have different application IDs.
- [ ] Standard merged manifest has no Power-only service/permission.
- [ ] Power manifest includes only implemented requirements.
- [ ] No accidental Power classes/dependencies packaged in Standard.
- [ ] Both apps launch and update independently.

### Signing and release

- [ ] Power APK is signed.
- [ ] SHA-256 matches the downloaded asset.
- [ ] Fresh install works.
- [ ] Update over prior Power release works.
- [ ] Signature mismatch is rejected and documented.
- [ ] Signing key backup and access policy are verified.

### Installation UX

- [ ] Website opens on Chrome Android.
- [ ] APK downloads from correct GitHub release.
- [ ] User sees Android installer confirmation.
- [ ] Unknown-source approval explanation is accurate.
- [ ] Cancelled installation is handled honestly.
- [ ] No app claims installation succeeded before Android confirms it.

### Policy and permission behavior

- [ ] Standard does not trigger Power installation.
- [ ] Standard cannot remotely invoke Power device actions.
- [ ] Power explains Accessibility and Shizuku purposes.
- [ ] Revoking permission produces safe failure.
- [ ] No permission or Play Protect bypass is attempted.

### Data sharing

- [ ] Shared backend only synchronizes approved data.
- [ ] Tokens are scoped and revocable.
- [ ] Sensitive screen data and secrets are redacted.
- [ ] User can clear/export/delete shared memory as documented.

---

## 12. Step-by-step execution plan

Use the user's established workflow: one phase at a time, one focused task per phase, report after each phase, and wait for explicit approval before continuing. Preserve all current Jarvix features. Do not start with a large refactor.

### Phase 0 — Source and policy baseline

Tasks:
- Inspect current application ID, namespace, Gradle plugins, Kotlin, SDK targets and dependency catalog.
- Inspect all manifest declarations and merged manifest output.
- Confirm existing build/tests/lint results.
- Decide Standard/Power package IDs.
- Create a policy question list for Google Play Support.
- Decide whether the intended Standard/Power relationship is truly independent.

Deliverable: baseline report + ADR for dual edition separation.

### Phase 1 — Build-variant proof of concept

Tasks:
- Create Standard and Power variants/modules.
- Keep current Standard package ID after verification.
- Add a new Power package ID.
- Prove both variants build and can coexist.
- Separate manifests and source sets.
- Verify Standard does not include Power-only services/dependencies.

Deliverable: two debug APKs, merged-manifest evidence, tests. No release signing yet.

### Phase 2 — Shared core boundaries

Tasks:
- Move/reuse AI, STT, memory and planner code into shared modules only where required.
- Keep device-control implementations edition-specific.
- Preserve current database identity and migrations.
- Define shared backend API contracts if cross-edition synchronization is required.
- Ensure Standard cannot remotely control Power.

Deliverable: architecture report, module dependency graph, regression results.

### Phase 3 — Power signing and release pipeline

Tasks:
- Create/protect separate Power signing key.
- Configure CI secrets.
- Build and verify signed Power APK.
- Generate checksum and release metadata.
- Test fresh install and in-place update.

Deliverable: signed test release (not publicly promoted until approval).

### Phase 4 — GitHub Pages website

Tasks:
- Create Pages repository/folder.
- Build mobile-first landing page.
- Add installation, release, privacy and security pages.
- Connect download button to exact GitHub Release asset.
- Validate HTTPS and custom-domain optionality.

Deliverable: staging website and manual QA report.

### Phase 5 — Power onboarding and permission UX

Tasks:
- Add first-run explanation.
- Explain AccessibilityService purpose and visible behavior.
- Request user to enable service through Android Settings.
- Add Shizuku explanation and user-granted flow if included.
- Add permission status diagnostics and revoke handling.
- Add emergency stop/pause controls.

Deliverable: permission UX tests and documentation.

### Phase 6 — Standard Play compliance hardening

Tasks:
- Review manifest and SDK permissions.
- Remove Power installer/downloader and Power remote-control bridges from Standard.
- Review Play listing/screenshots/privacy/Data Safety.
- Review third-party SDK and backend behavior.
- Submit precise questions and design description to Google Play policy support.

Deliverable: compliance checklist and support response record. Do not claim guaranteed approval.

### Phase 7 — Release readiness

Tasks:
- Run full Standard and Power regression suites.
- Verify fresh installs and upgrades.
- Verify signing and checksums.
- Test website download and manual install on multiple Android versions.
- Complete privacy/security and distribution review.
- Publish Standard to Play only when approved; publish Power website release separately.

Deliverable: release report and rollback plan.

---

## 13. Mandatory instructions for the Android Studio coding agent

You are the senior Android/Kotlin engineer implementing the Jarvix dual-edition distribution strategy.

1. Read this entire document and inspect the complete existing Jarvix repository before editing.
2. Do not rewrite the project from scratch.
3. Do not delete or regress existing UI, navigation, voice, AI, memory, Browser Agent, Accessibility, Shizuku, MobileRun, tests or workflows.
4. Do not add Power APK download/install controls to the Google Play Standard app.
5. Do not download or dynamically load restricted executable code in Standard.
6. Do not implement silent/background APK installation.
7. Do not create a Standard-to-Power remote device-control bridge.
8. First perform Phase 0 only and report findings. Do not begin Phase 1 without explicit user approval.
9. Implement one phase at a time; after each phase produce a report and wait for approval.
10. Run tests and inspect merged manifests for every build variant.
11. Keep package IDs and signing identities separate.
12. Never commit signing keys, passwords, API credentials or other secrets.
13. Distinguish source-level implementation from successful build, device test and Play policy approval.
14. If a policy interpretation is uncertain, document the question and stop before implementing a risky distribution flow.

### Required phase report

```text
Phase:
Status: COMPLETE / PARTIAL / BLOCKED / NOT VERIFIED
Base commit:
Files changed:
Variants built:
Application IDs:
Merged manifest review:
Dependencies added/removed:
Features preserved:
Tests run and results:
Signing status (if applicable):
Device installation/update tested:
Policy questions / Google response:
Security/privacy risks:
Known limitations:
Rollback point:
Next phase proposal:
```

---

## 14. Official policy and technical references

Review the latest versions again immediately before submission or release; policies and Android requirements can change.

- Google Play Developer Program Policies: https://play.google.com/about/developer-content-policy/
- Accessibility API policy: https://support.google.com/googleplay/android-developer/answer/10964491
- `REQUEST_INSTALL_PACKAGES` permission policy: https://support.google.com/googleplay/android-developer/answer/12085295
- Device and Network Abuse policy: https://support.google.com/googleplay/android-developer/answer/9888379
- Deceptive Behavior policy: https://support.google.com/googleplay/android-developer/answer/9888077
- Android package installation / unknown app sources: https://developer.android.com/distribute/marketing-tools/alternative-distribution
- Android app signing: https://developer.android.com/studio/publish/app-signing
- Android Gradle build variants: https://developer.android.com/build/build-variants
- GitHub Releases: https://docs.github.com/en/repositories/releasing-projects-on-github/about-releases
- GitHub Pages: https://docs.github.com/en/pages/getting-started-with-github-pages/about-github-pages

---

## 15. Final decision record

**Recommended implementation:**

- Keep Jarvix Standard as a Play-oriented, independently compliant app.
- Build Jarvix Power as a separate Android application with its own package ID, signing identity, permissions, website distribution and update pipeline.
- Host signed Power APKs in GitHub Releases.
- Host a clear, mobile-friendly download/install website with GitHub Pages initially.
- Let the user initiate APK download and confirm installation in Android Package Installer.
- Do not make Standard install or remotely operate Power to bypass Play restrictions.
- Reuse shared AI/Memory/backend components only for legitimate data and account features, not device-control delegation.
- Obtain written Google Play policy guidance for any ambiguous relationship before submission.

**The goal is not to hide restricted functionality from review. The goal is to make two honest, technically separated products while preserving as much of Jarvix's vision as platform rules permit.**
