package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.application.exception.AnalysisInProgressException
import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.domain.MeetingStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class RequestAnalysisService(
    private val noteAccessHandler: NoteAccessHandler,
    private val analysisJobRepository: AnalysisJobRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, noteId: String): AnalysisJobResult {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        if (note.meetingStatus != MeetingStatus.ENDED) {
            throw MeetingNotEndedException()
        }
        if (analysisJobRepository.existsActiveByNoteId(noteId)) {
            throw AnalysisInProgressException()
        }
        val job = analysisJobRepository.save(AnalysisJob.create(noteId))
        log.info("분석 재요청 접수: userId={}, noteId={}, analysisId={}", userId, noteId, job.id)
        return AnalysisJobResult.from(job)
    }
}
