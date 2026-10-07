package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.proposal.domain.ProposalKind
import java.time.LocalDate

/** 사람이 쓴 검토 항목 하나입니다. 읽은 검토 판은 담지 않습니다 — 사람의 추가만 그 판을 따로 넘깁니다. */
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
