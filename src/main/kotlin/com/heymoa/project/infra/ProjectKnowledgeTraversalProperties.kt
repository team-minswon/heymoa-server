package com.heymoa.project.infra

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 승인 관계 확장 조회의 예산. **요청이 이 값을 넘으면 실행하지 않는다** — 홉 하나가 질의 하나라
 * 지연이 홉 수에 비례해 늘고, 그 값을 운영 중에 조일 수 있어야 한다.
 */
@ConfigurationProperties(prefix = "project-knowledge.traversal")
data class ProjectKnowledgeTraversalProperties(val maxHops: Int, val maxFrontier: Int, val maxRelations: Int)
