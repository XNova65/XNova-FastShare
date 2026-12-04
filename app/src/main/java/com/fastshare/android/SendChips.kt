package com.fastshare.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The other things to send, under Choose files (Penpot Glass 29 · A): one row of small glass pills,
 * Folder, Contact and Clipboard, sharing the width.
 */

/** One pill: its short label, and what TalkBack says for it. */
enum class SendChip(val label: String, val spoken: String) {
    Folder("Folder", "Send a whole folder"),
    Contact("Contact", "Send a contact"),
    Clipboard("Clipboard", "Send clipboard"),
}

/**
 * The pills shown, in order. Nothing while files are chosen or something is being sent; Contact not while a contact
 * is already being made ready; Clipboard only with a paired device to send it to.
 */
fun sendChipsFor(noFiles: Boolean, busy: Boolean, contactDraft: Boolean, paired: Boolean): List<SendChip> = buildList {
    if (!noFiles || busy) return@buildList
    add(SendChip.Folder)
    if (!contactDraft) add(SendChip.Contact)
    if (paired) add(SendChip.Clipboard)
}

/** Line icons in the same style as the app's other glyphs: 24 grid, 1.8 round stroke. */
private object ChipGlyphs {
    private fun build(name: String, vararg paths: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        paths.forEach { data ->
            addPath(
                pathData = addPathNodes(data), stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

    val Folder = build("folder", "M3.5 7.5a2 2 0 0 1 2-2h3.6l2 2h7.4a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2v-10Z")
    val Person = build("person", "M12 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7Z", "M5 20.5a7 7 0 0 1 14 0")
    val Clipboard = build(
        "clipboard", "M9 4.5H7.5a2 2 0 0 0-2 2V19a2 2 0 0 0 2 2h9a2 2 0 0 0 2-2V6.5a2 2 0 0 0-2-2H15",
        "M10 3h4a1 1 0 0 1 1 1v1a1 1 0 0 1-1 1h-4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1Z", "M9 11h6", "M9 15h4",
    )

    fun of(chip: SendChip) = when (chip) {
        SendChip.Folder -> Folder
        SendChip.Contact -> Person
        SendChip.Clipboard -> Clipboard
    }
}

private const val MIN_LABEL_SP = 9f

/** The row of [chips], each the same width with 8 dp between them; [onTap] gets the one tapped. */
@Composable
fun SendChipsRow(chips: List<SendChip>, onTap: (SendChip) -> Unit, modifier: Modifier = Modifier) {
    // One text size for every label, shrunk together until the longest fits (a narrow phone with large text), so the
    // pills read as a set; it starts again from 14 sp whenever the row's width or its pills change.
    var room by remember { mutableIntStateOf(-1) }
    var shown by remember(chips, room) { mutableStateOf(14.sp) }
    // The size each pill's label last fitted at. Keyed on the size itself rather than cleared when it changes, so a
    // layout done at an older size (or a lambda from an earlier composition) can never count: the labels are drawn
    // only once every pill fits at the size now shown, and no frame shows one cut part way through shrinking.
    val fitted = remember(chips, room) { mutableStateMapOf<SendChip, Float>() }
    val ready = chips.all { fitted[it] == shown.value }
    Row(modifier.fillMaxWidth().onSizeChanged { room = it.width }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.forEach { chip ->
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).glass(CircleShape).clip(CircleShape)
                    .clickable(role = Role.Button) { onTap(chip) }
                    .semantics { contentDescription = chip.spoken }
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(ChipGlyphs.of(chip), null, Modifier.size(20.dp), tint = Color.White)
                Spacer(Modifier.width(5.dp))
                // Never wraps; past the smallest size it ends in "…". TalkBack reads the pill's own words instead.
                Text(
                    chip.label, Modifier.weight(1f, fill = false).clearAndSetSemantics { }.drawWithContent { if (ready) drawContent() },
                    color = Color.White, fontSize = shown, fontWeight = FontWeight.Medium,
                    // Clipped (unseen) while still shrinking, as an ellipsis would hide that it doesn't fit.
                    maxLines = 1, softWrap = false, overflow = if (shown.value > MIN_LABEL_SP) TextOverflow.Clip else TextOverflow.Ellipsis,
                    onTextLayout = { layout ->
                        // Shrinks from the size this label was laid out at, so several labels overflowing in one pass
                        // step down once together instead of compounding.
                        val laidOut = layout.layoutInput.style.fontSize.value
                        if (layout.hasVisualOverflow && laidOut > MIN_LABEL_SP) {
                            shown = minOf(shown.value, laidOut * 0.92f).coerceAtLeast(MIN_LABEL_SP).sp
                        } else fitted[chip] = laidOut
                    },
                )
            }
        }
    }
}
