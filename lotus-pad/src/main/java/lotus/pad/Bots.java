package lotus.pad;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Result;

/**
 * The user's bots: named ways to run a session (a provider and model, an effort, a mode, instructions, a worktree of
 * its own or not) that an agent starts sessions with ({@link lotus.agent.Crew}). The list is global, kept in
 * {@code ~/.lotuspad/bots.txt} ({@link AgentPort#bots}); each session may turn bots off and give one another model or
 * effort for itself alone ({@link Override}). Pure values and their text.
 *
 * <p>Laws ({@code BotsLawsTest}): what is written reads back; any text reads as bots or an error, never throws; a
 * session sees exactly the bots it did not turn off, with its overrides and nothing else changed.
 */
final class Bots {

    private Bots() {
    }

    static final String HEADER = "lotuspad-bots 1";

    /**
     * A bot.
     *
     * @param id           its name for the tools and in files: lowercase letters, digits and dashes, unique
     * @param name         what the panel shows
     * @param role         what it is for, one line the agent reads to choose it
     * @param instructions what it is told before each task it is given, any text
     * @param provider     where its requests go
     * @param address      the service's address, or empty for the provider's own
     * @param model        the model, or empty for the provider's default
     * @param effort       how hard it thinks
     * @param mode         what it may do without asking
     * @param worktree     whether each session it runs works in a git worktree of its own, on its own branch
     * @param origin       who made it when an agent proposed it (the session's title), or empty: the user did
     */
    record Bot(String id, String name, String role, String instructions, AgentSettings.Provider provider,
               String address, String model, AgentSettings.Effort effort, Session.Mode mode, boolean worktree,
               String origin) {

        /** One the user made. */
        Bot(String id, String name, String role, String instructions, AgentSettings.Provider provider,
            String address, String model, AgentSettings.Effort effort, Session.Mode mode, boolean worktree) {
            this(id, name, role, instructions, provider, address, model, effort, mode, worktree, "");
        }

        Bot {
            line(origin, "an origin");
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(effort, "effort");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(instructions, "instructions");
            if (!id.matches("[a-z0-9][a-z0-9-]{0,39}")) {
                throw new IllegalArgumentException("a bot's id is lowercase letters, digits and dashes: " + id);
            }
            line(name, "a name");
            line(role, "a role");
            line(address, "an address");
            line(model, "a model");
        }

        /** A new bot named {@code name}, on {@code s}'s provider, model and effort, in Edits mode. */
        static Bot of(String id, String name, AgentSettings s) {
            return new Bot(id, name, "", "", s.provider(), s.baseUrl(), s.model(), s.effort(), Session.Mode.ACCEPT_EDITS,
                    false);
        }

        Bot named(String n) {
            return new Bot(id, n, role, instructions, provider, address, model, effort, mode, worktree, origin);
        }

        Bot role(String r) {
            return new Bot(id, name, r, instructions, provider, address, model, effort, mode, worktree, origin);
        }

        Bot instructions(String i) {
            return new Bot(id, name, role, i, provider, address, model, effort, mode, worktree, origin);
        }

        /** On provider {@code p} at address {@code at} with model {@code m}. */
        Bot on(AgentSettings.Provider p, String at, String m) {
            return new Bot(id, name, role, instructions, p, at, m, effort, mode, worktree, origin);
        }

        Bot effort(AgentSettings.Effort e) {
            return new Bot(id, name, role, instructions, provider, address, model, e, mode, worktree, origin);
        }

        Bot mode(Session.Mode m) {
            return new Bot(id, name, role, instructions, provider, address, model, effort, m, worktree, origin);
        }

        Bot origin(String o) {
            return new Bot(id, name, role, instructions, provider, address, model, effort, mode, worktree, o);
        }

        Bot worktree(boolean on) {
            return new Bot(id, name, role, instructions, provider, address, model, effort, mode, on, origin);
        }

        /** The settings a session it runs uses: its provider, address, model and effort with {@code now}'s keys. */
        AgentSettings settings(AgentSettings now) {
            return now.sendingAs(new AgentSettings(provider, "", model, address, effort, AgentSettings.Auth.KEY,
                    Map.of()));
        }

        /** What the agent reads of it in {@code list_bots}. */
        String described() {
            var how = provider.name().toLowerCase(Locale.ROOT).replace('_', ' ')
                    + (model.isBlank() ? "" : " " + model) + ", " + effort.name().toLowerCase(Locale.ROOT) + " effort, "
                    + Bots.mode(mode) + (worktree ? ", in a worktree of its own" : "");
            return "- " + id + (name.equals(id) || name.isBlank() ? "" : " (" + name + ")")
                    + (role.isBlank() ? "" : ": " + role) + " [" + how + "]";
        }
    }

