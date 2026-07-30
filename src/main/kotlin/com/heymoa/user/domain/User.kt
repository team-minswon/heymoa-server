package com.heymoa.user.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "users")
class User(
    @Column(nullable = false)
    val name: String,
    @Column(nullable = false, unique = true)
    val email: String,
    image: String?,
    defaultWorkspaceId: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column
    var image: String? = image
        protected set

    @Column(length = 13, nullable = false)
    var defaultWorkspaceId: String = defaultWorkspaceId
        protected set

    fun changeDefaultWorkspace(workspaceId: String) {
        defaultWorkspaceId = workspaceId
    }
}
