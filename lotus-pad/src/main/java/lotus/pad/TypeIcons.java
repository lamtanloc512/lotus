package lotus.pad;

import lotus.api.Icon;

/**
 * The icons of Java and Kotlin types in the folder panel and the tabs: a disc with the kind's
 * letter cut out (filled even-odd, so a shape inside another is a hole), coloured by the view.
 * Values.
 */
final class TypeIcons {

  private TypeIcons() {}

  private static final String DISC = "M1 8a7 7 0 1 0 14 0a7 7 0 1 0-14 0Z";
  private static final String RING = "M2.6 8a5.4 5.4 0 1 0 10.8 0a5.4 5.4 0 1 0-10.8 0Z";
  private static final String C =
      "M10.7 5.6A3.6 3.6 0 1 0 10.7 10.4L9.4 9.3A1.9 1.9 0 1 1 9.4 6.7Z";
  private static final String I = "M5.6 4.4h4.8v1.6h-1.6v4h1.6v1.6h-4.8v-1.6h1.6v-4h-1.6Z";
  private static final String E = "M5.8 4.4h4.6v1.6h-2.8v1.2h2.4v1.6h-2.4v1.2h2.8v1.6h-4.6Z";
  private static final String R =
      "M5.7 4.4h2.9a2.25 2.25 0 0 1 1 4.27l1.6 2.93h-2l-1.4-2.6h-0.3v2.6h-1.8Z"
          + "M7.5 6v1.6h1.05a0.8 0.8 0 0 0 0-1.6Z";
  private static final String T = "M5 4.4h6v1.6h-2.1v5.6h-1.8v-5.6h-2.1Z";
  private static final String O =
      "M4.4 8a3.6 3.6 0 1 0 7.2 0a3.6 3.6 0 1 0-7.2 0Z"
          + "M6.2 8a1.8 1.8 0 1 0 3.6 0a1.8 1.8 0 1 0-3.6 0Z";
  private static final String AT =
      "M4.4 8a3.6 3.6 0 1 0 7.2 0a3.6 3.6 0 1 0-7.2 0Z"
          + "M5.9 8a2.1 2.1 0 1 0 4.2 0a2.1 2.1 0 1 0-4.2 0Z"
          + "M7 8a1 1 0 1 0 2 0a1 1 0 1 0-2 0Z";

  static final Icon CLASS = Icon.filled("type-class", 16, DISC + C);
  static final Icon ABSTRACT_CLASS = Icon.filled("type-abstract-class", 16, DISC + RING + C);
  static final Icon INTERFACE = Icon.filled("type-interface", 16, DISC + I);
  static final Icon RECORD = Icon.filled("type-record", 16, DISC + R);
  static final Icon ENUM = Icon.filled("type-enum", 16, DISC + E);
  static final Icon ANNOTATION = Icon.filled("type-annotation", 16, DISC + AT);
  static final Icon OBJECT = Icon.filled("type-object", 16, DISC + O);
  static final Icon TEST = Icon.filled("type-test", 16, DISC + T);

  /** The icon of a type's {@code shape}; a class's for a shape that is not a type's. */
  static Icon of(Tree.Shape shape) {
    return switch (shape) {
      case ABSTRACT_CLASS -> ABSTRACT_CLASS;
      case INTERFACE -> INTERFACE;
      case RECORD -> RECORD;
      case ENUM -> ENUM;
      case ANNOTATION -> ANNOTATION;
      case OBJECT -> OBJECT;
      case TEST -> TEST;
      default -> CLASS;
    };
  }
}
