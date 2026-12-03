package com.fastshare.android.transfer

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import com.fastshare.android.AppLog
import com.fastshare.android.model.ContactCard
import com.fastshare.android.model.ContactFields
import com.fastshare.android.model.VCard
import java.io.File

/** Contacts in and out: reading the one picked in Contacts, writing it as a .vcf to send, and reading one that arrived. */
object ContactFiles {
    private const val DIRECTORY = "contact-cards"

    /** A picked contact, and whether its numbers and addresses could be read (else only the name, until access is given). */
    data class Picked(val card: ContactCard, val complete: Boolean)

    /**
     * Reads the contact the system picker returned. The picker only lets FastShare read that contact's own row (its name);
     * its numbers sit under another address, which needs Contacts access unless the phone's picker hands back the data rows
     * themselves (newer Android does). Every query uses no selection, as the newer picker's addresses accept none.
     */
    fun read(context: Context, picked: Uri): Picked? {
        val resolver = context.contentResolver
        var name = ""
        var dataRows = false
        val phones = mutableListOf<String>(); val emails = mutableListOf<String>(); val addresses = mutableListOf<String>()
        resolver.query(picked, null, null, null, null)?.use { cursor ->
            val mime = cursor.getColumnIndex(ContactsContract.Data.MIMETYPE)
            val data1 = cursor.getColumnIndex(ContactsContract.Data.DATA1)
            val display = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
            dataRows = mime >= 0 && data1 >= 0
            while (cursor.moveToNext()) {
                if (name.isEmpty() && display >= 0) name = cursor.getString(display).orEmpty()
                if (dataRows) collect(cursor.getString(mime), cursor.getString(data1), phones, emails, addresses)
                    ?.let { if (name.isEmpty()) name = it }
                if (!dataRows) break
            }
        } ?: return null
        if (dataRows) return Picked(ContactCard(name, phones.distinct(), emails.distinct(), addresses.distinct()), complete = true)
        val entities = Uri.withAppendedPath(picked, ContactsContract.Contacts.Entity.CONTENT_DIRECTORY)
        val complete = try {
            resolver.query(entities, arrayOf(ContactsContract.Contacts.Entity.MIMETYPE, ContactsContract.Contacts.Entity.DATA1), null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) collect(cursor.getString(0), cursor.getString(1), phones, emails, addresses)
                true
            } ?: false
        } catch (_: SecurityException) {
            false
        }
        AppLog.i("Phase: contact picked (${if (complete) "all details" else "name only"})")
        return Picked(ContactCard(name, phones.distinct(), emails.distinct(), addresses.distinct()), complete)
    }

    /** Adds a data row to the right list; returns the name when the row is the contact's name. */
    private fun collect(mime: String?, value: String?, phones: MutableList<String>, emails: MutableList<String>, addresses: MutableList<String>): String? {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) return null
        when (mime) {
            ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> phones.add(v)
            ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE -> emails.add(v)
            ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE -> addresses.add(v)
            ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE -> return v
        }
        return null
    }

    /** Writes the chosen parts of [card] as a .vcf in private storage, ready to send. Each card has its own folder, so one still waiting to go is kept. */
    fun write(context: Context, card: ContactCard, fields: ContactFields): File {
        val directory = File(File(context.cacheDir, DIRECTORY), java.util.UUID.randomUUID().toString())
        directory.mkdirs()
        val file = File(directory, VCard.fileName(card))
        file.writeBytes(VCard.build(card, fields).toByteArray(Charsets.UTF_8))
        return file
    }

    /** Cards from an earlier run are no longer needed. */
    fun deleteAll(context: Context) {
        runCatching { File(context.cacheDir, DIRECTORY).deleteRecursively() }
    }

    /** Reads a received contact file: at most [VCard.MAX_BYTES], so a huge file is never loaded. */
    fun readSaved(context: Context, uri: Uri): ContactCard? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = input.readNBytesCompat(VCard.MAX_BYTES + 1)
            VCard.parse(bytes)
        }
    }.onFailure { AppLog.w("Couldn't read the received contact", it) }.getOrNull()

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    /** Opens the phone's "new contact" screen filled in with [card]; the person saves it there, so no write access is needed. */
    fun saveIntent(card: ContactCard): Intent {
        val rows = ArrayList<ContentValues>()
        card.phones.forEach { rows.add(ContentValues().apply {
            put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
            put(ContactsContract.CommonDataKinds.Phone.NUMBER, it)
            put(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
        }) }
        card.emails.forEach { rows.add(ContentValues().apply {
            put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
            put(ContactsContract.CommonDataKinds.Email.ADDRESS, it)
            put(ContactsContract.CommonDataKinds.Email.TYPE, ContactsContract.CommonDataKinds.Email.TYPE_OTHER)
        }) }
        card.addresses.forEach { rows.add(ContentValues().apply {
            put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE)
            put(ContactsContract.CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS, it)
            put(ContactsContract.CommonDataKinds.StructuredPostal.TYPE, ContactsContract.CommonDataKinds.StructuredPostal.TYPE_HOME)
        }) }
        return Intent(ContactsContract.Intents.Insert.ACTION)
            .setType(ContactsContract.RawContacts.CONTENT_TYPE)
            .putExtra(ContactsContract.Intents.Insert.NAME, card.name)
            .putParcelableArrayListExtra(ContactsContract.Intents.Insert.DATA, rows)
    }
}
