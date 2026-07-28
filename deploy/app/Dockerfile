# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk AS builder

WORKDIR /workspace

COPY gradlew .
COPY gradle ./gradle
COPY settings.gradle.kts build.gradle.kts ./
COPY src ./src

RUN chmod +x gradlew
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew bootJar --no-daemon

FROM eclipse-temurin:21-jre AS runtime

WORKDIR /app

# OTel 자동 계측 agent(APP-254). 호스트에 두지 않고 이미지에 굽는다 — 이미지 하나로
# 재현되고 agent가 배포 단위에 묶인다. 호스트 파일이면 EC2 상태에 따라 동작이 갈린다.
#
# 버전을 고정하지 않는다. 대신 이미지 태그가 `heymoa-app:local` 고정이라 롤백 개념이
# 없으므로, 어느 날 빌드하면 agent만 조용히 올라간다. 메이저 업이 기동을 깨면 여기에
# 버전을 박는다.
ADD --chmod=644 \
    https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/latest/download/opentelemetry-javaagent.jar \
    /opt/otel/javaagent.jar

COPY --from=builder \
    /workspace/build/libs/heymoa-server-0.0.1-SNAPSHOT.jar \
    /app/app.jar

# `-javaagent`를 JAVA_OPTS가 아니라 여기에 박는다. JAVA_OPTS로 넘기면 누군가 그 변수를
# 덮어쓰는 순간 계측이 조용히 사라지고, 관측이 멈춘 것을 관측할 방법이 없다.
ENTRYPOINT ["sh", "-c", "exec java -javaagent:/opt/otel/javaagent.jar ${JAVA_OPTS} -jar /app/app.jar"]
