# 108. Vị trí trong một document lấy từ line index của rope

> English copy: [0108-rope-positions.md](0108-rope-positions.md). Giữ hai bản khớp nhau trong cùng một commit.

- **Ngày:** 2026-12-09
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Sau khi ADR 0107 lấy minimap ra khỏi đường vẽ của frame, một bản ghi JFR của cùng cửa sổ cho thấy 46% số mẫu `RopeTree.charAt` còn lại nằm sau `Lsp.lineEnd`: `Lsp.pos` và `Lsp.index` đếm ký tự từ đầu text để tìm từng vị trí, nên mỗi lần đổi vị trí là một lần đi rope. Trên file 5.000 dòng, một lần đổi tốn 0.73 ms, và một frame đổi cả trăm vị trí — decoration, hover, squiggle, edit của completion — tốn 73 ms trong đó, đúng bằng 100 tới 250 ms của một cú cuộn.

## Quyết định

- **`Rope` trả lời từ line index của nó.** `Lsp.pos(CharSequence, int)` gọi `posInLines`, và `Lsp.index(CharSequence, Pos)` gọi `indexInLines`, khi text là `Rope`: `lineOf` cho dòng và `lineStart`/`lineEnd` cho hai đầu dòng, O(log n), trong khi đếm ký tự là tuyến tính theo text trước vị trí đó. `lineEnd` cũng tìm cuối dòng của rope theo cách đó.
- **Đường đếm ký tự vẫn giữ cho mọi `CharSequence` khác.** `pos` và `index` vẫn đếm, vẫn hiểu kiểu xuống dòng của protocol (LF, CRLF, CR đơn) và byte order mark, cho một `String`: text của server, text của test, bất cứ thứ gì không phải rope.
- **Thứ làm hai cách khớp nhau là text của document.** Rope trong Lotuspad giữ đúng thứ `Disk` đọc vào, với `\r\n` và `\r` đơn đã thành `\n`, nên đếm ký tự và line index cho cùng một vị trí. Javadoc của hai hàm nói rõ điều đó, và một luật so chúng trên mọi text có dạng ấy.

## Số đo

- `LongBench lsp -Dbench.lsp.lines=5000`, 1.000 lần đổi trên file 5.000 dòng, trước → sau: `Lsp.pos` 731.9/765.1 ms → 0.46/0.59 ms; `Lsp.index` 727.1/752.0 ms → 0.43/0.53 ms (median/p95 cho cả nghìn lần), cấp phát như nhau.
- JFR, trước: `RopeTree.charAt` 2.3% mẫu của main thread, 46% trong đó đi qua `Lsp.lineEnd`.

## Hệ quả

- Mọi lần đổi vị trí là O(log n) trên document, nên decoration, hover và squiggle của một frame không còn tốn hơn khi file dài hơn.
- Luật là `LspSyncLawsTest.aRopeAnswersWhatCountingTheTextAnswers`, cùng `positionsFromTheLineIndexAreTheCountedOnes` đã có: rope trả lời `pos` và `index` đúng như đếm text của nó.
- Một rope dựng từ byte thô còn `\r` nằm ngoài hợp đồng: phải đi qua `Disk` (hoặc qua đường đếm ký tự, như một `String`) trước.
