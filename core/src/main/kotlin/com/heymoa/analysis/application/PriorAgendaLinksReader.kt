package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.EndedMeeting

interface PriorAgendaLinksReader {
    fun read(noteId: String, prior: List<EndedMeeting>): List<ReadMeetingAgendaLinksHandler.Link>
}
