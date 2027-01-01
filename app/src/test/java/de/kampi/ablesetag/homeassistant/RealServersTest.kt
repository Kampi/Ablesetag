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

package de.kampi.ablesetag.homeassistant

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import de.kampi.ablesetag.XmlTexts
import de.kampi.ablesetag.data.AppDatabase
import de.kampi.ablesetag.data.HomeAssistantConfig
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.MeterRepository
import de.kampi.ablesetag.data.Reading
import de.kampi.ablesetag.data.WebDavConfig
import de.kampi.ablesetag.domain.ReadingSource
import de.kampi.ablesetag.sync.WebDavSync
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Talks to real servers. Skipped unless the environment names them; never use your own servers, the
 * test creates and deletes entities and files:
 *   TEST_HA_URL, TEST_HA_TOKEN   Home Assistant with the MQTT integration
 *   TEST_DAV_URL                 WebDAV server without a password
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RealServersTest {
    @get:Rule val temp = TemporaryFolder()
    private val texts = XmlTexts("de")

    private fun repo(name: String) = MeterRepository(
        Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build(),
        temp.newFolder(name),
    )

    @Test
    fun homeAssistant() = runBlocking {
        val url = System.getenv("TEST_HA_URL").orEmpty()
        assumeTrue(url.isNotEmpty())
        val config = HomeAssistantConfig(url, System.getenv("TEST_HA_TOKEN")!!)
        val ha = HaClient(config.url, config.token, texts)
        fun state(entity: String): String? = OkHttpClient().newCall(
            Request.Builder().url("$url/api/states/$entity").header("Authorization", "Bearer ${config.token}").build(),
        ).execute().use { if (it.code == 404) null else it.body!!.string() }

        ha.test()
        assertTrue(ha.hasMqtt())
        assertEquals(401, (runCatching { HaClient(url, "wrong", texts).test() }.exceptionOrNull() as HaException).code)

        // A sensor of somebody else that counts the same meter
        ha.publish(
            "homeassistant/sensor/foreign/config",
            """{"name":"Fremdsensor","unique_id":"foreign","object_id":"foreign","default_entity_id":"sensor.foreign","state_topic":"foreign/state","unit_of_measurement":"kWh","device_class":"energy","state_class":"total_increasing"}""",
            true,
        )
        Thread.sleep(1500)
        ha.publish("foreign/state", "1234.0", true)
        Thread.sleep(1500)
        val photoTime = System.currentTimeMillis()
        Thread.sleep(500)

        val repo = repo("ha")
        val meter = Meter("aaaa-bbbb-cccc-dddd", "Testzähler", number = "42", sensorEntity = "sensor.foreign")
        repo.saveMeter(meter)
        repo.saveReading(Reading("r0", meter.id, photoTime - 10 * 86_400_000L, 1_134_500, ReadingSource.MANUAL))
        repo.saveReading(Reading("r1", meter.id, photoTime, 1_234_500, ReadingSource.PHOTO))
        val service = HomeAssistant(repo, texts)
        service.update(config)
        Thread.sleep(2000)

        assertEquals(1_234_000L, repo.reading("r1")!!.sensorValue)
        val reading = state("sensor.testzahler_zahlerstand")!!
        println(reading)
        assertTrue(reading.contains("\"state\":\"1234.5"))
        assertTrue(reading.contains("\"state_class\":\"total\""))
        assertTrue(state("sensor.testzahler_abweichung_des_sensors")!!.contains("\"state\":\"-0.5"))
        assertTrue(state("sensor.testzahler_verbrauch_pro_tag")!!.contains("\"state\":\"10.0"))
        assertEquals("sensor.testzahler_zahlerstand", ha.sentMeters()[HaPublisher.id(meter)])
        assertEquals(listOf("sensor.foreign"), ha.meterSensors().map { it.entityId })

        repo.deleteMeter(meter.id)
        service.update(config)
        ha.publish("homeassistant/sensor/foreign/config", "", true)
        Thread.sleep(1500)
        assertEquals(null, state("sensor.testzahler_zahlerstand"))
    }

    @Test
    fun webDav() = runBlocking {
        val url = System.getenv("TEST_DAV_URL").orEmpty()
        assumeTrue(url.isNotEmpty())
        val config = WebDavConfig(url, folder = "Test/Zähler stände")
        val a = repo("a")
        val b = repo("b")
        val r = Reading("r1", "m", 1000, 5000, ReadingSource.PHOTO, hasPhoto = true)
        a.saveMeter(Meter("m", "Strom"))
        a.saveReading(r)
        a.photoFile(r).writeBytes(ByteArray(300_000) { it.toByte() })
        WebDavSync(a, texts).sync(config).run()
        WebDavSync(b, texts).sync(config).run()
        assertEquals(a.snapshot(), b.snapshot())
        assertEquals(300_000L, b.photoFile(r).length())
        b.deleteReading(r)
        WebDavSync(b, texts).sync(config).run()
        WebDavSync(a, texts).sync(config).run()
        assertTrue(a.snapshot().readings.isEmpty())
        assertFalse(a.photoFile(r).exists())
    }
}
