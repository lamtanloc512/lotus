package spike.syntax;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.api.Style;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;

/**
 * SPIKE (task 5.1). Scope to style through Lotuspad's {@link SyntaxTheme}, memoised. A TextMate token has a
 * stack of scopes; {@code SyntaxTheme} matches one scope, so the innermost scope that some rule styles wins.
 */
final class Styles {

    private final SyntaxTheme theme = SyntaxTheme.of(Theme.light());
    private final String root;
    private final Map<String, Style> byScope = new HashMap<>();
    private final Map<List<String>, Style> byStack = new HashMap<>();

    Styles(String root) {
        this.root = root;
    }

    Style of(String scope) {
        return byScope.computeIfAbsent(scope, s -> theme.style(root, s));
    }

    /**
     * The style of the innermost scope some rule styles, or {@link Style#empty()}. The root scope (index 0,
     * {@code source.java}) is skipped: a rule for it would colour every character.
     */
    Style ofStack(List<String> scopes) {
        return byStack.computeIfAbsent(scopes, k -> {
            for (int i = scopes.size() - 1; i > 0; i--) {
                var s = theme.style(root, scopes.get(i));
                if (!s.equals(Style.empty())) {
                    return s;
                }
            }
            return Style.empty();
        });
    }
}
