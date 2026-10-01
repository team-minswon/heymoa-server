package com.heymoa.support

import org.testcontainers.containers.GenericContainer
import org.testcontainers.lifecycle.Startables
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * 두 컨테이너를 여기서 한 번에 병렬 기동한다. 각 initializer 가 따로 start() 하면 직렬이 되고,
 * 어느 쪽이 먼저 클래스 로딩되느냐에 순서가 숨는다. 컨텍스트 캐시 키는 initializer 클래스 목록이라 영향이 없다.
 */
object TestContainers {
    const val REDIS_PORT = 6379

    val POSTGRES = PostgreSQLContainer("postgres:18.4")
        // 테스트 DB 는 버리는 데이터라 내구성이 필요 없다. fsync 대기가 TRUNCATE·커밋마다 쌓인다.
        .withCommand(
            "postgres",
            "-c",
            "fsync=off",
            "-c",
            "synchronous_commit=off",
            "-c",
            "full_page_writes=off",
        )
        // 18+ 이미지는 PGDATA 가 /var/lib/postgresql/18/docker 이고 VOLUME 이 부모(/var/lib/postgresql)라서 부모를 잡아야 한다.
        .withTmpFs(mapOf("/var/lib/postgresql" to "rw"))

    val VALKEY = GenericContainer("valkey/valkey:9.1").withExposedPorts(REDIS_PORT)

    init {
        Startables.deepStart(POSTGRES, VALKEY).join()
    }
}
