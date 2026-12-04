package com.fastshare.android

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fastshare.android.model.HistoryEntry
import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.OfferedFile
import com.fastshare.android.model.SelectedFile
import com.fastshare.android.model.VideoLocation
import com.fastshare.android.receive.Content
import com.fastshare.android.receive.FileKind
import com.fastshare.android.receive.FilePreview
import com.fastshare.android.receive.FxFile
import com.fastshare.android.receive.FxState
import com.fastshare.android.transfer.NoLocationVideos
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every place a file's picture or icon is drawn, with real files from the phone's gallery (a camera-style MP4 with its
 * index at the end, a wide and a tall photo), so corners, fill, play badges and pictures can be checked by eye. Pass
 * `-e tag <name>` to name the pictures; they are saved in the app's cache, under shots.
 */
@RunWith(AndroidJUnit4::class)
class IconsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val made = ArrayList<Uri>()
    private lateinit var video: SelectedFile
    private lateinit var wide: SelectedFile
    private lateinit var tall: SelectedFile

    @Before fun putFilesInTheGallery() {
        val clip = InstrumentationRegistry.getInstrumentation().context.assets.open("icon_check_clip.mp4").use { it.readBytes() }
        video = SelectedFile(insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "VID_icon_check.mp4", "video/mp4", clip), "VID_icon_check.mp4", clip.size.toLong(), "video/mp4")
        wide = photo("IMG_icon_wide.jpg", 1600, 900)
        tall = photo("IMG_icon_tall.jpg", 900, 1600)
    }

    @After fun takeThemOut() {
        made.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
        NoLocationVideos.clear()
    }

    private fun insert(collection: Uri, name: String, mime: String, bytes: ByteArray): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (mime.startsWith("video")) "DCIM/IconCheck" else "Pictures/IconCheck")
        }
        val uri = requireNotNull(context.contentResolver.insert(collection, values))
        made += uri
        context.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
        return uri
    }

    private fun photo(name: String, width: Int, height: Int): SelectedFile {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), 0xFFFF7A3D.toInt(), 0xFF2E5BFF.toInt(), Shader.TileMode.CLAMP) })
            drawCircle(width / 2f, height / 2f, minOf(width, height) / 4f, Paint().apply { color = 0xFFFFE066.toInt() })
        }
        val bytes = java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        return SelectedFile(insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, name, "image/jpeg", bytes), name, bytes.size.toLong(), "image/jpeg")
    }

    /** The video as it is chosen with "Send location with photos and videos" off. */
    private fun withoutLocation(): SelectedFile =
        video.copy(uri = NoLocationVideos.add(context, video, VideoLocation.Prepared(video.size, emptyList())))

    private fun picture(file: SelectedFile) = Content.read(context, file.uri, FileKind.of(file.name, file.mimeType), file.name)

    /** [whole]: a full screen of its own, drawn as is (no column), with time running freely until it is still. */
    private fun shoot(name: String, whole: Boolean = false, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = whole
        compose.setContent {
            MaterialTheme(colorScheme = GlassColors, typography = Typography()) {
                GlassBackdrop(emptyList()) {
                    if (whole) content()
                    else Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
                }
            }
        }
        // Thumbnails are read off the main thread: let them arrive.
        if (whole) {
            Thread.sleep(2_000); compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            repeat(4) { compose.mainClock.advanceTimeBy(500); Thread.sleep(300) }
        }
        else repeat(6) { compose.mainClock.advanceTimeBy(500); Thread.sleep(400) }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val tag = InstrumentationRegistry.getArguments().getString("tag") ?: "icons"
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val directory = File(instrumentation.targetContext.cacheDir, "shots").apply { mkdirs() }
        File(directory, "${tag}_$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Redmi 9 Power: a camera video shared with the location setting off showed the plain MP4 icon on the Send card. */
    @Test fun aVideoChosenWithoutLocationShowsItsPicture() {
        val preview = picture(withoutLocation())
        assertTrue("the video's frame, read from the original: $preview", preview is FilePreview.Picture)
    }

    /** The same video on the Tap to share panel. */
    @Test fun tapToShareShowsTheFrameOfAVideoChosenWithoutLocation() {
        assertTrue("a thumbnail from the original", com.fastshare.android.tap.tapThumbnail(context, withoutLocation()) != null)
    }

    /** What is sent for it is still the cleaned stream, the size announced, read from the original. */
    @Test fun theVideoChosenWithoutLocationIsStillSentCleaned() {
        val cleaned = withoutLocation()
        val sent = NoLocationVideos.open(context, cleaned.uri).use { it.readBytes() }
        assertTrue("sent through the patched stream", NoLocationVideos.isOurs(cleaned.uri))
        org.junit.Assert.assertEquals(video.size, sent.size.toLong())
    }

    @Test fun sendCard() {
        val cleaned = withoutLocation()
        shoot("send") {
            Text("Video, location off (Redmi case)")
            FilesCard(listOf(cleaned), enabled = true, onPick = {}, onClear = {})
            Text("Several")
            FilesCard(listOf(video, wide, tall, SelectedFile(Uri.parse("content://none/Report.pdf"), "Report.pdf", 200_000, "application/pdf")),
                enabled = true, onPick = {}, onClear = {})
            Text("Recent photos")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RecentPhoto(wide.uri, 0, picked = true, enabled = true) {}
                RecentPhoto(tall.uri, 1, picked = false, enabled = true) {}
            }
        }
    }

    @Test fun tapAndTiles() {
        val cleaned = withoutLocation()
        shoot("tiles") {
            Text("Tap to share: video (location off), photo, video")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                com.fastshare.android.tap.TapPreview(cleaned, 80.dp)
                com.fastshare.android.tap.TapPreview(tall, 80.dp)
                com.fastshare.android.tap.TapPreview(video, 52.dp)
            }
            Text("Preview tiles 140 / 56 / 44")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PreviewTile(rememberRealPreview(cleaned.name, cleaned.mimeType, cleaned.uri, receiving = false, saved = true), cleaned.name, cleaned.mimeType, 140.dp, 24.dp)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PreviewTile(rememberRealPreview(wide.name, wide.mimeType, wide.uri, false, true), wide.name, wide.mimeType, 56.dp, 15.dp)
                        PreviewTile(rememberRealPreview(tall.name, tall.mimeType, tall.uri, false, true), tall.name, tall.mimeType, 56.dp, 15.dp)
                        PreviewTile(rememberRealPreview(video.name, video.mimeType, video.uri, false, true), video.name, video.mimeType, 56.dp, 15.dp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PreviewTile(null, "Clip.mp4", "video/mp4", 44.dp, 12.dp)
                        PreviewTile(null, "Report.pdf", "application/pdf", 44.dp, 12.dp)
                        PreviewTile(null, "Photos.zip", "application/zip", 44.dp, 12.dp)
                        PreviewTile(null, "Holiday", "", 44.dp, 12.dp, folder = true)
                    }
                }
            }
        }
    }

    @Test fun historyRows() {
        val cleaned = withoutLocation()
        fun sent(file: SelectedFile, address: String) = HistoryEntry(System.currentTimeMillis(), false, "Office PC", file.name, file.mimeType, 1, file.size, null, null, address)
        shoot("history") {
            Text("History: sent video, sent video recorded by its address without location, photo")
            HistoryRow(sent(video, video.uri.toString()), short = false)
            HistoryRow(sent(video, cleaned.uri.toString()), short = false)
            HistoryRow(sent(wide, wide.uri.toString()), short = false)
            HistoryRow(HistoryEntry(System.currentTimeMillis(), true, "Office PC", "Notes.docx", "", 1, 20_000, null, null), short = true)
        }
    }

    @Test fun receiveCards() {
        val frame = picture(video)
        val still = picture(wide)
        val clipState = FxState(sender = "Office PC", files = listOf(FxFile(video.name, video.size, video.mimeType, FileKind.VIDEO)),
            total = video.size, completed = video.size, content = listOfNotNull(frame?.let { video.name to it }).toMap())
        val photoState = FxState(sender = "Office PC", files = listOf(FxFile(tall.name, tall.size, tall.mimeType, FileKind.PHOTO)),
            total = tall.size, completed = tall.size, content = listOfNotNull(picture(tall)?.let { tall.name to it }).toMap())
        val clipBitmap = (frame as? FilePreview.Picture)?.image?.let { android.graphics.Bitmap.createBitmap(it.width, it.height, Bitmap.Config.ARGB_8888).also { b -> it.readPixelsInto(b) } }
        val stillBitmap = (still as? FilePreview.Picture)?.image?.let { android.graphics.Bitmap.createBitmap(it.width, it.height, Bitmap.Config.ARGB_8888).also { b -> it.readPixelsInto(b) } }
        val offer = IncomingOffer("Office PC", listOf(OfferedFile("1".repeat(32), video.name, video.size, video.mimeType)))
        val photoOffer = IncomingOffer("Office PC", listOf(OfferedFile("2".repeat(32), wide.name, wide.size, wide.mimeType)))
        shoot("receive") {
            com.fastshare.android.receive.ReceivedDropCard.Card(clipState)
            com.fastshare.android.receive.ReceivedDropCard.Card(photoState)
            val deadline = System.currentTimeMillis() + 20_000
            com.fastshare.android.receive.AcceptDropCard.Card(offer, clipBitmap?.let { video.name to it }, deadline, 30_000, true, {}, {}, {})
            com.fastshare.android.receive.AcceptDropCard.Card(photoOffer, stillBitmap?.let { wide.name to it }, deadline, 30_000, true, {}, {}, {})
        }
    }

    /** A small JPEG of [file]'s picture, as a sender puts in its offer (at most 256 x 256). */
    private fun offerPreview(file: SelectedFile): com.fastshare.android.protocol.OfferPreview? {
        val image = (picture(file) as? FilePreview.Picture)?.image ?: return null
        val full = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888).also { image.readPixelsInto(it) }
        val scale = 200f / maxOf(full.width, full.height)
        val small = Bitmap.createScaledBitmap(full, (full.width * scale).toInt(), (full.height * scale).toInt(), true)
        val bytes = java.io.ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        return com.fastshare.android.protocol.OfferPreview(file.name, bytes)
    }

    @Test fun offers() {
        val files = listOf(video, wide, tall).mapIndexed { i, f -> OfferedFile("$i".repeat(32), f.name, f.size, f.mimeType) }
        val offer = IncomingOffer("Office PC", files, previews = listOfNotNull(offerPreview(video), offerPreview(wide), offerPreview(tall)))
        shoot("offers", whole = true) {
            IncomingSheet(offer, canTrust = true, onAccept = {}, onReject = {}, onAlways = {}, onBlock = {})
        }
    }

    @Test fun snapCatch() {
        val files = listOf(OfferedFile("1".repeat(32), video.name, video.size, video.mimeType))
        shoot("catch") {
            Text("Double Snap catch: the offered video")
            CatchPreview(IncomingOffer("Office PC", files, previews = listOfNotNull(offerPreview(video))))
        }
    }

    @Test fun pcFolderRows() {
        val frame = (picture(video) as? FilePreview.Picture)?.image
        val still = (picture(wide) as? FilePreview.Picture)?.image
        fun bitmap(image: androidx.compose.ui.graphics.ImageBitmap?) =
            image?.let { Bitmap.createBitmap(it.width, it.height, Bitmap.Config.ARGB_8888).also { b -> it.readPixelsInto(b) } }
        val entries = listOf(
            com.fastshare.android.network.PcEntry("Site-walkthrough.mp4", false, 1_200_000_000, 1_730_600_000),
            com.fastshare.android.network.PcEntry("Beach.jpg", false, 4_200_000, 1_730_400_000),
            com.fastshare.android.network.PcEntry("Contract-final.pdf", false, 2_400_000, 1_731_370_000),
        )
        shoot("pcfolders", whole = true) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides GlassColors.onSurface) {
                PcFoldersContent("Office PC", listOf("Documents"), entries, false, null, null, emptySet(),
                    onBack = {}, onCrumb = {}, onOpen = {}, onToggle = {}, onRetry = {}, onPull = {},
                    loadThumb = { entry, _, _ -> if (entry.name.endsWith(".mp4")) bitmap(frame) else if (entry.name.endsWith(".jpg")) bitmap(still) else null })
            }
        }
    }

    /** The receive overlay's open card, saved card (green frame) and fanned stack, with a video and photos. */
    @Test fun receiveOverlay() {
        val frame = picture(video)
        val files = listOf(video, wide, tall)
        val state = FxState(sender = "Office PC", files = files.map { FxFile(it.name, it.size, it.mimeType, FileKind.of(it.name, it.mimeType)) },
            total = files.sumOf { it.size }, completed = files.sumOf { it.size } / 2, speed = 40_000_000,
            content = files.mapNotNull { f -> picture(f)?.let { f.name to it } }.toMap())
        val single = FxState(sender = "Office PC", files = listOf(FxFile(video.name, video.size, video.mimeType, FileKind.VIDEO)),
            total = video.size, completed = video.size, content = listOfNotNull(frame?.let { video.name to it }).toMap())
        shoot("overlay") {
            com.fastshare.android.receive.OpenCard(single)
            com.fastshare.android.receive.SavedCard(single, context)
            com.fastshare.android.receive.SavedCard(state.copy(files = state.files.drop(1)), context)
            Text("Stack tiles 38 / 72 (video, photo)")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                com.fastshare.android.receive.FilePreviewView(state.files[0], state, Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)), compact = true)
                com.fastshare.android.receive.FilePreviewView(state.files[1], state, Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)), compact = true)
                com.fastshare.android.receive.FilePreviewView(state.files[0], state, Modifier.size(210.dp, 268.dp).clip(RoundedCornerShape(24.dp))
                    .border(2.dp, androidx.compose.ui.graphics.Color(0xFF5DE0A5), RoundedCornerShape(24.dp)))
            }
        }
    }

    /** The sending / done view: the stacked cards and the big picture of the file. */
    @Test fun doneStack() {
        shoot("done", whole = true) {
            DevelopScreen(com.fastshare.android.model.UiState(doneTitle = "Sent 3 files", selectedFiles = listOf(video, wide, tall), lastSender = "Office PC"),
                onStop = {}, onDone = {}, onAdd = {}, onOpenDownloads = {})
        }
    }

    @Test fun sendingOneVideo() {
        shoot("sending") {
            DevelopScreen(com.fastshare.android.model.UiState(
                transfer = com.fastshare.android.model.TransferProgress(20_000, video.size, 4_000_000, video.name, receiving = false),
                selectedFiles = listOf(video)), onStop = {}, onDone = {}, onAdd = {}, onOpenDownloads = {})
        }
    }
}

private fun androidx.compose.ui.graphics.ImageBitmap.readPixelsInto(target: Bitmap) {
    val pixels = IntArray(width * height)
    readPixels(pixels, 0, 0, width, height)
    target.setPixels(pixels, 0, width, 0, 0, width, height)
}
