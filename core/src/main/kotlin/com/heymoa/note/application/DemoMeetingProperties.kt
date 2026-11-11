package com.heymoa.note.application

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "demo-meetings")
data class DemoMeetingProperties(val workspaceIds: Set<String> = emptySet())
