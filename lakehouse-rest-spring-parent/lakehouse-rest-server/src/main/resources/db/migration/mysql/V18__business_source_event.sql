create table lakehouse_business_source_event (
    id bigint auto_increment primary key,
    source_id varchar(129) not null,
    actor varchar(255) not null,
    action varchar(40) not null,
    checked_at bigint not null,
    generation bigint
);
create index idx_source_event on lakehouse_business_source_event(source_id,id);
