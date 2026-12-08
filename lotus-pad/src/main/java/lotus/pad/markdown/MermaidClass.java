package lotus.pad.markdown;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.Drawing;
import lotus.api.Drawing.Anchor;
import lotus.api.Drawing.Label;
import lotus.api.Drawing.Path;
import lotus.api.FontWeight;
import lotus.pad.markdown.Mermaid.Box;
import lotus.pad.markdown.Mermaid.Dir;
import lotus.pad.markdown.Mermaid.Group;
import lotus.pad.markdown.Mermaid.Head;
import lotus.pad.markdown.Mermaid.Palette;
import lotus.pad.markdown.Mermaid.Point;
import lotus.pad.markdown.Mermaid.Shape;

/**
 * Mermaid class diagrams ({@code classDiagram}): classes with their annotations ({@code
 * <<interface>>}), attributes and methods (in a body, or one per {@code Name : member} line;
 * generics written {@code ~T~} are shown as {@code <T>}; a member with a parenthesis is a method),
 * relations with an end of its own at each side (inheritance {@code <|}, composition {@code *},
 * aggregation {@code o}, association {@code <} or {@code >}, an interface's lollipop {@code ()}), a
 * solid ({@code --}) or dashed ({@code ..}) line, cardinalities in quotes and a label after a
 * colon, notes ({@code note for Name "..."} beside a class, {@code note "..."} on its own) and
 * namespaces, which are drawn as frames. Laid out by {@link Mermaid#layout(Mermaid.Graph)}. Pure.
 */
final class MermaidClass {

  private MermaidClass() {}

  /**
   * A class: its id, the name it shows, its annotations, then its attributes and its methods as
   * written.
   */
  record ClassNode(
      String id,
      String label,
      List<String> annotations,
      List<String> attributes,
      List<String> methods) {
    ClassNode {
      annotations = List.copyOf(annotations);
      attributes = List.copyOf(attributes);
      methods = List.copyOf(methods);
    }
  }

  /**
   * A relation from class {@code from} to class {@code to}, each end drawn as its {@link Head}, the
   * line dashed or solid, with the cardinality written at each end ({@code ""} for none) and a
   * label.
   */
  record Relation(
      String from,
      String to,
      Head fromEnd,
      Head toEnd,
      boolean dashed,
      String fromCount,
      String toCount,
      String label) {}

  /** A note: beside class {@code target}, or on its own when {@code target} is empty. */
  record ClassNote(String id, String text, String target) {}

  /** A class diagram. */
  record Classes(
      Dir dir,
      List<ClassNode> classes,
      List<Relation> relations,
      List<ClassNote> notes,
      List<Group> namespaces)
      implements Mermaid.Diagram {
    Classes {
      classes = List.copyOf(classes);
      relations = List.copyOf(relations);
      notes = List.copyOf(notes);
      namespaces = List.copyOf(namespaces);
    }
  }

  private static final String ID = "[\\p{L}\\p{N}_$]+(?:-[\\p{L}\\p{N}_$]+)*";
  private static final Pattern RELATION =
      Pattern.compile(
          "^("
              + ID
              + ")(?:~[^~]*~)?\\s*(?:\"([^\"]*)\"\\s*)?"
              + "(<\\||\\*|o|<|\\(\\))?(--|\\.\\.)(\\|>|\\*|o|>|\\(\\))?\\s*(?:\"([^\"]*)\"\\s*)?("
              + ID
              + ")(?:~[^~]*~)?\\s*(?::\\s*(.*))?$");
  private static final Pattern CLASS =
      Pattern.compile(
          "^class\\s+(" + ID + ")(~[^~]*~)?(?:\\[\\s*(.*?)\\s*])?" + "(?::::\\S+)?\\s*(\\{(.*))?$");
  private static final Pattern ANNOTATION = Pattern.compile("^<<\\s*(.+?)\\s*>>\\s*(" + ID + ")$");
  private static final Pattern MEMBER = Pattern.compile("^(" + ID + ")\\s*:\\s*(.+)$");
  private static final Pattern NOTE_FOR =
      Pattern.compile("^note\\s+for\\s+(" + ID + ")\\s+\"(.*)\"$");
  private static final Pattern NOTE = Pattern.compile("^note\\s+\"(.*)\"$");

  /** A class as it is read: what is known of it so far. */
  private record Open(
      String id,
      String[] label,
      List<String> annotations,
      List<String> attributes,
      List<String> methods) {
    ClassNode done() {
      return new ClassNode(id, label[0], annotations, attributes, methods);
    }
  }

