package spike.syntax;

import java.util.Arrays;

/** SPIKE (task 5.1). A text and where its lines start, built outside the timed regions. */
record Doc(String text, int[] starts) {

    static Doc of(String text) {
        int[] starts = new int[16];
        int n = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                if (n == starts.length) {
                    starts = Arrays.copyOf(starts, n * 2);
                }
                starts[n++] = i + 1;
            }
        }
        return new Doc(text, Arrays.copyOf(starts, n));
    }

    int lines() {
        return starts.length;
    }

    int start(int line) {
        return starts[line];
    }

    int end(int line) {
        return line + 1 < starts.length ? starts[line + 1] - 1 : text.length();
    }

    String line(int line) {
        return text.substring(start(line), end(line));
    }

    int lineOf(int offset) {
        int i = Arrays.binarySearch(starts, offset);
        return i >= 0 ? i : -i - 2;
    }

    Doc replace(int offset, int removed, String inserted) {
        return of(text.substring(0, offset) + inserted + text.substring(offset + removed));
    }
}
