# Phase 1 — Git Cleanup, JDK Baseline & Safety Snapshot

**সময় লাগবে:** ~১০–১৫ মিনিট  
**AI মডেলের প্রয়োজন:** নেই (এটা আপনি নিজে Android Studio Terminal / PowerShell দিয়ে করবেন)  
**উদ্দেশ্য:** কোনো কোড এডিট বা রিফ্যাক্টর করার আগে বর্তমান ১৫টি আনকমিটেড পরিবর্তন নিরাপদে কমিট করা, Windows-এ Gradle JDK (`JAVA_HOME`) সেট করা, এবং সব ১৪৪টি ইউনিট টেস্ট গ্রিন অবস্থায় লক করা।

---

## ১. বর্তমান Repository অবস্থা (যা ভেরিফাই করা হয়েছে)
- সর্বশেষ কমিট: `dffa773` (`feat: universal assistant, voice confirmation, VoIP calling, wake word, chat bubbles, onboarding`)
- ওয়ার্কিং ট্রি-তে **১৫টি modified ফাইল** (`636 insertions, 123 deletions`):
  - `app/build.gradle.kts`, `gradle/libs.versions.toml`
  - `MainActivity.kt`, `AssistantEarconPlayer.kt`, `WakeWordEngine.kt`, `AgentPlanner.kt`, `LlmAgentPlanner.kt`, `LocalOnDeviceLlmProvider.kt`, `AIOrchestrator.kt`, `JarvixTileService.kt`, `WakeWordService.kt`
  - `WakeWordMatcherTest.kt`, `AgentPlannerTest.kt`, `LlmAgentPlannerTest.kt`
  - `.idea/deploymentTargetSelector.xml`
- **Untracked ফোল্ডার:** `JARVIX_ALEXA_REVERSE_ENGINEERING/`, `JARVIX_DEVELOPMENT_GUIDES/`, `New folder/`, `.idea/inspectionProfiles/`, `.idea/vcs.xml`।

---

## ২. ধাপে ধাপে করণীয় (Step-by-Step)

### Step 1.1: Android Studio-তে সঠিক Gradle JDK সেট করুন
এই সিস্টেমে গ্লোবাল `JAVA_HOME` সেট না থাকায় সাধারণ টার্মিনালে `gradlew.bat` চলতে চায় না।
1. Android Studio খুলুন: **File → Settings → Build, Execution, Deployment → Build Tools → Gradle**
2. **Gradle JDK** ড্রপডাউনে Android Studio-র বিল্ট-ইন JBR সিলেক্ট করুন (`jbr-25` বা `C:\Program Files\Android\Android Studio\jbr`)।
3. **Apply → OK** চাপুন।

### Step 1.2: PowerShell টার্মিনালে বেসলাইন ইউনিট টেস্ট রান করুন
Android Studio-র **Terminal** ট্যাবে (PowerShell) নিচের কমান্ড চালান:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
.\gradlew.bat :app:testDebugUnitTest --rerun --console=plain
```

**Expected Output:**
- `BUILD SUCCESSFUL`
- **২০টি টেস্ট স্যুটে ১৪৪টি টেস্ট পাস** (`failures=0, errors=0, skipped=0`)।

### Step 1.3: Git Status ও `.gitignore` যাচাই করে নিরাপদ Checkpoint Branch বানান
রিফ্যাক্টর করার আগে আপনার বর্তমান কাজের একটি নিরাপদ ব্যাকআপ ব্রাঞ্চ তৈরি করুন:

```powershell
# ১. আনকমিটেড পরিবর্তন কী কী আছে একবার দেখে নিন
git status --short

# ২. আগে ব্যাকআপ শাখা বানান (যাতে ভুল হলে ফিরে আসা যায়)
git branch backup/pre-refactor-checkpoint

# ৩. নতুন কাজের জন্য পরিষ্কার ফিচার/রিফ্যাক্টর ব্রাঞ্চ নিন
git checkout -b refactor/v2-production-ready
```

### Step 1.4: `.gitignore` আপডেট ও প্রথম সেফ কমিট
1. `.gitignore` ফাইল খুলুন এবং নিশ্চিত করুন নিচের আইটেমগুলো ইগনোর করা আছে কি না (যদি না থাকে তবে যোগ করুন):
   - `.idea/deploymentTargetSelector.xml` (ইউজার-স্পেসিফিক IDE স্টেট)
   - `New folder/` (APK বিশ্লেষণের টেম্প ফোল্ডার, রিপোজিটরিতে ঢোকানো উচিত নয়)
2. `JARVIX_ALEXA_REVERSE_ENGINEERING/` এবং `JARVIX_DEVELOPMENT_GUIDES/` ডকুমেন্টেশন হিসেবে কমিট করতে চান নাকি লোকাল রাখতে চান সিদ্ধান্ত নিন (কমিট করলে ভার্সন কন্ট্রোলে সুরক্ষিত থাকবে, শুধু `extracted_assets` বড় হলে ইগনোর করতে পারেন)।
3. এরপর কোড ও টেস্ট পরিবর্তনগুলো স্টেজ করে কমিট দিন:

```powershell
git add app/ gradle/
git status --short
git commit -m "chore: checkpoint working hybrid AI, wake word, and voice pipeline"
```

---

## ৩. Phase 1 Completion Checklist
- [ ] Android Studio-তে Gradle JDK = `jbr` সেট করা হয়েছে।
- [ ] `.\gradlew.bat :app:testDebugUnitTest` চালিয়ে `BUILD SUCCESSFUL` পাওয়া গেছে (১৪৪টি টেস্ট পাস)।
- [ ] `backup/pre-refactor-checkpoint` ব্রাঞ্চ তৈরি হয়েছে।
- [ ] বর্তমান কোড পরিবর্তনগুলো কমিট হয়ে গেছে (`git status` শুধু untracked/ignored দেখাচ্ছে বা পরিষ্কার আছে)।

✅ **Phase 1 শেষ হলে [`02_CRITICAL_SERVICE_AND_SECURITY_FIXES.md`](./02_CRITICAL_SERVICE_AND_SECURITY_FIXES.md)-এ যান।**
