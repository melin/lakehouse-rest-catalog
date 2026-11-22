CREATE TABLE lakehouse_quality_rule_version (
    id bigint not null auto_increment PRIMARY KEY,
    rule_id varchar(36) NOT NULL,
    table_id varchar(64) NOT NULL,
    rule_name varchar(128) NOT NULL,
    rule_version integer NOT NULL,
    definition_json text NOT NULL,
    principal varchar(255) NOT NULL,
    published_at bigint NOT NULL,
    CONSTRAINT uk_dq_rule_version UNIQUE (rule_id, rule_version),
    CONSTRAINT uk_dq_rule_name_version UNIQUE (table_id, rule_name, rule_version)
);
