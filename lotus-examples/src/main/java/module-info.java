/** Sample lotus-ui apps and a gallery that renders them to PNG. */
module lotus.examples {
    requires transitive lotus.render; // the examples expose lotus.api types (Color, Node, Program)
    requires transitive lotus.kit;

    exports lotus.examples;
}
