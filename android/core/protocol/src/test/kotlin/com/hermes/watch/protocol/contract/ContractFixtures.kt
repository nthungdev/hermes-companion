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
 * Reads the recorded contract under `contract/<dialect>/`: the pinned OpenRPC
 * subset written by `scripts/contract/openrpc.py pin`, and the fixtures beside it. [openrpc] picks the
 * pinned contract or the one of the oldest supported gateway.
 */
internal class ContractFixtures(private val dialect: String, private val openrpc: String = "openrpc-pinned.json") {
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

    val pinned: JsonObject by lazy { json(openrpc).jsonObject }

    /** Contract names by section (`methods`, `x-canonical-methods`, `x-server-requests`, `x-notifications`). */
    fun names(section: String): Set<String> {
        val names = pinned["names"]?.jsonObject?.get(section) ?: error("$openrpc has no names.$section")
        return names.jsonArray.map { it.jsonPrimitive.content }.toSet()
    }

    /** Every name in the four [SECTIONS]; other keys under `names` are ignored. */
    val allNames: Set<String> by lazy { SECTIONS.flatMap(::names).toSet() }

    /** The resolved schema of a watched name, such as `method/session.list`, and [part] `params` or `result`. */
    fun schema(key: String, part: String): JsonElement {
        val watched = pinned["watched"]!!.jsonObject[key] ?: error("$key is not watched in $openrpc")
        return watched.jsonObject[part] ?: error("$key has no $part schema")
    }

    companion object {
        /** The OpenRPC sections `openrpc.py pin` records under `names`. */
        val SECTIONS = listOf("methods", "x-canonical-methods", "x-server-requests", "x-notifications")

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
        val TURN_FILES = listOf("rpc/turn-chat.jsonl", "rpc/turn-cancel.jsonl", "rpc/turn-error.jsonl", "rpc/turn-long.jsonl")
    }
}

/**
 * The JSON Schema subset the generated OpenRPC contract uses: boolean schemas, `type`, `enum`,
 * `const`, `anyOf`, `oneOf`, `properties`, `required`, `additionalProperties`, `items`, `maxItems`
 * and the length bounds. `pattern`, `default` and `discriminator` are read but not checked. Any other keyword, such as an
 * unresolved `$ref`, or an unknown `type` is reported as a violation, so a schema the checker cannot
 * read never passes. Returns one message per violation, prefixed with its JSON path.
 */
internal object SchemaCheck {
    private val KEYWORDS = setOf(
        "type", "enum", "const", "anyOf", "properties", "required", "additionalProperties", "items",
        "maxItems", "minLength", "maxLength", "pattern", "default", "oneOf", "discriminator",
    )
    private val TYPES = setOf("object", "array", "null", "string", "boolean", "integer", "number")

    fun violations(schema: JsonElement, value: JsonElement, path: String = "$"): List<String> {
        val s = when {
            schema is JsonPrimitive && schema.booleanOrNull == true -> return emptyList()
            schema is JsonPrimitive && schema.booleanOrNull == false -> return listOf("$path is not allowed")
            schema is JsonObject -> schema
            else -> return listOf("$path has an unreadable schema $schema")
        }
        val out = mutableListOf<String>()
        (s.keys - KEYWORDS).forEach { out += "$path schema uses unsupported keyword $it" }
        s["anyOf"]?.jsonArray?.let { options ->
            if (options.none { violations(it, value, path).isEmpty() }) out += "$path matches no anyOf option"
        }
        // A discriminator only names the branch oneOf already picks, so it is not checked.
        s["oneOf"]?.jsonArray?.let { options ->
            if (options.count { violations(it, value, path).isEmpty() } != 1) out += "$path does not match exactly one oneOf option"
        }
        s["const"]?.let { if (it != value) out += "$path is not $it" }
        s["enum"]?.jsonArray?.let { if (value !in it) out += "$path is not one of $it" }
        s["type"]?.let { type ->
            val allowed = (type as? JsonArray)?.map { it.jsonPrimitive.content } ?: listOf(type.jsonPrimitive.content)
            (allowed - TYPES).forEach { out += "$path schema uses unsupported type $it" }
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
                    additional != null -> out += violations(additional, child, "$path.$name")
                }
            }
        }
        if (value is JsonArray) {
            s["maxItems"]?.jsonPrimitive?.longOrNull?.let { if (value.size > it) out += "$path has more than $it items" }
            s["items"]?.let { items -> value.forEachIndexed { i, child -> out += violations(items, child, "$path[$i]") } }
        }
        return out
    }

    private fun number(value: JsonElement): Double? =
        if (value is JsonPrimitive && !value.isString && value !is JsonNull) value.content.toDoubleOrNull() else null

    private fun typeMatches(type: String, value: JsonElement): Boolean = when (type) {
        "object" -> value is JsonObject
        "array" -> value is JsonArray
        "null" -> value is JsonNull
        "string" -> value is JsonPrimitive && value.isString
        "boolean" -> value is JsonPrimitive && !value.isString && value.booleanOrNull != null
        // JSON Schema counts 1.0 as an integer.
        "integer" -> number(value)?.let { it % 1.0 == 0.0 } == true
        "number" -> number(value) != null
        else -> false
    }
}
