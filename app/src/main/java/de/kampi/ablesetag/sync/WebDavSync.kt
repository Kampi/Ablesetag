/*
 * Ablesetag – Zähler ablesen & protokollieren
 * Copyright (C) 2027 Daniel Kampert
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of
 * the GNU General Public License as published by the Free Software Foundation, either
 * version 3 of the License, or (at your option) any later version. See LICENSE for details.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package de.kampi.ablesetag.sync

import de.kampi.ablesetag.R
import de.kampi.ablesetag.Texts
import de.kampi.ablesetag.data.MeterRepository
import de.kampi.ablesetag.data.WebDavConfig
import de.kampi.ablesetag.report.CsvReport
import java.io.IOException

/**
 * Two-way sync with a WebDAV folder:
 *  - zaehlerstand.json: all data, merged with the data of other devices
 *  - zaehlerstaende.csv: the readings as a table, only written
 *  - photos/<id>.jpg: one photo per reading
 */
class WebDavSync(private val repo: MeterRepository, private val texts: Texts) {

    fun sync(config: WebDavConfig, client: WebDavClient = WebDavClient(config.url, config.username, config.password)) =
        Session(config.folder, config.syncPhotos, client)

    inner class Session(private val folder: String, private val photos: Boolean, private val dav: WebDavClient) {

        suspend fun run() {
            dav.mkdirs(folder)
            val merged = exchange()
            dav.put("$folder/$CSV", CsvReport(merged.meters, merged.readings, texts).csv().toByteArray(Charsets.UTF_8), "text/csv")
            if (photos) exchangePhotos(merged)
        }

        /** Reads, merges and writes the data. Starts again when another device was faster. */
        private suspend fun exchange(): SyncFile {
            repeat(ATTEMPTS) {
                val remote = dav.getVersioned("$folder/$DATA")
                // Never overwrite a file that cannot be read, it may come from a newer version of the app
                val known = remote?.let { SyncFile.parse(it.bytes) ?: throw IOException(texts.get(R.string.sync_not_readable, DATA)) }
                val local = SyncFile(meters = repo.allMeters(), readings = repo.allReadings())
                val merged = if (known == null) local else known.merge(local)
                if (known == null || merged != known) {
                    if (!dav.putVersioned("$folder/$DATA", merged.toBytes(), remote?.etag, isNew = remote == null)) return@repeat
                }
                // Only rows that are newer than the local ones now: the user may have changed something in the meantime
                val now = SyncFile(meters = repo.allMeters(), readings = repo.allReadings())
                val result = now.merge(merged)
                repo.takeOver(result.meters - now.meters.toSet(), result.readings - now.readings.toSet())
                return merged
            }
            throw IOException(texts.get(R.string.sync_conflict))
        }

        private fun exchangePhotos(data: SyncFile) {
            val readings = data.readings.filter { it.hasPhoto }
            if (readings.isEmpty()) return
            dav.mkdirs("$folder/$PHOTOS")
            val remote = dav.list("$folder/$PHOTOS").map { it.name }.toSet()
            for (r in readings) {
                val local = repo.photoFile(r)
                val path = "$folder/$PHOTOS/${r.photoName}"
                when {
                    r.deleted -> if (r.photoName in remote) dav.delete(path)
                    r.photoName !in remote -> if (local.exists()) dav.put(path, local.readBytes(), "image/jpeg")
                    !local.exists() -> {
                        // Written under another name first, an interrupted download must not look like a photo
                        val part = java.io.File(local.path + ".part")
                        part.writeBytes(dav.get(path))
                        part.renameTo(local)
                    }
                }
            }
        }
    }

    companion object {
        const val DATA = "zaehlerstand.json"
        const val CSV = "zaehlerstaende.csv"
        const val PHOTOS = "photos"
        private const val ATTEMPTS = 4
    }
}
