-- ===================================================
-- Lili 知识库平台 — 数据库初始化脚本（PostgreSQL）
-- ===================================================
-- 本脚本包含：
--   1) 业务表结构（向量数据独立存放于 Milvus，本库不含向量列）
--   2) 全部表结构定义（DDL，含索引与中文注释）
--   3) 初始化数据（默认管理员账号）
--
-- 适用：全新数据库，也可用于已有数据库（全部 DDL 幂等，可重复执行）。
--   本文件已合并历史上 Lili-backend/sql/ 下的增量迁移逻辑
--   （users.failed_login_attempts / locked_until、groups.is_public、内置公共文档区），
--   无需再单独执行任何 migrate_*.sql。统一由本文件一次性初始化。
--
-- 执行示例：
--   createdb -U postgres lilidb
--   psql -h localhost -p 5432 -U postgres -d lilidb -f sql/schema.sql
--
-- 说明：
--   * 所有表使用 IF NOT EXISTS，可重复执行而不报错。
--   * 向量存储由 Milvus 承担（collection: lili_document_chunks），本脚本不含任何向量 DDL。
--   * 默认管理员：用户名 Lili，口令由 docker/.env 的 LILI_RAG_DEV_ADMIN_PASSWORD 注入并预置 BCrypt 哈希（与 DevAdminInitializer 一致）；首次登录后请立即修改。
-- ===================================================

-- 用户表
CREATE TABLE IF NOT EXISTS users (
    id                  BIGSERIAL       PRIMARY KEY,
    user_code           VARCHAR(64)     NOT NULL,
    username            VARCHAR(64)     NOT NULL,
    email               VARCHAR(128)    NOT NULL,
    display_name        VARCHAR(128)    NOT NULL,
    avatar              VARCHAR(512),
    phone               VARCHAR(32),
    bio                 VARCHAR(512),
    password_hash       VARCHAR(256)    NOT NULL,
    system_role         VARCHAR(16)     NOT NULL DEFAULT 'USER',
    status              VARCHAR(16)     NOT NULL DEFAULT 'ACTIVE',
    must_change_password BOOLEAN        NOT NULL DEFAULT FALSE,
    failed_login_attempts INT           NOT NULL DEFAULT 0,
    locked_until        TIMESTAMP,
    last_login_at       TIMESTAMP,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT uq_users_username UNIQUE (username),
    CONSTRAINT uq_users_email    UNIQUE (email)
);

COMMENT ON TABLE  users                    IS '用户表';
COMMENT ON COLUMN users.id                 IS '主键';
COMMENT ON COLUMN users.user_code          IS '用户编码，前端展示用，不可修改';
COMMENT ON COLUMN users.username           IS '登录用户名，唯一';
COMMENT ON COLUMN users.email              IS '邮箱，唯一';
COMMENT ON COLUMN users.display_name       IS '显示名称 / 昵称';
COMMENT ON COLUMN users.avatar             IS '头像 URL';
COMMENT ON COLUMN users.phone              IS '手机号';
COMMENT ON COLUMN users.bio                IS '个人简介';
COMMENT ON COLUMN users.password_hash      IS 'BCrypt 密码哈希';
COMMENT ON COLUMN users.system_role        IS '系统角色：ADMIN | USER';
COMMENT ON COLUMN users.status             IS '账号状态：ACTIVE | DISABLED';
COMMENT ON COLUMN users.must_change_password IS '是否强制修改密码';
COMMENT ON COLUMN users.failed_login_attempts IS '连续登录失败次数，达到阈值后触发锁定';
COMMENT ON COLUMN users.locked_until IS '账号锁定截止时间，NULL 表示未锁定';
COMMENT ON COLUMN users.last_login_at      IS '最后登录时间';
COMMENT ON COLUMN users.created_at         IS '创建时间';
COMMENT ON COLUMN users.updated_at         IS '更新时间';


-- Refresh Token 表
CREATE TABLE IF NOT EXISTS user_refresh_tokens (
    id              BIGSERIAL       PRIMARY KEY,
    user_id         BIGINT          NOT NULL,
    token_id        VARCHAR(64)     NOT NULL,
    token_hash      VARCHAR(256)    NOT NULL,
    expires_at      TIMESTAMP       NOT NULL,
    revoked_at      TIMESTAMP,
    created_at      TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_refresh_token_user FOREIGN KEY (user_id) REFERENCES users (id)
);

COMMENT ON TABLE  user_refresh_tokens               IS '用户 Refresh Token 表';
COMMENT ON COLUMN user_refresh_tokens.id             IS '主键';
COMMENT ON COLUMN user_refresh_tokens.user_id        IS '关联的用户 ID';
COMMENT ON COLUMN user_refresh_tokens.token_id       IS 'token 唯一标识（UUID 去横线）';
COMMENT ON COLUMN user_refresh_tokens.token_hash     IS 'BCrypt 哈希后的 token';
COMMENT ON COLUMN user_refresh_tokens.expires_at     IS '过期时间';
COMMENT ON COLUMN user_refresh_tokens.revoked_at     IS '吊销时间，null 表示未吊销';
COMMENT ON COLUMN user_refresh_tokens.created_at     IS '创建时间';

-- 索引：按 token_id 查找 token
CREATE INDEX IF NOT EXISTS idx_refresh_token_token_id
    ON user_refresh_tokens (token_id);

-- 索引：查询用户的有效 token（吊销未过期）
CREATE INDEX IF NOT EXISTS idx_refresh_token_user_active
    ON user_refresh_tokens (user_id, revoked_at, expires_at);


-- ===================================================
-- 群组与成员管理
-- ===================================================

-- 群组表
CREATE TABLE IF NOT EXISTS groups (
    id              BIGSERIAL       PRIMARY KEY,
    group_code      VARCHAR(64)     NOT NULL,
    group_name      VARCHAR(128)    NOT NULL,
    description     TEXT            NOT NULL DEFAULT '',
    owner_user_id   BIGINT          NOT NULL,
    is_public       BOOLEAN         NOT NULL DEFAULT FALSE,
    status          VARCHAR(16)     NOT NULL DEFAULT 'ACTIVE',
    created_at      TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at      TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT uq_groups_group_code UNIQUE (group_code),
    CONSTRAINT fk_groups_owner FOREIGN KEY (owner_user_id) REFERENCES users (id)
);

COMMENT ON TABLE  groups                IS '群组表（知识库）';
COMMENT ON COLUMN groups.id             IS '主键';
COMMENT ON COLUMN groups.group_code     IS '群组编码，唯一，前端展示用';
COMMENT ON COLUMN groups.group_name     IS '群组名称';
COMMENT ON COLUMN groups.description    IS '群组描述';
COMMENT ON COLUMN groups.owner_user_id  IS '群组创建者（所有者）用户 ID';
COMMENT ON COLUMN groups.is_public      IS '是否公开文档区：公开区所有用户可读，仅群主/管理员可上传';
COMMENT ON COLUMN groups.status         IS '群组状态：ACTIVE | ARCHIVED';
COMMENT ON COLUMN groups.created_at     IS '创建时间';
COMMENT ON COLUMN groups.updated_at     IS '更新时间';

-- 索引：按所有者查询
CREATE INDEX IF NOT EXISTS idx_groups_owner ON groups (owner_user_id);


-- 群组成员表
CREATE TABLE IF NOT EXISTS group_memberships (
    id          BIGSERIAL       PRIMARY KEY,
    group_id    BIGINT          NOT NULL,
    user_id     BIGINT          NOT NULL,
    role        VARCHAR(16)     NOT NULL DEFAULT 'MEMBER',
    created_at  TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at  TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_membership_group FOREIGN KEY (group_id) REFERENCES groups (id),
    CONSTRAINT fk_membership_user  FOREIGN KEY (user_id)  REFERENCES users (id),
    CONSTRAINT uq_membership_group_user UNIQUE (group_id, user_id)
);

COMMENT ON TABLE  group_memberships             IS '群组成员关系表';
COMMENT ON COLUMN group_memberships.id          IS '主键';
COMMENT ON COLUMN group_memberships.group_id    IS '群组 ID';
COMMENT ON COLUMN group_memberships.user_id     IS '用户 ID';
COMMENT ON COLUMN group_memberships.role        IS '群组内角色：OWNER | ADMIN | MEMBER';
COMMENT ON COLUMN group_memberships.created_at  IS '加入时间';
COMMENT ON COLUMN group_memberships.updated_at  IS '更新时间';

