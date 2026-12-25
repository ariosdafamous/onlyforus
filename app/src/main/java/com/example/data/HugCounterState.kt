package com.example.data

import org.json.JSONException
import org.json.JSONObject

/**
 * A grow-only counter per sender/device. Merging uses max per actor, so
 * concurrent increments from different devices survive snapshot and event replay.
 *
 * The JSON is validated strictly: malformed input is rejected with
 * [IllegalArgumentException] instead of being silently replaced by an empty state,
 * so corrupted local data or a corrupted remote event cannot reset or duplicate counters.
 * All additions use [Math.addExact] and fail with [ArithmeticException] on overflow.
 */
object HugCounterState {
    fun increment(raw: String, sender: Partner, deviceId: String): String {
        require(deviceId.isNotBlank())
        val json = parse(raw)
        val actor = "${sender.name}:$deviceId"
        json.put(actor, Math.addExact(readCount(json, actor), 1L))
        return json.toString()
    }

    fun merge(first: String, second: String): String {
        val merged = parse(first)
        val incoming = parse(second)
        val keys = incoming.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!isCounterKey(key)) continue
            merged.put(key, maxOf(readCount(merged, key), readCount(incoming, key)))
        }
        return merged.toString()
    }

    /**
     * Imports counters from an independent couple space without collapsing counters
     * that happen to share the same sender/device key. The source space ID makes
     * namespacing deterministic, so retrying the same migration is idempotent.
     * Keys that are already namespaced with the same source space are left as is,
     * so passing an already merged state as the source cannot prefix it twice.
     */
    fun mergeFromSeparateSpace(target: String, source: String, sourceCoupleId: String): String {
        require(sourceCoupleId.isNotBlank())
        val namespacedSource = parse(source)
        val keys = namespacedSource.keys()
        val renamed = JSONObject()
        while (keys.hasNext()) {
            val key = keys.next()
            val sender = Partner.values().firstOrNull { key.startsWith("${it.name}:") } ?: continue
            val deviceId = key.removePrefix("${sender.name}:")
            if (deviceId.startsWith("$sourceCoupleId:")) continue
            val namespacedKey = "${sender.name}:$sourceCoupleId:$deviceId"
            renamed.put(namespacedKey, maxOf(readCount(renamed, namespacedKey), readCount(namespacedSource, key)))
        }
        return merge(target, renamed.toString())
    }

    fun count(raw: String, sender: Partner): Long {
        val json = parse(raw)
        var total = 0L
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key.startsWith("${sender.name}:")) {
                total = Math.addExact(total, readCount(json, key))
            }
        }
        return total
    }

    fun total(raw: String): Long = Math.addExact(count(raw, Partner.LYOVA), count(raw, Partner.ULYASHA))

    private fun isCounterKey(key: String): Boolean =
        key.startsWith("${Partner.LYOVA.name}:") || key.startsWith("${Partner.ULYASHA.name}:")

    private fun readCount(json: JSONObject, key: String): Long {
        val value = json.opt(key)
        if (value == null || value == JSONObject.NULL) return 0L
        val number = when (value) {
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull() ?: return 0L
            else -> return 0L
        }
        return number.coerceAtLeast(0L)
    }

    private fun parse(raw: String): JSONObject {
        val text = raw.trim()
        if (text.isEmpty()) return JSONObject()
        return try {
            JSONObject(text)
        } catch (error: JSONException) {
            throw IllegalArgumentException("Повреждённые данные счётчиков объятий", error)
        }
    }
}