  /** What the lines after {@code classDiagram} say. */
  static Mermaid.Diagram parse(List<String> lines) {
    var dir = Dir.TB;
    var classes = new LinkedHashMap<String, Open>();
    var relations = new ArrayList<Relation>();
    var notes = new ArrayList<ClassNote>();
    var spaces = new LinkedHashMap<String, Group>();
    var stack = new ArrayDeque<String>();
    for (var line : lines) {
      var top = stack.peek();
      if (top != null && top.startsWith("class:")) {
        var body = line;
        boolean closes = body.endsWith("}");
        if (closes) {
          body = body.substring(0, body.length() - 1).strip();
          stack.pop();
        }
        if (!body.isEmpty()) {
          member(classes.get(top.substring("class:".length())), body);
        }
        continue;
      }
      var space = stack.isEmpty() ? "" : stack.peek().substring("ns:".length());
      if (line.equals("}")) {
        if (!stack.isEmpty()) {
          stack.pop();
        }
        continue;
      }
      if (line.startsWith("direction ")) {
        dir = Mermaid.dir(line.substring("direction ".length()));
        continue;
      }
      if (line.startsWith("namespace ")) {
        var name = line.substring("namespace ".length()).replace("{", "").strip();
        spaces.putIfAbsent(name, new Group(name, name, space, Optional.empty(), List.of()));
        stack.push("ns:" + name);
        continue;
      }
      var c = CLASS.matcher(line);
      if (c.matches()) {
        var open = declare(classes, spaces, c.group(1), space);
        if (c.group(3) != null) {
          open.label()[0] = Mermaid.clean(c.group(3));
        } else if (c.group(2) != null) {
          open.label()[0] = c.group(1) + generic(c.group(2));
        }
        if (c.group(4) != null) {
          var rest = c.group(5).strip();
          if (rest.endsWith("}")) {
            rest = rest.substring(0, rest.length() - 1).strip();
            if (!rest.isEmpty()) {
              member(open, rest);
            }
          } else {
            if (!rest.isEmpty()) {
              member(open, rest);
            }
            stack.push("class:" + open.id());
          }
        }
        continue;
      }
      var r = RELATION.matcher(line);
      if (r.matches()) {
        declare(classes, spaces, r.group(1), space);
        declare(classes, spaces, r.group(7), space);
        relations.add(
            new Relation(
                r.group(1),
                r.group(7),
                end(r.group(3)),
                end(r.group(5)),
                r.group(4).equals(".."),
                count(r.group(2)),
                count(r.group(6)),
                r.group(8) == null ? "" : Mermaid.clean(r.group(8))));
        continue;
      }
      var n = NOTE_FOR.matcher(line);
      if (n.matches()) {
        declare(classes, spaces, n.group(1), space);
        notes.add(new ClassNote("note " + notes.size(), Mermaid.clean(n.group(2)), n.group(1)));
        continue;
      }
      var free = NOTE.matcher(line);
      if (free.matches()) {
        notes.add(new ClassNote("note " + notes.size(), Mermaid.clean(free.group(1)), ""));
        continue;
      }
      var a = ANNOTATION.matcher(line);
      if (a.matches()) {
        declare(classes, spaces, a.group(2), space).annotations().add(a.group(1));
        continue;
      }
      if (Mermaid.skipped(line)
          || line.startsWith("cssClass ")
          || line.startsWith("callback ")
          || line.startsWith("link ")) {
        continue;
      }
      var m = MEMBER.matcher(line);
      if (m.matches()) {
        member(declare(classes, spaces, m.group(1), space), m.group(2));
        continue;
      }
      if (line.matches(ID)) {
        declare(classes, spaces, line, space);
      }
    }
    if (classes.isEmpty() && notes.isEmpty()) {
      return new Mermaid.Unknown("The class diagram has no classes.");
    }
    return new Classes(
        dir,
        classes.values().stream().map(Open::done).toList(),
        relations,
        notes,
        List.copyOf(spaces.values()));
  }

