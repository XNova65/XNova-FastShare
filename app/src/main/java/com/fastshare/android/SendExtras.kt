package com.fastshare.android

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.model.ContactCard
import com.fastshare.android.model.ContactFields
import com.fastshare.android.model.PhotoPrivacy
import com.fastshare.android.model.SelectedFile
import com.fastshare.android.transfer.ContactFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Send tab extras (Penpot 26 · 11): the recent photos strip, "Remove location from photos", sending a contact card,
 * and the card shown for a contact that arrived.
 */

private const val PREFS = "send-extras"
private const val RECENT_ASKED = "recentPhotosAsked"

private fun hasRecentPhotosAccess(context: Context): Boolean =
    PhotoPrivacy.recentPhotosPermissions(Build.VERSION.SDK_INT).any {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

/** The newest photos the app may see, newest first (on Android 14 with limited access, just the ones allowed). */
private fun recentPhotos(context: Context, limit: Int = 20): List<Uri> = runCatching {
    val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val found = mutableListOf<Uri>()
    val projection = arrayOf(MediaStore.Images.Media._ID)
    // Android 11+ is told the limit, so only 20 rows are read.
    val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.contentResolver.query(
        collection, projection,
        android.os.Bundle().apply {
            putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media.DATE_ADDED))
            putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, limit)
        }, null,
    ) else context.contentResolver.query(collection, projection, null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC")
    cursor?.use { cursor ->
        while (cursor.moveToNext() && found.size < limit) found.add(ContentUris.withAppendedId(collection, cursor.getLong(0)))
    }
    found.toList()
}.getOrDefault(emptyList())

/**
 * The newest 20 photos at the top of the Send tab. Access is asked for once, the first time the strip is shown;
 * without it nothing is shown and nothing is asked again.
 */
@Composable
fun RecentPhotosStrip(selected: List<SelectedFile>, enabled: Boolean, originalOf: (Uri) -> Uri, onToggle: (Uri) -> Unit) {
    val context = LocalContext.current
    var access by remember { mutableStateOf(hasRecentPhotosAccess(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = hasRecentPhotosAccess(context)
    }
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!access && !prefs.getBoolean(RECENT_ASKED, false)) {
            prefs.edit().putBoolean(RECENT_ASKED, true).apply()
            ask.launch(PhotoPrivacy.recentPhotosPermissions(Build.VERSION.SDK_INT).toTypedArray())
        }
    }
    // Back in the app (access changed in Settings, or the limited selection was changed): check and load again.
    var resumed by remember { mutableStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        access = hasRecentPhotosAccess(context)
        resumed++
        onPauseOrDispose { }
    }
    if (!access) return
    val photos by produceState(emptyList<Uri>(), access, resumed) {
        value = withContext(Dispatchers.IO) { recentPhotos(context) }
    }
    if (photos.isEmpty()) return
    val chosen = remember(selected) { selected.map { originalOf(it.uri) }.toSet() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Recent photos", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 4.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(photos.size, key = { photos[it].toString() }) { index ->
                val uri = photos[index]
                RecentPhoto(uri, index, uri in chosen, enabled) { onToggle(uri) }
            }
        }
    }
}

@Composable
private fun RecentPhoto(uri: Uri, index: Int, picked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    val bitmap by produceState(thumbnails.get(uri), uri) {
        if (value == null) value = withContext(Dispatchers.IO) { thumbnail(context, uri)?.asImageBitmap()?.also { thumbnails.put(uri, it) } }
    }
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.size(72.dp).clip(shape).background(Color.White.copy(alpha = 0.08f))
            .border(if (picked) 3.dp else 1.dp, if (picked) Color.White else Color.White.copy(alpha = 0.18f), shape)
            .toggleable(value = picked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics { contentDescription = "Recent photo ${index + 1}"; stateDescription = if (picked) "Chosen" else "Not chosen" },
    ) {
        bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (picked) Box(
            Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).clip(CircleShape).background(Color.White),
            contentAlignment = Alignment.Center,
        ) { Text("✓", color = Color(0xFF101318), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
    }
}

/** Thumbnails already made, so coming back to the Send tab doesn't decode all 20 again. */
private val thumbnails = android.util.LruCache<Uri, androidx.compose.ui.graphics.ImageBitmap>(40)

private fun thumbnail(context: Context, uri: Uri): Bitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) context.contentResolver.loadThumbnail(uri, Size(240, 240), null)
    else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 240 && bounds.outHeight / (sample * 2) >= 240) sample *= 2
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }
}.getOrNull()

/**
 * "Include location" under the chosen files, small and quiet as in Quick Share. Off: photos go as copies without where
 * they were taken. Ticked: they go untouched, for this send only.
 */
@Composable
fun IncludeLocationTick(checked: Boolean, enabled: Boolean, working: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).glass(FsShape.Chip, shine = false).clip(FsShape.Chip)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The row handles the tap, so the box only shows the state.
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled,
            colors = androidx.compose.material3.CheckboxDefaults.colors(
                checkedColor = Color.White, checkmarkColor = Color(0xFF101318), uncheckedColor = Color.White.copy(alpha = 0.6f),
            ))
        Text(
            if (working && !checked) "Removing location…" else "Include location",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
    }
}

