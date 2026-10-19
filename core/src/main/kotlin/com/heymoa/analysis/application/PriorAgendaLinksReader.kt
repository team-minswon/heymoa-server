package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.EndedMeeting

/** 프로젝트에서 수락한 삭제 재연결까지 반영하되, 앞선 회의 입력 범위를 넘기지 않습니다. */
interface PriorAgendaLinksReader {
    fun read(noteId: String, prior: List<EndedMeeting>): List<ReadMeetingAgendaLinksHandler.Link>
}
