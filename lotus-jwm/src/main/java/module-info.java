/**
 * Windows, input, the display link and the GPU layers: JWM kept in this repository (ADR 0069). The native library
 * for the running OS is loaded from the jar's root by {@code io.github.humbleui.jwm.impl.Library}.
 */
module lotus.jwm {
    requires transitive io.github.humbleui.types;
    requires io.github.humbleui.skija.shared;
    requires static lombok;
    requires static org.jetbrains.annotations;

    exports io.github.humbleui.jwm;
    exports io.github.humbleui.jwm.impl;
    exports io.github.humbleui.jwm.skija;
}
