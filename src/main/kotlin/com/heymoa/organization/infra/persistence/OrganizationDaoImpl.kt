package com.heymoa.organization.infra.persistence

import com.heymoa.organization.application.OrganizationDao
import com.heymoa.organization.application.dto.OrganizationMemberResult
import com.heymoa.organization.application.dto.OrganizationSummaryResult
import com.heymoa.organization.application.dto.QOrganizationMemberResult
import com.heymoa.organization.application.dto.QOrganizationSummaryResult
import com.heymoa.organization.domain.QOrganization.Companion.organization
import com.heymoa.organization.domain.QOrganizationEntitlement.Companion.organizationEntitlement
import com.heymoa.organization.domain.QOrganizationMember.Companion.organizationMember
import com.heymoa.user.domain.QUser.Companion.user
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class OrganizationDaoImpl(private val queryFactory: JPAQueryFactory) : OrganizationDao {
    override fun findMyOrganizations(userId: Long): List<OrganizationSummaryResult> = queryFactory
        .select(
            QOrganizationSummaryResult(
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

    override fun findMembersByOrganizationPublicId(publicId: String): List<OrganizationMemberResult> = queryFactory
        .select(
            QOrganizationMemberResult(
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
