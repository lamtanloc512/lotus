# 139. Lotus Studio hiện inlay hint và màu ngữ nghĩa của server

> Bản tiếng Anh: [0139-studio-inlay-hints-and-semantic-colours.md](0139-studio-inlay-hints-and-semantic-colours.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-14
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Port của Studio và `LspClients` đã hỏi được `textDocument/inlayHint` và
  `textDocument/semanticTokens/full`, trang Settings đã liệt kê `inlay_hints.*` và
  `semantic_tokens.enabled`, nhưng không gì hỏi hay vẽ chúng: editor không hiện tên tham số lẫn màu
  của server như Lotuspad.

## Quyết định

**Một giá trị cho mỗi file đang mở, mang theo qua các lần sửa.** `domain.lsp.Decorations` giữ, cho
mỗi file, văn bản mà câu trả lời được đặt vào, chúng có được làm cho văn bản đó không, văn bản mà một
câu hỏi đang chờ, các hint theo chỉ số và các tên đã được phân loại (`Mark`: một khoảng và một scope
TextMate) đã sắp xếp và không chồng nhau, nằm ở `LspState.decorations`. `Decorations.placed` đặt một
câu trả lời vào văn bản của nó (bỏ hint nằm quá văn bản, bỏ token thuộc loại mà highlighter tự tô, cắt
mark theo dòng của nó); `Decorations.scope` ánh xạ loại token và modifier sang scope; `Entry.moved`
mang câu trả lời qua một lần sửa: cái mà lần sửa chạm tới bị bỏ, cái phía sau dời theo văn bản. Vùng
gập vẫn ở `Structure` (ADR 0120).

**Hỏi như vùng gập.** Reaction `DecorFollows` (priority 9165, sau `StructureFollows`) mang entry của
file đang hiện tới văn bản của nó sau mỗi message và, khi entry không dành cho văn bản đó và chưa hỏi
gì cho nó, gửi `DecorMessage.Due` khi văn bản nghỉ 300 ms. `DecorHandler` hỏi cả hai câu trong một
`AskDecor`, mỗi câu chỉ khi setting của nó bật, do
`infrastructure.lsp.DecorAsker` thực hiện. Câu trả lời cho một văn bản không còn được hỏi bị bỏ; câu
trả lời rỗng từ một server còn đang nạp được hỏi lại sau 2 s; câu hỏi lỗi giữ câu trả lời cũ. Khi cả
`inlay_hints.enabled` và `semantic_tokens.enabled` đều tắt, hoặc với file không server nào phục vụ,
không gì được hỏi.

**Hint cho các dòng đang thấy; token cho cả văn bản.** Inlay hint chỉ được hỏi cho
`Decorations.window(top, text)`: dòng trên cùng của editor (`Workbench.views`, như `onView` của nó
báo), 120 dòng mà editor cao nhất hiện bên dưới (`SCREEN`) và 100 dòng mỗi bên (`MARGIN`). Entry giữ
các dòng nó đã hỏi (`Entry.lines`). Khi editor cuộn đến mức phần nó hiện ra khỏi các dòng đó
(`Entry.covers`), `DecorFollows` gửi `Due` với dòng trên cùng mới; `DecorHandler` chỉ hỏi khi dòng
trên cùng đúng là dòng `Due` mang theo, nếu không thì chờ thêm 300 ms, nên một lần cuộn được hỏi khi
nó nghỉ. Câu hỏi như vậy chỉ hỏi hint của các dòng mới; semantic token, được hỏi cho cả văn bản
(Studio không khai báo `semanticTokens/range`), được giữ lại. Câu trả lời thay các hint: một entry
chỉ giữ hint của các dòng nó đã hỏi, nên việc mang theo và vẽ bị chặn bởi cửa sổ, không phải bởi file.
Câu hỏi lỗi coi các dòng của nó là đã hỏi, nên không hỏi lại cho đến khi editor cuộn qua chúng.

**Refresh của server làm hỏi lại.** Client khai báo `workspace.inlayHint.refreshSupport` và
`workspace.semanticTokens.refreshSupport`. `LspClients` biến `workspace/inlayHint/refresh` và
`workspace/semanticTokens/refresh` thành `Lsp.Refresh`, được `ServerReports` bắn vào `Inbox` như các
báo cáo khác; `LspRules.event` làm mọi entry cũ đi (`Decorations.stale`: không còn mới, không hỏi gì,
câu trả lời được giữ và vẫn vẽ), và `DecorFollows` hỏi lại file đang hiện khi nó nghỉ; file khác được
hỏi khi nó được hiện.

**Vẽ một lần cho mỗi câu trả lời và giao diện.** `ui.lsp.DecorView` đưa cho editor `inlays` (những
loại mà `inlay_hints.show_type_hints`, `show_parameter_hints` và `show_other_hints` cho phép, màu mực
của code ở 60 % trên viên nền 7 %) và `paints` (mỗi mark theo `SyntaxTheme.style(root, scope)`, bỏ
scope mà theme không tô), chỉ cho câu trả lời của văn bản đang hiện. Nó nhớ cái đã vẽ theo từng file
(tối đa 16), khoá theo danh tính của entry, các cờ, scope gốc, màu mực và syntax theme, nên mọi khung
hình và mọi pane nhận cùng các instance và không có việc gì làm mỗi khung hình.

## Hệ quả

- Các công tắc inlay hint và màu ngữ nghĩa trên trang Settings giờ có hiệu lực, ngay lập tức.
- Đo bằng `StudioBench#decoratedEditorSteps` (3.000 dòng, 2.000 hint, 1.500 tên, cặp đã khởi động):
  một lần di chuyển caret tốn như nhau dù có hay không có chúng (khoảng 904 KB mỗi bước), hover cũng
  vậy; một ký tự gõ vào cấp phát thêm khoảng 1,2 MB (2,8 MB so với 1,6 MB), trong đó việc mang theo và
  vẽ lại của Studio khoảng 375 KB và 0,23 ms, phần còn lại là core bố trí các inlay mới.
- Inlay hint được hỏi cho các dòng quanh dòng trên cùng của editor, tối đa 320 dòng, nên một file rất
  dài chỉ tốn một câu trả lời cỡ cửa sổ mỗi lần nghỉ; cuộn xa thì hỏi lại (chỉ hint). Fold đang đóng
  không được tính: bên dưới một fold lớn đang đóng, editor hiện các dòng nằm ngoài cửa sổ cho đến lần
  hỏi sau. `StudioBench` trước và sau: các bước caret, gõ và hover trong file 3.000 dòng có trang trí
  cấp phát như nhau mỗi bước (913 KB, 2,82 MB, 39 KB).
- Luật: `DecorationsLawsTest` (hint và mark đã đặt được sắp xếp và nằm trong văn bản, mark trên một
  dòng; cái lần sửa giữ lại vẫn ở trên cùng các ký tự; văn bản không đổi giữ tất cả; cả hai công tắc
  tắt thì không hỏi gì; cửa sổ phủ phần editor hiện, nằm trong văn bản; entry cũ giữ câu trả lời và
  không hỏi gì), `DecorHandlerTest` (hỏi khi văn bản nghỉ, một request với các công tắc đang bật, câu
  trả lời cũ bị bỏ, server đang nạp được hỏi lại, lỗi giữ câu trả lời; file dài chỉ được hỏi quanh
  dòng trên cùng, cuộn trong các dòng đã hỏi không hỏi gì và cuộn qua chúng chỉ hỏi hint khi nghỉ,
  token được giữ; refresh của server làm hỏi lại), `DecorViewLawsTest`
  (công tắc tắt thì không vẽ gì, cùng entry cho cùng instance), và `StudioDecorTest` headless.
- Token nằm trên một chữ mà bộ tô cú pháp của file coi là keyword thì bị bỏ
  (`Languages.keywords`, `Decorations.placed` với danh sách đó): `var`, mà server Java tô như kiểu nó
  đại diện, giữ màu keyword dù câu trả lời của server đã tới dòng đó hay chưa, nên không còn đổi màu
  khi đang sửa một dòng.
