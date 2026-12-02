/** Sample lotus-ui apps, a gallery that renders them to PNG, and a demo that opens them in a window. */
module lotus.examples {
    requires transitive lotus.render; // the examples expose lotus.api types (Color, Node, Program)
    requires transitive lotus.kit;
    requires lotus.desktop;

    exports lotus.examples;
}
