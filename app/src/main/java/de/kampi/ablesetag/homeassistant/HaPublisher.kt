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

import de.kampi.ablesetag.R
import de.kampi.ablesetag.Texts
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.Reading
import de.kampi.ablesetag.domain.Consumption
import de.kampi.ablesetag.domain.SCALE
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.Locale

data class MqttMessage(val topic: String, val payload: String, val retain: Boolean = true)

/**
 * Messages for Home Assistant: every meter becomes a device with the entities meter reading, time
 * of the last reading, consumption per day and, with a sensor, its deviation (MQTT discovery).
 */
class HaPublisher(private val texts: Texts) {

    private class Entity(val key: String, val name: Int, val extra: Map<String, String>)

    /** Discovery and values of one meter. [readings] belong to this meter, oldest first. */
    fun messages(m: Meter, readings: List<Reading>): List<MqttMessage> {
        if (m.deleted) return ENTITIES.map { MqttMessage(configTopic(m, it), "") } + MqttMessage(stateTopic(m), "")
        // "total" and not "total_increasing": a corrected typing error must not count as a new meter
        val entities = listOf(
            Entity("reading", R.string.ha_entity_reading, mapOf("device_class" to m.type.deviceClass, "unit_of_measurement" to m.type.unit, "state_class" to "total")),
            Entity("last_read", R.string.ha_entity_last_read, mapOf("device_class" to "timestamp", "entity_category" to "diagnostic")),
            Entity("per_day", R.string.ha_entity_per_day, mapOf("unit_of_measurement" to "${m.type.unit}/d", "state_class" to "measurement", "icon" to "mdi:chart-line")),
            Entity("deviation", R.string.ha_entity_deviation, mapOf("unit_of_measurement" to m.type.unit, "state_class" to "measurement", "icon" to "mdi:scale-unbalanced", "entity_category" to "diagnostic")),
        )
        val configs = entities.map { e ->
            // An empty message removes the entity
            if (e.key == "deviation" && m.sensorEntity.isBlank()) MqttMessage(configTopic(m, e.key), "") else discovery(m, e)
        }
        val last = readings.lastOrNull() ?: return configs
        return configs + MqttMessage(stateTopic(m), state(m, last, readings))
    }

    private fun discovery(m: Meter, e: Entity) = MqttMessage(
        configTopic(m, e.key),
        buildJsonObject {
            put("name", texts.get(e.name))
            put("unique_id", "zaehlerstand_${id(m)}_${e.key}")
            put("state_topic", stateTopic(m))
            put("value_template", "{{ value_json.${e.key} }}")
            // The attributes mark the entities of this app, see HaClient.meterSensors
            if (e.key == "reading") {
                put("json_attributes_topic", stateTopic(m))
                put("json_attributes_template", "{{ {'$OWN_MARK': value_json.source, '$METER_MARK': '${id(m)}'} | tojson }}")
            }
            e.extra.forEach { (k, v) -> put(k, v) }
            put(
                "device",
                buildJsonObject {
                    put("identifiers", JsonArray(listOf(JsonPrimitive("zaehlerstand_${id(m)}"))))
                    put("name", m.name)
                    put("model", texts.get(m.type.label))
                    put("manufacturer", texts.get(R.string.app_name))
                    if (m.number.isNotBlank()) put("serial_number", m.number)
                },
            )
        }.toString(),
    )

    private fun state(m: Meter, last: Reading, readings: List<Reading>): String = buildJsonObject {
        put("reading", number(last.value / SCALE.toDouble()))
        put("last_read", Instant.ofEpochMilli(last.time).toString())
        put("per_day", Consumption(readings.map { it.point }, m.digits).perDay()?.let { number(it / SCALE) } ?: JsonNull)
        put("deviation", last.sensorValue?.let { number((it - last.value) / SCALE.toDouble()) } ?: JsonNull)
        put("source", last.source.name.lowercase())
    }.toString()

    private fun number(v: Double) = JsonPrimitive("%.3f".format(Locale.ROOT, v).toBigDecimal())

    private fun configTopic(m: Meter, key: String) = "homeassistant/sensor/zaehlerstand_${id(m)}/$key/config"
    private fun stateTopic(m: Meter) = "zaehlerstand/${id(m)}/state"
    companion object {
        const val OWN_MARK = "zaehlerstand_source"
        const val METER_MARK = "zaehlerstand_meter"

        /** Name of a meter in topics and ids. */
        fun id(m: Meter) = m.id.filter { it.isLetterOrDigit() }.take(12)

        private val ENTITIES = listOf("reading", "last_read", "per_day", "deviation")
    }
}
