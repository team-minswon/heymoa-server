package com.heymoa.project.application.dto

/** 변경분 조회의 한 줄. 끝난 노드는 [ended] 이고, 바뀐 뒤 끝났어도 끝난 쪽으로만 낸다. */
data class KnowledgeChange(val itemId: String, val ended: Boolean)
