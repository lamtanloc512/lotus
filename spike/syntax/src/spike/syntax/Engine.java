package spike.syntax;

import java.util.List;
import lotus.api.Highlighter;

/** SPIKE (task 5.1). One way to colour a document, driven the same way by {@link Bench}. Not product code. */
interface Engine {

    /** Loads the grammar (and native library, query or registry it needs). */
    void load(String language) throws Exception;

    /** Takes a new document; highlights nothing yet. */
    void open(Doc doc);

    /** The document changed: {@code removed} UTF-16 units at {@code offset} became {@code inserted}. */
    void edit(Doc before, Doc after, int offset, int removed, String inserted);

    /** The tokens of lines {@code first..last}, as the editor draws them. */
    List<Highlighter.Line> rows(int first, int last);

    /** The same lines as text to read by eye, with scope names when the engine has them. */
    List<String> debug(int first, int last);

    /** Something else to report, such as whether the tree has an error. */
    default String note() {
        return "";
    }
}
