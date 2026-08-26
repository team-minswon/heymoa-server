package com.heymoa.contextclassification.application

import com.heymoa.common.domain.BaseException
import com.heymoa.contextclassification.application.dto.ContextSnapshotSegment
import org.springframework.stereotype.Component
import java.text.Normalizer

class ContextSnapshotRangeInvalidException : BaseException()

@Component
class ContextSnapshotRangeValidator {
    operator fun invoke(
        afterSequence: Long,
        toSequence: Long,
        contextFromSequence: Long?,
        contextWindow: List<ContextSnapshotSegment>,
        batch: List<ContextSnapshotSegment>,
    ) {
        if (
            afterSequence < 0 ||
            toSequence <= afterSequence ||
            (contextFromSequence != null && (contextFromSequence < 1 || contextFromSequence > afterSequence)) ||
            contextWindow.size > MAX_CONTEXT_SEGMENTS ||
            !isExactRange(contextWindow, contextFromSequence, afterSequence) ||
            !isExactRange(batch, afterSequence + 1, toSequence) ||
            contextWindow.sumOf { Normalizer.normalize(it.text, Normalizer.Form.NFC).codePointCount() } >
            MAX_CONTEXT_CODE_POINTS
        ) {
            throw ContextSnapshotRangeInvalidException()
        }
    }

    private fun isExactRange(segments: List<ContextSnapshotSegment>, from: Long?, to: Long): Boolean {
        if (from == null) return segments.isEmpty()
        if (to - from + 1 != segments.size.toLong()) return false
        return segments.withIndex().all { (index, segment) -> segment.sequence == from + index }
    }

    private fun String.codePointCount(): Int = codePointCount(0, length)

    companion object {
        const val MAX_CONTEXT_SEGMENTS = 40
        const val MAX_CONTEXT_CODE_POINTS = 20_000
    }
}
