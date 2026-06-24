# Logback Profile Configuration Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add profile-aware Logback configuration for local console logs and production EC2 rolling files while moving SQL output from `show-sql` to logger levels.

**Architecture:** `logback-spring.xml` owns appenders, patterns, MDC fields, filters, and rolling policy. `application.yml`, `application-local.yml`, and `application-prod.yml` own profile-specific JPA and logger levels so verbosity remains easy to override. Tests verify the resource configuration structurally without requiring a running database or production secrets.

**Tech Stack:** Spring Boot 4.1, Kotlin, Gradle Kotlin DSL, Logback, JUnit 5, Kotest assertions, Java XML DOM parser.

---

## File Structure

- Modify: `src/main/resources/application.yml`
  - Disable `spring.jpa.show-sql` globally.
  - Make common Hibernate formatting/highlighting production-safe by default.
- Modify: `src/main/resources/application-local.yml`
  - Re-enable local-only Hibernate formatting/highlighting.
  - Add local logger levels for `com.realillust`, `org.hibernate.SQL`, and `org.hibernate.orm.jdbc.bind`.
- Modify: `src/main/resources/application-prod.yml`
  - Add explicit production logger levels.
  - Keep Hibernate formatting/highlighting disabled.
- Create: `src/main/resources/logback-spring.xml`
  - Add local console appender and prod console/file appenders under `springProfile`.
  - Include MDC fields for `traceId`, `spanId`, and `requestId`.
  - Add environment-overridable production log path and rolling properties.
- Create: `src/test/kotlin/com/realillust/common/infra/logging/LoggingResourceConfigurationTest.kt`
  - Parse YAML resources with Spring Boot's `YamlPropertySourceLoader`.
  - Parse `logback-spring.xml` with DOM APIs.
  - Assert the intended profile split, appenders, filters, file paths, and logging levels.

## Task 1: Add Resource Configuration Tests

**Files:**
- Create: `src/test/kotlin/com/realillust/common/infra/logging/LoggingResourceConfigurationTest.kt`

- [ ] **Step 1: Write the failing test file**

Create `src/test/kotlin/com/realillust/common/infra/logging/LoggingResourceConfigurationTest.kt` with this content:

