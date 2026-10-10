package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ScopeTitleProjection

/**
 * 스코프 경계 조회. 원소별로 부르지 않는다 — 스트림을 열기 전 동기 구간이라 왕복 지연이
 * 그대로 첫 토큰에 실린다. 목록 하나에 쿼리 하나다.
 */
interface ScopeQueryDao {
    /** 이 워크스페이스에 실재하는 노트만 제목과 함께 돌려준다. 없는 것·남의 것은 빠진다. */
    fun findNotesWithin(workspaceId: String, noteIds: Collection<String>): List<ScopeTitleProjection>

    /** 이 워크스페이스에 실재하는 프로젝트만 제목과 함께 돌려준다. */
    fun findProjectsWithin(workspaceId: String, projectIds: Collection<String>): List<ScopeTitleProjection>

    /** 이 노트들이 속한 프로젝트. 없는 노트는 빠집니다. 에이전트 카드 범위 판정이 씁니다. */
    fun findProjectIdsOfNotes(noteIds: Collection<String>): Set<String>
}
