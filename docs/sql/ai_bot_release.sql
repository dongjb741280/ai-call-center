-- Apply once after ai_bot_draft.sql
ALTER TABLE cc_ai_bot_draft ADD release_no INTEGER DEFAULT 0 NOT NULL;

CREATE TABLE cc_ai_bot_release (
    company_id BIGINT NOT NULL,
    bot_id VARCHAR(36) NOT NULL,
    release_no INTEGER NOT NULL,
    revision INTEGER NOT NULL,
    name VARCHAR(80) NOT NULL,
    prompt VARCHAR(2000) NOT NULL,
    greeting VARCHAR(300) NOT NULL,
    published_at BIGINT NOT NULL,
    PRIMARY KEY (company_id, bot_id, release_no)
);
