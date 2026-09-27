package com.heymoa.transcription.application.dto

import com.heymoa.transcription.domain.AudioObject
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
    /**
     * 옛 서버가 드레인하며 자른 자리(캡처 위치, APP-728). 옛 서버는 이 뒤에 시작한 말을 안 남겼으므로 이 부착이 S3 에서
     * [drainTail] 을 꺼내 업체에 먼저 들려준다. 붙을 때 행에서 지운다 — 한 부착만 쓴다.
     */
    val drainCutSamples: Long? = null,
    /**
     * [drainCutSamples] 부터 여기까지가 쉼을 찾을 폭이다. 업체가 문장 끝 음절을 실제 소리보다 앞에 찍어 자른 자리 바로 뒤는 아직
     * 말끝일 수 있다 — 이 부착이 S3 소리에서 이 폭 안의 첫 쉼을 찾아 거기부터 들려준다. 다음 말 머리를 안 넘는다.
     */
    val drainReplayFromSamples: Long? = null,
    /** [drainCutSamples] 부터 [durableThroughSeq] 까지 S3 에 있는 소리. 자른 자리에서 시작하게 잘라 둔다. */
    val drainTail: List<AudioObject.Retained> = emptyList(),
)
