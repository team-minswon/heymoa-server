package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.HandoverCut
import com.heymoa.transcription.domain.TranscriptToken
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper

@Component
class TranscriptionHandoverHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val objectMapper: ObjectMapper,
) {
    @Transactional
    fun openHandover(sessionId: String, epoch: Int): Boolean = sessionRepository.openHandover(sessionId, epoch)

    @Transactional
    fun closeHandover(sessionId: String, fromEpoch: Int, cutMs: Long, tail: String, atEnd: Boolean): Boolean =
        sessionRepository.closeHandover(sessionId, fromEpoch, cutMs, tail.takeLast(HANDOVER_TAIL_CHARS), atEnd)

    @Transactional(readOnly = true)
    fun handoverCut(sessionId: String, fromEpoch: Int): HandoverCut? {
        val session = sessionRepository.findById(sessionId)?.takeIf { it.handoverFromEpoch == fromEpoch } ?: return null
        val cutMs = session.handoverCutMs ?: return null
        return HandoverCut(cutMs, session.handoverTail.orEmpty(), session.handoverCutAtEnd == true)
    }

    @Transactional(readOnly = true)
    fun handoverHeard(sessionId: String, fromEpoch: Int): Long? = sessionRepository.findById(sessionId)
        ?.takeIf { it.handoverFromEpoch == fromEpoch && it.acceptedHandover() }
        ?.handoverHeardMs

    @Transactional(readOnly = true)
    fun handoverAccepted(sessionId: String, fromEpoch: Int): Boolean =
        sessionRepository.findById(sessionId)?.let { it.handoverFromEpoch == fromEpoch && it.acceptedHandover() } ==
            true

    @Transactional
    fun recordHandoverHeard(sessionId: String, fromEpoch: Int, epoch: Int, heardMs: Long) =
        sessionRepository.recordHandoverHeard(sessionId, fromEpoch, epoch, heardMs)

    @Transactional
    fun markHandoverAlive(sessionId: String, fromEpoch: Int) = sessionRepository.markHandoverAlive(sessionId, fromEpoch)

    @Transactional(readOnly = true)
    fun handoverFromStalledMs(sessionId: String, fromEpoch: Int): Long? =
        sessionRepository.findHandoverFromStalledMs(sessionId, fromEpoch)

    @Transactional
    fun abandonHandover(sessionId: String, fromEpoch: Int) = sessionRepository.abandonHandover(sessionId, fromEpoch)

    @Transactional(readOnly = true)
    fun lastTranscribed(sessionId: String, untilMs: Long?): HandoverCut? =
        segmentRepository.findLatest(sessionId, untilMs)
            ?.let { HandoverCut(it.endedAtMs, it.text, atEnd = !cutByLength(it.tokens)) }

    private fun cutByLength(tokensJson: String?): Boolean = tokensJson != null && runCatching {
        val tokens = objectMapper.readTree(tokensJson)
        tokens.isArray && tokens.size() > 0 && tokens.get(tokens.size() - 1).has(TranscriptToken.CUT_BY_LENGTH)
    }.getOrDefault(false)

    private companion object {
        const val HANDOVER_TAIL_CHARS = 64
    }
}
