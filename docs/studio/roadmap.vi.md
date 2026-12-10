# Lotus Studio: chuyển Lotuspad sang

> Bản tiếng Anh: [roadmap.md](roadmap.md). Sửa bản này thì sửa cả bản kia trong cùng một commit.

Lotus Studio (ADR 0110) nhận từng tính năng của Lotuspad, theo thứ tự dưới đây. Mỗi bước ghi rõ các file của
`lotus-pad` được chép sang, và nếu có message từ bên ngoài đi vào thì ghi cả nguồn của nó (đi qua `Inbox` bằng CDI
event). Một bước chỉ xong khi có đủ: test cho handler, một test end to end `@QuarkusTest`, ảnh PNG đã xem, và danh
sách này đã được cập nhật.

Các thư viện con của `lotus-pad` (`syntax`, `text`, `markdown`, `lsp`, …) được chép sang ở bước đầu tiên cần đến
chúng, vào đúng tầng của code đó: phần đọc cú pháp và luật thuần vào `domain`, phần I/O vào `infrastructure`. Tạm thời
chưa tách chúng thành module dùng chung, vì `text` dùng `lsp`, còn `lsp` lại dùng `lotus.agent`; dùng chung một thư
viện là kéo theo cả agent.

## Đã xong

| Bước | Nội dung | Lấy từ `lotus-pad` |
|---|---|---|
| 1 | Select Color Theme: các look có sẵn, Follow system, file theme VS Code | `ThemePicker`, `Themes` |
| 2 | Panel thư mục: ⌘O, cây tự cập nhật theo đĩa, mở lại thư mục lần trước | `Tree` (thư mục thường), `FolderWatcher`, `Lotuspad.chooseFolder` |
| 3 | Editor: tab, sửa chữ, ⌘S, ⌘W hỏi trước khi mất phần chưa lưu, giữ nguyên kiểu xuống dòng | `Pad.Tab`, `Saves`, `Unsaved`, `files/Disk` (chỉ UTF-8) |
| 4 | Tô màu cú pháp: ngôn ngữ của tab suy ra từ tên file, màu lấy từ look đang dùng (có sẵn hoặc theme VS Code nhập vào), cặp ngoặc, chú thích và thụt lề; đổi theme thì các file đang mở đổi màu theo | `syntax/` (`Languages`, `LanguageCatalog`, đặt trong `domain.syntax`), `PadView.editor`, `EditorLook` (chỉ phần màu; phần cài đặt để bước 11) |
| 7 | Bảng phím có tổ hợp hai bước (⌘K ⌘T) và file `keymap` của người dùng, command palette ⇧⌘P | `commands/`, `PadCommands`, `UserKeys`, `Palette` |
| 8 | Go to File ⌘P: tìm file trong thư mục đang mở theo kiểu fuzzy, kết quả tốt nhất lên đầu, tô các chữ khớp, file mở gần đây đứng trước; danh sách file chỉ quét lại mỗi khi đĩa thay đổi (tối đa 20.000 file, bỏ qua thư mục build và file ẩn), gõ thêm chữ thì chỉ lọc tiếp trong kết quả trước | `QuickOpen`, `files/Globs`, `Disk.index`, `Search.files` |
| 5 | Thanh trạng thái (vị trí con trỏ, vùng chọn, ngôn ngữ, bảng mã, kiểu xuống dòng, thụt lề, thông báo); file mở ra ở đầu file; đọc file theo UTF-16 khi có dấu BOM, rồi UTF-8, không được thì Windows 1252, lưu lại đúng bảng mã đã đọc (từ chối và nêu tên ký tự khi có ký tự không mã hoá được); Reopen và Save with Encoding từ thanh trạng thái; ảnh mở trong tab riêng, phóng to thu nhỏ được | `StatusBar`, `Encodings`, `files/Disk` (`decode`, `encode`, đặt trong `domain.encoding`), `Pictures`, `PadView.picture` |
| 6 | File đang mở tự cập nhật theo đĩa: tab chưa sửa nhận nội dung mới, tab đang sửa hỏi Reload hay Keep Mine, file bị xoá thì tab giữ nguyên nội dung và lưu sẽ ghi lại file; watcher theo dõi cả thư mục của các file đang mở | `Pad` (phần nạp lại), `Unsaved` |
| 14 | Panel terminal dưới editor (`` ⌃` `` bật tắt, `` ⌃⇧` `` mở shell mới; nhiều tab, cuộn lại lịch sử, kéo để đổi cỡ), Run Task ⇧⌘R với script `package.json`, Maven, Gradle, make, Cargo, Go và Python của dự án, Run Tests, Rerun Last Task; task chạy với biến môi trường của login shell; output được phân tích ngoài UI thread, mỗi frame nhiều nhất một màn hình | `Terminals`, `Tasks`, `terminal/` (`lotus.process`) |
| 9 | Tìm và thay: thanh tìm trên file đang mở (⌘F, ⌥⌘F kèm ô thay; ⌘G và ⇧⌘G đi vòng trong file; phân biệt hoa thường, nguyên từ, biểu thức chính quy; chỗ khớp được tô và đếm; Replace và Replace All sửa ngay trong tab, hoàn tác được), và trang Search ở thanh bên (⇧⌘F): tìm trong các file của thư mục đang mở đúng như Go to File liệt kê, chạy ngoài UI thread khi ngừng gõ, có giới hạn số file, cỡ file và số kết quả, dừng khi câu tìm đổi; kết quả nhóm theo file, bấm vào thì mở đúng chỗ khớp; Replace All sửa tab đang mở trong bộ nhớ và ghi lại các file khác đúng bảng mã và kiểu xuống dòng của chúng | `FindBar`, `ProjectSearch`, `text/Search` | kết quả tìm |
| 10 | Menu của panel thư mục: New File, New Folder, Rename (tab của file bị đổi tên đi theo file), Move to Trash và Delete (cả hai đều hỏi trước; tab đang mở cho thấy file đã mất), Reveal in Finder, Copy Path và Copy Relative Path, cùng ⇧F2, ⌘K R và Reveal Active File in Project Panel; cây được đọc như một project: dòng của project kèm tên trong file build, module, thư mục nguồn, test và resources, gộp package, hình của từng file trong cây và trên tab, Collapse All và menu tuỳ chọn; External Libraries dưới project (module Go và Go SDK, package Node, crate Cargo, venv Python). Các jar Java lấy từ language server chờ bước 15, và file thư viện chưa bị khoá chỉ đọc | `Menus`, `Alerts`, `Tree`, `files/Builds`, `files/Libraries`, `files/Ecosystems`, `files/FileSymbols` |
| 11 | Trang Settings (⌘,; General, Editor, Panels, ô tìm; mỗi thiết lập có hiệu lực ngay và được lưu lại, kể cả tuỳ chọn của panel thư mục); khi lưu, đọc `.editorconfig`, định dạng khi bật Format on save (chưa có trình định dạng cho tới bước 15; `FormatText` chờ sẵn), cắt khoảng trắng cuối dòng và thêm dòng trống cuối theo thiết lập và `.editorconfig`, rồi lấy kiểu xuống dòng và bảng mã mà nó ghi; file vừa mở lấy kiểu thụt lề và xuống dòng của nó; tự lưu một giây sau khi ngừng gõ; hot exit: ⌘Q hay nút đóng giữ lại các file chưa lưu, hoặc hỏi trước khi không giữ, và lần mở sau mở lại chúng; khôi phục workspace theo từng thư mục: tab, tab đang xem, con trỏ, vị trí cuộn và các khối gập, thư mục đang mở, panel terminal và Search; cả hai file được ghi nguyên tử ngoài UI thread, và những gì đang gõ dở được ghi khi tắt. Các nút bật tắt của thanh tìm không được lưu, vì Lotuspad cũng không lưu chúng | `Settings*`, `Prefs`, `Saves`, `SaveFixes`, `files/EditorConfig`, `HotExit`, `Workspace` |
| 13 | Git: vạch ở lề theo từng lần sửa, chính xác lại khi ngừng gõ; màu trạng thái trong panel thư mục; trang Git trong sidebar cạnh Files và Search (thanh activity để chọn): danh sách thay đổi dạng list hoặc cây, có nhóm, stage và unstage cả file và, trong hộp diff, từng hunk; commit và amend; chuyển hoặc tạo nhánh; fetch, pull, push hoặc publish; lịch sử kèm file của từng commit; blame của dòng có con trỏ hiện sau chữ; Compare with HEAD. Trạng thái được đọc ngoài luồng UI khi mọi thứ đã yên, sau một thay đổi trên đĩa, một lần lưu hay một thay đổi trong thư mục git của repo (commit từ bên ngoài); tìm trong project bỏ qua file git ignore. Discard, stash, lịch sử file và permalink để sau | `Changes`, `GitPanel`, `GitTree`, `Blame`, `FileGit` (`shortId`, `date`; `lotus.git`) |
| 12 | Chia khung: Split Right ⌘\\ và Split Down ⌘K ↓, mỗi khung một dải tab, thanh chia kéo được, kéo tab để đổi thứ tự, sang khung khác hoặc vào mép một khung để chia nó, ⌘W ở một trong hai khung cùng hiện một file chỉ bỏ file khỏi khung đó, Close Pane, Focus Next và Previous Pane (⌘K ⌘→, ⌘K ⌘←), bấm vào một khung là chọn khung đó; thanh tìm, thanh báo file đổi trên đĩa và thanh trạng thái đi theo khung đang chọn; editor của mỗi khung giữ con trỏ, vị trí cuộn và undo khi chia; workspace lưu cả cách chia (file của nó là phiên bản 2, phiên bản 1 vẫn đọc được). Các bố cục có sẵn của Lotuspad (Two Columns, …) và dock dưới chưa chuyển sang | `Panes` |

## Tiếp theo, theo thứ tự

| Bước | Nội dung | Lấy từ `lotus-pad` | Từ bên ngoài |
|---|---|---|---|
| 15 | Language server | `lsp/`, `Code`, `Diagnostics`, `Problems`, `References*`, `Symbols`, `Outline`, `Servers` | diagnostics, tiến độ |
| 16 | Xem trước Markdown; extension và theme của chúng | `markdown/`, `MdPreview`, `Extensions` | |
| 17 | Agent: session, ô soạn tin, tool card, duyệt thao tác, review, setup, MCP | `Harness*`, `agent/`, `Chat`, `Review`, `SetupView`, `Mcp*`, … | luồng trả về của agent |
| 18 | Bộ cài cho macOS, Linux và Windows; `lotus-pad` được ngừng bằng một ADR riêng | `packaging/` | |
