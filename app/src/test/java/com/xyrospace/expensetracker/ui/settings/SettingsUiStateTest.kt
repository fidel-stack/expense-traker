package com.xyrospace.expensetracker.ui.settings

import com.xyrospace.expensetracker.data.preferences.ThemeMode
import com.xyrospace.expensetracker.sms.SmsPermissionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsUiStateTest {
    private fun state(status: SmsPermissionStatus, tracking: Boolean, appCanRemove: Boolean = true) =
        SettingsUiState(
            monitoringPreferenceEnabled = tracking,
            permissionStatus = status,
            appCanRemoveAccess = appCanRemove,
        )

    @Test
    fun `a permission in use is left alone`() {
        val state = state(SmsPermissionStatus.GRANTED, tracking = true)
        assertTrue(state.isMonitoringActive)
        assertFalse(state.canRemoveSmsAccess)
        assertFalse(state.canOpenAppSettings)
    }

    @Test
    fun `an unused permission can be removed by the app or in Android settings`() {
        val byApp = state(SmsPermissionStatus.GRANTED, tracking = false)
        assertTrue(byApp.canRemoveSmsAccess)
        assertFalse(byApp.canOpenAppSettings)

        val byUser = state(SmsPermissionStatus.GRANTED, tracking = false, appCanRemove = false)
        assertFalse(byUser.canRemoveSmsAccess)
        assertTrue(byUser.canOpenAppSettings)
    }

    @Test
    fun `tracking is never active while the permission is being removed`() {
        val state = state(SmsPermissionStatus.REMOVAL_PENDING, tracking = true)
        assertFalse(state.isMonitoringActive)
        assertFalse(state.canRemoveSmsAccess)
        assertFalse(state.canOpenAppSettings)
        assertEquals("Being removed", state.permissionStatusLabel)
    }

    @Test
    fun `the theme follows the phone unless one was chosen`() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage("sepia"))
        ThemeMode.entries.forEach { assertEquals(it, ThemeMode.fromStorage(it.storageValue)) }
        assertTrue(ThemeMode.SYSTEM.isDark(systemIsDark = true))
        assertFalse(ThemeMode.SYSTEM.isDark(systemIsDark = false))
        assertFalse(ThemeMode.LIGHT.isDark(systemIsDark = true))
        assertTrue(ThemeMode.DARK.isDark(systemIsDark = false))
    }
}