-- 索引：按用户查询所属群组
CREATE INDEX IF NOT EXISTS idx_membership_user ON group_memberships (user_id);
-- 索引：按群组+角色查询（文档可读性判断用到）
CREATE INDEX IF NOT EXISTS idx_membership_group_role ON group_memberships (group_id, role);


-- 群组邀请表
CREATE TABLE IF NOT EXISTS group_invitations (
    id              BIGSERIAL       PRIMARY KEY,
    group_id        BIGINT          NOT NULL,
    inviter_user_id BIGINT          NOT NULL,
    invitee_user_id BIGINT          NOT NULL,
    role            VARCHAR(16)     NOT NULL DEFAULT 'MEMBER',
    status          VARCHAR(16)     NOT NULL DEFAULT 'PENDING',
    decided_at      TIMESTAMP,
    created_at      TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at      TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_invitation_group   FOREIGN KEY (group_id)        REFERENCES groups (id),
    CONSTRAINT fk_invitation_inviter FOREIGN KEY (inviter_user_id) REFERENCES users (id),
    CONSTRAINT fk_invitation_invitee FOREIGN KEY (invitee_user_id) REFERENCES users (id)
);

COMMENT ON TABLE  group_invitations                 IS '群组邀请表';
COMMENT ON COLUMN group_invitations.id              IS '主键';
COMMENT ON COLUMN group_invitations.group_id        IS '群组 ID';
COMMENT ON COLUMN group_invitations.inviter_user_id IS '邀请人用户 ID';
COMMENT ON COLUMN group_invitations.invitee_user_id IS '被邀请人用户 ID';
COMMENT ON COLUMN group_invitations.role            IS '邀请时指定的群组内角色：OWNER | ADMIN | MEMBER（接受邀请后生效）';
COMMENT ON COLUMN group_invitations.status          IS '邀请状态：PENDING | ACCEPTED | REFUSED | CANCELLED';
COMMENT ON COLUMN group_invitations.decided_at      IS '决定时间（接受/拒绝时设置）';
COMMENT ON COLUMN group_invitations.created_at      IS '创建时间';
COMMENT ON COLUMN group_invitations.updated_at      IS '更新时间';

-- 索引：查询用户收到的待处理邀请
CREATE INDEX IF NOT EXISTS idx_invitation_invitee_status
    ON group_invitations (invitee_user_id, status);


-- 群组加入申请表
CREATE TABLE IF NOT EXISTS group_join_requests (
    id                  BIGSERIAL       PRIMARY KEY,
    group_id            BIGINT          NOT NULL,
    applicant_user_id   BIGINT          NOT NULL,
    status              VARCHAR(16)     NOT NULL DEFAULT 'PENDING',
    decided_by_user_id  BIGINT,
    decided_at          TIMESTAMP,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_join_request_group     FOREIGN KEY (group_id)           REFERENCES groups (id),
    CONSTRAINT fk_join_request_applicant FOREIGN KEY (applicant_user_id)   REFERENCES users (id),
    CONSTRAINT fk_join_request_decider   FOREIGN KEY (decided_by_user_id) REFERENCES users (id)
);

COMMENT ON TABLE  group_join_requests                    IS '群组加入申请表';
COMMENT ON COLUMN group_join_requests.id                 IS '主键';
COMMENT ON COLUMN group_join_requests.group_id           IS '群组 ID';
COMMENT ON COLUMN group_join_requests.applicant_user_id  IS '申请人用户 ID';
COMMENT ON COLUMN group_join_requests.status             IS '申请状态：PENDING | APPROVED | REJECTED | CANCELLED';
COMMENT ON COLUMN group_join_requests.decided_by_user_id IS '审批人用户 ID';
COMMENT ON COLUMN group_join_requests.decided_at         IS '审批时间';
COMMENT ON COLUMN group_join_requests.created_at         IS '创建时间';
COMMENT ON COLUMN group_join_requests.updated_at         IS '更新时间';

-- 索引：查询某群组的待处理申请
CREATE INDEX IF NOT EXISTS idx_join_request_group_status
    ON group_join_requests (group_id, status);
-- 索引：查询某用户发起的申请
CREATE INDEX IF NOT EXISTS idx_join_request_applicant
    ON group_join_requests (applicant_user_id);


-- ===================================================
-- 文档管理
-- ===================================================

-- 文档表
CREATE TABLE IF NOT EXISTS documents (
    id                  BIGSERIAL       PRIMARY KEY,
    group_id            BIGINT          NOT NULL,
    uploader_user_id    BIGINT          NOT NULL,
    file_name           VARCHAR(512)    NOT NULL,
    file_ext            VARCHAR(32)     NOT NULL DEFAULT '',
    content_type        VARCHAR(128)    NOT NULL DEFAULT '',
    file_size           BIGINT          NOT NULL DEFAULT 0,
    file_hash           VARCHAR(128)    NOT NULL,
    storage_bucket      VARCHAR(128)    NOT NULL DEFAULT '',
    storage_object_key  VARCHAR(512)    NOT NULL DEFAULT '',
    status              VARCHAR(16)     NOT NULL DEFAULT 'UPLOADED',
    deleted             BOOLEAN         NOT NULL DEFAULT FALSE,
    failure_reason      TEXT,
    preview_text        TEXT,
    uploaded_at         TIMESTAMP,
    processed_at        TIMESTAMP,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_document_group    FOREIGN KEY (group_id)         REFERENCES groups (id),
    CONSTRAINT fk_document_uploader FOREIGN KEY (uploader_user_id) REFERENCES users (id)
);

COMMENT ON TABLE  documents                    IS '文档表';
COMMENT ON COLUMN documents.id                 IS '主键';
COMMENT ON COLUMN documents.group_id           IS '所属群组 ID';
COMMENT ON COLUMN documents.uploader_user_id   IS '上传者用户 ID';
COMMENT ON COLUMN documents.file_name          IS '原始文件名';
COMMENT ON COLUMN documents.file_ext           IS '文件扩展名（不含点）';
COMMENT ON COLUMN documents.content_type       IS 'MIME 类型';
COMMENT ON COLUMN documents.file_size          IS '文件大小（字节）';
COMMENT ON COLUMN documents.file_hash          IS '文件 SHA-256 哈希';
COMMENT ON COLUMN documents.storage_bucket     IS '对象存储 Bucket 名称';
COMMENT ON COLUMN documents.storage_object_key IS '对象存储 Object Key';
COMMENT ON COLUMN documents.status             IS '处理状态：UPLOADED | PROCESSING | READY | FAILED';
COMMENT ON COLUMN documents.deleted            IS '逻辑删除标记';
COMMENT ON COLUMN documents.failure_reason     IS '处理失败原因';
COMMENT ON COLUMN documents.preview_text       IS '文档预览文本（前若干字符）';
COMMENT ON COLUMN documents.uploaded_at        IS '上传完成时间';
COMMENT ON COLUMN documents.processed_at       IS '处理完成时间';
COMMENT ON COLUMN documents.created_at         IS '创建时间';
COMMENT ON COLUMN documents.updated_at         IS '更新时间';

-- 索引：按群组+删除状态查询文档列表
CREATE INDEX IF NOT EXISTS idx_documents_group_deleted
    ON documents (group_id, deleted);
-- 索引：按群组+文件哈希查重（防止重复上传）
CREATE INDEX IF NOT EXISTS idx_documents_group_hash
    ON documents (group_id, file_hash) WHERE status = 'READY' AND deleted = FALSE;
-- 索引：按状态查询（处理中、失败等）
CREATE INDEX IF NOT EXISTS idx_documents_status
    ON documents (status, deleted);
-- 索引：按上传者查询
CREATE INDEX IF NOT EXISTS idx_documents_uploader
    ON documents (uploader_user_id);

