package lotus.pad;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import lotus.a2ui.Json;
import lotus.a2ui.Signal;
import lotus.a2ui.Surface;
import lotus.a2ui.SurfaceView;
import lotus.agent.Session;
import lotus.api.Align;
import lotus.api.Image;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Result;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.markdown.Markdown;
import lotus.pad.text.Memo;

/**
 * Generative UI in the conversation (ADR 0075): a reply's {@code ```a2ui} block is an A2UI surface
 * drawn in place ({@link SurfaceView}); a block may continue a surface an earlier reply made
 * ({@link #before}); a block still being written is drawn as far as it goes; what the user enters
 * stays in {@link Chat#form} under the block's key; a pressed button sends its action to the agent
 * as the next request ({@link #request}), after which the block is drawn read only ({@link
 * Answers}, ADR 0097); pictures come from the project's files or, fetched once a turn ends ({@link
 * #wanted}, {@link #fetch}), from the web. Pure but for {@link #fetch}.
 */
final class GenUi {

  private GenUi() {}

  /** The fence language of a UI block. */
  static final String FENCE = "a2ui";

  /** The largest picture fetched from the web. */
  static final int MOST_BYTES = 8 << 20;

  /** Whether {@code f} is a UI block. */
  static boolean is(Markdown.Fence f) {
    return FENCE.equalsIgnoreCase(f.language().strip());
  }

  /** Whether {@code text} may hold a UI block, so a reply without one never looks at the forms. */
  static boolean mayHold(String text) {
    return text.contains("```" + FENCE);
  }

  /**
   * What the keys of item {@code at}'s UI blocks in session {@code session} start with; a block's
   * key is this and its place among the reply's blocks.
   */
  static String prefix(String session, int at) {
    return session + "#" + at + "#";
  }

  /**
   * The forms of {@code forms} on the blocks of items {@code first} to {@code last} of session
   * {@code session}: what a part of the conversation shows, so it is drawn again when they change
   * and only then.
   */
  static Map<String, Json> within(Map<String, Json> forms, String session, int first, int last) {
    if (forms.isEmpty()) {
      return Map.of();
    }
    var out = new HashMap<String, Json>();
    for (int at = first; at <= last; at++) {
      out.putAll(of(forms, prefix(session, at)));
    }
    return Map.copyOf(out);
  }

  /**
   * The forms of {@code forms} whose keys start with {@code prefix}: what one reply's blocks show.
   */
  static Map<String, Json> of(Map<String, Json> forms, String prefix) {
    var out = new HashMap<String, Json>();
    forms.forEach((k, v) -> {
      if (k.startsWith(prefix)) {
        out.put(k, v);
      }
    });
    return Map.copyOf(out);
  }

  /**
   * What a block is drawn with besides its text: the surfaces earlier replies made, the pictures
   * fetched from the web, the folder relative picture paths are read in, and, by block key, the
   * blocks that take no input ({@link Answers}).
   */
  record Shows(
      Map<String, Surface> before,
      Map<String, Image> pictures,
      Path root,
      Map<String, Answers.Lock> locks) {
    static final Shows NONE = new Shows(Map.of(), Map.of(), Path.of("."), Map.of());

    Shows {
      before = Map.copyOf(before);
      pictures = Map.copyOf(pictures);
      locks = Map.copyOf(locks);
    }

    /** The picture for {@code address}: fetched from the web, or read from a file. */
    Optional<Image> picture(String address) {
      if (address.startsWith("http://") || address.startsWith("https://")) {
        return Optional.ofNullable(pictures.get(address));
      }
      if (address.isBlank()) {
        return Optional.empty();
      }
      try {
        var path =
            address.startsWith("file:") ? Path.of(URI.create(address)) : root.resolve(address);
        return HarnessView.picture(path.normalize());
      } catch (IllegalArgumentException e) {
        return Optional.empty();
      }
    }
  }

