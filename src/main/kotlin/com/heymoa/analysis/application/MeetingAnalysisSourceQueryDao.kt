package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource

interface MeetingAnalysisSourceQueryDao {
    /** 호출자가 연 동일 DB 스냅샷 안에서 저장 사실을 읽습니다. */
    fun findByNoteId(noteId: String): MeetingAnalysisSource.Contents
}
