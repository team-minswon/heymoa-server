package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.diarization.application.SegmentSpeakerAssignmentRepository
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.domain.SegmentSpeakerAssignment
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

class AssigneeHandlerIT(
    private val assignees: AssigneeHandler,
    private val fixtures: Fixtures,
    private val segments: TranscriptSegmentRepository,
    private val participants: NoteParticipantRepository,
    private val labels: SpeakerAssignmentRepository,
    private val segmentLabels: SegmentSpeakerAssignmentRepository,
    private val runs: TranscriptAnalysisRunRepository,
    private val entityManagerFactory: EntityManagerFactory,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `회의 라벨은 한 참여자로 지정됐을 때만 사람으로 풀리고 아니면 라벨 그대로입니다`() {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        listOf("S1", "S2").forEachIndexed { index, label ->
            segments.save(
                TranscriptSegment.create(session, f.noteId, index + 1L, "발언", index * 100L, index * 100L + 99).apply {
                    assignSpeaker(label)
                },
            )
        }
        val participant = participants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId))).single()
        labels.save(SpeakerAssignment.create(f.noteId, "S1", participant.id, f.userId))
        val assigned = Assignee.speaker(f.noteId, "S1")
        val unassigned = Assignee.speaker(f.noteId, "S2")

        val resolved = assignees.resolve(listOf(assigned, unassigned), f.workspaceId)

        assertThat(resolved[assigned])
            .isEqualTo(ResolvedAssignee.Person(AssigneeType.USER, f.userId, f.user.name, f.user.image))
        assertThat(resolved[unassigned]).isEqualTo(ResolvedAssignee.SpeakerLabel(f.noteId, "S2"))
    }

    /**
     * 담당을 푸는 조회가 `User` 를 이미 통째로 읽는다. 사진을 안 싣던 것은 없어서가 아니라
     * 꺼내지 않아서였고, 그 때문에 화면이 얼굴 하나 때문에 멤버 목록을 따로 구독했다.
     */
    @Test
    fun `사람 담당에 프로필 사진이 실립니다`() {
        val f = fixtures.memberWithNote()
        val withPhoto = fixtures.user(name = "사진 있는 사람", image = "https://cdn.example.com/avatars/hong.png")
        fixtures.member(f.workspace, withPhoto)
        val userId = requireNotNull(withPhoto.id)

        val resolved = assignees.resolve(listOf(Assignee.user(userId)), f.workspaceId)

        assertThat(resolved[Assignee.user(userId)])
            .isEqualTo(
                ResolvedAssignee.Person(
                    AssigneeType.USER,
                    userId,
                    "사진 있는 사람",
                    "https://cdn.example.com/avatars/hong.png",
                ),
            )
    }

    /** APP-1204. 계정 이름은 구글이 정해 못 고치므로, 워크스페이스가 정한 이름이 그 워크스페이스에서만 보여야 합니다. */
    @Test
    fun `사람 담당 이름은 그 워크스페이스의 표시 이름이고 다른 워크스페이스에서는 계정 이름입니다`() {
        val f = fixtures.memberWithNote()
        val shark = fixtures.user(name = "상어")
        fixtures.member(f.workspace, shark, displayName = "김민수")
        val other = fixtures.workspace("다른 워크스페이스")
        fixtures.member(other, shark)
        val assignee = Assignee.user(requireNotNull(shark.id))

        assertThat((assignees.resolve(listOf(assignee), f.workspaceId)[assignee] as ResolvedAssignee.Person).name)
            .isEqualTo("김민수")
        assertThat(
            (assignees.resolve(listOf(assignee), requireNotNull(other.id))[assignee] as ResolvedAssignee.Person).name,
        )
            .isEqualTo("상어")
        assertThat((assignees.resolveOnNote(f.noteId, listOf(assignee))[assignee] as ResolvedAssignee.Person).name)
            .isEqualTo("김민수")
    }

    @Test
    fun `발화별 지정이 라벨 지정을 이깁니다`() {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        val segment = segments.save(
            TranscriptSegment.create(session, f.noteId, 1L, "발언", 0L, 99L).apply { assignSpeaker("S1") },
        )
        val other = fixtures.user()
        val (labelOwner, segmentOwner) = participants.saveAll(
            listOf(
                NoteParticipant.member(f.noteId, f.userId),
                NoteParticipant.member(f.noteId, requireNotNull(other.id)),
            ),
        )
        labels.save(SpeakerAssignment.create(f.noteId, "S1", labelOwner.id, f.userId))
        segmentLabels.save(
            SegmentSpeakerAssignment.create(
                f.noteId,
                requireNotNull(segment.id),
                requireNotNull(segmentOwner.id),
                f.userId,
            ),
        )
        val assignee = Assignee.speaker(f.noteId, "S1")

        val resolved = assignees.resolve(listOf(assignee), f.workspaceId)

        assertThat(
            resolved[assignee],
        ).isEqualTo(ResolvedAssignee.Person(AssigneeType.USER, requireNotNull(other.id), other.name, other.image))
    }

    @Test
    fun `발화별 지정과 라벨 지정이 다른 사람이면 라벨 그대로입니다`() {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        val (first, _) = (1..2).map { sequence ->
            segments.save(
                TranscriptSegment.create(
                    session,
                    f.noteId,
                    sequence.toLong(),
                    "발언",
                    sequence * 100L,
                    sequence * 100L + 99,
                )
                    .apply { assignSpeaker("S1") },
            )
        }
        val other = fixtures.user()
        val (labelOwner, segmentOwner) = participants.saveAll(
            listOf(
                NoteParticipant.member(f.noteId, f.userId),
                NoteParticipant.member(f.noteId, requireNotNull(other.id)),
            ),
        )
        labels.save(SpeakerAssignment.create(f.noteId, "S1", labelOwner.id, f.userId))
        segmentLabels.save(
            SegmentSpeakerAssignment.create(
                f.noteId,
                requireNotNull(first.id),
                requireNotNull(segmentOwner.id),
                f.userId,
            ),
        )
        val assignee = Assignee.speaker(f.noteId, "S1")

        val resolved = assignees.resolve(listOf(assignee), f.workspaceId)

        assertThat(resolved[assignee]).isEqualTo(ResolvedAssignee.SpeakerLabel(f.noteId, "S1"))
    }

    /** 노트의 실행 수나 담당이 걸친 노트 수를 따라 질의 수가 늘면 담당 수십 개에서 느려진다. */
    @Test
    fun `질의 수가 노트의 실행 수와 담당이 걸친 노트 수를 따라가지 않습니다`() {
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        statistics.isStatisticsEnabled = true
        fun queriesToResolve(assignees: List<Assignee>): Long {
            val before = statistics.queryExecutionCount
            val resolved = this.assignees.resolve(assignees, workspaceId = null)
            val queries = statistics.queryExecutionCount - before
            assertThat(resolved.values).allMatch { it is ResolvedAssignee.Person }
            return queries
        }

        assertThat(
            queriesToResolve(listOf(labeledNote(runCount = 5))),
        ).isEqualTo(queriesToResolve(listOf(labeledNote(runCount = 1))))
        assertThat(
            queriesToResolve(
                (1..3).map {
                    labeledNote(runCount = 1)
                },
            ),
        ).isEqualTo(queriesToResolve(listOf(labeledNote(runCount = 1))))
    }

    /** 노트 하나에 라벨 S1 발화 하나, 그 라벨을 노트 멤버로 지정, 실행 [runCount]개. */
    private fun labeledNote(runCount: Int): Assignee {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1L, "발언", 0L, 99L).apply { assignSpeaker("S1") })
        val participant = participants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId))).single()
        labels.save(SpeakerAssignment.create(f.noteId, "S1", participant.id, f.userId))
        TransactionTemplate(transactionManager).executeWithoutResult {
            repeat(runCount) {
                runs.saveIfAbsent(
                    TranscriptAnalysisRun.start(TSID.Factory.getTsid().toString(), f.noteId, 1L, 1L, emptyList()),
                )
            }
        }
        return Assignee.speaker(f.noteId, "S1")
    }
}