-- 文档用户权限表（文档级 ACL：控制哪些用户可查看/管理文档）
CREATE TABLE IF NOT EXISTS document_permissions (
    id           BIGSERIAL       PRIMARY KEY,
    document_id  BIGINT          NOT NULL,
    user_id      BIGINT          NOT NULL,
    permission   VARCHAR(16)     NOT NULL,
    granted_by   BIGINT          NOT NULL,
    created_at   TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_doc_perm_document FOREIGN KEY (document_id) REFERENCES documents (id) ON DELETE CASCADE,
    CONSTRAINT fk_doc_perm_user     FOREIGN KEY (user_id)     REFERENCES users (id),
    CONSTRAINT fk_doc_perm_granter  FOREIGN KEY (granted_by)  REFERENCES users (id),
    CONSTRAINT uq_doc_perm_doc_user UNIQUE (document_id, user_id)
);

COMMENT ON TABLE  document_permissions              IS '文档用户权限表（文档级 ACL）';
COMMENT ON COLUMN document_permissions.id           IS '主键';
COMMENT ON COLUMN document_permissions.document_id  IS '文档 ID';
COMMENT ON COLUMN document_permissions.user_id      IS '被授权用户 ID';
COMMENT ON COLUMN document_permissions.permission   IS '权限级别：VIEW（查看）/ MANAGE（管理）';
COMMENT ON COLUMN document_permissions.granted_by   IS '授权人用户 ID';
COMMENT ON COLUMN document_permissions.created_at   IS '授权时间';

CREATE INDEX IF NOT EXISTS idx_doc_perm_user ON document_permissions (user_id);
CREATE INDEX IF NOT EXISTS idx_doc_perm_doc  ON document_permissions (document_id);

-- 文档评论表（支持对文档发表评论与回复）
-- 群组聊天室表：每个群组自动创建一个聊天室（一对一）
CREATE TABLE IF NOT EXISTS chat_rooms (
    id           BIGSERIAL       PRIMARY KEY,
    group_id     BIGINT          NOT NULL,
    name         VARCHAR(128)    NOT NULL,
    bot_enabled  BOOLEAN         NOT NULL DEFAULT TRUE,
    created_at   TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at   TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT uq_chat_rooms_group UNIQUE (group_id),
    CONSTRAINT fk_chat_rooms_group FOREIGN KEY (group_id) REFERENCES groups (id) ON DELETE CASCADE
);

COMMENT ON TABLE  chat_rooms               IS '群组聊天室表，每个群组建立后自动创建一个聊天室（一对一）';
COMMENT ON COLUMN chat_rooms.id            IS '主键';
COMMENT ON COLUMN chat_rooms.group_id      IS '关联群组 ID';
COMMENT ON COLUMN chat_rooms.name          IS '聊天室名称，默认同群组名';
COMMENT ON COLUMN chat_rooms.bot_enabled   IS '是否启用 AI 机器人（厘里）';
COMMENT ON COLUMN chat_rooms.created_at    IS '创建时间';
COMMENT ON COLUMN chat_rooms.updated_at    IS '更新时间';

-- 聊天室消息表
CREATE TABLE IF NOT EXISTS chat_messages (
    id                BIGSERIAL       PRIMARY KEY,
    group_id          BIGINT          NOT NULL,
    sender_type       VARCHAR(16)     NOT NULL,
    sender_user_id    BIGINT,
    sender_code       VARCHAR(64),
    sender_name       VARCHAR(128)    NOT NULL,
    content           TEXT            NOT NULL,
    image_urls        TEXT,
    quoted_message_id BIGINT,
    quoted_content    TEXT,
    quoted_sender_name VARCHAR(128),
    deleted           BOOLEAN         NOT NULL DEFAULT FALSE,
    created_at        TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at        TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_chat_message_group  FOREIGN KEY (group_id)        REFERENCES groups (id) ON DELETE CASCADE,
    CONSTRAINT fk_chat_message_quoted FOREIGN KEY (quoted_message_id) REFERENCES chat_messages (id)
);

COMMENT ON TABLE  chat_messages                IS '群组聊天室消息表';
COMMENT ON COLUMN chat_messages.id             IS '主键';
COMMENT ON COLUMN chat_messages.group_id       IS '关联群组/聊天室 ID';
COMMENT ON COLUMN chat_messages.sender_type    IS '发送者类型：USER（成员）| BOT（AI 机器人厘里）';
COMMENT ON COLUMN chat_messages.sender_user_id IS '发送者用户 ID，机器人为 NULL';
COMMENT ON COLUMN chat_messages.sender_code    IS '发送者账号（冗余快照）';
COMMENT ON COLUMN chat_messages.sender_name    IS '发送者显示名（冗余快照）';
COMMENT ON COLUMN chat_messages.content        IS '消息内容';
COMMENT ON COLUMN chat_messages.image_urls     IS '消息携带的媒体（JSON 数组字符串，元素为 {"kind":"image|video|file","url":"/api/files/..."}；兼容旧版纯字符串图片数组）';
COMMENT ON COLUMN chat_messages.quoted_message_id IS '被引用消息 ID（@ 回复 / 引用）';
COMMENT ON COLUMN chat_messages.quoted_content  IS '被引用消息内容快照（发送时写入，引用源被撤回/删除后仍可展示）';
COMMENT ON COLUMN chat_messages.quoted_sender_name IS '被引用消息发送者显示名快照';
COMMENT ON COLUMN chat_messages.deleted        IS '逻辑删除标记（撤回）';
COMMENT ON COLUMN chat_messages.created_at     IS '创建时间';
COMMENT ON COLUMN chat_messages.updated_at     IS '更新时间';

-- 存量库升级：为已存在的 chat_messages 表补充图片列（幂等）
ALTER TABLE chat_messages ADD COLUMN IF NOT EXISTS image_urls TEXT;

CREATE INDEX IF NOT EXISTS idx_chat_messages_group
    ON chat_messages (group_id, created_at ASC);

-- 聊天室消息已读回执表：记录哪些成员已读某条消息（不含发送者本人）
CREATE TABLE IF NOT EXISTS chat_read_receipts (
    id          BIGSERIAL   PRIMARY KEY,
    message_id  BIGINT      NOT NULL,
    user_id     BIGINT      NOT NULL,
    read_at     TIMESTAMP   NOT NULL DEFAULT now(),

    CONSTRAINT fk_receipt_message   FOREIGN KEY (message_id) REFERENCES chat_messages (id) ON DELETE CASCADE,
    CONSTRAINT uq_receipt_msg_user  UNIQUE (message_id, user_id)
);

COMMENT ON TABLE  chat_read_receipts            IS '聊天室消息已读回执，记录成员已读（不含发送者本人）';
COMMENT ON COLUMN chat_read_receipts.id         IS '主键';
COMMENT ON COLUMN chat_read_receipts.message_id IS '关联消息 ID';
COMMENT ON COLUMN chat_read_receipts.user_id    IS '已读成员用户 ID';
COMMENT ON COLUMN chat_read_receipts.read_at    IS '已读时间';

CREATE INDEX IF NOT EXISTS idx_receipts_message ON chat_read_receipts (message_id);


-- 文档上传会话表（分片上传）
CREATE TABLE IF NOT EXISTS document_upload_sessions (
    id                  BIGSERIAL       PRIMARY KEY,
    upload_id           VARCHAR(64)     NOT NULL,
    group_id            BIGINT          NOT NULL,
    uploader_user_id    BIGINT          NOT NULL,
    file_name           VARCHAR(512)    NOT NULL,
    file_ext            VARCHAR(32)     NOT NULL DEFAULT '',
    content_type        VARCHAR(128)    NOT NULL DEFAULT '',
    file_size           BIGINT          NOT NULL DEFAULT 0,
    file_hash           VARCHAR(128)    NOT NULL DEFAULT '',
    chunk_size          BIGINT          NOT NULL DEFAULT 0,
    chunk_count         INTEGER         NOT NULL DEFAULT 0,
    status              VARCHAR(16)     NOT NULL DEFAULT 'INIT',
    storage_bucket      VARCHAR(128)    NOT NULL DEFAULT '',
    merged_object_key   VARCHAR(512),
    expires_at          TIMESTAMP       NOT NULL,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_upload_session_group    FOREIGN KEY (group_id)         REFERENCES groups (id),
    CONSTRAINT fk_upload_session_uploader FOREIGN KEY (uploader_user_id) REFERENCES users (id),
    CONSTRAINT uq_upload_session_upload_id UNIQUE (upload_id)
);

