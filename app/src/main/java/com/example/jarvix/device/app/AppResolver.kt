package com.example.jarvix.device.app

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Cached entry representing an installed launchable Android app.
 */
data class InstalledAppEntry(
    val packageName: String,
    val displayLabel: String,
    val normalizedLabel: String
)

/**
 * Interface responsible for resolving user display app names (including typos/fuzzy names)
 * to Android package IDs.
 */
interface AppResolver {
    /**
     * Resolves a user-provided app display name (e.g. "WhatsApp", "Youtub", "Settings", "ক্যামেরা")
     * to an actual Android package name. Returns null if unresolvable.
     */
    fun resolvePackageName(displayName: String): String?

    /**
     * Returns a map of known static app mappings.
     */
    fun getKnownAppMappings(): Map<String, String>

    /**
     * Optional async pre-fetch to warm the installed-apps cache off the main thread.
     */
    suspend fun warmUp(forceRefresh: Boolean = false) {}

    /**
     * Number of currently cached installed launchable apps.
     */
    fun getCachedInstalledAppCount(): Int = 0

    /**
     * Lists installed music / media player apps (YouTube, YouTube Music, Spotify, JioSaavn, etc.).
     */
    fun getInstalledMusicApps(): List<InstalledAppEntry> = emptyList()
}

/**
 * Default implementation of [AppResolver] utilizing:
 * 1. Pre-fetched PackageManager launcher cache (with TTL refresh)
 * 2. Installed-package verification for static aliases (fixes OEM Camera & WhatsApp Business!)
 * 3. Safe word-boundary / length-guarded matching (eliminates the "x" -> "firefox" collision bug)
 * 4. Length-aware Levenshtein fuzzy string matching for typo tolerance ("Youtub", "Whatsap", "Gmaill")
 */
