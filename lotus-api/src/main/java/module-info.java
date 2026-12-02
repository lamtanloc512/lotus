/**
 * Public value types of lotus-ui: nodes, the {@link lotus.api.Ui} factory, styles, commands and programs.
 *
 * <p>Everything here is an immutable value. Besides {@code java.base} it reads only {@code lotus.motion},
 * whose {@code Spring} a style names for its transitions.
 */
module lotus.api {
    requires transitive lotus.motion;

    exports lotus.api;
}
