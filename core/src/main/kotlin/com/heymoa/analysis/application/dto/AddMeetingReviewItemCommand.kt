package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.shared.domain.ProposalKind
import java.time.LocalDate

data class AddMeetingReviewItemCommand(
    val userId: String,
    val noteId: String,
    val kind: ProposalKind,
    val content: String,
    val citations: List<ReviewCitation> = emptyList(),
    val assignee: Assignee? = null,
    val due: LocalDate? = null,
    val topicOrdinal: Int? = null,
)