  /**
   * Block {@code f} drawn as its surface, continuing the surfaces in {@code shows}, with what the
   * user entered ({@code form}) as its model; a block cut short (still being written) as far as it
   * reads, marked so; a block that does not read at all is {@code code} under a line saying why.
   */
  static Node<Pad.Msg> block(
      Markdown.Fence f,
      String key,
      Optional<Json> form,
      Shows shows,
      Kit<Pad.Msg> k,
      Supplier<Node<Pad.Msg>> code) {
    var t = k.theme();
    var read = Surface.read(f.text(), shows.before());
    var lock = Optional.ofNullable(shows.locks().get(key));
    var assets = new SurfaceView.Assets(shows::picture, false);
    if (read instanceof Result.Ok<Surface>(var s)) {
      return draw(s, key, form, assets, lock, k);
    }
    var partial =
        Surface.partial(f.text(), shows.before())
            .filter(s -> s.component(Surface.ROOT).isPresent());
    if (partial.isPresent()) {
      return k.ui()
          .column(
              draw(partial.get(), key, form, new SurfaceView.Assets(shows::picture, true), lock, k),
              k.text("Still being written, or cut short", Type.XS).color(t.mutedForeground()))
          .gap(t.space(1));
    }
    var why = ((Result.Err<Surface>) read).message();
    return k.ui()
        .column(k.text(why, Type.XS).color(t.mutedForeground()), code.get())
        .gap(t.space(1.5f));
  }

  /**
   * Surface {@code s} with what the user entered; locked, with a quiet line under it, when {@code
   * lock} says it takes no input.
   */
  private static Node<Pad.Msg> draw(
      Surface s,
      String key,
      Optional<Json> form,
      SurfaceView.Assets assets,
      Optional<Answers.Lock> lock,
      Kit<Pad.Msg> k) {
    var t = k.theme();
    var shown = form.map(s::withData).orElse(s);
    var locked =
        switch (lock.orElse(null)) {
          case Answers.Lock.Sent sent -> assets.locked(Optional.of(sent.action()));
          case Answers.Lock.Stale _ -> assets.locked(Optional.empty());
          case Answers.Lock.Live _ -> assets;
          case null -> assets;
        };
    var surface =
        SurfaceView.view(shown, k, signal -> new Harness.UiSignal(key, signal, s.data()), locked);
    var note =
        switch (lock.orElse(null)) {
          case Answers.Lock.Sent _ ->
              Optional.of(
                  k.ui()
                      .row(
                          k.icon(Icons.CHECK, 12).color(t.mutedForeground()),
                          k.text("Sent", Type.XS).color(t.mutedForeground()))
                      .gap(t.space(1))
                      .align(Align.CENTER));
          case Answers.Lock.Stale _ ->
              Optional.of(k.text("Shown again further down", Type.XS).color(t.mutedForeground()));
          case Answers.Lock.Live _ -> Optional.<Node<Pad.Msg>>empty();
          case null -> Optional.<Node<Pad.Msg>>empty();
        };
    var column =
        note.isPresent()
            ? k.ui().column(surface, note.get()).gap(t.space(2))
            : k.ui().column(surface);
    return column.padding(Insets.symmetric(t.space(1), 0));
  }

  /**
   * The request action {@code a} sends to the agent at {@code timestamp}: its A2UI client message.
   */
  static String request(Signal.Acted a, String timestamp) {
    return "UI action \""
        + a.name()
        + "\" on surface "
        + a.surface()
        + ":\n```json\n"
        + a.message(timestamp).render()
        + "\n```";
  }

  /** The words a request made by {@link #request} starts with. */
  private static final String ACTION = "UI action \"";

  /** The fence a request made by {@link #request} holds its client message in. */
  private static final String MESSAGE = "```json\n";

  /** What an action request names: the action and its surface. */
  record Action(String name, String surface) {}

