/**
 * The Auvyx design system for lotus-ui: the default tokens of the Auvyx components as a {@link lotus.kit.Theme},
 * its type scale, its three bundled typefaces, and components built from lotus.api nodes.
 *
 * <p>Pure: depends only on lotus.api, so views built with it run and test headlessly.
 */
module lotus.kit {
    requires transitive lotus.api;

    exports lotus.kit;
}
