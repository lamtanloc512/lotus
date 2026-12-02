package lotus.api;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * A physical key, named by what it shows on a US layout. Letters, digits, space and punctuation are
 * {@linkplain #printable() printable}: without Control or Command they type text, so a focused text input
 * takes them instead of key bindings.
 */
public enum KeyCode {
    A("a", "A", "A", true),
    B("b", "B", "B", true),
    C("c", "C", "C", true),
    D("d", "D", "D", true),
    E("e", "E", "E", true),
    F("f", "F", "F", true),
    G("g", "G", "G", true),
    H("h", "H", "H", true),
    I("i", "I", "I", true),
    J("j", "J", "J", true),
    K("k", "K", "K", true),
    L("l", "L", "L", true),
    M("m", "M", "M", true),
    N("n", "N", "N", true),
    O("o", "O", "O", true),
    P("p", "P", "P", true),
    Q("q", "Q", "Q", true),
    R("r", "R", "R", true),
    S("s", "S", "S", true),
    T("t", "T", "T", true),
    U("u", "U", "U", true),
    V("v", "V", "V", true),
    W("w", "W", "W", true),
    X("x", "X", "X", true),
    Y("y", "Y", "Y", true),
    Z("z", "Z", "Z", true),
    DIGIT0("0", "0", "0", true),
    DIGIT1("1", "1", "1", true),
    DIGIT2("2", "2", "2", true),
    DIGIT3("3", "3", "3", true),
    DIGIT4("4", "4", "4", true),
    DIGIT5("5", "5", "5", true),
    DIGIT6("6", "6", "6", true),
    DIGIT7("7", "7", "7", true),
    DIGIT8("8", "8", "8", true),
    DIGIT9("9", "9", "9", true),
    ENTER("enter", "↩", "Enter", false),
    ESCAPE("escape", "⎋", "Esc", false),
    TAB("tab", "⇥", "Tab", false),
    BACKSPACE("backspace", "⌫", "Backspace", false),
    DELETE("delete", "⌦", "Del", false),
    SPACE("space", "Space", "Space", true),
    LEFT("left", "←", "←", false),
    RIGHT("right", "→", "→", false),
    UP("up", "↑", "↑", false),
    DOWN("down", "↓", "↓", false),
    HOME("home", "↖", "Home", false),
    END("end", "↘", "End", false),
    PAGE_UP("pageup", "⇞", "PgUp", false),
    PAGE_DOWN("pagedown", "⇟", "PgDn", false),
    INSERT("insert", "Ins", "Ins", false),
    MINUS("minus", "-", "-", true),
    EQUAL("equal", "=", "=", true),
    COMMA("comma", ",", ",", true),
    PERIOD("period", ".", ".", true),
    SLASH("slash", "/", "/", true),
    SEMICOLON("semicolon", ";", ";", true),
    QUOTE("quote", "'", "'", true),
    BACKQUOTE("backquote", "`", "`", true),
    BRACKET_LEFT("bracketleft", "[", "[", true),
    BRACKET_RIGHT("bracketright", "]", "]", true),
    BACKSLASH("backslash", "\\", "\\", true),
    F1("f1", "F1", "F1", false),
    F2("f2", "F2", "F2", false),
    F3("f3", "F3", "F3", false),
    F4("f4", "F4", "F4", false),
    F5("f5", "F5", "F5", false),
    F6("f6", "F6", "F6", false),
    F7("f7", "F7", "F7", false),
    F8("f8", "F8", "F8", false),
    F9("f9", "F9", "F9", false),
    F10("f10", "F10", "F10", false),
    F11("f11", "F11", "F11", false),
    F12("f12", "F12", "F12", false);

    private static final Map<String, KeyCode> BY_TOKEN = new HashMap<>();

    static {
        for (var k : values()) {
            BY_TOKEN.put(k.token, k);
        }
        BY_TOKEN.put("esc", ESCAPE);
        BY_TOKEN.put("return", ENTER);
        BY_TOKEN.put("del", DELETE);
    }

    private final String token;
    private final String macLabel;
    private final String pcLabel;
    private final boolean printable;

    KeyCode(String token, String macLabel, String pcLabel, boolean printable) {
        this.token = token;
        this.macLabel = macLabel;
        this.pcLabel = pcLabel;
        this.printable = printable;
    }

    /** How this key is written in a keystroke: {@code a}, {@code 7}, {@code enter}, {@code minus}, {@code f5}. */
    public String token() {
        return token;
    }

    /** How this key is shown to users on {@code platform}. */
    public String label(Platform platform) {
        return platform == Platform.MAC ? macLabel : pcLabel;
    }

    /** {@code true} for keys that type a character: letters, digits, space and punctuation. */
    public boolean printable() {
        return printable;
    }

    /** The key written as {@code token} (case-insensitive; also {@code esc}, {@code return}, {@code del}). */
    public static Optional<KeyCode> ofToken(String token) {
        return Optional.ofNullable(BY_TOKEN.get(token.toLowerCase(Locale.ROOT)));
    }
}
