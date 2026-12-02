package spike.syntax;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Highlighter;
import lotus.core.Highlights;
import lotus.core.Lines;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;

/**
 * SPIKE (task 5.1), the baseline: what Lotuspad does today, its hand-written lexer from
 * {@code lotus.pad.Languages} (package-private, reached by reflection) through {@code Highlights.rows}, the
 * same call the editor makes each frame.
 */
final class LexerEngine implements Engine {

    private final Object key = new Object();
    private Highlighter h;
    private Lines lines;

    @Override
    public void load(String language) throws Exception {
        var languages = Class.forName("lotus.pad.Languages");
        Method of = languages.getDeclaredMethod("of", String.class);
        of.setAccessible(true);
        var lang = of.invoke(null, language.equals("java") ? "A.java" : "a.ts");
        Method make = languages.getDeclaredMethod("highlighter", lang.getClass(), SyntaxTheme.class);
        make.setAccessible(true);
        h = (Highlighter) make.invoke(null, lang, SyntaxTheme.of(Theme.light()));
    }

    @Override
    public void open(Doc d) {
        lines = Lines.of(d.text());
    }

    @Override
    public void edit(Doc before, Doc after, int offset, int removed, String inserted) {
        lines = Lines.of(after.text());
    }

    @Override
    public List<Highlighter.Line> rows(int first, int last) {
        return Highlights.rows(key, h, lines, first, last);
    }

    @Override
    public List<String> debug(int first, int last) {
        var out = new ArrayList<String>();
        var rows = rows(first, last);
        for (int i = 0; i < rows.size(); i++) {
            var text = lines.line(first + i);
            var sb = new StringBuilder();
            for (var t : rows.get(i).tokens()) {
                sb.append('[').append(text, t.start(), Math.min(t.end(), text.length())).append("] ");
            }
            out.add(sb.toString());
        }
        return out;
    }
}
