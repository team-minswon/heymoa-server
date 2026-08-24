package com.heymoa.agentcontext.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * heymoa-ai 가 폴링하는 전사 조회의 설정입니다 (APP-451).
 *
 * `TranscriptionProperties` 에 넣지 않습니다 — 그쪽은 오디오와 세션 값의 묶음이고, 이것은
 * AI 조회 표면의 값입니다.
 */
@ConfigurationProperties(prefix = "internal-transcript-sync")
data class InternalTranscriptSyncProperties(
    /**
     * discovery 가 함께 돌려줄 「최근 종료」 창의 길이입니다.
     *
     * 이 값은 지연 최적화일 뿐 정합성에 걸리지 않습니다 — 창에서 사라진 회의도 소비자가 노트
     * 단위 조회로 경계를 회수합니다. 그래서 감으로 정해도 되는 값입니다.
     */
    val recentlyEndedWindow: Duration,
)
