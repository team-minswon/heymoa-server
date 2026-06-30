package com.realillust.webhook.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.util.UUID

@Entity
@Table(name = "webhook_endpoints")
class WebhookEndpoint(
    @Column(name = "public_id", nullable = false, unique = true)
    val publicId: UUID,

    @Column(name = "organization_id", nullable = false)
    val organizationId: Long,

    @Column(nullable = false, length = 2048)
    var url: String,

    @Column(length = 255)
    var secret: String?,

    @Column(nullable = false)
    var enabled: Boolean,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun update(url: String, enabled: Boolean, secret: String?) {
        this.url = url
        this.enabled = enabled
        this.secret = secret
    }
}
