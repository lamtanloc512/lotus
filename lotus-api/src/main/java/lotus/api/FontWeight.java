package lotus.api;

/** Font weights on the CSS 100..900 scale. */
public enum FontWeight {
    THIN(100),
    EXTRA_LIGHT(200),
    LIGHT(300),
    REGULAR(400),
    MEDIUM(500),
    SEMI_BOLD(600),
    BOLD(700),
    EXTRA_BOLD(800),
    BLACK(900);

    private final int value;

    FontWeight(int value) {
        this.value = value;
    }

    /** The CSS weight, 100..900. */
    public int value() {
        return value;
    }
}
