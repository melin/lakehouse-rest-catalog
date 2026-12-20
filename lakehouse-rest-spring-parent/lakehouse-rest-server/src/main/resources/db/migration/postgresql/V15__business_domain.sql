create table lakehouse_business_domain (
    id varchar(64) primary key,
    owner varchar(255) not null,
    revision bigint not null,
    document text not null
);
