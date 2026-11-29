package com.fastshare.android

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fastshare.android.network.AvatarClient
import com.fastshare.android.network.TrustedDeviceStore
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A paired phone fetches the PC's profile photo over the real network, from adb with no screen. */
@RunWith(AndroidJUnit4::class)
class AvatarFetchTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val args get() = InstrumentationRegistry.getArguments()

    @Test fun fetchFromPc() {
        assumeTrue(args.getString("role") == "avatar")
        val pc = TrustedDeviceStore.get(context).all.first()
        val address = args.getString("address") ?: requireNotNull(pc.address)
        val photo = AvatarClient.fetch(address, pc.port, pc.fingerprint)
        Log.i("FsAvatar", "fetched=${photo != null} tag=${photo?.tag} bytes=${photo?.bytes?.size} acceptable=${photo?.let { DeviceProfile.isAcceptable(it.bytes) }}")
        if (photo != null) {
            val saved = DeviceProfile.savePeer(context, pc.fingerprint, photo.tag, photo.bytes)
            Log.i("FsAvatar", "saved=$saved cachedTag=${DeviceProfile.peerTag(context, pc.fingerprint)} decodes=${DeviceProfile.peerBitmap(context, pc.fingerprint) != null}")
            DeviceProfile.forgetPeer(context, pc.fingerprint)
        }
    }
}
