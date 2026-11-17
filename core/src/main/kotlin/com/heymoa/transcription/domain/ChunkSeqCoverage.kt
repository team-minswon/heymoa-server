package com.heymoa.transcription.domain

import java.util.TreeMap

class ChunkSeqCoverage(throughSeq: Int = -1) {
    var throughSeq: Int = throughSeq
        private set

    private val ahead = TreeMap<Int, Int>()

    fun covers(seq: Int): Boolean = seq <= throughSeq || ahead.floorEntry(seq)?.let { seq <= it.value } == true

    fun add(firstSeq: Int, lastSeq: Int): Boolean {
        val before = throughSeq
        ahead.merge(firstSeq, lastSeq, ::maxOf)
        while (true) {
            val head = ahead.firstEntry() ?: break
            if (head.key > throughSeq + 1) break
            throughSeq = maxOf(throughSeq, head.value)
            ahead.pollFirstEntry()
        }
        return throughSeq > before
    }

    companion object {
        fun throughSeqOf(objects: List<AudioObject>): Int =
            ChunkSeqCoverage().apply { objects.forEach { add(it.firstChunkSeq, it.lastChunkSeq) } }.throughSeq
    }
}
