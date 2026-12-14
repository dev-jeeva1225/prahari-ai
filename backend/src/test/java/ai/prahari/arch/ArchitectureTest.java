package ai.prahari.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Structural rules. The PII and entity-guard logic is pure Java so it can be tested and reasoned
 * about in isolation; the public gateway controller goes through services, never repositories.
 * (Admin controllers do read repositories directly for simple CRUD views, so they are not covered.)
 */
@AnalyzeClasses(packages = "ai.prahari", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule piiIsFrameworkFree = noClasses()
            .that().resideInAPackage("ai.prahari.pii..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "jakarta..");

    @ArchTest
    static final ArchRule entityGuardIsFrameworkFree = noClasses()
            .that().haveFullyQualifiedName("ai.prahari.cache.EntityFingerprint")
            .or().haveFullyQualifiedName("ai.prahari.cache.ContentGuard")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "jakarta..");

    @ArchTest
    static final ArchRule gatewayWebDoesNotUseRepositories = noClasses()
            .that().resideInAPackage("ai.prahari.gateway..")
            .should().dependOnClassesThat().haveSimpleNameEndingWith("Repository");

    @ArchTest
    static final ArchRule coreDoesNotDependOnAdmin = noClasses()
            .that().resideInAnyPackage("ai.prahari.gateway..", "ai.prahari.pii..", "ai.prahari.cache..",
                    "ai.prahari.provider..", "ai.prahari.budget..", "ai.prahari.ratelimit..")
            .should().dependOnClassesThat().resideInAnyPackage("ai.prahari.admin..", "ai.prahari.demo..", "ai.prahari.ask..");
}
