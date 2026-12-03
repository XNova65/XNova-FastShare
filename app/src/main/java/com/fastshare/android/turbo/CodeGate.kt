package com.fastshare.android.turbo

import java.security.MessageDigest

/**
 * Who may send over the link behind a shown code ([PhoneCode]). The sender's hello must carry this code's token
 * (`codeToken`). The first phone that brings it uses the code up; after that only that same phone (its certificate
 * fingerprint) gets in again, so a resumed send works and nobody else's photo of the code does. A code that expired
 * unused lets nobody in. A missing token (an older phone) is refused.
 */
class CodeGate(private val token: String, private val expiresAtMillis: Long, private val now: () -> Long = System::currentTimeMillis) {
    @Volatile var usedBy: String? = null
        private set

    val isUsed: Boolean get() = usedBy != null

    @Synchronized
    fun admit(presented: String?, senderFingerprint: String?): Boolean {
        if (presented == null || senderFingerprint == null) return false
        if (!MessageDigest.isEqual(presented.toByteArray(), token.toByteArray())) return false
        val user = usedBy
        if (user != null) return user == senderFingerprint
        if (now() >= expiresAtMillis) return false
        usedBy = senderFingerprint
        return true
    }
}
