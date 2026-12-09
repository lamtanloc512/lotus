package lotus.studio;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import lotus.studio.application.Handler;
import lotus.studio.application.Performer;
import lotus.studio.application.Reaction;

/**
 * The layers of ADR 0110, checked on the compiled classes: inner layers never use outer ones;
 * domain, application and UI do no I/O; performers live in infrastructure; handlers and reactions
 * hold no state.
 */
@AnalyzeClasses(packages = "lotus.studio", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

  @ArchTest
  static final ArchRule LAYERS =
      layeredArchitecture()
          .consideringOnlyDependenciesInLayers()
          .layer("Domain")
          .definedBy("lotus.studio.domain..")
          .layer("Application")
          .definedBy("lotus.studio.application..")
          .layer("Infrastructure")
          .definedBy("lotus.studio.infrastructure..")
          .layer("UI")
          .definedBy("lotus.studio.ui..")
          .layer("Boot")
          .definedBy("lotus.studio.boot..")
          .whereLayer("Boot")
          .mayNotBeAccessedByAnyLayer()
          .whereLayer("Infrastructure")
          .mayOnlyBeAccessedByLayers("Boot")
          .whereLayer("UI")
          .mayOnlyBeAccessedByLayers("Boot")
          .whereLayer("Application")
          .mayOnlyBeAccessedByLayers("Infrastructure", "Boot")
          .whereLayer("Domain")
          .mayOnlyBeAccessedByLayers("Application", "Infrastructure", "UI", "Boot");

  @ArchTest
  static final ArchRule PURE_LAYERS_DO_NO_IO =
      noClasses()
          .that()
          .resideInAnyPackage(
              "lotus.studio.domain..", "lotus.studio.application..", "lotus.studio.ui..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("java.net..", "java.nio.channels..")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.nio.file.Files")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.lang.ProcessBuilder")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.io.FileInputStream")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.io.FileOutputStream")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.io.RandomAccessFile")
          .because("I/O belongs to infrastructure's performers (ADR 0110)");

  @ArchTest
  static final ArchRule PERFORMERS_ARE_INFRASTRUCTURE =
      classes()
          .that()
          .implement(Performer.class)
          .should()
          .resideInAPackage("lotus.studio.infrastructure..");

  @ArchTest
  static final ArchRule HANDLERS_AND_REACTIONS_HOLD_NOTHING =
      fields()
          .that()
          .areDeclaredInClassesThat()
          .implement(Handler.class)
          .or()
          .areDeclaredInClassesThat()
          .implement(Reaction.class)
          .should()
          .beStatic()
          .allowEmptyShould(true);
}
