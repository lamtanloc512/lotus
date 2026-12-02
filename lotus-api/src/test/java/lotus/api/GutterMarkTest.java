package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Example;

/** The editor's gutter marks: validated values, kept by the editor, copied on the way in. */
class GutterMarkTest {

    private static final Color GREEN = Color.rgb(0, 160, 0);

    @Example
    void aMarkIsALineRangeOrAPointBetweenTwoLines() {
        assertThat(new GutterMark(2, 5, GREEN).point()).isFalse();
        assertThat(new GutterMark(4, 4, GREEN).point()).isTrue();
    }

    @Example
    void aBackwardsOrNegativeRangeIsRefused() {
        assertThatThrownBy(() -> new GutterMark(5, 4, GREEN)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("5..4");
        assertThatThrownBy(() -> new GutterMark(-1, 2, GREEN)).isInstanceOf(IllegalArgumentException.class);
    }

    @Example
    void theEditorKeepsACopyAndEveryOtherSettingKeepsTheMarks() {
        var list = new ArrayList<>(List.of(new GutterMark(0, 1, GREEN)));
        var editor = Ui.<String>of().editor("a\nb", t -> t).gutterMarks(list);
        list.clear();
        assertThat(editor.assist().gutterMarks()).hasSize(1);
        var later = editor.squiggles(List.of()).minimap(true).onCaretAt(a -> "x").captures(java.util.Map.of());
        assertThat(later.assist().gutterMarks()).isEqualTo(editor.assist().gutterMarks());
        assertThat(Ui.<String>of().editor("", t -> t).assist().gutterMarks()).isEmpty();
    }
}
