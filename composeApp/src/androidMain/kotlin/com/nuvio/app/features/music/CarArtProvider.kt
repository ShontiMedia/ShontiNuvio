package com.nuvio.app.features.music

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.nuvio.app.core.network.SharedOkHttpClient
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import okhttp3.Request

/**
 * Covers for the car's lists: Android Auto takes pictures only from the app itself, never from the web. It gives out
 * only covers that [CarMusic] has listed, and no other address can be asked for.
 */
class CarArtProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        authority = context?.packageName?.let { "$it.carart" }
        return true
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read only")
        val key = uri.lastPathSegment.orEmpty()
        val address = synchronized(covers) { covers[key] } ?: throw FileNotFoundException("Not listed")
        val folder = File(requireNotNull(context).cacheDir, "car_art").apply { mkdirs() }
        val file = File(folder, key)
        if (!file.exists()) try {
            download(address, folder, file)
        } catch (e: Exception) {
            throw FileNotFoundException("Cover: ${e.message}")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun download(address: String, folder: File, file: File) {
        SharedOkHttpClient.base.newCall(Request.Builder().url(address).build()).execute().use { response ->
            if (!response.isSuccessful) throw FileNotFoundException("${response.code}")
            val part = File.createTempFile("new", null, folder)
            try {
                part.outputStream().use { out -> response.body.byteStream().use { it.copyTo(out) } }
                if (!part.renameTo(file)) throw FileNotFoundException("Not saved")
            } finally {
                part.delete()
            }
        }
        val kept = folder.listFiles().orEmpty()
        if (kept.size > MOST_FILES) kept.sortedBy { it.lastModified() }.take(kept.size - MOST_FILES / 2).forEach { it.delete() }
    }

    override fun getType(uri: Uri): String = "image/*"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        private const val MOST_FILES = 300
        private const val MOST_COVERS = 1_000
        @Volatile private var authority: String? = null
        private val covers = object : LinkedHashMap<String, String>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > MOST_COVERS
        }

        /** The address inside the app for the cover at [address]; null: no cover. */
        fun uriFor(address: String?): Uri? {
            val home = authority ?: return null
            if (address == null || !address.startsWith("https://")) return null
            val key = MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
            synchronized(covers) { covers[key] = address }
            return Uri.Builder().scheme("content").authority(home).appendPath(key).build()
        }
    }
}
