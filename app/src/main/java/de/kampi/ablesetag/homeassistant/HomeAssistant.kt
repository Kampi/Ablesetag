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

import de.kampi.ablesetag.Texts
import de.kampi.ablesetag.data.HomeAssistantConfig
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.MeterRepository
import de.kampi.ablesetag.data.Reading
import de.kampi.ablesetag.domain.SensorCheck

/** Exchange between the readings and Home Assistant. */
class HomeAssistant(private val repo: MeterRepository, private val texts: Texts) {

    fun client(c: HomeAssistantConfig) = HaClient(c.url, c.token, texts)

    /** Looks up missing sensor values, then sends all meters. Deleted meters are removed. */
    suspend fun update(c: HomeAssistantConfig, ha: HaClient = client(c)) {
        fillSensorValues(ha)
        if (!c.publish) return
        val readings = repo.snapshot().readings.groupBy { it.meterId }
        val publisher = HaPublisher(texts)
        for (m in repo.allMeters()) {
            publisher.messages(m, readings[m.id].orEmpty()).forEach { ha.publish(it.topic, it.payload, it.retain) }
        }
    }

    /**
     * Notes the value of the sensor for readings that have none yet. Home Assistant only keeps the
     * history for about ten days, older readings are left alone.
     */
    private suspend fun fillSensorValues(ha: HaClient) {
        val now = System.currentTimeMillis()
        val data = repo.snapshot()
        for (m in data.meters.filter { it.sensorEntity.isNotBlank() }) {
            val open = data.of(m.id).filter { it.sensorValue == null && now - it.time in 0..KEPT }
            for (r in open) {
                val value = sensorValue(ha, m, r.time, now) ?: continue
                // Read again: the user may have edited or deleted it in the meantime
                repo.reading(r.id)?.takeIf { !it.deleted && it.time == r.time }?.let { repo.saveReading(it.copy(sensorValue = value)) }
            }
        }
    }

    private fun sensorValue(ha: HaClient, m: Meter, time: Long, now: Long): Long? =
        SensorCheck.sensorAt(time, ha.history(m.sensorEntity, time - HOUR, minOf(time + HOUR, now)))

    companion object {
        private const val HOUR = 3600_000L
        private const val KEPT = 9 * 24 * HOUR
    }
}