  private static Open declare(
      LinkedHashMap<String, Open> classes,
      LinkedHashMap<String, Group> spaces,
      String id,
      String space) {
    var known = classes.get(id);
    if (known != null) {
      return known;
    }
    var open =
        new Open(id, new String[] {id}, new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
    classes.put(id, open);
    var g = spaces.get(space);
    if (g != null) {
      var members = new ArrayList<>(g.members());
      members.add(id);
      spaces.put(space, g.withMembers(members));
    }
    return open;
  }

  private static void member(Open c, String text) {
    var t = text.strip();
    if (t.startsWith("<<") && t.endsWith(">>") && t.length() > 4) {
      c.annotations().add(t.substring(2, t.length() - 2).strip());
      return;
    }
    t = generic(t);
    if (t.length() > 1 && (t.endsWith("$") || t.endsWith("*"))) {
      t = t.substring(0, t.length() - 1).strip();
    }
    (t.contains("(") ? c.methods() : c.attributes()).add(t);
  }

  /** {@code ~T~} written as {@code <T>}. */
  static String generic(String s) {
    return s.replaceAll("~([^~]*)~", "<$1>");
  }

  private static String count(String quoted) {
    return quoted == null ? "" : quoted.strip();
  }

  private static Head end(String mark) {
    if (mark == null) {
      return Head.NONE;
    }
    return switch (mark) {
      case "<|", "|>" -> Head.TRIANGLE;
      case "*" -> Head.DIAMOND_FILLED;
      case "o" -> Head.DIAMOND;
      case "()" -> Head.LOLLIPOP;
      default -> Head.OPEN;
    };
  }

  // ---- layout
  // ----------------------------------------------------------------------------------------------------

  /** The text sizes of a class's name, its annotations and its members, and of a note. */
  static final float NAME = 14, ANNOTATION_TEXT = 12, MEMBER_TEXT = 13, NOTE_TEXT = 13;

  private static final float PAD = 12;

  private static float header(ClassNode c) {
    return 8
        + c.annotations().size() * ANNOTATION_TEXT * Mermaid.LINE
        + Mermaid.lineCount(c.label()) * NAME * Mermaid.LINE
        + 8;
  }

  private static float section(List<String> members) {
    return members.isEmpty() ? 12 : 12 + members.size() * MEMBER_TEXT * Mermaid.LINE;
  }

  /**
   * A class's box: wide enough for its name, annotations and members, tall enough for its three
   * parts.
   */
  static Box size(ClassNode c) {
    float w = Mermaid.widest(c.label(), NAME) * 1.08f;
    for (var a : c.annotations()) {
      w = Math.max(w, Mermaid.width("«" + a + "»", ANNOTATION_TEXT));
    }
    for (var m : c.attributes()) {
      w = Math.max(w, Mermaid.width(m, MEMBER_TEXT));
    }
    for (var m : c.methods()) {
      w = Math.max(w, Mermaid.width(m, MEMBER_TEXT));
    }
    return new Box(
        0,
        0,
        Math.max(w + 2 * PAD, 96),
        header(c) + section(c.attributes()) + section(c.methods()));
  }

  /** A note's box for its text. */
  static Box size(ClassNote n) {
    return new Box(
        0,
        0,
        Mermaid.widest(n.text(), NOTE_TEXT) + 24,
        Mermaid.lineCount(n.text()) * NOTE_TEXT * Mermaid.LINE + 18);
  }

  /**
   * {@code c} laid out: classes ranked along its relations, namespaces as frames, each note beside
   * its class.
   */
  static Mermaid.Laid layout(Classes c) {
    var sizes = new LinkedHashMap<String, Box>();
    for (var k : c.classes()) {
      sizes.put(k.id(), size(k));
    }
    for (var n : c.notes()) {
      sizes.put(n.id(), size(n));
    }
    var links =
        c.relations().stream().map(r -> new Mermaid.Link(r.from(), r.to(), r.label())).toList();
    var besides =
        c.notes().stream()
            .filter(n -> !n.target().isEmpty())
            .map(n -> new Mermaid.Beside(n.id(), n.target(), false))
            .toList();
    return Mermaid.layout(new Mermaid.Graph(c.dir(), sizes, links, c.namespaces(), besides));
  }

  // ---- drawing
  // ---------------------------------------------------------------------------------------------------

  /**
   * {@code c} drawn: namespaces, relations with their ends, labels and cardinalities, notes, then
   * the classes.
   */
  static Drawing draw(Classes c, Palette p) {
    var laid = layout(c);
    var shapes = new ArrayList<Drawing.Shape>();
    Mermaid.frames(shapes, laid, c.namespaces(), p);
    var labels = new ArrayList<Drawing.Shape>();
    for (int i = 0; i < c.relations().size(); i++) {
      var r = c.relations().get(i);
      var a = laid.at(r.from());
      var b = laid.at(r.to());
      var route = laid.routes().get(i);
      if (a.isEmpty() || b.isEmpty() || route.isEmpty()) {
        continue;
      }
      var ends =
          Mermaid.link(
              shapes,
              route,
              laid.along().get(i),
              a.get(),
              Shape.RECT,
              b.get(),
              Shape.RECT,
              r.fromEnd(),
              r.toEnd(),
              1.3f,
              r.dashed() ? 5 : 0,
              p.line(),
              p);
      Mermaid.label(labels, r.label(), ends.middle(), p);
      count(labels, r.fromCount(), ends.start(), ends.startFrom(), p);
      count(labels, r.toCount(), ends.end(), ends.endFrom(), p);
    }
    for (var n : c.notes()) {
      var box = laid.boxes().get(n.id());
      laid.at(n.target())
          .ifPresent(t -> {
            var from = Mermaid.clip(box, Shape.RECT, new Point(t.cx(), t.cy()));
            var to = Mermaid.clip(t, Shape.RECT, new Point(box.cx(), box.cy()));
            shapes.add(
                new Path(
                    "M "
                        + Mermaid.f(from.x())
                        + " "
                        + Mermaid.f(from.y())
                        + " L "
                        + Mermaid.f(to.x())
                        + " "
                        + Mermaid.f(to.y()),
                    Optional.empty(),
                    Optional.of(p.noteStroke()),
                    1.2f,
                    4));
          });
    }
    shapes.addAll(labels);
    for (var n : c.notes()) {
      note(shapes, laid.boxes().get(n.id()), n.text(), p);
    }
    for (var k : c.classes()) {
      box(shapes, laid.boxes().get(k.id()), k, p);
    }
    return new Drawing(Math.max(1, laid.width()), Math.max(1, laid.height()), shapes);
  }

  /** A cardinality beside an end, set back along the line and to its side. */
  private static void count(
      List<Drawing.Shape> out, String text, Point end, Point from, Palette p) {
    if (text.isEmpty()) {
      return;
    }
    float dx = from.x() - end.x();
    float dy = from.y() - end.y();
    float len = (float) Math.hypot(dx, dy);
    float ux = len < 1e-3 ? 0 : dx / len;
    float uy = len < 1e-3 ? 1 : dy / len;
    float x = end.x() + ux * 20 - uy * 11;
    float y = end.y() + uy * 20 + ux * 11;
    out.add(new Label(x, y, text, Mermaid.EDGE_TEXT, p.line(), FontWeight.REGULAR, Anchor.MIDDLE));
  }

  /** A note: its text on the note's colour, its corner folded. */
  static void note(List<Drawing.Shape> out, Box b, String text, Palette p) {
    float k = 8;
    out.add(
        new Path(
            Mermaid.polygon(
                b.x(),
                b.y(),
                b.x() + b.w() - k,
                b.y(),
                b.x() + b.w(),
                b.y() + k,
                b.x() + b.w(),
                b.y() + b.h(),
                b.x(),
                b.y() + b.h()),
            Optional.of(p.paper()),
            Optional.empty(),
            0,
            0));
    out.add(
        new Path(
            Mermaid.polygon(
                b.x(),
                b.y(),
                b.x() + b.w() - k,
                b.y(),
                b.x() + b.w(),
                b.y() + k,
                b.x() + b.w(),
                b.y() + b.h(),
                b.x(),
                b.y() + b.h()),
            Optional.of(p.note()),
            Optional.of(p.noteStroke()),
            1,
            0));
    Mermaid.lines(out, text, b.cx(), b.cy(), NOTE_TEXT, p.text(), FontWeight.REGULAR);
  }

  /** A class: its annotations and name, a rule, its attributes, a rule, its methods. */
  private static void box(List<Drawing.Shape> out, Box b, ClassNode c, Palette p) {
    out.add(new Path(Mermaid.rounded(b, 3), Optional.of(p.paper()), Optional.empty(), 0, 0));
    out.add(
        new Path(Mermaid.rounded(b, 3), Optional.of(p.fill()), Optional.of(p.stroke()), 1.2f, 0));
    float y = b.y() + 8;
    for (var a : c.annotations()) {
      out.add(
          new Label(
              b.cx(),
              y + ANNOTATION_TEXT * Mermaid.LINE / 2,
              "«" + a + "»",
              ANNOTATION_TEXT,
              p.line(),
              FontWeight.REGULAR,
              Anchor.MIDDLE));
      y += ANNOTATION_TEXT * Mermaid.LINE;
    }
    for (var l : c.label().lines().toList()) {
      out.add(
          new Label(
              b.cx(),
              y + NAME * Mermaid.LINE / 2,
              l,
              NAME,
              p.text(),
              FontWeight.SEMI_BOLD,
              Anchor.MIDDLE));
      y += NAME * Mermaid.LINE;
    }
    y = b.y() + header(c);
    for (var part : List.of(c.attributes(), c.methods())) {
      out.add(
          Path.line(
              "M " + Mermaid.f(b.x()) + " " + Mermaid.f(y) + " H " + Mermaid.f(b.x() + b.w()),
              p.stroke(),
              1));
      float at = y + 6;
      for (var m : part) {
        out.add(
            new Label(
                b.x() + PAD,
                at + MEMBER_TEXT * Mermaid.LINE / 2,
                m,
                MEMBER_TEXT,
                p.text(),
                FontWeight.REGULAR,
                Anchor.START));
        at += MEMBER_TEXT * Mermaid.LINE;
      }
      y += section(part);
    }
  }
}
