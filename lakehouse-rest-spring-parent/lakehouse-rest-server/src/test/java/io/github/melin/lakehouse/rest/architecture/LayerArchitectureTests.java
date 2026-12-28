// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Controller;

@AnalyzeClasses(packages = "io.github.melin.lakehouse.rest", importOptions = ImportOption.DoNotIncludeTests.class)
class LayerArchitectureTests {
    private static final String ROOT = "io.github.melin.lakehouse.rest.";
    private static final String REPOS = ROOT + "domain.repo.";

    @ArchTest
    static final ArchRule entities = noClasses().that().resideInAPackage("..domain.entity..")
            .should().dependOnClassesThat().resideInAnyPackage("..service..", "..web..", "..domain.repo..");

    @ArchTest
    static final ArchRule repositories = noClasses().that().resideInAPackage("..domain.repo..")
            .should().dependOnClassesThat().resideInAnyPackage("..service..", "..web..");

    @ArchTest
    static final ArchRule services = noClasses().that().resideInAPackage("..service..")
            .should().dependOnClassesThat().resideInAPackage("..web..")
            .orShould().dependOnClassesThat().areAnnotatedWith(Controller.class)
            .orShould().dependOnClassesThat().areMetaAnnotatedWith(Controller.class);

    @ArchTest
    static final ArchRule dtos = noClasses().that().resideInAPackage("..dto..")
            .should().dependOnClassesThat().resideInAPackage("..domain.repo..");

    // 精确到类对。移除依赖时同时删除对应项，避免旧例外被复用。
    private static final Set<String> EXISTING = Set.of(
            "ConsoleAuthController -> PrincipalRepository",
            "OptimizationController -> CatalogRepository",
            "QualityRuleController -> CatalogRepository",
            "QualityRuleController -> DatabaseRepository",
            "QualityRuleController -> QualityRuleVersionRepository",
            "QualityRuleController -> TableRepository",
            "QualityRunController -> CatalogRepository",
            "QualityRunController -> DatabaseRepository",
            "QualityRunController -> QualityRuleVersionRepository",
            "QualityRunController -> QualityRunRepository");

    @ArchTest
    static void controllerRepositoryEdges(JavaClasses classes) {
        var actual = new TreeSet<String>();
        for (var type : classes) {
            if (!type.getSimpleName().endsWith("Controller")
                    && !type.isAnnotatedWith(Controller.class)
                    && !type.isMetaAnnotatedWith(Controller.class)) {
                continue;
            }
            for (var dependency : type.getDirectDependenciesFromSelf()) {
                String target = dependency.getTargetClass().getName();
                if (target.startsWith(REPOS)) {
                    String from = type.getPackageName().equals(ROOT + "web")
                            ? type.getSimpleName() : type.getName();
                    actual.add(from + " -> " + target.substring(REPOS.length()));
                }
            }
        }
        var added = new TreeSet<>(actual);
        added.removeAll(EXISTING);
        var obsolete = new TreeSet<>(EXISTING);
        obsolete.removeAll(actual);
        if (!added.isEmpty() || !obsolete.isEmpty()) {
            throw new AssertionError("新增 Controller → Repository 依赖 " + added + "，可删除例外 " + obsolete);
        }
    }
}
