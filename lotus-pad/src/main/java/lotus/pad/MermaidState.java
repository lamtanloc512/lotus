package lotus.pad;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.Drawing;
import lotus.api.Drawing.Path;
import lotus.api.FontWeight;
import lotus.pad.Mermaid.Beside;
import lotus.pad.Mermaid.Box;
import lotus.pad.Mermaid.Dir;
import lotus.pad.Mermaid.Group;
import lotus.pad.Mermaid.Head;
import lotus.pad.Mermaid.Palette;
import lotus.pad.Mermaid.Point;
import lotus.pad.Mermaid.Shape;

/**
 * Mermaid state diagrams ({@code stateDiagram} and {@code stateDiagram-v2}): states with a name
 * ({@code state "Name" as id}) and lines of description ({@code id : text}), transitions with labels, the start and
 * the end ({@code [*]}, one of each in every composite state and region), choices, forks and joins
 * ({@code <<choice>>}, {@code <<fork>>}, {@code <<join>>}), composite states ({@code state Name { ... }}, drawn as a
 * titled frame, nested to any depth, each with its own direction if it says one), concurrent regions inside them
 * ({@code --}, drawn as dashed frames) and notes beside a state, on one line or up to {@code end note}. Laid out by
 * {@link Mermaid#layout(Mermaid.Graph)}. Pure.
 */
final class MermaidState {

    private MermaidState() {
    }

    /** What a state is drawn as. */
    enum Kind {
        STATE, START, END, CHOICE, FORK, JOIN, NOTE
    }

    /** A state: its id, the name it shows (a note's text for a note), what it is, and its lines of description. */
    record State(String id, String label, Kind kind, List<String> description) {
        State {
            description = List.copyOf(description);
        }
    }

    /** A transition from {@code from} to {@code to}, each a state or a composite state, with its label. */
    record Transition(String from, String to, String label) {
    }

    /**
     * A state diagram: its states (notes among them), its transitions, its composite states and regions as groups
     * (a region's title is empty), and the notes kept beside a state.
     */
    record States(Dir dir, List<State> states, List<Transition> transitions, List<Group> composites,
                  List<Beside> asides) implements Mermaid.Diagram {
        States {
            states = List.copyOf(states);
            transitions = List.copyOf(transitions);
            composites = List.copyOf(composites);
            asides = List.copyOf(asides);
        }
    }

    private static final String ID = "[\\p{L}\\p{N}_$.-]+";
    private static final Pattern NAMED = Pattern.compile("^state\\s+\"(.*?)\"\\s+as\\s+(" + ID + ")\\s*(\\{)?$");
    private static final Pattern STATE = Pattern.compile(
            "^state\\s+(" + ID + ")(?::::\\S+)?\\s*(?:<<\\s*(fork|join|choice)\\s*>>)?\\s*(\\{)?$");
    private static final Pattern TRANSITION = Pattern.compile("^(.+?)\\s*-->\\s*(.+?)\\s*(?::\\s*(.*))?$");
    private static final Pattern DESCRIPTION = Pattern.compile("^(" + ID + ")\\s*:\\s*(.*)$");
    private static final Pattern NOTE = Pattern.compile("^note\\s+(left|right)\\s+of\\s+(" + ID + ")\\s*(?::\\s*(.*))?$");

    /** A state as it is read. */
    private record Open(String id, String[] label, Kind[] kind, List<String> description) {
        State done() {
            return new State(id, label[0], kind[0], description);
        }
    }

    /** What is read so far: states and the container each was first named in, groups, the open composites. */
    private static final class Reading {
        Dir dir = Dir.TB;
        final Map<String, Open> states = new LinkedHashMap<>();
        final Map<String, String> where = new HashMap<>();
        final Map<String, Group> groups = new LinkedHashMap<>();
        final Map<String, String> region = new HashMap<>();
        final ArrayDeque<String> open = new ArrayDeque<>();
        final List<Transition> transitions = new ArrayList<>();
        final List<Beside> asides = new ArrayList<>();

        String container() {
            return open.isEmpty() ? "" : region.getOrDefault(open.peek(), open.peek());
        }

        Open state(String id, Kind kind, String label) {
            var known = states.get(id);
            if (known != null) {
                return known;
            }
            var s = new Open(id, new String[] {label}, new Kind[] {kind}, new ArrayList<>());
            states.put(id, s);
            where.put(id, container());
            return s;
        }

