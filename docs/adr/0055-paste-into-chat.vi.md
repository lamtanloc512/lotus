# 55. Dán file và hình vào khung chat

> Bản tiếng Anh cho agent: [0055-paste-into-chat.md](0055-paste-into-chat.md).

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận

## Quyết định

phím dán trong khung soạn tin nhận cả những thứ ngoài chữ trong clipboard, như các app của Claude: file copy từ Finder được nhắc tới như file thêm bằng "+" (`@path` trong thư mục, đường dẫn tuyệt đối nếu ở ngoài), và một hình (ảnh chụp màn hình, ảnh copy từ trang web) thành một file PNG được nhắc tới, nên nó tới model dưới dạng ảnh. Đây là tính năng chung của editor: `Node.Editor.onPasteFiles(files -> msg)` (`Assist.onPasteFiles`); chỉ editor có nó mới xin file (`Interaction.RequestPaste(files)`), và khi clipboard có file (`Interaction.Paste(text, files)`) nó nhận message thay cho chữ; không có file, hoặc ở editor khác, thì chữ được dán như mọi khi. Host desktop đọc chúng trên macOS (`lotus.desktop.Pasteboard`: `public.file-url` của các item trong pasteboard, URL tham chiếu file được phân giải; nếu không có thì lấy PNG, hoặc TIFF đổi bằng `sips`, đọc bằng chính `dataForType:` của AppKit vì clipboard của JWM chỉ đọc được chuỗi, ghi vào `$TMPDIR/lotus-paste/Pasted <giờ>.png`); trong test thì `Headless.clipboardFiles` thay cho nó. Lotuspad copy hình nằm ngoài thư mục vào `~/.lotuspad/pasted` (`Harness.kept`; tên đã có thì thêm số), vì file tạm không tồn tại lâu; `lotus.agent.Attachments.picture` cho phép một hình tới model từ thư mục hoặc từ đó, và mọi backend (AgentScope, Codex) đều dùng nó, nên mention đi ra ngoài cả hai vẫn không gửi gì. Luật và ví dụ: `AttachmentsLawsTest` (hình chỉ đi từ dự án hoặc từ chỗ hình đã dán), `PasteFilesTest` (file tới chương trình và không dán chữ; không có file thì dán chữ; editor không nhận file thì dán chữ), `HarnessTest` (file dán được nhắc tới; hình từ ngoài được giữ lại).

Terminal cũng nhận (2026-12-05): phím paste trong terminal (một `Node.Grid`) cũng xin các file trên clipboard, và file đã copy hoặc ảnh (ghi ra một file riêng) đến dưới dạng đường dẫn, mỗi đường dẫn có dấu cách và ký tự đặc biệt của shell được thoát bằng dấu gạch chéo ngược, cách nhau một dấu cách (`Interaction.shellWords`), để agent dòng lệnh trong terminal đọc được ảnh chụp màn hình. Test: `GridTest.filesOrAPicturePastedIntoTheGridArriveAsTheirPathsAsAShellReadsThem`.
