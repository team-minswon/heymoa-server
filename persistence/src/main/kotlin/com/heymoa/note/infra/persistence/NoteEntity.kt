package com.heymoa.note.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.shared.domain.Language
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "notes")
class NoteEntity private constructor(
    @Column(length = 13, nullable = false)
    val projectId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = Note.MAX_TITLE_LENGTH, nullable = false)
    var title: String = ""
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var meetingStatus: MeetingStatus = MeetingStatus.NOT_STARTED
        protected set

    @Column(name = "meeting_started_at")
    var meetingStartedAt: Instant? = null
        protected set

    @Column(name = "business_started_at", updatable = false)
    var businessStartedAt: Instant? = null
        protected set

    @Column(name = "meeting_ended_at")
    var meetingEndedAt: Instant? = null
        protected set

    @Column(name = "meeting_started_by_user_id", length = 13)
    var meetingStartedById: String? = null
        protected set

    @Column(length = 2)
    var language: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    var recordingSeal: RecordingSeal? = null
        protected set

    @Column(nullable = false)
    var audioRetained: Boolean = false
        protected set

    @Column(name = "context_topic", length = Note.MAX_CONTEXT_TOPIC_LENGTH)
    var contextTopic: String? = null
        protected set

    @Column(name = "context_background", length = Note.MAX_CONTEXT_BACKGROUND_LENGTH)
    var contextBackground: String? = null
        protected set

    @Column(insertable = false, updatable = false)
    val agendaAsOfSequence: Long? = null

    @Column(insertable = false, updatable = false)
    val agendaAnalysisRequestId: String? = null

    fun reflect(note: Note) {
        title = note.title
        meetingStatus = note.meetingStatus
        meetingStartedAt = note.meetingStartedAt
        meetingEndedAt = note.meetingEndedAt
        meetingStartedById = note.meetingStartedById
        language = note.language?.code
        recordingSeal = note.recordingSeal
        audioRetained = note.audioRetained
        contextTopic = note.contextTopic
        contextBackground = note.contextBackground
    }

    fun toDomain(): Note = Note.restore(
        id = requireNotNull(id) { "저장되지 않은 노트 엔티티는 도메인 모델로 옮길 수 없습니다" },
        projectId = projectId,
        title = title,
        meetingStatus = meetingStatus,
        businessStartedAt = businessStartedAt,
        meetingStartedAt = meetingStartedAt,
        meetingEndedAt = meetingEndedAt,
        meetingStartedById = meetingStartedById,
        language = language?.let(Language::of),
        recordingSeal = recordingSeal,
        audioRetained = audioRetained,
        contextTopic = contextTopic,
        contextBackground = contextBackground,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(note: Note): NoteEntity = NoteEntity(note.projectId).also {
            it.reflect(note)
            it.businessStartedAt = note.businessStartedAt
        }
    }
}
