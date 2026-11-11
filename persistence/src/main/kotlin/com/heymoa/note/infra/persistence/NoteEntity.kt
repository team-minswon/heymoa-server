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

/** 노트의 JPA 매핑이다. 규칙은 도메인 모델 [Note] 이 갖고, 여기는 열과 id 부여만 안다. */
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

    /** 안건 목록 전체의 기준점이다. 노트 모델은 모르는 열이라 안건 저장소의 조건 없는 UPDATE 만 쓴다. */
    @Column(insertable = false, updatable = false)
    val agendaAsOfSequence: Long? = null

    /**
     * 회의 뒤 분석이 안건을 마지막으로 쓴 요청. [agendaAsOfSequence] 와 같이 안건 저장소만 쓴다. 배포 전 노트는
     * 마이그레이션이 callback 을 받은 마지막 요청으로 채워 안건과 무관한 요청일 수 있으니, 있는지만 본다.
     */
    @Column(insertable = false, updatable = false)
    val agendaAnalysisRequestId: String? = null

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. [projectId] 는 처음 저장할 때만 쓰인다. */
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
