# 56. File đính kèm trong khung soạn tin

> Bản tiếng Anh cho agent: [0056-composer-attachments.md](0056-composer-attachments.md).

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận

## Quyết định

các mention `@file` trong draft được vẽ thành chip phía trên chữ của khung soạn tin (`HarnessView.attached`): hình thì
hiện thumbnail của chính nó, file khác hiện glyph và tên, mention có dòng thì đọc là `A.java:3-4`. Khi chip hiện
thumbnail, khung soạn tin ẩn đường dẫn ảnh khỏi ô nhập và giữ đường dẫn trong yêu cầu gửi cho agent. Việc sửa nội
dung tin nhắn vẫn giữ ảnh đính kèm. Nhấn chip thì mở file (`Harness.OpenFile`: panel ở Agent view, tab ở
editor); nút X bỏ mention, cùng dấu cách nó thêm, ra khỏi draft (`Mentions.without`). Mention được đọc thuần
(`Mentions.of`: `@` đứng đầu draft hoặc sau một khoảng trắng, đường dẫn trần tới khoảng trắng đầu tiên hoặc có ngoặc
kép, `:12-20` hay `#L12` cho các dòng, không bao giờ chồng nhau), và chip chỉ vẽ cho mention trỏ tới file có thật. Hình
được đọc qua một `Memo` khoá theo file (`HarnessView.PICTURES`), vì khung soạn tin được vẽ mỗi frame và hình đã dán
không đổi dưới nó; cùng một instance `Image` tới view, đó là thứ cho renderer giải mã nó một lần. Luật và ví dụ:
`MentionsTest` (mention theo thứ tự và không chồng nhau; thứ mà phím dán ghi ra đọc lại đúng; bỏ một cái thì tìm thấy
những cái còn lại đúng chỗ) và `ComposerAttachmentsTest` (hình đã dán hiện thumbnail, file hiện tên, bỏ mention thì mất
chip).

### Gợi ý thứ để mention (2026-12-05)

Gõ `@` thì một popup trên khung soạn tin, rộng bằng khung, gợi ý file và thư mục của dự án: tối đa mười mục, mỗi mục có
biểu tượng như panel thư mục hiện, tên với phần khớp được tô (thư mục có thêm `/`) và thư mục chứa nó in mờ. Thứ đang gõ
được đọc thuần tại con trỏ (`Mentions.typing`: một `@` ở đầu draft hoặc sau khoảng trắng, rồi không có khoảng trắng tới
con trỏ, hoặc `@"` và không có ngoặc kép hay xuống dòng); khung soạn tin báo con trỏ về (`Harness.Caret`). File lấy từ
index của dự án (`Workbench.index`), không bao giờ từ đĩa. `Suggestions.find` giữ các đường dẫn chứa các ký tự của câu
hỏi theo thứ tự, như Go to File. Nó xếp trước đường dẫn bắt đầu bằng câu hỏi, rồi tên bắt đầu bằng nó, chứa nó hay có
các ký tự của nó theo thứ tự, rồi đường dẫn ngắn hơn. Nó duyệt tối đa gấp đôi giới hạn của index và giữ mười mục tốt
nhất trong một mảng nhỏ đã sắp. Dự án hơn 5.000 file được so khớp trên một virtual thread (`Harness.Suggested`), và câu
trả lời cho câu hỏi cũ bị bỏ. Khi chưa gõ gì, các file đang mở trong tab đứng đầu. Kết quả nằm trong state
(`Suggestions.State`), nên view chỉ đọc. File đã gõ đủ thì không gợi ý lại, nên Enter gửi đi.

↑ và ↓ chọn, đi vòng; Enter hoặc Tab lấy; Escape đóng popup, giữ nguyên draft, cho tới khi con trỏ rời chỗ đang gõ;
nhấn một dòng thì lấy dòng đó, và hover làm nó sáng lên. Khi popup hiện, khung soạn tin giữ các phím đó, nên Enter không
gửi và mũi tên không đi qua lịch sử. Lấy một file thì `@path ` thay cho thứ đã gõ (`Mentions.take`, có ngoặc kép như
`Harness.mention` làm với đường dẫn có dấu cách), nên nó thành chip; con trỏ đứng sau nó (`Editor.select`, một lần mỗi
lần lấy). Lấy một thư mục thì ghi `@folder/` và để popup mở với những gì bên trong. Các lệnh `/` dùng cùng popup và
phím: lệnh gõ đủ tên đứng đầu, Tab ghi nó kèm dấu cách để thêm tham số, Enter chạy nó.

Luật và ví dụ: `MentionTypingLawsTest` (thứ đang gõ bắt đầu bằng `@` và không chứa khoảng trắng trừ khi có ngoặc kép;
lấy file để lại đúng mention của đường dẫn đó và phần draft xung quanh như cũ; lấy thư mục thì hỏi tiếp những gì bên
trong), `SuggestionsTest` (mọi mục đều khớp, không quá số được hỏi, file đang mở đứng đầu, câu trả lời cũ bị bỏ, đọc lại
cho cùng state) và `MentionPopupTest` (các phím, cú nhấn, thư mục, ngoặc kép, và Enter không gửi khi popup đang hiện).
`LongBench frames`, hai lượt chạy cho mỗi phiên bản trên macOS Apple Silicon (trung vị): ở 500 mục, view 1,55 và 1,54
→ 1,36 và 1,45 ms, layout 0,41 và 0,37 → 0,27 và 0,32 ms; ở 2.000 mục, view 1,74 và 1,60 → 1,91 và 1,47 ms, layout 0,36
và 0,36 → 0,48 và 0,43 ms (237 → 242 KB mỗi lần gọi). Update giữ ở 0,05 tới 0,06 ms. Phiên bản mới đặt thêm một box
(357 và 361): cột chứa popup và khung soạn tin.

### Mention của file nằm đúng chỗ đã viết (2026-12-08)

Mention của file từng là chip phía trên chữ và vẫn nằm trong chữ dạng `@path`, nên hiện hai lần; đưa nó lên trên còn
làm gãy câu chứa nó và đảo thứ tự các mention. Giờ chỉ hình mới là chip phía trên chữ (đường dẫn vẫn ẩn như trước).
Mention của file nằm đúng chỗ đã viết và được vẽ thành chip ngay trong chữ: khung soạn tin phủ một paint lên nó
(`Paints`, màu primary trên nền nhạt của chính màu đó), và editor vẽ paint nào có nền thành một pill sau chữ, như vẽ
pill của inlay (`Editors`, `pills` của `Interaction.EditorView`). Mention không dẫn tới file nào là chữ thường. Trong
bubble của yêu cầu đã gửi, mention cũng nằm tại chỗ, vẽ thành link mở file (`HarnessView.words`, đoạn giữa hai dấu
backtick là một mention, qua `MarkdownView.flow`). Test: `InlayEditorTest.aPaintWithABackgroundHasAPillBehindItsTextAndOneWithoutHasNone`,
`ComposerAttachmentsTest` (hình ở trên và file trong chữ, mention theo thứ tự đã viết, mention không có file thì không
thành chip, bubble giữ mention tại chỗ), `MentionPopupTest.aPathWithSpacesIsQuotedAndShowsAsAChip`.
