package com.realillust.organization.infra.persistence

import com.querydsl.core.types.Projections
import com.querydsl.jpa.impl.JPAQueryFactory
import com.realillust.organization.application.OrganizationDao
import com.realillust.organization.application.dto.OrganizationMemberResult
import com.realillust.organization.application.dto.OrganizationSummaryResult
import com.realillust.organization.domain.QOrganization.Companion.organization
import com.realillust.organization.domain.QOrganizationEntitlement.Companion.organizationEntitlement
import com.realillust.organization.domain.QOrganizationMember.Companion.organizationMember
import com.realillust.user.domain.QUser.Companion.user
import org.springframework.stereotype.Repository

@Repository
class OrganizationDaoImpl(private val queryFactory: JPAQueryFactory) : OrganizationDao {
    override fun findMyOrganizations(userId: Long): List<OrganizationSummaryResult> {
        return queryFactory
            .select(
                Projections.constructor(
                    OrganizationSummaryResult::class.java,
                    organization.publicId,
                    organization.name,
                    organizationMember.role,
                    organizationEntitlement.planCode,
                ),
            )
            .from(organizationMember)
            .join(organization).on(organization.id.eq(organizationMember.organizationId))
            .join(organizationEntitlement).on(organizationEntitlement.organizationId.eq(organization.id))
            .where(organizationMember.userId.eq(userId))
            .fetch()
    }

    override fun findMembersByOrganizationPublicId(publicId: String): List<OrganizationMemberResult> {
        return queryFactory
            .select(
                Projections.constructor(
                    OrganizationMemberResult::class.java,
                    organizationMember.userId,
                    user.name,
                    user.email,
                    user.image,
                    organizationMember.role,
                    organizationMember.joinedAt,
                ),
            )
            .from(organizationMember)
            .join(organization).on(organization.id.eq(organizationMember.organizationId))
            .join(user).on(user.id.eq(organizationMember.userId))
            .where(organization.publicId.eq(publicId))
            .fetch()
    }
}
