package lotus.studio.domain.files;

/** How a folder's row of the panel is drawn: by what it is to the build (ADR 0091). */
public enum Shape {
  PLAIN,
  MODULE,
  PACKAGE,
  SOURCE_ROOT,
  TEST_ROOT,
  RESOURCES_ROOT,
  TEST_RESOURCES_ROOT
}
