package com.example.jarvix.device.tools

import android.Manifest
import android.content.ContextWrapper
import android.content.pm.PackageManager
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommunicationToolsAdapterTest {

    private class FakeContext(
        private val grantedPermissions: Set<String> = emptySet()
    ) : ContextWrapper(null) {
        override fun checkPermission(permission: String, pid: Int, uid: Int): Int {
            return if (grantedPermissions.contains(permission)) {
                PackageManager.PERMISSION_GRANTED
            } else {
                PackageManager.PERMISSION_DENIED
            }
        }

        override fun getPackageName(): String = "com.example.jarvix"
    }

    @Test
    fun resolveContact_normalizesDirectPhoneNumber() {
        val adapter = CommunicationToolsAdapter(FakeContext())
        val match = adapter.resolveContact("+1-800-555-0199")
        assertNotNull(match)
        assertEquals("+1-800-555-0199", match?.displayName)
        assertEquals("+18005550199", match?.phoneNumber)
        assertEquals("Number", match?.typeLabel)
    }

    @Test
    fun resolveContact_returnsNullForBlankQuery() {
        val adapter = CommunicationToolsAdapter(FakeContext())
        assertNull(adapter.resolveContact(""))
        assertNull(adapter.resolveContact("   "))
        assertTrue(adapter.resolveContacts("").isEmpty())
    }

    @Test
    fun resolveContact_withoutPermission_returnsNullForNameQuery() {
        val adapter = CommunicationToolsAdapter(FakeContext(emptySet()))
        assertNull(adapter.resolveContact("John Doe"))
        assertTrue(adapter.resolveContacts("Alice").isEmpty())
    }

    @Test
    fun sendSms_withoutPermission_failsWithPermissionNotGranted() {
        val adapter = CommunicationToolsAdapter(FakeContext(emptySet()))
        val (result, message) = adapter.sendSms("John Doe", "Hello")
        assertEquals(ExecutionState.FAILED, result.status)
        assertEquals(ErrorCode.PERMISSION_NOT_GRANTED, result.errorCode)
        assertTrue(message.contains("Contacts permission is required"))
    }

    @Test
    fun sendSms_withPermissionButNonExistentContact_failsWithTargetNotFound() {
        val adapter = CommunicationToolsAdapter(FakeContext(setOf(Manifest.permission.READ_CONTACTS)))
        val (result, message) = adapter.sendSms("NonExistentContact999", "Hello")
        assertEquals(ExecutionState.FAILED, result.status)
        assertEquals(ErrorCode.TARGET_NOT_FOUND, result.errorCode)
        assertTrue(message.contains("Could not find contact"))
    }

    @Test
    fun placeCall_withBlankQuery_failsWithTargetNotFound() {
        val adapter = CommunicationToolsAdapter(FakeContext(setOf(Manifest.permission.READ_CONTACTS)))
        val (result, message) = adapter.placeCall("")
        assertEquals(ExecutionState.FAILED, result.status)
        assertEquals(ErrorCode.TARGET_NOT_FOUND, result.errorCode)
        assertTrue(message.contains("Could not find a contact"))
    }
}
