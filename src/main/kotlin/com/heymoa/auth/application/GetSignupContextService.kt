package com.heymoa.auth.application

import com.heymoa.auth.application.dto.SignupContextResult
import com.heymoa.auth.application.exception.ConsumedSignupTicketException
import com.heymoa.auth.application.exception.ExpiredSignupTicketException
import com.heymoa.auth.application.exception.InvalidSignupTicketException
import com.heymoa.auth.application.exception.SignupTicketRequiredException
import com.heymoa.auth.domain.SignupTicketState
import jakarta.transaction.Transactional
import org.springframework.stereotype.Service
import java.time.Clock

@Service
class GetSignupContextService(
    private val repository: SignupTicketRepository,
    private val tokenHandler: SignupTicketTokenHandler,
    private val clock: Clock,
) {
    @Transactional(Transactional.TxType.SUPPORTS)
    operator fun invoke(rawToken: String?): SignupContextResult {
        val token = rawToken?.takeIf { it.isNotBlank() } ?: throw SignupTicketRequiredException()
        val ticket = repository.findByTokenDigest(tokenHandler.digest(token)) ?: throw InvalidSignupTicketException()
        when (ticket.stateAt(clock.instant())) {
            SignupTicketState.USABLE -> Unit
            SignupTicketState.EXPIRED -> throw ExpiredSignupTicketException()
            SignupTicketState.CONSUMED -> throw ConsumedSignupTicketException()
        }
        return SignupContextResult(
            email = ticket.email,
            name = ticket.name,
            image = ticket.image,
            expiresAt = ticket.expiresAt,
            invitationId = ticket.invitationId,
        )
    }
}
