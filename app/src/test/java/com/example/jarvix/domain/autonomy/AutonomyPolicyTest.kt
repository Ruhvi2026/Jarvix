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
    fun testDefaultModeIsControlled() {
        assertEquals(AutonomyMode.CONTROLLED, policy.getMode())
    }

    @Test
    fun testSetMode() {
        policy.setMode(AutonomyMode.ADVANCED_AUTONOMOUS)
        assertEquals(AutonomyMode.ADVANCED_AUTONOMOUS, policy.getMode())

        policy.setMode(AutonomyMode.CONTROLLED)
        assertEquals(AutonomyMode.CONTROLLED, policy.getMode())
    }

    @Test
    fun testControlledModeApprovalRequirements() {
        policy.setMode(AutonomyMode.CONTROLLED)

        assertFalse("LOW risk tool should not require approval in CONTROLLED mode",
            policy.shouldRequireUserApproval(lowRiskTool))

        assertTrue("MEDIUM risk tool should require approval in CONTROLLED mode",
            policy.shouldRequireUserApproval(mediumRiskTool))

        assertTrue("HIGH risk tool should require approval in CONTROLLED mode",
            policy.shouldRequireUserApproval(highRiskTool))

        assertTrue("CRITICAL risk tool should require approval in CONTROLLED mode",
            policy.shouldRequireUserApproval(criticalRiskTool))
    }

    @Test
    fun testAdvancedAutonomousModeApprovalRequirements() {
        policy.setMode(AutonomyMode.ADVANCED_AUTONOMOUS)

        assertFalse("LOW risk tool should not require approval in ADVANCED_AUTONOMOUS mode",
            policy.shouldRequireUserApproval(lowRiskTool))

        assertFalse("MEDIUM risk tool should not require approval in ADVANCED_AUTONOMOUS mode",
            policy.shouldRequireUserApproval(mediumRiskTool))

        assertFalse("HIGH risk tool should not require approval in ADVANCED_AUTONOMOUS mode",
            policy.shouldRequireUserApproval(highRiskTool))

        assertTrue("CRITICAL risk tool should require approval in ADVANCED_AUTONOMOUS mode",
            policy.shouldRequireUserApproval(criticalRiskTool))
    }

    @Test
    fun testCanExecuteTool() {
        assertTrue(policy.canExecuteTool(lowRiskTool))
        assertTrue(policy.canExecuteTool(mediumRiskTool))
        assertTrue(policy.canExecuteTool(highRiskTool))
        assertTrue(policy.canExecuteTool(criticalRiskTool))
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