        String ref(String name, boolean target) {
            var id = name.replaceAll(":::\\S+$", "").strip();
            if (id.equals("[*]")) {
                var c = container();
                var scoped = (target ? "[*] end in " : "[*] start in ") + c;
                state(scoped, target ? Kind.END : Kind.START, "");
                return scoped;
            }
            if (!groups.containsKey(id)) {
                state(id, Kind.STATE, id);
            }
            return id;
        }

        void composite(String id, String label) {
            var known = states.remove(id);
            where.remove(id);
            var title = label != null ? label : known != null ? known.label()[0] : id;
            groups.putIfAbsent(id, new Group(id, title, container(), Optional.empty(), List.of()));
            open.push(id);
        }

        void split() {
            if (open.isEmpty()) {
                return;
            }
            var c = open.peek();
            if (!region.containsKey(c)) {
                var first = c + " region 0";
                where.replaceAll((k, v) -> v.equals(c) ? first : v);
                groups.replaceAll((k, g) -> g.parent().equals(c)
                        ? new Group(g.id(), g.title(), first, g.dir(), g.members()) : g);
                groups.put(first, new Group(first, "", c, Optional.empty(), List.of()));
                region.put(c, first);
            }
            var next = c + " region " + groups.keySet().stream().filter(k -> k.startsWith(c + " region ")).count();
            groups.put(next, new Group(next, "", c, Optional.empty(), List.of()));
            region.put(c, next);
        }
    }

    /** What the lines after {@code stateDiagram} say. */
    static Mermaid.Diagram parse(List<String> lines) {
        var r = new Reading();
        String noteFor = null;
        boolean noteLeft = false;
        var noteText = new StringBuilder();
        for (var line : lines) {
            if (noteFor != null) {
                if (line.equals("end note")) {
                    note(r, noteFor, noteLeft, noteText.toString());
                    noteFor = null;
                    noteText.setLength(0);
                } else {
                    noteText.append(noteText.isEmpty() ? "" : "\n").append(line);
                }
                continue;
            }
            if (line.equals("}")) {
                if (!r.open.isEmpty()) {
                    r.open.pop();
                }
                continue;
            }
            if (line.equals("--")) {
                r.split();
                continue;
            }
            if (line.startsWith("direction ")) {
                var d = Mermaid.dir(line.substring("direction ".length()));
                if (r.open.isEmpty()) {
                    r.dir = d;
                } else {
                    r.groups.computeIfPresent(r.open.peek(), (k, g) -> g.withDir(d));
                }
                continue;
            }
            var named = NAMED.matcher(line);
            if (named.matches()) {
                if (named.group(3) != null) {
                    r.composite(named.group(2), Mermaid.clean(named.group(1)));
                } else {
                    r.state(named.group(2), Kind.STATE, named.group(2)).label()[0] = Mermaid.clean(named.group(1));
                }
                continue;
            }
            var state = STATE.matcher(line);
            if (state.matches()) {
                if (state.group(3) != null) {
                    r.composite(state.group(1), null);
                } else {
                    var kind = state.group(2) == null ? Kind.STATE : Kind.valueOf(state.group(2).toUpperCase(java.util.Locale.ROOT));
                    var s = r.state(state.group(1), kind, state.group(1));
                    if (kind != Kind.STATE) {
                        s.kind()[0] = kind;
                    }
                }
                continue;
            }
            var n = NOTE.matcher(line);
            if (n.matches()) {
                var target = r.ref(n.group(2), false);
                if (n.group(3) != null) {
                    note(r, target, n.group(1).equals("left"), n.group(3));
                } else {
                    noteFor = target;
                    noteLeft = n.group(1).equals("left");
                }
                continue;
            }
            if (Mermaid.skipped(line) || line.startsWith("hide ") || line.startsWith("scale ")) {
                continue;
            }
            var t = TRANSITION.matcher(line);
            if (t.matches()) {
                var from = r.ref(t.group(1), false);
                var to = r.ref(t.group(2), true);
                r.transitions.add(new Transition(from, to, t.group(3) == null ? "" : Mermaid.clean(t.group(3))));
                continue;
            }
            var d = DESCRIPTION.matcher(line);
            if (d.matches()) {
                var id = d.group(1);
                if (r.groups.containsKey(id)) {
                    continue;
                }
                var text = Mermaid.clean(d.group(2));
                if (!text.isEmpty()) {
                    r.state(id, Kind.STATE, id).description().add(text);
                }
                continue;
            }
            if (line.matches(ID)) {
                r.ref(line, false);
            }
        }
        if (noteFor != null) {
            note(r, noteFor, noteLeft, noteText.toString());
        }
        if (r.states.isEmpty()) {
            return new Mermaid.Unknown("The state diagram has no states.");
        }
        var groups = r.groups.values().stream().map(g -> g.withMembers(
                r.states.keySet().stream().filter(id -> g.id().equals(r.where.get(id))).toList())).toList();
        return new States(r.dir, r.states.values().stream().map(Open::done).toList(), r.transitions, groups, r.asides);
    }

