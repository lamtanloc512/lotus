# 120. Expand Selection và gập theo cú pháp, lấy từ language server cho tới khi có Tree-sitter

> English copy: [0120-structural-selection.md](0120-structural-selection.md). Giữ hai bản khớp nhau trong cùng một commit.

- **Ngày:** 2026-12-11
- **Trạng thái:** Đề xuất
- **Bối cảnh:** Trình soạn thảo chỉ gập theo thụt lề (`Folds`, ADR 0010), nên một method Java có dấu ngoặc nhọn nằm riêng một dòng, một comment nhiều dòng hay một `#region` không gập được. Nó cũng không có cách nào mở rộng vùng chọn theo cú pháp (Expand Selection của VS Code, Select Larger Syntax Node của Zed). Lotuspad chưa có cây cú pháp riêng; Tree-sitter mới nằm trong kế hoạch. Các language server mà nó đang chạy thì biết cả hai: `textDocument/foldingRange` và `textDocument/selectionRange`. Cách làm nào cũng phải giữ chi phí một phím không đổi theo độ dài file (ADR 0116) và chạy được với nhiều caret (ADR 0010, task 1.6).

## Quyết định

- **Những gì ngôn ngữ nói về text là một value trên editor.** `Node.Editor.Assist` có thêm `Structure`: các vùng gập (`lotus.api.FoldRanges`), thứ cần gửi khi Expand Selection cần vùng chọn mà nó chưa có (`onSelectionRanges`), và câu trả lời của chương trình (`selectionRanges`, một `lotus.api.SelectionRanges`). Không có những thứ đó thì editor chạy như trước. Sau này một engine Tree-sitter sẽ điền cùng value đó; runtime không cần biết nó đến từ đâu.
- **`FoldRanges` là một value ở dạng chuẩn.** Sắp theo dòng đầu, mỗi dòng đầu một vùng (vùng dài nhất), hai vùng bất kỳ thì lồng nhau hoặc tách rời (một vùng được bắt đầu ở dòng mà vùng kia kết thúc, như nhánh `else`); vùng nào cắt chéo thì bị bỏ. `at` và `heads` là tìm kiếm nhị phân, nên gutter hỏi từng row đang hiện trong O(log n) và không cấp phát gì. `Folds` có thêm các overload nhận chúng và quay về thụt lề khi chúng rỗng: chevron ở gutter, bấm vào chevron, ⌥⌘[ và ⌥⌘], gập tất cả, và các vùng gập mà workspace khôi phục lại đều đọc chúng. Các vùng đang gập vẫn là của runtime và đi theo các lần sửa như trước (`Folds.map`).
- **Các vùng đi theo text bằng dòng của nó, không bao giờ đọc lại text.** Lotuspad hỏi `foldingRange` trong cùng command đang hỏi inlay hint và semantic token (`Decor`): khi một document được hiện ra, rồi hỏi lại khi text đã đứng yên 300 ms sau các lần sửa, và luôn hỏi với file có server phục vụ. Cho tới câu trả lời kế tiếp, `FoldRanges.edited(before, after)` mang chúng đi: từ phần đầu và phần cuối chung của hai rope (tức là đi xuống tới chỗ sửa) nó tìm ra những dòng bị thay và độ lệch, giữ các vùng đứng trước, dời các vùng đứng sau, bỏ vùng có dòng đầu bị thay, và cho vùng có dòng cuối bị thay kết thúc ở chỗ các dòng của lần sửa kết thúc. Một lần sửa không thêm hay bớt dòng nào thì trả lại đúng instance cũ, nên gõ trong một dòng không tốn gì; lần sửa có đổi số dòng thì tốn bằng số vùng, đúng như việc dời hint và mark vốn đã tốn. Câu trả lời cho một text không còn là text đã hỏi thì bị bỏ, như mọi câu trả lời của `Decor`.
- **Expand và Shrink Selection là command của runtime, như gập.** `EditKeys.ExpandSelection` và `ShrinkSelection`: ⌃⇧⌘→ và ⌃⇧⌘← trên macOS (phím của VS Code, và của Zed trên macOS), Shift+Alt+→ và Shift+Alt+← trên Windows và Linux. ⌥↑ và ⌥↓ vẫn là Move Line như hiện có trên mọi nền tảng. Cả hai tác động lên mọi vùng chọn. Command palette, menu Edit (macOS) và menu Selection nhấn các phím đó, như với các command khác của editor.
- **Mỗi vùng chọn giữ chuỗi của nó; một máy trạng thái thuần leo trên chuỗi đó.** `Climb` (trong `lotus.core`) là `Idle`, `Asking` (câu hỏi, text và các vùng chọn được hỏi, lúc hỏi) hoặc `Climbing` (text và các vùng chọn nó để lại, mỗi vùng chọn một `Chain`: vùng chọn gốc, các vùng nó đã mở rộng qua, mức hiện tại). `Area` giữ nó. Một chuỗi còn hiệu lực khi editor còn hiện đúng text và đúng các vùng chọn nó để lại; bất kỳ lần sửa hay di chuyển caret nào của người dùng làm chúng khác đi, nên không có gì phải xoá chuỗi. Expand trên một chuỗi còn hiệu lực thì lên một mức và không hỏi gì; Shrink thì xuống một mức, và ở đáy trả lại đúng vùng chọn ban đầu, kể cả chiều. Các vùng chọn mở rộng chạm vào nhau thì gộp làm một, và khi đó các chuỗi bị bỏ.
- **Server chỉ được hỏi một lần cho mỗi lượt leo, và không bao giờ phải chờ lâu.** Expand khi chưa có chuỗi: editor có `onSelectionRanges` gửi một `SelectionRanges.Ask` (text và điểm đầu của từng vùng chọn) rồi chờ; bấm lần nữa trong lúc chờ thì không làm gì; sau `Climb.WAIT` (1 giây) một lần bấm sẽ mở rộng theo luật riêng của editor. Chương trình trả lời bằng `selectionRanges`; runtime áp dụng câu trả lời một lần, và chỉ khi nó trả lời đúng câu hỏi đó, còn text và các vùng chọn vẫn là những thứ đã hỏi. Mỗi chuỗi chỉ giữ những vùng của server chứa mức trước đó và lớn hơn, nhỏ trước lớn sau, nên một câu trả lời sai không phá được các luật. Quá vùng cuối của server, chuỗi mở rộng theo luật của editor. Lotuspad hỏi `selectionRange` với mọi vị trí trong một request (`LspPolicy.Kind.SELECTION`, thụ động: request sau thay request trước, hạn 10 giây); file không có server phục vụ, hoặc câu hỏi bị lỗi, được trả lời ngay là không có vùng nào.
- **Không có server thì theo hình dạng của text.** `Structural.grow` cho vùng nhỏ nhất chứa vùng chọn và lớn hơn nó, trong số: từ chứa nó (tính theo code point); phần trong của chuỗi ký tự quanh nó, rồi tính cả dấu nháy (dấu nháy ghép cặp trên một dòng, `\` để escape); phần trong của cặp ngoặc gần nhất quanh nó, rồi tính cả ngoặc; các dòng của nó, từ ký tự đầu tiên không phải khoảng trắng; khối thụt lề quanh nó, rồi khối đó cùng dòng đứng đầu nó, từng mức một; cả text. Ngoặc được đọc tối đa 1 M ký tự mỗi phía, khối tối đa 20,000 dòng mỗi phía. Nó chỉ chạy khi bấm phím, không bao giờ chạy theo từng phím gõ hay từng frame.
- **Client khai báo những gì nó xử lý.** `foldingRange` với `lineFoldingOnly`, và `selectionRange`; server không cung cấp thì không bị hỏi.

## Luật

- `FoldRangesLawsTest`: `of` cho dạng chuẩn bất kể thứ tự và là idempotent; `at` tìm đúng vùng của một dòng đầu; `around` là vùng trong cùng chứa một dòng; lần sửa không thêm dòng nào cho lại đúng instance cũ; các vùng trước lần sửa giữ nguyên, các vùng sau dời theo số dòng nó thêm, ở dạng chuẩn, nằm trong text.
- `DecorLawsTest.foldingRangesOutsideAnEditStayOnTheirLines`: qua bất kỳ lần sửa nào trên một text thật, vùng nằm hoàn toàn trước hoặc sau những dòng bị sửa vẫn bắt đầu và kết thúc ở cùng những dòng text như trước.
- `StructuralLawsTest`: `grow` chứa vùng được cho và nằm trong text; nó lớn hơn trừ khi vùng đó là cả text, khi ấy nó trả lại chính vùng đó; không đầu nào cắt đôi một cặp surrogate.
- `ClimbLawsTest`: mọi vùng chọn sau một lần expand chứa vùng trước đó, bất kể server trả lời gì; shrink đúng số lần đã expand thì trả lại các vùng chọn lúc bắt đầu expand; câu trả lời cho câu hỏi khác, hoặc đến sau khi vùng chọn đã đổi, không làm thay đổi gì.
- Headless: `ExpandSelectionTest` (phím trên macOS và Linux, mọi caret, di chuyển hoặc sửa làm quên chuỗi, hỏi một lần rồi leo theo câu trả lời, câu trả lời cũ bị bỏ qua, gập theo vùng được cho và theo thụt lề khi không có), `StructureTest` (một server viết sẵn kịch bản: vùng gập của nó thay cho thụt lề, một lần sửa dời chúng và câu trả lời cũ bị bỏ, Expand hỏi một lần rồi leo, file không có server thì mở rộng theo hình dạng, các command có trong palette và menu Selection), `LspFeaturesTest` (những gì gửi tới server và cách đọc câu trả lời).

## Số đo

`FrameBench big` ở 50,000 dòng, gõ phím ở 90% file (`-Dbench.lines=50000 -Dbench.at=0.9`), máy M3 Pro, painter raster; một phím, tính bằng ms, median/p95, và lượng cấp phát mỗi phím; hai lần chạy nối tiếp nhau trên cùng một máy. Phần paint, mà thay đổi này không đụng tới, làm tổng lệch vài ms giữa các lần chạy; view, interaction và lượng cấp phát như nhau trong mức nhiễu, mỗi phím gõ cấp phát thêm khoảng 60 KB. Bench không có language server, nên nó đo phần mà thay đổi này thêm vào mọi editor: field `Structure`, `Climb` trong mỗi `Area`, và việc gutter hỏi `FoldRanges` (rỗng) trước khi dùng thụt lề.

| Kịch bản | Trước: tổng | Trước: view | Trước: interaction | Trước: cấp phát | Sau: tổng | Sau: view | Sau: interaction | Sau: cấp phát |
|---|---|---|---|---|---|---|---|---|
| gõ | 10.84/14.11 | 1.15 | 1.07 | 2.07 MB | 10.79/13.87 | 1.16 | 1.07 | 2.13 MB |
| cuộn | 10.15/13.12 | 1.04 | 0.88 | 1.47 MB | 8.79/10.48 | 0.85 | 0.75 | 1.47 MB |
| gõ, wrap | 12.02/18.53 | 1.21 | 1.03 | 2.01 MB | 9.72/11.34 | 0.85 | 0.82 | 2.01 MB |
| cuộn, wrap | 8.15/9.31 | 0.59 | 0.27 | 1.16 MB | 8.03/9.38 | 0.58 | 0.26 | 1.16 MB |

## Hệ quả

- File có server phục vụ được gập đúng chỗ ngôn ngữ của nó gập, và Expand Selection leo theo cú pháp của server ở mọi caret với một request cho mỗi lượt leo; file không có server phục vụ vẫn gập theo thụt lề và mở rộng theo hình dạng.
- Gõ phím tốn như cũ: lần sửa trong một dòng không đụng tới vùng gập nào, còn lần sửa thêm một dòng thì dời một mảng hai `int` cho mỗi vùng. Việc hỏi diễn ra mỗi lần text đứng yên, như với hint và token.
- Chưa có:
  - Chưa phân biệt loại vùng gập (comment, import, region): chưa có "gập mọi comment", chưa gập import khi mở file.
  - `startCharacter` và `collapsedText` bị bỏ qua; đơn vị là dòng, đúng như đã khai báo.
  - Câu trả lời selection range là cho text mà server thấy gần nhất: bấm ngay sau một phím có thể nhận vùng của text trước phím đó; chúng chỉ được giữ ở chỗ còn chứa vùng chọn, nên tệ nhất là một bước quay về theo hình dạng.
  - Tree-sitter sẽ tự điền `Structure`, không cần request và không phải chờ; runtime không đổi.
- `lotus-studio` có editor và LSP client riêng; quyết định này không thay đổi chúng.
