package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalNoteContextResult
import com.heymoa.analysis.application.AnalysisJobQueryDao
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.transcription.application.TranscriptQueryDao
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** scope=note 챗봇 컨텍스트 주입용 전사+요약 통째 조회 (내부 API — heymoa-ai가 당겨간다). */
@Service
class GetInternalNoteContextService(
    private val internalAgentContextQueryDao: InternalAgentContextQueryDao,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val analysisJobQueryDao: AnalysisJobQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(noteId: String): InternalNoteContextResult {
        val note = internalAgentContextQueryDao.findNoteHeaderById(noteId) ?: throw NoteNotFoundException()
        val transcript = transcriptQueryDao.findAllByNoteId(noteId).map {
            InternalNoteContextResult.TranscriptLine(text = it.text, startMs = it.startedAtMs)
        }
        // 요약은 성공한 분석만 노출한다 — 최신 잡이 재분석(진행 중/실패)이어도 이전 성공 요약을 유지한다.
        val analysis = analysisJobQueryDao.findLatestSucceededResultByNoteId(noteId)
            ?.let {
                InternalNoteContextResult.AnalysisSummary(
                    overview = requireNotNull(it.overview),
                    actionItems = requireNotNull(it.actionItems),
                    insights = requireNotNull(it.insights),
                )
            }
        return InternalNoteContextResult(
            noteId = noteId,
            title = note.title,
            meetingStatus = note.meetingStatus,
            transcript = transcript,
            analysis = analysis,
        )
    }
}
