package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.application.dto.EndedMeetingHeader
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.RelationsCallback
import com.heymoa.analysis.application.dto.RelationsCallbackSelection
import com.heymoa.analysis.application.dto.SegmentSpeaker
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.infra.persistence.NoteAgendaJpaRepository
import com.heymoa.note.infra.persistence.NoteSortExpressions
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.infra.persistence.QProposalEntity
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.workspace.infra.persistence.MemberNameExpressions
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.time.Instant
import com.heymoa.analysis.infra.persistence.QMeetingAnalysisRequestEntity.Companion.meetingAnalysisRequestEntity as request
import com.heymoa.diarization.infra.persistence.QSpeakerAssignmentEntity.Companion.speakerAssignmentEntity as speakerAssignment
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity as note
import com.heymoa.note.infra.persistence.QNoteParticipantEntity.Companion.noteParticipantEntity as participant
import com.heymoa.project.infra.persistence.QProjectEntity.Companion.projectEntity as project
import com.heymoa.proposal.infra.persistence.QProposalChangeEntity.Companion.proposalChangeEntity as proposalChange
import com.heymoa.proposal.infra.persistence.QProposalEntity.Companion.proposalEntity as proposal
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as segment
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity as user
import com.heymoa.workspace.infra.persistence.QWorkspaceGuestEntity.Companion.workspaceGuestEntity as workspaceGuest
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity.Companion.workspaceMemberEntity as workspaceMember

