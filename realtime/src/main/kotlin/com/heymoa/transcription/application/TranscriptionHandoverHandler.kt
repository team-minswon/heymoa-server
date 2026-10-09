package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.HandoverCut
import com.heymoa.transcription.domain.TranscriptToken
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper

/**
 * 두 스트림 겹치기의 세션 행 쓰기와 읽기. 드레인하는 옛 부착이 넘기기를 열고 자른 자리를 남기며, 다음 에포크로 붙은 새 부착이
 * 그것을 읽어 이음매를 찾는다. 쓰기는 전부 에포크를 조건으로 건 한 문장 UPDATE 라 세션을 잠그지 않는다.
 */
@Component
class TranscriptionHandoverHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val objectMapper: ObjectMapper,
) {
    /** 이 [epoch] 가 아직 주인일 때만 열린다. reattach 를 보내기 전에 연다. */
    @Transactional
    fun openHandover(sessionId: String, epoch: Int): Boolean = sessionRepository.openHandover(sessionId, epoch)

    /** 옛 스트림이 [cutMs](회의 축)에서 잘랐고 그때까지 낸 끝 글자가 [tail] 이다. */
    @Transactional
    fun closeHandover(sessionId: String, fromEpoch: Int, cutMs: Long, tail: String, atEnd: Boolean): Boolean =
        sessionRepository.closeHandover(sessionId, fromEpoch, cutMs, tail.takeLast(HANDOVER_TAIL_CHARS), atEnd)

    /** [fromEpoch] 가 연 넘기기의 이음매. 아직 안 잘랐으면 null. */
    @Transactional(readOnly = true)
    fun handoverCut(sessionId: String, fromEpoch: Int): HandoverCut? {
        val session = sessionRepository.findById(sessionId)?.takeIf { it.handoverFromEpoch == fromEpoch } ?: return null
        val cutMs = session.handoverCutMs ?: return null
        return HandoverCut(cutMs, session.handoverTail.orEmpty(), session.handoverCutAtEnd == true)
    }

    /** [fromEpoch] 의 넘기기를 넘겨받은 새 스트림이 들은 끝(회의 축). 아직 안 알렸거나 지금 주인이 안 넘겨받았으면 null. */
    @Transactional(readOnly = true)
    fun handoverHeard(sessionId: String, fromEpoch: Int): Long? = sessionRepository.findById(sessionId)
        ?.takeIf { it.handoverFromEpoch == fromEpoch && it.acceptedHandover() }
        ?.handoverHeardMs

    /** 지금 주인이 [fromEpoch] 의 넘기기를 넘겨받았다고 적었다. 겹치기를 모르는 서버가 붙었으면 false. */
    @Transactional(readOnly = true)
    fun handoverAccepted(sessionId: String, fromEpoch: Int): Boolean =
        sessionRepository.findById(sessionId)?.let { it.handoverFromEpoch == fromEpoch && it.acceptedHandover() } ==
            true

    @Transactional
    fun recordHandoverHeard(sessionId: String, fromEpoch: Int, epoch: Int, heardMs: Long) =
        sessionRepository.recordHandoverHeard(sessionId, fromEpoch, epoch, heardMs)

    /** 겹치는 동안 옛 부착이 살아 있다고 적는다. 새 부착은 이것이 멎으면 옛 서버가 자른 자리를 기다리지 않는다. */
    @Transactional
    fun markHandoverAlive(sessionId: String, fromEpoch: Int) = sessionRepository.markHandoverAlive(sessionId, fromEpoch)

    /** [fromEpoch] 의 옛 부착이 살아 있다고 마지막으로 적은 뒤 지난 ms. 잘랐거나 거뒀거나 적은 적이 없으면 null. */
    @Transactional(readOnly = true)
    fun handoverFromStalledMs(sessionId: String, fromEpoch: Int): Long? =
        sessionRepository.findHandoverFromStalledMs(sessionId, fromEpoch)

    @Transactional
    fun abandonHandover(sessionId: String, fromEpoch: Int) = sessionRepository.abandonHandover(sessionId, fromEpoch)

    /**
     * 옛 스트림이 끝내 자른 자리를 안 남겼을 때 대신 쓰는 이음매 — 이 세션에서 가장 늦게 끝난 발화의 끝과 글자. 넘겨받는 부착은
     * 아직 아무것도 안 냈으므로 옛 부착들이 낸 것이다. 저장된 발화의 끝은 발화 끝이다 — 발화 가운데서 자른 것으로 보면 그 뒤로
     * 밀려 찍힌 옛 끝 발화를 새 말로 보고 한 번 더 남긴다. 다만 길이 상한으로 쪼갠 행은 발화 끝이 아니다 — 새 스트림의 발화 끝을
     * 그 행의 끝으로 오인해 이어지는 말을 지우므로 가운데서 자른 것으로 본다.
     */
    @Transactional(readOnly = true)
    fun lastTranscribed(sessionId: String, untilMs: Long?): HandoverCut? =
        segmentRepository.findLatest(sessionId, untilMs)
            ?.let { HandoverCut(it.endedAtMs, it.text, atEnd = !cutByLength(it.tokens)) }

    /** 행의 마지막 토큰에 [TranscriptToken.CUT_BY_LENGTH] 가 있으면 길이 상한으로 쪼갠 행이다. */
    private fun cutByLength(tokensJson: String?): Boolean = tokensJson != null && runCatching {
        val tokens = objectMapper.readTree(tokensJson)
        tokens.isArray && tokens.size() > 0 && tokens.get(tokens.size() - 1).has(TranscriptToken.CUT_BY_LENGTH)
    }.getOrDefault(false)

    private companion object {
        /** `handover_tail` 열 길이. 이음매는 끝 12자만 본다. */
        const val HANDOVER_TAIL_CHARS = 64
    }
}
