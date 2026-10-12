package com.heymoa.note.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.note.domain.Agenda
import com.heymoa.note.domain.NoteAgenda
import com.heymoa.note.infra.persistence.NoteAgendaSentenceEntity.Section
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.CascadeType
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.OneToMany
import jakarta.persistence.OrderColumn
import jakarta.persistence.Table
import org.hibernate.annotations.Fetch
import org.hibernate.annotations.FetchMode

/**
 * 노트 안건의 JPA 매핑이다. 규칙은 도메인 모델 [Agenda] 가 갖고, 여기는 열·컬렉션과 id 부여만 안다.
 *
 * 사전 안건([NoteAgenda])도 같은 행이다. 옛 사전 안건 CRUD 와 에이전트 안건 도구가 server ② 까지 이 매핑을 쓰고,
 * 그 길로 만든 행은 사람이 적은 안건이라 `planned` 이다.
 */
@Entity
@Table(name = "note_agendas")
class NoteAgendaEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, updatable = false) val createdBy: String?,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(length = NoteAgenda.MAX_CONTENT_LENGTH, nullable = false)
    var content: String = ""
        protected set

    @Column(nullable = false)
    var completed: Boolean = false
        protected set

    @Column(nullable = false)
    var planned: Boolean = true
        protected set

    var ordinal: Int? = null
        protected set

    @Column(length = 13)
    var sourceRequestId: String? = null
        protected set

    @Column(length = 100)
    var sourceRef: String? = null
        protected set

    // 안건 목록은 늘 소속과 함께 읽는다. 노트 하나의 안건 전부를 한 번에 모아 읽는다
    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @CollectionTable(name = "note_agenda_members", joinColumns = [JoinColumn(name = "agenda_id")])
    @OrderColumn(name = "ordinal")
    @Column(name = "proposal_id", length = 13, nullable = false)
    var proposalIds: MutableList<String> = mutableListOf()
        protected set

    // 문장도 소속과 같은 이유로 함께 읽는다. 회의 중에는 비어 있다
    @OneToMany(cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @JoinColumn(name = "agenda_id", nullable = false)
    @OrderColumn(name = "ordinal")
    val sentences: MutableList<NoteAgendaSentenceEntity> = mutableListOf()

    /** 사전 안건 CRUD 가 바꿀 수 있는 값만 옮긴다. */
    fun reflect(agenda: NoteAgenda) {
        content = agenda.content
    }

    /**
     * 정본 안건을 옮긴다. 소속은 같으면 건드리지 않고, 문장은 바뀌었을 때만 통째로 갈아 끼운다 — 회의 중 확정마다 문장
     * 행을 다시 쓰지 않으려는 것이다.
     */
    fun reflect(agenda: Agenda, ordinal: Int) {
        content = agenda.title
        completed = agenda.completed
        planned = agenda.planned
        this.ordinal = ordinal
        sourceRequestId = agenda.origin?.requestId
        sourceRef = agenda.origin?.ref
        if (proposalIds != agenda.proposalIds) proposalIds = agenda.proposalIds.toMutableList()
        val next = sentencesOf(agenda)
        if (sentences.map { it.section to it.toDomain() } != next) {
            sentences.clear()
            sentences += next.map { (section, sentence) -> NoteAgendaSentenceEntity.from(section, sentence) }
        }
    }

    fun toAgenda(): Agenda {
        val bySection = sentences.groupBy({ it.section }, { it.toDomain() })
        return Agenda(
            id = id,
            noteId = noteId,
            title = content,
            completed = completed,
            planned = planned,
            proposalIds = proposalIds.toList(),
            description = bySection[Section.DESCRIPTION].orEmpty(),
            conclusions = bySection[Section.CONCLUSION].orEmpty(),
            openItems = bySection[Section.OPEN_ITEM].orEmpty(),
            origin = sourceRequestId?.let { requestId -> sourceRef?.let { Agenda.Origin(requestId, it) } },
        )
    }

    fun toDomain(): NoteAgenda = NoteAgenda.restore(
        id = requireNotNull(id) { "저장되지 않은 안건 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = noteId,
        createdBy = requireNotNull(createdBy) { "사람이 적지 않은 안건은 사전 안건으로 옮길 수 없습니다" },
        content = content,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(agenda: NoteAgenda): NoteAgendaEntity =
            NoteAgendaEntity(agenda.noteId, agenda.createdBy).also { it.reflect(agenda) }

        fun from(agenda: Agenda, ordinal: Int): NoteAgendaEntity =
            NoteAgendaEntity(agenda.noteId, null).also { it.reflect(agenda, ordinal) }

        private fun sentencesOf(agenda: Agenda): List<Pair<Section, Agenda.Sentence>> =
            agenda.description.map { Section.DESCRIPTION to it } +
                agenda.conclusions.map { Section.CONCLUSION to it } +
                agenda.openItems.map { Section.OPEN_ITEM to it }
    }
}
