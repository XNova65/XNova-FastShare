package com.fastshare.android.update

/**
 * The compile profile (.dm) is installed in the same session as the APK. If Android (or a phone maker's build) rejects the
 * pair, the update must still get through: it is tried once more with the APK alone, and that version goes without a
 * profile from then on, so a rejected profile can never keep an update (or a later fix) away.
 */
object ProfileFallback {
    // PackageInstaller's status codes, written out so this stays plain Kotlin.
    const val STATUS_PENDING_USER_ACTION = -1
    const val STATUS_SUCCESS = 0
    const val STATUS_FAILURE_ABORTED = 3

    /**
     * Whether to install again without the profile: only after an install that carried one failed. Not when it worked,
     * is waiting for the person, or the person cancelled it (asking again would only nag).
     */
    fun retryWithoutProfile(status: Int, hadProfile: Boolean): Boolean =
        hadProfile && status != STATUS_SUCCESS && status != STATUS_PENDING_USER_ACTION && status != STATUS_FAILURE_ABORTED

    /** Whether to send a profile with [version]: not once an install of that version with its profile has failed. */
    fun sendProfile(version: String, failedWithProfile: String?): Boolean = version != failedWithProfile
}
