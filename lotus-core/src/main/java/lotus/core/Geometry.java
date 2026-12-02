package lotus.core;

/** Validation shared by the geometry records. */
final class Geometry {

    private Geometry() {
    }

    static float finite(String name, float value) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite, got " + value);
        }
        return value == 0f ? 0f : value; // folds -0.0 into 0.0 so record equality is not surprised
    }

    static float nonNegative(String name, float value) {
        if (!Float.isFinite(value) || value < 0) {
            throw new IllegalArgumentException(name + " must be finite and >= 0, got " + value);
        }
        return value == 0f ? 0f : value;
    }
}
