# Lotuspad phân tích code để tô màu cú pháp như thế nào

> Bản tiếng Anh cho agent: [syntax.md](syntax.md).

Task 5.1 của kế hoạch Lotuspad (epic E5). Tài liệu so sánh tree-sitter, gọi qua Foreign Function and
Memory API, với grammar TextMate chạy bằng Java thuần. Tháng 12 năm 2026, trên `main` ở `f0e509b`. Spike
cho ra các con số nằm trong [`spike/syntax`](../../spike/syntax). Đó là code dùng một lần. Nó không nằm
trong bản build Maven và không đổi gì trong Lotuspad.

## Code hiện nay làm gì

`lotus.pad.Languages` có năm lexer viết tay (`c`, `hash`, `json`, `md`, `xml`) và bảng từ khoá cho mười
ngôn ngữ. Mỗi lexer là một `lotus.api.Highlighter`. Nó nhận một dòng và một trạng thái `int` (đang trong
comment khối, đang trong text block) rồi trả về các token có style và trạng thái kế tiếp. Token được đặt
tên bằng scope TextMate (`keyword.control`, `string.quoted`) và được `lotus.kit.SyntaxTheme` tô màu.
`lotus.core.Highlights.rows` nhớ trạng thái ở đầu mỗi dòng cho từng editor. Mỗi khung hình, nó tìm ký tự
đầu tiên bị đổi bằng `Arrays.mismatch` rồi chạy lexer từ dòng đó xuống tới dòng cuối cùng đang hiện.

Thiết kế này nhanh. Nó không thể chính xác, và nó không có cây. Không có outline, không chọn theo nút cú
pháp, không có ngôn ngữ nhúng (khối code trong Markdown, JSX).

## Quyết định trong năm dòng

1. Lotuspad phân tích code bằng tree-sitter, qua `jtreesitter` (binding Java chính thức, dựng trên FFM,
   MIT), trong một module mới `lotus-syntax`.
2. Thư viện lõi và từng grammar được một script trong CI biên dịch từ mã nguồn đã ghim phiên bản cho mọi
   nền tảng, đóng gói kèm app, và nạp theo đường dẫn tuyệt đối.
3. Query tô màu đặt tên capture theo bộ từ quen thuộc của tree-sitter. Một bảng ánh xạ chúng sang scope
   TextMate, nên `SyntaxTheme` và các theme nhập vào vẫn chạy như cũ.
4. Cây nằm trong một đối tượng của shell, đối tượng sở hữu nó. View chỉ thấy `Colours` bất biến, thứ đi
   theo mỗi lần sửa và được vá khi một lần parse xong.
5. Các lexer viết tay ở lại làm phương án dự phòng cho ngôn ngữ chưa có grammar. TextMate (Eclipse tm4e)
   bị loại. Ở đây nó chậm hơn 4 đến 30 lần mỗi phím gõ và mỗi lần tô cả file, nó không cho cây, và nó
   không có trên Maven Central.

## Đã đo những gì

Cả hai phương án và lexer hiện nay chạy trên cùng hai file, mỗi lần chạy một JVM mới, mỗi thứ ba lần. Các
con số là trung vị của ba lần.

