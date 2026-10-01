package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import org.slf4j.event.Level
import java.time.Duration
import java.time.Instant

/** 세션 잠금 안에서 확정 발화를 받을지의 판정. 로그와 예외는 부르는 쪽이 맡는다. */
sealed interface LateUtteranceVerdict {
    data object Accept : LateUtteranceVerdict

    /** 세션은 닫혔지만 주인이 닫은 뒤 유예 안에 받았다. */
    data object AcceptInGrace : LateUtteranceVerdict

    /** [level] 은 버린 일을 남길 로그 레벨이다. */
    data class Reject(val level: Level) : LateUtteranceVerdict
}

object LateUtterancePolicy {
    fun judge(
        session: TranscriptionSession,
        meetingEnded: Boolean,
        receivedAt: Instant,
        abandonAfter: Duration,
        grace: Duration,
    ): LateUtteranceVerdict = when {
        session.acceptsLateUtterance() -> LateUtteranceVerdict.Accept

        // 회의가 끝났으면 받은 시각과 상관없이 거절한다 — ai 가 경계를 본 뒤 행이 붙으면 안 된다
        !meetingEnded && session.inLateUtteranceGrace(receivedAt, abandonAfter, grace) ->
            LateUtteranceVerdict.AcceptInGrace

        // 회의가 끝나 버리는 것은 의도한 결과라 WARN 이다(소리는 S3 에 남고 화면이 「못 올린 N초」로 알린다).
        // 세션이 회의 종료로 닫혔든, 유예 안에 닫혔는데 그새 회의가 끝났든 같다. 나머지는 사람이 봐야 할 유실이라 ERROR
        session.endReason == TranscriptionSessionEndReason.MEETING_ENDED || meetingEnded ->
            LateUtteranceVerdict.Reject(Level.WARN)

        else -> LateUtteranceVerdict.Reject(Level.ERROR)
    }
}