COMMENT ON TABLE  document_upload_sessions                   IS '文档上传会话表（分片上传）';
COMMENT ON COLUMN document_upload_sessions.id                IS '主键';
COMMENT ON COLUMN document_upload_sessions.upload_id         IS '上传会话唯一标识（UUID）';
COMMENT ON COLUMN document_upload_sessions.group_id          IS '目标群组 ID';
COMMENT ON COLUMN document_upload_sessions.uploader_user_id  IS '上传者用户 ID';
COMMENT ON COLUMN document_upload_sessions.file_name         IS '原始文件名';
COMMENT ON COLUMN document_upload_sessions.file_ext          IS '文件扩展名';
COMMENT ON COLUMN document_upload_sessions.content_type      IS 'MIME 类型';
COMMENT ON COLUMN document_upload_sessions.file_size         IS '文件总大小（字节）';
COMMENT ON COLUMN document_upload_sessions.file_hash         IS '完整文件 SHA-256 哈希';
COMMENT ON COLUMN document_upload_sessions.chunk_size        IS '每个分片的标准大小（字节）';
COMMENT ON COLUMN document_upload_sessions.chunk_count       IS '总分片数';
COMMENT ON COLUMN document_upload_sessions.status            IS '会话状态：INIT | UPLOADING | COMPLETING | COMPLETED | EXPIRED';
COMMENT ON COLUMN document_upload_sessions.storage_bucket    IS '对象存储 Bucket 名称';
COMMENT ON COLUMN document_upload_sessions.merged_object_key IS '合并后完整文件的对象存储 Key';
COMMENT ON COLUMN document_upload_sessions.expires_at        IS '会话过期时间';
COMMENT ON COLUMN document_upload_sessions.created_at        IS '创建时间';
COMMENT ON COLUMN document_upload_sessions.updated_at        IS '更新时间';

-- 索引：查询可复用的上传会话
CREATE INDEX IF NOT EXISTS idx_upload_session_reusable
    ON document_upload_sessions (group_id, uploader_user_id, file_hash, status, expires_at);


-- 文档上传分片表
CREATE TABLE IF NOT EXISTS document_upload_chunks (
    id                  BIGSERIAL       PRIMARY KEY,
    upload_id           VARCHAR(64)     NOT NULL,
    chunk_index         INTEGER         NOT NULL,
    chunk_size          BIGINT          NOT NULL DEFAULT 0,
    chunk_hash          VARCHAR(128)    NOT NULL DEFAULT '',
    storage_bucket      VARCHAR(128)    NOT NULL DEFAULT '',
    storage_object_key  VARCHAR(512)    NOT NULL DEFAULT '',
    uploaded_at         TIMESTAMP,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_upload_chunk_session FOREIGN KEY (upload_id) REFERENCES document_upload_sessions (upload_id),
    CONSTRAINT uq_upload_chunk UNIQUE (upload_id, chunk_index)
);

COMMENT ON TABLE  document_upload_chunks                    IS '文档上传分片表';
COMMENT ON COLUMN document_upload_chunks.id                 IS '主键';
COMMENT ON COLUMN document_upload_chunks.upload_id          IS '所属上传会话 ID';
COMMENT ON COLUMN document_upload_chunks.chunk_index        IS '分片序号（从 0 开始）';
COMMENT ON COLUMN document_upload_chunks.chunk_size         IS '分片实际大小（字节）';
COMMENT ON COLUMN document_upload_chunks.chunk_hash         IS '分片 SHA-256 哈希';
COMMENT ON COLUMN document_upload_chunks.storage_bucket     IS '对象存储 Bucket 名称';
COMMENT ON COLUMN document_upload_chunks.storage_object_key IS '分片对象存储 Key';
COMMENT ON COLUMN document_upload_chunks.uploaded_at        IS '分片上传完成时间';
COMMENT ON COLUMN document_upload_chunks.created_at         IS '创建时间';
COMMENT ON COLUMN document_upload_chunks.updated_at         IS '更新时间';

-- 索引：按上传会话查询所有分片
CREATE INDEX IF NOT EXISTS idx_upload_chunk_upload_id
    ON document_upload_chunks (upload_id, chunk_index);


-- ===================================================
-- 文档摄入（ETL 流水线）
-- ===================================================

-- 文档切片表
CREATE TABLE IF NOT EXISTS document_chunks (
    id              BIGSERIAL       PRIMARY KEY,
    document_id     BIGINT          NOT NULL,
    group_id        BIGINT          NOT NULL,
    chunk_index     INTEGER         NOT NULL,
    chunk_text      TEXT            NOT NULL,
    chunk_summary   TEXT,
    char_start      INTEGER         NOT NULL DEFAULT 0,
    char_end        INTEGER         NOT NULL DEFAULT 0,
    metadata_json   JSONB,
    created_at      TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at      TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_chunk_document FOREIGN KEY (document_id) REFERENCES documents (id),
    CONSTRAINT fk_chunk_group    FOREIGN KEY (group_id)    REFERENCES groups (id)
);

COMMENT ON TABLE  document_chunks               IS '文档切片表（向量检索的最小单元）';
COMMENT ON COLUMN document_chunks.id            IS '主键';
COMMENT ON COLUMN document_chunks.document_id   IS '所属文档 ID';
COMMENT ON COLUMN document_chunks.group_id      IS '所属群组 ID（冗余，加速查询）';
COMMENT ON COLUMN document_chunks.chunk_index   IS '切片在文档中的序号';
COMMENT ON COLUMN document_chunks.chunk_text    IS '切片文本内容';
COMMENT ON COLUMN document_chunks.chunk_summary IS '切片摘要（可选）';
COMMENT ON COLUMN document_chunks.char_start    IS '切片在原文档中的起始字符位置';
COMMENT ON COLUMN document_chunks.char_end      IS '切片在原文档中的结束字符位置';
COMMENT ON COLUMN document_chunks.metadata_json IS '切片元数据（JSON 格式）';
COMMENT ON COLUMN document_chunks.created_at    IS '创建时间';
COMMENT ON COLUMN document_chunks.updated_at    IS '更新时间';

-- 索引：按文档 ID 查询所有切片
CREATE INDEX IF NOT EXISTS idx_chunk_document ON document_chunks (document_id);
-- 索引：按群组+状态查询可向量化的切片
CREATE INDEX IF NOT EXISTS idx_chunk_group ON document_chunks (group_id);


-- 摄入任务表（异步 Worker 调度）
CREATE TABLE IF NOT EXISTS ingestion_jobs (
    id              BIGSERIAL       PRIMARY KEY,
    document_id     BIGINT          NOT NULL,
    group_id        BIGINT          NOT NULL,
    job_type        VARCHAR(32)     NOT NULL DEFAULT 'INGEST_DOCUMENT',
    status          VARCHAR(16)     NOT NULL DEFAULT 'PENDING',
    retry_count     INTEGER         NOT NULL DEFAULT 0,
    max_retries     INTEGER         NOT NULL DEFAULT 3,
    worker_id       VARCHAR(128),
    started_at      TIMESTAMP,
    finished_at     TIMESTAMP,
    next_retry_at   TIMESTAMP,
    last_error      TEXT,
    created_at      TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at      TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_job_document FOREIGN KEY (document_id) REFERENCES documents (id),
    CONSTRAINT fk_job_group    FOREIGN KEY (group_id)    REFERENCES groups (id)
);

COMMENT ON TABLE  ingestion_jobs               IS '文档摄入任务表（异步 Worker 调度）';
COMMENT ON COLUMN ingestion_jobs.id            IS '主键';
COMMENT ON COLUMN ingestion_jobs.document_id   IS '关联的文档 ID';
COMMENT ON COLUMN ingestion_jobs.group_id      IS '关联的群组 ID';
COMMENT ON COLUMN ingestion_jobs.job_type      IS '任务类型：INGEST_DOCUMENT';
COMMENT ON COLUMN ingestion_jobs.status        IS '任务状态：PENDING | RUNNING | SUCCEEDED | FAILED | CANCELLED';
COMMENT ON COLUMN ingestion_jobs.retry_count   IS '当前重试次数';
COMMENT ON COLUMN ingestion_jobs.max_retries   IS '最大重试次数';
COMMENT ON COLUMN ingestion_jobs.worker_id     IS '执行该任务的 Worker 标识';
COMMENT ON COLUMN ingestion_jobs.started_at    IS '任务开始执行时间';
COMMENT ON COLUMN ingestion_jobs.finished_at   IS '任务完成时间';
COMMENT ON COLUMN ingestion_jobs.next_retry_at IS '下次重试时间（null 表示无需重试）';
COMMENT ON COLUMN ingestion_jobs.last_error    IS '最近一次失败的错误信息';
COMMENT ON COLUMN ingestion_jobs.created_at    IS '创建时间';
COMMENT ON COLUMN ingestion_jobs.updated_at    IS '更新时间';

