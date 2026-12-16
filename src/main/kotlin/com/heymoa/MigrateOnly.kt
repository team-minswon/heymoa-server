package com.heymoa

import org.springframework.boot.WebApplicationType
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration

const val MIGRATE_ONLY = "--migrate-only"

@ImportAutoConfiguration(DataSourceAutoConfiguration::class, FlywayAutoConfiguration::class)
class MigrateOnly

fun migrateOnly(args: Array<String>) {
    SpringApplicationBuilder(MigrateOnly::class.java)
        .web(WebApplicationType.NONE)
        .run(*args)
        .close()
}
