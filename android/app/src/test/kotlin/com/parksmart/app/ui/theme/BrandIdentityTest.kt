package com.parksmart.app.ui.theme

import com.parksmart.app.BuildConfig
import com.parksmart.app.R
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandIdentityTest {

    @Test
    fun brandResourcesAndBuildConfigPreserved() {
        // Customer-facing assets compiled into R
        assertNotEquals(0, R.string.app_name)
        assertNotEquals(0, R.drawable.ic_baypilot_mark)
        assertNotEquals(0, R.drawable.ic_launcher_foreground)
        assertNotEquals(0, R.drawable.ic_launcher_background)

        // Internal compatibility identifiers preserved per Section 4
        assertEquals("com.parksmart.app", BuildConfig.APPLICATION_ID)
        assertEquals("1.0", BuildConfig.VERSION_NAME)
        assertEquals("parksmart_reminders", NotificationHelper.CHANNEL_REMINDERS)
        assertEquals("parksmart_overstay", NotificationHelper.CHANNEL_OVERSTAY)
        assertEquals("parksmart_general", NotificationHelper.CHANNEL_GENERAL)
        assertTrue(ParkSmartRepository::class.java.name.startsWith("com.parksmart.app."))
    }
}
