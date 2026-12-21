create table lakehouse_business_version (
    id bigint auto_increment primary key,
    domain_id varchar(64) not null,
    definition_key varchar(64) not null,
    version_no integer not null,
    domain_revision bigint not null,
    payload text not null,
    constraint uq_business_snapshot unique (domain_id, definition_key, version_no, domain_revision)
);
create index idx_business_revision on lakehouse_business_version(domain_id, domain_revision, id);
