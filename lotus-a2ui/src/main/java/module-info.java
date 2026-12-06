/**
 * A2UI surfaces as values and as views: the messages an agent writes ({@link lotus.a2ui.Surface#read}) folded into
 * one surface, drawn with the lotus.kit components ({@link lotus.a2ui.SurfaceView}), and what the user does on it as
 * data ({@link lotus.a2ui.Signal}).
 *
 * <p>Pure: depends only on lotus.kit (and so lotus.api), so a surface reads, draws and tests headlessly.
 */
module lotus.a2ui {
    requires transitive lotus.kit;

    exports lotus.a2ui;
}
