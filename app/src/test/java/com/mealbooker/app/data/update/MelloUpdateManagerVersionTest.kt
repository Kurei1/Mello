package com.mealbooker.app.data.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MelloUpdateManagerVersionTest {

    @Test
    fun `detects higher semantic and prefixed versions`() {
        assertTrue(MelloUpdateManager.isNewerVersion("1.0.3", "1.0.2"))
        assertTrue(MelloUpdateManager.isNewerVersion("v1.1.0", "1.0.9"))
        assertTrue(MelloUpdateManager.isNewerVersion("V2.0.0", "v1.9.9"))
        assertTrue(MelloUpdateManager.isNewerVersion("1.0.3b", "1.0.2b"))
    }

    @Test
    fun `treats stable release as newer than matching beta and increments beta numbers`() {
        assertTrue(MelloUpdateManager.isNewerVersion("1.0.2", "1.0.2b"))
        assertTrue(MelloUpdateManager.isNewerVersion("1.0.2b2", "1.0.2b1"))
        assertTrue(MelloUpdateManager.isNewerVersion("1.0.2beta3", "1.0.2b2"))
    }

    @Test
    fun `returns false for equal older downgrade or blank versions`() {
        assertFalse(MelloUpdateManager.isNewerVersion("1.0.2b", "1.0.2b"))
        assertFalse(MelloUpdateManager.isNewerVersion("v1.0.2", "1.0.2"))
        assertFalse(MelloUpdateManager.isNewerVersion("1.0.2b", "1.0.2"))
        assertFalse(MelloUpdateManager.isNewerVersion("1.0.1", "1.0.2b"))
        assertFalse(MelloUpdateManager.isNewerVersion("", "1.0.2b"))
        assertFalse(MelloUpdateManager.isNewerVersion("   ", "1.0.2b"))
    }
}
