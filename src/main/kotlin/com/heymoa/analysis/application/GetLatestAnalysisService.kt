package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 노트의 요약 **하나**를 꺼낸다 — 언제나 마지막 성공본이다.
 *
 * 잡 이력은 쌓이지만 **화면에 여러 개를 늘어놓지 않는다.** 재요약이 돌고 있거나 실패했으면
 * 그 사실만 [AnalysisResultView.retry]에 실어 보내고, 본문은 마지막에 성공한 그 요약이다
 * (APP-421).
 *
 * 성공본이 아직 하나도 없을 때만 진행 중·실패한 잡 자체가 본문이 된다 — 첫 분석이 그렇다.
 */
@Service
class GetLatestAnalysisService(
    private val noteAccessHandler: NoteAccessHandler,
    private val analysisJobQueryDao: AnalysisJobQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): AnalysisResultView {
        noteAccessHandler.requireNoteMember(userId, noteId)
        val latest = analysisJobQueryDao.findLatestResultByNoteId(noteId) ?: throw AnalysisJobNotFoundException()
        if (latest.status == AnalysisJobStatus.SUCCEEDED) return latest
        // 성공본이 없으면 진행 중·실패한 잡이 곧 화면이다 (첫 분석).
        val shown = analysisJobQueryDao.findLatestSucceededResultByNoteId(noteId) ?: return latest
        // **두 조회 사이에 그 잡이 성공했을 수 있다.** 읽기 두 번이 각자 스냅샷을 보므로,
        // 확인 없이 얹으면 본문과 재요약이 같은 잡을 가리키면서 「돌고 있다」고 말한다
        if (shown.analysisId == latest.analysisId) return shown
        return shown.copy(
            retry = AnalysisResultView.Retry(
                analysisId = latest.analysisId,
                status = latest.status,
                errorCode = latest.errorCode,
                errorMessage = latest.errorMessage,
            ),
        )
    }
}