-- 索引：Worker 轮询可执行任务（按状态+计划时间排序）
CREATE INDEX IF NOT EXISTS idx_job_runnable
    ON ingestion_jobs (status, next_retry_at, created_at);
-- 索引：按文档 ID 查询关联任务
CREATE INDEX IF NOT EXISTS idx_job_document ON ingestion_jobs (document_id);


-- ===================================================
-- 向量存储说明
-- ===================================================
-- 向量数据不落 PostgreSQL：全部由 Milvus 承担。
--   * Collection : lili_document_chunks
--   * 维度       : 1024（bge-m3）
--   * 度量       : COSINE，索引 IVF_FLAT
--   * 建集合     : 由 Spring AI MilvusVectorStore 启动时自动创建，无需手工 DDL
-- 本库仅保存切片正文与元数据（document_chunks 表），与 Milvus 通过 chunk_id 关联。


-- ===================================================
-- AI 助手模块（V4.0）
-- ===================================================

-- 助手会话表
CREATE TABLE IF NOT EXISTS assistant_sessions (
    id              BIGSERIAL       PRIMARY KEY,
    user_id         BIGINT          NOT NULL,
    title           VARCHAR(255)    NOT NULL DEFAULT '新会话',
    status          VARCHAR(32)     NOT NULL DEFAULT 'ACTIVE',
    last_message_at TIMESTAMP,
    created_at      TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at      TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_assistant_session_user FOREIGN KEY (user_id) REFERENCES users (id)
);

COMMENT ON TABLE  assistant_sessions                IS 'AI 助手会话表';
COMMENT ON COLUMN assistant_sessions.id             IS '会话主键';
COMMENT ON COLUMN assistant_sessions.user_id        IS '所属用户 ID';
COMMENT ON COLUMN assistant_sessions.title          IS '会话标题，默认"新会话"，首条消息自动重命名';
COMMENT ON COLUMN assistant_sessions.status         IS '会话状态：ACTIVE | ARCHIVED | DELETED';
COMMENT ON COLUMN assistant_sessions.last_message_at IS '最后消息时间，用于排序展示';
COMMENT ON COLUMN assistant_sessions.created_at     IS '创建时间';
COMMENT ON COLUMN assistant_sessions.updated_at     IS '更新时间';

-- 索引：按用户+状态查询会话列表
CREATE INDEX IF NOT EXISTS idx_sessions_user_status
    ON assistant_sessions (user_id, status);


-- 助手消息表
CREATE TABLE IF NOT EXISTS assistant_messages (
    id                  BIGSERIAL       PRIMARY KEY,
    session_id          BIGINT          NOT NULL,
    role                VARCHAR(16)     NOT NULL,
    tool_mode           VARCHAR(32)     NOT NULL,
    group_id            BIGINT,
    content             TEXT            NOT NULL,
    structured_payload  JSONB,
    images              TEXT,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_assistant_message_session FOREIGN KEY (session_id) REFERENCES assistant_sessions (id)
);

COMMENT ON TABLE  assistant_messages                   IS 'AI 助手消息表';
COMMENT ON COLUMN assistant_messages.id                IS '消息主键';
COMMENT ON COLUMN assistant_messages.session_id        IS '所属会话 ID';
COMMENT ON COLUMN assistant_messages.role              IS '消息角色：USER | ASSISTANT | TOOL';
COMMENT ON COLUMN assistant_messages.tool_mode         IS '消息产生时的工具模式：CHAT | KB_SEARCH';
COMMENT ON COLUMN assistant_messages.group_id          IS '知识库组 ID，CHAT 模式下为 NULL';
COMMENT ON COLUMN assistant_messages.content           IS '消息文本内容';
COMMENT ON COLUMN assistant_messages.structured_payload IS '结构化负载数据（JSONB 格式），如工具调用结果';
COMMENT ON COLUMN assistant_messages.images           IS '用户上传的媒体列表（JSON 数组字符串，元素为 {"kind":"image|video|file","url":"..."}），选填，仅 USER 消息可能携带';
COMMENT ON COLUMN assistant_messages.created_at        IS '消息创建时间';

-- 索引：按会话+时间查询消息（上下文加载 + 分页）
CREATE INDEX IF NOT EXISTS idx_messages_session_created
    ON assistant_messages (session_id, created_at);


-- 助手会话上下文表（短期记忆存储）
CREATE TABLE IF NOT EXISTS assistant_session_contexts (
    session_id                          BIGINT      PRIMARY KEY,
    session_memory                      TEXT,
    compact_summary                     TEXT,
    session_memory_base_message_id      BIGINT,
    session_memory_range_end_message_id BIGINT,
    compact_summary_base_message_id     BIGINT,
    compact_summary_range_end_message_id BIGINT,
    summary_text                        TEXT,
    source_message_id                   BIGINT,
    long_term_memory_range_end_message_id BIGINT,
    context_version                     BIGINT      NOT NULL DEFAULT 0,
    updated_at                          TIMESTAMP   NOT NULL DEFAULT now(),

    CONSTRAINT fk_session_context_session FOREIGN KEY (session_id) REFERENCES assistant_sessions (id)
);

COMMENT ON TABLE  assistant_session_contexts                             IS 'AI 助手会话上下文表（短期记忆存储）';
COMMENT ON COLUMN assistant_session_contexts.session_id                  IS '会话 ID，一对一关联 assistant_sessions.id';
COMMENT ON COLUMN assistant_session_contexts.session_memory              IS 'LLM 生成的增量会话记忆摘要';
COMMENT ON COLUMN assistant_session_contexts.compact_summary             IS 'LLM 生成的紧凑摘要（更精炼的压缩）';
COMMENT ON COLUMN assistant_session_contexts.session_memory_base_message_id      IS '会话记忆覆盖的起始消息 ID';
COMMENT ON COLUMN assistant_session_contexts.session_memory_range_end_message_id IS '会话记忆覆盖的结束消息 ID';
COMMENT ON COLUMN assistant_session_contexts.compact_summary_base_message_id     IS '紧凑摘要覆盖的起始消息 ID';
COMMENT ON COLUMN assistant_session_contexts.compact_summary_range_end_message_id IS '紧凑摘要覆盖的结束消息 ID';
COMMENT ON COLUMN assistant_session_contexts.summary_text                IS '会话摘要文本（早期消息的简明摘要）';
COMMENT ON COLUMN assistant_session_contexts.source_message_id           IS '摘要覆盖的结束消息 ID';
COMMENT ON COLUMN assistant_session_contexts.long_term_memory_range_end_message_id IS '长期记忆提取已处理的消息 ID 上限（独立游标，与短期记忆解耦）';
COMMENT ON COLUMN assistant_session_contexts.context_version             IS '乐观锁版本号，初始为 0，每次更新递增';
COMMENT ON COLUMN assistant_session_contexts.updated_at                  IS '上下文最后更新时间';


-- ============================================================
-- L3 用户画像长期记忆表（跨会话复用，借鉴 PersonaMem 条目化设计）
-- 与 assistant_session_contexts 的区别：后者是单会话短期记忆，
-- 本表按用户沉淀稳定事实/偏好/约束，所有会话共享。
-- ============================================================

