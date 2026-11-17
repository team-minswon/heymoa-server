package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "project-knowledge.traversal")
data class ProjectKnowledgeTraversalProperties(val maxHops: Int, val maxFrontier: Int, val maxRelations: Int)
