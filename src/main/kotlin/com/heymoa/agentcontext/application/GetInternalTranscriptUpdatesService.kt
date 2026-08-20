package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** heymoa-ai 가 폴링하는 discovery — 어느 노트에 일이 있나만 답한다 (내부 API — 인증 주체 없음). */
@Service
class GetInternalTranscriptUpdatesService {
    // TODO(APP-451): InternalTranscriptSyncQueryDao 를 주입하고 최근 종료 창(30분 시작값)을
    //  프로퍼티로 연다. 창 길이는 지연 최적화라 정합성에 안 걸린다.
    @Transactional(readOnly = true)
    operator fun invoke(): List<InternalTranscriptUpdateProjection> = TODO("APP-451: 진행 중·최근 종료 회의 조회")
}
