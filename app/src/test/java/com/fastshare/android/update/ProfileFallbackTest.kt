package com.fastshare.android.update

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An update whose compile profile is rejected installs again with the APK alone, once, and that version skips the profile. */
class ProfileFallbackTest {
    @Test
    fun theStatusCodesAreAndroids() {
        assertEquals(PackageInstaller.STATUS_PENDING_USER_ACTION, ProfileFallback.STATUS_PENDING_USER_ACTION)
        assertEquals(PackageInstaller.STATUS_SUCCESS, ProfileFallback.STATUS_SUCCESS)
        assertEquals(PackageInstaller.STATUS_FAILURE_ABORTED, ProfileFallback.STATUS_FAILURE_ABORTED)
    }

    @Test
    fun aFailedInstallWithAProfileIsTriedAgainWithoutIt() {
        listOf(PackageInstaller.STATUS_FAILURE, PackageInstaller.STATUS_FAILURE_INVALID, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
            PackageInstaller.STATUS_FAILURE_STORAGE, PackageInstaller.STATUS_FAILURE_BLOCKED, PackageInstaller.STATUS_FAILURE_CONFLICT,
        ).forEach { assertTrue("status $it", ProfileFallback.retryWithoutProfile(it, hadProfile = true)) }
    }

    @Test
    fun withoutAProfileThereIsNothingToDropSoNoSecondTry() {
        assertFalse(ProfileFallback.retryWithoutProfile(PackageInstaller.STATUS_FAILURE_INVALID, hadProfile = false))
        assertFalse(ProfileFallback.retryWithoutProfile(PackageInstaller.STATUS_FAILURE, hadProfile = false))
    }

    @Test
    fun successWaitingOrCancelledByThePersonIsLeftAlone() {
        assertFalse(ProfileFallback.retryWithoutProfile(PackageInstaller.STATUS_SUCCESS, hadProfile = true))
        assertFalse(ProfileFallback.retryWithoutProfile(PackageInstaller.STATUS_PENDING_USER_ACTION, hadProfile = true))
        assertFalse(ProfileFallback.retryWithoutProfile(PackageInstaller.STATUS_FAILURE_ABORTED, hadProfile = true))
    }

    @Test
    fun theVersionWhoseProfileFailedGoesWithoutOneAndOthersStillGetIt() {
        assertTrue(ProfileFallback.sendProfile("0.4.0", failedWithProfile = null))
        assertFalse(ProfileFallback.sendProfile("0.4.0", failedWithProfile = "0.4.0"))
        assertTrue(ProfileFallback.sendProfile("0.4.1", failedWithProfile = "0.4.0"))
    }
}
