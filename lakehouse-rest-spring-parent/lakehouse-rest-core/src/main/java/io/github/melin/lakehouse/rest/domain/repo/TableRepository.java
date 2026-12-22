package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TableRepository extends JpaRepository<TableEntity, String> {

    /** 返回当前坐标供维护任务按 Java 精确比较，避免数据库排序规则忽略大小写。 */
    @Query("select concat(c.prefix, '.', d.name, '.', t.name) from TableEntity t "
            + "join DatabaseEntity d on d.id = t.databaseId and d.catalogId = t.catalogId "
            + "join CatalogEntity c on c.id = t.catalogId where t.id = :id and t.catalogId = :catalog")
    Optional<String> maintenanceName(@Param("catalog") String catalog, @Param("id") String id);

    /** 搜索按主键游标分批投影，不加载 Iceberg 历史元数据，也不在一级缓存中保留整库实体。 */
    record SearchRow(String id, String catalogId, String databaseId, String name, String owner,
                     String path, String schemaDoc, java.util.Map<String, String> properties, long schemaBytes) {
        public SearchRow(String id, String catalogId, String databaseId, String name, String owner,
                         String path, String schemaDoc, java.util.Map<String, String> properties) {
            this(id, catalogId, databaseId, name, owner, path, schemaDoc, properties,
                    schemaDoc == null ? 0 : schemaDoc.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        }

        public boolean deferred() {
            return schemaDoc == null && schemaBytes > 0;
        }


        public TableEntity table() {
            if (deferred()) throw new IllegalStateException("Deferred schema must be loaded before use");
            var row = new TableEntity();
            row.setId(id);
            row.setCatalogId(catalogId);
            row.setDatabaseId(databaseId);
            row.setName(name);
            row.setOwner(owner);
            row.setPath(path);
            row.setSchemaDoc(schemaDoc);
            row.setPropertiesJson(properties);
            return row;
        }
    }

    // 先在数据库限制投影，不能等 JDBC 已经取完整页后再估算下一页大小。
    int SEARCH_PAGE_ROWS = 2048;
    int SEARCH_INLINE_BYTES = 1024;
    int SEARCH_BATCH_BYTES = SEARCH_PAGE_ROWS * SEARCH_INLINE_BYTES;
    String SEARCH_PREFIX = """
            select new io.github.melin.lakehouse.rest.domain.repo.TableRepository$SearchRow(
                t.id,t.catalogId,t.databaseId,t.name,t.owner,t.path,
                case when octet_length(t.schemaDoc) <=
            """;
    String SEARCH_SUFFIX = """
                then t.schemaDoc else null end,t.propertiesJson,
                cast(coalesce(octet_length(t.schemaDoc),0) as long))
            from TableEntity t where t.catalogId = :catalog
            """;
    String SEARCH_FIELDS = SEARCH_PREFIX + SEARCH_INLINE_BYTES + " " + SEARCH_SUFFIX;

    @Query(SEARCH_PREFIX + ":limitBytes " + SEARCH_SUFFIX + " and t.id in :ids order by t.id")
    List<SearchRow> searchByIds(@Param("catalog") String catalog, @Param("ids") List<String> ids,
                                @Param("limitBytes") long limitBytes);

    @Query("""
            select t.name from TableEntity t where t.catalogId = :catalog and t.databaseId = :db
                and t.name > :after order by t.name
            """)
    List<String> searchNames(@Param("catalog") String catalog, @Param("db") String database,
                             @Param("after") String after, org.springframework.data.domain.Pageable page);

    @Query(SEARCH_FIELDS + " and t.databaseId = :db and t.name in :names")
    List<SearchRow> searchNamedRows(@Param("catalog") String catalog, @Param("db") String database,
                                    @Param("names") List<String> names);

    @Query(SEARCH_FIELDS + " and t.id > :after order by t.id")
    List<SearchRow> searchRows(@Param("catalog") String catalog, @Param("after") String after,
                               org.springframework.data.domain.Pageable page);

    Optional<TableEntity> findByCatalogIdAndDatabaseIdAndName(String catalogId, String databaseId, String name);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TableEntity> findLockedById(String id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TableEntity> findLockedByCatalogIdAndDatabaseIdAndName(String catalogId, String databaseId, String name);

    boolean existsByDatabaseIdAndName(String databaseId, String name);

    List<TableEntity> findAllByDatabaseIdOrderByNameAsc(String databaseId);

    List<TableEntity> findAllByCatalogIdOrderByDatabaseIdAscNameAsc(String catalogId);

    /**
     * Iceberg 表的元数据提交：一次**带 CAS 条件**的更新。
     *
     * <p>为什么要一条手写的批量更新，而不是改实体再 {@code save}：JPA 的脏检查只会发出
     * {@code update ... where id = ?}，两个并发提交会互相覆盖，而 Iceberg 的客户端
     * **假定服务端会拒绝过期提交**（它靠 {@code requirements} 做乐观并发，服务端这一侧
     * 若没有对应的一道闸，两个 writer 同时提交时会静默丢掉一次）。
     *
     * <p>CAS 的条件是 {@code metadata_location}：它就是「客户端上次看到的那一份元数据」。
     * 影响 0 行说明期间被别人提交过，调用方据此回 409
     * （{@code CommitFailedException}）。这与优化批次里
     * {@code update ... where id = ? and next_run_at = ?} 抢占是同一个手法，
     * 多副本部署下不引入任何锁组件。
     *
     * <p>{@code expected} 为空表示「这张表还没有元数据文件」——那只会发生在建表那一刻，
     * 而建表走的是 {@code save}（新行插入），因此这里的 {@code null} 分支是防御性的。
     *
     * <p>{@code clearAutomatically = true}：批量更新绕过持久化上下文，同一次事务里
     * 之前 load 出来的实体已经过期，必须清掉，否则后续任何一次脏检查写出旧值，
     * 就会把刚提交的元数据**改回去**。
     *
     * <p><b>{@code updatedBy} 必须由调用方先归一化。</b>批量更新直接发 SQL，不加载实体、
     * 不触发 {@code AuditedEntity} 上的 {@code @PreUpdate}，传进来的字符串原样进
     * {@code varchar(255)}——直接传 {@code RequestContext.principal()}（原始主体名，
     * 可能是整条令牌）会以 {@code Data too long for column 'updated_by'} 失败。
     * 调用方一律用 {@code RequestContext.auditPrincipal()}。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update TableEntity t set"
            + " t.metadataLocation = :metadataLocation,"
            + " t.metadataDoc = :metadataDoc,"
            + " t.tableUuid = :tableUuid,"
            + " t.formatVersion = :formatVersion,"
            + " t.schemaId = :schemaId,"
            + " t.schemaDoc = :schemaDoc,"
            + " t.tableType = :tableType,"
            + " t.path = :path,"
            + " t.latestSnapshotId = :latestSnapshotId,"
            + " t.latestSnapshotUuid = :latestSnapshotUuid,"
            + " t.updatedAt = :updatedAt,"
            + " t.updatedBy = :updatedBy"
            + " where t.id = :id"
            + " and (t.metadataLocation = :expected or (t.metadataLocation is null and :expected is null))")
    int updateIcebergMetadata(@Param("id") String id,
                              @Param("expected") String expectedMetadataLocation,
                              @Param("metadataLocation") String metadataLocation,
                              @Param("metadataDoc") String metadataDoc,
                              @Param("tableUuid") String tableUuid,
                              @Param("formatVersion") Integer formatVersion,
                              @Param("schemaId") long schemaId,
                              @Param("schemaDoc") String schemaDoc,
                              @Param("tableType") String tableType,
                              @Param("path") String path,
                              @Param("latestSnapshotId") Long latestSnapshotId,
                              @Param("latestSnapshotUuid") String latestSnapshotUuid,
                              @Param("updatedAt") long updatedAt,
                              @Param("updatedBy") String updatedBy);
}
