package com.heymoa.config

import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class IndexCoverageIT(private val jdbcTemplate: JdbcTemplate) : AbstractIntegrationTest() {
    @Test
    fun `노트 삭제로 지워지는 표를 가리키는 FK 는 전부 선두 열 인덱스가 있다`() {
        val uncovered = jdbcTemplate.queryForList(
            """
            with recursive doomed(rel) as (
                select 'notes'::regclass
                union
                select c.conrelid::regclass from pg_constraint c join doomed d on c.confrelid = d.rel
                where c.contype = 'f' and c.confdeltype = 'c'
            )
            select c.conname || ' (' || c.conrelid::regclass || '.' ||
                   (select string_agg(a.attname, ',') from pg_attribute a
                    where a.attrelid = c.conrelid and a.attnum = any (c.conkey)) || ')'
            from pg_constraint c
            where c.contype = 'f' and c.confrelid in (select rel from doomed)
              and not exists (
                  select 1 from pg_index i
                  where i.indrelid = c.conrelid and i.indisvalid and i.indpred is null
                    and cardinality(c.conkey) <= i.indnkeyatts
                    and (select array_agg(k order by k)
                         from unnest((i.indkey::int2[])[0:cardinality(c.conkey) - 1]) k)
                      = (select array_agg(k order by k) from unnest(c.conkey) k)
              )
            order by 1
            """.trimIndent(),
            String::class.java,
        )

        assertThat(uncovered).describedAs("선두 열 인덱스가 없는 FK").isEmpty()
    }

    @Test
    fun `다른 인덱스의 접두사와 같은 일반 인덱스가 없다`() {
        val redundant = jdbcTemplate.queryForList(
            """
            select a.indexrelid::regclass || ' ⊂ ' || b.indexrelid::regclass
            from pg_index a
            join pg_index b on b.indrelid = a.indrelid and b.indexrelid <> a.indexrelid
            join pg_class ca on ca.oid = a.indexrelid
            join pg_am am on am.oid = ca.relam and am.amname = 'btree'
            where not a.indisunique and a.indpred is null and a.indexprs is null
              and b.indpred is null and b.indexprs is null
              and cardinality(a.indkey::int2[]) <= cardinality(b.indkey::int2[])
              and (a.indkey::int2[])[0:cardinality(a.indkey::int2[]) - 1]
                = (b.indkey::int2[])[0:cardinality(a.indkey::int2[]) - 1]
              and (cardinality(a.indkey::int2[]) < cardinality(b.indkey::int2[])
                   or b.indisunique or a.indexrelid > b.indexrelid)
            order by 1
            """.trimIndent(),
            String::class.java,
        )

        assertThat(redundant).describedAs("다른 인덱스에 덮이는 인덱스").isEmpty()
    }

    @Test
    fun `워치독이 없어진 부분 인덱스는 없다`() {
        val present = jdbcTemplate.queryForList(
            "select indexname from pg_indexes where indexname in ('ix_agent_chat_turns_stale', 'idx_analysis_jobs_watchdog')",
            String::class.java,
        )

        assertThat(present).isEmpty()
    }
}
