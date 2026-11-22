CREATE TABLE lakehouse_quality_run (
    id varchar(36) PRIMARY KEY,
    catalog_id varchar(64) NOT NULL,
    table_id varchar(64) NOT NULL,
    principal varchar(255) NOT NULL,
    request_digest varchar(64) NOT NULL,
    callback_digest varchar(64) NOT NULL,
    evaluated_at bigint NOT NULL,
    input_ref varchar(255) NOT NULL,
    snapshot_json longtext NOT NULL,
    result_json longtext
);
