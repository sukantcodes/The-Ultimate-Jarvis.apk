package com.jarvis.assistant.comm

import com.jarvis.assistant.comm.compat.DeviceCompatibilityProfile
import com.jarvis.assistant.comm.compat.DeviceCompatibilityProfile.DeviceClass
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceCompatibilityProfileTest {

    @Test
    fun classifyScreenCoversCompactPhoneFoldableAndTablet() {
        assertEquals(DeviceClass.COMPACT_PHONE, DeviceCompatibilityProfile.classifyScreen(320))
        assertEquals(DeviceClass.PHONE, DeviceCompatibilityProfile.classifyScreen(360))
        assertEquals(DeviceClass.PHONE, DeviceCompatibilityProfile.classifyScreen(412))
        assertEquals(DeviceClass.FOLDABLE, DeviceCompatibilityProfile.classifyScreen(560, hasHingeSensor = true))
        assertEquals(DeviceClass.TABLET, DeviceCompatibilityProfile.classifyScreen(600))
        assertEquals(DeviceClass.TABLET, DeviceCompatibilityProfile.classifyScreen(840))
        assertEquals(DeviceClass.OTHER, DeviceCompatibilityProfile.classifyScreen(0))
    }

    @Test
    fun normalizeManufacturerCoversTenPlusAndroidEcosystems() {
        assertEquals("Samsung", DeviceCompatibilityProfile.normalizeManufacturer("samsung"))
        assertEquals("Xiaomi", DeviceCompatibilityProfile.normalizeManufacturer("Redmi"))
        assertEquals("Xiaomi", DeviceCompatibilityProfile.normalizeManufacturer("poco"))
        assertEquals("OPPO", DeviceCompatibilityProfile.normalizeManufacturer("oppo"))
        assertEquals("Realme", DeviceCompatibilityProfile.normalizeManufacturer("realme"))
        assertEquals("Vivo", DeviceCompatibilityProfile.normalizeManufacturer("iQOO"))
        assertEquals("OnePlus", DeviceCompatibilityProfile.normalizeManufacturer("oneplus"))
        assertEquals("Motorola", DeviceCompatibilityProfile.normalizeManufacturer("moto"))
        assertEquals("Google Pixel", DeviceCompatibilityProfile.normalizeManufacturer("google"))
        assertEquals("Nothing", DeviceCompatibilityProfile.normalizeManufacturer("nothing"))
        assertEquals("Unknown", DeviceCompatibilityProfile.normalizeManufacturer("  "))
    }
}
