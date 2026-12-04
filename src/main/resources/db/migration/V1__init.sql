CREATE EXTENSION IF NOT EXISTS vector;

-- 1. 회원 및 통합 인증
CREATE TABLE users (
                       idx          BIGSERIAL PRIMARY KEY,
                       name         VARCHAR(100) NOT NULL,
                       email        VARCHAR(255) NOT NULL UNIQUE,
                       phone_number VARCHAR(20) UNIQUE,
                       birth_date   DATE,
                       gender       VARCHAR(10),
                       role         VARCHAR(20) NOT NULL DEFAULT 'ROLE_USER',
                       created_at   TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE TABLE user_credentials (
                                  idx        BIGSERIAL PRIMARY KEY,
                                  user_idx   BIGINT NOT NULL REFERENCES users(idx) ON DELETE CASCADE,
                                  login_id   VARCHAR(50) NOT NULL UNIQUE,
                                  password   VARCHAR(255) NOT NULL,
                                  updated_at TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE TABLE oauth2_providers (
                                  idx        SERIAL PRIMARY KEY,
                                  name       VARCHAR(50) NOT NULL UNIQUE,
                                  activation BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE user_oauth_connections (
                                        idx            BIGSERIAL PRIMARY KEY,
                                        user_idx       BIGINT NOT NULL REFERENCES users(idx) ON DELETE CASCADE,
                                        provider_idx   INT NOT NULL REFERENCES oauth2_providers(idx),
                                        oauth2_user_id VARCHAR(255) NOT NULL,
                                        created_at     TIMESTAMP NOT NULL DEFAULT NOW(),
                                        CONSTRAINT uq_user_provider UNIQUE (user_idx, provider_idx)
);

INSERT INTO oauth2_providers (name, activation)
VALUES ('GOOGLE', TRUE)
    ON CONFLICT (name) DO NOTHING;

-- 2. 면접 세션, 문답 로그, 종합 리포트
CREATE TABLE interview_sessions (
                                    idx          BIGSERIAL PRIMARY KEY,
                                    user_idx     BIGINT NOT NULL REFERENCES users(idx) ON DELETE CASCADE,
                                    occupation   VARCHAR(50) NOT NULL,
                                    experience   VARCHAR(20) NOT NULL, -- NEW, EXPERIENCED
                                    status       VARCHAR(20) NOT NULL DEFAULT 'IN_PROGRESS', -- IN_PROGRESS, ANALYZING, COMPLETED, FAILED
                                    created_at   TIMESTAMP NOT NULL DEFAULT NOW(),
                                    completed_at TIMESTAMP
);

CREATE TABLE interview_qa_logs (
                                   idx                 BIGSERIAL PRIMARY KEY,
                                   session_idx         BIGINT NOT NULL REFERENCES interview_sessions(idx) ON DELETE CASCADE,
                                   step                INT NOT NULL,
                                   question_type       VARCHAR(20) NOT NULL, -- MAIN, FOLLOW_UP
                                   question_text       TEXT NOT NULL,
                                   question_word_count INT NOT NULL DEFAULT 0,
                                   question_emotions   JSONB,
                                   question_intents    JSONB,
                                   answer_text         TEXT,
                                   answer_word_count   INT NOT NULL DEFAULT 0,
                                   answer_time_sec     INT NOT NULL DEFAULT 0,
                                   answer_emotions     JSONB,
                                   answer_intents      JSONB,
                                   answer_summary      TEXT,
                                   ai_feedback         TEXT,
                                   score               DECIMAL(5, 2),
                                   analysis_status     VARCHAR(20) NOT NULL DEFAULT 'PENDING', -- PENDING, ANALYZING, COMPLETED, FAILED
                                   created_at          TIMESTAMP NOT NULL DEFAULT NOW(),
                                   CONSTRAINT uq_session_step UNIQUE (session_idx, step)
);

CREATE TABLE interview_reports (
                                   idx              BIGSERIAL PRIMARY KEY,
                                   session_idx      BIGINT NOT NULL UNIQUE REFERENCES interview_sessions(idx) ON DELETE CASCADE,
                                   total_score      DECIMAL(5, 2),
                                   overall_feedback TEXT NOT NULL,
                                   strengths        JSONB,
                                   weaknesses       JSONB,
                                   created_at       TIMESTAMP NOT NULL DEFAULT NOW()
);

-- 3. RAG 지식 베이스 (pgvector)
CREATE TABLE interview_knowledge (
                                     idx             BIGSERIAL PRIMARY KEY,
                                     occupation      VARCHAR(50) NOT NULL,
                                     experience      VARCHAR(20) NOT NULL,
                                     intent_category VARCHAR(50),
                                     question_text   TEXT NOT NULL,
                                     ideal_answer    TEXT NOT NULL,
                                     answer_summary  TEXT,
                                     embedding       vector(768) NOT NULL
);

CREATE INDEX idx_knowledge_occ_exp ON interview_knowledge (occupation, experience);
CREATE INDEX idx_knowledge_embedding_hnsw ON interview_knowledge USING hnsw (embedding vector_cosine_ops);

-- 4. Kafka Consumer 멱등성 보장
CREATE TABLE processed_events (
                                  event_id       UUID NOT NULL,
                                  consumer_group VARCHAR(100) NOT NULL,
                                  processed_at   TIMESTAMP NOT NULL DEFAULT NOW(),
                                  PRIMARY KEY (event_id, consumer_group)
);