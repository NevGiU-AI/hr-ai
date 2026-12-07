package com.nevgiu.hrai.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class FlywayMigrationTest {

    // Declare the pgvector image as PostgreSQL-compatible so Testcontainers supplies its normal JDBC lifecycle.
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    @Test
    void createsANewSchemaAndSafelyAdoptsAnExistingSchema() throws Exception {
        Flyway throughConversationScope = flyway(false, "7");
        assertThat(throughConversationScope.migrate().migrationsExecuted).isEqualTo(7);
        assertThat(count("SELECT COUNT(*) FROM app_users")).isEqualTo(0);

        // V8 must preserve the visible text of conversations that already exist in V7's bounded Spring AI memory.
        execute("INSERT INTO app_users (id, email, password_hash, organization_id, enabled) "
                + "VALUES (8990, 'legacy-owner@example.com', 'hash', 'tenant-a', true)");
        execute("INSERT INTO cv_chat_conversations "
                + "(id, organization_id, owner_user_id, version, created_at, updated_at, expires_at) "
                + "VALUES ('00000000-0000-0000-0000-000000000000', 'tenant-a', 8990, 1, "
                + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP + INTERVAL '7 days')");
        execute("INSERT INTO spring_ai_chat_memory "
                + "(conversation_id, content, type, \"timestamp\", sequence_id) VALUES "
                + "('00000000-0000-0000-0000-000000000000', 'Legacy question', 'USER', CURRENT_TIMESTAMP, 1), "
                + "('00000000-0000-0000-0000-000000000000', 'Legacy answer', 'ASSISTANT', CURRENT_TIMESTAMP, 2)");

        Flyway cleanDatabase = flyway(false);
        // V8 restores the timeline, V9/V10 add metadata, and V11 adds the dashboard index.
        assertThat(cleanDatabase.migrate().migrationsExecuted).isEqualTo(4);
        assertThat(count("SELECT COUNT(*) FROM pg_indexes "
                + "WHERE indexname = 'idx_candidate_evaluations_dashboard_current' "
                + "AND indexdef LIKE '%(organization_id, job_id, candidate_id)%' "
                + "AND indexdef LIKE '%WHERE (invalidated_at IS NULL)%'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM cv_chat_messages "
                + "WHERE conversation_id = '00000000-0000-0000-0000-000000000000'")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM cv_chat_messages "
                + "WHERE conversation_id = '00000000-0000-0000-0000-000000000000'"
                + " AND answer_kind IS NULL AND response_language IS NULL"))
                .isEqualTo(2);
        assertThatThrownBy(() -> execute("UPDATE cv_chat_messages SET answer_kind = 'ANSWER' "
                + "WHERE conversation_id = '00000000-0000-0000-0000-000000000000' AND role = 'USER'"))
                .hasMessageContaining("ck_cv_chat_messages_answer_kind");
        execute("UPDATE cv_chat_messages SET answer_kind = 'ANSWER' "
                + "WHERE conversation_id = '00000000-0000-0000-0000-000000000000' AND role = 'ASSISTANT'");
        assertThatThrownBy(() -> execute("UPDATE cv_chat_messages SET response_language = 'fr' "
                + "WHERE conversation_id = '00000000-0000-0000-0000-000000000000' AND role = 'USER'"))
                .hasMessageContaining("ck_cv_chat_messages_response_language");
        execute("UPDATE cv_chat_messages SET response_language = 'fr' "
                + "WHERE conversation_id = '00000000-0000-0000-0000-000000000000' AND role = 'ASSISTANT'");
        execute("DELETE FROM cv_chat_conversations WHERE id = '00000000-0000-0000-0000-000000000000'");
        execute("DELETE FROM app_users WHERE id = 8990");

        assertThat(count("SELECT COUNT(*) FROM information_schema.columns "
                + "WHERE table_name = 'cv_documents' AND column_name = 'storage_key'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM information_schema.tables "
                + "WHERE table_name = 'candidate_metadata_revisions'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM information_schema.columns "
                + "WHERE table_name = 'candidate_evaluations' AND column_name = 'invalidated_at'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM information_schema.tables "
                + "WHERE table_name = 'cv_semantic_chunks'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM pg_extension WHERE extname = 'vector'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM information_schema.tables "
                + "WHERE table_name = 'cv_chat_conversations'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM information_schema.tables "
                + "WHERE table_name = 'spring_ai_chat_memory'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM information_schema.tables "
                + "WHERE table_name IN ('cv_chat_messages', 'cv_chat_message_citations')"))
                .isEqualTo(2);
        // Insert through Spring AI's native content/metadata/embedding contract; generated columns must enforce tenant
        // ownership without requiring the Java adapter to duplicate relational values.
        execute("INSERT INTO candidates (id, organization_id, name) VALUES (9001, 'tenant-a', 'Index Test')");
        execute("""
                INSERT INTO cv_documents
                  (id, organization_id, candidate_id, original_filename, content_type, file_size, sha256,
                   source, status, text_length, imported_at)
                VALUES
                  (9002, 'tenant-a', 9001, 'index.pdf', 'application/pdf', 1,
                   'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
                   'USER_UPLOAD', 'IMPORTED', 10, CURRENT_TIMESTAMP)
                """);
        execute("""
                INSERT INTO cv_semantic_chunks
                  (content, metadata, embedding)
                VALUES
                  ('tenant evidence',
                   '{"organizationId":"tenant-a","candidateId":"9001","documentId":"9002",\
                     "chunkIndex":0,"sourceVersion":"2026-10-28T00:00:00Z"}',
                   CAST(array_fill(0::real, ARRAY[1536]) AS vector))
                """);
        assertThat(count("SELECT COUNT(*) FROM cv_semantic_chunks WHERE organization_id = 'tenant-a'"))
                .isEqualTo(1);
        // Metadata claiming another tenant must fail at the generated composite foreign-key boundary.
        assertThatThrownBy(() -> execute("""
                INSERT INTO cv_semantic_chunks
                  (content, metadata, embedding)
                VALUES
                  ('cross tenant evidence',
                   '{"organizationId":"tenant-b","candidateId":"9001","documentId":"9002",\
                     "chunkIndex":1,"sourceVersion":"2026-10-28T00:00:00Z"}',
                   CAST(array_fill(0::real, ARRAY[1536]) AS vector))
                """))
                .hasMessageContaining("fk_cv_semantic_chunks_candidate_tenant");
        execute("DELETE FROM cv_documents WHERE id = 9002");
        // Candidate/document erasure must remove derived embeddings without a separate provider call.
        assertThat(count("SELECT COUNT(*) FROM cv_semantic_chunks WHERE document_id = 9002")).isZero();

        execute("INSERT INTO app_users (id, email, password_hash, organization_id, enabled) "
                + "VALUES (9100, 'owner@example.com', 'hash', 'tenant-a', true)");
        execute("INSERT INTO cv_chat_conversations "
                + "(id, organization_id, owner_user_id, version, created_at, updated_at, expires_at) "
                + "VALUES ('00000000-0000-0000-0000-000000000001', 'tenant-a', 9100, 0, "
                + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP + INTERVAL '7 days')");
        execute("INSERT INTO cv_chat_conversation_candidates "
                + "(conversation_id, candidate_id, organization_id, display_order) "
                + "VALUES ('00000000-0000-0000-0000-000000000001', 9001, 'tenant-a', 0)");
        execute("INSERT INTO candidates (id, organization_id, name) VALUES (9003, 'tenant-a', 'Other Index Test')");
        execute("INSERT INTO spring_ai_chat_memory "
                + "(conversation_id, content, type, \"timestamp\", sequence_id) "
                + "VALUES ('00000000-0000-0000-0000-000000000001', 'bounded context', 'USER', "
                + "CURRENT_TIMESTAMP, 1)");
        execute("INSERT INTO cv_chat_messages (id, conversation_id, role, content, created_at) "
                + "VALUES (9200, '00000000-0000-0000-0000-000000000001', 'ASSISTANT', "
                + "'grounded answer [CV-9002]', CURRENT_TIMESTAMP)");
        execute("INSERT INTO cv_chat_message_citations "
                + "(message_id, display_order, reference, candidate_id, document_id) "
                + "VALUES (9200, 0, 'CV-9002', 9001, 9002)");
        assertThatThrownBy(() -> execute("INSERT INTO cv_chat_conversation_candidates "
                + "(conversation_id, candidate_id, organization_id, display_order) "
                + "VALUES ('00000000-0000-0000-0000-000000000001', 9003, 'tenant-b', 1)"))
                .hasMessageContaining("fk_cv_chat_conversation_candidates_conversation_tenant");
        execute("DELETE FROM cv_chat_conversations WHERE id = '00000000-0000-0000-0000-000000000001'");
        assertThat(count("SELECT COUNT(*) FROM spring_ai_chat_memory")).isZero();
        assertThat(count("SELECT COUNT(*) FROM cv_chat_messages")).isZero();
        assertThat(count("SELECT COUNT(*) FROM cv_chat_message_citations")).isZero();

        // Simulate adopting an existing schema: forget Flyway's bookkeeping, but keep the schema
        // objects, including the V9/V10 columns and check constraints, in place for replay.
        execute("DROP TABLE flyway_schema_history");
        execute("ALTER TABLE security_audit_events ADD CONSTRAINT security_audit_events_event_type_check "
                + "CHECK (event_type IN ('LOGIN_FAILED'))");
        execute("ALTER TABLE security_audit_events ADD CONSTRAINT security_audit_events_outcome_check "
                + "CHECK (outcome IN ('SUCCESS'))");

        Flyway existingDatabase = flyway(true);
        assertThat(existingDatabase.migrate().migrationsExecuted).isEqualTo(11);
        // Baseline version 0 plus migrations V1–V11 must be recorded after adopting the existing schema.
        assertThat(count("SELECT COUNT(*) FROM flyway_schema_history WHERE success")).isEqualTo(12);
        assertThat(count("SELECT COUNT(*) FROM pg_constraint "
                + "WHERE conrelid = 'security_audit_events'::regclass AND contype = 'c'"))
                .isEqualTo(0);
    }

    private Flyway flyway(boolean baselineOnMigrate) {
        return flyway(baselineOnMigrate, null);
    }

    private Flyway flyway(boolean baselineOnMigrate, String targetVersion) {
        var configuration = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .baselineOnMigrate(baselineOnMigrate)
                .baselineVersion(MigrationVersion.fromVersion("0"));
        if (targetVersion != null) {
            configuration.target(MigrationVersion.fromVersion(targetVersion));
        }
        return configuration.load();
    }

    private void execute(String sql) throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private long count(String sql) throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            result.next();
            return result.getLong(1);
        }
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
