package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.core.Headless;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures of the Trajectory and Statistics tabs on a realistic run, light and dark, at 1920 by
 * 1080: the whole run, a search, the turns folded, and one turn's steps open. {@code main(dir)}
 * writes them as PNG. Until the tab row is merged, each tab fills the window.
 */
final class TrajectoryShots {

  private TrajectoryShots() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/trajectory-shots");
    Files.createDirectories(out);
    var session = TrajectoryFixtures.realistic();
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var trajectory =
            TrajectoryFixtures.launch(session, TrajectoryFixtures.Tab.TRAJECTORY, theme, text);
        write(out, "trajectory" + suffix, trajectory, text, theme);
        trajectory.send(new TrajectoryView.Search("execute")).settle();
        write(out, "trajectory-search" + suffix, trajectory, text, theme);
        trajectory.send(new TrajectoryView.Search("")).settle();
        trajectory.send(new TrajectoryView.Toggle(Trajectory.Kind.TURN)).settle();
        trajectory.send(new TrajectoryView.Toggle(Trajectory.Kind.CALL)).settle();
        write(out, "trajectory-subcalls" + suffix, trajectory, text, theme);
        var stats =
            TrajectoryFixtures.launch(
                session, TrajectoryFixtures.Tab.STATISTICS, theme, text, Optional.of(40));
        write(out, "statistics" + suffix, stats, text, theme);
        var id = stats.state().harness().session().id();
        stats.send(new StatisticsView.Fold(id, "t6")).settle();
        write(out, "statistics-open" + suffix, stats, text, theme);
      }
    }
  }

  private static void write(
      Path dir, String name, Headless<Pad.Model, Pad.Msg> app, SkiaText text, Theme theme)
      throws IOException {
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
    System.out.println("wrote " + dir.resolve(name + ".png"));
  }
}