```kotlin
package com.realillust.common.infra.logging

import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.io.ClassPathResource
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

class LoggingResourceConfigurationTest {

    @Test
    fun `common jpa logging delegates sql output to loggers`() {
        val properties = loadYamlProperties("application.yml")

        properties["spring.jpa.show-sql"] shouldBe false
        properties["spring.jpa.properties.hibernate.format_sql"] shouldBe false
        properties["spring.jpa.properties.hibernate.highlight_sql"] shouldBe false
    }

    @Test
    fun `local profile enables readable sql logger output`() {
        val properties = loadYamlProperties("application-local.yml")

        properties["spring.jpa.properties.hibernate.format_sql"] shouldBe true
        properties["spring.jpa.properties.hibernate.highlight_sql"] shouldBe true
        properties["logging.level.com.realillust"] shouldBe "DEBUG"
        properties["logging.level.org.hibernate.SQL"] shouldBe "DEBUG"
        properties["logging.level.org.hibernate.orm.jdbc.bind"] shouldBe "TRACE"
    }

    @Test
    fun `prod profile keeps sql and bind logging quiet by default`() {
        val properties = loadYamlProperties("application-prod.yml")

        properties["spring.jpa.properties.hibernate.format_sql"] shouldBe false
        properties["spring.jpa.properties.hibernate.highlight_sql"] shouldBe false
        properties["logging.level.root"] shouldBe "INFO"
        properties["logging.level.com.realillust"] shouldBe "INFO"
        properties["logging.level.org.hibernate.SQL"] shouldBe "INFO"
        properties["logging.level.org.hibernate.orm.jdbc.bind"] shouldBe "INFO"
    }

    @Test
    fun `logback xml is well formed`() {
        shouldNotThrowAny {
            loadLogbackXml()
        }
    }

    @Test
    fun `logback defines local and prod profiles`() {
        val profiles = loadLogbackXml()
            .getElementsByTagName("springProfile")
            .asElements()
            .map { it.getAttribute("name") }

        profiles shouldContain "local"
        profiles shouldContain "prod"
    }

    @Test
    fun `local profile only attaches console appender`() {
        val localProfile = loadLogbackProfile("local")

        localProfile.appenderNames() shouldContain "CONSOLE"
        localProfile.appenderNames() shouldNotContain "APPLICATION_FILE"
        localProfile.appenderNames() shouldNotContain "ERROR_FILE"
        localProfile.rootAppenderRefs() shouldBe listOf("CONSOLE")
    }

    @Test
    fun `prod profile attaches console application file and error file appenders`() {
        val prodProfile = loadLogbackProfile("prod")

        prodProfile.appenderNames() shouldContainAll listOf("CONSOLE", "APPLICATION_FILE", "ERROR_FILE")
        prodProfile.rootAppenderRefs() shouldBe listOf("CONSOLE", "APPLICATION_FILE", "ERROR_FILE")
    }

    @Test
    fun `prod file appenders use expected paths and error filter`() {
        val prodProfile = loadLogbackProfile("prod")
        val applicationFile = prodProfile.appender("APPLICATION_FILE")
        val errorFile = prodProfile.appender("ERROR_FILE")

        applicationFile.childText("file") shouldBe "\${LOG_PATH}/application.log"
        errorFile.childText("file") shouldBe "\${LOG_PATH}/error.log"
        errorFile.descendantText("level") shouldBe "ERROR"
        errorFile.descendantText("onMatch") shouldBe "ACCEPT"
        errorFile.descendantText("onMismatch") shouldBe "DENY"
    }

    @Test
    fun `prod log pattern includes future correlation mdc fields`() {
        val prodProfile = loadLogbackProfile("prod")
        val patterns = prodProfile.descendantTexts("pattern")

        patterns.any { "%X{traceId:-}" in it } shouldBe true
        patterns.any { "%X{spanId:-}" in it } shouldBe true
        patterns.any { "%X{requestId:-}" in it } shouldBe true
    }

    private fun loadYamlProperties(resourceName: String): Map<String, Any?> {
        val resource = ClassPathResource(resourceName)
        val propertySources = YamlPropertySourceLoader().load(resourceName, resource)
        return propertySources
            .flatMap { propertySource ->
                propertySource.source.keys.map { key -> key to propertySource.getProperty(key) }
            }
            .toMap()
    }

    private fun loadLogbackXml(): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isIgnoringComments = true
        factory.isNamespaceAware = false
        val document = ClassPathResource("logback-spring.xml").inputStream.use { inputStream ->
            factory.newDocumentBuilder().parse(inputStream)
        }
        return document.documentElement
    }

    private fun loadLogbackProfile(name: String): Element =
        loadLogbackXml()
            .getElementsByTagName("springProfile")
            .asElements()
            .single { it.getAttribute("name") == name }

    private fun Element.appenderNames(): List<String> =
        childElements("appender").map { it.getAttribute("name") }

    private fun Element.rootAppenderRefs(): List<String> =
        childElements("root")
            .single()
            .childElements("appender-ref")
            .map { it.getAttribute("ref") }

    private fun Element.appender(name: String): Element =
        childElements("appender").single { it.getAttribute("name") == name }

    private fun Element.childText(tagName: String): String =
        childElements(tagName).single().textContent.trim()

    private fun Element.descendantText(tagName: String): String =
        getElementsByTagName(tagName).asElements().single().textContent.trim()

    private fun Element.descendantTexts(tagName: String): List<String> =
        getElementsByTagName(tagName).asElements().map { it.textContent.trim() }

    private fun Element.childElements(tagName: String): List<Element> =
        childNodes.asElements().filter { it.tagName == tagName }

    private fun org.w3c.dom.NodeList.asElements(): List<Element> =
        (0 until length).mapNotNull { item(it) as? Element }
}
```

