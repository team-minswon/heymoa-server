package com.heymoa.transcription.application.dto

import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.domain.TranscriptionSessionEndReason

/** 세션을 봉인한 까닭. 지표 `transcription.session.sealed` 의 `cause` 태그는 소문자 이름이다 (APP-755). */
enum class SealCause(val seal: RecordingSeal) {
    /** stop 을 받았고 마지막 조각까지 다 받았다. */
    STOPPED(RecordingSeal.COMPLETE),

    /** stop 을 받았는데 마지막 조각까지 못 받았다. 0 이어야 하는 것이 이것이다. */
    STOP_INCOMPLETE(RecordingSeal.TRUNCATED),

    /** stop 없이 떠났다. 워치독·같은 탭의 새 시작이 닫았다. */
    ABANDONED(RecordingSeal.TRUNCATED),

    /** 브라우저가 잘못된 프레임을 보내 서버가 끊었다. */
    PROTOCOL_ERROR(RecordingSeal.TRUNCATED),

    /** 녹음 세션이 열린 채 회의가 끝났다. */
    ENDED_WHILE_RECORDING(RecordingSeal.TRUNCATED),

    /** 회의가 끝난 뒤 스트림 봉인이 끝내 안 와 정산이 대신 봉인했다. */
    SETTLE_TIMEOUT(RecordingSeal.TRUNCATED),
    ;

    val wire: String get() = name.lowercase()

    /** stop 이 봉인했는데 판정이 [RecordingSeal.TRUNCATED] 면 [STOP_INCOMPLETE] 다. */
    fun judged(seal: RecordingSeal): SealCause =
        if (this == STOPPED && seal == RecordingSeal.TRUNCATED) STOP_INCOMPLETE else this

    companion object {
        /** 스트림 밖에서 세션이 닫혔다. 누가 닫았는지는 [reason] 이 말한다. */
        fun closedBy(reason: TranscriptionSessionEndReason?): SealCause =
            if (reason == TranscriptionSessionEndReason.MEETING_ENDED) ENDED_WHILE_RECORDING else ABANDONED
    }
}
