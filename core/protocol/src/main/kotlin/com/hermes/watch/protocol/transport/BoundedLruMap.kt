package com.hermes.watch.protocol.transport

/** Map that keeps at most [capacity] entries and drops the least recently used. Not thread-safe. */
internal class BoundedLruMap<K, V>(private val capacity: Int) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > capacity
    }

    fun get(key: K): V? = map[key]

    fun put(key: K, value: V) {
        map[key] = value
    }

    fun remove(key: K): V? = map.remove(key)

    val size: Int get() = map.size

    fun containsKey(key: K): Boolean = map.containsKey(key)

    fun clear() = map.clear()
}