CREATE TABLE IF NOT EXISTS assistant_user_memories (
    id                   BIGSERIAL       PRIMARY KEY,
    user_id              BIGINT          NOT NULL,
    category             VARCHAR(32)     NOT NULL,
    -- FACT=已确认事实 | PREFERENCE=偏好 | CONSTRAINT=业务约束 | WORK_CONTEXT=工作背景
    content              TEXT            NOT NULL,
    confidence           NUMERIC(3,2)    NOT NULL DEFAULT 0.70,
    source_session_id    BIGINT,
    version              BIGINT          NOT NULL DEFAULT 1,
    last_reinforced_at   TIMESTAMP       NOT NULL DEFAULT now(),
    created_at           TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at           TIMESTAMP       NOT NULL DEFAULT now(),
    deleted              BOOLEAN         NOT NULL DEFAULT FALSE,

    CONSTRAINT uq_user_memory_content UNIQUE (user_id, content),
    CONSTRAINT fk_user_memory_source_session FOREIGN KEY (source_session_id) REFERENCES assistant_sessions (id)
);

COMMENT ON TABLE  assistant_user_memories                  IS 'L3 用户画像长期记忆（跨会话复用）';
COMMENT ON COLUMN assistant_user_memories.id               IS '记忆条目主键';
COMMENT ON COLUMN assistant_user_memories.user_id          IS '所属用户 ID';
COMMENT ON COLUMN assistant_user_memories.category         IS '类别：FACT | PREFERENCE | CONSTRAINT | WORK_CONTEXT';
COMMENT ON COLUMN assistant_user_memories.content          IS '单条记忆内容（一句话，客观陈述）';
COMMENT ON COLUMN assistant_user_memories.confidence       IS '置信度 0~1，LLM 提取时给出，回召确认后提升';
COMMENT ON COLUMN assistant_user_memories.source_session_id IS '来源会话，便于回溯纠错';
COMMENT ON COLUMN assistant_user_memories.version          IS '条目版本，同一内容重复确认时递增';
COMMENT ON COLUMN assistant_user_memories.last_reinforced_at IS '最近一次被召回确认的时间（用于老化排序）';
COMMENT ON COLUMN assistant_user_memories.deleted          IS '软删除标记';

CREATE INDEX IF NOT EXISTS idx_user_memories_user
    ON assistant_user_memories (user_id)
    WHERE deleted = FALSE;


-- ============================================================
-- L2 场景知识长期记忆表（按知识库组共享，组内会话复用）
-- 与 assistant_user_memories 的区别：本表以 group_id 维度存储，
-- 沉淀该知识库组反复出现的领域事实/决策，组内所有用户共享。
-- ============================================================

CREATE TABLE IF NOT EXISTS assistant_group_memories (
    id                   BIGSERIAL       PRIMARY KEY,
    group_id             BIGINT          NOT NULL,
    category             VARCHAR(32)     NOT NULL,
    -- FACT=已确认事实 | PREFERENCE=偏好 | CONSTRAINT=业务约束 | WORK_CONTEXT=工作背景
    content              TEXT            NOT NULL,
    confidence           NUMERIC(3,2)    NOT NULL DEFAULT 0.70,
    source_session_id    BIGINT,
    version              BIGINT          NOT NULL DEFAULT 1,
    last_reinforced_at   TIMESTAMP       NOT NULL DEFAULT now(),
    created_at           TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at           TIMESTAMP       NOT NULL DEFAULT now(),
    deleted              BOOLEAN         NOT NULL DEFAULT FALSE,

    CONSTRAINT uq_group_memory_content UNIQUE (group_id, content),
    CONSTRAINT fk_group_memory_source_session FOREIGN KEY (source_session_id) REFERENCES assistant_sessions (id)
);

COMMENT ON TABLE  assistant_group_memories                  IS 'L2 场景知识长期记忆（组内共享）';
COMMENT ON COLUMN assistant_group_memories.id               IS '记忆条目主键';
COMMENT ON COLUMN assistant_group_memories.group_id         IS '所属知识库组 ID';
COMMENT ON COLUMN assistant_group_memories.category         IS '类别：FACT | PREFERENCE | CONSTRAINT | WORK_CONTEXT';
COMMENT ON COLUMN assistant_group_memories.content          IS '单条记忆内容（一句话，客观陈述）';
COMMENT ON COLUMN assistant_group_memories.confidence       IS '置信度 0~1，LLM 提取时给出，回召确认后提升';
COMMENT ON COLUMN assistant_group_memories.source_session_id IS '来源会话，便于回溯纠错';
COMMENT ON COLUMN assistant_group_memories.version          IS '条目版本，同一内容重复确认时递增';
COMMENT ON COLUMN assistant_group_memories.last_reinforced_at IS '最近一次被召回确认的时间（用于老化排序）';
COMMENT ON COLUMN assistant_group_memories.deleted          IS '软删除标记';

CREATE INDEX IF NOT EXISTS idx_group_memories_group
    ON assistant_group_memories (group_id)
    WHERE deleted = FALSE;


-- ============================================================
-- LLM 调用统计记录表
-- 记录所有 AI 模块（QA / Assistant / 未来扩展）的 LLM 调用明细
-- ============================================================

CREATE TABLE IF NOT EXISTS llm_usage_records (
    id                  BIGSERIAL       PRIMARY KEY,
    user_id             BIGINT          NOT NULL,
    group_id            BIGINT,
    module              VARCHAR(32)     NOT NULL,
    endpoint            VARCHAR(64)     NOT NULL,
    session_id          VARCHAR(64),
    prompt_tokens       INT             NOT NULL DEFAULT 0,
    completion_tokens   INT             NOT NULL DEFAULT 0,
    total_tokens        INT             NOT NULL DEFAULT 0,
    is_estimated        BOOLEAN         NOT NULL DEFAULT FALSE,
    cost_amount         DECIMAL(12,6)   DEFAULT 0,
    cost_currency       VARCHAR(8)      DEFAULT 'CNY',
    latency_ms          BIGINT          NOT NULL DEFAULT 0,
    success             BOOLEAN         NOT NULL DEFAULT TRUE,
    error_message       TEXT,
    model_name          VARCHAR(64),
    created_at          TIMESTAMP       NOT NULL DEFAULT now()
);

COMMENT ON TABLE  llm_usage_records                   IS 'LLM调用统计记录表';

COMMENT ON COLUMN llm_usage_records.id                IS '主键';
COMMENT ON COLUMN llm_usage_records.user_id           IS '调用用户ID';
COMMENT ON COLUMN llm_usage_records.group_id          IS '关联群组ID（可为空）';
COMMENT ON COLUMN llm_usage_records.module            IS '模块标识: QA / ASSISTANT';
COMMENT ON COLUMN llm_usage_records.endpoint          IS '接口标识: qa/ask, qa/stream-ask, assistant/chat, assistant/chat/stream';
COMMENT ON COLUMN llm_usage_records.session_id        IS '助手会话ID（QA模块可为空）';
COMMENT ON COLUMN llm_usage_records.prompt_tokens     IS '输入token数';
COMMENT ON COLUMN llm_usage_records.completion_tokens IS '输出token数';
COMMENT ON COLUMN llm_usage_records.total_tokens      IS '总token数';
COMMENT ON COLUMN llm_usage_records.is_estimated      IS '是否为估算值（流式调用可能无法获取精确token数）';
COMMENT ON COLUMN llm_usage_records.cost_amount       IS '本次调用费用（元）';
COMMENT ON COLUMN llm_usage_records.cost_currency     IS '货币单位';
COMMENT ON COLUMN llm_usage_records.latency_ms        IS '响应耗时(毫秒)';
COMMENT ON COLUMN llm_usage_records.success           IS '是否成功';
COMMENT ON COLUMN llm_usage_records.error_message     IS '失败原因';
COMMENT ON COLUMN llm_usage_records.model_name        IS '使用的模型名称';
COMMENT ON COLUMN llm_usage_records.created_at        IS '记录时间';

-- 索引：按用户+时间查询调用记录
CREATE INDEX IF NOT EXISTS idx_llm_usage_user_created
    ON llm_usage_records (user_id, created_at);
-- 索引：按群组+时间查询调用记录
CREATE INDEX IF NOT EXISTS idx_llm_usage_group_created
    ON llm_usage_records (group_id, created_at);
-- 索引：按模块+时间查询调用记录
CREATE INDEX IF NOT EXISTS idx_llm_usage_module_created
    ON llm_usage_records (module, created_at);
