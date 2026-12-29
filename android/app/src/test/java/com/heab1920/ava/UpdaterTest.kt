package com.heab1920.ava

import org.junit.Assert.*
import org.junit.Test

class UpdaterTest {
    @Test fun comparesVersions() {
        assertTrue(Updater.newer("v1.2.1", "1.2.0"))
        assertTrue(Updater.newer("v1.10.0", "1.9.9"))
        assertFalse(Updater.newer("v1.2.0", "1.2.0"))
        assertFalse(Updater.newer("1.1.0", "1.2.0"))
    }
}
