package com.example.jarvix.domain.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComplexTaskDecomposerTest {

    @Test
    fun parsePlanJson_groceryMatrix_buildsAllPlatformQueryCells() {
        val raw = """
            {
              "domain": "GROCERY_COMPARE",
              "platforms": ["Blinkit", "BigBasket", "Zepto"],
              "queries": ["Amul Butter 500g", "Amul Taaza Milk 1L", "Brown Bread"],
              "criteria": "lowest price and pack size",
              "lang": "bn"
            }
        """.trimIndent()

        val plan = ComplexTaskDecomposer.parsePlanJson(raw, "Compare 3 products")
        assertNotNull(plan)
        assertEquals(TaskDomain.GROCERY_COMPARE, plan!!.domain)
        assertEquals(ComparisonStrategy.PRE_PAYMENT_CHECKOUT, plan.strategy)
        assertEquals(3, plan.cells.size)
        assertEquals(listOf("Amul Butter 500g", "Amul Taaza Milk 1L", "Brown Bread"), plan.targetItems)
        assertEquals("bn", plan.userLanguageHint)
        assertEquals("Blinkit", plan.cells[0].platformName)
        assertEquals("com.grofers.customerapp", plan.cells[0].resolvedPackage)
        assertTrue(plan.cells[0].fallbackSearchUrl!!.contains("blinkit.com/s/?q="))
        assertEquals("Zepto", plan.cells[2].platformName)
    }

    @Test
    fun buildFallbackPlan_flights_usesDefaultFlightPlatforms() {
        val plan = ComplexTaskDecomposer.buildFallbackPlan("কলকাতা থেকে দিল্লি ফ্লাইট প্রাইস কম্পেয়ার", null)
        assertEquals(TaskDomain.FLIGHT_COMPARE, plan.domain)
        assertEquals("bn", plan.userLanguageHint)
        assertEquals(listOf("Google Flights", "MakeMyTrip", "Ixigo"), plan.cells.map { it.platformName })
        assertTrue(plan.cells.first().fallbackSearchUrl!!.contains("google.com/travel/flights"))
    }

    @Test
    fun parseClarificationJson_andSavedLocationHelpers_workProperly() {
        val raw = """
            {
              "needs_clarification": true,
              "domain": "GROCERY_COMPARE",
              "missing": ["pincode"],
              "question": "Search for saved address Salt Lake, 700091?"
            }
        """.trimIndent()

        val result = ComplexTaskDecomposer.parseClarificationJson(raw, "Compare 3 items", hasSavedLocation = true)
        assertNotNull(result)
        assertEquals(TaskDomain.GROCERY_COMPARE, result!!.domain)
        assertEquals(listOf("pincode"), result.missingFields)
        assertTrue(result.usedSavedProfile)

        assertEquals("700028", ComplexTaskDecomposer.extractIndianPincode("Dum Dum 700028"))
        assertEquals(null, ComplexTaskDecomposer.extractIndianPincode("no pincode here"))

        val profile = SavedLocationProfile(city = "Kolkata", pincode = "700091", addressLabel = "Salt Lake")
        assertTrue(profile.hasLocation())
        assertEquals("Salt Lake, Kolkata, 700091", profile.displayLocation())
    }
}