-- 索引：按时间查询调用记录
CREATE INDEX IF NOT EXISTS idx_llm_usage_created_at
    ON llm_usage_records (created_at);


-- ============================================================
-- QA sessions & records persistence (V5.0)
-- ============================================================

CREATE TABLE IF NOT EXISTS qa_sessions (
    id                  BIGSERIAL       PRIMARY KEY,
    user_id             BIGINT          NOT NULL,
    group_id            BIGINT          NOT NULL,
    title               VARCHAR(255)    NOT NULL DEFAULT '新会话',
    status              VARCHAR(16)     NOT NULL DEFAULT 'ACTIVE',
    last_message_at     TIMESTAMP,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_qa_session_user  FOREIGN KEY (user_id)  REFERENCES users (id),
    CONSTRAINT fk_qa_session_group FOREIGN KEY (group_id) REFERENCES groups (id)
);

COMMENT ON TABLE  qa_sessions               IS 'QA 会话表，一个会话包含同一主题下的多轮问答';
COMMENT ON COLUMN qa_sessions.id            IS '会话主键';
COMMENT ON COLUMN qa_sessions.user_id       IS '所属用户 ID';
COMMENT ON COLUMN qa_sessions.group_id      IS '关联知识库群组 ID';
COMMENT ON COLUMN qa_sessions.title         IS '会话标题，首条消息自动生成，可重命名';
COMMENT ON COLUMN qa_sessions.status        IS '会话状态：ACTIVE | DELETED';
COMMENT ON COLUMN qa_sessions.last_message_at IS '最后一条消息时间，用于会话排序';
COMMENT ON COLUMN qa_sessions.created_at    IS '创建时间';
COMMENT ON COLUMN qa_sessions.updated_at    IS '更新时间';

CREATE INDEX IF NOT EXISTS idx_qa_sessions_user_last_message
    ON qa_sessions (user_id, last_message_at DESC);

CREATE TABLE IF NOT EXISTS qa_records (
    id                  BIGSERIAL       PRIMARY KEY,
    session_id          BIGINT          NOT NULL,
    user_id             BIGINT          NOT NULL,
    group_id            BIGINT          NOT NULL,
    question            TEXT            NOT NULL,
    answer              TEXT,
    answered            BOOLEAN         NOT NULL DEFAULT FALSE,
    reason_code         VARCHAR(64),
    reason_message      TEXT,
    evidence_level      VARCHAR(32),
    citation_count      INTEGER         NOT NULL DEFAULT 0,
    prompt_tokens       INTEGER         NOT NULL DEFAULT 0,
    completion_tokens   INTEGER         NOT NULL DEFAULT 0,
    total_tokens        INTEGER         NOT NULL DEFAULT 0,
    is_estimated        BOOLEAN         NOT NULL DEFAULT FALSE,
    latency_ms          BIGINT          NOT NULL DEFAULT 0,
    model_name          VARCHAR(64),
    endpoint            VARCHAR(64)     NOT NULL,
    success             BOOLEAN         NOT NULL DEFAULT TRUE,
    error_message       TEXT,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_qa_record_session FOREIGN KEY (session_id) REFERENCES qa_sessions (id) ON DELETE CASCADE,
    CONSTRAINT fk_qa_record_user    FOREIGN KEY (user_id)  REFERENCES users (id),
    CONSTRAINT fk_qa_record_group   FOREIGN KEY (group_id) REFERENCES groups (id)
);

CREATE TABLE IF NOT EXISTS qa_record_citations (
    id                   BIGSERIAL       PRIMARY KEY,
    qa_record_id         BIGINT          NOT NULL,
    document_id          BIGINT,
    document_version_id  BIGINT,
    chunk_id             BIGINT,
    chunk_index          INTEGER,
    start_chunk_index    INTEGER,
    end_chunk_index      INTEGER,
    file_name            VARCHAR(512)    NOT NULL,
    score                DOUBLE PRECISION,
    retrieval_source     VARCHAR(32),
    vector_score         DOUBLE PRECISION,
    keyword_score        DOUBLE PRECISION,
    hybrid_score         DOUBLE PRECISION,
    snippet              TEXT,
    created_at           TIMESTAMP       NOT NULL DEFAULT now(),

    CONSTRAINT fk_qa_record_citation_record
        FOREIGN KEY (qa_record_id) REFERENCES qa_records (id) ON DELETE CASCADE
);

COMMENT ON TABLE qa_records IS 'QA 问答记录表，保存每次知识库问答的完整结果和用量信息';
COMMENT ON COLUMN qa_records.id IS '问答记录主键';
COMMENT ON COLUMN qa_records.session_id IS '所属 QA 会话 ID';
COMMENT ON COLUMN qa_records.user_id IS '提问用户 ID';
COMMENT ON COLUMN qa_records.group_id IS '问答发生的知识库群组 ID';
COMMENT ON COLUMN qa_records.question IS '用户原始问题';
COMMENT ON COLUMN qa_records.answer IS '模型回答正文，拒答或失败时可为空';
COMMENT ON COLUMN qa_records.answered IS '是否成功回答问题';
COMMENT ON COLUMN qa_records.reason_code IS '拒答或失败原因编码';
COMMENT ON COLUMN qa_records.reason_message IS '拒答或失败原因说明';
COMMENT ON COLUMN qa_records.evidence_level IS '检索证据充分性等级';
COMMENT ON COLUMN qa_records.citation_count IS '保存的引用快照数量';
COMMENT ON COLUMN qa_records.prompt_tokens IS '输入 token 数';
COMMENT ON COLUMN qa_records.completion_tokens IS '输出 token 数';
COMMENT ON COLUMN qa_records.total_tokens IS '总 token 数';
COMMENT ON COLUMN qa_records.is_estimated IS 'token 用量是否为估算值';
COMMENT ON COLUMN qa_records.latency_ms IS '问答耗时，单位毫秒';
COMMENT ON COLUMN qa_records.model_name IS '调用的大模型名称';
COMMENT ON COLUMN qa_records.endpoint IS '触发记录的接口端点';
COMMENT ON COLUMN qa_records.success IS '本次问答流程是否成功完成';
COMMENT ON COLUMN qa_records.error_message IS '系统异常信息，业务拒答时通常为空';
COMMENT ON COLUMN qa_records.created_at IS '记录创建时间';

COMMENT ON TABLE qa_record_citations IS 'QA 引用快照表，保存回答时实际使用的检索证据';
COMMENT ON COLUMN qa_record_citations.id IS '引用快照主键';
COMMENT ON COLUMN qa_record_citations.qa_record_id IS '所属 QA 问答记录 ID';
COMMENT ON COLUMN qa_record_citations.document_id IS '来源文档 ID';
COMMENT ON COLUMN qa_record_citations.document_version_id IS '来源文档版本 ID，当前系统未启用版本时可为空';
COMMENT ON COLUMN qa_record_citations.chunk_id IS '来源切片 ID';
COMMENT ON COLUMN qa_record_citations.chunk_index IS '切片在文档中的序号';
COMMENT ON COLUMN qa_record_citations.start_chunk_index IS '合并证据片段的起始切片序号';
COMMENT ON COLUMN qa_record_citations.end_chunk_index IS '合并证据片段的结束切片序号';
COMMENT ON COLUMN qa_record_citations.file_name IS '来源文件名';
COMMENT ON COLUMN qa_record_citations.score IS '最终相关性得分';
COMMENT ON COLUMN qa_record_citations.retrieval_source IS '检索来源类型，如 VECTOR、KEYWORD、BOTH';
COMMENT ON COLUMN qa_record_citations.vector_score IS '向量检索得分';
COMMENT ON COLUMN qa_record_citations.keyword_score IS '关键词检索得分';
COMMENT ON COLUMN qa_record_citations.hybrid_score IS '混合检索融合得分';
COMMENT ON COLUMN qa_record_citations.snippet IS '回答时使用的证据文本快照';
COMMENT ON COLUMN qa_record_citations.created_at IS '快照创建时间';

