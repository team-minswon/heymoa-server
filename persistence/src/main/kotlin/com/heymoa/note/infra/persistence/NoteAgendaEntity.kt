package com.heymoa.note.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.note.domain.Agenda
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

@Entity
@Table(name = "note_agendas")
class NoteAgendaEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, updatable = false) val createdBy: String?,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(length = Agenda.MAX_CONTENT_LENGTH, nullable = false)
    var content: String = ""
        protected set

    @Column(nullable = false)
    var completed: Boolean = false
        protected set

    var ordinal: Int? = null
        protected set

    @Column(length = 13)
    var sourceRequestId: String? = null
        protected set

    @Column(length = 100)
    var sourceRef: String? = null
        protected set

    @Column(length = Agenda.MAX_CONTENT_LENGTH)
    var summary: String? = null
        protected set

    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @CollectionTable(name = "note_agenda_members", joinColumns = [JoinColumn(name = "agenda_id")])
    @OrderColumn(name = "ordinal")
    @Column(name = "proposal_id", length = 13, nullable = false)
    var proposalIds: MutableList<String> = mutableListOf()
        protected set

    @OneToMany(cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @JoinColumn(name = "agenda_id", nullable = false)
    @OrderColumn(name = "ordinal")
    val sentences: MutableList<NoteAgendaSentenceEntity> = mutableListOf()

    fun reflect(agenda: Agenda, ordinal: Int) {
        content = agenda.title
        completed = agenda.completed
        this.ordinal = ordinal
        sourceRequestId = agenda.origin?.requestId
        sourceRef = agenda.origin?.ref
        summary = agenda.summary
        if (proposalIds != agenda.proposalIds) proposalIds = agenda.proposalIds.toMutableList()
        sentences.clear()
        sentences += sentencesOf(agenda).map { (section, sentence) -> NoteAgendaSentenceEntity.from(section, sentence) }
    }

    fun toAgenda(): Agenda {
        val bySection = sentences.groupBy({ it.section }, { it.toDomain() })
        return Agenda(
            id = id,
            noteId = noteId,
            title = content,
            completed = completed,
            proposalIds = proposalIds.toList(),
            description = bySection[Section.DESCRIPTION].orEmpty(),
            conclusions = bySection[Section.CONCLUSION].orEmpty(),
            openItems = bySection[Section.OPEN_ITEM].orEmpty(),
            origin = sourceRequestId?.let { requestId -> sourceRef?.let { Agenda.Origin(requestId, it) } },
            summary = summary,
        )
    }

    companion object {
        fun from(agenda: Agenda, ordinal: Int): NoteAgendaEntity =
            NoteAgendaEntity(agenda.noteId, null).also { it.reflect(agenda, ordinal) }

        private fun sentencesOf(agenda: Agenda): List<Pair<Section, Agenda.Sentence>> =
            agenda.description.map { Section.DESCRIPTION to it } +
                agenda.conclusions.map { Section.CONCLUSION to it } +
                agenda.openItems.map { Section.OPEN_ITEM to it }
    }
}