    private static void note(Reading r, String target, boolean left, String text) {
        var id = "note " + r.asides.size();
        r.state(id, Kind.NOTE, Mermaid.clean(text));
        r.where.put(id, r.where.getOrDefault(target, r.container()));
        r.asides.add(new Beside(id, target, left));
    }

    // ---- layout ----------------------------------------------------------------------------------------------------

    /** The text size of a state's name and of its description. */
    static final float NAME = 14, DESCRIPTION_TEXT = 12;

    /** The direction the container of state {@code id} lays its states along. */
    private static Dir along(States s, String id, Map<String, Group> groups, Map<String, String> where) {
        var c = where.get(id);
        for (int guard = 0; c != null && !c.isEmpty() && guard <= groups.size(); guard++) {
            var g = groups.get(c);
            if (g == null) {
                break;
            }
            if (g.dir().isPresent()) {
                return g.dir().get();
            }
            c = g.parent();
        }
        return s.dir();
    }

    /** A state's box: a small circle, diamond or bar for the pseudo-states, else room for its name and description. */
    static Box size(State s, Dir along) {
        boolean vertical = along == Dir.TB || along == Dir.BT;
        return switch (s.kind()) {
            case START -> new Box(0, 0, 16, 16);
            case END -> new Box(0, 0, 20, 20);
            case CHOICE -> new Box(0, 0, 28, 28);
            case FORK, JOIN -> vertical ? new Box(0, 0, 72, 8) : new Box(0, 0, 8, 72);
            case NOTE -> MermaidClass.size(new MermaidClass.ClassNote(s.id(), s.label(), ""));
            case STATE -> {
                float w = Mermaid.widest(s.label(), NAME) * 1.04f;
                float h = Mermaid.lineCount(s.label()) * NAME * Mermaid.LINE + 18;
                for (var d : s.description()) {
                    w = Math.max(w, Mermaid.widest(d, DESCRIPTION_TEXT));
                }
                if (!s.description().isEmpty()) {
                    h += 8 + s.description().stream().mapToInt(Mermaid::lineCount).sum() * DESCRIPTION_TEXT * Mermaid.LINE;
                }
                yield new Box(0, 0, Math.max(w + 28, 56), h);
            }
        };
    }

    /** {@code s} laid out: states ranked along the transitions, composites and regions inside out, notes beside. */
    static Mermaid.Laid layout(States s) {
        var groups = new HashMap<String, Group>();
        var where = new HashMap<String, String>();
        for (var g : s.composites()) {
            groups.put(g.id(), g);
            for (var m : g.members()) {
                where.put(m, g.id());
            }
        }
        var sizes = new LinkedHashMap<String, Box>();
        for (var st : s.states()) {
            sizes.put(st.id(), size(st, along(s, st.id(), groups, where)));
        }
        var links = s.transitions().stream().map(t -> new Mermaid.Link(t.from(), t.to(), t.label())).toList();
        return Mermaid.layout(new Mermaid.Graph(s.dir(), sizes, links, s.composites(), s.asides()));
    }

    // ---- drawing ---------------------------------------------------------------------------------------------------

    private static Shape outline(Kind k) {
        return switch (k) {
            case START, END -> Shape.CIRCLE;
            case CHOICE -> Shape.DIAMOND;
            default -> Shape.RECT;
        };
    }

