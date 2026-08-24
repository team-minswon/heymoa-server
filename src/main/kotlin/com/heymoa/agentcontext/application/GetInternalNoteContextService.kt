package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalNoteContextResult
import com.heymoa.analysis.application.AnalysisCandidateLedgerSnapshotFactory
import com.heymoa.analysis.application.AnalysisJobQueryDao
import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.contextclassification.application.AnalysisCandidateLedgerQueryDao
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.transcription.application.TranscriptQueryDao
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** scope=note 챗봇 컨텍스트 주입용 전사+요약 통째 조회 (내부 API — heymoa-ai가 당겨간다). */
@Service
class GetInternalNoteContextService(
    private val internalAgentContextQueryDao: InternalAgentContextQueryDao,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val analysisJobQueryDao: AnalysisJobQueryDao,
    private val candidateLedgerQueryDao: AnalysisCandidateLedgerQueryDao,
    private val candidateLedgerSnapshotFactory: AnalysisCandidateLedgerSnapshotFactory,
) {
    private val log = LoggerFactory.getLogger(javaClass)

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
                    overview = it.renderMarkdown(MeetingItemKind.OVERVIEW),
                    actionItems = it.renderMarkdown(MeetingItemKind.ACTION_ITEM),
                    decisions = it.renderMarkdown(MeetingItemKind.DECISION),
                )
            }
        val candidateLedger = runCatching {
            candidateLedgerSnapshotFactory(noteId, candidateLedgerQueryDao.findCurrentByNoteId(noteId))
        }.onFailure { e ->
            log.warn("챗 컨텍스트 후보 원장 조회 실패, 원장 없이 반환한다: noteId={}", noteId, e)
        }.getOrNull()
        return InternalNoteContextResult(
            noteId = noteId,
            title = note.title,
            meetingStatus = note.meetingStatus,
            transcript = transcript,
            analysis = analysis,
            candidateLedger = candidateLedger,
        )
    }

    /**
     * 항목 목록을 챗봇 프롬프트가 쓰는 markdown 문자열로 렌더한다.
     *
     * 구조화 레코드가 원본이고 markdown은 필요하면 렌더링해서 만든다(06-project-memory.md).
     * 근거(segmentId)는 넣지 않는다 — 챗봇에게는 전사 전문이 이미 같이 가고, id는 프롬프트에서
     * 토큰만 먹는다. 항목이 하나도 없으면 빈 문자열이다(예외가 아니다).
     */
    private fun AnalysisResultView.renderMarkdown(kind: MeetingItemKind): String = sections
        .firstOrNull { it.kind == kind }
        ?.items
        .orEmpty()
        .joinToString("\n") { "- ${it.content}" }
}