    /** How the tools name a mode. */
    static String mode(Session.Mode m) {
        return switch (m) {
            case ASK -> "asks before edits and commands";
            case ACCEPT_EDITS -> "edits freely, asks before commands";
            case PLAN -> "plans only";
            case AUTO -> "does everything without asking";
        };
    }

    /**
     * A bot as one session has it: turned off there, or on with another model or effort for that session alone.
     *
     * @param off    the session does not start sessions with it
     * @param model  the model it runs on in this session, when not its own (same provider)
     * @param effort the effort it runs at in this session, when not its own
     */
    record Override(boolean off, Optional<String> model, Optional<AgentSettings.Effort> effort) {
        static final Override NONE = new Override(false, Optional.empty(), Optional.empty());

        Override {
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(effort, "effort");
            model.ifPresent(x -> line(x, "a model"));
        }

        boolean none() {
            return equals(NONE);
        }

        Override off(boolean o) {
            return new Override(o, model, effort);
        }

        Override model(Optional<String> m) {
            return new Override(off, m, effort);
        }

        Override effort(Optional<AgentSettings.Effort> e) {
            return new Override(off, model, e);
        }

        Bot applied(Bot b) {
            return new Bot(b.id(), b.name(), b.role(), b.instructions(), b.provider(), b.address(),
                    model.orElse(b.model()), effort.orElse(b.effort()), b.mode(), b.worktree(), b.origin());
        }
    }

    /** A session a bot runs, started by session {@code parent}'s agent. */
    record Spawned(String parent, String bot) {
        Spawned {
            Objects.requireNonNull(parent, "parent");
            Objects.requireNonNull(bot, "bot");
        }
    }

    /**
     * The bots, each session's overrides, and the sessions they run.
     *
     * @param bots      the global list, in the panel's order
     * @param overrides by session id, then bot id; no entry is {@link Override#NONE}
     * @param spawned   by the id of a session a bot runs, who started it with which bot
     */
    record State(List<Bot> bots, Map<String, Map<String, Override>> overrides, Map<String, Spawned> spawned) {
        static final State EMPTY = new State(List.of(), Map.of(), Map.of());

        State {
            bots = List.copyOf(bots);
            var o = new HashMap<String, Map<String, Override>>();
            overrides.forEach((s, m) -> {
                var kept = new LinkedHashMap<String, Override>();
                m.forEach((b, x) -> {
                    if (!x.none()) {
                        kept.put(b, x);
                    }
                });
                if (!kept.isEmpty()) {
                    o.put(s, Map.copyOf(kept));
                }
            });
            overrides = Map.copyOf(o);
            spawned = Map.copyOf(spawned);
        }

        State bots(List<Bot> list) {
            return new State(list, overrides, spawned);
        }

        Optional<Bot> bot(String id) {
            return bots.stream().filter(b -> b.id().equals(id)).findFirst();
        }

