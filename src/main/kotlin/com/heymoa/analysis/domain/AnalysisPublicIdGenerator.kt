package com.heymoa.analysis.domain

import org.springframework.stereotype.Component
import java.util.*

@Component
class AnalysisPublicIdGenerator {
    fun generate(): UUID = UUID.randomUUID()
}
