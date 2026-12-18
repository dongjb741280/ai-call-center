CREATE TABLE cc_ai_bot_draft (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    company_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    prompt VARCHAR(2000) NOT NULL,
    greeting VARCHAR(300) NOT NULL,
    revision INTEGER NOT NULL,
    UNIQUE (company_id, name)
);
