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
 * 프로젝트의 회의 간 연결을 모읍니다. 최근 끝난 노트 N 개를 읽고, 노트마다 RELATIONS 가 정해진(성공·실패) 가장 최근 요청에서
 * 연결을 꺼내 [ProjectMeetingLinkAssembly] 로 조립합니다. 연결은 따로 저장하지 않으므로 재분석이 곧 교체입니다 — 재분석이 RELATIONS 를
 * 내기 전까지는 이전 연결이 보이고, 재분석의 RELATIONS 가 실패하면 그 노트의 연결은 비어 보입니다.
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
        // 재분석 callback 이 아직 RELATIONS 를 내지 않았으면 그 앞 요청의 결과를 씁니다. 정해진 것 중 최신이 실패면 연결이 빕니다
        val sources = meetings.findRelationsCallbacks(ended.map { it.noteId }).groupBy { it.noteId }
            .mapNotNull { (noteId, callbacks) ->
                val decided = callbacks.firstOrNull { relations.relationsDecided(it.body) } ?: return@mapNotNull null
                relations.relations(decided.body)?.let {
                    ProjectMeetingLinkAssembly.Source(noteId, decided.requestId, it)
                }
            }
        val all = ProjectMeetingLinkAssembly.assemble(ended, sources)
        return noteId?.let { ProjectMeetingLinkAssembly.around(all, it) } ?: all
    }
}