CREATE INDEX IF NOT EXISTS idx_qa_records_session_created
    ON qa_records (session_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_qa_records_user_created
    ON qa_records (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_qa_records_group_created
    ON qa_records (group_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_qa_records_group_user_created
    ON qa_records (group_id, user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_qa_records_answered_created
    ON qa_records (answered, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_qa_record_citations_record
    ON qa_record_citations (qa_record_id, id);


-- ===================================================
-- 初始化数据（默认管理员账号）
-- ===================================================

-- 默认管理员：用户名 Lili，口令由 docker/.env 的 LILI_RAG_DEV_ADMIN_PASSWORD 注入（首次登录后立即修改，见部署文档）
-- password_hash 为 BCrypt 哈希（强度 10，前缀 $2a$），与后端 DevAdminInitializer 默认口令一致。
-- 使用 WHERE NOT EXISTS 保证幂等：用户名已存在时跳过，可安全重复执行。
INSERT INTO users (
    user_code,
    username,
    email,
    display_name,
    avatar,
    phone,
    bio,
    password_hash,
    system_role,
    status,
    must_change_password,
    last_login_at,
    created_at,
    updated_at
)
SELECT
    'Lili',
    'Lili',
    'admin@qq.com',
    'Lili',
    NULL,
    NULL,
    NULL,
    '$2a$10$Pe32Gv1HhmcZQrTGFIxYP.aNeRI0G5x6qBzKI1dYvpCuoSeLNoiHe',
    'ADMIN',
    'ACTIVE',
    TRUE,
    NULL,
    now(),
    now()
WHERE NOT EXISTS (SELECT 1 FROM users WHERE username = 'Lili');


-- ===================================================
-- 内置公共文档区（公告区）：所有用户可读，仅管理员可上传
-- ===================================================
-- 群主取第一个系统管理员；重复执行安全（ON CONFLICT 幂等）
INSERT INTO groups (group_code, group_name, description, owner_user_id, is_public, status, created_at, updated_at)
SELECT 'PUBLIC', '公共文档区', '面向全体用户的公告与公共文档区域：所有用户可阅读并提问，仅管理员可上传公告。', u.id, TRUE, 'ACTIVE', now(), now()
FROM users u
WHERE u.system_role = 'ADMIN'
ORDER BY u.id
LIMIT 1
ON CONFLICT (group_code) DO NOTHING;

-- 确保公共文档区群主成员关系存在
INSERT INTO group_memberships (group_id, user_id, role, created_at, updated_at)
SELECT g.id, g.owner_user_id, 'OWNER', now(), now()
FROM groups g
WHERE g.group_code = 'PUBLIC'
ON CONFLICT (group_id, user_id) DO NOTHING;

-- 确保公共文档区聊天室存在（chat_rooms 与 group 一对一）
INSERT INTO chat_rooms (group_id, name, bot_enabled, created_at, updated_at)
SELECT g.id, g.group_name, TRUE, now(), now()
FROM groups g
WHERE g.group_code = 'PUBLIC'
ON CONFLICT (group_id) DO NOTHING;

-- ===================================================
-- Agent 调用运行记录表（监控中心：Agent 功能监控）
-- ===================================================
CREATE TABLE IF NOT EXISTS agent_usage_records (
    id                  BIGSERIAL       PRIMARY KEY,
    user_id             BIGINT          NOT NULL,
    group_id            BIGINT,
    session_id          VARCHAR(64),
    tool_mode           VARCHAR(32)     NOT NULL,
    endpoint            VARCHAR(64)     NOT NULL,
    model               VARCHAR(64),
    tool_call_count     INT             NOT NULL DEFAULT 0,
    latency_ms          BIGINT          NOT NULL DEFAULT 0,
    success             BOOLEAN         NOT NULL DEFAULT TRUE,
    error_message       TEXT,
    created_at          TIMESTAMP       NOT NULL DEFAULT now()
);

COMMENT ON TABLE  agent_usage_records               IS 'Agent(ReAct智能体)调用运行记录表';
COMMENT ON COLUMN agent_usage_records.id             IS '主键';
COMMENT ON COLUMN agent_usage_records.user_id        IS '调用用户ID';
COMMENT ON COLUMN agent_usage_records.group_id       IS '关联群组ID（可为空）';
COMMENT ON COLUMN agent_usage_records.session_id     IS '助手会话ID';
COMMENT ON COLUMN agent_usage_records.tool_mode      IS '工具模式: CHAT / KB_SEARCH';
COMMENT ON COLUMN agent_usage_records.endpoint      IS '调用端点: assistant/chat, assistant/chat/stream, assistant/chat/history';
COMMENT ON COLUMN agent_usage_records.model          IS '使用的模型ID';
COMMENT ON COLUMN agent_usage_records.tool_call_count IS '本轮Agent调用的工具次数';
COMMENT ON COLUMN agent_usage_records.latency_ms     IS '调用耗时(毫秒)';
COMMENT ON COLUMN agent_usage_records.success        IS '是否成功';
COMMENT ON COLUMN agent_usage_records.error_message  IS '失败原因';
COMMENT ON COLUMN agent_usage_records.created_at     IS '记录时间';

CREATE INDEX IF NOT EXISTS idx_agent_usage_user        ON agent_usage_records (user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_agent_usage_group       ON agent_usage_records (group_id, created_at);
CREATE INDEX IF NOT EXISTS idx_agent_usage_toolmode    ON agent_usage_records (tool_mode, created_at);
CREATE INDEX IF NOT EXISTS idx_agent_usage_created     ON agent_usage_records (created_at);

-- ===================================================
-- 检索匹配度记录表（监控中心：匹配度监控）
-- ===================================================
CREATE TABLE IF NOT EXISTS match_usage_records (
    id                  BIGSERIAL       PRIMARY KEY,
    group_id            BIGINT,
    question_length     INT             NOT NULL DEFAULT 0,
    top_k               INT             NOT NULL DEFAULT 0,
    evidence_count      INT             NOT NULL DEFAULT 0,
    evidence_level      VARCHAR(16),
    recall_hit          BOOLEAN         NOT NULL DEFAULT FALSE,
    top_score           DOUBLE PRECISION,
    avg_score           DOUBLE PRECISION,
    min_score           DOUBLE PRECISION,
    both_source_count   INT             NOT NULL DEFAULT 0,
    vector_count        INT             NOT NULL DEFAULT 0,
    keyword_count       INT             NOT NULL DEFAULT 0,
    latency_ms          BIGINT          NOT NULL DEFAULT 0,
    created_at          TIMESTAMP       NOT NULL DEFAULT now()
);

COMMENT ON TABLE  match_usage_records                 IS '检索匹配度记录表';
COMMENT ON COLUMN match_usage_records.id              IS '主键';
COMMENT ON COLUMN match_usage_records.group_id        IS '关联群组ID（可为空）';
COMMENT ON COLUMN match_usage_records.question_length IS '问题长度(字符数)';
COMMENT ON COLUMN match_usage_records.top_k           IS '检索返回候选数';
COMMENT ON COLUMN match_usage_records.evidence_count  IS '召回证据条数';
COMMENT ON COLUMN match_usage_records.evidence_level  IS '证据充分度等级: NONE / WEAK / PARTIAL / SUFFICIENT';
COMMENT ON COLUMN match_usage_records.recall_hit      IS '是否召回命中';
COMMENT ON COLUMN match_usage_records.top_score       IS '归一化匹配分-最高分';
COMMENT ON COLUMN match_usage_records.avg_score       IS '归一化匹配分-平均分';
COMMENT ON COLUMN match_usage_records.min_score       IS '归一化匹配分-最低分';
COMMENT ON COLUMN match_usage_records.both_source_count IS '双通道融合(BOTH)来源证据条数';
COMMENT ON COLUMN match_usage_records.vector_count    IS '纯向量(VECTOR)来源证据条数';
COMMENT ON COLUMN match_usage_records.keyword_count   IS '纯关键词(KEYWORD)来源证据条数';
COMMENT ON COLUMN match_usage_records.latency_ms      IS '检索耗时(毫秒)';
COMMENT ON COLUMN match_usage_records.created_at      IS '记录时间';

CREATE INDEX IF NOT EXISTS idx_match_usage_group      ON match_usage_records (group_id, created_at);
CREATE INDEX IF NOT EXISTS idx_match_usage_level      ON match_usage_records (evidence_level, created_at);
CREATE INDEX IF NOT EXISTS idx_match_usage_created    ON match_usage_records (created_at);
