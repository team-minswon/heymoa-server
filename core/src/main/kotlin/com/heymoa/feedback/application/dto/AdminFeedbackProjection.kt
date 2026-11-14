package com.heymoa.feedback.application.dto

import com.heymoa.feedback.domain.FeedbackKind
import java.time.Instant

/** 운영자 문의 목록의 한 줄(APP-1615). 문의한 사용자의 이름·이메일을 함께 싣는다. 탈퇴한 사용자는 탈퇴 때 바뀐 값 그대로다. */
data class AdminFeedbackProjection(
    val feedbackId: String,
    val kind: FeedbackKind,
    val message: String,
    val createdAt: Instant,
    val answer: String?,
    val answeredAt: Instant?,
    val answerSeenAt: Instant?,
    val userId: String,
    val userName: String?,
    val userEmail: String?,
)

/** 한 쪽. [hasMore] 면 마지막 줄의 `(createdAt, feedbackId)` 가 다음 커서다. */
data class AdminFeedbackPage(val items: List<AdminFeedbackProjection>, val hasMore: Boolean)
