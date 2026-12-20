--liquibase formatted sql
--changeset autentigo:codes
ALTER TABLE autentigo.users ADD COLUMN session_version BIGINT NOT NULL DEFAULT 0;
CREATE TABLE autentigo.email_codes (
 email TEXT NOT NULL, registration BOOLEAN NOT NULL, digest TEXT NOT NULL,
 issued TIMESTAMPTZ NOT NULL DEFAULT now(), expires TIMESTAMPTZ NOT NULL,
 attempts INTEGER NOT NULL DEFAULT 0,
 PRIMARY KEY(email,registration)
);
CREATE INDEX email_codes_expiration ON autentigo.email_codes(expires);
--rollback DROP TABLE autentigo.email_codes;
--rollback ALTER TABLE autentigo.users DROP COLUMN session_version;
