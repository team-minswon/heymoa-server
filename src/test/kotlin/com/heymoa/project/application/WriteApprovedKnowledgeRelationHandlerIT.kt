package com.heymoa.project.application

import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeRelationInvalidException
import com.heymoa.project.domain.ApprovedKnowledgeEvidence
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.ApprovedKnowledgeRelation
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.infra.persistence.ApprovedKnowledgeItemRevisionJpaRepository
import com.heymoa.project.infra.persistence.ApprovedKnowledgeRelationJpaRepository
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class WriteApprovedKnowledgeRelationHandlerIT(
    private val write: WriteApprovedKnowledgeRelationHandler,
    private val writeItem: WriteApprovedKnowledgeItemHandler,
    private val knowledge: ApprovedKnowledgeRepository,
    private val projects: ProjectRepository,
    private val relations: ApprovedKnowledgeRelationJpaRepository,
    private val revisions: ApprovedKnowledgeItemRevisionJpaRepository,
    private val fixtures: Fixtures,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private lateinit var f: MemberWithNote
    private lateinit var source: KnowledgeReference
    private lateinit var target: KnowledgeReference

    @BeforeEach
    fun prepare() {
        f = fixtures.memberWithNote()
        source = item(f.projectId)
        target = item(f.projectId)
    }

    @Test
    fun `열린 관계 이름 조건과 근거를 그대로 저장하며 업무 상태를 변경하지 않습니다`() {
        val evidence = evidence(f)
        val saved = TransactionTemplate(transactions).execute {
            lockProject()
            write(relation(evidenceIds = listOf(evidence)))
        }
        val stored = relations.findById(requireNotNull(saved?.id)).orElseThrow()
        assertThat(stored.source).isEqualTo(source)
        assertThat(stored.target).isEqualTo(target)
        assertThat(stored.kind).isEqualTo("새 관계 종류")
        assertThat(stored.label).isEqualTo("승인 당시 이름")
        assertThat(stored.definitionVersion).isEqualTo(7)
        assertThat(stored.conditions).isEqualTo("승인한 조건")
        assertThat(stored.evidenceIds).containsExactly(evidence)
        assertThat(knowledge.findItem(f.projectId, source.itemId)?.taskStatus).isEqualTo(KnowledgeTaskStatus.OPEN)
        assertThat(knowledge.findItem(f.projectId, target.itemId)?.revision).isEqualTo(1)
    }

    @Test
    fun `다른 프로젝트와 오래된 판 및 비현재 끝점이나 외부 근거를 거절합니다`() {
        val other = fixtures.memberWithNote()
        val foreign = item(other.projectId)
        val retired = item(f.projectId, current = false)
        val attempts = listOf(
            relation(source = foreign),
            relation(target = foreign),
            relation(source = source.copy(revision = 2)),
            relation(target = target.copy(revision = 2)),
            relation(source = retired),
            relation(target = retired),
            relation(evidenceIds = listOf(evidence(other))),
        )
        attempts.forEach { candidate ->
            assertThatThrownBy {
                TransactionTemplate(transactions).executeWithoutResult {
                    lockProject()
                    write(candidate)
                }
            }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        }
        assertThat(knowledge.findCurrentRelations(f.projectId)).isEmpty()
    }

    @Test
    fun `항목 변경 뒤 명시한 새 판만 연결하고 이전 관계 끝점을 보존합니다`() {
        val original = TransactionTemplate(transactions).execute {
            lockProject()
            write(relation())
        }!!
        val next = TransactionTemplate(transactions).execute {
            lockProject()
            val item = requireNotNull(knowledge.findItem(f.projectId, source.itemId))
            val reference = writeItem(f.projectId, source, item.values().copy(content = "명시한 보강 내용"))
            write(relation(source = reference))
        }!!
        val retired = relations.findById(requireNotNull(original.id)).orElseThrow()
        assertThat(retired.current).isFalse()
        assertThat(retired.source).isEqualTo(source)
        assertThat(retired.target).isEqualTo(target)
        assertThat(knowledge.findCurrentRelations(f.projectId).map { it.id }).containsExactly(next.id)
        assertThat(next.source).isEqualTo(source.copy(revision = 2))
    }

    @Test
    fun `관계 저장 이후 실패하면 항목 판 이력과 관계 저장을 함께 롤백합니다`() {
        assertThatThrownBy {
            TransactionTemplate(transactions).executeWithoutResult {
                lockProject()
                val item = requireNotNull(knowledge.findItem(f.projectId, source.itemId))
                val next = writeItem(f.projectId, source, item.values().copy(content = "롤백할 변경"))
                write(relation(source = next))
                relations.flush()
                throw ProjectKnowledgeConflictException()
            }
        }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(knowledge.findItem(f.projectId, source.itemId)?.revision).isEqualTo(1)
        assertThat(revisions.findAllByItemIdOrderByRevision(source.itemId)).isEmpty()
        assertThat(knowledge.findCurrentRelations(f.projectId)).isEmpty()
    }

    @Test
    fun `상위 승인 트랜잭션 없이 관계를 저장하지 않습니다`() {
        assertThatThrownBy { write(relation()) }.isInstanceOf(IllegalTransactionStateException::class.java)
    }

    @Test
    fun `잘못된 관계 값은 프로그래밍 오류 대신 승인 입력 오류로 거절합니다`() {
        assertThatThrownBy { relation(kind = " ") }.isInstanceOf(ProjectKnowledgeRelationInvalidException::class.java)
        assertThatThrownBy { relation(evidenceIds = listOf(source.itemId, source.itemId)) }
            .isInstanceOf(ProjectKnowledgeRelationInvalidException::class.java)
    }

    private fun lockProject() {
        requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId))
    }

    private fun item(projectId: String, current: Boolean = true): KnowledgeReference {
        val saved = knowledge.saveItem(
            ApprovedKnowledgeItem.create(
                projectId,
                ProposalKind.ACTION_ITEM,
                "기존 업무",
                current,
                KnowledgeTaskStatus.OPEN,
            ),
        )
        return KnowledgeReference(requireNotNull(saved.id), saved.revision)
    }

    private fun evidence(owner: MemberWithNote): String {
        val session = sessions.save(TranscriptionSession.create(owner.noteId, Instant.now()))
        val segment = segments.save(
            TranscriptSegment.create(requireNotNull(session.id), owner.noteId, 1, "실제 저장 근거", 0, 100),
        )
        return requireNotNull(
            knowledge.saveEvidence(
                ApprovedKnowledgeEvidence.create(
                    owner.projectId,
                    owner.noteId,
                    requireNotNull(segment.id),
                    segment.text,
                ),
            ).id,
        )
    }

    private fun relation(
        source: KnowledgeReference = this.source,
        target: KnowledgeReference = this.target,
        kind: String = "새 관계 종류",
        evidenceIds: List<String> = emptyList(),
    ) = ApprovedKnowledgeRelation.create(
        f.projectId, source, target, kind, "승인 당시 이름", 7, "승인한 이유", "승인한 조건",
        evidenceIds = evidenceIds,
    )
}
