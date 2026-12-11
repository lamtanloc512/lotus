; Lotuspad's colours for Java (tree-sitter-java 0.23.5). Capture names are TextMate scopes, so a
; syntax theme colours them as it colours the lexers' tokens. Where captures overlap, the smallest
; node wins, then the later pattern: general cases come first, refinements after.

(line_comment) @comment.line
(block_comment) @comment.block

[
  (string_literal)
  (character_literal)
] @string.quoted
(escape_sequence) @constant.character.escape

[
  (decimal_integer_literal)
  (hex_integer_literal)
  (octal_integer_literal)
  (binary_integer_literal)
  (decimal_floating_point_literal)
  (hex_floating_point_literal)
] @constant.numeric

[
  (true)
  (false)
  (null_literal)
] @constant.language

[
  (this)
  (super)
] @variable.language

[
  (integral_type)
  (floating_point_type)
  (boolean_type)
  (void_type)
] @storage.type.primitive

(type_identifier) @entity.name.type

(class_declaration name: (identifier) @entity.name.type)
(interface_declaration name: (identifier) @entity.name.type)
(enum_declaration name: (identifier) @entity.name.type)
(record_declaration name: (identifier) @entity.name.type)
(annotation_type_declaration name: (identifier) @entity.name.type)
(constructor_declaration name: (identifier) @entity.name.type)

(method_declaration name: (identifier) @entity.name.function)
(method_invocation name: (identifier) @entity.name.function)

((identifier) @variable.other.constant
  (#match? @variable.other.constant "^_*[A-Z][A-Z0-9_]+$"))

((field_access object: (identifier) @entity.name.type)
  (#match? @entity.name.type "^[A-Z]"))
((method_invocation object: (identifier) @entity.name.type)
  (#match? @entity.name.type "^[A-Z]"))

(marker_annotation "@" @storage.type.annotation name: (_) @storage.type.annotation)
(annotation "@" @storage.type.annotation name: (_) @storage.type.annotation)

[
  "abstract" "assert" "break" "case" "catch" "class" "continue" "default" "do" "else" "enum"
  "exports" "extends" "final" "finally" "for" "if" "implements" "import" "instanceof"
  "interface" "@interface" "module" "native" "new" "non-sealed" "open" "opens" "package"
  "permits" "private" "protected" "provides" "public" "record" "requires" "return" "sealed"
  "static" "strictfp" "switch" "synchronized" "throw" "throws" "to" "transient" "transitive"
  "try" "uses" "volatile" "when" "while" "with" "yield"
] @keyword.control
