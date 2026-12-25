package com.example.ultrahdr.processing

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Which photos on the phone carry HDR labels, for the grid's badges and its "Not HDR" tab.
 *
 * Reading a photo's header takes a few milliseconds, which adds up over a whole library, so each
 * answer is kept in a small file between launches and a photo is only read again once it changes.
 * It can be deleted at any time: it only saves time, and a conversion always checks the file itself.
 */
internal object HdrIndex {

    private val flags = ConcurrentHashMap<String, Boolean>()

    @Volatile
    private var loaded = false

    /** A converted photo keeps its last-change time, so its size is part of the key too. */
    fun key(photo: LocalPhoto) = "${photo.id}:${photo.modified}:${photo.size}"

    /** Null until the photo has been read. */
    fun known(photo: LocalPhoto): Boolean? = flags[key(photo)]

    /** Reads the photo when it isn't known yet. Null when it can't be opened, which is not remembered. */
    fun check(context: Context, photo: LocalPhoto): Boolean? =
        known(photo) ?: LocalPhotos.readsAsHdr(context, photo.uri)?.also { flags[key(photo)] = it }

    /** Brings back what earlier launches found. Does nothing the second time. */
    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        runCatching { file(context).takeIf { it.exists() }?.readLines().orEmpty() }.getOrDefault(emptyList())
            .forEach { line ->
                val key = line.dropLast(2)
                when {
                    line.endsWith(" 1") -> flags.putIfAbsent(key, true)
                    line.endsWith(" 0") -> flags.putIfAbsent(key, false)
                }
            }
    }

    /** Saves what is known about [photos], the whole library. Photos that are gone are dropped. */
    @Synchronized
    fun save(context: Context, photos: List<LocalPhoto>) {
        val text = StringBuilder(photos.size * 32)
        for (photo in photos) known(photo)?.let { text.append(key(photo)).append(if (it) " 1\n" else " 0\n") }
        runCatching {
            // Written beside the old one and swapped in, so a cut-off write never leaves half a file.
            val fresh = File(context.cacheDir, "$NAME.new")
            fresh.writeText(text.toString())
            if (!fresh.renameTo(file(context))) fresh.delete()
        }
    }

    /** For tests: forgets everything held in memory, as a new launch would. */
    fun forget() {
        flags.clear()
        loaded = false
    }

    private fun file(context: Context) = File(context.cacheDir, NAME)

    private const val NAME = "hdr_index"
}
