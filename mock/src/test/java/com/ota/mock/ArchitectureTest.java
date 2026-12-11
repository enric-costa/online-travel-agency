package com.ota.mock;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

@AnalyzeClasses(packages = "com.ota.mock", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule domainDoesNotDependOnInfrastructure =
            noClasses().that().resideInAPackage("com.ota.mock.domain..")
                    .should().dependOnClassesThat().resideInAPackage("com.ota.mock.infrastructure..");

    @ArchTest
    static final ArchRule domainDoesNotDependOnSpring =
            noClasses().that().resideInAPackage("com.ota.mock.domain..")
                    .should().dependOnClassesThat().resideInAPackage("org.springframework..");

    @ArchTest
    static final ArchRule domainDoesNotDependOnJackson =
            noClasses().that().resideInAPackage("com.ota.mock.domain..")
                    .should().dependOnClassesThat().resideInAnyPackage("tools.jackson..", "com.fasterxml..");

    @ArchTest
    static final ArchRule domainDoesNotDependOnXml =
            noClasses().that().resideInAPackage("com.ota.mock.domain..")
                    .should().dependOnClassesThat().resideInAnyPackage("javax.xml..", "jakarta.xml..");

    // Guards against the domain package being deleted or renamed. package-info.java is not
    // compiled to a class, so the check looks at the source tree.
    @Test
    void domainPackageExists() {
        Path domain = Path.of("src/main/java/com/ota/mock/domain");
        assertThat(Files.isDirectory(domain)).isTrue();
        assertThat(domain.resolve("package-info.java")).exists();
    }
}
