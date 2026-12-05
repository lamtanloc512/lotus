# 62. Inlay và paint

> Bản đọc tiếng Việt của [0062-inlays-and-paints.md](0062-inlays-and-paints.md). Sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Các task 5.9 và 5.10 của kế hoạch. Editor code hiện những gì language server biết mà code không nói ra: tên tham số trước một đối số, kiểu suy ra sau một cái tên (inlay hints), và các tên được tô màu theo loại của chúng, tham số, field, kiểu (semantic tokens). Trước đây, editor vẽ text bằng màu của highlighter, với ghost sau caret (`Ghost`) và ghi chú ở cuối dòng. Không gì có thể đứng giữa một dòng, và không gì ngoài highlighter có thể tô màu một dải.

## Quyết định

Hai giá trị trong `lotus.api`, trên editor: `editor.inlays(List<Inlay>)` và `editor.paints(Paints)`. Trong Lotuspad, `Decor` hỏi các language server cả hai và đưa cho editor đang có focus.

### Inlays

`Inlay(at, text, look, left, right)` là text được vẽ bên trong một dòng mà không thuộc text của dòng.

- **Vị trí.** Nó được vẽ trước ký tự ở `at`. Caret ở `at` được vẽ trước nó, nên inlay luôn nằm ngay sau caret. Text sau nó dịch sang phải. `left` và `right` chừa một khoảng trống ở phía đó, bên ngoài viên thuốc (pill) của nó.
- **Không có index.** Caret bước qua inlay, một cú nhấn lên nó rơi vào `at`, và vùng chọn cùng bản chép chỉ gồm text. Mọi điểm bên trong inlay, hoặc ở hai bên nó, đều ánh xạ về `at`.
- **Wrap.** Wrap đếm bề rộng của nó, cùng với ký tự đứng sau. Các tab stop không dịch.
- **Look.** Màu, độ đậm và độ nghiêng của look vẽ text của nó. Nền của nó là một pill phía sau text (`EditorView.pills`, do `Painter` vẽ trước các hàng).
- **Chỗ nó không hiện gì.** Index quá text thì không hiện gì. Inlay cũng không hiện trên hàng dài hơn `LONG_ROW` (1.000 ký tự), trên một dòng khi bộ gõ đang soạn, hay trong minimap.

`DisplayMap` giữ các inlay và đếm cột của chúng khi cắt hàng (`cuts(s, wrap, inlays)`). Khóa cache của nó gồm chúng, so theo identity trước. `Editors.Segment` chèn text của inlay vào hàng mà nó shape. `at` và `offset` ánh xạ giữa vị trí trong text và vị trí trong hàng; `plain` cho hàng không có inlay.

Luật (`InlayLawsTest`):

- không hàng nào rộng hơn wrap khi tính cả inlay, trừ khi nó chỉ có một ký tự;
- các hàng của một dòng là chính dòng đó;
- `at` tăng chặt và `offset(at(i)) == i`;
- một vị trí bên trong inlay quay về index của nó;
- hàng plain bằng hàng của map không có inlay, và hàng được hiện dài bằng hàng plain cộng các cột của inlay.

`InlayEditorTest` kiểm tra một cú nhấn, các phím mũi tên, việc gõ và chỗ của caret với một measurer đơn cách.

### Paints

`Paints` là một tập đã sắp xếp các dải có style, không chồng nhau, đặt lên trên màu của highlighter. Chỗ nào có paint, cái mà style của nó đặt sẽ thắng, và style của highlighter điền vào những gì nó để trống (`Style.combine`).

- `Paints.of` sắp xếp các dải, bỏ dải rỗng, và cắt mỗi chỗ chồng nhau về phần sau dải đứng trước.
- `between(from, to)` tìm các paint của một hàng bằng cách chia đôi. Editor nhận cùng một instance ở mỗi frame.
- `Runs.over(base, top, combine)` đặt các run của một hàng lên các run của hàng khác. Các run của inlay được đặt sau cùng và thay thế cái nằm dưới chúng.

Luật: `PaintsLawsTest` (đã sắp xếp, tách nhau, không rỗng; mọi index được tô đều đến từ một dải; `between` cho đúng các paint chạm vào), và `RunsLawsTest` (style ở mọi index; đã sắp xếp và tách nhau; không có top thì trả lại base nguyên như cũ).

### Lotuspad: `Decor`

**Hỏi.** `LanguagePort.inlayHints(file, span)` và `semanticTokens(file)` là các câu hỏi mới. `LspClients` khai báo cả hai trong capabilities của nó:

- inlay hints;
- semantic tokens đầy đủ với các type và modifier chuẩn của giao thức (`Decor.TYPES`, `Decor.MODIFIERS`), theo định dạng tương đối, không chồng nhau, mỗi token một dòng.

Nó chỉ hỏi một server khi server đó có tính năng này. Nó đọc token bằng legend của chính server, qua `Lsp.tokens` thuần, là phép ngược của `Lsp.encodeTokens` (`LspTokensLawsTest`). Các phần của nhãn một hint được nối thành một dòng (`LspClients.hint`). Cả hai câu hỏi là các giá trị `LspPolicy.Kind` riêng, `HINTS` và `TOKENS`.