class PackageManagerAppResolver(
    private val context: Context? = null,
    customMappings: Map<String, String> = emptyMap(),
    private val installedAppsOverride: List<InstalledAppEntry>? = null,
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS
) : AppResolver {

    private val defaultMappings = mapOf(
        "whatsapp" to "com.whatsapp",
        "whatsapp business" to "com.whatsapp.w4b",
        "youtube" to "com.google.android.youtube",
        "youtube music" to "com.google.android.apps.youtube.music",
        "settings" to "com.android.settings",
        "chrome" to "com.android.chrome",
        "gmail" to "com.google.android.gm",
        "maps" to "com.google.android.apps.maps",
        "play store" to "com.android.vending",
        "google play" to "com.android.vending",
        "camera" to "com.android.camera",
        "clock" to "com.android.deskclock",
        "calculator" to "com.android.calculator2",
        "contacts" to "com.android.contacts",
        "messages" to "com.google.android.apps.messaging",
        "dialer" to "com.android.dialer",
        "phone" to "com.android.dialer",
        "gallery" to "com.android.gallery3d",
        "photos" to "com.google.android.apps.photos",
        "spotify" to "com.spotify.music",
        "telegram" to "org.telegram.messenger",
        "facebook" to "com.facebook.katana",
        "instagram" to "com.instagram.android",
        "twitter" to "com.twitter.android",
        "x" to "com.twitter.android",
        "blinkit" to "com.grofers.customerapp",
        "zepto" to "com.zeptoconsumerapp",
        "bigbasket" to "com.bigbasket.mobileapp",
        "big basket" to "com.bigbasket.mobileapp",
        "jiomart" to "com.jpl.jiomart",
        "jio mart" to "com.jpl.jiomart",
        "dmart" to "in.dmart",
        "swiggy instamart" to "in.swiggy.android",
        "instamart" to "in.swiggy.android",
        "swiggy" to "in.swiggy.android",
        "zomato" to "com.application.zomato",
        "flipkart" to "com.flipkart.android",
        "amazon" to "in.amazon.mShop.android.shopping",
        "makemytrip" to "com.makemytrip",
        "make my trip" to "com.makemytrip",
        "mmt" to "com.makemytrip",
        "goibibo" to "com.goibibo",
        "ixigo" to "com.ixigo",
        "skyscanner" to "net.skyscanner.android.main",
        "cleartrip" to "com.cleartrip.android",
        "indigo" to "in.goindigo.android",
        "air india" to "com.bets.airindia.ui",
        "paytm" to "net.one97.paytm",
        "phonepe" to "com.phonepe.app",
        "gpay" to "com.google.android.apps.nbu.paisa.user",
        "meet" to "com.google.android.apps.tachyon",
        "google meet" to "com.google.android.apps.tachyon",
        "chatgpt" to "com.openai.chatgpt",
        "ব্লিঙ্কিট" to "com.grofers.customerapp",
        "ব্লিংকিট" to "com.grofers.customerapp",
        "ব্লিনকিট" to "com.grofers.customerapp",
        "লিংক গিটার" to "com.grofers.customerapp",
        "লিংকিট" to "com.grofers.customerapp",
        "লিঙ্কইট" to "com.grofers.customerapp",
        "লিংকইট" to "com.grofers.customerapp",
        "বিগবাস্কেট" to "com.bigbasket.mobileapp",
        "বিগ বাস্কেট" to "com.bigbasket.mobileapp",
        "জেপ্টো" to "com.zeptoconsumerapp",
        "সুইগি" to "in.swiggy.android",
        "জোমাটো" to "com.application.zomato",
        "ফ্লিপকার্ট" to "com.flipkart.android",
        "আমাজন" to "in.amazon.mShop.android.shopping",
        "মেকমাইট্রিপ" to "com.makemytrip",
        "মেক মাই ট্রিপ" to "com.makemytrip",
        "ইক্সিগো" to "com.ixigo",
        "স্কাইস্ক্যানার" to "net.skyscanner.android.main",
        "গোআইবিবো" to "com.goibibo",
        "ইন্ডিগো" to "in.goindigo.android",
        "এয়ার ইন্ডিয়া" to "com.bets.airindia.ui",
        "এয়ার ইন্ডিয়া" to "com.bets.airindia.ui",
        "টেলিগ্রাম" to "org.telegram.messenger",
        "সেটিংস" to "com.android.settings",
        "হোয়াটসঅ্যাপ" to "com.whatsapp",
        "হোয়াটসঅ্যাপ" to "com.whatsapp",
        "ইউটিউব" to "com.google.android.youtube",
        "ক্রোম" to "com.android.chrome",
        "ক্যামেরা" to "com.android.camera",
        "জিমেইল" to "com.android.gm",
        "ম্যাপস" to "com.google.android.apps.maps"
    )

    private val bengaliToEnglishAliases = mapOf(
        "সেটিংস" to "settings",
        "হোয়াটসঅ্যাপ" to "whatsapp",
        "হোয়াটসঅ্যাপ" to "whatsapp",
        "ইউটিউব" to "youtube",
        "ক্রোম" to "chrome",
        "ক্যামেরা" to "camera",
        "জিমেইল" to "gmail",
        "ম্যাপস" to "maps",
        "ব্লিঙ্কিট" to "blinkit",
        "ব্লিংকিট" to "blinkit",
        "ব্লিনকিট" to "blinkit",
        "লিংক গিটার" to "blinkit",
        "লিংকিট" to "blinkit",
        "লিঙ্কইট" to "blinkit",
        "লিংকইট" to "blinkit",
        "বিগবাস্কেট" to "bigbasket",
        "বিগ বাস্কেট" to "bigbasket",
        "জেপ্টো" to "zepto",
        "সুইগি" to "swiggy",
        "জোমাটো" to "zomato",
        "ফ্লিপকার্ট" to "flipkart",
        "আমাজন" to "amazon",
        "মেকমাইট্রিপ" to "makemytrip",
        "মেক মাই ট্রিপ" to "makemytrip",
        "ইক্সিগো" to "ixigo",
        "স্কাইস্ক্যানার" to "skyscanner",
        "গোআইবিবো" to "goibibo",
        "ইন্ডিগো" to "indigo",
        "এয়ার ইন্ডিয়া" to "air india",
        "এয়ার ইন্ডিয়া" to "air india",
        "হোয়াটসঅ্যাপ" to "whatsapp",
        "ইউটিউব" to "youtube",
        "ক্রোম" to "chrome",
        "ক্যামেরা" to "camera",
        "জিমেইল" to "gmail",
        "ম্যাপস" to "maps",
        "বিগবাস্কেট" to "bigbasket",
        "জেপ্টো" to "zepto",
        "মেকমাইট্রিপ" to "makemytrip",
        "ইক্সিগো" to "ixigo",
        "স্কাইস্ক্যানার" to "skyscanner",
        "গোআইবিবো" to "goibibo",
        "হোয়াটসআপ" to "whatsapp",
        "ফেইসবুক" to "facebook",
        "ফেসবুক" to "facebook",
        "ইনস্টাগ্রাম" to "instagram",
        "টেলিগ্রাম" to "telegram",
        "ফোন" to "phone",
        "গ্যালারি" to "gallery",
        "ফটো" to "photos"
    )

    private val combinedMappings: Map<String, String> =
        defaultMappings + customMappings.mapKeys { normalize(it.key) }

    private val refreshMutex = Mutex()

    @Volatile
    private var cachedInstalledApps: List<InstalledAppEntry> = installedAppsOverride.orEmpty()

    @Volatile
    private var cachedPackageSet: Set<String> = installedAppsOverride.orEmpty().map { it.packageName }.toSet()

    @Volatile
    private var lastCacheTimeMs: Long = if (installedAppsOverride != null) System.currentTimeMillis() else 0L

    override suspend fun warmUp(forceRefresh: Boolean) {
        if (installedAppsOverride != null || context == null) return
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedInstalledApps.isNotEmpty() && (now - lastCacheTimeMs) < cacheTtlMs) {
            return
        }
        refreshMutex.withLock {
            val recheckNow = System.currentTimeMillis()
            if (!forceRefresh && cachedInstalledApps.isNotEmpty() && (recheckNow - lastCacheTimeMs) < cacheTtlMs) {
                return
            }
            val loaded = withContext(Dispatchers.IO) { queryInstalledLauncherApps(context) }
            if (loaded.isNotEmpty() || cachedInstalledApps.isEmpty()) {
                cachedInstalledApps = loaded
                cachedPackageSet = loaded.map { it.packageName }.toSet()
                lastCacheTimeMs = recheckNow
            }
        }
    }

    override fun getCachedInstalledAppCount(): Int = cachedInstalledApps.size

    private fun ensureCachePopulatedSync(): List<InstalledAppEntry> {
        if (installedAppsOverride != null) return cachedInstalledApps
        val ctx = context ?: return emptyList()
        val now = System.currentTimeMillis()
        if (cachedInstalledApps.isNotEmpty() && (now - lastCacheTimeMs) < cacheTtlMs) {
            return cachedInstalledApps
        }
        val loaded = queryInstalledLauncherApps(ctx)
        if (loaded.isNotEmpty() || cachedInstalledApps.isEmpty()) {
            cachedInstalledApps = loaded
            cachedPackageSet = loaded.map { it.packageName }.toSet()
            lastCacheTimeMs = now
        }
        return cachedInstalledApps
    }

    private fun queryInstalledLauncherApps(ctx: Context): List<InstalledAppEntry> {
        return try {
            val pm = ctx.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            pm.queryIntentActivities(mainIntent, 0)
                .mapNotNull { info ->
                    val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                    val label = try {
                        info.loadLabel(pm).toString().trim()
                    } catch (_: Exception) {
                        pkg
                    }
                    InstalledAppEntry(
                        packageName = pkg,
                        displayLabel = label,
                        normalizedLabel = normalize(label)
                    )
                }
                .distinctBy { it.packageName }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun hasInstalledPackageAwareness(): Boolean {
        return installedAppsOverride != null || (context != null && cachedPackageSet.isNotEmpty())
    }

    private fun isPackageAvailable(pkg: String): Boolean {
        return if (!hasInstalledPackageAwareness()) true else pkg in cachedPackageSet
    }

    override fun resolvePackageName(displayName: String): String? {
        val raw = displayName.trim()
        val cleanName = normalize(raw)
        if (cleanName.isEmpty()) return null

        val installed = ensureCachePopulatedSync()

        // 1. Direct Android package ID check (strict regex, never accept arbitrary dotted strings)
        if (raw.contains(".")) {
            return if (VALID_PACKAGE_REGEX.matches(raw)) {
                if (isPackageAvailable(raw)) raw else null
            } else {
                null
            }
        }

        val queryCandidates = buildList {
            add(cleanName)
            val compact = cleanName.replace(" ", "")
            if (compact != cleanName && compact.length >= MIN_SUBSTRING_LENGTH) {
                add(compact)
            }
            bengaliToEnglishAliases[cleanName]?.let { add(it) }
        }.distinct()

        // 2. Exact match in installed apps first (always reflects real device OEM packages!)
        for (q in queryCandidates) {
            installed.firstOrNull { it.normalizedLabel == q }?.let { return it.packageName }
        }

        // 2b. Compact exact or primary-token match (handles "blink it" -> "Blinkit: Grocery in 10 min"!)
        for (q in queryCandidates) {
            val qCompact = q.replace(" ", "")
            if (qCompact.length < MIN_SUBSTRING_LENGTH) continue
            installed.firstOrNull { app ->
                val compactLabel = app.normalizedLabel.replace(" ", "")
                val primary = extractPrimaryTitleToken(app.normalizedLabel)
                val primaryCompact = primary.replace(" ", "")
                compactLabel == qCompact || primaryCompact == qCompact
            }?.let { return it.packageName }
        }

        // 3. Exact match in static mappings — verify installed when PackageManager list is known
        for (q in queryCandidates) {
            val mapped = combinedMappings[q]
            if (mapped != null && isPackageAvailable(mapped)) {
                return mapped
            }
        }

        // 4. Safe word-boundary / token / adjacent bigram match (length >= 3 to prevent "x" -> "firefox"!)
        val safeSubstringMatches = mutableListOf<InstalledAppEntry>()
        for (q in queryCandidates) {
            if (q.length < MIN_SUBSTRING_LENGTH) continue
            val qCompact = q.replace(" ", "")
            for (app in installed) {
                val words = app.normalizedLabel.split(WORD_SPLIT_REGEX).filter { it.isNotBlank() }
                val compactLabel = app.normalizedLabel.replace(" ", "")
                val primaryCompact = extractPrimaryTitleToken(app.normalizedLabel).replace(" ", "")
                if (words.contains(q) ||
                    words.contains(qCompact) ||
                    app.normalizedLabel.startsWith("$q ") ||
                    app.normalizedLabel == q ||
                    (qCompact.length >= 4 && (primaryCompact.startsWith(qCompact) || compactLabel.startsWith(qCompact)))
                ) {
                    safeSubstringMatches.add(app)
                }
            }
            if (safeSubstringMatches.isNotEmpty()) {
                return safeSubstringMatches.minByOrNull { it.normalizedLabel.length }?.packageName
            }
        }

        // Also check static mappings for safe substring matches (only verified installed, length >= 3)
        for (q in queryCandidates) {
            if (q.length < MIN_SUBSTRING_LENGTH) continue
            val candidateKey = combinedMappings.keys
                .filter { key ->
                    key.length >= MIN_SUBSTRING_LENGTH &&
                        isPackageAvailable(combinedMappings.getValue(key)) &&
                        (q.contains(key) || key.contains(q))
                }
                .minByOrNull { kotlin.math.abs(it.length - q.length) }
            if (candidateKey != null) {
                return combinedMappings[candidateKey]
            }
        }

        // 5. Length-aware fuzzy match across installed app labels & primary tokens first, then verified static mappings
        val installedCandidates = installed.flatMap { app ->
            val primary = extractPrimaryTitleToken(app.normalizedLabel)
            if (primary != app.normalizedLabel && primary.length >= MIN_SUBSTRING_LENGTH) {
                listOf(app.normalizedLabel to app.packageName, primary to app.packageName)
            } else {
                listOf(app.normalizedLabel to app.packageName)
            }
        }
        findBestFuzzyMatch(queryCandidates, installedCandidates)
            ?.let { return it }

        val verifiedStaticCandidates = combinedMappings.entries
            .filter { isPackageAvailable(it.value) }
            .map { it.key to it.value }
        findBestFuzzyMatch(queryCandidates, verifiedStaticCandidates)
            ?.let { return it }

        // 6. Special fallback for installed apps whose package contains the canonical name (e.g. com.whatsapp.w4b)
        if (installed.isNotEmpty()) {
            for (q in queryCandidates) {
                if (q.length < 4) continue
                val pkgMatch = installed.firstOrNull { app ->
                    app.packageName.lowercase(Locale.ROOT).split(".").any { segment -> segment == q }
                }
                if (pkgMatch != null) return pkgMatch.packageName
            }
        }

        return null
    }

    private fun findBestFuzzyMatch(
        queries: List<String>,
        candidates: List<Pair<String, String>>
    ): String? {
        var bestPackage: String? = null
        var bestScore = 0.0
        var bestDistance = Int.MAX_VALUE

        for (q in queries) {
            if (q.length <= 2) continue // Never fuzzy-match 1-2 char names like "x"
            val qCompact = q.replace(" ", "")

            for ((label, pkg) in candidates) {
                if (label.length <= 2) continue
                val maxLen = maxOf(q.length, label.length)
                val maxAllowedDist = maxAllowedEditDistance(q.length, label.length)
                if (maxAllowedDist <= 0) continue

                val dist = levenshteinDistance(q, label)
                val compactLabel = label.replace(" ", "")
                val compactDist = levenshteinDistance(qCompact, compactLabel)
                val effectiveDist = minOf(dist, compactDist)
                val effectiveMaxLen = if (compactDist < dist) maxOf(qCompact.length, compactLabel.length) else maxLen
                val similarity = 1.0 - (effectiveDist.toDouble() / effectiveMaxLen.coerceAtLeast(1))

                if (effectiveDist <= maxAllowedDist && similarity >= MIN_FUZZY_SIMILARITY) {
                    if (similarity > bestScore || (similarity == bestScore && effectiveDist < bestDistance)) {
                        bestScore = similarity
                        bestDistance = effectiveDist
                        bestPackage = pkg
                    }
                }
            }
        }

        return bestPackage
    }

    override fun getKnownAppMappings(): Map<String, String> = combinedMappings

    companion object {
        private const val DEFAULT_CACHE_TTL_MS = 5 * 60 * 1000L
        private const val MIN_SUBSTRING_LENGTH = 3
        internal const val MIN_FUZZY_SIMILARITY = 0.65
        private val VALID_PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
        private val WORD_SPLIT_REGEX = Regex("[\\s_\\-]+")

        private fun normalize(text: String): String {
            return text.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")
        }

        /**
         * Extracts the leading brand name from verbose Play Store labels such as
         * "Blinkit: Grocery in 10 min" -> "blinkit" or "WhatsApp Business" -> "whatsapp business".
         */
        internal fun extractPrimaryTitleToken(normalizedLabel: String): String {
            val beforeDelimiter = normalizedLabel
                .split(Regex("[:\\-|•(]"), limit = 2)
                .firstOrNull()
                ?.trim()
                .orEmpty()
            return beforeDelimiter.ifBlank { normalizedLabel }
        }

        /**
         * Prevents false positives on short app names (e.g. "chat" vs "maps").
         */
        internal fun maxAllowedEditDistance(queryLen: Int, candidateLen: Int): Int {
            val minLen = minOf(queryLen, candidateLen)
            val maxLen = maxOf(queryLen, candidateLen)
            return when {
                minLen <= 2 -> 0
                maxLen <= 5 -> 1
                else -> minOf(3, maxLen / 3)
            }
        }

        /**
         * Standard space-optimized Levenshtein edit distance.
         */
        internal fun levenshteinDistance(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length

            var prev = IntArray(b.length + 1) { it }
            var curr = IntArray(b.length + 1)

            for (i in 1..a.length) {
                curr[0] = i
                val ca = a[i - 1]
                for (j in 1..b.length) {
                    val cost = if (ca == b[j - 1]) 0 else 1
                    curr[j] = minOf(
                        curr[j - 1] + 1,
                        prev[j] + 1,
                        prev[j - 1] + cost
                    )
                }
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return prev[b.length]
        }

        /**
         * Normalized similarity score in [0.0, 1.0].
         */
        internal fun normalizedSimilarity(a: String, b: String): Double {
            val normA = normalize(a)
            val normB = normalize(b)
            if (normA == normB) return 1.0
            val maxLen = maxOf(normA.length, normB.length)
            if (maxLen == 0) return 1.0
            return 1.0 - (levenshteinDistance(normA, normB).toDouble() / maxLen)
        }

        private val PREFERRED_MUSIC_PACKAGES = listOf(
            "com.google.android.youtube",
            "com.google.android.apps.youtube.music",
            "com.spotify.music",
            "com.jio.media.jiobeats",
            "com.bsbportal.music",
            "com.gaana",
            "com.apple.android.music",
            "com.amazon.mp3",
            "com.soundcloud.android",
            "com.hungama.myplay.activity"
        )
    }

    override fun getInstalledMusicApps(): List<InstalledAppEntry> {
        val ctx = context ?: return emptyList()
        val pm = ctx.packageManager
        val discovered = linkedMapOf<String, InstalledAppEntry>()

        fun addIfInstalled(packageName: String) {
            if (discovered.containsKey(packageName)) return
            try {
                val info = pm.getApplicationInfo(packageName, 0)
                val label = pm.getApplicationLabel(info).toString().ifBlank { packageName.substringAfterLast('.') }
                discovered[packageName] = InstalledAppEntry(
                    packageName = packageName,
                    displayLabel = label,
                    normalizedLabel = normalize(label)
                )
            } catch (_: Exception) {
            }
        }

        // Priority order: YouTube, YouTube Music, Spotify, and popular players
        PREFERRED_MUSIC_PACKAGES.forEach { addIfInstalled(it) }

        // Dynamic discovery via CATEGORY_APP_MUSIC
        try {
            val musicIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_APP_MUSIC)
            }
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(musicIntent, 0).forEach { ri ->
                ri.activityInfo?.packageName?.let { addIfInstalled(it) }
            }
        } catch (_: Exception) {
        }

        // Dynamic discovery via MEDIA_PLAY_FROM_SEARCH
        try {
            val playIntent = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(playIntent, 0).forEach { ri ->
                ri.activityInfo?.packageName?.let { addIfInstalled(it) }
            }
        } catch (_: Exception) {
        }

        return discovered.values.toList()
    }
}