@Repository
class EndedMeetingQueryDaoImpl(
    private val queryFactory: JPAQueryFactory,
    private val agendas: NoteAgendaJpaRepository,
    private val requests: MeetingAnalysisRequestJpaRepository,
    private val entityManager: EntityManager,
) : EndedMeetingQueryDao {
    override fun findLinkSourceNoteIds(projectId: String, noteId: String): List<String> =
        entityManager.createNativeQuery(
            """
            SELECT DISTINCT r.note_id FROM meeting_analysis_requests r JOIN notes n ON n.id = r.note_id
            WHERE n.project_id = :projectId AND r.kind = 'ANALYSIS' AND r.callback_body IS NOT NULL
                AND (r.note_id = :noteId OR jsonb_path_exists(r.callback_body::jsonb,
                    '$.**.target.noteId ? (@ == ${'$'}deleted)',
                    jsonb_build_object('deleted', CAST(:noteId AS text))))
            """.trimIndent(),
            String::class.java,
        ).setParameter("projectId", projectId).setParameter("noteId", noteId).resultList.map { it as String }
    private val sortedAt = NoteSortExpressions.sortedAt

    override fun headers(
        projectId: String,
        noteIds: Set<String>?,
        afterStartedAt: Instant?,
        afterNoteId: String?,
        limit: Int,
        selectedIds: Collection<String>?,
    ): List<EndedMeetingHeader> = queryFactory
        .select(QEndedMeetingHeaderRow(note.id, note.title, sortedAt))
        .from(note)
        .where(
            note.projectId.eq(projectId),
            note.meetingStatus.eq(MeetingStatus.ENDED),
            noteIds?.let { note.id.`in`(it) },
            selectedIds?.let { note.id.`in`(it) },
            afterStartedAt?.let { time ->
                sortedAt.lt(time).or(sortedAt.eq(time).and(note.id.lt(checkNotNull(afterNoteId))))
            },
        )
        .orderBy(sortedAt.desc(), note.id.desc()).limit(limit.toLong()).fetch().map { it.toProjection() }

    override fun relationCallback(
        noteId: String,
        requestId: String?,
        beforeCreatedAt: Instant?,
        beforeRequestId: String?,
        region: MeetingAnalysisRegion,
    ): RelationsCallbackSelection? {
        val regionName = region.name
        val regions = request.requestedRegionNames
        return queryFactory
            .select(QRelationsCallbackSelectionRow(request.id, request.createdAt, request.callbackBody))
            .from(request)
            .where(
                request.noteId.eq(noteId),
                request.kind.eq(com.heymoa.analysis.domain.MeetingAnalysisRequestKind.ANALYSIS),
                request.callbackBody.isNotNull,
                regions.eq(regionName).or(regions.startsWith("$regionName,"))
                    .or(regions.endsWith(",$regionName")).or(regions.contains(",$regionName,")),
                requestId?.let { request.id.eq(it) },
                beforeCreatedAt?.let { time ->
                    request.createdAt.lt(time).or(
                        request.createdAt.eq(time).and(request.id.lt(checkNotNull(beforeRequestId))),
                    )
                },
            )
            .orderBy(request.createdAt.desc(), request.id.desc()).fetchFirst()?.toProjection()
    }

    override fun selectedCallbacks(
        noteId: String,
        requestId: String?,
        summaryRequestId: String?,
    ): List<RelationsCallbackSelection> {
        val ids = listOfNotNull(requestId, summaryRequestId).toSet()
        if (ids.isEmpty()) return emptyList()
        return queryFactory.select(QRelationsCallbackSelectionRow(request.id, request.createdAt, request.callbackBody))
            .from(request).where(
                request.noteId.eq(noteId),
                request.id.`in`(ids),
                request.kind.eq(com.heymoa.analysis.domain.MeetingAnalysisRequestKind.ANALYSIS),
                request.callbackBody.isNotNull,
            ).limit(2).fetch().map { it.toProjection() }
    }

    override fun findBefore(noteId: String, limit: Int): List<EndedMeeting> {
        val current = queryFactory.select(note.projectId, sortedAt)
            .from(note)
            .where(note.id.eq(noteId))
            .fetchOne() ?: return emptyList()
        return find(
            requireNotNull(current.get(note.projectId)),
            sortedAt.lt(requireNotNull(current.get(sortedAt))),
            limit,
        )
    }

    override fun findInProject(projectId: String, limit: Int): List<EndedMeeting> = find(projectId, null, limit)

    override fun findReconnectionInputs(projectId: String, noteIds: Collection<String>): List<EndedMeeting> =
        if (noteIds.isEmpty()) emptyList() else find(projectId, note.id.`in`(noteIds), Int.MAX_VALUE, true)

    /** 노트 한 번, 안건 한 번(문장·소속은 SUBSELECT 로 묶여 함께), 명제 현재 판 한 번입니다. 같은 시작 시각이면 id 역순입니다. */
    private fun find(
        projectId: String,
        condition: BooleanExpression?,
        limit: Int,
        refreshAgendas: Boolean = false,
    ): List<EndedMeeting> {
        val notes = queryFactory.select(note.id, note.title, sortedAt)
            .from(note)
            .where(note.projectId.eq(projectId), note.meetingStatus.eq(MeetingStatus.ENDED), condition)
            .orderBy(sortedAt.desc(), note.id.desc())
            .limit(limit.toLong())
            .fetch()
        val noteIds = notes.map { requireNotNull(it.get(note.id)) }
        if (noteIds.isEmpty()) return emptyList()
        val agendaRows = agendas.findAllByNoteIdInOrderByOrdinalAscIdAsc(noteIds)
        if (refreshAgendas) agendaRows.forEach(entityManager::refresh)
        val agendasByNote = agendaRows
            .groupBy({ it.noteId }, { it.toAgenda() })
        val headsByNote = heads(noteIds)
        return notes.map { row ->
            val noteId = requireNotNull(row.get(note.id))
            EndedMeeting(
                noteId,
                requireNotNull(row.get(note.title)),
                requireNotNull(row.get(sortedAt)),
                agendasByNote[noteId].orEmpty(),
                headsByNote[noteId].orEmpty(),
            )
        }
    }

    /** `ProposalQueryDao.findHeads` 를 노트 여럿에 한 번에. 노트별 순서도 같습니다. */
    private fun heads(noteIds: List<String>): Map<String, List<Proposal>> {
        val later = QProposalEntity("later")
        return queryFactory.select(proposalChange.noteId, proposal)
            .from(proposal)
            .join(proposalChange).on(proposalChange.id.eq(proposal.originChangeId))
            .where(
                proposalChange.noteId.`in`(noteIds),
                JPAExpressions.selectOne().from(later)
                    .where(
                        later.key.proposalId.eq(proposal.key.proposalId),
                        later.key.revision.gt(proposal.key.revision),
                    )
                    .notExists(),
            )
            .orderBy(proposal.originSequence.asc(), proposal.key.proposalId.asc())
            .fetch()
            .groupBy({ requireNotNull(it.get(proposalChange.noteId)) }, { requireNotNull(it.get(proposal)).toDomain() })
    }

    override fun findRelationsCallbacks(noteIds: Collection<String>): List<RelationsCallback> {
        if (noteIds.isEmpty()) return emptyList()
        return requests.findCallbacksByNoteIdIn(noteIds, MeetingAnalysisRegion.RELATIONS.name)
            .map { RelationsCallback(it.noteId, it.id, it.callbackBody) }
    }

    override fun findSummaryCallbacks(noteIds: Collection<String>): List<RelationsCallback> {
        if (noteIds.isEmpty()) return emptyList()
        return requests.findCallbacksByNoteIdIn(noteIds, MeetingAnalysisRegion.SUMMARY.name, true)
            .map { RelationsCallback(it.noteId, it.id, it.callbackBody) }
    }

    override fun findLinkCallbacks(noteIds: Collection<String>): List<RelationsCallback> {
        if (noteIds.isEmpty()) return emptyList()
        return requests.findCallbacksByNoteIdIn(noteIds, MeetingAnalysisRegion.RELATIONS.name, true)
            .map { RelationsCallback(it.noteId, it.id, it.callbackBody) }
    }

    override fun findProposalRevisions(
        noteIds: Collection<String>,
        references: Collection<MeetingAnalysisReference>,
    ): Map<String, List<Proposal>> {
        if (noteIds.isEmpty() || references.isEmpty()) return emptyMap()
        val pairs = references.distinct().map {
            proposal.key.proposalId.eq(it.proposalId).and(proposal.key.revision.eq(it.revision))
        }.reduce { left, right -> left.or(right) }
        return queryFactory.select(proposalChange.noteId, proposal).from(proposal)
            .join(proposalChange).on(proposalChange.id.eq(proposal.originChangeId))
            .where(proposalChange.noteId.`in`(noteIds), pairs).fetch()
            .groupBy({ requireNotNull(it.get(proposalChange.noteId)) }, { requireNotNull(it.get(proposal)).toDomain() })
    }

    /**
     * 이름은 `SpeakerAssignmentRepository.findAssignedByNoteId` 와 같은 식(이 워크스페이스의 표시 이름 → 계정 이름 →
     * 임시 참여자 이름, APP-1204)입니다.
     */
    override fun findSpeakers(segmentIds: Collection<String>): Map<String, SegmentSpeaker> {
        if (segmentIds.isEmpty()) return emptyMap()
        val name = MemberNameExpressions.orGuest(workspaceMember, user.name, workspaceGuest.displayName)
        return queryFactory.select(segment.id, segment.speakerLabel, name)
            .from(segment)
            .leftJoin(speakerAssignment).on(
                speakerAssignment.noteId.eq(segment.noteId),
                speakerAssignment.speakerLabel.eq(segment.speakerLabel),
            )
            .leftJoin(participant).on(participant.id.eq(speakerAssignment.participantId))
            .leftJoin(user).on(user.id.eq(participant.userId))
            .leftJoin(workspaceGuest).on(workspaceGuest.id.eq(participant.guestId))
            .leftJoin(note).on(note.id.eq(segment.noteId))
            .leftJoin(project).on(project.id.eq(note.projectId))
            .leftJoin(workspaceMember)
            .on(workspaceMember.userId.eq(user.id).and(workspaceMember.workspaceId.eq(project.workspaceId)))
            .where(segment.id.`in`(segmentIds), segment.speakerLabel.isNotNull)
            .fetch()
            .associate {
                requireNotNull(it.get(segment.id)) to
                    SegmentSpeaker(requireNotNull(it.get(segment.speakerLabel)), it.get(name))
            }
    }
}
