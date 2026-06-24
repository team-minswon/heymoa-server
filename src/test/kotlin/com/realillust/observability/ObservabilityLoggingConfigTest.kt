package com.realillust.observability

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.string.shouldContain
import java.nio.file.Files
import java.nio.file.Path

class ObservabilityLoggingConfigTest : StringSpec({
    val projectRoot = Path.of("").toAbsolutePath()

    "prod logback outputs JSON logs with trace correlation fields" {
        val logbackProd = Files.readString(projectRoot.resolve("src/main/resources/logback/logback-prod.xml"))

        logbackProd shouldContain "net.logstash.logback.encoder.LogstashEncoder"
        logbackProd shouldContain "<includeMdcKeyName>trace_id</includeMdcKeyName>"
        logbackProd shouldContain "<includeMdcKeyName>span_id</includeMdcKeyName>"
        logbackProd shouldContain "<includeMdcKeyName>requestId</includeMdcKeyName>"
    }

    "alloy parses Docker JSON log lines and extracts application JSON fields" {
        val alloyConfig = Files.readString(projectRoot.resolve("deploy/app/alloy/config.alloy"))

        alloyConfig shouldContain "stage.docker"
        alloyConfig shouldContain "stage.json"
        alloyConfig shouldContain "level"
        alloyConfig shouldContain "trace_id"
        alloyConfig shouldContain "span_id"
        alloyConfig shouldContain "requestId"
    }
})
