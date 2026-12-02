/**
 * The public vocabulary of a lotus-ui program.
 *
 * <p>A program is a {@link lotus.api.Program}: an initial state, a pure view {@code (state, ui) -> node}
 * and a pure update {@code (state, message) -> next}. Views build {@link lotus.api.Node} trees through a
 * {@link lotus.api.Ui}; handlers produce messages; effects are {@link lotus.api.Cmd} values that only the
 * runtime executes.
 *
 * <p>Every type in this package is immutable and thread-safe.
 */
package lotus.api;
