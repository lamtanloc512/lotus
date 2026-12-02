package spike.syntax;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import lotus.api.Highlighter;
import lotus.api.Style;
import org.eclipse.tm4e.core.grammar.IGrammar;
import org.eclipse.tm4e.core.grammar.IStateStack;
import org.eclipse.tm4e.core.grammar.IToken;
import org.eclipse.tm4e.core.registry.IGrammarSource;
import org.eclipse.tm4e.core.registry.Registry;

/**
 * SPIKE (task 5.1), option B: a TextMate grammar run by Eclipse tm4e (pure Java, regexes by joni). Works
 * line by line like today's {@code Highlights}: the rule stack at the start of each line is remembered, and
 * an edit forgets the stacks from its line down; lines are tokenized again lazily, as far as asked.
 */
final class TextMateEngine implements Engine {

    private final Path work;
    private IGrammar grammar;
    private Styles styles;
    private Doc doc;
    private IStateStack[] states;
    private int statesUpTo;
    private int stoppedEarly;

    TextMateEngine(Path work) {
        this.work = work;
    }

    @Override
    public void load(String language) {
        var file = language.equals("java") ? "java.tmLanguage.json" : "typescript.tmLanguage.json";
        grammar = new Registry().addGrammar(IGrammarSource.fromFile(work.resolve("grammars/" + file)));
        styles = new Styles(grammar.getScopeName());
    }

    @Override
    public void open(Doc d) {
        doc = d;
        states = new IStateStack[d.lines() + 1];
        statesUpTo = 0;
    }

    @Override
    public void edit(Doc before, Doc after, int offset, int removed, String inserted) {
        int line = before.lineOf(offset);
        int delta = after.lines() - before.lines();
        var next = new IStateStack[after.lines() + 1];
        System.arraycopy(states, 0, next, 0, Math.min(states.length, line + 1));
        states = next;
        statesUpTo = Math.min(statesUpTo, line);
        doc = after;
        if (delta != 0) {
            Arrays.fill(states, line + 1, states.length, null);
        }
    }

    private IToken[] tokenize(int line) {
        if (line > statesUpTo) {
            for (int l = statesUpTo; l < line; l++) {
                states[l + 1] = grammar.tokenizeLine(doc.line(l), states[l], null).getRuleStack();
            }
            statesUpTo = line;
        }
        var r = grammar.tokenizeLine(doc.line(line), states[line], null);
        if (r.isStoppedEarly()) {
            stoppedEarly++;
        }
        if (line == statesUpTo) {
            states[line + 1] = r.getRuleStack();
            statesUpTo = line + 1;
        }
        return r.getTokens();
    }

    @Override
    public List<Highlighter.Line> rows(int first, int last) {
        var out = new ArrayList<Highlighter.Line>(last - first + 1);
        for (int l = first; l <= last; l++) {
            var tokens = new ArrayList<Highlighter.Token>();
            int len = doc.end(l) - doc.start(l);
            for (var t : tokenize(l)) {
                int end = Math.min(t.getEndIndex(), len);
                Style st = styles.ofStack(t.getScopes());
                if (end > t.getStartIndex() && !st.equals(Style.empty())) {
                    tokens.add(new Highlighter.Token(t.getStartIndex(), end, st));
                }
            }
            out.add(new Highlighter.Line(tokens, 0));
        }
        return out;
    }

    @Override
    public List<String> debug(int first, int last) {
        var out = new ArrayList<String>();
        for (int l = first; l <= last; l++) {
            var sb = new StringBuilder();
            var text = doc.line(l);
            for (var t : tokenize(l)) {
                var scopes = t.getScopes();
                int end = Math.min(t.getEndIndex(), text.length());
                if (end > t.getStartIndex() && scopes.size() > 1) {
                    sb.append('[').append(text, t.getStartIndex(), end).append('|')
                            .append(scopes.getLast()).append("] ");
                }
            }
            out.add(sb.toString());
        }
        return out;
    }

    @Override
    public String note() {
        return "stoppedEarly=" + stoppedEarly;
    }
}
