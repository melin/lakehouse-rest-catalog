create table lakehouse_business_usage (
    id varchar(110) primary key,
    domain_id varchar(64) not null,
    request_id varchar(36) not null,
    document text not null,
    revision bigint not null
);
create index idx_usage_domain on lakehouse_business_usage(domain_id);

create table lakehouse_business_issue (
    id varchar(110) primary key,
    domain_id varchar(64) not null,
    document text not null,
    revision bigint not null
);
create index idx_issue_domain on lakehouse_business_issue(domain_id);
