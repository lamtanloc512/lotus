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
| 10 | Menu của panel thư mục: New File, New Folder, Rename (tab của file bị đổi tên đi theo file), Move to Trash và Delete (cả hai đều hỏi trước; tab đang mở cho thấy file đã mất), Reveal in Finder, Copy Path và Copy Relative Path, cùng ⇧F2, ⌘K R và Reveal Active File in Project Panel; cây được đọc như một project: dòng của project kèm tên trong file build, module, thư mục nguồn, test và resources, gộp package, hình của từng file trong cây và trên tab, Collapse All và menu tuỳ chọn; External Libraries dưới project (module Go và Go SDK, package Node, crate Cargo, venv Python). Các jar Java lấy từ language server và việc khoá chỉ đọc file thư viện đến cùng bước 15 | `Menus`, `Alerts`, `Tree`, `files/Builds`, `files/Libraries`, `files/Ecosystems`, `files/FileSymbols` |
| 11 | Trang Settings (⌘,; General, Editor, Panels, ô tìm; mỗi thiết lập có hiệu lực ngay và được lưu lại, kể cả tuỳ chọn của panel thư mục); khi lưu, đọc `.editorconfig`, định dạng khi bật Format on save (chưa có trình định dạng cho tới bước 15; `FormatText` chờ sẵn), cắt khoảng trắng cuối dòng và thêm dòng trống cuối theo thiết lập và `.editorconfig`, rồi lấy kiểu xuống dòng và bảng mã mà nó ghi; file vừa mở lấy kiểu thụt lề và xuống dòng của nó; tự lưu một giây sau khi ngừng gõ; hot exit: ⌘Q hay nút đóng giữ lại các file chưa lưu, hoặc hỏi trước khi không giữ, và lần mở sau mở lại chúng; khôi phục workspace theo từng thư mục: tab, tab đang xem, con trỏ, vị trí cuộn và các khối gập, thư mục đang mở, panel terminal và Search; cả hai file được ghi nguyên tử ngoài UI thread, và những gì đang gõ dở được ghi khi tắt. Các nút bật tắt của thanh tìm không được lưu, vì Lotuspad cũng không lưu chúng | `Settings*`, `Prefs`, `Saves`, `SaveFixes`, `files/EditorConfig`, `HotExit`, `Workspace` |
| 13 | Git: vạch ở lề theo từng lần sửa, chính xác lại khi ngừng gõ; màu trạng thái trong panel thư mục; trang Git trong sidebar cạnh Files và Search (thanh activity để chọn): danh sách thay đổi dạng list hoặc cây, có nhóm, stage và unstage cả file và, trong hộp diff, từng hunk; commit và amend; chuyển hoặc tạo nhánh; fetch, pull, push hoặc publish; lịch sử kèm file của từng commit; blame của dòng có con trỏ hiện sau chữ; Compare with HEAD. Trạng thái được đọc ngoài luồng UI khi mọi thứ đã yên, sau một thay đổi trên đĩa, một lần lưu hay một thay đổi trong thư mục git của repo (commit từ bên ngoài); tìm trong project bỏ qua file git ignore. Discard, stash, lịch sử file và permalink để sau | `Changes`, `GitPanel`, `GitTree`, `Blame`, `FileGit` (`shortId`, `date`; `lotus.git`) |
| 12 | Chia khung: Split Right ⌘\\ và Split Down ⌘K ↓, mỗi khung một dải tab, thanh chia kéo được, kéo tab để đổi thứ tự, sang khung khác hoặc vào mép một khung để chia nó, ⌘W ở một trong hai khung cùng hiện một file chỉ bỏ file khỏi khung đó, Close Pane, Focus Next và Previous Pane (⌘K ⌘→, ⌘K ⌘←), bấm vào một khung là chọn khung đó; thanh tìm, thanh báo file đổi trên đĩa và thanh trạng thái đi theo khung đang chọn; editor của mỗi khung giữ con trỏ, vị trí cuộn và undo khi chia; workspace lưu cả cách chia (file của nó là phiên bản 2, phiên bản 1 vẫn đọc được). Các bố cục có sẵn của Lotuspad (Two Columns, …) và dock dưới chưa chuyển sang | `Panes` |
| 15 | Language server: các file đang mở được báo cho server của chúng (mở, sửa, lưu, đóng), server được thiết lập bằng `servers.json` như Lotuspad, một ngôn ngữ chưa cài server nào thì được báo một lần, Restart Language Servers; lỗi được gạch chân, đếm trên thanh trạng thái kèm lời báo của dòng có con trỏ, F8 và ⇧F8; gợi ý hoàn thành khi gõ hoặc khi bấm ⌃Space, lọc theo chữ đã gõ, bổ sung chi tiết khi chọn, kèm tài liệu của mục đang chọn; thẻ hover đọc dạng Markdown, giữ nguyên khi con trỏ chuột còn trên chữ hoặc trên thẻ; Go to Definition, Declaration, Type Definition, Implementation (F12 và các phím cùng họ) và ⌘-click, tên được gạch chân khi giữ phím, Find References, nhiều chỗ tìm được hiện thành danh sách ở con trỏ, Go Back và Forward; đổi tên (F2) và code action (⌘.), một sửa đổi trên nhiều file được áp vào bộ nhớ cho file đang mở và ghi xuống đĩa cho các file khác; Go to Symbol trong file (⇧⌘O) và trong dự án (⌘T); Format Document (⇧⌘I) và định dạng khi lưu. Các server Studio tự tải về: mở một file Java, Scala hay Kotlin khi chưa cài server nào thì Studio tự tải một server vào `~/.lotus-studio/servers` (JDT LS, Metals, kotlin-lsp; cùng nguồn tải, cùng cách kiểm checksum, mỗi phiên bản một thư mục và chạy bằng Java riêng như Lotuspad), một thông báo ghim và thanh trạng thái cho biết đã tải tới đâu, các file đang chờ được giao cho server khi nó sẵn sàng, một bản cập nhật thì khởi động lại các server; rust-analyzer và clangd có nút Install, ngôn ngữ khác thì kèm dòng lệnh cài, chạy trong một tab terminal, và một lệnh chạy xong thành công thì tìm lại các server; thông báo ở góc cửa sổ (`Toasts`) thay cho dòng notice trên thanh trạng thái, server gặp trục trặc được nêu tên trên thanh trạng thái kèm menu của các server; trang Language servers (Settings › Languages & Tools: cài, cập nhật, gỡ, chọn server tự quản hay server trên PATH, chép dòng lệnh cài, bật tắt cài tự động; Language Servers… trong bảng lệnh); `servers.json` của một dự án mà chạy một chương trình thì phải hỏi trước (Trust, Not now), câu trả lời lưu trong `~/.lotus-studio/trusted.json`. Phần còn lại của bước này: các tab kết quả trong vùng editor cho tham chiếu, lời gọi, các chỗ tìm được và lỗi, gom theo file kèm trích đoạn, có ô lọc, gập mở và ghim; bấm vào số lỗi trên thanh trạng thái thì mở tab Problems, tab này đi theo báo cáo của server; Show Usages và một danh sách ngắn các định nghĩa hiện thành popup ở con trỏ; lời gọi đến và lời gọi đi; signature help khi gõ `(` và `,` hoặc khi gọi tay (Show Signature); các chỗ khác dùng cùng ký hiệu ở con trỏ được tô khi con trỏ dừng lại; Format Selection cho các dòng bị chạm tới; ⌘-click lên một đường dẫn import (Go, TS/JS, Python, các ngôn ngữ JVM, Rust, C/C++, C#, Swift và nhiều ngôn ngữ khác) thì gạch chân cả đường dẫn và đi tới định nghĩa của nó hoặc tới document link của server; Open Language Server Settings (file `servers.json` của dự án, tạo từ mẫu nếu chưa có); External Libraries của một dự án Java (ADR 0100): mã nguồn của JDK khi server Java đã sẵn sàng, và các jar trong class path của nó, xếp vào Maven, Gradle hoặc Jars, mỗi jar mở như một thư mục chỉ đọc của jar mã nguồn nếu có (mở tối đa 32 archive cùng lúc), một kiểu trong đó mở qua mã nguồn server đưa, file khác thì mở bản sao được giữ lại; file thư viện chỉ đọc, bấm Save thì được báo như vậy; Copy Diagnostics trong bảng lệnh. Sau đó: Open Log trong menu các server, Reveal Package (⌘-click lên dòng `package` hoặc `import` của Java mở thư mục của package, của project hoặc trong mã nguồn JDK), inlay hint và màu ngữ nghĩa (ADR 0139) | `lsp/` (trong `domain.lsp` và `infrastructure.lsp`), `Code`, `StatusBar`, `Symbols`, `References`, `ReferencesView`, `Problems`, `ImportPaths`, `markdown/`, `MarkdownView`, `Servers`, `Toasts`, `Trusting`, `files/Archives`, `lsp/Classpaths`, `Diagnostics` |
| 16 | Xem trước Markdown cạnh editor (⌘K V, Open và Close Markdown Preview): chữ của file đang xem đúng như đang sửa, chỉ đọc lại khi nó đổi (ghi nhớ theo danh tính của chữ, khối nào không đổi giữ nguyên node); khối code tô màu theo ngôn ngữ; link web mở trong trình duyệt, link tương đối mở file của nó. Extension: cài từ `.vsix`, `.lotusext` hay một thư mục, hoặc một colour theme từ Open VSX (tìm ngay khi gõ, so với SHA-256 của registry, tối đa 64 MB); gói được giải nén vào một thư mục mới mà không mục nào được thoát ra (zip slip), có giới hạn số byte và số mục; theme đã cài có mặt trong Select Color Theme với xem trước trực tiếp, mở ra ngay sau khi cài; Show Installed Extensions để gỡ. Sơ đồ Mermaid hiện dưới dạng code; trang chi tiết của một extension trên registry và xem trước theme trước khi cài để sau | `markdown/` (không có Mermaid), `MdPreview`, `MarkdownView`, `Extensions`, `Gallery`, `look/ExtensionManifest`, `look/ExtensionIndex`, `look/Semver` |
| 11b | Những gì trang Settings hứa: `.lotuspad/settings.json` của dự án được đọc đè lên settings của người dùng (chỉ các mục giữ theo dự án: việc đóng và tùy chọn của panel thư mục; các lớp là một monoid, lớp của dự án nằm trên), theo dõi thay đổi trên đĩa, trang ghi chú mục nào do dự án đặt, nút Project tạo rồi mở file đó; New File (⌘N, nút + trên thanh tiêu đề) tạo một tài liệu chưa đặt tên, ⌘S lưu nó qua thanh Save As (⇧⌘S cho mọi tab văn bản), ⌘W hỏi trước khi mất, autosave bỏ qua, thoát app thì giữ lại; các shell của panel terminal chạy lại trong thư mục cũ ở lần mở sau (file workspace là phiên bản 3, bản 1 và 2 vẫn đọc được). Các mục settings của dự án chạy chương trình và việc hỏi tin cậy chúng đợi đến khi có mục như vậy | `SettingsFile` (dự án), `Options`, `Pad` (`NewDoc`, `SaveAs*`), `HotExit`, `Workspace` (shell) |
| 7b | Bảng lệnh liệt kê các lệnh của Lotuspad ở chế độ Editor theo đúng thứ tự, tên, nhóm và phím của nó (bài kiểm tra parity so sánh từng điểm ảnh): Reopen và Save with Encoding, Open in Terminal (terminal của hệ thống ở thư mục của file), Open Settings File, Open Project Settings và file của nó, Open Default Settings, Open Keymap Settings, Select Theme, In Selection, Next và Previous Tab, Show Tab 1–9 và Show Last Tab, Focus Pane 1–9, Stage và Unstage All Changes, New Branch. Để sau: dock dưới (Move Tab to Bottom Panel và chiều ngược lại), terminal trong vùng editor (New Terminal in Editor Area, Move Terminal to Editor Area và chiều ngược lại), Markdown Preview ngay trong pane (Show Usages, Problems, bảng References, call hierarchy, Show Signature, Format Selection, Language Servers và file thiết lập của chúng, cùng Copy Diagnostics, đã đến cùng bước 15) | `PadCommands`, `Menus` (`OpenTerminal`) |
| 7c | Các lệnh editor, tab, terminal và git của Lotuspad, giữ nguyên id, tên, phím và thứ tự trong bảng lệnh: Go to Line (một thanh nhập, và bấm vào vị trí con trỏ trên thanh trạng thái; có cảnh parity riêng), Toggle Word Wrap, Toggle Minimap, Zoom In, Out và Reset (khi đang xem ảnh thì phóng to ảnh) và Toggle Line Blame, tất cả là thiết lập (`soft_wrap`, `minimap.show`, `buffer_font_size`, `git.inline_blame.enabled`), Copy and Trim, Use Tab's Theme for Syntax Colours; menu chuột phải của editor và Open Context Menu at the Caret, menu chuột phải của tab; Close Other, Left, Right, Saved và All Tabs, lần lượt hỏi từng tab còn sửa chưa lưu; menu Editor Layout trên thanh tiêu đề với Split Right và Down, Single Pane, Two và Three Columns, Two Rows; Clear Terminal, Close Panel, Show Outline (trang Outline ở thanh bên, nút Outline trên thanh hoạt động mở nó); Open Key Map và Open Default Key Bindings mở trong tab, Open Log mở `studio.log`, file log mà container ghi trong thư mục của Lotus Studio, và Copy Diagnostics ghi kèm đường dẫn của nó; Go to Next và Previous Change; xem một thay đổi ngay trong dòng từ vạch ở gutter hoặc tại con trỏ, Expand và Collapse All, Stage Change và Restore Change (làm ngay, một lần undo là lấy lại); Copy Permalink to Line, View File History (danh sách phía trên editor, thay đổi của một commit hiện trong hộp thoại diff), Show Commit for Line; menu chuột phải trên trang Git cho một file, một thư mục và dòng gom mọi thay đổi; nút Discard File và Discard từng hunk trong hộp thoại diff, có hỏi trước | `PadCommands`, `Menus` (`Text`, `Tab`, `Layout`, `GitFile`, `GitFolder`, `GitBulk`), `text/` (`GoToLine`, `CopyTrim`, `SelectedLines`), `Outline`, `UserKeys`, `Diagnostics`, `Hops`, `Hunks`, `FileGit`, `Blame`, `GitPanel` |
| 11c | Trang Settings đầy đủ, trừ AI, Agent và Skills & MCP (bước 17): mọi thiết lập trong các mục của Lotuspad, cùng khoá, lời, nhóm, kiểu điều khiển và mặc định, lưu cùng dạng `settings.json` (danh sách ghi thành mảng JSON), file của project đặt được những thiết lập Lotuspad cho đặt theo project; ô nhập có bản nháp, Return mới đặt, nút tăng giảm, menu cho nhiều lựa chọn (ADR 0129), ô font gợi ý các font đã cài. Appearance: các theme (Theo hệ thống, các look có sẵn, theme đã cài) kèm hình xem trước, Import VS Code theme, các extension kèm Remove (hỏi trước), Install Extension, Install from Folder và ô tìm trên Open VSX có Install và Update; font và cỡ chữ giao diện. Keymap: file key map, Open Keymap File, Default Key Bindings và mọi lệnh cùng phím. Có hiệu lực ngay: font, độ đậm và chiều cao dòng của code, mọi tuỳ chọn editor (con trỏ, tô sáng, khoảng trắng, đường gióng, ngắt dòng, lề số dòng, cuộn, gõ phím, zoom bằng bánh xe, tô màu ngoặc), thụt lề của file mới, tự đóng ngoặc, số dòng, đường gióng thụt lề, danh sách Markdown; scrollback, Option làm Meta, OSC 52, font, con trỏ và độ tương phản của terminal; các mục trên thanh trạng thái; mặc định của tìm kiếm, smart case, tìm vòng và tìm khi gõ; lời commit, ngày, khoảng cách và cột của blame, tắt git, màu git và vạch diff; thanh công cụ của editor; gợi ý khi gõ, chữ ký hàm, thẻ hover, các lỗi được hiện và lỗi ở cuối dòng. Mỗi mục có một cảnh parity, sáng và tối, cho tới khi trang có thiết kế riêng của Studio (ADR 0129). Cũng có hiệu lực: các tuỳ chọn hiển thị của bảng thư mục, tab và tab xem trước, số tab tối đa, độ mờ và viền của pane, shell, thư mục, biến môi trường, venv, chuột, chuông, vùng chọn, sao chép và tuỳ chọn bảng của terminal, tự fetch và khoảng cách giữa các lần, độ trễ blame, nút Stage và Restore, nút chạy (nút play ở điểm vào của chương trình và ở từng test, `Runnables`; bấm vào thì Studio dò lệnh từ bản build quanh file rồi chạy trong một tab terminal, giữ làm tác vụ gần nhất), thụt lề và đường dẫn hướng của outline, file bị loại trừ, file bị bỏ qua trong tìm kiếm dự án, tìm kiếm lấy chữ ở con trỏ, kiểu xuống dòng của file mới và kiểu bắt buộc khi lưu, tô sáng chữ đang chọn, mở Markdown kèm bản xem trước (bên cạnh trình soạn thảo, như bản xem trước của Studio), lịch sử lệnh, định dạng chỉ báo dòng. Có một cảnh parity cho nút chạy. Inlay hint và màu ngữ nghĩa được áp dụng từ ADR 0139 | `SettingsCatalog`, `EditorSettings`, `TerminalSettings`, `WorkbenchSettings`, `GitAiSettings` (Version Control), `Options`, `SettingsView`, `Settings` (theme, extension, tìm kiếm), `EditorLook`, `syntax/Rainbow`, `Workbench`, `Blame`, `Terminals`, `Code`, `Toolbar`, `Runnables`, `Changes` (tự fetch), `Hunks`, `text/Occurrences`, `Saves` |
| 12b | Bộ chọn trên thanh tiêu đề: nút project mở bộ chọn project (các project giữ qua các lần mở app, cái đang mở có dấu tích, Open Folder…), hoặc trong một checkout Git là bộ chọn worktree (chọn cái nào thì mở cái đó); nút nhánh mở bộ chọn nhánh (nhánh local, các worktree khác, Create Branch…; cây còn thay đổi thì hỏi trước khi đổi nhánh); ô lọc, ↑ ↓, Enter, Escape; được giữ bằng hai vùng parity `project-picker` và `branch-picker` | `TitlePickers`, `Projects` (danh sách giữ lại), `PadView.folders`, `GitPanel.Ask` |
| 4b | Editor theo cú pháp và phần việc editor của ADR 0116, 0117, 0120 và 0122: nút chạy tìm từ một lần quét giữ trạng thái mỗi 32 dòng, nên một phím chỉ đọc các dòng quanh nó (`Runnables.Scan`); folding range hỏi server khi văn bản nghỉ và được mang theo từng dòng giữa hai lần trả lời, Expand và Shrink Selection (⌃⇧⌘→ ⌃⇧⌘←, phím của runtime) leo theo chuỗi `selectionRange` của server, một request cho một lần leo, không có thì theo hình dạng văn bản (`domain.lsp.Structure`, `StructureHandler`, `StructureFollows`); Tree-sitter cho Java sau setting `tree_sitter` (Settings › Editor), mặc định tắt: tô màu theo cửa sổ đè lên lexer, fold khi văn bản nghỉ và các range của Expand Selection khi không server nào phục vụ file, mỗi lần đọc là một request chạy ngoài UI thread (`domain.syntax.Trees`, `TreesHandler`, `TreesFollow`, `infrastructure.syntax`); merge conflict trong editor: các phía được tô màu, Accept Current, Incoming, Both và Compare phía trên mỗi vùng, một lần undo cho mỗi lần accept, Go to Next và Previous Conflict, accept ở caret, số conflict trên status bar (`merges`); ô files to include và exclude của trang Search, giữ cùng query trong file workspace, và `search.max_file_size`. Các cảnh parity `CONFLICTS`, `EXPAND_SELECTION` và `SEARCH_FILTERS`. Để sau: Expand và Shrink Selection trong palette và menu Selection, chờ các lệnh riêng của editor ở đó (`ZedKeys` và các lệnh bấm phím) | `Runnables`, `Decor` (fold và selection range), `lsp/` (`foldingRange`, `selectionRange`), `Trees`, `Merges`, `StatusBar`, `PadCommands`, `ProjectSearch`, `Workspace`, `WorkbenchSettings` |

## Tiếp theo, theo thứ tự

| Bước | Nội dung | Lấy từ `lotus-pad` | Từ bên ngoài |
|---|---|---|---|
| 17 | Agent: session, ô soạn tin, tool card, duyệt thao tác, review, setup, MCP. Mục Khôi phục khi mở (`restore_on_startup`, Settings › General) đã hứa mở lại các tab session: bước này phải lưu chúng vào file workspace (một phiên bản mới, các bản cũ vẫn đọc được) và mở lại cùng bản nháp của chúng như `Workspace` của Lotuspad; khi chưa xong, mục này chỉ mở lại file, pane, panel và terminal. Các lệnh agent của bảng lệnh đến cùng bước này, đặt đúng chỗ của chúng như trong Lotuspad ở `StudioCommands`: Stop, Run Command in Background, Close File Preview, Change Effort, Compact Conversation, Show What a Request Carries, New Session in a Worktree, Inline Assist, Add Problems to Agent Thread, Show Agent, Add to Agent Thread, Show Editor, Toggle Right Panel, Toggle Agent and Editor, Allow, Always Allow, Deny, Review Session Changes; và New (Session or File), lệnh mà tới lúc đó chỉ tạo file. Có các lệnh này thì mục Keymap liệt kê đủ mọi lệnh như Lotuspad, và cảnh parity của nó lại so cả danh sách; các mục AI, Agent và Skills & MCP của Settings cũng đến cùng bước này | `Harness*`, `agent/`, `Chat`, `Review`, `SetupView`, `Mcp*`, `Workspace` (session) | luồng trả về của agent |
| 18 | Đã xong (ADR 0144): Studio đọc tham số dòng lệnh; app image, AppImage, app Mac và bộ cài Windows từ `lotus-studio/packaging`, kèm `lotus-agent`, AccessKit và AOT cache; release workflow build `lotus-studio` và phát hành dưới tên Lotuspad, mọi chuỗi người dùng thấy đều ghi Lotuspad; `lotus-pad` deprecated, được giữ chừng nào `lotus-parity` còn vẽ nó | `packaging/` | |

### Bước 17, đã làm được (nhánh `studio/step-17-agent`, ADR 0111)

Session và nháp (`Agent`, luật trong `AgentLawsTest`); panel bên cạnh editor với transcript và
composer, mở bằng nút ở title bar và status bar; một lượt chạy qua `RunAgent` trên một `Agents` mỗi
folder và mỗi model, event bắn vào `Inbox`; phê duyệt các call mà lượt chạy chờ (`AnswerAgent`); câu
hỏi của chính agent được trả lời trên một card, các lựa chọn thành input mà call chạy với nó; reply
đọc theo Markdown, một khối code bấm là copy; composer hiện model và mức suy nghĩ, còn độ sẵn sàng
được hỏi lại mỗi khi settings nêu model khác; và section AI của Settings (`ai.provider`, `ai.model`,
`ai.base_url`, `ai.effort`); và session của folder trở về ở lần mở sau — mỗi session một file dưới
`~/.lotus-studio/sessions`, định dạng `SessionCodec` của `lotus-agent`, ghi nguyên file qua
`AtomicFile`; file workspace lên version 5 (các id session theo thứ tự, cái đang hiện, nháp của từng
cái, panel agent có mở không; version 1–4 vẫn đọc được), nên mở folder là danh sách session của nó
được đọc (`ListSessions`, `LoadSession`), transcript được ghi khi một bước xong chứ không ghi từng chữ
đang stream (`SaveSession`), đóng session thì quên file của nó và những gì engine nhớ (`DeleteSession`),
và một request trong session vừa khôi phục chạy với cuộc trò chuyện nó đã có (`Replay`). Ảnh:
`studio-agent`, `studio-agent-empty`, `studio-agent-asking`, `studio-agent-restored`.

Trong bảng lệnh, các lệnh agent nằm đúng chỗ Lotuspad liệt kê: New Session, Send, Stop, Allow, Deny,
Show Agent, Show Editor, Toggle Agent and Editor, Close Session, Model and Thinking, Review Session
Changes.

Review thay đổi của một session (ADR 0112): những file agent đã đổi, đúng như session ghi lại và như
git còn liệt kê, diff của từng file đọc từ HEAD đối chiếu file trên đĩa, hunk hoặc dòng được chọn
trong đó, một comment một dòng giữ ngay đó và được commit mang theo dưới `Reviewed:`, các file được
chọn để commit cùng message, và chính commit, thứ hỏi git rồi hỏi lại status của thư mục; một value
trong `domain.review` với luật ở `ReviewLawsTest`, vẽ thành dialog trên cửa sổ với danh sách file bên
cạnh diff, mở từ title bar và panel của agent. Ảnh: `studio-review`, `studio-review-chosen`.

Và Skills &amp; MCP (ADR [0113](../adr/0113-studio-skills-and-mcp.vi.md)): store của thiết lập được
đọc cho thư mục đang mở, mọi MCP server, plugin, skill, command và subagent cùng nơi chúng đến từ,
và một công tắc cho mỗi target (Studio, Claude Code, Codex) cho mọi dự án hoặc cho dự án này; thêm,
sửa và xoá một MCP server qua một dialog che các bí mật và giữ chúng trong store của hệ thống; một
lần nhập những gì Claude Code và Codex có, với các item nó sẽ chép được hiện trước khi áp dụng
(`Importer.preview`); và các lần đăng nhập MCP của Claude Code trong thư mục đang mở, hỏi bằng một
Claude Code sống ngắn và đăng nhập qua `mcp_authenticate` với một trang trong trình duyệt; ảnh:
`studio-setup`, `studio-setup-project`, `studio-setup-add`, `studio-setup-remote`,
`studio-setup-remove`, `studio-setup-import`, `studio-setup-signin`.

Agent view và sidebar của nó (ADR [0114](../adr/0114-agent-chat-look.vi.md)): phía Agent của title
bar hiện các session của thư mục trong một sidebar riêng (New Session, mỗi project cùng các session
và tuổi của chúng, Show more) và cuộc trò chuyện trải hết card nội dung, như Agent view của Lotuspad:
một header gồm thư mục, tiêu đề session kèm cây bút để đổi tên, số context mở phần tổng quan và một
menu +; cột rộng tối đa 880 px và composer rộng 912 px bên dưới. Panel bên phải của nó là phần tổng
quan của session (các thông số của session và plan mới nhất); mỗi view giữ panel của riêng mình đang
mở hay đóng, nên quay lại Editor view thì chat vẫn nằm cạnh editor như lúc rời đi. Cả hai panel
bên phải, phần tổng quan và chat cạnh editor, đổi cỡ được bằng cách kéo mép trái, mỗi view giữ chiều
rộng riêng (`domain.agent.Panels`, 200 đến 1400 px, ban đầu 400) trong lúc cửa sổ còn mở, và kéo hẹp
hẳn dưới 200 px thì panel đóng lại. Parity scene
`AGENT_SIDEBAR` và `AGENT_VIEW`, sáng và tối. Ảnh: `studio-agent-sidebar`, `studio-agent-sidebar-more`,
`studio-agent-view`, `studio-agent-view-open`, `studio-agent-view-overview`,
`studio-agent-view-rename`, `studio-agent-view-dark`, `studio-agent-view-editor`.

Các provider và mục AI, Agent (ADR [0128](../adr/0128-studio-agent-providers.vi.md)): mọi
provider mà mục AI liệt kê đều chạy được, Anthropic và các dịch vụ tương thích OpenAI qua AgentScope,
Claude Code, Codex và OpenCode qua chương trình riêng của chúng (`infrastructure.agent.Backends`); các
câu trả lời, steer và lệnh dừng của một session đi tới provider mà lượt của nó đã chạy. Dưới các
thiết lập của mục là tình trạng của provider đang chọn (`domain.ai.Access`): với dịch vụ thì có hộp thoại,
mở bằng Connect, để lưu key, và Forget để quên nó (`KeyFile`, `~/.lotus-studio/agent.properties`, chỉ bạn đọc được, key trong biến môi
trường được ưu tiên, luôn bị che khi hiện ra), với công cụ dòng lệnh thì cho biết đã cài chưa, kèm
Install và Sign in trong một tab terminal. Mục Agent (`AgentSectionSettings`) được hàm thuần `Working`
đọc thành chế độ mà session mới bắt đầu và tuỳ chọn của engine (số bước, đọc chỉ dẫn, nhắc plan, các
lệnh chạy không cần hỏi, lúc nào tóm tắt, sandbox); project không đặt được hai mục này. Mỗi lần chạy
được giao kho setup (Claude Code nhận các cờ, Codex nhận `CODEX_HOME`, agent AgentScope nhận các MCP
server đang bật cho Studio), file agent riêng của project (`.claude`, `.mcp.json`, `.codex`) chỉ được
nạp khi đã được tin tưởng, qua cùng câu hỏi dùng cho `servers.json` của project
(`domain.agent.ProjectFiles`), và mục AI đưa ra các model của provider dưới dạng nút. Ảnh:
`studio-settings-ai`, `studio-settings-agent`.

Các lệnh agent trong palette mà Studio đã có phần việc cho chúng (ADR 0128): Run Command in
Background (lệnh mà session đang chạy tiếp tục chạy nền, `AgentPort.background`, trên agent mà lượt
của session đã chạy), Change Effort (mức effort kế tiếp mà provider nhận, `domain.agent.Efforts`),
Add Problems to Agent Thread, Add to Agent Thread (`@path:from-to` của các dòng vùng chọn chạm tới,
⇧⌘.), Always Allow (cho phép các lời gọi và thêm một quy tắc cho mỗi lời gọi vào danh sách lệnh được
chạy không cần hỏi, `domain.agent.Allowing`) và Toggle Right Panel (⌥⌘B). Câu trả lời đi tới agent
mà lượt của session đã chạy, dù thiết lập lúc đó ghi gì. Câu hỏi nhiều lựa chọn đã có cùng thẻ câu
hỏi.

Tab session và History (ADR [0124](../adr/0124-agent-view-navigation.vi.md), theo đó chúng không nằm
trên title bar của Agent view): panel agent của Editor view hiện các session đang mở thành tab, bên
cạnh là New Session, History, Review và Chat hoặc Overview; đóng một tab, bấm chuột giữa lên nó hay
lệnh Close Session trong palette sẽ cất session đi mà vẫn giữ file (`AgentRules.putAway`), và History
liệt kê các session đang mở, rồi các session được giữ theo ngày (`domain.agent.History`). Ảnh chụp:
`studio-agent-history`, `studio-agent-beside-overview`.

Compact Conversation (ADR 0128): model tóm tắt session đang xem ở nền, trong một session riêng trên
provider mà thiết lập đang chọn (`AgentPort.summarize`), và bản tóm tắt được đưa vào khi session
rảnh, ngay sau các mục nó tóm tắt; sau đó engine quên cuộc hội thoại, nên request kế tiếp mang theo
bản tóm tắt và những gì sau nó (`domain.agent.Compaction`, `SumUp`, `ForgetMemory`).

Show What a Request Carries (ADR 0128): một hộp thoại phủ cửa sổ liệt kê những gì backend của
session đang xem nạp trước mỗi request, theo loại, với nguồn của từng phần, lúc nó được gửi và
khoảng bao nhiêu token, cùng tổng so với cửa sổ ngữ cảnh của model (`domain.agent.Carried`,
`ReadContext`, `ui.agent.CarriedView`). Ảnh chụp: `studio-agent-context`, `studio-agent-context-read`.

New Session in a Worktree (ADR 0124): một worktree cạnh bản checkout trên một nhánh mới, được mở
cùng một session mới trong đó (`domain.agent.WorktreeSession`, `MakeWorktree`,
`infrastructure.git.WorktreeMaker`), từ History và palette.

Inline Assist (ADR 0128): ⌃↩ trên các dòng đang chọn mở một thanh phía trên editor; các dòng model
viết trả về thành diff để nhận bằng ⌘↩ thành một lần sửa Undo lấy lại được, bỏ, hay hỏi lại
(`domain.inline`, `AskRewrite`, `ui.inline.InlineView`). Ảnh chụp: `studio-inline-typing`,
`studio-inline-proposed`, `studio-inline-accepted`.

`claude mcp login` của chính Claude Code trong một tab terminal (ADR 0113): lần đăng nhập qua trình
duyệt thất bại hay để server vẫn chờ sẽ có nút Sign in in a terminal, cho server mà cài đặt riêng của
Claude Code có (`domain.setup.TerminalLogin`).

Bản review cả session do model viết (ADR 0112): Review with the model trong panel review viết những gì
nó sẽ sửa, mỗi cái kèm `path:line`, phía trên diff, và Send to Agent đặt nó vào bản nháp của session;
nút lấp lánh cạnh Commit viết commit message (`ReviewPrompts`, `Assist`). Ảnh: `studio-review-model`.

Phần còn lại của overview (ADR 0124): sub-agent, lệnh chạy nền, các lệnh đã chạy, những gì cài đặt
trao cho các lần chạy của provider, và các thay đổi cùng nút Review, mỗi mục gập bằng phần đầu của nó
(`domain.agent.Overview`). Ảnh: `studio-agent-view-overview-full`.

Mục Worktrees của overview (ADR 0124): các bản checkout của repository mà session làm việc trong đó,
bản của chính nó trước, mỗi bản kèm nhánh, vị trí và số file đã đổi ở đó; bấm vào một bản khác thì
mở nó (`domain.agent.SessionTrees`, danh sách của git giữ trong `Pickers.checkouts`).

Các bot (ADR 0076): menu Bots ở sidebar của Agent view liệt kê chúng và New Bot…; hộp thoại tạo, sửa và xoá một bot,
giữ trong `~/.lotus-studio/bots.txt` (`domain.bots`, `BotFile`). Ảnh: `studio-bot-dialog`. Mục Bots của overview
tắt một bot cho một session hoặc cho nó model hay effort khác trong session đó, giữ trong file workspace (version 7).
Ảnh: `studio-agent-view-overview-bots`. Các tool crew: agent liệt kê các bot, mở một phiên bằng một bot trong tab
riêng (trên model của bot, trong worktree riêng khi bot cần), đọc phiên đó đang ở đâu, nói thêm cho nó, và đề xuất một
bot, hay việc xoá một bot, trong hộp thoại bot để người dùng trả lời (`CrewDesk`, `CrewRules`). Ảnh:
`studio-bot-dialog-proposed`.

Sau đó: file bên cạnh chat trong Agent view và Close File Preview (ADR 0140); chip model và effort của ô soạn tin
mở menu ngay tại chỗ, danh sách model của provider được hỏi một lần và giữ năm phút.

