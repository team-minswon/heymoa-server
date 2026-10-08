package com.heymoa.project.domain

import com.heymoa.shared.domain.KnowledgeReference

/** 확정 결과에서 검토 항목이 무엇이 됐는지. 노드는 자기 자신, 할 일 항목은 편입된 할 일의 판이다. */
data class MeetingApprovedItem(val review: KnowledgeReference, val approved: KnowledgeReference)
