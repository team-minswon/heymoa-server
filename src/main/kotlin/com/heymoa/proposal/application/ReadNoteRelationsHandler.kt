package com.heymoa.proposal.application

import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationKey
import org.springframework.stereotype.Component

/** 원장을 관계 키마다 접은 지금 열린 관계. 공개 조회 · 요약 주제 관계 · 확정 저장이 같이 쓴다. */
@Component
class ReadNoteRelationsHandler(private val queryDao: RelationEventQueryDao) {
    /** 열린 관계마다 그것을 연 사건. 끝점의 판은 판정 당시 판이다. */
    fun open(noteId: String): List<RelationEvent> = RelationKey.open(queryDao.findOpeningAndClosing(noteId))

    fun hasEvents(noteId: String): Boolean = queryDao.existsByNoteId(noteId)
}
