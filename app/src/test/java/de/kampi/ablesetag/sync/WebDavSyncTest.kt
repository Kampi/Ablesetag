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

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import de.kampi.ablesetag.XmlTexts
import de.kampi.ablesetag.data.AppDatabase
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.MeterRepository
import de.kampi.ablesetag.data.Reading
import de.kampi.ablesetag.data.WebDavConfig
import de.kampi.ablesetag.domain.ReadingSource
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Two devices with their own databases share a small WebDAV server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebDavSyncTest {
    @get:Rule val temp = TemporaryFolder()
    private val server = MockWebServer()
    private val files = sortedMapOf<String, ByteArray>()
    private var beforePut: (() -> Unit)? = null
    private var now = 1000L

    private fun etag(b: ByteArray) = "\"${b.contentHashCode()}\""

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!.removePrefix("/dav/")
                val old = files[path]
                return when (request.method) {
                    "MKCOL" -> MockResponse().setResponseCode(405)
                    "GET" -> old?.let { MockResponse().setBody(Buffer().write(it)).setHeader("ETag", etag(it)) } ?: MockResponse().setResponseCode(404)
                    "DELETE" -> MockResponse().setResponseCode(204).also { files.remove(path) }
                    "PUT" -> {
                        if (path.endsWith("zaehlerstand.json")) beforePut?.let { beforePut = null; it() }
                        val current = files[path]
                        val match = request.getHeader("If-Match")
                        if (match != null && match != current?.let(::etag) || request.getHeader("If-None-Match") == "*" && current != null) {
                            return MockResponse().setResponseCode(412)
                        }
                        files[path] = request.body.readByteArray()
                        MockResponse().setResponseCode(201)
                    }
                    "PROPFIND" -> MockResponse().setResponseCode(207).setBody(
                        "<d:multistatus xmlns:d=\"DAV:\">" + files.keys.filter { it.startsWith(path) }.joinToString("") { "<d:response><d:href>/dav/$it</d:href></d:response>" } + "</d:multistatus>",
                    )
                    else -> MockResponse().setResponseCode(400)
                }
            }
        }
        server.start()
    }

    @After
    fun stop() = server.shutdown()

    private fun device(name: String) = MeterRepository(
        Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build(),
        temp.newFolder(name),
    ) { now++ }

    private fun sync(d: MeterRepository) = runBlocking { WebDavSync(d, XmlTexts("de")).sync(WebDavConfig(url = server.url("/dav/").toString())).run() }
    private fun reading(id: String, value: Long, photo: Boolean = false) = Reading(id, "m", value, value, ReadingSource.PHOTO, hasPhoto = photo)

    @Test
    fun devicesShareReadingsAndPhotos() = runBlocking {
        val a = device("a")
        val b = device("b")
        a.saveMeter(Meter("m", "Strom"))
        a.saveReading(reading("r1", 5000, photo = true))
        a.photoFile(reading("r1", 0)).writeBytes(byteArrayOf(1, 2, 3))
        sync(a)
        sync(b)
        assertEquals(a.snapshot(), b.snapshot())
        assertArrayEquals(byteArrayOf(1, 2, 3), b.photoFile(reading("r1", 0)).readBytes())
        assertTrue(files.getValue("Zaehlerstand/zaehlerstaende.csv").decodeToString().contains("Strom"))

        b.deleteReading(b.snapshot().readings.single())
        b.saveReading(reading("r2", 6000))
        sync(b)
        sync(a)
        assertEquals(listOf("r2"), a.snapshot().readings.map { it.id })
        assertFalse(a.photoFile(reading("r1", 0)).exists())
        assertFalse(files.containsKey("Zaehlerstand/photos/r1.jpg"))
    }

    @Test
    fun nothingIsLostWhenBothWriteAtTheSameTime() = runBlocking {
        val a = device("a")
        val b = device("b")
        a.saveMeter(Meter("m", "Strom"))
        sync(a)
        sync(b)
        a.saveReading(reading("fromA", 1000))
        b.saveReading(reading("fromB", 2000))
        beforePut = { sync(b) } // b writes between the read and the write of a
        sync(a)
        sync(b)
        assertEquals(setOf("fromA", "fromB"), a.snapshot().readings.map { it.id }.toSet())
        assertEquals(a.snapshot(), b.snapshot())
    }

    @Test
    fun unreadableFileIsNotOverwritten() = runBlocking {
        files["Zaehlerstand/zaehlerstand.json"] = "broken".toByteArray()
        val a = device("a")
        a.saveMeter(Meter("m", "Strom"))
        assertTrue(runCatching { sync(a) }.isFailure)
        assertEquals("broken", files.getValue("Zaehlerstand/zaehlerstand.json").decodeToString())
    }
}
