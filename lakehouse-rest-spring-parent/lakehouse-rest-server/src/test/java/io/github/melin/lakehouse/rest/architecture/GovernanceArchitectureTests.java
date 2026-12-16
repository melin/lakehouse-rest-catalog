package io.github.melin.lakehouse.rest.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.cycle_detection.CycleDetector;
import com.tngtech.archunit.library.cycle_detection.Edge;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Set;
import java.util.TreeSet;

@AnalyzeClasses(packages = "io.github.melin.lakehouse.rest", importOptions = ImportOption.DoNotIncludeTests.class)
class GovernanceArchitectureTests {
    private static final String ROOT = "io.github.melin.lakehouse.rest.";

    // 同一能力横跨多个 Maven 模块和技术层。嵌套类型跟随外层类，公共基础设施不参与分组。
    private enum Capability {
        QUALITY("Quality"),
        POLICY("PolicyExpression", "DataPolicy", "ColumnMask", "TagMask"),
        LINEAGE("Lineage"),
        SENSITIVITY("Sensitive", "Sensitivity", "ColumnTag", "BuiltinSensitive"),
        SCAN,
        OPTIMIZATION("Optimization", "TableOptimization", "IcebergOptimization", "LanceOptimization"),
        EXECUTION("ExecutionCluster", "CatalogExecutionCluster");

        private final String[] prefixes;

        Capability(String... prefixes) {
            this.prefixes = prefixes;
        }

        static Capability of(JavaClass type) {
            if (!type.getName().startsWith(ROOT)) {
                return null;
            }
            String pkg = type.getPackageName();
            if (pkg.equals(ROOT + "scan") || pkg.startsWith(ROOT + "scan.")) return SCAN;
            if (pkg.equals(ROOT + "service.exec") || pkg.startsWith(ROOT + "service.exec.")) return EXECUTION;
            String name = type.getName().substring(pkg.length() + 1);
            for (var group : values()) {
                for (String prefix : group.prefixes) {
                    if (name.startsWith(prefix)) return group;
                }
            }
            return null;
        }
    }

    @ArchTest
    static final ArchRule engineIndependent = noClasses()
            .that(describe("质量规则、策略、血缘与扫描内核", type -> {
                Capability group = Capability.of(type);
                return group == Capability.QUALITY || group == Capability.POLICY
                        || group == Capability.LINEAGE || group == Capability.SCAN;
            }))
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.apache.spark..", "org.apache.flink..", "io.trino..");

    @ArchTest
    static final ArchRule formatIndependent = noClasses()
            .that(describe("通用治理代码", type -> Capability.of(type) != null))
            .should().dependOnClassesThat().resideInAnyPackage(
                    ROOT + "paimon..", ROOT + "iceberg..", ROOT + "lance..",
                    "org.apache.paimon..", "org.apache.iceberg..", "org.lance..", "com.lancedb..");

    @ArchTest
    static final ArchRule scanKernel = noClasses().that().resideInAPackage(ROOT + "scan..")
            .should().dependOnClassesThat().resideOutsideOfPackages("java..", ROOT + "scan..");

    // 对业务分组建图，同时保留实际类对，防止已有环路掩盖同方向的新增依赖。
    // 血缘可见性 → 标签脱敏 → 敏感数据传播 → 血缘。消除环路后删除相应类对。
    private static final Set<String> EXISTING_CYCLE = Set.of(
            "service.LineageService -> service.DataPolicyService",
            "service.LineageService -> service.DataPolicyService$PreviewPolicy",
            "service.SensitivityLifecycleListener -> support.LineageRefs",
            "service.SensitivityLifecycleListener -> support.LineageRefs$Parsed",
            "service.SensitivityPropagationService -> domain.entity.LineageColumnEdgeEntity",
            "service.SensitivityPropagationService -> domain.repo.LineageColumnEdgeRepository",
            "service.SensitivityPropagationService -> support.LineageRefs",
            "service.SensitivityPropagationService -> support.LineageRefs$Parsed",
            "service.TagMaskBindingService -> dto.SensitivityDtos$TagMaskBinding",
            "service.TagMaskBindingService -> dto.SensitivityDtos$TagMaskBindingList",
            "service.TagMaskBindingService -> dto.SensitivityDtos$TagMaskBindingUpsertRequest",
            "service.TagMaskExpander -> domain.entity.ColumnTagEntity",
            "service.TagMaskExpander -> domain.repo.ColumnTagRepository",
            "service.TagMaskExpander$Candidate -> domain.entity.ColumnTagEntity",
            "web.TagMaskBindingController -> dto.SensitivityDtos$TagMaskBinding",
            "web.TagMaskBindingController -> dto.SensitivityDtos$TagMaskBindingList",
            "web.TagMaskBindingController -> dto.SensitivityDtos$TagMaskBindingUpsertRequest");

    @ArchTest
    static void noNewBusinessCycles(JavaClasses classes) {
        var groups = EnumSet.noneOf(Capability.class);
        var links = new HashMap<Edge<Capability>, Set<String>>();
        for (var type : classes) {
            Capability from = Capability.of(type);
            if (from == null) continue;
            groups.add(from);
            for (var dependency : type.getDirectDependenciesFromSelf()) {
                var target = dependency.getTargetClass();
                Capability to = Capability.of(target);
                if (to == null || from == to) continue;
                String pair = type.getName().substring(ROOT.length()) + " -> "
                        + target.getName().substring(ROOT.length());
                links.computeIfAbsent(Edge.create(from, to), key -> new TreeSet<>()).add(pair);
            }
        }
        if (!groups.equals(EnumSet.allOf(Capability.class))) {
            throw new AssertionError("未扫描到业务分组 " + EnumSet.complementOf(groups));
        }
        var cycles = CycleDetector.detectCycles(groups, links.keySet());
        if (cycles.maxNumberOfCyclesReached()) {
            throw new AssertionError("循环依赖超出检测上限");
        }
        var actual = new TreeSet<String>();
        for (var cycle : cycles) {
            for (var edge : cycle.getEdges()) {
                actual.addAll(links.get(edge));
            }
        }
        var obsolete = new TreeSet<>(EXISTING_CYCLE);
        obsolete.removeAll(actual);
        actual.removeAll(EXISTING_CYCLE);
        if (!actual.isEmpty() || !obsolete.isEmpty()) {
            throw new AssertionError("业务环路新增依赖 " + actual + "，可删除例外 " + obsolete);
        }
    }
}
