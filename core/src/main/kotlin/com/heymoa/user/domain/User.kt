package com.heymoa.user.domain

import com.heymoa.shared.domain.Language
import java.time.Instant

class User private constructor(
    val id: String?,
    val name: String,
    val email: String,
    val image: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
    val deletedAt: Instant? = null,
    val language: Language? = null,
) {
    val isDeleted: Boolean get() = deletedAt != null

    companion object {
        fun create(name: String, email: String, image: String?) = User(null, name, email, image, null, null)

        fun restore(
            id: String,
            name: String,
            email: String,
            image: String?,
            createdAt: Instant,
            updatedAt: Instant,
            deletedAt: Instant? = null,
            language: Language? = null,
        ) = User(id, name, email, image, createdAt, updatedAt, deletedAt, language)
    }
}
