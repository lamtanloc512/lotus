/**
 * Runs a lotus-ui program in a real window: JWM opens the window and delivers input, Skia draws through the
 * GPU (Metal on macOS, Direct3D 12 on Windows, OpenGL on Linux).
 */
module lotus.desktop {
    requires transitive lotus.render;
    requires lotus.jwm;
    requires io.github.humbleui.types;

    exports lotus.desktop;
}
