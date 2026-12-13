package com.ota;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

@AnalyzeClasses(packages = "com.ota", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    private static final String[] PARSER_AND_HTTP_PACKAGES = {
        "tools.jackson..",
        "com.fasterxml..",
        "javax.xml..",
        "jakarta.xml..",
        "org.springframework.web..",
    };

    @ArchTest
    static final ArchRule domainDoesNotDependOnInfrastructure =
            noClasses().that().resideInAPackage("com.ota.domain..")
                    .should().dependOnClassesThat().resideInAPackage("com.ota.infrastructure..");

    @ArchTest
    static final ArchRule domainDoesNotDependOnSpring =
            noClasses().that().resideInAPackage("com.ota.domain..")
                    .should().dependOnClassesThat().resideInAPackage("org.springframework..");

    @ArchTest
    static final ArchRule domainDoesNotDependOnParsersOrHttp =
            noClasses().that().resideInAPackage("com.ota.domain..")
                    .should().dependOnClassesThat().resideInAnyPackage(PARSER_AND_HTTP_PACKAGES);

    @ArchTest
    static final ArchRule domainDoesNotDependOnPersistenceTechnology =
            noClasses().that().resideInAPackage("com.ota.domain..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "org.postgresql..",
                            "org.flywaydb..",
                            "com.zaxxer..",
                            "org.springframework.jdbc..");

    // Phrased on the classes outside infrastructure (the domain and the application
    // class always exist), so it stays meaningful without allowEmptyShould.
    @ArchTest
    static final ArchRule parsersAndHttpClientsAreConfinedToInfrastructure =
            noClasses().that().resideOutsideOfPackage("com.ota.infrastructure..")
                    .should().dependOnClassesThat().resideInAnyPackage(PARSER_AND_HTTP_PACKAGES)
                    .orShould().dependOnClassesThat().resideInAnyPackage(
                            "org.springframework.web.client..",
                            "org.springframework.web.service..");

    // The web adapter exposes its own DTOs; domain types are mapped internally.
    @ArchTest
    static final ArchRule webPublicMethodsDoNotReturnDomainTypes =
            methods().that().arePublic()
                    .and().areDeclaredInClassesThat().resideInAPackage("com.ota.infrastructure.web..")
                    // ParsedSearch is a package-private carrier between the parser and the controller.
                    .and().areDeclaredInClassesThat().doNotHaveFullyQualifiedName(
                            "com.ota.infrastructure.web.SearchRequestParser$ParsedSearch")
                    .should().notHaveRawReturnType(resideInAPackage("com.ota.domain.."));

    // Guards against the domain package being deleted or renamed. The package is
    // documented by package-info.java, which javac does not compile to a class
    // when it has no annotations, so the check looks at the source tree.
    @Test
    void domainPackageExists() {
        assertThat(Path.of("src/main/java/com/ota/domain/package-info.java")).exists();
        assertThat(Files.isDirectory(Path.of("src/main/java/com/ota/domain"))).isTrue();
    }
}
