CREATE TABLE IF NOT EXISTS users (
    username VARCHAR(64) PRIMARY KEY,
    password_hash VARCHAR(100) NOT NULL
);

-- 已分配的键在删除后保留，以拒绝离线页面重发的创建请求。
CREATE TABLE IF NOT EXISTS trip_ids (
    owner_id VARCHAR(64) NOT NULL REFERENCES users(username),
    trip_id VARCHAR(100) NOT NULL,
    PRIMARY KEY (owner_id, trip_id)
);
CREATE TABLE IF NOT EXISTS trips (
    owner_id VARCHAR(64) NOT NULL,
    trip_id VARCHAR(100) NOT NULL,
    payload CLOB NOT NULL,
    version BIGINT NOT NULL,
    created_at TIMESTAMP(3) NOT NULL,
    PRIMARY KEY (owner_id, trip_id),
    FOREIGN KEY (owner_id, trip_id) REFERENCES trip_ids(owner_id, trip_id)
);
CREATE TABLE IF NOT EXISTS trip_preparations (
    owner_id VARCHAR(64) NOT NULL,
    trip_id VARCHAR(100) NOT NULL,
    kind VARCHAR(32) NOT NULL,
    item_id VARCHAR(100) NOT NULL,
    payload CLOB NOT NULL,
    PRIMARY KEY (owner_id, trip_id, kind, item_id),
    FOREIGN KEY (owner_id, trip_id) REFERENCES trips(owner_id, trip_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS conversations (
    id VARCHAR(36) PRIMARY KEY,
    owner_id VARCHAR(64) NOT NULL REFERENCES users(username),
    title VARCHAR(160) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL,
    updated_at TIMESTAMP(3) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_conversations_owner ON conversations(owner_id, updated_at);
CREATE TABLE IF NOT EXISTS conversation_turns (
    id VARCHAR(36) PRIMARY KEY,
    conversation_id VARCHAR(36) NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    question CLOB NOT NULL,
    answer CLOB NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_turns_conversation ON conversation_turns(conversation_id, created_at);
