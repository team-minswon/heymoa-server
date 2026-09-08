package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class ReadMeetingAnalysisSourceService(private val reader: ReadMeetingAnalysisSourceHandler) {
    @Transactional(
        readOnly = true,
        isolation = Isolation.REPEATABLE_READ,
        propagation = Propagation.REQUIRES_NEW,
    )
    operator fun invoke(userId: String, noteId: String): MeetingAnalysisSource = reader(userId, noteId)
}