/** Opens Contacts to pick one contact; FastShare then reads only that contact. */
@Composable
fun rememberContactPicker(controller: TransferController): () -> Unit {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri != null) controller.pickedContact(uri)
    }
    return {
        try { pick.launch(null) } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "No contacts app on this phone", Toast.LENGTH_SHORT).show()
        }
    }
}

/** "Send a contact" under Choose files. */
@Composable
fun SendContactButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text("Send a contact", color = MaterialTheme.colorScheme.primary)
    }
}

/** The picked contact with the parts to send ticked (the address is not, unless chosen), then Choose a device. */
@Composable
fun ContactDraftCard(card: ContactCard, complete: Boolean, controller: TransferController) {
    var fields by rememberSaveable(card) { mutableStateOf(listOf(true, true, true, false)) }
    // Only when the picked contact's numbers couldn't be read: Contacts access, asked for here and nowhere else.
    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) controller.rereadContact()
    }
    Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp))) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ContactHeader(card)
            if (!complete) {
                Text("Only the name could be read. Allow FastShare to read contacts to add numbers and email.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                TextButton(onClick = { askContacts.launch(Manifest.permission.READ_CONTACTS) }) {
                    Text("Allow", color = MaterialTheme.colorScheme.primary)
                }
            }
            FieldRow("Name", card.name.ifBlank { null }, fields[0]) { fields = fields.toMutableList().also { l -> l[0] = it } }
            if (card.phones.isNotEmpty()) FieldRow(if (card.phones.size == 1) "Phone" else "Phones", card.phones.joinToString(", "), fields[1]) {
                fields = fields.toMutableList().also { l -> l[1] = it }
            }
            if (card.emails.isNotEmpty()) FieldRow(if (card.emails.size == 1) "Email" else "Emails", card.emails.joinToString(", "), fields[2]) {
                fields = fields.toMutableList().also { l -> l[2] = it }
            }
            if (card.addresses.isNotEmpty()) FieldRow("Address", card.addresses.first().replace('\n', ' '), fields[3]) {
                fields = fields.toMutableList().also { l -> l[3] = it }
            }
            val anything = (fields[0] && card.name.isNotBlank()) || (fields[1] && card.phones.isNotEmpty()) ||
                (fields[2] && card.emails.isNotEmpty()) || (fields[3] && card.addresses.isNotEmpty())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = controller::dismissContact) { Text("Cancel", color = Color.White) }
                Button(
                    onClick = { controller.chooseContact(ContactFields(fields[0], fields[1], fields[2], fields[3])) },
                    enabled = anything, modifier = Modifier.weight(1f).height(48.dp), shape = FsShape.Round,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF101318)),
                ) { Text("Choose a device", fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@Composable
private fun FieldRow(label: String, value: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    if (value == null) return
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ContactHeader(card: ContactCard) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Text(card.initials.ifEmpty { "?" }, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        }
        Column(Modifier.weight(1f)) {
            Text(card.name.ifBlank { "Contact" }, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Contact card", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
    }
}

/** A contact that arrived: name, phone and email, with Save contact and Not now. */
@Composable
fun ReceivedContactCard(card: ContactCard, onDone: () -> Unit) {
    val context = LocalContext.current
    Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp))) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ContactHeader(card)
            // At most a few lines each: a card from anyone can't fill the screen.
            card.phones.take(3).forEach { Text(it, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            card.emails.take(3).forEach { Text(it, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            val more = (card.phones.size - 3).coerceAtLeast(0) + (card.emails.size - 3).coerceAtLeast(0)
            if (more > 0) Text("+$more more", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDone) { Text("Not now", color = Color.White) }
                Button(
                    onClick = {
                        try {
                            context.startActivity(ContactFiles.saveIntent(card))
                            onDone()
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(context, "No contacts app on this phone", Toast.LENGTH_SHORT).show()
                        } catch (error: RuntimeException) {
                            AppLog.w("Couldn't open the new contact screen", error)
                            Toast.makeText(context, "Couldn't open Contacts", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.weight(1f).height(48.dp), shape = FsShape.Round,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF101318)),
                ) { Text("Save contact", fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

/** A received contact file opened from History: read it and show its card in a sheet-like dialog. */
@Composable
fun ReceivedContactDialog(name: String, onClose: () -> Unit) {
    val context = LocalContext.current
    // Null while reading; then the card, or nothing when the file is gone or isn't a contact.
    val card by produceState<Result<ContactCard?>?>(null, name) {
        value = withContext(Dispatchers.IO) {
            Result.success(runCatching {
                com.fastshare.android.receive.Previews.findSaved(context, listOf(name))[name]?.let { ContactFiles.readSaved(context, it) }
            }.getOrNull())
        }
    }
    val read = card
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose) {
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Color(0xFF1B1D24))) {
            val shown = read?.getOrNull()
            if (shown != null) ReceivedContactCard(shown, onClose)
            else Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (read == null) "Reading the contact…" else "Couldn't find $name. It may have been moved or deleted.", fontSize = 14.sp)
                TextButton(onClick = onClose) { Text("Close", color = Color.White) }
            }
        }
    }
}
