// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import java.util.List;

@AnalyzeClasses(packages = "io.github.melin.lakehouse.rest", importOptions = ImportOption.DoNotIncludeTests.class)
class ProtocolIsolationTests {
    private static final String ROOT = "io.github.melin.lakehouse.rest.";

    // 模块共用包树，用标志类所在的 classes 目录或 JAR 确定 core 的实际边界。
    private static String artifact(JavaClass type) {
        String location = type.getSource().orElseThrow().getUri().toString();
        String path = type.getName().replace('.', '/') + ".class";
        if (!location.endsWith(path)) {
            throw new AssertionError("无法定位构建产物 " + location);
        }
        return location.substring(0, location.length() - path.length());
    }

    @ArchTest
    static void coreIsFormatNeutral(JavaClasses classes) {
        String core = artifact(classes.get(ROOT + "domain.entity.CatalogEntity"));
        noClasses().that(describe("core 模块", type -> artifact(type).equals(core)))
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.apache.paimon..", "org.apache.iceberg..", "org.lance..", "com.lancedb..",
                        ROOT + "paimon..", ROOT + "iceberg..", ROOT + "lance..")
                .check(classes);
    }

    @ArchTest
    static void protocolsAreIndependent(JavaClasses classes) {
        var protocols = List.of("paimon", "iceberg", "lance");
        for (String protocol : protocols) {
            String[] others = protocols.stream().filter(other -> !other.equals(protocol))
                    .map(other -> ROOT + other + "..").toArray(String[]::new);
            noClasses().that().resideInAPackage(ROOT + protocol + "..")
                    .should().dependOnClassesThat().resideInAnyPackage(others)
                    .check(classes);
        }
    }
}
