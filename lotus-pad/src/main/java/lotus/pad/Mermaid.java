package lotus.pad;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.Drawing;
import lotus.api.Drawing.Anchor;
import lotus.api.Drawing.Label;
import lotus.api.Drawing.Path;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * Mermaid diagrams in a Markdown preview, drawn by Lotuspad itself as a {@link Drawing}: flowcharts ({@code graph}
 * and {@code flowchart}, in any of the four directions, with Mermaid's node shapes, links with and without arrows,
 * dotted and thick, labels, {@code &} chains and subgraphs, each with its own direction if it says one), sequence
 * diagrams (participants and actors, messages of every arrow, activations, notes, autonumbering and the
 * {@code loop}, {@code alt}, {@code opt}, {@code par}, {@code critical}, {@code break} and {@code rect} blocks), class
 * diagrams ({@link MermaidClass}), state diagrams ({@link MermaidState}), Gantt charts ({@link MermaidGantt}) and pie
 * charts ({@link MermaidPie}). Any other kind, or text that does not
 * read, is shown as written with a line that says so. Styling statements ({@code classDef}, {@code style},
 * {@code click}) are read past. Pure: text in, a value out. Graphs are laid in layers ({@link #layout(Graph)}): each
 * group is laid out on its own, inside out, and placed as one block in the level around it, so a frame holds its
 * members and nothing else; in a level, cycles are broken by a depth-first search, ranks are the longest path, long
 * links pass through placeholders, the order is by barycentres and the places by the neighbours' mean. Text is
 * measured by an estimate of the sans face, never by the renderer.
 */
final class Mermaid {

    private Mermaid() {
    }

    // ---- what a diagram says --------------------------------------------------------------------------------------

    /** A diagram as read. */
    sealed interface Diagram permits Flow, Sequence, MermaidClass.Classes, MermaidState.States, MermaidGantt.Gantt,
            MermaidPie.Pie, Unknown {
    }

    /** Which way a flowchart's ranks run. */
    enum Dir {
        TB, BT, LR, RL
    }

    /** A flowchart node's outline. */
    enum Shape {
        RECT, ROUND, STADIUM, CIRCLE, DIAMOND, HEXAGON, SUBROUTINE, CYLINDER, ASYMMETRIC, PARALLELOGRAM, TRAPEZOID
    }

    /** How a link is drawn. */
    enum Line {
        SOLID, DOTTED, THICK
    }

    /**
     * What ends a link: a filled arrow, a dot or a cross (flowcharts), a hollow triangle (inheritance), a hollow or
     * filled diamond (aggregation, composition), an open arrow of two strokes, or a hollow circle (an interface).
     */
    enum Head {
        NONE, ARROW, CIRCLE, CROSS, TRIANGLE, DIAMOND, DIAMOND_FILLED, OPEN, LOLLIPOP
    }

    /** A flowchart node: its id, the text it shows and its outline. */
    record FlowNode(String id, String label, Shape shape) {
    }

    /** A link from node {@code from} to node {@code to}; {@code both} puts its head at the start too. */
    record Edge(String from, String to, String label, Line line, Head head, boolean both) {
    }

    /**
     * A group of nodes drawn in a frame titled {@code title} (dashed when the title is empty): the nodes first named
     * inside it, inside the group {@code parent} ({@code ""} for none), laid out along {@code dir} when it says one.
     */
    record Group(String id, String title, String parent, Optional<Dir> dir, List<String> members) {
        Group {
            members = List.copyOf(members);
        }

        Group withMembers(List<String> m) {
            return new Group(id, title, parent, dir, m);
        }

        Group withDir(Dir d) {
            return new Group(id, title, parent, Optional.of(d), members);
        }
    }

    /** A flowchart. */
    record Flow(Dir dir, List<FlowNode> nodes, List<Edge> edges, List<Group> groups) implements Diagram {
        Flow {
            nodes = List.copyOf(nodes);
            edges = List.copyOf(edges);
            groups = List.copyOf(groups);
        }
    }

    /** A sequence diagram's participant; {@code person} draws a figure instead of a box. */
    record Actor(String id, String label, boolean person) {
    }

    /** One step of a sequence diagram, top to bottom. */
    sealed interface Step permits Message, Note, Open, Else, Close, Activate {
    }

    /** A message's arrow tip. */
    enum Tip {
        ARROW, NONE, CROSS, OPEN
    }

    /**
     * A message from {@code from} to {@code to}; {@code activate} is 1 when it activates its receiver ({@code +}),
     * -1 when it ends its sender's activation ({@code -}), else 0.
     */
    record Message(String from, String to, String text, boolean dashed, Tip tip, int activate) implements Step {
    }

    /** Where a note stands. */
    enum Side {
        LEFT, RIGHT, OVER
    }

    /** A note beside or over one or two participants. */
    record Note(List<String> actors, Side side, String text) implements Step {
        Note {
            actors = List.copyOf(actors);
        }
    }

    /** A block's start: {@code loop}, {@code alt}, {@code opt}, {@code par}, {@code critical}, {@code break} or {@code rect}. */
    record Open(String kind, String label) implements Step {
    }

    /** A block's next part: {@code else}, {@code and} or {@code option}. */
    record Else(String label) implements Step {
    }

    /** A block's end. */
    record Close() implements Step {
    }

    /** A participant's activation turned on or off. */
    record Activate(String actor, boolean on) implements Step {
    }

    /** A sequence diagram. */
    record Sequence(List<Actor> actors, List<Step> steps, boolean numbered) implements Diagram {
        Sequence {
            actors = List.copyOf(actors);
            steps = List.copyOf(steps);
        }
    }

    /** What is not drawn: a kind Lotuspad does not draw, or text it could not read, and why. */
    record Unknown(String why) implements Diagram {
    }

    // ---- reading ---------------------------------------------------------------------------------------------------

    /** What {@code source} says. Never throws. */
    static Diagram parse(String source) {
        try {
            var lines = statements(source);
            if (lines.isEmpty()) {
                return new Unknown("The diagram is empty.");
            }
            var head = lines.getFirst().split("\\s+");
            return switch (head[0]) {
                case "graph", "flowchart" -> flow(head.length > 1 ? head[1] : "TB", lines.subList(1, lines.size()));
                case "sequenceDiagram" -> sequence(lines.subList(1, lines.size()));
                case "classDiagram", "classDiagram-v2" -> MermaidClass.parse(lines.subList(1, lines.size()));
                case "stateDiagram", "stateDiagram-v2" -> MermaidState.parse(lines.subList(1, lines.size()));
                case "gantt" -> MermaidGantt.parse(lines.subList(1, lines.size()));
                case "pie" -> MermaidPie.parse(lines.getFirst(), lines.subList(1, lines.size()));
                default -> new Unknown("Lotuspad draws flowcharts, sequence, class and state diagrams, Gantt and pie "
                        + "charts; this is a " + head[0] + ".");
            };
        } catch (RuntimeException e) {
            return new Unknown("This diagram could not be read.");
        }
    }

    /** The lines that say something: comments, blanks and the front matter left out, each trimmed. */
    private static List<String> statements(String source) {
        var out = new ArrayList<String>();
        boolean front = false;
        for (var raw : source.split("\\R")) {
            var line = raw.strip();
            if (out.isEmpty() && line.equals("---")) {
                front = !front;
                continue;
            }
            if (front || line.isEmpty() || line.startsWith("%%")) {
                continue;
            }
            out.add(line);
        }
        return out;
    }

    private static final Pattern ID = Pattern.compile("[\\p{L}\\p{N}_$.]+");
    private static final Pattern TEXT_LINK = Pattern.compile(
            "^(<)?(--|==|-\\.)\\s+(.+?)\\s+(-{2,}|={2,}|\\.+-)(>|o|x)?");
    private static final Pattern LINK = Pattern.compile("^(<)?(-{2,}|={2,}|-\\.+-|-\\.+)(>|o|x)?");
    private static final String[][] SHAPES = {
            {"(((", ")))", "CIRCLE"}, {"((", "))", "CIRCLE"}, {"([", "])", "STADIUM"}, {"[[", "]]", "SUBROUTINE"},
            {"[(", ")]", "CYLINDER"}, {"{{", "}}", "HEXAGON"}, {"[/", "/]", "PARALLELOGRAM"},
            {"[\\", "\\]", "PARALLELOGRAM"}, {"[/", "\\]", "TRAPEZOID"}, {"[\\", "/]", "TRAPEZOID"},
            {">", "]", "ASYMMETRIC"}, {"[", "]", "RECT"}, {"(", ")", "ROUND"}, {"{", "}", "DIAMOND"}};

    /** A direction as Mermaid writes it ({@code TD} and anything else is top to bottom). */
    static Dir dir(String word) {
        return switch (word.strip().toUpperCase(Locale.ROOT).replace(";", "")) {
            case "BT" -> Dir.BT;
            case "LR" -> Dir.LR;
            case "RL" -> Dir.RL;
            default -> Dir.TB;
        };
    }

    private static Diagram flow(String direction, List<String> lines) {
        var dir = dir(direction);
        var nodes = new LinkedHashMap<String, FlowNode>();
        var edges = new ArrayList<Edge>();
        var groups = new ArrayList<Group>();
        var open = new ArrayDeque<Group>();
        for (var whole : lines) {
            for (var line : whole.split(";")) {
                line = line.strip();
                if (line.isEmpty() || skipped(line)) {
                    continue;
                }
                if (line.startsWith("subgraph")) {
                    var rest = line.substring("subgraph".length()).strip();
                    var m = Pattern.compile("^([\\p{L}\\p{N}_$.-]+)\\s*\\[(.*)]$").matcher(rest);
                    String id;
                    String title;
                    if (m.matches()) {
                        id = m.group(1);
                        title = unquote(m.group(2));
                    } else {
                        title = unquote(rest);
                        id = rest.isEmpty() ? "subgraph" + groups.size() : rest;
                    }
                    open.push(new Group(id, title, open.isEmpty() ? "" : open.peek().id(), Optional.empty(), List.of()));
                    continue;
                }
                if (line.startsWith("direction ")) {
                    if (!open.isEmpty()) {
                        open.push(open.pop().withDir(dir(line.substring("direction ".length()))));
                    }
                    continue;
                }
                if (line.equals("end")) {
                    if (!open.isEmpty()) {
                        groups.add(open.pop());
                    }
                    continue;
                }
                int before = nodes.size();
                statement(line, nodes, edges);
                if (!open.isEmpty() && nodes.size() > before) {
                    var g = open.pop();
                    var members = new ArrayList<>(g.members());
                    members.addAll(new ArrayList<>(nodes.keySet()).subList(before, nodes.size()));
                    open.push(g.withMembers(members));
                }
            }
        }
        while (!open.isEmpty()) {
            groups.add(open.pop());
        }
        var ids = new java.util.HashSet<String>();
        for (var g : groups) {
            ids.add(g.id());
        }
        nodes.values().removeIf(n -> ids.contains(n.id()) && n.label().equals(n.id()) && n.shape() == Shape.RECT);
        groups.replaceAll(g -> g.withMembers(g.members().stream().filter(nodes::containsKey).toList()));
        if (nodes.isEmpty()) {
            return new Unknown("The flowchart has no nodes.");
        }
        return new Flow(dir, List.copyOf(nodes.values()), edges, groups);
    }

    static boolean skipped(String line) {
        for (var word : List.of("classDef ", "class ", "style ", "linkStyle ", "click ", "direction ", "accTitle",
                "accDescr", "title ")) {
            if (line.startsWith(word)) {
                return true;
            }
        }
        return false;
    }

    /** One statement: groups of nodes joined by links ({@code A & B --> C -- yes --> D}). */
    private static void statement(String line, Map<String, FlowNode> nodes, List<Edge> edges) {
        int[] at = {0};
        var left = group(line, at, nodes);
        while (!left.isEmpty()) {
            skipSpace(line, at);
            var rest = line.substring(at[0]);
            String label = "";
            Matcher link = TEXT_LINK.matcher(rest);
            boolean text = link.find();
            if (text) {
                label = clean(link.group(3));
            } else {
                link = LINK.matcher(rest);
                if (!link.find()) {
                    return;
                }
            }
            var body = text ? link.group(2) + link.group(4) : link.group(2);
            var tail = text ? link.group(5) : link.group(3);
            at[0] += link.end();
            skipSpace(line, at);
            if (line.startsWith("|", at[0])) {
                int close = line.indexOf('|', at[0] + 1);
                if (close > 0) {
                    label = clean(line.substring(at[0] + 1, close));
                    at[0] = close + 1;
                }
            }
            var style = body.contains("=") ? Line.THICK : body.contains(".") ? Line.DOTTED : Line.SOLID;
            var head = tail == null ? Head.NONE : switch (tail) {
                case "o" -> Head.CIRCLE;
                case "x" -> Head.CROSS;
                default -> Head.ARROW;
            };
            boolean both = link.group(1) != null;
            var right = group(line, at, nodes);
            for (var a : left) {
                for (var b : right) {
                    edges.add(new Edge(a, b, label, style, head, both));
                }
            }
            left = right;
        }
    }

    /** Nodes joined by {@code &}, each read and noted. */
    private static List<String> group(String line, int[] at, Map<String, FlowNode> nodes) {
        var out = new ArrayList<String>();
        while (true) {
            skipSpace(line, at);
            var id = node(line, at, nodes);
            if (id.isEmpty()) {
                return out;
            }
            out.add(id.get());
            skipSpace(line, at);
            if (!line.startsWith("&", at[0])) {
                return out;
            }
            at[0]++;
        }
    }

    /** A node at {@code at}: its id, then a shape with its text if one follows. */
    private static Optional<String> node(String line, int[] at, Map<String, FlowNode> nodes) {
        var m = ID.matcher(line).region(at[0], line.length());
        if (!m.lookingAt()) {
            return Optional.empty();
        }
        var id = m.group();
        at[0] = m.end();
        for (var s : SHAPES) {
            if (line.startsWith(s[0], at[0]) && !(s[0].equals(">") && id.isEmpty())) {
                int from = at[0] + s[0].length();
                int close = closing(line, from, s[1]);
                if (close >= 0) {
                    nodes.put(id, new FlowNode(id, clean(line.substring(from, close)), Shape.valueOf(s[2])));
                    at[0] = close + s[1].length();
                    break;
                }
            }
        }
        if (line.startsWith(":::", at[0])) {
            var c = ID.matcher(line).region(at[0] + 3, line.length());
            at[0] = c.lookingAt() ? c.end() : at[0] + 3;
        }
        nodes.putIfAbsent(id, new FlowNode(id, id, Shape.RECT));
        return Optional.of(id);
    }

    /** Where {@code end} closes text starting at {@code from}, past a quoted part; -1 when it does not. */
    private static int closing(String line, int from, String end) {
        int i = from;
        if (i < line.length() && line.charAt(i) == '"') {
            int q = line.indexOf('"', i + 1);
            i = q < 0 ? i : q + 1;
        }
        return line.indexOf(end, i);
    }

    private static void skipSpace(String line, int[] at) {
        while (at[0] < line.length() && Character.isWhitespace(line.charAt(at[0]))) {
            at[0]++;
        }
    }

    private static String unquote(String s) {
        var t = s.strip();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            t = t.substring(1, t.length() - 1);
        }
        if (t.length() >= 2 && t.startsWith("`") && t.endsWith("`")) {
            t = t.substring(1, t.length() - 1);
        }
        return t;
    }

    /** A label as shown: unquoted, {@code <br>} as a line break, other tags and entities dropped or decoded. */
    static String clean(String s) {
        var t = unquote(s).replaceAll("(?i)<br\\s*/?>", "\n").replace("\\n", "\n").replaceAll("<[^>]{1,40}>", "")
                .replace("#quot;", "\"").replace("&quot;", "\"").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("**", "");
        return t.lines().map(String::strip).reduce((a, b) -> a + "\n" + b).orElse("");
    }

    private static final Pattern PARTICIPANT = Pattern.compile("^(participant|actor)\\s+(.+?)(?:\\s+as\\s+(.+))?$");
    private static final Pattern MESSAGE = Pattern.compile(
            "^([^\\s:+<>-][^:<>]*?)\\s*(-->>|->>|--x|-x|--\\)|-\\)|-->|->)\\s*([+-]?)\\s*([^:]+?)\\s*:\\s?(.*)$");
    private static final Pattern NOTE = Pattern.compile(
            "^(?i:note)\\s+(left of|right of|over)\\s+([^:]+?)\\s*:\\s?(.*)$");

    private static Diagram sequence(List<String> lines) {
        var actors = new LinkedHashMap<String, Actor>();
        var steps = new ArrayList<Step>();
        boolean numbered = false;
        for (var line : lines) {
            var p = PARTICIPANT.matcher(line);
            if (p.matches()) {
                var id = p.group(2).strip();
                actors.put(id, new Actor(id, p.group(3) == null ? id : clean(p.group(3)), p.group(1).equals("actor")));
                continue;
            }
            if (line.equals("autonumber") || line.startsWith("autonumber ")) {
                numbered = true;
                continue;
            }
            var m = MESSAGE.matcher(line);
            if (m.matches()) {
                var from = m.group(1).strip();
                var to = m.group(4).strip();
                actors.putIfAbsent(from, new Actor(from, from, false));
                actors.putIfAbsent(to, new Actor(to, to, false));
                var arrow = m.group(2);
                var tip = arrow.endsWith(">>") ? Tip.ARROW : arrow.endsWith("x") ? Tip.CROSS
                        : arrow.endsWith(")") ? Tip.OPEN : Tip.NONE;
                int activate = m.group(3).equals("+") ? 1 : m.group(3).equals("-") ? -1 : 0;
                steps.add(new Message(from, to, clean(m.group(5)), arrow.startsWith("--"), tip, activate));
                continue;
            }
            var n = NOTE.matcher(line);
            if (n.matches()) {
                var who = Arrays.stream(n.group(2).split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
                for (var a : who) {
                    actors.putIfAbsent(a, new Actor(a, a, false));
                }
                var side = switch (n.group(1).toLowerCase(Locale.ROOT)) {
                    case "left of" -> Side.LEFT;
                    case "right of" -> Side.RIGHT;
                    default -> Side.OVER;
                };
                steps.add(new Note(who.size() > 2 ? who.subList(0, 2) : who, side, clean(n.group(3))));
                continue;
            }
            var words = line.split("\\s+", 2);
            var rest = words.length > 1 ? clean(words[1]) : "";
            switch (words[0]) {
                case "loop", "alt", "opt", "par", "critical", "break" -> steps.add(new Open(words[0], rest));
                case "rect" -> steps.add(new Open("rect", ""));
                case "else", "and", "option" -> steps.add(new Else(rest));
                case "end" -> steps.add(new Close());
                case "activate", "deactivate" -> {
                    actors.putIfAbsent(rest, new Actor(rest, rest, false));
                    steps.add(new Activate(rest, words[0].equals("activate")));
                }
                default -> {
                }
            }
        }
        if (actors.isEmpty()) {
            return new Unknown("The sequence diagram has no participants.");
        }
        return new Sequence(List.copyOf(actors.values()), steps, numbered);
    }

    // ---- measuring -------------------------------------------------------------------------------------------------

    /** About how wide {@code text} is in the sans face at {@code size}: a little wider than most faces draw it. */
    static float width(String text, float size) {
        float w = 0;
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            i += Character.charCount(c);
            w += c > 0x2E80 ? 1.0f : "il.,:;'|!ijtf()[] ".indexOf(c) >= 0 ? 0.34f : "mwMW@%".indexOf(c) >= 0 ? 0.88f
                    : Character.isUpperCase(c) ? 0.68f : 0.57f;
        }
        return w * size;
    }

    static float widest(String text, float size) {
        return (float) text.lines().mapToDouble(l -> width(l, size)).max().orElse(0);
    }

    static int lineCount(String text) {
        return Math.max(1, (int) text.lines().count());
    }

    // ---- flowchart layout -------------------------------------------------------------------------------------------

    /** The text size of nodes and of links' labels. */
    static final float NODE_TEXT = 14, EDGE_TEXT = 12;

    /** Space around a drawing, between nodes in a rank, and between ranks. */
    static final float MARGIN = 12, NODE_GAP = 36, RANK_GAP = 48;

    static final float LINE = 1.3f, PAD_X = 16, PAD_Y = 10;

    /** A box: its top left corner and size. */
    record Box(float x, float y, float w, float h) {
        float cx() {
            return x + w / 2;
        }

        float cy() {
            return y + h / 2;
        }

        boolean overlaps(Box o) {
            return x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h;
        }
    }

    /** A point. */
    record Point(float x, float y) {
    }

    /**
     * A laid-out graph: each node's box by id, in the graph's order; each link's route (the points it passes, from the
     * centre of its start to the centre of its end, a node's or a group's) and the direction it was routed along;
     * each group's frame, outer frames before the frames inside them; and the drawing's size.
     */
    record Laid(Map<String, Box> boxes, List<List<Point>> routes, List<Dir> along, Map<String, Box> frames, float width,
                float height) {

        /** The box of node {@code id}, else the frame of group {@code id}. */
        Optional<Box> at(String id) {
            return Optional.ofNullable(boxes.get(id)).or(() -> Optional.ofNullable(frames.get(id)));
        }
    }

    /** A link to lay out, between nodes or groups, with the label it carries. */
    record Link(String from, String to, String label) {
    }

    /** A node kept level with {@code target}, on its left or its right, as a note beside it is. */
    record Beside(String node, String target, boolean left) {
    }

    /**
     * What a layered layout places: the nodes with their sizes (in the order given), the links, the groups nested by
     * their parents, and the nodes kept beside another. A link may end on a group, and a group's members are nodes.
     */
    record Graph(Dir dir, Map<String, Box> sizes, List<Link> links, List<Group> groups, List<Beside> besides) {
        Graph {
            sizes = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(sizes));
            links = List.copyOf(links);
            groups = List.copyOf(groups);
            besides = List.copyOf(besides);
        }
    }

    /** A node's size for its text and outline. */
    static Box size(FlowNode n) {
        float tw = widest(n.label(), NODE_TEXT);
        float th = lineCount(n.label()) * NODE_TEXT * LINE;
        float w = tw + 2 * PAD_X;
        float h = th + 2 * PAD_Y;
        switch (n.shape()) {
            case CIRCLE -> {
                float d = Math.max(w, h) + 4;
                return new Box(0, 0, d, d);
            }
            case DIAMOND -> {
                float a = tw / 2 + th / 2 + PAD_Y + 6;
                float b = Math.max(th / 2 + PAD_Y, (th / 2) * a / Math.max(1, a - tw / 2));
                return new Box(0, 0, 2 * a, 2 * b);
            }
            case HEXAGON, PARALLELOGRAM, TRAPEZOID, ASYMMETRIC -> w += h * 0.6f;
            case STADIUM -> w += h * 0.4f;
            case SUBROUTINE -> w += 16;
            case CYLINDER -> h += 14;
            default -> {
            }
        }
        return new Box(0, 0, w, h);
    }

    /** {@code f} laid out in ranks along its direction. */
    static Laid layout(Flow f) {
        var sizes = new LinkedHashMap<String, Box>();
        for (var n : f.nodes()) {
            sizes.put(n.id(), size(n));
        }
        var links = f.edges().stream().map(e -> new Link(e.from(), e.to(), e.label())).toList();
        return layout(new Graph(f.dir(), sizes, links, f.groups(), List.of()));
    }

    /** The room a group's frame keeps above its members for its title. */
    static float titleRoom(Group g) {
        return g.title().isEmpty() ? 4 : EDGE_TEXT * LINE + 10;
    }

    /** One level laid out: what it holds, placed in its own coordinates. */
    private record Local(Map<String, Box> boxes, Map<String, Box> frames, Map<Integer, List<Point>> routes,
                         Map<Integer, Dir> along, float width, float height) {
    }

    /**
     * {@code g} laid out in ranks: every group inside out, each placed as one block in the level around it, and every
     * link routed in the level of the innermost group holding both its ends, then carried to the node it ends on.
     */
    static Laid layout(Graph g) {
        var groups = new LinkedHashMap<String, Group>();
        for (var c : g.groups()) {
            if (!g.sizes().containsKey(c.id()) && !c.id().isEmpty()) {
                groups.putIfAbsent(c.id(), c);
            }
        }
        var parent = new HashMap<String, String>();
        for (var c : groups.values()) {
            parent.put(c.id(), groups.containsKey(c.parent()) && !c.parent().equals(c.id()) ? c.parent() : "");
        }
        for (var id : groups.keySet()) {
            var seen = new java.util.HashSet<String>();
            var x = id;
            while (!x.isEmpty() && seen.add(x)) {
                x = parent.get(x);
            }
            if (!x.isEmpty()) {
                parent.put(id, "");
            }
        }
        for (var id : g.sizes().keySet()) {
            parent.put(id, "");
        }
        for (var c : groups.values()) {
            for (var m : c.members()) {
                if (g.sizes().containsKey(m)) {
                    parent.put(m, c.id());
                }
            }
        }
        var top = lay("", g.dir(), g, groups, parent, 0);
        var boxes = new LinkedHashMap<String, Box>();
        for (var id : g.sizes().keySet()) {
            boxes.put(id, top.boxes().get(id));
        }
        var routes = new ArrayList<List<Point>>();
        var along = new ArrayList<Dir>();
        for (int i = 0; i < g.links().size(); i++) {
            var link = g.links().get(i);
            var route = top.routes().get(i);
            if (route == null) {
                var a = Optional.ofNullable(boxes.get(link.from())).or(() -> Optional.ofNullable(top.frames().get(link.from())));
                var b = Optional.ofNullable(boxes.get(link.to())).or(() -> Optional.ofNullable(top.frames().get(link.to())));
                route = a.isEmpty() || b.isEmpty() ? List.of()
                        : link.from().equals(link.to()) ? List.of(new Point(a.get().cx(), a.get().cy()))
                        : List.of(new Point(a.get().cx(), a.get().cy()), new Point(b.get().cx(), b.get().cy()));
            }
            routes.add(route);
            along.add(top.along().getOrDefault(i, g.dir()));
        }
        return new Laid(boxes, routes, along, top.frames(), top.width(), top.height());
    }

    /** The item in group {@code c} that holds {@code id} (itself when it is directly in {@code c}), if any. */
    private static String held(String id, String c, Map<String, String> parent) {
        var x = id;
        for (int guard = 0; guard <= parent.size(); guard++) {
            var p = parent.get(x);
            if (p == null) {
                return null;
            }
            if (p.equals(c)) {
                return x;
            }
            if (p.isEmpty()) {
                return null;
            }
            x = p;
        }
        return null;
    }

    private static Local lay(String c, Dir dir, Graph g, Map<String, Group> groups, Map<String, String> parent, int depth) {
        var items = new ArrayList<String>();
        for (var id : g.sizes().keySet()) {
            if (parent.get(id).equals(c)) {
                items.add(id);
            }
        }
        for (var id : groups.keySet()) {
            if (parent.get(id).equals(c)) {
                items.add(id);
            }
        }
        var subs = new HashMap<String, Local>();
        var sizes = new ArrayList<Box>();
        var index = new HashMap<String, Integer>();
        for (var id : items) {
            index.put(id, sizes.size());
            var group = groups.get(id);
            if (group == null) {
                sizes.add(g.sizes().get(id));
            } else {
                var sub = lay(id, group.dir().orElse(dir), g, groups, parent, depth + 1);
                subs.put(id, sub);
                sizes.add(new Box(0, 0, Math.max(sub.width(), widest(group.title(), EDGE_TEXT) + 24),
                        sub.height() + titleRoom(group)));
            }
        }
        var here = new ArrayList<Integer>();
        var from = new ArrayList<Integer>();
        var to = new ArrayList<Integer>();
        var labels = new ArrayList<String>();
        for (int i = 0; i < g.links().size(); i++) {
            var link = g.links().get(i);
            var a = held(link.from(), c, parent);
            var b = held(link.to(), c, parent);
            if (a == null || b == null || a.equals(b) && groups.containsKey(a)) {
                continue;
            }
            here.add(i);
            from.add(index.get(a));
            to.add(index.get(b));
            labels.add(link.label());
        }
        var besides = new ArrayList<int[]>();
        for (var b : g.besides()) {
            var target = held(b.target(), c, parent);
            if (g.sizes().containsKey(b.node()) && c.equals(parent.get(b.node())) && target != null
                    && !target.equals(b.node())) {
                besides.add(new int[] {index.get(b.node()), index.get(target), b.left() ? 1 : 0});
            }
        }
        var flat = flat(dir, sizes, from.stream().mapToInt(Integer::intValue).toArray(),
                to.stream().mapToInt(Integer::intValue).toArray(), labels, besides);
        var boxes = new LinkedHashMap<String, Box>();
        var frames = new LinkedHashMap<String, Box>();
        var routes = new HashMap<Integer, List<Point>>();
        var along = new HashMap<Integer, Dir>();
        for (int k = 0; k < items.size(); k++) {
            var id = items.get(k);
            var s = sizes.get(k);
            var centre = flat.centres()[k];
            var box = new Box(centre.x() - s.w() / 2, centre.y() - s.h() / 2, s.w(), s.h());
            var sub = subs.get(id);
            if (sub == null) {
                boxes.put(id, box);
                continue;
            }
            frames.put(id, box);
            float dx = box.x() + (box.w() - sub.width()) / 2;
            float dy = box.y() + titleRoom(groups.get(id));
            sub.frames().forEach((key, b) -> frames.put(key, moved(b, dx, dy)));
            sub.boxes().forEach((key, b) -> boxes.put(key, moved(b, dx, dy)));
            sub.routes().forEach((key, r) -> routes.put(key, r.stream().map(p -> new Point(p.x() + dx, p.y() + dy)).toList()));
            along.putAll(sub.along());
        }
        for (int j = 0; j < here.size(); j++) {
            int i = here.get(j);
            var link = g.links().get(i);
            var pts = new ArrayList<>(flat.routes().get(j));
            if (!pts.isEmpty() && !index.containsKey(link.from())) {
                pts.set(0, centre(link.from(), boxes, frames));
            }
            if (!pts.isEmpty() && !index.containsKey(link.to())) {
                pts.set(pts.size() - 1, centre(link.to(), boxes, frames));
            }
            routes.put(i, List.copyOf(pts));
            along.put(i, dir);
        }
        return new Local(boxes, frames, routes, along, flat.width(), flat.height());
    }

    private static Box moved(Box b, float dx, float dy) {
        return new Box(b.x() + dx, b.y() + dy, b.w(), b.h());
    }

    private static Point centre(String id, Map<String, Box> boxes, Map<String, Box> frames) {
        var b = boxes.containsKey(id) ? boxes.get(id) : frames.get(id);
        return new Point(b.cx(), b.cy());
    }

    /** One level laid out: each item's centre, each link's route through its placeholders, and the level's size. */
    private record Flat(Point[] centres, List<List<Point>> routes, float width, float height) {
    }

    /**
     * Items of {@code sizes} in ranks along {@code dir}, linked {@code from[i]} to {@code to[i]}; each of
     * {@code besides} ({@code {node, target, left}}) a node with no link, kept in its target's rank beside it.
     */
    private static Flat flat(Dir dir, List<Box> sizes, int[] from, int[] to, List<String> labels, List<int[]> besides) {
        int n = sizes.size();
        int e = from.length;
        boolean vertical = dir == Dir.TB || dir == Dir.BT;
        boolean[] linked = new boolean[n];
        for (int i = 0; i < e; i++) {
            linked[from[i]] = true;
            linked[to[i]] = true;
        }
        int[] anchor = new int[n];
        int[] side = new int[n];
        Arrays.fill(anchor, -1);
        for (var b : besides) {
            if (!linked[b[0]] && anchor[b[0]] < 0) {
                anchor[b[0]] = b[1];
                side[b[0]] = b[2] == 1 ? -1 : 1;
            }
        }
        for (int i = 0; i < n; i++) {
            if (anchor[i] >= 0 && anchor[anchor[i]] >= 0) {
                anchor[i] = -1;
            }
        }
        boolean[] reversed = backEdges(n, from, to);
        int[] rank = ranks(n, from, to, reversed);
        for (int i = 0; i < n; i++) {
            if (anchor[i] >= 0) {
                rank[i] = rank[anchor[i]];
            }
        }
        var vRank = new ArrayList<Integer>();
        for (int r : rank) {
            vRank.add(r);
        }
        var chains = new ArrayList<List<Integer>>();
        for (int i = 0; i < e; i++) {
            int a = reversed[i] ? to[i] : from[i];
            int b = reversed[i] ? from[i] : to[i];
            var chain = new ArrayList<Integer>();
            chain.add(a);
            if (a != b) {
                for (int r = rank[a] + 1; r < rank[b]; r++) {
                    chain.add(vRank.size());
                    vRank.add(r);
                }
                chain.add(b);
            }
            chains.add(chain);
        }
        int v = vRank.size();
        int ranks = 0;
        for (int r : vRank) {
            ranks = Math.max(ranks, r + 1);
        }
        var up = new ArrayList<List<Integer>>();
        var down = new ArrayList<List<Integer>>();
        for (int i = 0; i < v; i++) {
            up.add(new ArrayList<>());
            down.add(new ArrayList<>());
        }
        for (var chain : chains) {
            for (int i = 0; i + 1 < chain.size(); i++) {
                down.get(chain.get(i)).add(chain.get(i + 1));
                up.get(chain.get(i + 1)).add(chain.get(i));
            }
        }
        var layers = new ArrayList<List<Integer>>();
        for (int r = 0; r < ranks; r++) {
            layers.add(new ArrayList<>());
        }
        for (int i = 0; i < v; i++) {
            layers.get(vRank.get(i)).add(i);
        }
        order(layers, up, down);
        for (int i = 0; i < n; i++) {
            if (anchor[i] >= 0) {
                var layer = layers.get(rank[i]);
                layer.remove((Integer) i);
                int t = layer.indexOf(anchor[i]);
                layer.add(side[i] > 0 ? t + 1 : t, i);
            }
        }
        float[] cross = new float[v];
        float[] extent = new float[v];
        for (int i = 0; i < v; i++) {
            extent[i] = i < n ? (vertical ? sizes.get(i).w() : sizes.get(i).h()) : 0;
        }
        for (var layer : layers) {
            float at = 0;
            for (int x : layer) {
                cross[x] = at + extent[x] / 2;
                at += extent[x] + gap(x, n);
            }
        }
        for (int pass = 0; pass < 8; pass++) {
            boolean downward = pass % 2 == 0;
            for (int k = 0; k < ranks; k++) {
                int r = downward ? k : ranks - 1 - k;
                place(layers.get(r), downward ? up : down, cross, extent, n, anchor, side);
            }
        }
        var pairs = new LinkedHashMap<Long, List<Integer>>();
        for (int i = 0; i < e; i++) {
            var chain = chains.get(i);
            if (chain.size() == 2) {
                long key = (long) Math.min(chain.get(0), chain.get(1)) * v + Math.max(chain.get(0), chain.get(1));
                pairs.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
            }
        }
        var bend = new HashMap<Integer, Float>();
        var half = new HashMap<Integer, Float>();
        for (var same : pairs.values()) {
            if (same.size() < 2) {
                continue;
            }
            float step = 24;
            for (int i : same) {
                var label = labels.get(i);
                float room = vertical ? widest(label, EDGE_TEXT) + 20 : lineCount(label) * EDGE_TEXT * LINE + 14;
                step = Math.max(step, label.isEmpty() ? 24 : room);
            }
            for (int j = 0; j < same.size(); j++) {
                int i = same.get(j);
                var chain = chains.get(i);
                bend.put(i, (cross[chain.get(0)] + cross[chain.get(1)]) / 2 + (j - (same.size() - 1) / 2f) * step);
                half.put(i, step / 2);
            }
        }
        float least = Float.MAX_VALUE;
        float most = 0;
        for (int i = 0; i < v; i++) {
            least = Math.min(least, cross[i] - extent[i] / 2);
        }
        for (var b : bend.entrySet()) {
            least = Math.min(least, b.getValue() - half.get(b.getKey()));
        }
        float shift = MARGIN - least;
        for (int i = 0; i < v; i++) {
            cross[i] += shift;
            most = Math.max(most, cross[i] + extent[i] / 2);
        }
        for (var b : bend.entrySet()) {
            b.setValue(b.getValue() + shift);
            most = Math.max(most, b.getValue() + half.get(b.getKey()));
        }
        float[] depth = new float[ranks];
        float[] after = new float[ranks];
        for (int i = 0; i < n; i++) {
            depth[rank[i]] = Math.max(depth[rank[i]], vertical ? sizes.get(i).h() : sizes.get(i).w());
        }
        for (int i = 0; i < e; i++) {
            var label = labels.get(i);
            if (!label.isEmpty() && chains.get(i).size() > 1) {
                int r = vRank.get(chains.get(i).getFirst());
                float room = vertical ? lineCount(label) * EDGE_TEXT * LINE + 8 : widest(label, EDGE_TEXT) + 16;
                after[r] = Math.max(after[r], room);
            }
        }
        float[] main = new float[ranks];
        float at = MARGIN;
        for (int r = 0; r < ranks; r++) {
            main[r] = at + depth[r] / 2;
            at += depth[r] + RANK_GAP + after[r];
        }
        float length = n == 0 ? 2 * MARGIN : at - RANK_GAP - (ranks > 0 ? after[ranks - 1] : 0) + MARGIN;
        float breadth = n == 0 ? 2 * MARGIN : most + MARGIN;
        float width = vertical ? breadth : length;
        float height = vertical ? length : breadth;
        var centres = new Point[v];
        for (int i = 0; i < v; i++) {
            centres[i] = at(dir, cross[i], main[vRank.get(i)], width, height);
        }
        var routes = new ArrayList<List<Point>>();
        for (int i = 0; i < e; i++) {
            var points = new ArrayList<Point>();
            var chain = chains.get(i);
            for (int x : chain) {
                if (x < n) {
                    points.add(centres[x]);
                } else {
                    float m = main[vRank.get(x)];
                    float d = depth[vRank.get(x)] / 2;
                    points.add(at(dir, cross[x], m - d, width, height));
                    points.add(at(dir, cross[x], m + d, width, height));
                }
            }
            if (chain.size() > 1) {
                int a = chain.getFirst();
                int b = chain.getLast();
                float leave = main[vRank.get(a)] + depth[vRank.get(a)] / 2;
                float reach = main[vRank.get(b)] - depth[vRank.get(b)] / 2;
                boolean exits = along(sizes, a, vertical) < depth[vRank.get(a)] - 1;
                if (exits) {
                    points.add(1, at(dir, cross[a], leave, width, height));
                }
                if (along(sizes, b, vertical) < depth[vRank.get(b)] - 1) {
                    points.add(points.size() - 1, at(dir, cross[b], reach, width, height));
                }
                if (bend.containsKey(i)) {
                    points.add(exits ? 2 : 1, at(dir, bend.get(i), (leave + reach) / 2, width, height));
                }
            }
            if (reversed[i]) {
                java.util.Collections.reverse(points);
            }
            routes.add(points);
        }
        return new Flat(Arrays.copyOf(centres, n), routes, width, height);
    }

    private static float along(List<Box> sizes, int x, boolean vertical) {
        return x < sizes.size() ? (vertical ? sizes.get(x).h() : sizes.get(x).w()) : 0;
    }

    /** The point {@code cross} across the ranks and {@code main} along them, for {@code dir}. */
    private static Point at(Dir dir, float cross, float main, float width, float height) {
        return switch (dir) {
            case TB -> new Point(cross, main);
            case BT -> new Point(cross, height - main);
            case LR -> new Point(main, cross);
            case RL -> new Point(width - main, cross);
        };
    }

    private static float gap(int vertex, int real) {
        return vertex < real ? NODE_GAP : NODE_GAP / 2;
    }

    /** The edges a depth-first search finds going back to a node it is inside of: turned round, they leave no cycle. */
    private static boolean[] backEdges(int n, int[] from, int[] to) {
        var out = new ArrayList<List<Integer>>();
        for (int i = 0; i < n; i++) {
            out.add(new ArrayList<>());
        }
        for (int i = 0; i < from.length; i++) {
            out.get(from[i]).add(i);
        }
        boolean[] back = new boolean[from.length];
        int[] state = new int[n];
        for (int start = 0; start < n; start++) {
            if (state[start] != 0) {
                continue;
            }
            var stack = new ArrayDeque<int[]>();
            stack.push(new int[] {start, 0});
            state[start] = 1;
            while (!stack.isEmpty()) {
                var top = stack.peek();
                var edges = out.get(top[0]);
                if (top[1] >= edges.size()) {
                    state[top[0]] = 2;
                    stack.pop();
                    continue;
                }
                int edge = edges.get(top[1]++);
                int next = to[edge];
                if (state[next] == 1) {
                    back[edge] = true;
                } else if (state[next] == 0) {
                    state[next] = 1;
                    stack.push(new int[] {next, 0});
                }
            }
        }
        return back;
    }

    /** Each node's rank: one more than the deepest node that leads to it, the edges turned as {@code reversed} says. */
    private static int[] ranks(int n, int[] from, int[] to, boolean[] reversed) {
        var out = new ArrayList<List<Integer>>();
        for (int i = 0; i < n; i++) {
            out.add(new ArrayList<>());
        }
        int[] in = new int[n];
        for (int i = 0; i < from.length; i++) {
            int a = reversed[i] ? to[i] : from[i];
            int b = reversed[i] ? from[i] : to[i];
            if (a != b) {
                out.get(a).add(b);
                in[b]++;
            }
        }
        int[] rank = new int[n];
        var ready = new ArrayDeque<Integer>();
        for (int i = 0; i < n; i++) {
            if (in[i] == 0) {
                ready.add(i);
            }
        }
        while (!ready.isEmpty()) {
            int a = ready.poll();
            for (int b : out.get(a)) {
                rank[b] = Math.max(rank[b], rank[a] + 1);
                if (--in[b] == 0) {
                    ready.add(b);
                }
            }
        }
        return rank;
    }

    /** The layers in the order with the fewest crossings that sweeps of barycentres found. */
    private static void order(List<List<Integer>> layers, List<List<Integer>> up, List<List<Integer>> down) {
        int v = up.size();
        if (v > 600) {
            return;
        }
        var best = copy(layers);
        int fewest = crossings(layers, down);
        for (int pass = 0; pass < 12 && fewest > 0; pass++) {
            boolean downward = pass % 2 == 0;
            for (int k = 1; k < layers.size(); k++) {
                int r = downward ? k : layers.size() - 1 - k;
                var other = layers.get(downward ? r - 1 : r + 1);
                var place = new HashMap<Integer, Integer>();
                for (int i = 0; i < other.size(); i++) {
                    place.put(other.get(i), i);
                }
                var layer = layers.get(r);
                var at = new HashMap<Integer, Double>();
                for (int i = 0; i < layer.size(); i++) {
                    int x = layer.get(i);
                    var near = (downward ? up : down).get(x);
                    final int self = i;
                    at.put(x, near.isEmpty() ? self : near.stream().mapToInt(place::get).average().orElse(self));
                }
                layer.sort((a, b) -> Double.compare(at.get(a), at.get(b)));
            }
            int now = crossings(layers, down);
            if (now < fewest) {
                fewest = now;
                best = copy(layers);
            }
        }
        for (int r = 0; r < layers.size(); r++) {
            layers.set(r, best.get(r));
        }
    }

    private static List<List<Integer>> copy(List<List<Integer>> layers) {
        var out = new ArrayList<List<Integer>>();
        for (var l : layers) {
            out.add(new ArrayList<>(l));
        }
        return out;
    }

    private static int crossings(List<List<Integer>> layers, List<List<Integer>> down) {
        int count = 0;
        for (int r = 0; r + 1 < layers.size(); r++) {
            var next = new HashMap<Integer, Integer>();
            for (int i = 0; i < layers.get(r + 1).size(); i++) {
                next.put(layers.get(r + 1).get(i), i);
            }
            var pairs = new ArrayList<int[]>();
            var layer = layers.get(r);
            for (int i = 0; i < layer.size(); i++) {
                for (int b : down.get(layer.get(i))) {
                    pairs.add(new int[] {i, next.get(b)});
                }
            }
            for (int i = 0; i < pairs.size(); i++) {
                for (int j = i + 1; j < pairs.size(); j++) {
                    var p = pairs.get(i);
                    var q = pairs.get(j);
                    if ((p[0] - q[0]) * (p[1] - q[1]) < 0) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    /**
     * One layer's places: each where its neighbours' mean puts it (a node kept beside another, beside it), then
     * pushed apart in order, then centred.
     */
    private static void place(List<Integer> layer, List<List<Integer>> near, float[] cross, float[] extent, int real,
                              int[] anchor, int[] side) {
        if (layer.isEmpty()) {
            return;
        }
        float[] want = new float[layer.size()];
        for (int i = 0; i < layer.size(); i++) {
            int x = layer.get(i);
            var ns = near.get(x);
            if (x < real && anchor[x] >= 0) {
                int t = anchor[x];
                want[i] = cross[t] + side[x] * (extent[t] / 2 + NODE_GAP / 2 + extent[x] / 2);
                continue;
            }
            want[i] = ns.isEmpty() ? cross[x] : (float) ns.stream().mapToDouble(y -> cross[y]).average().orElse(cross[x]);
        }
        float[] left = new float[layer.size()];
        for (int i = 0; i < layer.size(); i++) {
            int x = layer.get(i);
            float least = i == 0 ? -Float.MAX_VALUE
                    : left[i - 1] + extent[layer.get(i - 1)] / 2 + gap(layer.get(i - 1), real) + extent[x] / 2;
            left[i] = Math.max(want[i], least);
        }
        float[] right = new float[layer.size()];
        for (int i = layer.size() - 1; i >= 0; i--) {
            int x = layer.get(i);
            float most = i == layer.size() - 1 ? Float.MAX_VALUE
                    : right[i + 1] - extent[layer.get(i + 1)] / 2 - gap(x, real) - extent[x] / 2;
            right[i] = Math.min(want[i], most);
        }
        for (int i = 0; i < layer.size(); i++) {
            cross[layer.get(i)] = (left[i] + right[i]) / 2;
        }
        for (int i = 1; i < layer.size(); i++) { // the mean of two orders can overlap: keep the order apart
            int a = layer.get(i - 1);
            int b = layer.get(i);
            float least = cross[a] + extent[a] / 2 + gap(a, real) + extent[b] / 2;
            if (cross[b] < least) {
                cross[b] = least;
            }
        }
    }

    // ---- drawing ---------------------------------------------------------------------------------------------------

    /**
     * The colours a diagram is drawn in: text, a node's fill and edge, lines, the paper, a frame's edge and fill, a
     * note's fill and edge, what is critical, and the colours that tell a chart's series apart, in order.
     */
    record Palette(Color text, Color fill, Color stroke, Color line, Color paper, Color frame, Color frameFill,
                   Color note, Color noteStroke, Color critical, List<Color> series) {

        Palette {
            series = List.copyOf(series);
            if (series.isEmpty()) {
                throw new IllegalArgumentException("a palette needs at least one series colour");
            }
        }

        /** The colour of series {@code i}, the colours repeating past the last. */
        Color series(int i) {
            return series.get(Math.floorMod(i, series.size()));
        }

        /**
         * From the look: nodes tinted with its info colour, lines in its muted text, critical in its destructive
         * colour, series in its terminal's blue, green, yellow, magenta, cyan and red, then their bright forms.
         */
        static Palette of(lotus.kit.Theme t) {
            var ansi = lotus.kit.TermColors.of(t).ansi();
            var series = new ArrayList<Color>();
            for (int i : new int[] {4, 2, 3, 5, 6, 1, 12, 10, 11, 13, 14, 9}) {
                series.add(ansi.get(i));
            }
            return new Palette(t.foreground(), t.info().withAlpha(t.darkMode() ? 0.16 : 0.10), t.info().withAlpha(0.65),
                    t.mutedForeground(), t.background(), t.border(), t.muted().withAlpha(0.5),
                    t.warning().withAlpha(t.darkMode() ? 0.16 : 0.12), t.warning().withAlpha(0.55), t.destructive(),
                    series);
        }
    }

    static String f(float x) {
        return String.format(Locale.ROOT, "%.1f", x);
    }

    /** {@code f} drawn: frames, links, their labels, then the nodes over them. */
    static Drawing draw(Flow flow, Palette p) {
        var laid = layout(flow);
        var shapes = new ArrayList<Drawing.Shape>();
        frames(shapes, laid, flow.groups(), p);
        var labels = new ArrayList<Drawing.Shape>();
        for (int i = 0; i < flow.edges().size(); i++) {
            var edge = flow.edges().get(i);
            var a = laid.at(edge.from());
            var b = laid.at(edge.to());
            var route = laid.routes().get(i);
            if (a.isEmpty() || b.isEmpty() || route.isEmpty()) {
                continue;
            }
            var ends = link(shapes, route, laid.along().get(i), a.get(), shapeOf(flow, edge.from()), b.get(),
                    shapeOf(flow, edge.to()), edge.both() ? edge.head() : Head.NONE, edge.head(),
                    edge.line() == Line.THICK ? 3 : 1.5f, edge.line() == Line.DOTTED ? 4 : 0, p.line(), p);
            label(labels, edge.label(), ends.middle(), p);
        }
        shapes.addAll(labels);
        for (var node : flow.nodes()) {
            var b = laid.boxes().get(node.id());
            shapes.add(new Path(outline(b, node.shape()), Optional.of(p.paper()), Optional.empty(), 0, 0));
            shapes.add(new Path(outline(b, node.shape()), Optional.of(p.fill()), Optional.of(p.stroke()), 1.2f, 0));
            if (node.shape() == Shape.SUBROUTINE) {
                shapes.add(Path.line("M " + f(b.x() + 8) + " " + f(b.y()) + " V " + f(b.y() + b.h()) + " M "
                        + f(b.x() + b.w() - 8) + " " + f(b.y()) + " V " + f(b.y() + b.h()), p.stroke(), 1.2f));
            }
            if (node.shape() == Shape.CYLINDER) {
                float ry = 7;
                shapes.add(Path.line("M " + f(b.x()) + " " + f(b.y() + ry) + " A " + f(b.w() / 2) + " " + f(ry)
                        + " 0 0 0 " + f(b.x() + b.w()) + " " + f(b.y() + ry), p.stroke(), 1.2f));
            }
            float cy = node.shape() == Shape.CYLINDER ? b.cy() + 4 : b.cy();
            lines(shapes, node.label(), b.cx(), cy, NODE_TEXT, p.text(), FontWeight.REGULAR);
        }
        return new Drawing(Math.max(1, laid.width()), Math.max(1, laid.height()), shapes);
    }

    /** The groups' frames, outer ones first, each titled at its top left; an untitled one dashed. */
    static void frames(List<Drawing.Shape> out, Laid laid, List<Group> groups, Palette p) {
        var byId = new HashMap<String, Group>();
        for (var g : groups) {
            byId.putIfAbsent(g.id(), g);
        }
        laid.frames().forEach((id, b) -> {
            var g = byId.get(id);
            if (g == null) {
                return;
            }
            if (g.title().isEmpty()) {
                out.add(new Path(rounded(b, 6), Optional.empty(), Optional.of(p.frame()), 1, 5));
                return;
            }
            out.add(new Path(rounded(b, 6), Optional.of(p.frameFill()), Optional.of(p.frame()), 1, 0));
            out.add(new Label(b.x() + 10, b.y() + 8 + EDGE_TEXT * LINE / 2, g.title(), EDGE_TEXT, p.text(),
                    FontWeight.MEDIUM, Anchor.START));
        });
    }

    /** A link's label on the paper's colour at {@code at}; nothing for an empty one. */
    static void label(List<Drawing.Shape> out, String text, Point at, Palette p) {
        if (text.isEmpty()) {
            return;
        }
        float w = widest(text, EDGE_TEXT) + 10;
        float h = lineCount(text) * EDGE_TEXT * LINE + 4;
        out.add(Path.filled(rounded(new Box(at.x() - w / 2, at.y() - h / 2, w, h), 4), p.paper()));
        lines(out, text, at.x(), at.y(), EDGE_TEXT, p.line(), FontWeight.REGULAR);
    }

    /**
     * Where a drawn link meets its two ends ({@code start}, {@code end}), the points it comes from toward each, so a
     * text set beside an end can stand back along the line, and where its label goes.
     */
    record Ends(Point start, Point startFrom, Point end, Point endFrom, Point middle) {
    }

    /**
     * The link along {@code route} from box {@code a} to box {@code b}: curves that leave and reach each rank along
     * {@code along}, clipped to the outlines, with {@code startHead} and {@code endHead}; a route of one point is a
     * loop off the box's side.
     */
    static Ends link(List<Drawing.Shape> out, List<Point> route, Dir along, Box a, Shape shapeA, Box b, Shape shapeB,
                     Head startHead, Head endHead, float width, float dash, Color c, Palette p) {
        boolean vertical = along == Dir.TB || along == Dir.BT;
        if (route.size() < 2) {
            float x = a.x() + a.w();
            float y = a.cy();
            var d = "M " + f(x) + " " + f(y - 8) + " C " + f(x + 34) + " " + f(y - 30) + " " + f(x + 34) + " "
                    + f(y + 30) + " " + f(x + 2) + " " + f(y + 8);
            out.add(new Path(d, Optional.empty(), Optional.of(c), width, dash));
            var tail = new Point(x + 30, y + 22);
            var tip = new Point(x, y + 8);
            out.add(head(tail, tip, endHead, c, p.paper()));
            return new Ends(new Point(x, y - 8), new Point(x + 30, y - 22), tip, tail, new Point(x + 34, y));
        }
        var start = clip(a, shapeA, route.get(1));
        var end = clip(b, shapeB, route.get(route.size() - 2));
        var pts = new ArrayList<>(route);
        pts.set(0, start);
        pts.set(pts.size() - 1, end);
        var d = new StringBuilder();
        Point lastControl = start;
        Point firstControl = start;
        for (int k = 0; k + 1 < pts.size(); k++) {
            var s = pts.get(k);
            var t = pts.get(k + 1);
            float half = vertical ? (t.y() - s.y()) / 2 : (t.x() - s.x()) / 2;
            var c1 = vertical ? new Point(s.x(), s.y() + half) : new Point(s.x() + half, s.y());
            var c2 = vertical ? new Point(t.x(), t.y() - half) : new Point(t.x() - half, t.y());
            if (k == 0) {
                firstControl = c1;
                var begin = toward(s, c1, inset(startHead));
                d.append("M ").append(f(begin.x())).append(' ').append(f(begin.y()));
            }
            var finish = k + 2 == pts.size() ? toward(t, c2, inset(endHead)) : t;
            d.append(" C ").append(f(c1.x())).append(' ').append(f(c1.y())).append(' ').append(f(c2.x()))
                    .append(' ').append(f(c2.y())).append(' ').append(f(finish.x())).append(' ').append(f(finish.y()));
            lastControl = c2;
        }
        out.add(new Path(d.toString(), Optional.empty(), Optional.of(c), width, dash));
        out.add(head(lastControl, end, endHead, c, p.paper()));
        out.add(head(firstControl, start, startHead, c, p.paper()));
        return new Ends(start, firstControl, end, lastControl, middle(pts));
    }

    /** How far a line stops short of its end so that {@code head} meets it. */
    private static float inset(Head head) {
        return switch (head) {
            case NONE, OPEN -> 0;
            case ARROW, CIRCLE, CROSS -> 5;
            case TRIANGLE -> 12;
            case DIAMOND, DIAMOND_FILLED -> 14;
            case LOLLIPOP -> 10;
        };
    }

    static Shape shapeOf(Flow flow, String id) {
        return flow.nodes().stream().filter(n -> n.id().equals(id)).findFirst().map(FlowNode::shape).orElse(Shape.RECT);
    }

    /** Where a route is labelled: its middle point, or halfway between its two middle points. */
    private static Point middle(List<Point> pts) {
        if (pts.size() % 2 == 1) {
            return pts.get(pts.size() / 2);
        }
        var s = pts.get(pts.size() / 2 - 1);
        var t = pts.get(pts.size() / 2);
        return new Point((s.x() + t.x()) / 2, (s.y() + t.y()) / 2);
    }

    /** {@code p} moved {@code by} toward {@code q}. */
    static Point toward(Point p, Point q, float by) {
        float dx = q.x() - p.x();
        float dy = q.y() - p.y();
        float len = (float) Math.hypot(dx, dy);
        return len < 1e-3 ? p : new Point(p.x() + dx / len * by, p.y() + dy / len * by);
    }

    /** Where the line from box {@code b}'s centre toward {@code q} leaves its outline. */
    static Point clip(Box b, Shape shape, Point q) {
        float dx = q.x() - b.cx();
        float dy = q.y() - b.cy();
        if (Math.abs(dx) < 1e-3 && Math.abs(dy) < 1e-3) {
            return new Point(b.cx(), b.cy());
        }
        float hw = b.w() / 2;
        float hh = b.h() / 2;
        float t = switch (shape) {
            case CIRCLE -> hw / (float) Math.hypot(dx, dy);
            case DIAMOND -> 1 / (Math.abs(dx) / hw + Math.abs(dy) / hh);
            default -> Math.min(Math.abs(dx) < 1e-3 ? Float.MAX_VALUE : hw / Math.abs(dx),
                    Math.abs(dy) < 1e-3 ? Float.MAX_VALUE : hh / Math.abs(dy));
        };
        t = Math.min(t, 1);
        return new Point(b.cx() + dx * t, b.cy() + dy * t);
    }

    /** A link's head at {@code at}, pointing away from {@code from}; hollow ones filled with {@code paper}. */
    static Drawing.Shape head(Point from, Point at, Head head, Color c, Color paper) {
        float dx = at.x() - from.x();
        float dy = at.y() - from.y();
        float len = (float) Math.hypot(dx, dy);
        if (len < 1e-3) {
            dx = 0;
            dy = 1;
            len = 1;
        }
        float ux = dx / len;
        float uy = dy / len;
        return switch (head) {
            case NONE -> Path.line("M " + f(at.x()) + " " + f(at.y()), c, 0);
            case ARROW -> {
                float bx = at.x() - ux * 9;
                float by = at.y() - uy * 9;
                yield Path.filled("M " + f(at.x()) + " " + f(at.y()) + " L " + f(bx - uy * 4.5f) + " "
                        + f(by + ux * 4.5f) + " L " + f(bx + uy * 4.5f) + " " + f(by - ux * 4.5f) + " Z", c);
            }
            case CIRCLE -> Path.filled(circle(at.x() - ux * 4, at.y() - uy * 4, 4), c);
            case CROSS -> {
                float cx = at.x() - ux * 5;
                float cy = at.y() - uy * 5;
                yield Path.line("M " + f(cx - 4) + " " + f(cy - 4) + " L " + f(cx + 4) + " " + f(cy + 4) + " M "
                        + f(cx - 4) + " " + f(cy + 4) + " L " + f(cx + 4) + " " + f(cy - 4), c, 1.8f);
            }
            case TRIANGLE -> {
                float bx = at.x() - ux * 12;
                float by = at.y() - uy * 12;
                yield new Path(polygon(at.x(), at.y(), bx - uy * 6, by + ux * 6, bx + uy * 6, by - ux * 6),
                        Optional.of(paper), Optional.of(c), 1.3f, 0);
            }
            case DIAMOND, DIAMOND_FILLED -> {
                float mx = at.x() - ux * 7;
                float my = at.y() - uy * 7;
                var d = polygon(at.x(), at.y(), mx - uy * 5, my + ux * 5, at.x() - ux * 14, at.y() - uy * 14,
                        mx + uy * 5, my - ux * 5);
                yield new Path(d, Optional.of(head == Head.DIAMOND ? paper : c), Optional.of(c), 1.3f, 0);
            }
            case OPEN -> {
                float bx = at.x() - ux * 10;
                float by = at.y() - uy * 10;
                yield Path.line("M " + f(bx - uy * 5) + " " + f(by + ux * 5) + " L " + f(at.x()) + " " + f(at.y())
                        + " L " + f(bx + uy * 5) + " " + f(by - ux * 5), c, 1.5f);
            }
            case LOLLIPOP -> new Path(circle(at.x() - ux * 5, at.y() - uy * 5, 5), Optional.of(paper), Optional.of(c),
                    1.3f, 0);
        };
    }

    static String circle(float cx, float cy, float r) {
        return "M " + f(cx - r) + " " + f(cy) + " A " + f(r) + " " + f(r) + " 0 1 0 " + f(cx + r) + " " + f(cy)
                + " A " + f(r) + " " + f(r) + " 0 1 0 " + f(cx - r) + " " + f(cy) + " Z";
    }

    static String rounded(Box b, float r) {
        float x = b.x();
        float y = b.y();
        float w = b.w();
        float h = b.h();
        r = Math.min(r, Math.min(w, h) / 2);
        return "M " + f(x + r) + " " + f(y) + " H " + f(x + w - r) + " A " + f(r) + " " + f(r) + " 0 0 1 " + f(x + w)
                + " " + f(y + r) + " V " + f(y + h - r) + " A " + f(r) + " " + f(r) + " 0 0 1 " + f(x + w - r) + " "
                + f(y + h) + " H " + f(x + r) + " A " + f(r) + " " + f(r) + " 0 0 1 " + f(x) + " " + f(y + h - r)
                + " V " + f(y + r) + " A " + f(r) + " " + f(r) + " 0 0 1 " + f(x + r) + " " + f(y) + " Z";
    }

    static String polygon(float... xy) {
        var d = new StringBuilder("M ").append(f(xy[0])).append(' ').append(f(xy[1]));
        for (int i = 2; i < xy.length; i += 2) {
            d.append(" L ").append(f(xy[i])).append(' ').append(f(xy[i + 1]));
        }
        return d.append(" Z").toString();
    }

    /** A node's outline in box {@code b}. */
    private static String outline(Box b, Shape s) {
        float x = b.x();
        float y = b.y();
        float w = b.w();
        float h = b.h();
        float k = h * 0.3f;
        return switch (s) {
            case RECT, SUBROUTINE -> rounded(b, 2);
            case ROUND -> rounded(b, 8);
            case STADIUM -> rounded(b, h / 2);
            case CIRCLE -> circle(b.cx(), b.cy(), w / 2);
            case DIAMOND -> polygon(b.cx(), y, x + w, b.cy(), b.cx(), y + h, x, b.cy());
            case HEXAGON -> polygon(x + k, y, x + w - k, y, x + w, b.cy(), x + w - k, y + h, x + k, y + h, x, b.cy());
            case PARALLELOGRAM -> polygon(x + k, y, x + w, y, x + w - k, y + h, x, y + h);
            case TRAPEZOID -> polygon(x + k, y, x + w - k, y, x + w, y + h, x, y + h);
            case ASYMMETRIC -> polygon(x, y, x + w, y, x + w, y + h, x, y + h, x + k, b.cy());
            case CYLINDER -> {
                float ry = 7;
                yield "M " + f(x) + " " + f(y + ry) + " A " + f(w / 2) + " " + f(ry) + " 0 0 1 " + f(x + w) + " "
                        + f(y + ry) + " V " + f(y + h - ry) + " A " + f(w / 2) + " " + f(ry) + " 0 0 1 " + f(x) + " "
                        + f(y + h - ry) + " Z";
            }
        };
    }

    /** {@code text}'s lines centred on {@code (x, y)}. */
    static void lines(List<Drawing.Shape> out, String text, float x, float y, float size, Color c, FontWeight w) {
        var ls = text.lines().toList();
        if (ls.isEmpty()) {
            return;
        }
        float step = size * LINE;
        float top = y - step * (ls.size() - 1) / 2;
        for (int i = 0; i < ls.size(); i++) {
            out.add(new Label(x, top + i * step, ls.get(i), size, c, w, Anchor.MIDDLE));
        }
    }

    // ---- sequence layout and drawing --------------------------------------------------------------------------------

    /** The text size in a sequence diagram. */
    static final float SEQ_TEXT = 13;

    /** Where a sequence diagram's parts stand: each participant's centre, each step's height, its size. */
    record Rows(float[] centres, float[] tops, float width, float height) {
    }

    private static final float BOX_H = 36, ACTOR_GAP = 40, MESSAGE_ROW = 40, SELF_ROW = 52;

    /** {@code s}'s participants spaced so every message's text fits between them, and each step's top. */
    static Rows rows(Sequence s) {
        var actors = s.actors();
        int n = actors.size();
        var index = new HashMap<String, Integer>();
        for (int i = 0; i < n; i++) {
            index.put(actors.get(i).id(), i);
        }
        float[] half = new float[n];
        for (int i = 0; i < n; i++) {
            half[i] = Math.max(40, widest(actors.get(i).label(), SEQ_TEXT) / 2 + 14);
        }
        float[] gap = new float[Math.max(0, n - 1)];
        for (int i = 0; i + 1 < n; i++) {
            gap[i] = half[i] + half[i + 1] + ACTOR_GAP;
        }
        int number = 0;
        for (var step : s.steps()) {
            if (step instanceof Message m) {
                number++;
                var text = (s.numbered() ? number + " " : "") + m.text();
                int a = index.get(m.from());
                int b = index.get(m.to());
                float need = widest(text, SEQ_TEXT) + 24;
                if (a == b) {
                    if (a + 1 < n) {
                        gap[a] = Math.max(gap[a], need + 30);
                    }
                    continue;
                }
                int lo = Math.min(a, b);
                int hi = Math.max(a, b);
                float have = 0;
                for (int i = lo; i < hi; i++) {
                    have += gap[i];
                }
                if (have < need) {
                    gap[hi - 1] += need - have;
                }
            } else if (step instanceof Note note && note.side() != Side.OVER) {
                int a = index.get(note.actors().getFirst());
                float need = widest(note.text(), SEQ_TEXT) + 40;
                if (note.side() == Side.RIGHT && a + 1 < n) {
                    gap[a] = Math.max(gap[a], need + half[a]);
                } else if (note.side() == Side.LEFT && a > 0) {
                    gap[a - 1] = Math.max(gap[a - 1], need + half[a]);
                }
            }
        }
        float[] centres = new float[n];
        float leftRoom = MARGIN + half[0];
        for (var step : s.steps()) { // a note left of the first participant needs room before it
            if (step instanceof Note note && note.side() == Side.LEFT && index.get(note.actors().getFirst()) == 0) {
                leftRoom = Math.max(leftRoom, MARGIN + widest(note.text(), SEQ_TEXT) + 40 + 10);
            }
        }
        centres[0] = leftRoom;
        for (int i = 1; i < n; i++) {
            centres[i] = centres[i - 1] + gap[i - 1];
        }
        float right = centres[n - 1] + half[n - 1] + MARGIN;
        for (var step : s.steps()) {
            if (step instanceof Message m && m.from().equals(m.to()) && index.get(m.from()) == n - 1) {
                right = Math.max(right, centres[n - 1] + widest(m.text(), SEQ_TEXT) + 60);
            }
            if (step instanceof Note note && note.side() == Side.RIGHT && index.get(note.actors().getFirst()) == n - 1) {
                right = Math.max(right, centres[n - 1] + widest(note.text(), SEQ_TEXT) + 50);
            }
        }
        float[] tops = new float[s.steps().size() + 1];
        float y = MARGIN + BOX_H + 26;
        for (int i = 0; i < s.steps().size(); i++) {
            tops[i] = y;
            y += switch (s.steps().get(i)) {
                case Message m -> (m.from().equals(m.to()) ? SELF_ROW : MESSAGE_ROW)
                        + (lineCount(m.text()) - 1) * SEQ_TEXT * LINE;
                case Note note -> lineCount(note.text()) * SEQ_TEXT * LINE + 22;
                case Open o -> o.kind().equals("rect") ? 10 : 30;
                case Else e -> 30;
                case Close c -> 14;
                case Activate a -> 0;
            };
        }
        tops[s.steps().size()] = y;
        float height = y + 10 + BOX_H + 14 + MARGIN;
        return new Rows(centres, tops, right, height);
    }

    /** {@code s} drawn: participants at the top and the bottom, their lifelines, then every step in order. */
    static Drawing draw(Sequence s, Palette p) {
        var rows = rows(s);
        var actors = s.actors();
        var index = new HashMap<String, Integer>();
        for (int i = 0; i < actors.size(); i++) {
            index.put(actors.get(i).id(), i);
        }
        var back = new ArrayList<Drawing.Shape>();
        var shapes = new ArrayList<Drawing.Shape>();
        float bottom = rows.tops()[s.steps().size()] + 10;
        for (int i = 0; i < actors.size(); i++) {
            float x = rows.centres()[i];
            back.add(new Path("M " + f(x) + " " + f(MARGIN + BOX_H) + " V " + f(bottom), Optional.empty(),
                    Optional.of(p.line().withAlpha(0.6)), 1, 4));
            actor(shapes, actors.get(i), x, MARGIN, p);
            actor(shapes, actors.get(i), x, bottom, p);
        }
        var activeSince = new HashMap<Integer, ArrayDeque<Float>>();
        var blocks = new ArrayDeque<float[]>(); // start y, kind index into kinds list
        var kinds = new ArrayDeque<Open>();
        var elses = new ArrayDeque<List<float[]>>();
        int number = 0;
        float leftmost = rows.centres()[0];
        float rightmost = rows.centres()[actors.size() - 1];
        for (int i = 0; i < s.steps().size(); i++) {
            float top = rows.tops()[i];
            float next = rows.tops()[i + 1];
            switch (s.steps().get(i)) {
                case Message m -> {
                    number++;
                    int a = index.get(m.from());
                    int b = index.get(m.to());
                    float xa = rows.centres()[a];
                    float xb = rows.centres()[b];
                    var text = (s.numbered() ? number + " " : "") + m.text();
                    float lines = lineCount(text);
                    float y = top + lines * SEQ_TEXT * LINE + 6;
                    float dash = m.dashed() ? 4 : 0;
                    if (a == b) {
                        var d = "M " + f(xa) + " " + f(y) + " H " + f(xa + 36) + " V " + f(y + 18) + " H " + f(xa + 4);
                        shapes.add(new Path(d, Optional.empty(), Optional.of(p.line()), 1.4f, dash));
                        shapes.add(tip(new Point(xa + 36, y + 18), new Point(xa, y + 18), m.tip(), p.line()));
                        lines(shapes, text, xa + 6 + widest(text, SEQ_TEXT) / 2, top + lines * SEQ_TEXT * LINE / 2,
                                SEQ_TEXT, p.text(), FontWeight.REGULAR);
                    } else {
                        float dir = Math.signum(xb - xa);
                        float end = xb - dir * (m.tip() == Tip.NONE ? 0 : 2);
                        shapes.add(new Path("M " + f(xa) + " " + f(y) + " H " + f(end - dir * 6), Optional.empty(),
                                Optional.of(p.line()), 1.4f, dash));
                        shapes.add(tip(new Point(xa, y), new Point(end, y), m.tip(), p.line()));
                        lines(shapes, text, (xa + xb) / 2, top + lines * SEQ_TEXT * LINE / 2, SEQ_TEXT, p.text(),
                                FontWeight.REGULAR);
                    }
                    if (m.activate() == 1) {
                        activeSince.computeIfAbsent(b, x -> new ArrayDeque<>()).push(y);
                    } else if (m.activate() == -1) {
                        var stack = activeSince.get(a);
                        if (stack != null && !stack.isEmpty()) {
                            activation(back, rows.centres()[a], stack.pop(), y, p);
                        }
                    }
                }
                case Activate act -> {
                    int a = index.get(act.actor());
                    if (act.on()) {
                        activeSince.computeIfAbsent(a, x -> new ArrayDeque<>()).push(top);
                    } else {
                        var stack = activeSince.get(a);
                        if (stack != null && !stack.isEmpty()) {
                            activation(back, rows.centres()[a], stack.pop(), top, p);
                        }
                    }
                }
                case Note note -> {
                    int a = index.get(note.actors().getFirst());
                    int b = index.get(note.actors().getLast());
                    float w = widest(note.text(), SEQ_TEXT) + 20;
                    float h = next - top - 10;
                    float x0;
                    float x1;
                    switch (note.side()) {
                        case LEFT -> {
                            x1 = rows.centres()[a] - 10;
                            x0 = x1 - w;
                        }
                        case RIGHT -> {
                            x0 = rows.centres()[a] + 10;
                            x1 = x0 + w;
                        }
                        default -> {
                            float lo = Math.min(rows.centres()[a], rows.centres()[b]);
                            float hi = Math.max(rows.centres()[a], rows.centres()[b]);
                            float c = (lo + hi) / 2;
                            float half = Math.max(w, hi - lo + 40) / 2;
                            x0 = c - half;
                            x1 = c + half;
                        }
                    }
                    var box = new Box(x0, top + 4, x1 - x0, h);
                    shapes.add(new Path(rounded(box, 3), Optional.of(p.paper()), Optional.empty(), 0, 0));
                    shapes.add(new Path(rounded(box, 3), Optional.of(p.note()), Optional.of(p.noteStroke()), 1, 0));
                    lines(shapes, note.text(), box.cx(), box.cy(), SEQ_TEXT, p.text(), FontWeight.REGULAR);
                }
                case Open o -> {
                    blocks.push(new float[] {top});
                    kinds.push(o);
                    elses.push(new ArrayList<>());
                }
                case Else e -> {
                    if (!elses.isEmpty()) {
                        elses.peek().add(new float[] {top + 4});
                        var label = e.label().isEmpty() ? "" : "[" + e.label() + "]";
                        shapes.add(new Label(leftmost - 30, top + 18, label, SEQ_TEXT - 1, p.line(), FontWeight.REGULAR,
                                Anchor.START));
                        elses.peek().getLast()[0] = top + 4;
                    }
                }
                case Close c -> {
                    if (!blocks.isEmpty()) {
                        float start = blocks.pop()[0];
                        var o = kinds.pop();
                        var parts = elses.pop();
                        int depth = blocks.size();
                        float x0 = leftmost - 40 + depth * 8;
                        float x1 = rightmost + 40 - depth * 8;
                        var frame = new Box(x0, start + 4, x1 - x0, top + 6 - start);
                        if (o.kind().equals("rect")) {
                            back.addFirst(Path.filled(rounded(frame, 4), p.frameFill()));
                            continue;
                        }
                        shapes.add(new Path(rounded(frame, 4), Optional.empty(), Optional.of(p.frame()), 1, 0));
                        float tw = width(o.kind(), SEQ_TEXT - 1) + 16;
                        shapes.add(Path.filled(polygon(x0, start + 4, x0 + tw, start + 4, x0 + tw, start + 16,
                                x0 + tw - 6, start + 24, x0, start + 24), p.frameFill()));
                        shapes.add(Path.line(polygon(x0, start + 4, x0 + tw, start + 4, x0 + tw, start + 16,
                                x0 + tw - 6, start + 24, x0, start + 24), p.frame(), 1));
                        shapes.add(new Label(x0 + 8, start + 14, o.kind(), SEQ_TEXT - 1, p.text(), FontWeight.SEMI_BOLD,
                                Anchor.START));
                        if (!o.label().isEmpty()) {
                            shapes.add(new Label(x0 + tw + 8, start + 14, "[" + o.label() + "]", SEQ_TEXT - 1, p.line(),
                                    FontWeight.REGULAR, Anchor.START));
                        }
                        for (var part : parts) {
                            shapes.add(new Path("M " + f(x0) + " " + f(part[0]) + " H " + f(x1), Optional.empty(),
                                    Optional.of(p.frame()), 1, 4));
                        }
                    }
                }
            }
        }
        for (var entry : activeSince.entrySet()) {
            for (var since : entry.getValue()) {
                activation(back, rows.centres()[entry.getKey()], since, bottom, p);
            }
        }
        back.addAll(shapes);
        float left = Math.min(0, leftmost - 40 - MARGIN);
        if (left < 0) {
            return shifted(back, -left, rows.width() - left, rows.height());
        }
        return new Drawing(Math.max(1, rows.width()), Math.max(1, rows.height()), back);
    }

    /** Shapes whose block frames reach left of the first participant: everything moved right by {@code dx}. */
    private static Drawing shifted(List<Drawing.Shape> shapes, float dx, float width, float height) {
        var out = new ArrayList<Drawing.Shape>();
        for (var s : shapes) {
            out.add(switch (s) {
                case Path p -> new Path(translate(p.d(), dx), p.fill(), p.stroke(), p.strokeWidth(), p.dash());
                case Label l -> new Label(l.x() + dx, l.y(), l.text(), l.size(), l.color(), l.weight(), l.anchor());
            });
        }
        return new Drawing(Math.max(1, width), Math.max(1, height), out);
    }

    private static final Pattern COMMAND = Pattern.compile("([MLHVCAZ])([^MLHVCAZ]*)");

    /** SVG path data {@code d} moved {@code dx} to the right; only the commands this class writes. */
    private static String translate(String d, float dx) {
        var out = new StringBuilder();
        var m = COMMAND.matcher(d);
        while (m.find()) {
            var nums = m.group(2).strip().isEmpty() ? new String[0] : m.group(2).strip().split("\\s+");
            out.append(m.group(1));
            for (int i = 0; i < nums.length; i++) {
                float v = Float.parseFloat(nums[i]);
                boolean x = switch (m.group(1)) {
                    case "M", "L", "C" -> i % 2 == 0;
                    case "H" -> true;
                    case "A" -> i % 7 == 5;
                    default -> false;
                };
                out.append(' ').append(f(x ? v + dx : v));
            }
            out.append(' ');
        }
        return out.toString().strip();
    }

    private static void activation(List<Drawing.Shape> out, float x, float from, float to, Palette p) {
        var box = new Box(x - 5, from, 10, Math.max(8, to - from));
        out.add(new Path(rounded(box, 1), Optional.of(p.paper()), Optional.empty(), 0, 0));
        out.add(new Path(rounded(box, 1), Optional.of(p.fill()), Optional.of(p.stroke()), 1, 0));
    }

    /** A participant: a box with its name, or a figure over its name. */
    private static void actor(List<Drawing.Shape> out, Actor a, float x, float y, Palette p) {
        if (a.person()) {
            float head = y + 4;
            out.add(new Path(circle(x, head, 4), Optional.of(p.fill()), Optional.of(p.stroke()), 1.2f, 0));
            out.add(Path.line("M " + f(x) + " " + f(head + 4) + " V " + f(head + 12) + " M " + f(x - 7) + " "
                    + f(head + 7) + " H " + f(x + 7) + " M " + f(x - 6) + " " + f(head + 19) + " L " + f(x) + " "
                    + f(head + 12) + " L " + f(x + 6) + " " + f(head + 19), p.stroke(), 1.2f));
            out.add(new Label(x, y + BOX_H + 6, a.label(), SEQ_TEXT, p.text(), FontWeight.MEDIUM, Anchor.MIDDLE));
            return;
        }
        float w = Math.max(80, widest(a.label(), SEQ_TEXT) + 28);
        var box = new Box(x - w / 2, y, w, BOX_H);
        out.add(new Path(rounded(box, 4), Optional.of(p.paper()), Optional.empty(), 0, 0));
        out.add(new Path(rounded(box, 4), Optional.of(p.fill()), Optional.of(p.stroke()), 1.2f, 0));
        lines(out, a.label(), x, y + BOX_H / 2, SEQ_TEXT, p.text(), FontWeight.MEDIUM);
    }

    /** A message's tip at {@code at}, coming from {@code from}. */
    private static Drawing.Shape tip(Point from, Point at, Tip tip, Color c) {
        return switch (tip) {
            case ARROW -> head(from, at, Head.ARROW, c, c);
            case CROSS -> head(from, at, Head.CROSS, c, c);
            case NONE -> Path.line("M " + f(at.x()) + " " + f(at.y()), c, 0);
            case OPEN -> {
                float dir = Math.signum(at.x() - from.x());
                dir = dir == 0 ? 1 : dir;
                yield Path.line("M " + f(at.x() - dir * 9) + " " + f(at.y() - 5) + " L " + f(at.x()) + " " + f(at.y())
                        + " L " + f(at.x() - dir * 9) + " " + f(at.y() + 5), c, 1.4f);
            }
        };
    }

    // ---- in a preview ----------------------------------------------------------------------------------------------

    /** A diagram's drawing in a look, or why there is none. */
    sealed interface Drawn permits Drew, Failed {
    }

    /** The drawing. */
    record Drew(Drawing drawing) implements Drawn {
    }

    /** No drawing, and why. */
    record Failed(String why) implements Drawn {
    }

    /** {@code source} drawn in {@code p}. Never throws. */
    static Drawn drawn(String source, Palette p) {
        try {
            return switch (parse(source)) {
                case Flow f -> new Drew(draw(f, p));
                case Sequence s -> new Drew(draw(s, p));
                case MermaidClass.Classes c -> new Drew(MermaidClass.draw(c, p));
                case MermaidState.States st -> new Drew(MermaidState.draw(st, p));
                case MermaidGantt.Gantt g -> new Drew(MermaidGantt.draw(g, p));
                case MermaidPie.Pie pie -> new Drew(MermaidPie.draw(pie, p));
                case Unknown u -> new Failed(u.why());
            };
        } catch (RuntimeException e) {
            return new Failed("This diagram could not be drawn.");
        }
    }

    private record Key(String source, Palette palette) {
    }

    private static final Memo<Key, Drawn> DRAWN = new Memo<>(32, 400_000, k -> k.source().length() + 1);

    /** A fenced {@code mermaid} block in a preview: its drawing on a card, or its text with a line saying why not. */
    static Node<Pad.Msg> view(String source, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var palette = Palette.of(t);
        var drawn = DRAWN.get(new Key(source, palette), key -> drawn(key.source(), key.palette()));
        return switch (drawn) {
            case Drew(var drawing) -> ui.row(ui.spacer(), ui.drawing(drawing).key("diagram"), ui.spacer())
                    .padding(Insets.all(t.space(4))).radius(t.radiusMd()).border(1, t.border())
                    .background(t.background()).align(Align.CENTER);
            case Failed(var why) -> ui.column(k.text(why, Type.XS).color(t.mutedForeground()).key("why"),
                            HarnessView.codeBlock(new Markdown.Fence("mermaid", source), lotus.kit.SyntaxTheme.of(t), k)
                                    .key("source"))
                    .gap(t.space(1.5f));
        };
    }
}
