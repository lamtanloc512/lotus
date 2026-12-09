/**
 * Lotus Studio: Lotuspad rebuilt in layers (ADR 0110). Domain, application, infrastructure, UI and
 * boot are packages under {@code lotus.studio}; inner layers never name outer ones.
 */
module lotus.studio {
  requires lotus.kit;
  requires lotus.desktop;
  requires lotus.render;

  exports lotus.studio.boot;
}
