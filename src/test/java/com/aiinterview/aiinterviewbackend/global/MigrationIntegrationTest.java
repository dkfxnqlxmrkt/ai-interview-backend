package com.aiinterview.aiinterviewbackend.global;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 계정 테이블 삭제(V12), 기존 문항의 모범 답안 요약 채우기(V14), 관리자 권한이 없는 DB 계정으로 적용하기. 테스트마다 빈 데이터베이스를 새로 만든다. */
@IntegrationTest
class MigrationIntegrationTest {

    private static final String[] INTERVIEW_TABLES = {
        "flyway_schema_history",
        "interview_knowledge",
        "interview_qa_logs",
        "interview_reports",
        "interview_sessions",
        "processed_events",
        "withdrawn_users"
    };

    @Autowired
    PostgreSQLContainer postgres;

    /** 컨테이너의 관리자 계정으로 기본 데이터베이스에 붙는다. */
    @Autowired
    JdbcTemplate admin;

    @Test
    void 계정_테이블만_지우고_면접_기록과_탈퇴_번호는_남긴다() {
        DriverManagerDataSource database = createDatabase(postgres.getUsername());
        JdbcTemplate jdbc = new JdbcTemplate(database);
        migrate(database, "11");
        insertMemberData(jdbc);

        migrate(database, "12");

        assertThat(tables(jdbc)).containsExactly(INTERVIEW_TABLES);
        assertThat(count(jdbc, "interview_sessions")).isEqualTo(1);
        assertThat(count(jdbc, "withdrawn_users")).isEqualTo(1);
    }

    @Test
    void 보내지_못한_탈퇴_소식이_있으면_아무것도_지우지_않고_실패하고_비우면_다시_적용된다() {
        DriverManagerDataSource database = createDatabase(postgres.getUsername());
        JdbcTemplate jdbc = new JdbcTemplate(database);
        migrate(database, "11");
        insertMemberData(jdbc);
        jdbc.update(
                "INSERT INTO user_withdrawn_outbox (event_id, trace_id, user_idx, message) VALUES (?, 'trace', 7, '{}')",
                UUID.randomUUID());

        assertThatThrownBy(() -> migrate(database, "12"))
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("user_withdrawn_outbox에 보내지 못한 탈퇴 소식이 있어");
        assertThat(count(jdbc, "user_withdrawn_outbox")).isEqualTo(1);
        assertThat(count(jdbc, "users")).isEqualTo(1);
        assertThat(count(jdbc, "refresh_tokens")).isEqualTo(1);

        jdbc.update("DELETE FROM user_withdrawn_outbox");
        migrate(database, "12");
        assertThat(tables(jdbc)).containsExactly(INTERVIEW_TABLES);
    }

    @Test
    void 비어_있는_모범_답안_요약만_근거_지식의_요약으로_채운다() {
        DriverManagerDataSource database = createDatabase(postgres.getUsername());
        JdbcTemplate jdbc = new JdbcTemplate(database);
        migrate(database, "13");
        jdbc.update("""
                INSERT INTO interview_knowledge
                    (idx, occupation, experience, question_text, ideal_answer, answer_summary, embedding)
                VALUES (1, 'ICT', 'NEW', '질문', '모범 답안', '지식의 요약', array_fill(0, ARRAY[768])::vector)
                """);
        jdbc.update(
                "INSERT INTO interview_sessions (idx, user_idx, occupation, experience) VALUES (1, 1, 'ICT', 'NEW')");
        jdbc.update("""
                INSERT INTO interview_qa_logs
                    (session_idx, step, question_type, question_text, knowledge_idx, ideal_answer_summary)
                VALUES (1, 1, 'MAIN', '비어 있음', 1, NULL),
                       (1, 2, 'MAIN', '이미 있음', 1, '출제할 때 받은 요약'),
                       (1, 3, 'MAIN', '근거 없음', NULL, NULL),
                       (1, 4, 'MAIN', '지식 행 없음', 999, NULL)
                """);

        migrate(database, "14");

        assertThat(jdbc.queryForList("SELECT ideal_answer_summary FROM interview_qa_logs ORDER BY step", String.class))
                .containsExactly("지식의 요약", "출제할 때 받은 요약", null, null);
    }

    @Test
    void 확장이_미리_있으면_관리자가_아닌_계정으로_처음부터_끝까지_적용된다() {
        String app = "app_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE ROLE " + app + " LOGIN PASSWORD 'app' NOSUPERUSER NOCREATEDB NOCREATEROLE");
        DriverManagerDataSource database = createDatabase(app);
        new JdbcTemplate(database).execute("CREATE EXTENSION vector");
        database.setUsername(app);
        database.setPassword("app");
        JdbcTemplate jdbc = new JdbcTemplate(database);
        assertThat(jdbc.queryForObject("SELECT rolsuper FROM pg_roles WHERE rolname = current_user", Boolean.class))
                .isFalse();

        migrate(database, "latest");

        assertThat(tables(jdbc)).contains(INTERVIEW_TABLES).contains("event_outbox");
        assertThat(jdbc.queryForList(
                        "SELECT DISTINCT tableowner FROM pg_tables WHERE schemaname = 'public'", String.class))
                .containsExactly(app);
    }

    private DriverManagerDataSource createDatabase(String owner) {
        String name = "migration_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE " + name + " OWNER " + owner);
        return new DriverManagerDataSource(
                "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getFirstMappedPort() + "/" + name,
                postgres.getUsername(),
                postgres.getPassword());
    }

    private static void migrate(DriverManagerDataSource database, String target) {
        Flyway.configure()
                .dataSource(database)
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }

    private static void insertMemberData(JdbcTemplate jdbc) {
        jdbc.update("INSERT INTO users (idx, name, email) VALUES (1, '회원', 'member@example.com')");
        jdbc.update("INSERT INTO user_credentials (user_idx, login_id, password) VALUES (1, 'member', 'x')");
        jdbc.update("INSERT INTO refresh_tokens (user_idx, token_hash, remember_me, expires_at, max_expires_at)"
                + " VALUES (1, 'hash', FALSE, NOW(), NOW())");
        jdbc.update("INSERT INTO interview_sessions (user_idx, occupation, experience) VALUES (1, 'ICT', 'NEW')");
        jdbc.update("INSERT INTO withdrawn_users (user_idx) VALUES (2)");
    }

    private static List<String> tables(JdbcTemplate jdbc) {
        return jdbc.queryForList(
                "SELECT tablename FROM pg_tables WHERE schemaname = 'public' ORDER BY tablename", String.class);
    }

    private static int count(JdbcTemplate jdbc, String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
}
