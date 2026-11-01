package com.heymoa.proposal.application

import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * 접수만 되고 종결되지 않은 run 을 거절로 닫습니다.
 *
 * run 은 apply 와 다른 트랜잭션에서 먼저 커밋됩니다([StartTranscriptAnalysisRunHandler]). 그 사이 서버가 죽으면 run 은 IN_PROGRESS 로
 * 남고, heymoa-ai 는 복구 조회가 IN_PROGRESS 를 보는 동안 같은 구간을 다시 내지 않습니다(두 번 반영을 막는 규칙). 회의 뒤 분석의 입력
 * 준비도 도는 반영이 있으면 기다리므로, 이 run 하나가 회의 하나의 분석을 무기한 막습니다.
 *
 * 접수 뒤 [AnalysisProperties.requestTimeout] 을 넘겨 열려 있으면 버려진 것으로 봅니다. 서버가 apply 실행 시간을 강제로 끊지는 않으므로
 * 보장이 아니라 판정입니다 — 살아 있는 apply 가 노트를 잠그고 있으면 닫기는 그 커밋을 기다렸다가 종결을 보고 건너뛰고, 잠금을 잡기 전에
 * 상한을 넘긴 apply 는 거절됩니다(heymoa-ai 가 새 run 으로 다시 냅니다). 거절로 닫으면 heymoa-ai 가
 * 복구 조회에서 거절을 받아 같은 구간을 새 run 으로 내고, 그 반영이 종결되면 회의 뒤 분석 자동 요청 계기가 됩니다. 닫기는
 * [RejectTranscriptAnalysisRunHandler] 가 노트 → run 을 잠그고 종결 여부를 다시 봅니다. 늦게 도착한 같은 run 의 apply 는 거절된
 * run 을 만나 같은 사유로 거절됩니다.
 */
@Service
class RejectAbandonedTranscriptAnalysisRunsService(
    private val runs: TranscriptAnalysisRunRepository,
    private val reject: RejectTranscriptAnalysisRunHandler,
    private val properties: AnalysisProperties,
    private val clock: Clock,
) {
    /** 이번 주기에 실제로 닫은 run 수. 같은 후보를 다른 인스턴스가 먼저 닫았으면 세지 않는다. */
    operator fun invoke(): Int = runs.findAbandonedIds(clock.instant().minus(properties.requestTimeout), BATCH_SIZE)
        .count { reject(it, TranscriptAnalysisRejectReason.RUN_ABANDONED.name) }

    private companion object {
        /** 한 주기에 이만큼만. 밀려도 다음 주기가 이어서 닫는다. */
        const val BATCH_SIZE = 20
    }
}
