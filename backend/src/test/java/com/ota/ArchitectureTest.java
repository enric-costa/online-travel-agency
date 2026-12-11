package com.ota;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

@AnalyzeClasses(packages = "com.ota", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    // The domain has no classes yet, so the rules are allowed to match nothing.
    // They start guarding once the domain gains code (spec 002).
    @ArchTest
    static final ArchRule domainDoesNotDependOnInfrastructure =
            noClasses().that().resideInAPackage("com.ota.domain..")
                    .should().dependOnClassesThat().resideInAPackage("com.ota.infrastructure..")
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule domainDoesNotDependOnSpring =
            noClasses().that().resideInAPackage("com.ota.domain..")
                    .should().dependOnClassesThat().resideInAPackage("org.springframework..")
                    .allowEmptyShould(true);

    // Guards against the domain package being deleted or renamed. The package is
    // documented by package-info.java, which javac does not compile to a class
    // when it has no annotations, so the check looks at the source tree.
    @Test
    void domainPackageExists() {
        assertThat(Path.of("src/main/java/com/ota/domain/package-info.java")).exists();
        assertThat(Files.isDirectory(Path.of("src/main/java/com/ota/domain"))).isTrue();
    }
}
