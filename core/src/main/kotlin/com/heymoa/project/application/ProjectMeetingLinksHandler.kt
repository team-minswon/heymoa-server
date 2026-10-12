package com.heymoa.project.application

import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 프로젝트의 회의 간 연결을 모읍니다. 최근 끝난 노트 N 개를 읽고, 노트마다 RELATIONS 를 요청했고 callback 이 도착한 가장 최근 요청에서
 * 연결을 꺼내 [ProjectMeetingLinkAssembly] 로 조립합니다. 연결은 따로 저장하지 않으므로 재분석이 곧 교체입니다 — 재분석 callback 을
 * 기다리는 동안은 이전 연결이 보이고, 재분석의 RELATIONS 가 실패하면 그 노트의 연결은 비어 보입니다.
 */
@Component
class ProjectMeetingLinksHandler(
    private val projects: ProjectReader,
    private val meetings: EndedMeetingQueryDao,
    private val relations: MeetingRelationsResultReader,
    private val properties: AnalysisProperties,
) {
    /**
     * [noteId] 를 주면 그 노트 둘레만 남깁니다. 채팅 도구가 한 회의 둘레만 묻거나 웹이 옛 회의에 「이후 회의에서 바뀜」을 보일 때
     * 씁니다. 응답 모양은 같습니다.
     */
    @Transactional(readOnly = true)
    fun read(projectId: String, noteId: String? = null): ProjectMeetingLinks {
        projects.findById(projectId) ?: throw ProjectNotFoundException()
        val ended = meetings.findInProject(projectId, properties.meetingLinkNotes)
        val sources = meetings.findLatestRelationsCallbacks(ended.map { it.noteId }).mapNotNull { callback ->
            relations.relations(callback.body)
                ?.let { ProjectMeetingLinkAssembly.Source(callback.noteId, callback.requestId, it) }
        }
        val all = ProjectMeetingLinkAssembly.assemble(ended, sources)
        return noteId?.let { ProjectMeetingLinkAssembly.around(all, it) } ?: all
    }
}
