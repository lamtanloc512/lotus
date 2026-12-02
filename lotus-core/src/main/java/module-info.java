/**
 * The lotus-ui core: flexbox layout, hit testing, the tree dump, the headless host and the terminal
 * emulator's pure parser and screen ({@code lotus.core.vt}).
 *
 * <p>Requires only {@code java.base} and {@code lotus.api}. Its public signatures use lotus.api types, so
 * readers of this module read lotus.api too ({@code requires transitive}, implied readability).
 */
module lotus.core {
    requires transitive lotus.api;

    exports lotus.core;
    exports lotus.core.vt;
}
