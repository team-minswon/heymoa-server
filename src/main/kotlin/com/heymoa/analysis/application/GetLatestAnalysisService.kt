package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetLatestAnalysisService(
    private val noteAccessHandler: NoteAccessHandler,
    private val analysisJobQueryDao: AnalysisJobQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): AnalysisResultView {
        noteAccessHandler.requireNoteMember(userId, noteId)
        val latest = analysisJobQueryDao.findLatestResultByNoteId(noteId) ?: throw AnalysisJobNotFoundException()
        if (latest.status != AnalysisJobStatus.FAILED) return latest
        // **실패한 재요청이 멀쩡한 이전 요약을 가리지 않게 한다.** 행은 남아 있는데 꺼낼
        // 길이 없어 사라진 것처럼 보였다 (APP-421)
        val previous = analysisJobQueryDao.findLatestSucceededResultByNoteId(noteId)
            ?.takeIf { it.analysisId != latest.analysisId }
        return latest.copy(previous = previous)
    }
}