  /**
   * The action and surface the request {@code text} names, when {@link #request} made it. Law
   * ({@code AnswersLawsTest}): it gives back the name and surface of the action a request was made
   * from.
   */
  static Optional<Action> acted(String text) {
    if (!text.startsWith(ACTION)) {
      return Optional.empty();
    }
    int open = text.lastIndexOf(MESSAGE), close = text.lastIndexOf("\n```");
    if (open < 0 || close < open + MESSAGE.length()) {
      return Optional.empty();
    }
    return Json.parse(text.substring(open + MESSAGE.length(), close))
        .flatMap(v -> v instanceof Json.Obj o ? o.get("action") : Optional.empty())
        .flatMap(v -> v instanceof Json.Obj a ? Optional.of(a) : Optional.empty())
        .flatMap(a ->
            a.text("name").flatMap(name -> a.text("surfaceId").map(id -> new Action(name, id))));
  }

  /** The UI blocks of {@code text}, in order. */
  static List<String> blocks(String text) {
    if (!mayHold(text)) {
      return List.of();
    }
    var out = new ArrayList<String>();
    for (var b : Markdown.cached(text)) {
      if (b instanceof Markdown.Fence f && is(f)) {
        out.add(f.text());
      }
    }
    return out;
  }

  /**
   * What the surfaces before item {@code at} are drawn from: its session, its place, and the item
   * itself.
   */
  private record Before(String session, int at, Session.Item item) {}

  private static final Memo<Before, Map<String, Surface>> BEFORE = new Memo<>(1024, 1024, b -> 1);

  /**
   * The surfaces the UI blocks of {@code s}'s replies before item {@code at} made, each continuing
   * the ones before: what a later block may update. Worked out once per item while it stays on
   * screen; earlier items never change without the item at {@code at} changing too.
   */
  static Map<String, Surface> before(Session s, int at) {
    var items = s.items();
    if (at <= 0 || at > items.size()) {
      return Map.of();
    }
    var item = at < items.size() ? items.get(at) : null;
    return BEFORE.get(
        new Before(s.id(), at, item),
        b -> {
          var texts = new ArrayList<String>();
          for (int i = 0; i < at; i++) {
            if (items.get(i) instanceof Session.Reply r) {
              texts.addAll(blocks(r.text()));
            }
          }
          return texts.isEmpty() ? Map.of() : Map.copyOf(Surface.all(texts));
        });
  }

  /**
   * The web addresses of the pictures {@code s}'s UI blocks show that {@code have} does not hold
   * yet: what to fetch once a turn ends.
   */
  static Set<String> wanted(Session s, Set<String> have) {
    var out = new LinkedHashSet<String>();
    for (var item : s.items()) {
      if (!(item instanceof Session.Reply r)) {
        continue;
      }
      for (var block : blocks(r.text())) {
        for (var surface : Surface.all(List.of(block)).values()) {
          for (var c : surface.components().values()) {
            if ("Image".equals(c.text("component").orElse(""))) {
              c.text("url")
                  .filter(u -> u.startsWith("http://") || u.startsWith("https://"))
                  .filter(u -> !have.contains(u))
                  .ifPresent(out::add);
            }
          }
        }
      }
    }
    return out;
  }

  private static final HttpClient HTTP =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(10))
          .followRedirects(HttpClient.Redirect.NORMAL)
          .build();

  /**
   * The picture at {@code address}, fetched; an error when it cannot be had or is not a picture.
   */
  static Result<Image> fetch(String address) {
    try {
      var request =
          HttpRequest.newBuilder(URI.create(address))
              .timeout(Duration.ofSeconds(20))
              .header("User-Agent", "Lotuspad")
              .GET()
              .build();
      var response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
      if (response.statusCode() / 100 != 2) {
        return new Result.Err<>("HTTP " + response.statusCode());
      }
      try (var in = response.body()) {
        var bytes = in.readNBytes(MOST_BYTES + 1);
        if (bytes.length > MOST_BYTES) {
          return new Result.Err<>("The picture is larger than 8 MB");
        }
        return Image.of(bytes)
            .<Result<Image>>map(Result.Ok::new)
            .orElseGet(() -> new Result.Err<>("Not a picture"));
      }
    } catch (IOException | IllegalArgumentException e) {
      return new Result.Err<>(String.valueOf(e.getMessage()));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return new Result.Err<>("Stopped");
    }
  }
}
