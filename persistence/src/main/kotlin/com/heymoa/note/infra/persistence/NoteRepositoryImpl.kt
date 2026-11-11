package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Note
import jakarta.persistence.EntityManager
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class NoteRepositoryImpl(private val noteJpaRepository: NoteJpaRepository, private val entityManager: EntityManager) :
    NoteRepository {
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값만 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다.
     * 읽어 오는 행이 `findByIdForUpdate` 로 이미 잠겨 영속 컨텍스트에 있으면 그 인스턴스를 그대로 갱신한다.
     */
    override fun save(note: Note): Note = noteJpaRepository.save(entityOf(note)).toDomain()

    /** 감사 시각은 flush 때 갱신되고 메모리 값은 나노초라 DB 정밀도(마이크로초)로 되읽는다. */
    override fun saveAndRefresh(note: Note): Note {
        val entity = noteJpaRepository.saveAndFlush(entityOf(note))
        entityManager.refresh(entity)
        return entity.toDomain()
    }

    private fun entityOf(note: Note): NoteEntity = note.id
        ?.let { id -> requireNotNull(noteJpaRepository.findByIdOrNull(id)) { "노트가 없습니다: id=$id" } }
        ?.also { it.reflect(note) }
        ?: NoteEntity.from(note)

    @Transactional
    override fun setBusinessTimeIfNotStarted(noteId: String, startedAt: Instant): Boolean {
        entityManager.flush()
        val changed = entityManager.createNativeQuery(
            """
            UPDATE notes n SET business_started_at = :startedAt, updated_at = GREATEST(updated_at, clock_timestamp())
            WHERE n.id = :noteId AND n.meeting_status = 'NOT_STARTED' AND n.meeting_started_at IS NULL
                AND NOT EXISTS (SELECT 1 FROM transcription_sessions s WHERE s.note_id = n.id)
                AND NOT EXISTS (SELECT 1 FROM meeting_analysis_requests r WHERE r.note_id = n.id)
            """.trimIndent(),
        ).setParameter("startedAt", startedAt).setParameter("noteId", noteId).executeUpdate() == 1
        if (changed) entityManager.find(NoteEntity::class.java, noteId)?.let(entityManager::refresh)
        return changed
    }

    override fun findById(id: String): Note? = noteJpaRepository.findByIdOrNull(id)?.toDomain()

    override fun findByIdForUpdate(id: String): Note? = noteJpaRepository.findByIdForUpdate(id)?.toDomain()

    override fun findFirstIdByWorkspaceId(workspaceId: String): String? = entityManager.createNativeQuery(
        "SELECT n.id FROM notes n JOIN projects p ON p.id = n.project_id WHERE p.workspace_id = :workspaceId " +
            "ORDER BY n.id LIMIT 1",
        String::class.java,
    ).setParameter("workspaceId", workspaceId).resultList.firstOrNull() as String?

    override fun lockAllForShare(ids: Collection<String>): Set<String> = if (ids.isEmpty()) {
        emptySet()
    } else {
        entityManager.createNativeQuery(
            "SELECT id FROM notes WHERE id IN (:ids) ORDER BY id FOR SHARE",
            String::class.java,
        ).setParameter("ids", ids).resultList.map { it as String }.toSet()
    }

    override fun findAllByIdInForUpdate(ids: Collection<String>): List<Note> =
        if (ids.isEmpty()) emptyList() else noteJpaRepository.findAllByIdInForUpdate(ids).map { it.toDomain() }

    override fun existsByProjectId(projectId: String): Boolean = noteJpaRepository.existsByProjectId(projectId)

    override fun delete(note: Note) {
        note.id?.let(noteJpaRepository::deleteById)
    }
}
