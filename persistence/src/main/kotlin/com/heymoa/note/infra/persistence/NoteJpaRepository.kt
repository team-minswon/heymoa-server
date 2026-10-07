package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.Note
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface NoteJpaRepository : JpaRepository<Note, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from Note n where n.id = :id")
    fun findByIdForUpdate(id: String): Note?

    /**
     * **`order by` 를 쿼리에 둔다.** 잠그는 순서가 곧 정렬 순서라, 호출부가 정렬해 넘기는 것에
     * 기대면 한 곳만 빠뜨려도 서로 물린다. 왕복도 회의 수만큼이 아니라 한 번이다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from Note n where n.id in :ids order by n.id")
    fun findAllByIdInForUpdate(ids: Collection<String>): List<Note>

    fun existsByProjectId(projectId: String): Boolean
}
