package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What a read tool gave back, as the lines of the file it read: each line's number and text, then what came after
 * them (a note on where to read on, a reminder from the backend). Both formats are read: Lotuspad's own
 * {@code read_file} ({@code "%6d\t"}) and Claude Code's Read ({@code "%6d→"}). Law: {@link #render} then
 * {@link #parse} gives the lines back, with either separator.
 */
record Excerpt(List<Line> lines, String rest) {

    /** One line of the file: its number from 1 and its text. */
    record Line(int number, String text) {
    }

    private static final Pattern LINE = Pattern.compile(" *(\\d{1,9})[\t→](.*)");

    Excerpt {
        lines = List.copyOf(lines);
    }

    /** The numbered lines {@code output} begins with and the text after them; empty when it begins with none. */
    static Optional<Excerpt> parse(String output) {
        var lines = new ArrayList<Line>();
        var text = output.lines().toList();
        int i = 0;
        for (; i < text.size(); i++) {
            var m = LINE.matcher(text.get(i));
            if (!m.matches()) {
                break;
            }
            lines.add(new Line(Integer.parseInt(m.group(1)), m.group(2)));
        }
        if (lines.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Excerpt(lines, String.join("\n", text.subList(i, text.size())).strip()));
    }

    /** {@code lines} as a read tool writes them, each number padded to six places before {@code separator}. */
    static String render(List<Line> lines, char separator) {
        var out = new StringBuilder();
        for (var line : lines) {
            out.append(String.format("%6d", line.number())).append(separator).append(line.text()).append('\n');
        }
        return out.toString();
    }

    /** The file's text as read, without the numbers. */
    String text() {
        return String.join("\n", lines.stream().map(Line::text).toList());
    }
}
