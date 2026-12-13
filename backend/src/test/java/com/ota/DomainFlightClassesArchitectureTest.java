package com.ota;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** The single flight classes live in the domain and stay free of infrastructure and framework types (10.7). */
@AnalyzeClasses(packages = "com.ota", importOptions = ImportOption.DoNotIncludeTests.class)
class DomainFlightClassesArchitectureTest {

    private static final String[] FLIGHT_CLASSES = {
        "com.ota.domain.SingleFlight",
        "com.ota.domain.FlightWaitTimeoutException",
        "com.ota.domain.FlightOutcome",
    };

    @ArchTest
    static final ArchRule flightClassesAreInTheDomain =
            classes().that().haveFullyQualifiedName("com.ota.domain.SingleFlight")
                    .or().haveFullyQualifiedName("com.ota.domain.FlightWaitTimeoutException")
                    .or().haveFullyQualifiedName("com.ota.domain.FlightOutcome")
                    .should().resideInAPackage("com.ota.domain");

    @ArchTest
    static final ArchRule flightClassesDoNotDependOnInfrastructureOrSpring =
            noClasses().that().haveFullyQualifiedName("com.ota.domain.SingleFlight")
                    .or().haveFullyQualifiedName("com.ota.domain.FlightWaitTimeoutException")
                    .or().haveFullyQualifiedName("com.ota.domain.FlightOutcome")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.ota.infrastructure..", "org.springframework..", "tools.jackson..",
                            "com.fasterxml..", "org.postgresql..", "com.zaxxer..");

    @ArchTest
    static final ArchRule flightClassesAreNotUsedByInfrastructureExceptTheExceptionHandler =
            noClasses().that().resideInAPackage("com.ota.infrastructure..")
                    .and().doNotHaveFullyQualifiedName("com.ota.infrastructure.web.ItinerariesExceptionHandler")
                    .should().dependOnClassesThat().haveFullyQualifiedName(FLIGHT_CLASSES[0])
                    .orShould().dependOnClassesThat().haveFullyQualifiedName(FLIGHT_CLASSES[2]);
}