    /** {@code s} drawn: composites and regions, transitions with their labels, notes, then the states. */
    static Drawing draw(States s, Palette p) {
        var laid = layout(s);
        var shapes = new ArrayList<Drawing.Shape>();
        Mermaid.frames(shapes, laid, s.composites(), p);
        var kinds = new HashMap<String, Kind>();
        for (var st : s.states()) {
            kinds.put(st.id(), st.kind());
        }
        var labels = new ArrayList<Drawing.Shape>();
        for (int i = 0; i < s.transitions().size(); i++) {
            var t = s.transitions().get(i);
            var a = laid.at(t.from());
            var b = laid.at(t.to());
            var route = laid.routes().get(i);
            if (a.isEmpty() || b.isEmpty() || route.isEmpty()) {
                continue;
            }
            var ends = Mermaid.link(shapes, route, laid.along().get(i), a.get(),
                    outline(kinds.getOrDefault(t.from(), Kind.STATE)), b.get(),
                    outline(kinds.getOrDefault(t.to(), Kind.STATE)), Head.NONE, Head.ARROW, 1.3f, 0, p.line(), p);
            Mermaid.label(labels, t.label(), ends.middle(), p);
        }
        for (var aside : s.asides()) {
            var box = laid.boxes().get(aside.node());
            laid.at(aside.target()).ifPresent(t -> {
                var from = Mermaid.clip(box, Shape.RECT, new Point(t.cx(), t.cy()));
                var to = Mermaid.clip(t, Shape.RECT, new Point(box.cx(), box.cy()));
                shapes.add(new Path("M " + Mermaid.f(from.x()) + " " + Mermaid.f(from.y()) + " L " + Mermaid.f(to.x())
                        + " " + Mermaid.f(to.y()), Optional.empty(), Optional.of(p.noteStroke()), 1.2f, 4));
            });
        }
        shapes.addAll(labels);
        for (var st : s.states()) {
            state(shapes, laid.boxes().get(st.id()), st, p);
        }
        return new Drawing(Math.max(1, laid.width()), Math.max(1, laid.height()), shapes);
    }

    private static void state(List<Drawing.Shape> out, Box b, State s, Palette p) {
        switch (s.kind()) {
            case START -> out.add(Path.filled(Mermaid.circle(b.cx(), b.cy(), b.w() / 2), p.text()));
            case END -> {
                out.add(new Path(Mermaid.circle(b.cx(), b.cy(), b.w() / 2), Optional.of(p.paper()), Optional.of(p.text()),
                        1.5f, 0));
                out.add(Path.filled(Mermaid.circle(b.cx(), b.cy(), b.w() / 2 - 4), p.text()));
            }
            case CHOICE -> {
                var d = Mermaid.polygon(b.cx(), b.y(), b.x() + b.w(), b.cy(), b.cx(), b.y() + b.h(), b.x(), b.cy());
                out.add(new Path(d, Optional.of(p.paper()), Optional.empty(), 0, 0));
                out.add(new Path(d, Optional.of(p.fill()), Optional.of(p.stroke()), 1.2f, 0));
            }
            case FORK, JOIN -> out.add(Path.filled(Mermaid.rounded(b, 2), p.text()));
            case NOTE -> MermaidClass.note(out, b, s.label(), p);
            case STATE -> {
                out.add(new Path(Mermaid.rounded(b, 8), Optional.of(p.paper()), Optional.empty(), 0, 0));
                out.add(new Path(Mermaid.rounded(b, 8), Optional.of(p.fill()), Optional.of(p.stroke()), 1.2f, 0));
                float nameH = Mermaid.lineCount(s.label()) * NAME * Mermaid.LINE + 18;
                if (s.description().isEmpty()) {
                    Mermaid.lines(out, s.label(), b.cx(), b.cy(), NAME, p.text(), FontWeight.MEDIUM);
                    return;
                }
                Mermaid.lines(out, s.label(), b.cx(), b.y() + nameH / 2, NAME, p.text(), FontWeight.MEDIUM);
                out.add(Path.line("M " + Mermaid.f(b.x()) + " " + Mermaid.f(b.y() + nameH) + " H "
                        + Mermaid.f(b.x() + b.w()), p.stroke(), 1));
                float y = b.y() + nameH + 4;
                for (var d : s.description()) {
                    float h = Mermaid.lineCount(d) * DESCRIPTION_TEXT * Mermaid.LINE;
                    Mermaid.lines(out, d, b.cx(), y + h / 2, DESCRIPTION_TEXT, p.text(), FontWeight.REGULAR);
                    y += h;
                }
            }
        }
    }
}
