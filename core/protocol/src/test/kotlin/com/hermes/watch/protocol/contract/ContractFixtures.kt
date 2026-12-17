package com.hermes.watch.protocol.contract

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Reads the recorded contract under `src/test/resources/contract/<dialect>/`: the pinned OpenRPC
 * subset written by `scripts/contract/openrpc.py pin`, and the fixtures beside it.
 */
internal class ContractFixtures(private val dialect: String) {
    fun text(path: String): String {
        val resource = "/contract/$dialect/$path"
        val stream = ContractFixtures::class.java.getResourceAsStream(resource)
            ?: error("Missing fixture $resource")
        return stream.bufferedReader().use { it.readText() }
    }

    fun json(path: String): JsonElement = Json.parseToJsonElement(text(path))

    /** One frame per non-blank line. */
    fun frames(path: String): List<JsonObject> =
        text(path).lineSequence().filter { it.isNotBlank() }.map { Json.parseToJsonElement(it).jsonObject }.toList()

    val pinned: JsonObject by lazy { json("openrpc-pinned.json").jsonObject }

    /** Contract names by section (`methods`, `x-canonical-methods`, `x-server-requests`, `x-notifications`). */
    fun names(section: String): Set<String> =
        pinned["names"]!!.jsonObject[section]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()

    val allNames: Set<String> by lazy { pinned["names"]!!.jsonObject.keys.flatMap(::names).toSet() }

    /** The resolved schema of a watched name, such as `method/session.list`, and [part] `params` or `result`. */
    fun schema(key: String, part: String): JsonElement {
        val watched = pinned["watched"]!!.jsonObject[key] ?: error("$key is not watched in openrpc-pinned.json")
        return watched.jsonObject[part] ?: error("$key has no $part schema")
    }

    companion object {
        /** Single-frame RPC fixtures, one per contract name the app uses. */
        val RPC_FILES = listOf(
            "rpc/gateway.ready.json",
            "rpc/client.capabilities.json",
            "rpc/runtime.describe.json",
            "rpc/session.list.json",
            "rpc/session.create.json",
            "rpc/prompt.submit.json",
            "rpc/session.events.since.json",
            "rpc/approval.json",
            "rpc/approval.cancelled.json",
        )
        /** Recorded turns: chat with tool calls and an approval, a cancelled turn, and failures. */
        val TURN_FILES = listOf("rpc/turn-chat.jsonl", "rpc/turn-cancel.jsonl", "rpc/turn-error.jsonl")
    }
}

/**
 * The JSON Schema subset the generated OpenRPC contract uses: `type`, `enum`, `const`, `anyOf`,
 * `properties`, `required`, `additionalProperties`, `items` and the length bounds. Formats and
 * patterns are not checked. Returns one message per violation, prefixed with its JSON path.
 */
internal object SchemaCheck {
    fun violations(schema: JsonElement, value: JsonElement, path: String = "$"): List<String> {
        val s = schema as? JsonObject ?: return emptyList()
        val out = mutableListOf<String>()
        s["anyOf"]?.jsonArray?.let { options ->
            if (options.none { violations(it, value, path).isEmpty() }) out += "$path matches no anyOf option"
        }
        s["const"]?.let { if (it != value) out += "$path is not $it" }
        s["enum"]?.jsonArray?.let { if (value !in it) out += "$path is not one of $it" }
        s["type"]?.let { type ->
            val allowed = (type as? JsonArray)?.map { it.jsonPrimitive.content } ?: listOf(type.jsonPrimitive.content)
            if (allowed.none { typeMatches(it, value) }) {
                out += "$path is not ${allowed.joinToString("|")}"
                return out
            }
        }
        if (value is JsonPrimitive && value.isString) {
            s["minLength"]?.jsonPrimitive?.longOrNull?.let { if (value.content.length < it) out += "$path is shorter than $it" }
            s["maxLength"]?.jsonPrimitive?.longOrNull?.let { if (value.content.length > it) out += "$path is longer than $it" }
        }
        if (value is JsonObject) {
            val properties = s["properties"]?.jsonObject.orEmpty()
            s["required"]?.jsonArray?.forEach { name ->
                if (name.jsonPrimitive.content !in value) out += "$path.${name.jsonPrimitive.content} is required"
            }
            val additional = s["additionalProperties"]
            value.forEach { (name, child) ->
                val childSchema = properties[name]
                when {
                    childSchema != null -> out += violations(childSchema, child, "$path.$name")
                    additional is JsonPrimitive && additional.booleanOrNull == false -> out += "$path.$name is not allowed"
                    additional is JsonObject -> out += violations(additional, child, "$path.$name")
                }
            }
        }
        if (value is JsonArray) {
            s["items"]?.let { items -> value.forEachIndexed { i, child -> out += violations(items, child, "$path[$i]") } }
        }
        return out
    }

    private fun typeMatches(type: String, value: JsonElement): Boolean = when (type) {
        "object" -> value is JsonObject
        "array" -> value is JsonArray
        "null" -> value is JsonNull
        "string" -> value is JsonPrimitive && value.isString
        "boolean" -> value is JsonPrimitive && !value.isString && value.booleanOrNull != null
        "integer" -> value is JsonPrimitive && !value.isString && value.longOrNull != null
        "number" -> value is JsonPrimitive && !value.isString && value !is JsonNull && value.content.toDoubleOrNull() != null
        else -> true
    }
}
