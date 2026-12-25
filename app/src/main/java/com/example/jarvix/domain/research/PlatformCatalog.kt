package com.example.jarvix.domain.research

import com.example.jarvix.device.app.AppResolver
import java.net.URLEncoder
import java.util.Locale

data class PlatformDescriptor(
    val canonicalName: String,
    val aliases: List<String>,
    val packageCandidates: List<String>,
    val searchUrlTemplate: String?,
    val domain: TaskDomain
)

/**
 * Registry of known quick-commerce, shopping, and flight/travel platforms with
 * installed Android package candidates and Chrome web-search URL fallbacks.
 */
object PlatformCatalog {

    val PLATFORMS: List<PlatformDescriptor> = listOf(
        // Grocery / Quick-Commerce
        PlatformDescriptor(
            canonicalName = "Blinkit",
            aliases = listOf("blinkit", "blink it", "grofers", "ব্লিঙ্কিট", "ব্লিংকিট"),
            packageCandidates = listOf("com.grofers.customerapp"),
            searchUrlTemplate = "https://blinkit.com/s/?q={query}",
            domain = TaskDomain.GROCERY_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "BigBasket",
            aliases = listOf("bigbasket", "big basket", "bb", "বিগবাস্কেট"),
            packageCandidates = listOf("com.bigbasket.mobileapp"),
            searchUrlTemplate = "https://www.bigbasket.com/ps/?q={query}",
            domain = TaskDomain.GROCERY_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "Zepto",
            aliases = listOf("zepto", "zeptonow", "জেপ্টো"),
            packageCandidates = listOf("com.zeptoconsumerapp"),
            searchUrlTemplate = "https://www.zeptonow.com/search?query={query}",
            domain = TaskDomain.GROCERY_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "Swiggy Instamart",
            aliases = listOf("instamart", "swiggy instamart", "swiggy"),
            packageCandidates = listOf("in.swiggy.android"),
            searchUrlTemplate = "https://www.swiggy.com/instamart/search?query={query}",
            domain = TaskDomain.GROCERY_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "JioMart",
            aliases = listOf("jiomart", "jio mart"),
            packageCandidates = listOf("com.jpl.jiomart"),
            searchUrlTemplate = "https://www.jiomart.com/search/{query}",
            domain = TaskDomain.GROCERY_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "DMart",
            aliases = listOf("dmart", "d mart", "dmart ready"),
            packageCandidates = listOf("in.dmart"),
            searchUrlTemplate = "https://www.dmart.in/search?searchTerm={query}",
            domain = TaskDomain.GROCERY_COMPARE
        ),

        // Flights / Travel
        PlatformDescriptor(
            canonicalName = "Google Flights",
            aliases = listOf("google flights", "flights", "google travel"),
            packageCandidates = emptyList(),
            searchUrlTemplate = "https://www.google.com/travel/flights?q={query}",
            domain = TaskDomain.FLIGHT_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "MakeMyTrip",
            aliases = listOf("makemytrip", "make my trip", "mmt", "মেকমাইট্রিপ"),
            packageCandidates = listOf("com.makemytrip"),
            searchUrlTemplate = "https://www.makemytrip.com/flights/",
            domain = TaskDomain.FLIGHT_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "Ixigo",
            aliases = listOf("ixigo", "ixigo flights", "ইক্সিগো"),
            packageCandidates = listOf("com.ixigo", "com.ixigo.train.ixitrain"),
            searchUrlTemplate = "https://www.ixigo.com/flights",
            domain = TaskDomain.FLIGHT_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "Goibibo",
            aliases = listOf("goibibo", "গোআইবিবো"),
            packageCandidates = listOf("com.goibibo"),
            searchUrlTemplate = "https://www.goibibo.com/flights/",
            domain = TaskDomain.FLIGHT_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "Skyscanner",
            aliases = listOf("skyscanner", "sky scanner", "স্কাইস্ক্যানার"),
            packageCandidates = listOf("net.skyscanner.android.main"),
            searchUrlTemplate = "https://www.skyscanner.co.in/",
            domain = TaskDomain.FLIGHT_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "Cleartrip",
            aliases = listOf("cleartrip", "clear trip"),
            packageCandidates = listOf("com.cleartrip.android"),
            searchUrlTemplate = "https://www.cleartrip.com/flights",
            domain = TaskDomain.FLIGHT_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "IndiGo",
            aliases = listOf("indigo", "goindigo", "6e"),
            packageCandidates = listOf("in.goindigo.android"),
            searchUrlTemplate = "https://www.goindigo.in/",
            domain = TaskDomain.FLIGHT_COMPARE
        ),

        // General E-commerce
        PlatformDescriptor(
            canonicalName = "Amazon",
            aliases = listOf("amazon", "amazon india"),
            packageCandidates = listOf("in.amazon.mShop.android.shopping"),
            searchUrlTemplate = "https://www.amazon.in/s?k={query}",
            domain = TaskDomain.GENERAL_COMPARE
        ),
        PlatformDescriptor(
            canonicalName = "Flipkart",
            aliases = listOf("flipkart"),
            packageCandidates = listOf("com.flipkart.android"),
            searchUrlTemplate = "https://www.flipkart.com/search?q={query}",
            domain = TaskDomain.GENERAL_COMPARE
        )
    )

    fun findDescriptor(nameOrAlias: String): PlatformDescriptor? {
        val clean = nameOrAlias.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return null
        return PLATFORMS.firstOrNull { desc ->
            desc.canonicalName.equals(clean, ignoreCase = true) ||
                desc.aliases.any { it.equals(clean, ignoreCase = true) }
        } ?: PLATFORMS.firstOrNull { desc ->
            clean.length >= 4 && (
                desc.canonicalName.lowercase(Locale.ROOT).contains(clean) ||
                    desc.aliases.any { it.length >= 4 && (clean.contains(it) || it.contains(clean)) }
                )
        }
    }

    fun resolvePackage(nameOrAlias: String, appResolver: AppResolver?): String? {
        val desc = findDescriptor(nameOrAlias)
        if (appResolver != null) {
            appResolver.resolvePackageName(nameOrAlias)?.let { return it }
            desc?.let { d ->
                appResolver.resolvePackageName(d.canonicalName)?.let { return it }
                for (candidate in d.packageCandidates) {
                    appResolver.resolvePackageName(candidate)?.let { return it }
                }
            }
        }
        return desc?.packageCandidates?.firstOrNull()
    }

    fun buildFallbackUrl(nameOrAlias: String, query: String): String? {
        val encoded = try {
            URLEncoder.encode(query.trim(), "UTF-8")
        } catch (_: Exception) {
            query.trim().replace(" ", "+")
        }
        val desc = findDescriptor(nameOrAlias)
        if (desc?.searchUrlTemplate != null) {
            return desc.searchUrlTemplate.replace("{query}", encoded)
        }
        return "https://www.google.com/search?q=$encoded"
    }

    fun defaultPlatformsForDomain(domain: TaskDomain): List<String> = when (domain) {
        TaskDomain.GROCERY_COMPARE -> listOf("Blinkit", "BigBasket", "Zepto")
        TaskDomain.FLIGHT_COMPARE -> listOf("Google Flights", "MakeMyTrip", "Ixigo")
        TaskDomain.GENERAL_COMPARE -> listOf("Amazon", "Flipkart")
    }
}
