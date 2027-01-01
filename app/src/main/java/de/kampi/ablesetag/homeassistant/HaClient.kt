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
import de.kampi.ablesetag.domain.Point
import de.kampi.ablesetag.domain.SCALE
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

class HaException(message: String, val code: Int = 0) : IOException(message)

/** An energy, gas or water sensor the user can choose from. */
data class HaSensor(val entityId: String, val name: String, val value: String, val unit: String)

/**
 * Small client for the REST API of Home Assistant with a long-lived access token. MQTT messages are
 * sent with the action mqtt.publish, so the app needs no access to the broker.
 */
class HaClient(
    baseUrl: String,
    private val token: String,
    private val texts: Texts,
    private val client: OkHttpClient = defaultClient,
) {
    private val base: HttpUrl = baseUrl.trim().trimEnd('/').plus("/").toHttpUrl()

    private fun call(path: String, query: Map<String, String?> = emptyMap(), body: JsonObject? = null): String {
        val url = base.newBuilder().addPathSegments("api/$path")
        query.forEach { (k, v) -> url.addQueryParameter(k, v) }
        val req = Request.Builder().url(url.build()).header("Authorization", "Bearer $token")
        if (body != null) req.post(body.toString().toRequestBody("application/json".toMediaType()))
        return client.newCall(req.build()).execute().use { resp ->
            when {
                resp.isSuccessful -> resp.body?.string().orEmpty()
                resp.code == 401 -> throw HaException(texts.get(R.string.ha_401), 401)
                resp.code == 404 -> throw HaException(texts.get(R.string.ha_404), 404)
                else -> throw HaException("HTTP ${resp.code} ${resp.message}", resp.code)
            }
        }
    }

    /** Checks address and token. */
    fun test() {
        call("")
    }

    /** True when the MQTT integration is set up. */
    fun hasMqtt(): Boolean = json.parseToJsonElement(call("services")).jsonArray.any {
        val o = it.jsonObject
        o["domain"]?.jsonPrimitive?.content == "mqtt" && o["services"]?.jsonObject?.containsKey("publish") == true
    }

    fun publish(topic: String, payload: String, retain: Boolean) {
        val body = buildJsonObject {
            put("topic", topic)
            put("payload", payload)
            put("qos", 1)
            put("retain", retain)
        }
        try {
            call("services/mqtt/publish", body = body)
        } catch (e: HaException) {
            // Home Assistant answers 400 to an unknown action
            throw if (e.code == 400 || e.code == 404) HaException(texts.get(R.string.ha_no_mqtt), e.code) else e
        }
    }

    /** All sensors that could count a meter, without the ones of this app. */
    fun meterSensors(): List<HaSensor> = json.parseToJsonElement(call("states")).jsonArray.map { it.jsonObject }.mapNotNull { s ->
        val id = s.text("entity_id") ?: return@mapNotNull null
        val a = s["attributes"] as? JsonObject ?: return@mapNotNull null
        if (!id.startsWith("sensor.") || a.text("device_class") !in METER_CLASSES) return@mapNotNull null
        if (a.text("state_class") !in TOTALS || HaPublisher.OWN_MARK in a) return@mapNotNull null
        HaSensor(id, a.text("friendly_name") ?: id, s.text("state").orEmpty(), a.text("unit_of_measurement").orEmpty())
    }.sortedBy { it.name.lowercase() }

    /** Entity ids of the readings this app has sent, by [HaPublisher.id] of the meter. */
    fun sentMeters(): Map<String, String> = json.parseToJsonElement(call("states")).jsonArray.map { it.jsonObject }.mapNotNull { s ->
        val meter = (s["attributes"] as? JsonObject)?.text(HaPublisher.METER_MARK) ?: return@mapNotNull null
        s.text("entity_id")?.let { meter to it }
    }.toMap()

    /** Current value of a sensor, scaled by [SCALE] and converted to kWh or m³. Null when it has none. */
    fun current(entity: String): Long? {
        val s = json.parseToJsonElement(call("states/$entity")).jsonObject
        return scaled(s.text("state"), s.factor())
    }

    /** Values the sensor reported between [from] and [to], oldest first. */
    fun history(entity: String, from: Long, to: Long): List<Point> {
        val answer = json.parseToJsonElement(
            call(
                "history/period/${Instant.ofEpochMilli(from)}",
                mapOf("filter_entity_id" to entity, "end_time" to Instant.ofEpochMilli(to).toString(), "significant_changes_only" to "0"),
            ),
        ) as JsonArray
        val states = answer.firstOrNull()?.jsonArray.orEmpty().map { it.jsonObject }
        return states.mapNotNull { s ->
            val time = s.text("last_updated") ?: s.text("last_changed") ?: return@mapNotNull null
            val value = scaled(s.text("state"), s.factor()) ?: return@mapNotNull null
            Point(OffsetDateTime.parse(time).toInstant().toEpochMilli(), value)
        }.sortedBy { it.time }
    }

    private fun JsonObject.text(key: String): String? = this[key]?.takeIf { it !is JsonObject && it !is JsonArray }?.jsonPrimitive?.contentOrNull

    private fun JsonObject.factor(): Double = when ((this["attributes"] as? JsonObject)?.text("unit_of_measurement")) {
        "Wh", "L" -> 0.001
        "MWh" -> 1000.0
        else -> 1.0
    }

    private fun scaled(state: String?, factor: Double): Long? =
        state?.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { (it * factor * SCALE).roundToLong() }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val METER_CLASSES = setOf("energy", "gas", "water")
        private val TOTALS = setOf("total", "total_increasing")

        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
