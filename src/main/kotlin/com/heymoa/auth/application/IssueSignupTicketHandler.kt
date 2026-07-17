package com.heymoa.auth.application

import com.heymoa.auth.application.dto.IssueSignupTicketCommand
import com.heymoa.auth.application.dto.IssuedSignupTicket
import com.heymoa.auth.domain.SignupTicket
import com.heymoa.common.presentation.api.security.AuthProperties
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class IssueSignupTicketHandler(
    private val repository: SignupTicketRepository,
    private val tokenHandler: SignupTicketTokenHandler,
    private val authProperties: AuthProperties,
    private val clock: Clock,
) {
    operator fun invoke(command: IssueSignupTicketCommand): IssuedSignupTicket {
        val now = clock.instant()
        val issued = tokenHandler.issue()
        val existing = repository.findByProviderAndProviderAccountIdForUpdate(
            command.provider,
            command.providerAccountId,
        )
        val ticket = existing?.apply {
            rotate(
                email = command.email,
                name = command.name,
                image = command.image,
                invitationId = command.invitationId,
                newTokenDigest = issued.digest,
                now = now,
                ttl = authProperties.signupTicket.ttl,
            )
        } ?: SignupTicket.create(
            provider = command.provider,
            providerAccountId = command.providerAccountId,
            email = command.email,
            name = command.name,
            image = command.image,
            invitationId = command.invitationId,
            tokenDigest = issued.digest,
            now = now,
            ttl = authProperties.signupTicket.ttl,
        )
        repository.save(ticket)
        return IssuedSignupTicket(rawToken = issued.rawValue)
    }
}