- [ ] **Step 2: Run the focused test to verify it fails**

Run:

```bash
rtk ./gradlew test --tests com.realillust.common.infra.logging.LoggingResourceConfigurationTest
```

Expected: FAIL. The failure should mention missing `logback-spring.xml` and/or current YAML values such as `spring.jpa.show-sql` still being `true`.

- [ ] **Step 3: Commit the failing test**

```bash
rtk git add src/test/kotlin/com/realillust/common/infra/logging/LoggingResourceConfigurationTest.kt
rtk git commit -m "test: cover logging resource configuration"
```

## Task 2: Move SQL Logging Control Into YAML Logger Levels

**Files:**
- Modify: `src/main/resources/application.yml`
- Modify: `src/main/resources/application-local.yml`
- Modify: `src/main/resources/application-prod.yml`
- Test: `src/test/kotlin/com/realillust/common/infra/logging/LoggingResourceConfigurationTest.kt`

- [ ] **Step 1: Update common JPA logging defaults**

In `src/main/resources/application.yml`, replace this block:

```yaml
  jpa:
    open-in-view: false
    show-sql: true
    properties:
      hibernate:
        format_sql: true
        highlight_sql: true
        default_batch_fetch_size: 100
```

with:

```yaml
  jpa:
    open-in-view: false
    show-sql: false
    properties:
      hibernate:
        format_sql: false
        highlight_sql: false
        default_batch_fetch_size: 100
```

- [ ] **Step 2: Add local JPA formatting and logger levels**

In `src/main/resources/application-local.yml`, replace the current `spring.datasource` block:

```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/realillust
    username: realillust
    password: realillust
    driver-class-name: org.postgresql.Driver
```

with:

```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/realillust
    username: realillust
    password: realillust
    driver-class-name: org.postgresql.Driver
  jpa:
    properties:
      hibernate:
        format_sql: true
        highlight_sql: true

logging:
  level:
    com.realillust: DEBUG
    org.hibernate.SQL: DEBUG
    org.hibernate.orm.jdbc.bind: TRACE
```

- [ ] **Step 3: Add explicit prod logger levels**

In `src/main/resources/application-prod.yml`, add this block after the existing `spring` block and before `auth`:

```yaml
logging:
  level:
    root: INFO
    com.realillust: INFO
    org.hibernate.SQL: INFO
    org.hibernate.orm.jdbc.bind: INFO
```

The relevant top of `application-prod.yml` should become:

```yaml
app:
  web:
    base-url: https://realillust.com
  api:
    base-url: https://api.realillust.com

spring:
  datasource:
    url: ${DB_URL}
    username: ${DB_USERNAME}
    password: ${DB_PASSWORD}
    driver-class-name: org.postgresql.Driver
  jpa:
    properties:
      hibernate:
        format_sql: false
        highlight_sql: false

logging:
  level:
    root: INFO
    com.realillust: INFO
    org.hibernate.SQL: INFO
    org.hibernate.orm.jdbc.bind: INFO

auth:
  access-token:
    cookie:
      domain: .realillust.com
```

- [ ] **Step 4: Run the focused test**

Run:

```bash
rtk ./gradlew test --tests com.realillust.common.infra.logging.LoggingResourceConfigurationTest
```

Expected: still FAIL because `logback-spring.xml` has not been created yet. YAML-related assertions should pass.

- [ ] **Step 5: Commit YAML logging changes**

```bash
rtk git add src/main/resources/application.yml src/main/resources/application-local.yml src/main/resources/application-prod.yml
rtk git commit -m "config: move sql logging to logger levels"
```

## Task 3: Add Profile-Aware Logback Configuration

