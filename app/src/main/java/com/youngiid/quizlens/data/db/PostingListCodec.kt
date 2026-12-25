package com.youngiid.quizlens.data.db

import java.io.ByteArrayOutputStream

/**
 * Compact Delta + unsigned LEB128 VarInt codec for sorted LongArray question IDs.
 * Reduces SQLite blob footprint by ~70% compared to raw 64-bit longs.
 */
object PostingListCodec {

    fun encode(sortedIds: LongArray): ByteArray {
        if (sortedIds.isEmpty()) return ByteArray(0)
        val sorted = sortedIds.copyOf().apply { sort() }
        val out = ByteArrayOutputStream(sorted.size * 2)
        writeVarLong(out, sorted.size.toLong())
        var prev = 0L
        for (id in sorted) {
            val delta = (id - prev).coerceAtLeast(0L)
            writeVarLong(out, delta)
            prev = id
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): LongArray {
        if (bytes.isEmpty()) return LongArray(0)
        var pos = 0

        fun readVarLong(): Long {
            var value = 0L
            var shift = 0
            while (pos < bytes.size) {
                val b = bytes[pos++].toInt() and 0xFF
                value = value or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) break
                shift += 7
            }
            return value
        }

        val count = readVarLong().toInt().coerceAtLeast(0)
        val result = LongArray(count)
        var acc = 0L
        for (i in 0 until count) {
            acc += readVarLong()
            result[i] = acc
        }
        return result
    }

    private fun writeVarLong(out: ByteArrayOutputStream, input: Long) {
        var v = input
        while (v >= 0x80L) {
            out.write(((v.toInt() and 0x7F) or 0x80))
            v = v ushr 7
        }
        out.write(v.toInt() and 0x7F)
    }
}