**Đi theo editor.** `Decor.follow` chạy sau mỗi message, như `Outline.follow`. Khi câu trả lời của tài liệu đang focus không phải cho text của nó và chưa có gì được hỏi cho nó, nó hỏi một lần khi text đã yên (`REST`, 300 ms). Cả hai câu hỏi đi trong một command. Một server vẫn đang khởi động mà trả lời rỗng thì được hỏi lại sau `RETRY`.

**Mang câu trả lời qua các lần sửa.** Các câu trả lời được lưu dưới dạng index trong text mà chúng được đặt vào (`Decor.Entry`). Cho đến khi có câu trả lời mới, chúng được mang qua mỗi lần sửa (`Entry.moved`): một hint hay dấu chạm vào chỗ lần sửa đã thay thì bị bỏ, và cái đứng sau nó dịch theo text. Nhờ vậy hint không nhấp nháy khi người dùng gõ.

Luật (`DecorLawsTest`):

- các dấu đã đặt được sắp xếp, tách nhau và mỗi dấu nằm trên một dòng;
- cái gì lần sửa giữ lại thì vẫn đứng trước cùng ký tự, hoặc trên cùng các ký tự, như trước;
- một text không đổi giữ nguyên mọi thứ.

**Vẽ.** `Decor.drawn` tạo các inlay và paint một lần cho mỗi entry và look, và giữ cái cuối, nên mỗi frame nhận cùng các instance.

- **Hints.** Một hint được vẽ bằng màu của text ở 60 % trên một pill 7 %.
- **Màu của token.** Type và modifier của một token đặt tên một scope TextMate (`Decor.scope`): `parameter` là `variable.parameter`, `method` là `entity.name.function.member`, một `variable` `readonly` là `variable.other.constant`, và cứ thế. Syntax theme cho style của scope đó. Scope mà theme không tô màu thì không tô gì.
- **Để cho highlighter.** Keyword, comment, string, số và toán tử không có scope, nên màu của highlighter được giữ.

**Settings**, ở trang language server, tất cả bật theo mặc định:

- `inlay_hints.enabled`;
- `inlay_hints.show_type_hints`;
- `inlay_hints.show_parameter_hints`;
- `inlay_hints.show_other_hints`;
- `semantic_tokens.enabled`.

**Test.** `DecorTest` điều khiển một Lotuspad headless với một server theo kịch bản. `RustAnalyzerDecorTest` kiểm tra rust-analyzer thật khi nó được cài: hint tham số và hint kiểu, rồi các token của nó được đặt thành `entity.name.function` và `variable.parameter`.

## Số đo

Trung vị trên CPU, mỗi cái hai lần chạy, trước và sau, với `FrameBench` trên một file 2 MB gồm 45.296 dòng và với `LongBench frames` ở 2.000 mục:

| Mỗi frame | Trước | Sau |
|---|---|---|
| Gõ, không có câu trả lời | 12.7, 13.3 ms | 18.4\*, 13.4 ms |
| Cuộn, không có câu trả lời | 8.4, 12.2 ms | 11.8, 8.3 ms |
| Gõ, có câu trả lời ở mọi dòng | n/a | 22.3, 19.3 ms (update 1.6, 1.5; view 6.0, 5.2) |
| Cuộn, có câu trả lời ở mọi dòng | n/a | 9.3, 9.3 ms |
| View của transcript, 2.000 mục | 3.59 ms | 3.29 ms |
| Refresh của transcript, 2.000 mục | 0.46 ms | 0.48 ms |

\* Nhiễu: riêng paint của lần chạy đó mất thêm 4 ms, và không có gì đổi trong đường đi của painter khi không có inlay. Lượng cấp phát mỗi lần gọi của transcript không đổi.

Với câu trả lời ở mọi dòng (`FrameBench decorated`: 45.297 hint và 63.415 dấu), một phím tốn thêm khoảng 6 ms. Các câu trả lời được mang qua lần sửa, và các inlay cùng paint được tạo lại cho cả tài liệu. Chi phí đó tăng theo số câu trả lời trong file, không theo phiên; cuộn không tốn thêm gì.

## Những gì chưa làm

- **Di chuyển lên xuống.** Cột mục tiêu bỏ qua inlay, nên caret rơi hơi lệch trên một hàng có inlay.
- **Cuối dòng.** Vùng chọn dừng trước các inlay ở cuối dòng.
- **Minimap** không vẽ inlay lẫn paint.
- **Hàng không hiện.** Inlay không được vẽ trên hàng dài hơn 1.000 ký tự, hoặc khi bộ gõ đang soạn.
- **Cái được hỏi.** Hint được hỏi cho cả tài liệu, không phải dải đang hiện. Token được hỏi đầy đủ, không bao giờ theo delta hay theo dải.
- **Cả tài liệu cho mỗi phím.** Mỗi phím mang và vẽ lại mọi câu trả lời trong file, khoảng 6 ms ở 45.000 hint. Chỉ cần tạo câu trả lời của các dòng đang hiện.
- **Cái server gửi.** `workspace/inlayHint/refresh` và `workspace/semanticTokens/refresh` của server bị bỏ qua: lần sửa kế tiếp hỏi lại. Tooltip của hint, liên kết của các phần và text edit của nó không được dùng.
- **Pane khác.** Chỉ editor của pane đang focus nhận chúng.
