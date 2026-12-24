package com.example.data

import org.json.JSONObject

/**
 * A grow-only counter per sender/device. Merging uses max per actor, so
 * concurrent increments from different devices survive snapshot and event replay.
 */
object HugCounterState {
    fun increment(raw: String, sender: Partner, deviceId: String): String {
        require(deviceId.isNotBlank())
        val json = parse(raw)
        val actor = "${sender.name}:$deviceId"
        json.put(actor, json.optLong(actor, 0L).coerceAtLeast(0L) + 1L)
        return json.toString()
    }

    fun merge(first: String, second: String): String {
        val merged = parse(first)
        val incoming = parse(second)
        val keys = incoming.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!key.startsWith("${Partner.LYOVA.name}:") &&
                !key.startsWith("${Partner.ULYASHA.name}:")
            ) continue
            merged.put(key, maxOf(merged.optLong(key, 0L), incoming.optLong(key, 0L), 0L))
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
            val namespacedKey = "${sender.name}:${sourceCoupleId}:$deviceId"
            renamed.put(namespacedKey, maxOf(namespacedSource.optLong(key, 0L), 0L))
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
                total += json.optLong(key, 0L).coerceAtLeast(0L)
            }
        }
        return total
    }

    fun total(raw: String): Long = count(raw, Partner.LYOVA) + count(raw, Partner.ULYASHA)

    private fun parse(raw: String): JSONObject = runCatching { JSONObject(raw) }
        .getOrElse { JSONObject() }
}