        /** {@code b} in place of the bot with its id, or added at the end. */
        State put(Bot b) {
            var list = new ArrayList<>(bots);
            int at = -1;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).id().equals(b.id())) {
                    at = i;
                }
            }
            if (at >= 0) {
                list.set(at, b);
            } else {
                list.add(b);
            }
            return bots(list);
        }

        State without(String id) {
            return bots(bots.stream().filter(b -> !b.id().equals(id)).toList());
        }

        /** How session {@code session} has bot {@code bot}. */
        Override override(String session, String bot) {
            return overrides.getOrDefault(session, Map.of()).getOrDefault(bot, Override.NONE);
        }

        State override(String session, String bot, Override o) {
            var all = new HashMap<>(overrides);
            var mine = new LinkedHashMap<>(all.getOrDefault(session, Map.of()));
            mine.put(bot, o);
            all.put(session, mine);
            return new State(bots, all, spawned);
        }

        /** Session {@code session}'s overrides, all of them, in place of what it had. */
        State overrides(String session, Map<String, Override> mine) {
            var all = new HashMap<>(overrides);
            all.put(session, mine);
            return new State(bots, all, spawned);
        }

        State spawned(String child, Spawned s) {
            var map = new HashMap<>(spawned);
            map.put(child, s);
            return new State(bots, overrides, map);
        }

        /** The bots session {@code session} may start sessions with: those it did not turn off, as it has them. */
        List<Bot> usable(String session) {
            return bots.stream().filter(b -> !override(session, b.id()).off())
                    .map(b -> override(session, b.id()).applied(b)).toList();
        }

        /** The sessions session {@code parent}'s agent started, in the order it did. */
        List<String> children(String parent) {
            return spawned.entrySet().stream().filter(e -> e.getValue().parent().equals(parent))
                    .map(Map.Entry::getKey).sorted(java.util.Comparator.comparingInt(Bots::number)
                            .thenComparing(java.util.Comparator.naturalOrder())).toList();
        }
    }

    /** {@code s1} as 1, for the order sessions were made in. */
    private static int number(String id) {
        try {
            return Integer.parseInt(id.replaceAll("^\\D+", ""));
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    /** An id for a bot named {@code name} that {@code taken} does not hold. */
    static String id(String name, List<Bot> taken) {
        var base = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (base.isEmpty()) {
            base = "bot";
        }
        base = base.length() > 32 ? base.substring(0, 32).replaceAll("-+$", "") : base;
        var id = base;
        for (int n = 2; true; n++) {
            var tried = id;
            if (taken.stream().noneMatch(b -> b.id().equals(tried))) {
                return id;
            }
            id = base + "-" + n;
        }
    }

    // ---- text ---------------------------------------------------------------------------------------------

    /** {@code bots} as text: the header, then a block of {@code key value} lines per bot, ended by {@code end}. Pure. */
    static String encode(List<Bot> bots) {
        var out = new StringBuilder(HEADER).append('\n');
        for (var b : bots) {
            out.append("bot ").append(b.id()).append('\n');
            out.append("name ").append(b.name()).append('\n');
            out.append("role ").append(b.role()).append('\n');
            out.append("provider ").append(b.provider().name()).append('\n');
            out.append("address ").append(b.address()).append('\n');
            out.append("model ").append(b.model()).append('\n');
            out.append("effort ").append(b.effort().name()).append('\n');
            out.append("mode ").append(b.mode().name()).append('\n');
            out.append("worktree ").append(b.worktree() ? 1 : 0).append('\n');
            out.append("instructions ").append(escape(b.instructions())).append('\n');
            if (!b.origin().isEmpty()) {
                out.append("origin ").append(b.origin()).append('\n');
            }
            out.append("end\n");
        }
        return out.toString();
    }

    /** The bots {@code text} holds, or why it holds none; lines it does not know are skipped. Pure; never throws. */
    static Result<List<Bot>> decode(String text) {
        var lines = text.lines().toList();
        if (lines.isEmpty() || !lines.getFirst().startsWith("lotuspad-bots ")) {
            return Result.err("not a list of bots");
        }
        var out = new ArrayList<Bot>();
        Map<String, String> at = null;
        int number = 1;
        try {
            for (var line : lines.subList(1, lines.size())) {
                number++;
                int space = line.indexOf(' ');
                var key = space < 0 ? line : line.substring(0, space);
                var rest = space < 0 ? "" : line.substring(space + 1);
                if (key.equals("bot")) {
                    at = new HashMap<>();
                    at.put("id", rest);
                } else if (key.equals("end") && at != null) {
                    out.add(bot(at));
                    at = null;
                } else if (at != null) {
                    at.put(key, rest);
                }
            }
            if (at != null) {
                return Result.err("the last bot has no end");
            }
            if (out.stream().map(Bot::id).distinct().count() != out.size()) {
                return Result.err("two bots have the same id");
            }
            return Result.ok(List.copyOf(out));
        } catch (RuntimeException e) {
            return Result.err("line " + number + " does not read: " + e.getMessage());
        }
    }

    private static Bot bot(Map<String, String> m) {
        return new Bot(m.get("id"), m.getOrDefault("name", m.get("id")), m.getOrDefault("role", ""),
                unescape(m.getOrDefault("instructions", "")), AgentSettings.Provider.valueOf(m.get("provider")),
                m.getOrDefault("address", ""), m.getOrDefault("model", ""),
                AgentSettings.Effort.valueOf(m.getOrDefault("effort", AgentSettings.Effort.MEDIUM.name())),
                Session.Mode.valueOf(m.getOrDefault("mode", Session.Mode.ACCEPT_EDITS.name())),
                m.getOrDefault("worktree", "0").equals("1"), m.getOrDefault("origin", ""));
    }

    /** {@code text} on one line: a backslash doubled, line breaks as {@code \n}, carriage returns as {@code \r}. */
    static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r");
    }

    static String unescape(String text) {
        var out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                char n = text.charAt(++i);
                out.append(n == 'n' ? '\n' : n == 'r' ? '\r' : n);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static void line(String text, String what) {
        Objects.requireNonNull(text, what);
        if (text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            throw new IllegalArgumentException(what + " with a line break");
        }
    }
}