**Files:**
- Create: `src/main/resources/logback-spring.xml`
- Test: `src/test/kotlin/com/realillust/common/infra/logging/LoggingResourceConfigurationTest.kt`

- [ ] **Step 1: Create `logback-spring.xml`**

Create `src/main/resources/logback-spring.xml` with this content:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<configuration scan="false">
  <conversionRule conversionWord="clr" converterClass="org.springframework.boot.logging.logback.ColorConverter"/>
  <conversionRule conversionWord="wex" converterClass="org.springframework.boot.logging.logback.WhitespaceThrowableProxyConverter"/>

  <property name="LOCAL_LOG_PATTERN"
            value="[%d{yyyy-MM-dd HH:mm:ss.SSS}] [%thread] %clr(%-5level) %cyan(%logger{36}) [traceId=%X{traceId:-} spanId=%X{spanId:-} requestId=%X{requestId:-}] - %msg%n%wex"/>

  <property name="PROD_LOG_PATTERN"
            value="[%d{yyyy-MM-dd HH:mm:ss.SSS}] [%thread] %-5level %logger{36} [traceId=%X{traceId:-} spanId=%X{spanId:-} requestId=%X{requestId:-}] - %msg%n%wex"/>

  <springProfile name="local">
    <appender name="CONSOLE" class="ch.qos.logback.core.ConsoleAppender">
      <encoder>
        <pattern>${LOCAL_LOG_PATTERN}</pattern>
      </encoder>
    </appender>

    <root level="INFO">
      <appender-ref ref="CONSOLE"/>
    </root>
  </springProfile>

  <springProfile name="prod">
    <property name="LOG_PATH" value="${LOG_PATH:-./logs/current}"/>
    <property name="LOG_ARCHIVE_PATH" value="${LOG_ARCHIVE_PATH:-./logs/archive}"/>
    <property name="MAX_FILE_SIZE" value="${LOG_MAX_FILE_SIZE:-100MB}"/>
    <property name="MAX_HISTORY" value="${LOG_MAX_HISTORY:-30}"/>
    <property name="TOTAL_SIZE_CAP" value="${LOG_TOTAL_SIZE_CAP:-2GB}"/>
    <property name="FILE_NAME_PATTERN" value="%d{yyyy-MM-dd}.%i.log.gz"/>

    <appender name="CONSOLE" class="ch.qos.logback.core.ConsoleAppender">
      <encoder>
        <pattern>${PROD_LOG_PATTERN}</pattern>
      </encoder>
    </appender>

    <appender name="APPLICATION_FILE" class="ch.qos.logback.core.rolling.RollingFileAppender">
      <file>${LOG_PATH}/application.log</file>
      <encoder>
        <pattern>${PROD_LOG_PATTERN}</pattern>
      </encoder>
      <rollingPolicy class="ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy">
        <fileNamePattern>${LOG_ARCHIVE_PATH}/application/application.${FILE_NAME_PATTERN}</fileNamePattern>
        <maxFileSize>${MAX_FILE_SIZE}</maxFileSize>
        <maxHistory>${MAX_HISTORY}</maxHistory>
        <totalSizeCap>${TOTAL_SIZE_CAP}</totalSizeCap>
      </rollingPolicy>
    </appender>

    <appender name="ERROR_FILE" class="ch.qos.logback.core.rolling.RollingFileAppender">
      <file>${LOG_PATH}/error.log</file>
      <filter class="ch.qos.logback.classic.filter.LevelFilter">
        <level>ERROR</level>
        <onMatch>ACCEPT</onMatch>
        <onMismatch>DENY</onMismatch>
      </filter>
      <encoder>
        <pattern>${PROD_LOG_PATTERN}</pattern>
      </encoder>
      <rollingPolicy class="ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy">
        <fileNamePattern>${LOG_ARCHIVE_PATH}/error/error.${FILE_NAME_PATTERN}</fileNamePattern>
        <maxFileSize>${MAX_FILE_SIZE}</maxFileSize>
        <maxHistory>${MAX_HISTORY}</maxHistory>
        <totalSizeCap>${TOTAL_SIZE_CAP}</totalSizeCap>
      </rollingPolicy>
    </appender>

    <root level="INFO">
      <appender-ref ref="CONSOLE"/>
      <appender-ref ref="APPLICATION_FILE"/>
      <appender-ref ref="ERROR_FILE"/>
    </root>
  </springProfile>
