CREATE TABLE lakehouse_quality_schedule (
    table_id varchar(64) PRIMARY KEY,
    catalog varchar(255) NOT NULL,
    principal varchar(255) NOT NULL,
    interval_minutes integer NOT NULL,
    enabled boolean NOT NULL,
    etag varchar(36) NOT NULL,
    revision bigint NOT NULL
);
