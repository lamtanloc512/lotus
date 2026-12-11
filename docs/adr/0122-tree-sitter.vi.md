# 122. Tree-sitter: mỗi document một cây cú pháp, đọc ngoài UI thread, từng ngôn ngữ một

> Bản tiếng Anh: [0122-tree-sitter.md](0122-tree-sitter.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-11
- **Trạng thái:** Đề xuất
- **Bối cảnh:** Lotuspad tô màu code bằng các lexer từ khoá viết tay, chạy từng dòng (`Highlighter`, `lotus.pad.syntax.Languages`). Lexer không biết ngữ pháp nên không phân biệt được kiểu với biến, lời gọi với field, cũng không biết một khối kết thúc ở đâu. Vùng gập và Expand Selection lấy từ language server khi server chạy (ADR 0120); không có server thì chỉ còn thụt lề và ngoặc. Nghiên cứu trước (`docs/research/syntax.md`) đã chọn Tree-sitter thay cho grammar TextMate, nhưng đo trên máy khác và chưa xây gì trong sản phẩm. ADR này đo lại trên máy này với binding jtreesitter mà Lotuspad sẽ dùng, quyết định engine nằm ở đâu và đến editor bằng đường nào, rồi xây lát mỏng nhất: Java, tắt mặc định. Thước đo là quy tắc 7: một phím tốn như nhau dù file dài bao nhiêu (ADR 0116).

## Quyết định

- **Engine là một module riêng, `lotus-syntax`.** Nó cần `lotus-api` và `io.github.tree-sitter:jtreesitter` 0.27.0 (FFM, Java 22 trở lên), không cần gì trong `lotus.core`, `lotus.kit` hay Lotuspad. Tạm thời nó chạy trên class path: jar của jtreesitter không có module descriptor, nên khai nó là automatic module thì `-Werror` của bản build báo lỗi. `lotus.api`, `lotus.core` và các module lõi khác vẫn không có code native.
  - `Grammar` là một value: tên ngôn ngữ, thư viện (`tree-sitter-java`), symbol vào (`tree_sitter_java`), scope gốc (`source.java`) và các loại node được gập.
  - `Reader` là ngôn ngữ và các query đã biên dịch của một grammar. Nó đọc một `Rope` thành cây, đọc lại từ cây trước sau một lần sửa, và trả các capture trong một khoảng byte.
  - `SyntaxTree` là value bất biến gồm một text, cây đọc từ text đó và reader. `next(after)` đọc text sau một lần sửa, đi từ cây này; `spans(first, last)` cho các đoạn màu của một cửa sổ dòng; `folds()` cho `FoldRanges`; `around(at)` cho các vùng của Expand Selection; `settled()` đọc lại cả text nếu cây có lỗi.
  - `TreeColours` là một `Highlighter.Parsed` trên một cây và một hàm từ scope ra style.
  - `TreeSitter` tìm các thư viện, mỗi thư mục một lần.
- **Query tô màu do mình viết, tên capture là scope TextMate.** Capture mang tên `keyword.control`, `entity.name.type`, `string.quoted`..., nên cùng một `SyntaxTheme` tô cả cây lẫn lexer, kể cả theme nhập vào. Một scope được tô theo cách bảng màu của lexer hỏi nó (`keyword.control.java` trong `source.java`). Capture có tên bắt đầu bằng `_` là capture phụ, không tô gì. Khi các capture chồng nhau, capture nhỏ nhất thắng; nếu bằng nhau thì pattern viết sau thắng (`Painter`).
- **Predicate được kiểm trong Java, trên text.** jtreesitter kiểm `#match?` và `#eq?` trên phần text nó gom được khi parse. Một cây đọc qua callback sau một lần sửa chỉ giữ một phần text, và khi đó phép kiểm ném lỗi hoặc trả sai. `TextChecks` đọc predicate của từng pattern ra khỏi mã nguồn query, thay chúng bằng khoảng trắng đúng từng byte (vị trí và số dòng giữ nguyên), rồi kiểm chúng trên `Rope` cho mỗi match. Hỗ trợ `#match?`, `#eq?`, `#any-of?` và các dạng `not-`.
- **Hợp đồng `Highlighter` có thêm `Parsed`, và `Highlights` mang nó qua các lần sửa.** Lexer tô một dòng từ state dòng trước để lại. Highlighter đã parse thì tô một lần bất kỳ cửa sổ dòng nào của một phiên bản text: `text()` là phiên bản nó đã đọc, `lines(first, last)` là màu, và `fallback()` là highlighter theo dòng cho phần nó chưa đọc. `Highlights.rows` hỏi `Parsed` cho cửa sổ dòng khi editor đang hiện đúng text nó đã đọc. Trong các frame giữa một lần sửa và cây kế tiếp, nó mang màu cũ đi theo `Lines.changed`: dòng trước chỗ sửa giữ màu, dòng sau dời theo số dòng thêm vào, còn dòng bị sửa giữ màu cũ của dòng đó, cắt theo độ dài mới. Editor không bao giờ chờ parse và không bao giờ vẽ một frame không màu. Text không phải rope thì dùng lexer. Memo giữ những dòng đã có, như với lexer.
- **`Assist.Structure` được điền từ cây khi không có server điền.** Vùng gập là các node thuộc loại gập của grammar trải trên hơn một dòng. Vùng kết thúc sớm một dòng khi ngoặc đóng đứng một mình trên dòng của nó, giống các vùng của ADR 0120. Vùng gập được tính khi text đứng yên (300 ms, `Decor.REST`), ở giữa thì dời theo `FoldRanges.edited`. Các vùng của Expand Selection là những node có tên quanh mỗi caret, nhỏ trước, vùng sau luôn lớn hơn hẳn vùng trước, cuối cùng là cả text; chúng trả lời ngay `SelectionRanges.Ask` của editor. Chỗ nào server có câu trả lời thì câu trả lời của server thắng.
- **Luồng: mỗi lần đọc là một `Cmd`; model chỉ giữ value.**
  - `Trees.follow` chạy sau mỗi message. Khi ngôn ngữ của document đang hiện có grammar mà cây chưa phải của text hiện tại, nó bắt đầu một lần đọc (mỗi document một lần đọc một lúc) bằng `Cmd.perform` trên virtual thread, đi từ cây cuối. Kết quả trả về là `Trees.Read(doc, text, tree)`. Một lần đọc mà text không còn là của document vẫn được giữ, vì đó là cây gần nhất, và lần đọc sau đi từ nó.
  - Khi text đứng yên, `Trees.Rested` làm cây ổn định và tính vùng gập trong một command khác.
  - View và `update` không gọi gì native. Chúng đọc các `SyntaxTree` giữ trong `Decor.State`, và `spans` là một query trên cây bất biến.
  - Cây nằm trong bộ nhớ native, được một `Cleaner` giải phóng khi value của nó không còn ai giữ. Bộ nhớ native không gây sức ép lên heap, nên mỗi phiên bản cũ phải chờ một lần thu gom. Vì vậy `SyntaxTree` xin một lần thu gom (`System.gc` trên virtual thread) mỗi khi số cây đang giữ nhiều hơn lần xin trước 256 cây.
  - Mỗi phiên bản do một `Parser` mới đọc: parser đọc qua callback giữ mọi đoạn nó đã đọc trong arena riêng cho tới khi bị đóng. Tạo parser chỉ tốn vài micro giây.
- **Đóng gói: một thư viện lõi và mỗi grammar một thư viện, tìm trong một thư mục.**
  - jtreesitter tìm thư viện lõi qua các service `NativeLibraryLookup`, rồi tới `libtree-sitter` trên `java.library.path`. `lotus-syntax` đăng ký `Natives`, một lookup đọc thư mục đã đưa cho `TreeSitter`.
  - Grammar được nạp bằng `SymbolLookup.libraryLookup(path, Arena.global())` cùng symbol `tree_sitter_<name>`.
  - Thư mục lấy từ `-Dlotus.syntax.natives` hoặc `LOTUS_TREE_SITTER`. Trong gói cài, đó sẽ là thư mục của chính app: `Contents/Resources/lib/tree-sitter` trên macOS, và `lib/tree-sitter` cạnh runtime của jpackage trên Linux và Windows. Launcher truyền `-Dlotus.syntax.natives`.
  - Các thư viện được build từ mã nguồn C đã gắn tag (lõi 0.27.2, `tree-sitter-java` 0.23.5, `tree-sitter-typescript` 0.23.2) bằng `cc -O2 -fPIC -shared`, rồi strip. Mỗi runner release build cho nền tảng của nó, như đang build app: macOS arm64 và x64 bằng clang, Linux x64 bằng gcc, Windows x64 bằng MSVC hoặc clang-cl. File `.dll` không có tiền tố `lib`, đúng như `System.mapLibraryName` cho.
  - Trên macOS, `sign-app.sh` ký từng `.dylib` bằng Developer ID và hardened runtime của app (script này vốn đã ký mọi file trong `Contents`), rồi notarize cùng app.
  - `build-app.sh` và `app-image.sh` sẽ chép thư mục vào gói, và `train-aot.sh` sẽ mở một file Java với setting bật, để AOT cache có sẵn các class của jtreesitter và các downcall FFM đã link.
  - Mỗi grammar là một thư viện riêng, nên thêm một ngôn ngữ không đụng tới ngôn ngữ khác. Query của nó là resource của `lotus-syntax`.
- **Dự phòng: lexer vẫn ở đó.** Không có thư mục, không có thư viện lõi hay không có grammar thì lần đọc đầu trả về rỗng, `Trees.State.missing` được đặt, phiên đó không đọc lại nữa, và mọi editor giữ lexer như trước. Ngôn ngữ không có grammar trong `Trees.GRAMMARS` thì không bao giờ được đọc. Một lần parse hỏng hay quá giờ thì để lại cây cuối, hoặc lexer.
- **Triển khai: từng ngôn ngữ một, sau một setting.** `tree_sitter` (Settings › Editor › Highlighting, "Read code with Tree-sitter") tắt mặc định. Khi bật, chỉ các ngôn ngữ trong `Trees.GRAMMARS` được đọc, Java là ngôn ngữ đầu tiên. Tiếp theo là TypeScript và JavaScript, khi query của chúng là của mình và các mẫu parse không lỗi; sau đó tới các ngôn ngữ Lotuspad đang có lexer, mỗi thay đổi một grammar, kèm query và một test luật. Setting bật mặc định khi gói cài mang theo thư viện trên cả ba nền tảng và đã có một bản release chạy với nó. Lexer chỉ bị xoá khi mọi ngôn ngữ nó phục vụ đã có grammar.
- **Ngoài lát này.** Khi có cây, việc tô ngoặc theo độ sâu (`Rainbow`) không được áp dụng. Màu chỉ đến từ cây, không trộn với semantic token của server: semantic token vẫn tô đè lên qua `Paints`, như đang đè lên lexer. Injection (Javadoc, chuỗi chứa ngôn ngữ khác) chưa làm. Đóng gói chỉ được mô tả ở đây, chưa nối vào.

## Luật

- `SyntaxTreeLawsTest` (jqwik, mỗi property 200 lần thử, trên các text ghép từ những mảnh Java nguyên vẹn và hỏng cùng các lần sửa ngẫu nhiên; bỏ qua khi `LOTUS_TREE_SITTER` không trỏ tới thư viện nào):
  - Sau mỗi lần sửa, đọc lại text từ cây cuối rồi làm ổn định thì được đúng cây đọc từ đầu, từng node một (loại, cờ lỗi, khoảng).
  - Màu của một cửa sổ dòng khi đọc tăng dần giống hệt khi đọc text cuối cùng một lần.
  - Một dòng có cùng màu trong mọi cửa sổ chứa nó.
  - Các vùng quanh một vị trí đều chứa vị trí đó, vùng sau lớn hơn hẳn vùng trước, tới cả text.
  - Vùng gập nằm trong text và gập ít nhất một dòng.
- `PainterLawsTest`:
  - Các span đúng dạng và phủ mỗi dòng đúng một lần.
  - Capture nhỏ nhất thắng; bằng nhau thì pattern sau thắng.
  - Span của một dòng không phụ thuộc cửa sổ.
- `TextChecksLawsTest`:
  - Mã nguồn đã bỏ predicate giữ nguyên độ dài byte và mọi dấu xuống dòng.
  - Pattern không có predicate thì luôn đúng.
  - Mỗi dạng `not-` là phủ định của dạng gốc.
- `ParsedHighlightLawsTest` (`lotus.core`, một `Parsed` giả):
  - Text nó đã đọc được tô bằng chính các dòng của nó.
  - Qua một lần sửa, các dòng ngoài chỗ sửa giữ màu, còn dòng bị sửa giữ màu của nó, cắt theo độ dài.
  - Hỏi lại một cửa sổ, hay một cửa sổ đã dời, cho cùng các dòng.
- `TreesTest` (Lotuspad headless):
  - Mặc định tắt.
  - Không có thư viện thì lexer vẫn ở đó và không hỏi lại.
  - Một file Java được tô màu từ cây và được đọc lại sau một lần sửa; giữa các frame, màu là cùng một instance.
  - Khi text đứng yên, file được gập theo cây.
  - Expand Selection mở rộng theo cây khi không có server phục vụ file.

## Số đo

Apple M3 Pro, Corretto 25.0.4 (JVM của GraalVM nạp thư viện chậm hơn 10 lần), thư viện build tại máy cho arm64. Text là code thật ghép thành file khoảng 1k, 10k và 50k dòng: Java lấy từ mã nguồn JDK, TypeScript lấy từ zod (`schemas.ts` mới nhất của zod dùng variance annotation mà grammar 0.23.2 không đọc được, nên các mẫu bỏ file đó ra). Mỗi số là trung vị của 400 lần sửa một ký tự (gõ vào rồi xoá) rải khắp file, qua ba JVM mới; load average lúc đo từ 3 tới 5. Mọi thời gian tính bằng ms. Một "phím" gồm lần sửa, lần đọc lại và query cửa sổ 80 dòng.

| | Java 1k | Java 10k | Java 50k | TS 1k | TS 10k | TS 50k |
|---|---|---|---|---|---|---|
| Nạp lõi, grammar, query | 70–90 | 70–90 | 70–90 | 80–130 | 80–130 | 80–130 |
| Lần đọc đầu (JVM lạnh) | 8.6 | 29 | 87 | 10.6 | 35–40 | 132–153 |
| Đọc từ đầu (đã ấm) | 2.0 | 17.5 | 74 | 3.6 | 25 | 122–134 |
| Đọc lại sau một ký tự, cả chuỗi | 0.17 | 0.76 | 3.5 | 0.17 | 0.87 | 3.7–4.2 |
| Đọc lại sau một ký tự, callback trên rope | 0.17 | 0.18 | 0.35 | 0.17–0.2 | 0.37–0.46 | 1.1–1.4 |
| Query cửa sổ 80 dòng | 0.30 | 0.20 | 0.20 | 0.60 | 0.5 | 0.5 |
| Phím, cả chuỗi | 0.52 | 1.04 | 3.85 | 0.83 | 1.5 | 4.5–5.1 |
| Phím, callback trên rope | 0.40 | 0.37 | 0.55 | 0.8 | 0.9–1.1 | 1.7–2.1 |
| Số ký tự callback đọc | 8,192 | 8,192 | 16,384 | 4,096 | 4,096 | 4,096 |

- **Truyền cả text dưới dạng chuỗi tốn O(n) mỗi phím.** jtreesitter mã hoá và chép lại toàn bộ mỗi lần. Qua callback trên rope, Tree-sitter chỉ đọc các đoạn gần chỗ sửa (ở đây từ 4 tới 16 KB). Lotuspad đọc qua callback.
- **Có phẳng không.** Đọc lại Java tốn 0.17 → 0.18 → 0.35 ms từ 1k tới 50k dòng. Với TypeScript thì tăng dần (0.17 → 1.3 ms) dù chỉ đọc 4 KB, vì grammar lớn hơn và cây sâu hơn. Query cửa sổ phẳng ở cả hai. Khi đọc ngoài UI thread, UI thread chỉ trả phần query cửa sổ và phần chuyển giao, và phần đó phẳng: 0.22–0.25 ms với Java, 0.6 ms với TypeScript. Đọc đồng bộ ngay trên UI thread thì tốn 0.66, 1.07 và 4.07 ms (Java), 0.9, 1.5 và 5.2 ms (TypeScript). Từ lúc gõ phím tới lúc có màu của cây mới mất 0.49, 0.47 và 0.67 ms với Java, 0.89, 1.09 và 1.9 ms với TypeScript.
- **Query cửa sổ đầu tiên trong một JVM tốn 25 tới 70 ms** trong lúc JIT biên dịch nó. Việc huấn luyện AOT là để bỏ khoản này.
- **Bench riêng của `lotus-syntax` (`SyntaxBench`, code của lát này, Java, mỗi file một JVM).** Đọc lại từ cây cuối mất 0.28, 0.34 và 0.36 ms (p95 0.9, 1.0, 0.8). Cửa sổ 80 dòng mất 0.29, 0.33 và 0.22 ms. Một phím mất 0.58, 0.75 và 0.58 ms (p95 2.7, 2.0, 1.7). Tính vùng gập cho cả file mất 1.2, 8.9 và 29 ms (178, 1,506 và 6,160 vùng); vì thế vùng gập chỉ được tính khi text đứng yên, ngoài UI thread. Tính các vùng quanh một vị trí mất 0.01 tới 0.04 ms.
- **Bộ nhớ giữ cho mỗi file đang mở.** Một cây trong bộ nhớ native chiếm 0.67, 6.05 và 23 MB với Java, 1.4, 9.3 và 46 MB với TypeScript; bản UTF-16 của text trên heap thêm 0.11, 1.0 và 4.05 MB. Một phiên bản cũ chỉ giữ những node nó không dùng chung với phiên bản sau: 25, 32 và 73 KB với Java, 40, 95 và 340 KB với TypeScript. Ở TypeScript 50k, 400 phiên bản giữ 133 MB cho tới khi được thu gom; vì thế cứ 256 cây lại xin một lần thu gom. Trong bench, nhờ vậy số cây giữ cùng lúc tối đa là 154, so với 360–407 khi không xin. Một parser dùng lại cho các lần đọc qua callback phình thêm 4 tới 43 MB sau mỗi 400 lần sửa, và chỉ trả lại khi đóng; vì thế mỗi lần đọc dùng một parser mới. Đọc bằng chuỗi với một parser thì giữ khoảng 3 MB cache, bao nhiêu lần sửa cũng vậy.
- **Dung lượng mỗi thư viện thêm vào** (đã strip; arm64 và x64): lõi 217 và 211 KB, Java 446 và 426 KB, TypeScript (một trong hai grammar của nó) 1,454 và 1,418 KB. Mỗi thư viện build dưới 1.5 s. Grammar Java chỉ link `libSystem`. Bản x64 đã build nhưng chưa nạp thử, vì máy này không có JDK x64. Linux và Windows chưa build ở đây.

## Hệ quả

- Java có màu hiểu ngữ pháp, có vùng gập và Expand Selection mà không cần server, sau một setting. Ở 50k dòng, một phím tốn dưới một mili giây trên UI thread.
- Cái giá là bộ nhớ. Một file TypeScript 50k dòng giữ khoảng 50 MB bộ nhớ native. Trước khi setting bật mặc định, còn phải đặt giới hạn kích thước mà Tree-sitter đọc (chẳng hạn 200k dòng hay 20 MB, vượt quá thì dùng lexer) và giới hạn số byte native giữ cho mỗi document, kèm số đo `LongBench`.
- `lotus-syntax` là một phụ thuộc native mà gói cài của Lotuspad phải mang theo và ký trên bốn target. Chừng nào gói chưa mang, setting không tìm thấy gì trong gói, và lexer vẫn ở đó.
- Khôi phục lỗi không ổn định khi đọc tăng dần: một lần sửa qua đoạn text hỏng có thể khôi phục khác với một lần đọc từ đầu. `settled()` đọc lại cả cây như vậy khi text đứng yên, nên trong code hỏng, màu có thể đổi một lần, 300 ms sau khi ngừng gõ.
- Query của mỗi grammar là của mình phải giữ. Bản mới của một grammar có thể đổi tên loại node; các luật và một file mẫu cho mỗi ngôn ngữ sẽ bắt được.
