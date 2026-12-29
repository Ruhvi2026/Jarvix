package com.example.jarvix.device.adapter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuDeviceAdapterTest {

    @Test
    fun validatePackageName_acceptsValidAndRejectsInjection() {
        assertEquals("com.google.android.youtube", ShizukuDeviceAdapter.validatePackageName("com.google.android.youtube"))
        assertNull(ShizukuDeviceAdapter.validatePackageName("com.a;rm -rf /"))
        assertNull(ShizukuDeviceAdapter.validatePackageName("$(whoami)"))
    }

    @Test
    fun sanitizeComponentName_allowsInnerClassDollarAndRejectsInjection() {
        assertEquals(
            "com.example.app/com.example.app.Outer\$Inner",
            ShizukuDeviceAdapter.sanitizeComponentName("com.example.app/com.example.app.Outer\$Inner")
        )
        assertNull(ShizukuDeviceAdapter.sanitizeComponentName("com.a/Act;id"))
    }

    @Test
    fun formatForAdbInputText_stripsControlCharsAndEncodesSpaces() {
        val formatted = ShizukuDeviceAdapter.formatForAdbInputText("hello\nworld\r\u0000 test")
        assertEquals("helloworld%stest", formatted)
    }

    @Test
    fun stripUiAutomatorPrefix_removesStatusLineBeforeXml() {
        val raw = "UI hierchary dumped to: /data/local/tmp/dump.xml\n<?xml version='1.0'?><hierarchy/>"
        val stripped = ShizukuDeviceAdapter.stripUiAutomatorPrefix(raw)
        assertNotNull(stripped)
        assertTrue(stripped!!.startsWith("<?xml"))
        assertNull(ShizukuDeviceAdapter.stripUiAutomatorPrefix("ERROR: could not get idle state"))
    }
}
