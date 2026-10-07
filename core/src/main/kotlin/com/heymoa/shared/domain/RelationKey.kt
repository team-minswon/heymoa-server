package com.heymoa.shared.domain

/** 관계 하나를 가리키는 키입니다. 접기는 이 키마다 마지막으로 열거나 닫은 사건을 봅니다. */
data class RelationKey(val sourceProposalId: String, val targetProposalId: String, val kind: String)
