package com.heymoa.shared.domain

/**
 * 프로젝트를 읽는 쪽이 보는 값. 엔티티 대신 [com.heymoa.shared.application.ProjectReader] 가 돌려준다.
 *
 * 담은 것은 호출 측(노트 응답 조립, 전사 지표, 분석 입력 조립)이 실제로 읽는 항목뿐이다.
 */
data class ProjectView(val id: String, val workspaceId: String, val name: String, val approvalVersion: Long)
