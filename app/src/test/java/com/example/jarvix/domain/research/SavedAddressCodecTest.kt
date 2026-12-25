package com.example.jarvix.domain.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedAddressCodecTest {

    @Test
    fun encodeAndDecode_roundTripsMultipleAddressesSafely() {
        val input = listOf(
            SavedAddressEntry(
                id = "home",
                label = "Home",
                city = "Kolkata",
                pincode = "700091",
                addressLine = "Salt Lake Sector V, \"Block A\"",
                isDefault = true
            ),
            SavedAddressEntry(
                id = "office",
                label = "Office",
                city = "Kolkata",
                pincode = "700028",
                addressLine = "Dum Dum",
                isDefault = false
            )
        )

        val encoded = SavedAddressCodec.encode(input)
        val decoded = SavedAddressCodec.decode(encoded)

        assertEquals(2, decoded.size)
        assertEquals("Home", decoded[0].label)
        assertEquals("700091", decoded[0].pincode)
        assertTrue(decoded[0].isDefault)
        assertEquals("Salt Lake Sector V, \"Block A\"", decoded[0].addressLine)

        assertEquals("Office", decoded[1].label)
        assertEquals("700028", decoded[1].pincode)
        assertFalse(decoded[1].isDefault)
    }

    @Test
    fun decode_malformedInputReturnsEmptyList() {
        assertTrue(SavedAddressCodec.decode("").isEmpty())
        assertTrue(SavedAddressCodec.decode("not-json").isEmpty())
    }
}
