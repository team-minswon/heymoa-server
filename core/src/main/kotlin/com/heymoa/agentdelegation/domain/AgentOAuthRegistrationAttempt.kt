package com.heymoa.agentdelegation.domain

import java.time.Instant

class AgentOAuthRegistrationAttempt(val ip: String, val attemptedAt: Instant, val id: String? = null)
