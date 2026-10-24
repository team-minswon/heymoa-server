package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface WorkspaceInvitationJpaRepository : JpaRepository<WorkspaceInvitationEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from WorkspaceInvitationEntity i where i.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): WorkspaceInvitationEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from WorkspaceInvitationEntity i where i.tokenDigest = :tokenDigest")
    fun findByTokenDigestForUpdate(@Param("tokenDigest") tokenDigest: String): WorkspaceInvitationEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        "select i from WorkspaceInvitationEntity i " +
            "where i.workspaceId = :workspaceId and i.inviteeEmail = :inviteeEmail and i.status = :status",
    )
    fun findByWorkspaceIdAndInviteeEmailAndStatusForUpdate(
        @Param("workspaceId") workspaceId: String,
        @Param("inviteeEmail") inviteeEmail: String,
        @Param("status") status: WorkspaceInvitationStatus,
    ): WorkspaceInvitationEntity?

    fun countByInviterUserIdAndCreatedAtGreaterThanEqual(inviterUserId: String, since: Instant): Long

    fun countByInviterUserIdAndInviteeEmailAndCreatedAtGreaterThanEqual(
        inviterUserId: String,
        inviteeEmail: String,
        since: Instant,
    ): Long

    fun countByInviteeEmailAndCreatedAtGreaterThanEqual(inviteeEmail: String, since: Instant): Long

    @Query("select i.workspaceId from WorkspaceInvitationEntity i where i.id = :id")
    fun findWorkspaceIdById(@Param("id") id: String): String?

    @Query("select i.workspaceId from WorkspaceInvitationEntity i where i.tokenDigest = :tokenDigest")
    fun findWorkspaceIdByTokenDigest(@Param("tokenDigest") tokenDigest: String): String?

    @Query(
        value = "SELECT invitee_user_id FROM workspace_invitations " +
            "WHERE workspace_id = :workspaceId AND status = 'PENDING' AND invitee_user_id IS NOT NULL",
        nativeQuery = true,
    )
    fun findPendingInviteeUserIds(@Param("workspaceId") workspaceId: String): List<String>

    @Modifying
    @Query(
        value = "UPDATE workspace_invitations SET status = 'EXPIRED', updated_at = :now " +
            "WHERE workspace_id = :workspaceId AND status = 'PENDING'",
        nativeQuery = true,
    )
    fun expirePendingByWorkspaceId(@Param("workspaceId") workspaceId: String, @Param("now") now: Instant): Int

    @Modifying
    @Query(
        value = "UPDATE workspace_invitations SET status = 'EXPIRED', updated_at = :now " +
            "WHERE status = 'PENDING' AND (invitee_user_id = :userId OR invitee_email = :email)",
        nativeQuery = true,
    )
    fun expirePendingForInvitee(
        @Param("userId") userId: String,
        @Param("email") email: String,
        @Param("now") now: Instant,
    ): Int

    // 탈퇴자에게 온 초대(상태 무관)의 주소를 사용자 행과 같은 자리표시로 바꾼다(APP-1420). 만료 뒤에 부르므로 대기 초대 유일 인덱스와
    // 부딪히지 않는다
    @Modifying
    @Query(
        value =
        "UPDATE workspace_invitations SET invitee_email = 'deleted+' || :userId || '@deleted.heymoa.invalid', " +
            "updated_at = :now WHERE invitee_user_id = :userId OR invitee_email = :email",
        nativeQuery = true,
    )
    fun forgetInviteeEmail(
        @Param("userId") userId: String,
        @Param("email") email: String,
        @Param("now") now: Instant,
    ): Int
}
