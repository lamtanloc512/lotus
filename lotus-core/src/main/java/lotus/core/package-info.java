/**
 * Layout, hit testing, the tree dump and the headless host.
 *
 * <p>The frame runs in typed phases: {@link lotus.api.Program#render} gives a {@link
 * lotus.api.Node}; {@link lotus.core.Layout#measure} turns it into a {@link lotus.core.Measured},
 * the only input {@link lotus.core.HitTest} and {@link lotus.core.TreeDump} accept. {@link
 * lotus.core.Headless} drives the loop without a window.
 *
 * <p>Everything here is pure and immutable except {@link lotus.core.Headless}, which is
 * single-threaded.
 */
package lotus.core;
