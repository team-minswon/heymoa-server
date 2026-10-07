package com.heymoa.transcription.application.dto

import com.heymoa.shared.application.Traffic
import java.time.Instant

/**
 * 부착 하나가 시작할 때 알아야 하는 것.
 *
 * [durableThroughSeq] 까지는 이미 S3 에 있다 — 브라우저는 그 다음부터 다시 보낸다. 없으면 `-1`.
 * [captureOriginSamples] 는 이 세션의 첫 조각이 실은 캡처 위치다. 아직 남은 오브젝트가 없으면 `null` 이고,
 * 그때는 이 부착이 처음 받는 조각이 원점이다(브라우저가 처음부터 다시 보낸다).
 * [transcribedThroughMs] 는 이 세션에 저장된 발화의 가장 늦은 끝(회의 축)이다. S3 확정보다 앞설 수 있다 —
 * 옛 부착은 ACK 전에 업체로 보내 발화까지 저장한다. 없으면 `null`.
 */
data class AttachedTranscriptionSession(
    val sessionId: String,
    val noteId: String,
    val epoch: Int,
    val noteOffsetMs: Long,
    val durableThroughSeq: Int,
    val captureOriginSamples: Long?,
    val transcribedThroughMs: Long? = null,
    /** 세션이 녹음을 시작한 시각. 지표가 부착이 아니라 세션 길이를 잰다. */
    val startedAt: Instant? = null,
    /** 바로 앞 에포크가 넘기기를 열었으면 그 에포크. 새 부착은 옛 스트림이 자른 자리까지 확정을 든다. */
    val handoverFromEpoch: Int? = null,
    /** 이 부착이 내는 지표의 `traffic`. 부착 때 한 번 정한다. */
    val traffic: Traffic = Traffic.USER,
)
