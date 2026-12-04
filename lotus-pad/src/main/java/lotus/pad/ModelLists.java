package lotus.pad;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;

/**
 * The model lists of the providers, as they are kept between launches in {@code ~/.lotuspad/models.txt}: a provider's
 * list is asked for when it is signed in or its key is saved (and at launch, for one never listed), then the composer's
 * menu and Settings read it. One line per model: the host, then the model's id, name, context, API, address and
 * efforts, separated by tabs. Pure.
 *
 * <p>Law ({@code ModelListsLawsTest}): {@code parse(print(lists))} is {@code lists}, for lists whose texts hold no tab
 * or line break; a line that cannot be read is skipped.
 */
final class ModelLists {

    private ModelLists() {
    }

    /** The file's name, in the settings folder. */
    static final String FILE = "models.txt";

    /** {@code lists} as the file's text: each host's models in their order, the hosts in theirs. */
    static String print(Map<String, List<Catalog.Entry>> lists) {
        var out = new StringBuilder();
        for (var e : lists.entrySet()) {
            for (var m : e.getValue()) {
                out.append(clean(e.getKey())).append('\t').append(clean(m.id())).append('\t').append(clean(m.name()))
                        .append('\t').append(m.context()).append('\t').append(m.api().name()).append('\t')
                        .append(clean(m.address())).append('\t')
                        .append(String.join(",", m.efforts().stream().map(AgentSettings.Effort::name).toList()))
                        .append('\n');
            }
        }
        return out.toString();
    }

    /** The lists {@code text} holds, by host in the order they come; lines that cannot be read are skipped. */
    static Map<String, List<Catalog.Entry>> parse(String text) {
        var out = new LinkedHashMap<String, List<Catalog.Entry>>();
        for (var line : text.split("\n")) {
            var f = line.split("\t", -1);
            if (f.length != 7 || f[0].isEmpty() || f[1].isEmpty()) {
                continue;
            }
            try {
                var efforts = new ArrayList<AgentSettings.Effort>();
                for (var e : f[6].split(",")) {
                    if (!e.isEmpty()) {
                        efforts.add(AgentSettings.Effort.valueOf(e));
                    }
                }
                var entry = new Catalog.Entry(f[1], f[2], Integer.parseInt(f[3]), Catalog.Api.valueOf(f[4]), f[5],
                        efforts);
                out.computeIfAbsent(f[0], h -> new ArrayList<>()).add(entry);
            } catch (IllegalArgumentException e) {
                // a line of another version, or edited by hand: left out
            }
        }
        var frozen = new LinkedHashMap<String, List<Catalog.Entry>>();
        out.forEach((h, l) -> frozen.put(h, List.copyOf(l)));
        return java.util.Collections.unmodifiableMap(frozen);
    }

    private static String clean(String text) {
        return text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }
}
