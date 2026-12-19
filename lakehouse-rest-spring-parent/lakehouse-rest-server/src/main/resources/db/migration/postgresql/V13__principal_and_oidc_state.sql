ALTER TABLE lakehouse_principal ADD COLUMN disabled boolean DEFAULT false NOT NULL;

CREATE TABLE lakehouse_oidc_settings (
    id integer PRIMARY KEY,
    enabled boolean NOT NULL,
    login_scope varchar(512),
    revision bigint NOT NULL
);
INSERT INTO lakehouse_oidc_settings (id, enabled, revision) VALUES (1, true, 0);
