-- 用户名经应用统一转小写。二进制排序规则使不同重音字符仍能区分。
CREATE TABLE IF NOT EXISTS users (
    username VARCHAR(64) PRIMARY KEY COMMENT '登录用户名，统一转为小写后保存，也是账号的唯一标识',
    password_hash VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '登录密码的 BCrypt 哈希值'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- 已分配的键在删除后保留，以拒绝离线页面重发的创建请求。
CREATE TABLE IF NOT EXISTS trip_ids (
    owner_id VARCHAR(64) NOT NULL COMMENT '标识所属账号，关联 users.username',
    trip_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '已分配的行程标识，删除行程后仍保留以拒绝旧请求',
    PRIMARY KEY (owner_id, trip_id),
    CONSTRAINT fk_trip_ids_owner FOREIGN KEY (owner_id) REFERENCES users(username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS trips (
    owner_id VARCHAR(64) NOT NULL COMMENT '行程所属账号，与 trip_id 共同关联 trip_ids',
    trip_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '行程标识，在同一账号下唯一',
    payload MEDIUMTEXT NOT NULL COMMENT '完整行程草稿的 JSON 文本，含旅行参数及每日安排',
    version BIGINT NOT NULL COMMENT '行程版本号，从 1 开始，更新时递增以拒绝过期编辑',
    created_at DATETIME(3) NOT NULL COMMENT '行程创建时间，北京时间（Asia/Shanghai），毫秒精度',
    PRIMARY KEY (owner_id, trip_id),
    KEY ix_trips_owner_created (owner_id, created_at, trip_id),
    CONSTRAINT fk_trips_allocated_id FOREIGN KEY (owner_id, trip_id) REFERENCES trip_ids(owner_id, trip_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS trip_preparations (
    owner_id VARCHAR(64) NOT NULL COMMENT '准备事项所属账号，与 trip_id 共同关联 trips',
    trip_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '关联行程标识，删除行程时随行程清理',
    kind VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '事项类型：checklist 出发清单、budget-expense 额外费用、budget-category 活动费用分类',
    item_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '准备事项标识，在同一行程及类型内唯一',
    payload MEDIUMTEXT NOT NULL COMMENT '准备事项的 JSON 值，内容随事项类型而定',
    PRIMARY KEY (owner_id, trip_id, kind, item_id),
    CONSTRAINT fk_preparations_trip FOREIGN KEY (owner_id, trip_id) REFERENCES trips(owner_id, trip_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS conversations (
    id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY COMMENT '服务端生成的对话唯一标识',
    owner_id VARCHAR(64) NOT NULL COMMENT '对话所属账号，关联 users.username',
    title VARCHAR(160) NOT NULL COMMENT '历史列表显示的标题，首次提问后取问题首行摘要',
    created_at DATETIME(3) NOT NULL COMMENT '对话创建时间，北京时间（Asia/Shanghai），毫秒精度',
    updated_at DATETIME(3) NOT NULL COMMENT '最近发起问答的北京时间（Asia/Shanghai），空对话使用创建时间，毫秒精度',
    KEY ix_conversations_owner (owner_id, updated_at, id),
    CONSTRAINT fk_conversations_owner FOREIGN KEY (owner_id) REFERENCES users(username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS conversation_turns (
    id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY COMMENT '服务端生成的问答回合唯一标识',
    conversation_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '回合所属对话，关联 conversations.id',
    question MEDIUMTEXT NOT NULL COMMENT '该回合的用户提问正文',
    answer MEDIUMTEXT NOT NULL COMMENT '已完成的助手回复正文，生成中、失败或中断时为空字符串',
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '回合状态：pending 生成中、completed 已完成、failed 失败或中断',
    created_at DATETIME(3) NOT NULL COMMENT '问答回合的发起时间，北京时间（Asia/Shanghai），毫秒精度',
    KEY ix_turns_conversation (conversation_id, created_at),
    CONSTRAINT fk_turns_conversation FOREIGN KEY (conversation_id) REFERENCES conversations(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
