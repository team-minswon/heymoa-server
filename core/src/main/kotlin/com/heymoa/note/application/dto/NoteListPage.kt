package com.heymoa.note.application.dto

import java.time.Instant

/** 노트 목록의 이어 읽기 위치. 정렬 축 `(sortedAt, noteId)` 내림차순에서 **이보다 뒤**(더 오래된 쪽)부터 읽는다. */
data class NoteListCursor(val sortedAt: Instant, val noteId: String)

/**
 * 노트 목록 한 쪽. [hasMore] 는 한 건 더 읽어서 정한다 — 총 개수를 세면 노트가 쌓일수록 매 요청이 전건을 훑는다.
 * 쪽 크기를 안 정하면 커서 뒤(커서도 없으면 처음부터)의 전건이라 [hasMore] 는 늘 false 다.
 *
 * [nextCursor] 는 [hasMore] 일 때만 값이 있고, **DAO 가 쪽을 자른 쿼리의 정렬 키**다. 노트 투영의 시각으로 다시 계산하지 않는다 —
 * 투영은 별도 쿼리로 조립해서 그 사이 세션이 시작되면 정렬에 쓴 값과 달라진다.
 */
data class NoteListPage(val notes: List<NoteListProjection>, val hasMore: Boolean, val nextCursor: NoteListCursor?)
