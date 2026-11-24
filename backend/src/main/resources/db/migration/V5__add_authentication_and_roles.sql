CREATE TABLE user_credentials (
    user_id BIGINT UNSIGNED NOT NULL,
    username VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    password_hash VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    role VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    auth_version BIGINT UNSIGNED NOT NULL DEFAULT 1,
    PRIMARY KEY (user_id),
    UNIQUE KEY uq_credentials_username (username),
    CONSTRAINT fk_credentials_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_credentials_role CHECK (role IN ('USER','ADMIN')),
    CONSTRAINT ck_credentials_enabled CHECK (enabled IN (0,1)),
    CONSTRAINT ck_credentials_hash CHECK (CHAR_LENGTH(password_hash)=68 AND LEFT(password_hash,8)='{bcrypt}' AND SUBSTRING(password_hash,9,2)='$2')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
