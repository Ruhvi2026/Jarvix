package com.example.jarvix.domain.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AutonomyPolicyTest {

    private lateinit var policy: DefaultAutonomyPolicy
    private lateinit var registry: DefaultToolRegistry

    private val lowRiskTool = Tool(
        name = "open_app",
        description = "Opens a target app",
        parameters = mapOf("packageName" to "com.example.app"),
        riskLevel = RiskLevel.LOW
    )

    private val mediumRiskTool = Tool(
        name = "change_settings",
        description = "Modifies non-critical app settings",
        riskLevel = RiskLevel.MEDIUM
    )

    private val highRiskTool = Tool(
        name = "send_message",
        description = "Sends an SMS message to a contact",
        riskLevel = RiskLevel.HIGH
    )

    private val criticalRiskTool = Tool(
        name = "delete_all_data",
        description = "Performs a factory reset or wipes data",
        riskLevel = RiskLevel.CRITICAL
    )

    @Before
    fun setUp() {
        policy = DefaultAutonomyPolicy()
        registry = DefaultToolRegistry()
    }

    @Test
    fun testApprovalRequirements() {
        assertFalse("LOW risk tool should not require approval",
            policy.shouldRequireUserApproval(lowRiskTool))

        assertTrue("MEDIUM risk tool should require approval",
            policy.shouldRequireUserApproval(mediumRiskTool))

        assertTrue("HIGH risk tool should require approval",
            policy.shouldRequireUserApproval(highRiskTool))

        assertTrue("CRITICAL risk tool should require approval",
            policy.shouldRequireUserApproval(criticalRiskTool))

        assertTrue("place_call must always require approval",
            policy.shouldRequireUserApproval(Tool("place_call", "Call contact", riskLevel = RiskLevel.LOW)))
    }

    @Test
    fun testCanExecuteTool() {
        assertTrue(policy.canExecuteTool(lowRiskTool))
        assertTrue(policy.canExecuteTool(mediumRiskTool))
        assertTrue(policy.canExecuteTool(highRiskTool))
        assertTrue(policy.canExecuteTool(criticalRiskTool))
        assertFalse(policy.canExecuteTool(Tool("payment", "Executes payment", riskLevel = RiskLevel.CRITICAL)))
        assertFalse(policy.canExecuteTool(Tool("upi_transfer", "UPI money transfer", riskLevel = RiskLevel.CRITICAL)))
    }

    @Test
    fun testToolRegistryFunctionality() {
        assertTrue(registry.getRegisteredTools().isEmpty())
        assertNull(registry.getToolByName("open_app"))

        registry.registerTool(lowRiskTool)
        registry.registerTool(highRiskTool)

        assertEquals(2, registry.getRegisteredTools().size)
        assertEquals(lowRiskTool, registry.getToolByName("open_app"))
        assertEquals(highRiskTool, registry.getToolByName("send_message"))

        val updatedLowRisk = lowRiskTool.copy(description = "Updated description")
        registry.registerTool(updatedLowRisk)
        assertEquals(2, registry.getRegisteredTools().size)
        assertEquals("Updated description", registry.getToolByName("open_app")?.description)

        assertTrue(registry.unregisterTool("open_app"))
        assertNull(registry.getToolByName("open_app"))
        assertEquals(1, registry.getRegisteredTools().size)

        assertFalse(registry.unregisterTool("non_existent_tool"))
    }
}
