package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeReference

/** 사람이 고른 관계 끝점입니다. REVIEW 는 같은 승인에서 만든 승인 항목으로 해소합니다. */
data class MeetingApprovalReference(val type: MeetingApprovalReferenceType, val reference: KnowledgeReference)
