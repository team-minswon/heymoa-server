package com.heymoa.note.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface NoteJpaRepository : JpaRepository<NoteEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from NoteEntity n where n.id = :id")
    fun findByIdForUpdate(id: String): NoteEntity?

    /**
     * **`order by` 를 쿼리에 둔다.** 잠그는 순서가 곧 정렬 순서라, 호출부가 정렬해 넘기는 것에
     * 기대면 한 곳만 빠뜨려도 서로 물린다. 왕복도 회의 수만큼이 아니라 한 번이다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from NoteEntity n where n.id in :ids order by n.id")
    fun findAllByIdInForUpdate(ids: Collection<String>): List<NoteEntity>

    fun existsByProjectId(projectId: String): Boolean

    @Modifying
    @Query(
        "update NoteEntity n set n.agendaAsOfSequence = :sequence, " +
            "n.agendaAnalysisRequestId = coalesce(:requestId, n.agendaAnalysisRequestId) where n.id = :id",
    )
    fun updateAgendaSettlement(id: String, sequence: Long?, requestId: String?): Int

    @Query("select n.agendaAsOfSequence from NoteEntity n where n.id = :id")
    fun findAgendaAsOfSequence(id: String): Long?

    @Query("select n.agendaAnalysisRequestId from NoteEntity n where n.id = :id")
    fun findAgendaAnalysisRequestId(id: String): String?
}