- Java là [`HashMap.java`](https://raw.githubusercontent.com/openjdk/jdk/jdk-25%2B36/src/java.base/share/classes/java/util/HashMap.java)
  của JDK 25, 2.589 dòng, 99 KB.
- TypeScript là [`types.ts`](https://raw.githubusercontent.com/colinhacks/zod/v3.23.8/src/types.ts) của zod
  3.23.8, 5.302 dòng, 154 KB.
- tree-sitter là lõi 0.27.2 với jtreesitter 0.27.0, tree-sitter-java 0.23.5, tree-sitter-typescript 0.23.2,
  và các query tô màu mà những repository đó kèm theo. Query của TypeScript mở rộng query của
  tree-sitter-javascript 0.23.1. Spike đặt query JavaScript trước, để pattern của TypeScript thắng theo quy
  tắc ưu tiên của spike (ở dưới). `tree-sitter.json` liệt kê theo thứ tự ngược lại.
- TextMate là tm4e 0.18.0 với joni 2.2.6 và grammar `java`, `typescript` trong gói ngôn ngữ của tm4e
  (grammar của VS Code).
- Máy là Apple M4 Pro với Corretto 25.0.5.1. Các agent khác đang build cùng lúc, load average từ 11 đến 16,
  nên chênh lệch dưới 1,5 lần coi như nhiễu. Hai lần chạy đầy đủ trước đó cho cùng thứ hạng.

Các lệnh, chạy từ gốc worktree:

```bash
mvn -q -pl lotus-pad -am compile
spike/syntax/fetch.sh
spike/syntax/run.sh > spike/syntax/results.txt 2>&1
spike/syntax/median.py < spike/syntax/results.txt
```

Kết quả thô của lần chạy tóm tắt ở đây là [`spike/syntax/results.txt`](../../spike/syntax/results.txt).
Thời gian tính bằng mili giây. "Lạnh" là lần đầu trong một JVM mới. "Ấm" là trung vị của 10 lần sau đó.
Một cửa sổ là 60 dòng.

| Java, `HashMap.java` | lexer hiện nay | tree-sitter | TextMate |
|---|---|---|---|
| Nạp grammar | 19 | 59 | 95 |
| Mở, tô cửa sổ đầu tiên, lạnh | 3.0 | 47 | 63 |
| Mở, tô mọi dòng, lạnh | 11 | 129 | 308 |
| Mở, tô mọi dòng, ấm | 1.8 | 23 (riêng parse 5.4) | 100 |
| Tô lại một cửa sổ, không có gì đổi | 0.09 | 0.25 | 2.8 |
| Gõ một ký tự, tô cửa sổ quanh nó, lần đầu | 0.21 | 4.5 | 2.9 |
| Gõ hoặc xoá một ký tự, tô cửa sổ quanh nó, trung vị của 400 lần | 0.11 | 0.45 | 3.6 |
| Như trên, phân vị 95 | 0.20 | 0.65 | 8.5 |
| Gõ `/*` ở một phần tư file, tô cửa sổ quanh nó | 0.1 | 1.4 | 1.5 |
| Rồi tô xuống tới dòng cuối | 0.8 | 5.3 | 91 |
| Heap Java grammar giữ, MB | 0.2 | 0.6 | 1.6 |
| Heap Java file đang mở giữ, MB | 0.03 | 0.25 | 0.13 |
| Heap C file đang mở giữ, MB | 0.01 | 1.90 | 0.02 |

| TypeScript, `types.ts` | lexer hiện nay | tree-sitter | TextMate |
|---|---|---|---|
| Nạp grammar | 17 | 65 | 107 |
| Mở, tô cửa sổ đầu tiên, lạnh | 2.9 | 69 | 165 |
| Mở, tô mọi dòng, lạnh | 19 | 193 | 843 |
| Mở, tô mọi dòng, ấm | 2.5 | 41 (riêng parse 11.1) | 401 |
| Tô lại một cửa sổ, không có gì đổi | 0.07 | 0.15 | 1.6 |
| Gõ một ký tự, tô cửa sổ quanh nó, lần đầu | 0.31 | 10.0 | 4.2 |
| Gõ hoặc xoá một ký tự, tô cửa sổ quanh nó, trung vị của 400 lần | 0.11 | 0.69 | 4.2 |
| Như trên, phân vị 95 | 0.19 | 1.18 | 6.1 |
| Gõ `/*` ở một phần tư file, tô cửa sổ quanh nó | 0.1 | 18.4 | 1.4 |
| Rồi tô xuống tới dòng cuối | 1.6 | 14.8 | 447 |
| Heap Java grammar giữ, MB | 0.2 | 0.6 | 2.3 |
| Heap Java file đang mở giữ, MB | 0.08 | 0.37 | 0.21 |
| Heap C file đang mở giữ, MB | 0.02 | 4.01 | 0.02 |

Cách đọc các dòng:

- Lexer nhanh nhất và kém chính xác nhất. Nó là mốc so sánh, không phải ứng viên.
- tree-sitter tô lại sau một phím gõ trong dưới 1 ms ở trung vị và dưới 1,5 ms ở phân vị 95. Gõ `/*`
  trong TypeScript tốn 18 ms vì phần còn lại của file thành một comment và parser báo lỗi trên đó.
- TextMate tách token lại mọi dòng đang hiện ở mỗi khung hình, như `Highlights` hiện nay làm với các
  lexer. Việc đó tốn 1,6 đến 2,8 ms mỗi khung hình. Một engine TextMate sẽ cần thêm cache token theo dòng.
- Một lần sửa đổi nghĩa của mọi thứ bên dưới (mở một comment) khiến TextMate tốn 91 ms với Java và 447 ms
  với TypeScript để tới cuối file. Minimap và một lần cuộn xuống đáy sẽ phải trả khoản đó.
- Bộ nhớ là cái giá của tree-sitter. Cây của một file 5.000 dòng giữ 4 MB heap C, và jtreesitter giữ một
  bản sao UTF-16 của văn bản ở phía Java.
- Số lạnh gồm cả thời gian JIT khởi động và liên kết FFM. File đầu tiên được mở mất 47 đến 69 ms trước khi
  cửa sổ đầu tiên được tree-sitter tô màu.
- Heap và heap C đo được là phần còn giữ sau GC. Chúng được đo lúc ấm, bằng cách thay file đang mở bằng một
  file rỗng. Heap C lấy từ `malloc_zone_statistics`, hàm chỉ có trên macOS.
- Các dòng `maxRSS` trong `results.txt` là của cả JVM. Heap của nó đặt là `-Xmx2g`, nên chúng nói được rất
  ít.

Hai engine còn thấy code khác nhau. Ở dòng 644 của `HashMap.java`, `((TreeNode<K,V>)p)`, grammar Java của
TextMate tách `<` và `>` thành toán tử so sánh. tree-sitter đọc ra một phép ép kiểu generic và tô `K`, `V`
là kiểu. tree-sitter parse cả hai file không có nút lỗi nào trước khi sửa.

## Mỗi phương án tốn gì

### A. tree-sitter qua FFM

- **Binding.** `io.github.tree-sitter:jtreesitter:0.27.0` trên Maven Central, MIT, biên dịch cho Java 23.
  Phụ thuộc duy nhất của nó là `jspecify` (annotation). Nó dùng FFM, không JNI, nên cần
  `--enable-native-access=ALL-UNNAMED`. Launcher của Lotuspad đã truyền cờ đó cho `lotus.desktop.Objc`.
- **JPMS.** Jar không có `module-info` và không có `Automatic-Module-Name`. Trên module path, tên của nó
  suy ra từ tên file (`jtreesitter`). Lotuspad chạy trên class path, nên hiện nay việc này không tốn gì.
  Một `lotus-syntax` dạng module sẽ `requires jtreesitter` và nhận cảnh báo về cái tên suy ra đó.
- **Thư viện native.** Không ai phát hành sẵn `libtree-sitter`. Bản phát hành của tree-sitter chỉ có binary
  CLI. Lõi biên dịch từ một file, `lib/src/lib.c`, file này include phần còn lại. Một grammar là
  `parser.c`, cộng `scanner.c` với một số grammar. `fetch.sh` build cả ba bằng `cc -O2 -fPIC -shared`, không
  cần CMake và không cần tree-sitter CLI. Thư viện grammar chỉ liên kết `libSystem` (kiểm bằng
  `otool -L`). Trên máy Mac này, build lõi và hai grammar mất 2,3 s cho arm64 và 2,4 s cho x64.

  | Thư viện | macOS arm64 | macOS x64 |
  |---|---|---|
  | `libtree-sitter` 0.27.2 | 237 KB | 229 KB |
  | `libtree-sitter-java` 0.23.5 | 447 KB | 427 KB |
  | `libtree-sitter-typescript` 0.23.2 | 1.455 KB | 1.419 KB |

  Thư viện x64 được build ở đây bằng `cc -arch x86_64` nhưng chưa được nạp, vì không có JDK x64. Chưa thử
  build trên Windows và Linux. Mã nguồn grammar đã export hàm vào bằng `__declspec(dllexport)` trên
  Windows, và lõi có sẵn `tree_sitter.def`.
- **Nạp.** jtreesitter tìm lõi theo thứ tự: các service `NativeLibraryLookup`, rồi cơ chế tìm thư viện của
  hệ thống cho `libtree-sitter.dylib`, rồi `System.loadLibrary` trên `java.library.path`. Lớp `Natives` của
  spike là một service như vậy và mở lõi theo đường dẫn tuyệt đối. Mỗi grammar mở bằng
  `SymbolLookup.libraryLookup(path, Arena.global())` và `Language.load(lookup, "tree_sitter_java")`. Không
  cần đặt đường dẫn tìm kiếm nào.
- **Từ query sang scope.** Một capture như `@function.method` ánh xạ sang `entity.name.function` qua một
  bảng 26 dòng (`TreeSitterEngine.SCOPES`), tiền tố chấm dài nhất trước. Nhờ nó, `SyntaxTheme` tô token
  của tree-sitter như tô token của các lexer.
- **Thứ tự ưu tiên.** Query của tree-sitter-java mở đầu bằng `(identifier) @variable` rồi tinh chỉnh sau
  (`@constant` cho `TREEIFY_THRESHOLD`). Spike tô nút trong đè nút ngoài, và với cùng một nút thì pattern
  sau đè pattern trước. Với quy tắc đó file Java đọc đúng. Trong TypeScript, các hằng được import như
  `DIRTY` ra thành kiểu, vì các pattern regex của query JavaScript được xếp cho quy tắc "khớp đầu tiên
  thắng". Các nơi dùng khác theo quy tắc khác, nên query ta kèm theo phải viết cho quy tắc của ta.
- **Chất lượng query.** Query trong repository của grammar rất nhỏ (2 KB cho Java). Chúng không đánh dấu
  truy cập field hay khai báo. Query đầy đủ hơn có ở nvim-treesitter (Apache-2.0, với predicate chỉ Neovim
  có như `#lua-match?` và `; inherits:`) và Helix (MPL-2.0). Query của Zed là GPL-3.0-or-later
  (`crates/languages`), nên ta không chép được.

### B. Grammar TextMate bằng Java thuần

- **Thư viện.** Eclipse tm4e (`org.eclipse.tm4e.core`), EPL-2.0. Nó là bản port của `vscode-textmate`. Regex
  chạy trên joni, bản port Oniguruma sang Java (MIT), cùng jcodings (MIT).
- **Phân phối.** tm4e chỉ được phát hành trên p2 update site của Eclipse, không có trên Maven Central.
  Central có bản sao của bên thứ ba. Bản mới nhất,
  `org.netbeans.external:org.eclipse.tm4e.core-0.14.1:RELEASE320`, chậm bảy bản phát hành và không khai báo
  phụ thuộc nào. Ta sẽ phải đưa jar vào repo hoặc tự host trong repository riêng.
- **Phụ thuộc.** joni 2.2.6, jcodings 1.0.63 và snakeyaml-engine 2.10 từ Central, cộng gson, thứ Lotuspad
  đã có (2.15.0). Cùng tm4e, chúng thêm 2,6 MB jar, trong đó 1,76 MB là jcodings. Manifest của tm4e còn đòi
  Batik cho theme CSS. Việc tách token chạy được khi không có Batik trên class path.
- **JPMS.** tm4e có `Automatic-Module-Name: org.eclipse.tm4e.core`. joni, jcodings, gson và
  snakeyaml-engine có `module-info`. Nó hợp với module path hơn jtreesitter.
- **Grammar.** Gói ngôn ngữ của tm4e chứa 76 file grammar của VS Code cho 50 ngôn ngữ (một jar 966 KB). Một
  grammar là một file JSON chạy trên mọi nền tảng. Tên scope đã khớp `SyntaxTheme`.
- **Những gì nó không làm được.**
  - Nó không dựng cây, nên không cho được outline, chọn theo nút cú pháp, gập code theo cấu trúc, hay thụt
    lề theo cấu trúc.
  - Nó đọc từng dòng bằng regex, nên code cần thêm ngữ cảnh thì bị đoán (phép ép kiểu generic ở trên).
  - Một lần sửa mở comment hoặc chuỗi khiến mọi thứ bên dưới bị tách token lại (91 ms và 447 ms ở trên).
  - Nó nhúng được ngôn ngữ khi một grammar include grammar khác (`source.js` trong HTML, khối code có rào
    trong Markdown), nhưng nó không biết ngôn ngữ nhúng kết thúc ở đâu chính xác hơn regex của nó.

## Vì sao không chọn TextMate

Grammar TextMate là cách rẻ nhất để tô nhiều ngôn ngữ. Chúng là dữ liệu, chạy ở mọi nơi, và VS Code có một
grammar cho mọi ngôn ngữ. Nhưng chúng tốn hơn tree-sitter ở mỗi phím gõ, tốn hơn nhiều sau một lần sửa làm
đổi nghĩa phần phía sau, và chúng không cho cây. Không có cây thì task 5.4 (outline, chọn theo nút cú pháp,
ngôn ngữ nhúng) không làm được, và outline phải chờ language server.

TextMate sẽ thắng nếu việc phát hành code native hoá ra là vấn đề lớn hơn. Đó là năm bản build cho mỗi
grammar, việc ký, và những cú crash giết JVM. Spike cho thấy phần build chỉ là vài giây `cc` cho mỗi
grammar trên mỗi nền tảng. Phần còn lại nằm trong mục rủi ro bên dưới.

## Cân nhắc các task sau

| Task | Với tree-sitter | Với TextMate |
|---|---|---|
| 5.2 Parse tăng dần trong highlighter | `Tree.edit`, rồi `parse(text, oldTree)`, rồi `getChangedRanges`. Đo được dưới 1 ms mỗi phím gõ | Trạng thái theo dòng đã có (`Highlights`). Vẫn cần cache token cho 1,6 đến 2,8 ms mỗi khung hình |
| 5.3 Một grammar cho mỗi ngôn ngữ | Một dòng dữ liệu (repository, tag, SHA-256, file), một bản build trong CI, và một query phải viết hoặc port. Một model nhỏ làm được, với một snapshot test | Chép một file JSON |
| 5.4 Outline, chọn theo nút, ngôn ngữ nhúng | Query tags, `Node.getParent`, query injection với `Parser.setIncludedRanges` | Không làm được khi không có cây |
| 7.1 Gói cho ba nền tảng | Native theo từng hệ điều hành và kiến trúc, như các jar của Skija hiện nay | Không có gì theo nền tảng |
| 7.4 Extension thêm ngôn ngữ | Một thư viện native của bên thứ ba là code ta chạy mà không kiểm được. Trên macOS, hardened runtime mà notarise đòi hỏi sẽ từ chối nó trừ khi tắt library validation. Grammar biên dịch sang WebAssembly là lối ra (lõi có `wasm_store.c`). Chưa đo | Grammar là dữ liệu. An toàn |

## Kế hoạch đóng gói

Một script, `lotus-syntax/natives/build.sh <os> <arch>`, đọc bảng grammar, tải các tarball đã ghim, kiểm
SHA-256 của chúng (như `fetch.sh`), và biên dịch lõi cùng từng grammar. Một job CI chạy nó một lần cho mỗi
đích và phát hành một jar cho mỗi đích, `lotus-syntax-natives-<os>-<arch>`, chứa thư viện trong
`natives/<os>-<arch>/`. Đó là cách các jar `skija-macos-arm64` của Skija làm.

| Đích | Trình biên dịch | Tên thư viện | Gói đặt chúng ở đâu | Đã thử ở đây |
|---|---|---|---|---|
| macOS arm64 | Xcode `cc -arch arm64` | `libtree-sitter*.dylib` | `Lotuspad.app/Contents/Resources/lib/native/`. `build-app.sh` đã chọn jar Skija theo kiến trúc | Đã build và chạy |
| macOS x64 | Xcode `cc -arch x86_64` trên cùng máy Mac | `.dylib` | Như trên | Đã build, chưa chạy |
| Windows x64 | MSVC `cl /O2 /LD`, hoặc clang-cl | `tree-sitter*.dll` | Cạnh các jar trong bộ cài | Chưa |
| Linux x64 và arm64 | `gcc -O2 -fPIC -shared`, trên glibc cũ để chạy được trên các bản phân phối cũ hơn | `.so` | Cạnh các jar trong gói | Chưa |

Khi khởi động, một service `NativeLibraryLookup` trong `lotus-syntax` mở lõi từ thư mục riêng của app
(`Natives` của spike). Bảng grammar cho biết file của từng grammar. Nếu một thư viện thiếu hoặc nạp lỗi,
ngôn ngữ đó quay về lexer của nó và app vẫn chạy. Khi 7.2 ký và notarise app macOS, mỗi `.dylib` được ký
bằng danh tính của app, nên library validation chấp nhận nó.

## Giao diện 5.2 nên dựng

5.2 còn cần 1.4, task chuyển editor sang `Rope`, `Delta` và `Change` của task 1.1 (nhánh
`task/text-model`, chưa merge). Các chữ ký dùng những kiểu đó, nên chúng được viết ở đây chứ chưa biên
dịch. Vị trí là đơn vị UTF-16, như trong 1.1. tree-sitter đọc UTF-16 (`InputEncoding.UTF_16LE`), nên một
vị trí byte bằng hai lần vị trí trong `Rope` và không cần chuyển đổi.

Giá trị thuần, trong `lotus.api` (chỉ `java.base`):

```java
/** A span of one line named with a TextMate scope, in UTF-16 units from the line's start. Value. */
public record ScopeToken(int start, int end, String scope) {}

/**
 * The syntax colours of one version of a document, line by line. Immutable; a new version shares every line
 * an edit did not touch. Value. Laws: ColoursLawsTest.
 */
public final class Colours {
    public static Colours none(int lineCount);
    /** Today's lexers, run over the whole text. The fallback when a language has no grammar. */
    public static Colours of(Highlighter lexer, Rope text);
    public long version();
    public int lineCount();
    /** Sorted, not overlapping, inside the line. */
    public List<ScopeToken> line(int line);
    /** Follows an edit before any parse. Lines after it move; the edited lines keep their old tokens, clipped. */
    public Colours map(Change change);
    /** Splices what a parse found. A patch older than this version changes nothing. */
    public Colours patch(Patch patch);

    /** Lines firstLine.. of the document at version, as a parse coloured them. */
    public record Patch(long version, int lineCount, int firstLine, List<List<ScopeToken>> lines) {}
}
```

`Node.Editor` nhận `Colours` và một `Function<String, Style>` (style của scope lấy từ `SyntaxTheme`, có
nhớ kết quả) thay cho `Highlighter`. Các lexer vẫn chạy qua `Colours.of`. `Highlights` cùng
`Arrays.mismatch` của nó biến mất, như 1.1 đã định.

Engine, trong module mới `lotus-syntax` (package `lotus.syntax`, shell OOP):

```java
/** A language tree-sitter can parse, as listed in grammars.json. Value. */
public record Grammar(String name, String scope, List<String> extensions, String symbol, String library,
                      String highlights, Optional<String> injections, Optional<String> tags) {}

/**
 * Parses open documents with tree-sitter and answers questions about them. Owns native memory (parsers,
 * trees, queries) and confines it to one thread of its own. Callable from any thread; every method blocks
 * until that thread answers, so callers run it inside a Cmd. Closing it frees every tree; closing twice
 * does nothing.
 */
public final class SyntaxHost implements AutoCloseable {
    public static SyntaxHost start(Path natives, List<Grammar> grammars);
    public Optional<Grammar> grammar(Path file);
    /** Parses the whole text and colours every line. */
    public Colours.Patch open(Path file, Grammar grammar, Rope text, long version);
    /** Edits the tree, parses again from it, and colours the changed ranges and the edited lines. */
    public Colours.Patch change(Path file, Change change, long version);
    /** The smallest named node strictly around the selection (5.4). */
    public Optional<TextRange> enclosing(Path file, long version, TextRange selection);
    /** Declarations from the tags query (5.4). */
    public List<OutlineItem> outline(Path file, long version);
    public void forget(Path file);
    @Override public void close();
}
```

Lotuspad gọi nó qua một `SyntaxPort`, cùng dạng với `LanguagePort`, để test có thể giả lập. Khi có
`Pad.Edit(change)`, `update` đặt `doc.colours = doc.colours.map(change)` và trả về một `Cmd` gọi `change`.
Kết quả quay về dưới dạng `Pad.Parsed(file, patch)`, và `update` áp `patch`. Khung hình ngay sau phím gõ
hiện màu cũ đã dời theo văn bản, khung hình kế tiếp hiện màu mới.

Model giữ `Colours` và không bao giờ giữ cây. Một `Tree` của jtreesitter giữ bộ nhớ native trong một `Arena`
dùng chung mà chỉ `close()` giải phóng, và đọc nó từ hai thread là không an toàn. Một `Tree` trong model sẽ
rò rỉ theo mỗi phiên bản bị bỏ, và view sẽ đọc nó từ UI thread trong lúc engine sửa nó. `Colours` là dữ
liệu Java thuần, và cây ở lại với đối tượng sở hữu nó.

## Luật cho 5.2

Mỗi luật là một property test, như `CLAUDE.md` yêu cầu.

| Luật | Kiểm gì |
|---|---|
| Tăng dần bằng làm lại từ đầu | Với văn bản và chuỗi sửa ngẫu nhiên, `open` rồi từng patch của `change` cho cùng `Colours` như `open` trên văn bản cuối. Chạy engine thật trên grammar Java và TypeScript |
| Token đúng dạng | Trong mỗi dòng, token được sắp xếp, không chồng nhau, và nằm trong dòng |
| `map` đi theo `Delta` | `c.map(identity) == c`. Ánh xạ qua hai lần đổi bằng ánh xạ qua phép ghép của chúng, với các dòng ngoài cả hai chỗ sửa |
| `patch` lũy đẳng và có thứ tự | `c.patch(p).patch(p) == c.patch(p)`. Một patch cũ hơn `c.version()` để nguyên `c` |
| Cầu nối lexer | `Colours.of(lexer, text)` giữ đúng các token mà `Highlights.full` cho hiện nay |
| Mọi capture đều có scope | Mỗi tên capture trong mỗi query kèm theo ánh xạ sang một scope hoặc được liệt kê là không tô |
| `enclosing` lớn dần | Kết quả chứa hẳn vùng chọn, và lặp lại thì tới gốc |

## Rủi ro

1. **Crash native giết JVM.** Một lỗi trong scanner của grammar là segmentation fault, không phải
   exception. Ghim phiên bản grammar, fuzz các grammar ta kèm theo trong CI, và đặt hạn cho mỗi lần parse
   bằng progress callback của `Parser.Options`.
2. **Rò rỉ cây.** jtreesitter chỉ giải phóng `Tree` trong `close()`, không có `Cleaner`. Một cây từ lần parse
   đầy đủ giữ 1,9 đến 4 MB heap C với các file ở trên. Giữ cây bên trong `SyntaxHost`.
3. **Văn bản bị sao chép mỗi lần parse.** `parse(String)` mã hoá toàn bộ văn bản, và `Tree` giữ các byte đó
   (0,25 đến 0,37 MB heap ở trên). Đó là O(n) mỗi phím gõ. Ở 5.000 dòng thì rẻ, nhưng 1.14 bỏ giới hạn
   16 MB. Parse từ một `ParseCallback` đọc từng khúc của `Rope` thì tránh được bản sao. Khi đó `Tree` không
   có văn bản, mà predicate `#eq?` và `#match?` của jtreesitter gọi `requireNonNull(node.getText())`. 5.2
   phải truyền predicate callback riêng (`QueryCursor.Options(BiPredicate<QueryPredicate, QueryMatch>)`)
   đọc từ `Rope`.
4. **Lệch phiên bản.** jtreesitter 0.27 gắn với language version 15 của lõi và nhận grammar từ 13 trở lên.
   Cả hai grammar đã đo là version 14. Nâng binding, lõi và grammar cùng lúc, và ghim chúng trong một bảng.
5. **Query là của ta phải giữ.** Query upstream mỏng, và quy tắc ưu tiên khác nhau giữa các nơi dùng.
   Snapshot test của 5.3 là hàng rào.
6. **Extension (7.4) không thể phát hành code native an toàn.** Grammar WebAssembly hoặc một engine
   TextMate cho ngôn ngữ của extension là các lựa chọn. Chưa đo cái nào.
7. **Khởi động lạnh.** File đầu tiên được mở tốn 47 đến 69 ms trước khi cửa sổ đầu tiên của nó được tô.
   Parse trong một `Cmd` và hiện màu của lexer, hoặc không màu, cho tới patch đầu tiên.
8. **Windows và Linux chưa build.** Kế hoạch ở trên chưa thử trên cả hai. 7.1 nên build chúng trước tiên.

## Những gì spike chưa làm

- Nó chỉ build và chạy tree-sitter trên macOS arm64, và build thư viện x64 mà không nạp.
- Nó chưa chạy ngôn ngữ nhúng, query injection, query tags hay `ParseCallback`.
- Nó chưa đo grammar WebAssembly và chưa đo file nào dài hơn 5.302 dòng.
- Nó không cache token TextMate theo dòng, nên chi phí mỗi khung hình của TextMate theo cùng thiết kế với
  lexer hiện nay.
- Nó không viết kiểu public hay property test nào. Các kiểu phụ thuộc `Rope` và `Change`, chưa có trên
  `main`.

## Chạy lại

```bash
mvn -q -pl lotus-pad -am compile
spike/syntax/fetch.sh
spike/syntax/run.sh
spike/syntax/run.sh ts java spike/syntax/work/samples/HashMap.java dump 631 649
spike/syntax/run.sh tm typescript spike/syntax/work/samples/types.ts dump 3000 3006
```

`fetch.sh` tải mọi jar và tarball vào `spike/syntax/work/` (git bỏ qua), kiểm SHA-256 từng file, và biên
dịch các thư viện native. `run.sh` không có tham số chạy 18 phép đo. Có tham số thì nó chạy một, và `dump`
in token của một dải dòng kèm scope của chúng.
