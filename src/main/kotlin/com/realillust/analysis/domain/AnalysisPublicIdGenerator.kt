package com.realillust.analysis.domain

import org.springframework.stereotype.Component
import java.util.UUID

@Component
class AnalysisPublicIdGenerator {
    fun generate(): UUID = UUID.randomUUID()
}
