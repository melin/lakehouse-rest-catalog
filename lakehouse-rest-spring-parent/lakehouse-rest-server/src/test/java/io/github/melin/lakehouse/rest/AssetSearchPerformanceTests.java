package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.*;
import io.github.melin.lakehouse.rest.domain.repo.*;
import io.github.melin.lakehouse.rest.lance.LanceManifestFixture;
import io.github.melin.lakehouse.rest.lance.service.LanceCatalogSupport;
import io.github.melin.lakehouse.rest.service.AssetSearchService;
import io.github.melin.lakehouse.rest.service.AssetSearchService.*;
import io.github.melin.lakehouse.rest.support.Json;
import jakarta.persistence.EntityManagerFactory;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(properties = {"lakehouse.rest.authorization.enabled=true",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.datasource.url=jdbc:h2:mem:searchbench;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"})
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "search.benchmark", matches = "true")
class AssetSearchPerformanceTests {
    @Autowired ColumnTagRepository tags;
    @Autowired CatalogRepository catalogs;
    @Autowired DatabaseRepository databases;
    @Autowired TableRepository tables;
    @Autowired PermissionAssignmentRepository grants;
    @Autowired AssetSearchService search;
    @Autowired EntityManagerFactory emf;
    @MockitoSpyBean LanceCatalogSupport lance;
    @TempDir Path root;
    private final AtomicInteger reads = new AtomicInteger();

    @AfterEach void clear() { RequestContext.clear(); }

    @Test void largeCatalog() throws Exception {
        doAnswer(invocation -> {
            reads.incrementAndGet();
            return invocation.callRealMethod();
        }).when(lance).manifest(any(), any());
        for (String format : List.of("PAIMON", "ICEBERG", "LANCE")) {
            String id = "bench_" + format.toLowerCase(Locale.ROOT);
            var catalog = new CatalogEntity();
            catalog.setId(id);
            catalog.setPrefix(id);
            catalog.setCatalogFormat(format);
            catalog.setWarehouse(root.toUri().toString());
            catalog.setAllowedLocations(List.of(catalog.getWarehouse()));
            catalog.markCreated("root", 1);
            catalogs.save(catalog);
            var db = new DatabaseEntity();
            db.setId(id);
            db.setName("dw");
            db.setCatalogId(id);
            db.markCreated("root", 1);
            databases.save(db);
            var grant = new PermissionAssignmentEntity();
            grant.setId(id);
            grant.setCatalogId(id);
            grant.setResourceType("TABLE");
            grant.setDatabaseName("dw");
            grant.setObjectName("orders_0");
            grant.setAccess("SELECT");
            grant.setPrincipal("reader");
            grants.save(grant);
            var rows = new ArrayList<TableEntity>();
            boolean external = format.equals("LANCE");
            for (int i = 0; i < (external ? 100 : 2000); i++) {
                var t = new TableEntity();
                t.setName("orders_" + i);
                t.setId(id + i);
                t.setCatalogId(id);
                t.setDatabaseId(id);
                t.setTableType(format);
                t.markCreated("root", 1);
                if (external) {
                    Path dir = root.resolve(t.getName());
                    Files.write(Files.createDirectories(dir.resolve("_versions")).resolve("1.manifest"),
                            LanceManifestFixture.manifest(1, null,
                                    List.of(new LanceManifestFixture.FieldSpec(2,"amount",1,0,"int64",false)),0,0));
                    t.setPath(dir.toUri().toString());
                } else {
                    t.setSchemaDoc("""
                            {"fields":[{"id":1,"name":"amount","type":"int"}],"comment":"销售"}
                            """);
                }
                rows.add(t);
            }
            tables.saveAll(rows);
        }
        measure("root", Kind.TABLE, "orders", 0, 4100);
        measure("root", Kind.TABLE, "orders", 3000, 4100);
        measure("reader", Kind.COLUMN, "amount", 0, 3);
        measure("root", Kind.TAG, "none", 0, 0);
        measure("root", null, "amount", 0, 4100);
        var labels = new ArrayList<ColumnTagEntity>();
        for (int i = 0; i < 100; i++) {
            for (int j = 0; j < 10; j++) {
                var label = new ColumnTagEntity();
                label.setCatalogName("bench_lance");
                label.setDatabaseName("dw");
                label.setTableName("orders_" + i);
                label.setColumnName("amount");
                label.setColumnRefHash(io.github.melin.lakehouse.rest.scan.ColumnRefs.hash(
                        "bench_lance", "dw", label.getTableName(), "amount"));
                label.setTagKey("classification_" + j);
                label.setTagValue("batch_" + i + "_end");
                label.markCreated("root", 1L);
                labels.add(label);
            }
        }
        tags.saveAll(labels);
        measure("root", Kind.TAG, "nonexistent", 0, 0);
        assertEquals(0, reads.get());
        measure("root", Kind.TAG, "batch_42_end", 0, 10);
        assertEquals(1, reads.get());
    }

    private void measure(String user, Kind kind, String keyword, int offset, int expected) {
        RequestContext.setPrincipal(user);
        var query = new Query(keyword, kind, null, null, null, offset, 20);
        var stats = emf.unwrap(SessionFactory.class).getStatistics();
        var memory = ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long thread = Thread.currentThread().getId();
        var warm = search.search(query);
        assertEquals(expected, warm.total());
        long[] nanos = new long[5], bytes = new long[5];
        for (int i = 0; i < nanos.length; i++) {
            reads.set(0);
            stats.clear();
            long before = memory.getThreadAllocatedBytes(thread);
            long start = System.nanoTime();
            var result = search.search(query);
            nanos[i] = System.nanoTime() - start;
            bytes[i] = memory.getThreadAllocatedBytes(thread) - before;
            assertEquals(warm, result);
        }
        Arrays.sort(nanos);
        Arrays.sort(bytes);
        System.out.printf(Locale.ROOT, "BENCH %s %s %d %.2fms %.2fMiB sql=%d manifests=%d hash=%d%n",
                user, kind, offset, nanos[2] / 1e6, bytes[2] / 1048576d, stats.getPrepareStatementCount(),
                reads.get(), Json.write(warm).hashCode());
    }
}
