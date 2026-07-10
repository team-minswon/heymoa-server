package com.heymoa.apikey.infra.persistence

import com.heymoa.apikey.application.ApiKeyQueryDao
import com.heymoa.apikey.application.ApiKeyStatusFilter
import com.heymoa.apikey.application.dto.ApiKeyCreatedByResult
import com.heymoa.apikey.application.dto.ApiKeyListItem
import com.heymoa.apikey.domain.QApiKey.Companion.apiKey
import com.heymoa.user.domain.QUser.Companion.user
import com.querydsl.core.types.dsl.CaseBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ApiKeyQueryDaoImpl(private val queryFactory: JPAQueryFactory) : ApiKeyQueryDao {
    override fun findItemsByOrganizationId(
        organizationId: Long,
        status: ApiKeyStatusFilter,
        limit: Int,
    ): List<ApiKeyListItem> {
        val statusExpression = CaseBuilder()
            .`when`(apiKey.revokedAt.isNull)
            .then("ACTIVE")
            .otherwise("REVOKED")
        val query = queryFactory
            .select(
                apiKey.keyId,
                apiKey.name,
                apiKey.secretSuffix,
                statusExpression,
                apiKey.createdAt,
                apiKey.lastUsedAt,
                user.id,
                user.name,
            )
            .from(apiKey)
            .join(user).on(user.id.eq(apiKey.createdByUserId))
            .where(apiKey.organizationId.eq(organizationId))
            .orderBy(apiKey.createdAt.desc(), apiKey.id.desc())
            .limit(limit.toLong())

        when (status) {
            ApiKeyStatusFilter.ACTIVE -> query.where(apiKey.revokedAt.isNull)
            ApiKeyStatusFilter.REVOKED -> query.where(apiKey.revokedAt.isNotNull)
            ApiKeyStatusFilter.ALL -> Unit
        }

        return query.fetch().map { tuple ->
            ApiKeyListItem(
                id = tuple.get(apiKey.keyId)!!,
                name = tuple.get(apiKey.name)!!,
                maskedKey = "sk_live_...${tuple.get(apiKey.secretSuffix)!!}",
                status = tuple.get(statusExpression)!!,
                createdAt = tuple.get(apiKey.createdAt)!!,
                lastUsedAt = tuple.get(apiKey.lastUsedAt),
                createdBy = ApiKeyCreatedByResult(
                    id = tuple.get(user.id)!!,
                    name = tuple.get(user.name),
                ),
            )
        }
    }
}
