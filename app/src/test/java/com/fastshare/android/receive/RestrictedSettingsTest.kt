package com.fastshare.android.receive

import android.content.pm.PackageInstaller
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestrictedSettingsTest {
    @Test
    fun anAppInstalledFromAFileOnAndroid13NeedsTheSteps() {
        assertTrue(HomeDetector.restrictedSettingsApply(33, PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE))
        assertTrue(HomeDetector.restrictedSettingsApply(36, PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE))
    }

    @Test
    fun aStoreInstallOrAnUnknownSourceDoesNot() {
        assertFalse(HomeDetector.restrictedSettingsApply(33, PackageInstaller.PACKAGE_SOURCE_STORE))
        assertFalse(HomeDetector.restrictedSettingsApply(33, PackageInstaller.PACKAGE_SOURCE_UNSPECIFIED))
        assertFalse(HomeDetector.restrictedSettingsApply(33, null))
    }

    @Test
    fun olderAndroidHasNoRestrictedSettings() {
        assertFalse(HomeDetector.restrictedSettingsApply(32, PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE))
    }
}
