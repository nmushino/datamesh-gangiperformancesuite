package io.quarkusdroneshop;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * パッケージ設計の規則。
 * domain はビジネスの言葉と規則、infrastructure は HTTP、ファイル、外部サービスとのやり取りを受け持つ。
 */
@AnalyzeClasses(packages = "io.quarkusdroneshop", importOptions = ImportOption.DoNotIncludeTests.class)
public class ArchitectureTest {

    private static final String DOMAIN = "io.quarkusdroneshop.gangi.domain..";

    @ArchTest
    static final ArchRule ドメイン層はインフラ層に依存しない = noClasses()
            .that().resideInAPackage(DOMAIN)
            .should().dependOnClassesThat().resideInAPackage("..infrastructure..");

    @ArchTest
    static final ArchRule ドメイン層はフレームワークと通信とファイルを使わない = noClasses()
            .that().resideInAPackage(DOMAIN)
            .should().dependOnClassesThat().resideInAnyPackage(
                    "jakarta..", "io.quarkus..", "io.smallrye..", "io.vertx..", "org.eclipse.microprofile..",
                    "java.net.http..", "java.nio.file..");

    @ArchTest
    static final ArchRule 全てのクラスはドメイン層かインフラ層に置く = classes()
            .should().resideInAnyPackage(DOMAIN, "io.quarkusdroneshop.gangi.infrastructure..");

    @ArchTest
    static final ArchRule APIはwebに置く = classes()
            .that().haveSimpleNameEndingWith("Resource")
            .should().resideInAPackage("..infrastructure.web..");

    @ArchTest
    static final ArchRule webは他のパッケージから使わない = noClasses()
            .that().resideOutsideOfPackage("..infrastructure.web..")
            .should().dependOnClassesThat().resideInAPackage("..infrastructure.web..");

    @ArchTest
    static final ArchRule パッケージ間に循環依存がない = slices()
            .matching("io.quarkusdroneshop.gangi.(*).(*)..")
            .should().beFreeOfCycles();
}
