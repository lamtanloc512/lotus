# 63. Thanh công cụ của editor

> Bản đọc tiếng Việt của [0063-editor-toolbar.md](0063-editor-toolbar.md). Sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Một editor chỉ hiện text của nó dưới dải tab. Tệp nằm ở đâu trong project, caret đang ở symbol nào, và các công tắc của editor (inlay hints, minimap, blame) chỉ tới được qua hộp thoại Settings, palette hoặc trang outline.

## Quyết định

Mỗi editor, dù pane có focus hay không, có một thanh phía trên text (`Toolbar`), cùng màu trang của editor, gồm hai phần như Zed:

- **Breadcrumb.** Tên thư mục project và đường dẫn của tệp trong đó (`Toolbar.place`; tệp ngoài project hiện cả đường dẫn), bị cắt ở đầu khi thanh hẹp, rồi tới các symbol chứa caret, từ ngoài vào trong, mỗi symbol theo màu loại của nó (`Outline.path`: symbol mà `Outline.current` chọn và các symbol chứa nó). Bấm vào sẽ mở Go to Symbol in File; chuột phải sẽ chép đường dẫn tương đối. Outline là cái mà trang outline đọc: `Outline.follow` giờ hỏi server khi trang hoặc breadcrumb đang hiện, và chỉ khi đó.
- **Quick action.** Open Preview to the Side, cho tệp Markdown (`MdPreview.Open`; thanh tiêu đề không còn nút này), Find (sáng khi thanh tìm đang mở, bấm lần hai thì đóng), Inline Assist (cho tệp có trên đĩa), menu **Selection** (`Menus.Selection`) và **Editor Controls** (`Menus.Controls`). Menu Selection liệt kê các lệnh đã đăng ký theo nhóm của Zed: Select All, Select Next Occurrence, Select All Occurrences, Select Line, Add Cursor Above và Below; Add to Agent Thread; Go to Symbol, Go to Line/Column; Next và Previous Problem; Next và Previous Hunk; Move Line Up và Down, Duplicate Selection. Mỗi dòng được dựng từ registry (`Menus.registered`): message của lệnh `Send`, bị tắt khi nó không gửi gì ở trạng thái này, hoặc phím của lệnh `Press` được bấm cho editor đang focus, vì bấm nút không làm mất focus; phím tắt như `PadCommands.keyLabel` viết. Editor Controls liệt kê các cài đặt, mỗi cái có dấu tích khi bật, bấm vào thì đặt ngược lại qua `Settings.Set`, nên menu, trang Settings và `settings.json` luôn khớp nhau: Inlay Hints, Semantic Highlights, Minimap, Edit Predictions; Diagnostics (tắt hoặc tất cả) và Inline Diagnostics (bị tắt khi diagnostics tắt); Line Numbers, Selection Menu, Auto Signature Help; Inline Git Blame.

Các dòng của Zed cho những gì Lotuspad chưa có (Expand và Shrink Selection, Code Lens, Column Git Blame, Diff Against Default Branch, chế độ Vim và Helix) bị bỏ ra thay vì hiện ở trạng thái tắt: chưa có cài đặt hay lệnh nào đứng sau chúng.

Ba cài đặt dùng key của Zed, trong nhóm Toolbar của trang Editor, mặc định đều bật: `toolbar.breadcrumbs`, `toolbar.quick_actions`, `toolbar.selections_menu`. Khi tắt cả hai phần, thanh là một hàng rỗng, nên editor bên dưới giữ nguyên vị trí trong cây, caret và focus. Pane không có focus gửi những gì thanh của nó gửi qua `Panes.In`, nên một lần bấm sẽ focus pane đó trước.

Luật trong `OutlineLawsTest` (đường đi của caret kết thúc ở symbol của nó, bắt đầu từ cấp trên cùng, đi xuống từng cấp một và giữ thứ tự của outline); headless trong `ToolbarTest`; ảnh từ `OutlineShots`.

Các đoạn bấm được (2026-12-08): breadcrumbs giờ là các đoạn bấm riêng từng cái, thư mục liệt kê các mục của nó, tên file hoặc một symbol liệt kê các symbol của file; xem [0094](0094-clickable-breadcrumbs.vi.md).
