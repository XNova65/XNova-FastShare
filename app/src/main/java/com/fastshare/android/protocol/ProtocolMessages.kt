package com.fastshare.android.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.boolean

object ProtocolMessages {
    const val VERSION = 1

    fun message(type: String, block: JsonObjectBuilder.() -> Unit = {}): JsonObject =
        buildJsonObject {
            put("type", JsonPrimitive(type))
            block()
        }

    fun parse(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    fun JsonObjectBuilder.put(name: String, value: String) = put(name, JsonPrimitive(value))

    fun JsonObjectBuilder.put(name: String, value: Long) = put(name, JsonPrimitive(value))

    fun JsonObjectBuilder.put(name: String, value: Int) = put(name, JsonPrimitive(value))

    fun JsonObjectBuilder.put(name: String, value: Boolean) = put(name, JsonPrimitive(value))

    fun JsonObject.string(name: String): String = getValue(name).jsonPrimitive.content

    fun JsonObject.long(name: String): Long = getValue(name).jsonPrimitive.long

    fun JsonObject.boolean(name: String): Boolean = getValue(name).jsonPrimitive.boolean

    fun JsonObject.objects(name: String): List<JsonObject> = getValue(name).jsonArray.map { it.jsonObject }

    fun fileArray(items: List<JsonObject>): JsonArray = buildJsonArray { items.forEach(::add) }
}
