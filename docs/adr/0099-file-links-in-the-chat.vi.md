# 99. Link tới file trong chat

> Bản tiếng Anh dành cho agent: [0099-file-links-in-the-chat.md](0099-file-links-in-the-chat.md). Sửa bản này thì sửa cả bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** File hoặc folder mà agent nhắc tới trong câu trả lời không phải lúc nào cũng mở được. Đường dẫn tương đối được tính từ thư mục của session, mà đó chưa chắc là thư mục agent định nói tới. Đường dẫn viết trong văn bản thường chỉ là chữ. Đường dẫn tuyệt đối trong code span chỉ mở được khi giữ phím ⌘. Bấm vào một link không trỏ tới đâu cả thì không có gì xảy ra.

## Quyết định

- **Agent viết đường dẫn tuyệt đối.** Bất kể cài đặt generative UI đang bật hay tắt, mọi backend đều được dặn: khi nhắc tới một file hoặc folder thì viết thành link Markdown trỏ tới đường dẫn tuyệt đối của nó; số dòng viết `:N`, folder kết thúc bằng `/`, target có dấu cách thì bọc trong `<…>` (`UiBlocks.REFERENCES`). Lời dặn này được đưa vào `--append-system-prompt` của Claude Code, vào developer instructions của Codex (cả dòng lệnh lẫn app server), và vào prompt riêng của Lotuspad. Khi cài đặt generative UI bật, lời dặn về a2ui đi ngay sau (`UiBlocks.instructions`). Màn hình context hiện lời dặn này với tên "File links".
- **Người đọc thấy đường dẫn ngắn.** `PathLinks` biến đổi các block của câu trả lời trước khi vẽ:
  - Nhãn link là đường dẫn tuyệt đối thì được rút gọn.
  - Code span chứa trọn một đường dẫn nằm trong thư mục session, nằm dưới home, hoặc bắt đầu bằng `~/` thì thành link.
  - Đường dẫn trong văn bản thường bắt đầu bằng một trong các dạng trên cũng thành link. Nó kết thúc ở dấu cách, dấu nháy, hoặc dấu ngoặc đóng mà chính nó không mở, nên `app/(marketing)/page.tsx` và `app/[slug]/page.tsx` vẫn nguyên vẹn khi nằm trong `( … )`.
  - Cách rút gọn: nằm trong thư mục session thì hiện phần đường dẫn bên trong thư mục đó; nằm dưới home thì hiện `~/…`; còn lại giữ nguyên. Phần số dòng và dấu `/` cuối của folder được giữ.
  - Target của link luôn là đường dẫn như agent đã viết, nên bấm thường hay bấm kèm ⌘ đều mở được.
  - Việc biến đổi chạy trong memo theo từng block (`HarnessView.BLOCKS`, khoá theo thư mục session), nên chi phí không tăng theo độ dài câu trả lời.
- **Bấm vào thì tìm ra file, hoặc nói rõ vì sao không.** Bấm thường trong view Agent và bấm kèm ⌘ đi cùng một đường: hỏi đĩa trước xem chỗ đó là gì (`Harness.chatPlace`), và chỉ file thường mới được mở, bên cạnh cuộc trò chuyện khi bấm thường, trong editor khi bấm kèm ⌘.
  - Link tới một khoảng dòng mở ở dòng đầu tiên: `:12-20` và `#L12-L20` (`Harness.LINE_END`).
  - Tên file trần kèm dòng hoặc khoảng dòng (`Harness.java:12-20`) được tìm trong index của project, như tên file trần.
  - Các cụm `%XX` trong target được đọc thành UTF-8 (`My%20Notes.md` là `My Notes.md`), và địa chỉ `file:` không để số dòng dính vào tên file (`file:///a.java:12` mở `a.java` ở dòng 12).
  - Khi session làm việc trong thư mục riêng (một worktree) và đường dẫn không có ở đó, Lotuspad tìm tiếp ở vị trí tương ứng trong project (`Harness.places`).
  - Không tìm thấy thì một toast báo "Nothing at <tên>" kèm đường dẫn đầy đủ.
- **Folder.** Folder nằm trong project thì hiện ra ở panel folder, đã mở sẵn. Folder nằm ngoài project thì được chỉ ra trong trình quản lý file của hệ thống (`Menus.Reveal`: `open -R`, `explorer /select,`, `xdg-open` folder đó). Nó không bao giờ được mở bằng ứng dụng mặc định, vì như thế sẽ chạy một bundle `.app`.

Các luật (`PathLinksLawsTest`):
- Block không nhắc tới đường dẫn nào thì giữ nguyên.
- Biến đổi hai lần cho kết quả giống biến đổi một lần.
- Mọi link được tạo ra, qua `Harness.chatLink`, đều trỏ tới đúng đường dẫn đã viết.
- Chữ hiển thị là chữ agent đã viết, với mỗi đường dẫn được rút gọn.

`ChatLawsTest` kiểm tra khoảng dòng, tên file trần kèm khoảng dòng, target mã hoá phần trăm, địa chỉ `file:` kèm dòng, và trường hợp tìm tiếp trong project. Các test headless trong `FilePreviewTest` kiểm tra rằng:
- đường dẫn tuyệt đối trong câu trả lời hiện ngắn và bấm vào thì mở được;
- link tới chỗ không có gì thì có thông báo, khi bấm thường lẫn bấm kèm ⌘;
- bấm thường vào một folder không mở tab xem trước nào: folder trong project mở ra ở panel folder;
- folder ngoài project, kể cả một bundle `.app`, được chỉ ra trong trình quản lý file và không bao giờ bị chạy.

## Hệ quả

- Câu trả lời cũ, và agent không làm theo lời dặn, vẫn chạy như trước: đường dẫn tương đối được tính từ thư mục session, còn tên file trơn được tìm qua index.
- Code span chứa đường dẫn tuyệt đối nằm ngoài thư mục session và ngoài home (ví dụ `/etc/hosts`) không thành link, nhưng vẫn mở được khi giữ ⌘.
- Folder là một project khác đang mở trong Lotuspad (không phải project hiện tại) thì được chỉ ra trong trình quản lý file.
