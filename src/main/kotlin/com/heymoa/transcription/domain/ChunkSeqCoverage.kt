package com.heymoa.transcription.domain

import java.util.TreeMap

/**
 * 조각 번호 구간들의 합집합과, 앞에서부터 **빈칸 없이** 이어진 끝([throughSeq]).
 *
 * 브라우저는 다시 붙으면 실시간 조각을 먼저, 밀린 조각을 뒤에 보낸다. 번호가 거꾸로 오므로 「받은 최대」나
 * 「올린 최대」는 확정이 아니다. 브라우저는 ACK·durable 이하를 지우므로, 그 값은 빈칸을 건너면 안 된다.
 */
class ChunkSeqCoverage(throughSeq: Int = -1) {
    var throughSeq: Int = throughSeq
        private set

    /** [throughSeq] 뒤에 떨어져 있는 구간. 첫 번호 → 끝 번호. */
    private val ahead = TreeMap<Int, Int>()

    fun covers(seq: Int): Boolean = seq <= throughSeq || ahead.floorEntry(seq)?.let { seq <= it.value } == true

    /** @return [throughSeq] 가 늘었으면 true. */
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