</configuration>
```

- [ ] **Step 2: Run the focused test**

Run:

```bash
rtk ./gradlew test --tests com.realillust.common.infra.logging.LoggingResourceConfigurationTest
```

Expected: PASS.

- [ ] **Step 3: Commit Logback configuration**

```bash
rtk git add src/main/resources/logback-spring.xml
rtk git commit -m "config: add profile-aware logback appenders"
```

## Task 4: Verify Full Test Suite and Production Log File Behavior

**Files:**
- No source files expected.

- [ ] **Step 1: Run the full test suite**

Run:

```bash
rtk ./gradlew test
```

Expected: PASS.

- [ ] **Step 2: Build the boot jar**

Run:

```bash
rtk ./gradlew bootJar
```

Expected: PASS and a jar under `build/libs/`.

- [ ] **Step 3: Verify prod Logback starts and creates files without starting the web app**

Run this command to load Logback through the JVM and then exit after Spring starts far enough to initialize logging. Use temporary directories so the repository is not polluted:

```bash
LOG_PATH="$(pwd)/build/tmp/logback-check/current" \
LOG_ARCHIVE_PATH="$(pwd)/build/tmp/logback-check/archive" \
DB_URL="jdbc:postgresql://localhost:5432/realillust" \
DB_USERNAME="realillust" \
DB_PASSWORD="realillust" \
OAUTH2_GOOGLE_CLIENT_ID="logback-check" \
OAUTH2_GOOGLE_CLIENT_SECRET="logback-check" \
ACCESS_TOKEN_SECRET="access-token-jwt-secret-12345678901234567890-!@#$%^&*()" \
REFRESH_TOKEN_HASH_SECRET="refresh-token-hash-secret-12345678901234567890-!@#$%^&*()" \
rtk ./gradlew bootRun --args='--spring.profiles.active=prod --server.port=0' &
BOOT_PID=$!
sleep 15
kill "$BOOT_PID"
wait "$BOOT_PID" || true
test -f build/tmp/logback-check/current/application.log
test -f build/tmp/logback-check/current/error.log
```

Expected: both `test -f` commands exit with status 0. The app may log database connection failures if PostgreSQL is not running; that is acceptable for this verification because the target is Logback initialization and file creation.

- [ ] **Step 4: Inspect prod log file content**

Run:

```bash
rtk sed -n '1,20p' build/tmp/logback-check/current/application.log
rtk sed -n '1,20p' build/tmp/logback-check/current/error.log
```

Expected: log lines use the production pattern and include `traceId=`, `spanId=`, and `requestId=` fields. `error.log` should contain only ERROR lines if startup produced errors; it may be empty if no ERROR was emitted.

- [ ] **Step 5: Check final git status**

Run:

```bash
rtk git status --short
```

Expected: only intentional source changes are present. Existing unrelated changes such as `deploy/db/postgres/compose.yml` may still appear and must not be included in logging commits.

## Self-Review

- Spec coverage: Tasks cover profile-aware `logback-spring.xml`, local console-only logging, prod console plus application/error rolling files, environment-overridable rolling properties, MDC correlation fields, SQL logging through logger levels, and future stdout-friendly posture.
- Placeholder scan: No placeholders are present; all file paths, snippets, commands, and expected outcomes are explicit.
- Type and name consistency: Appender names, file paths, YAML keys, MDC keys, test class names, and Gradle test selectors are consistent across tasks.
