# 89. Các package của Lotuspad

> Bản đọc tiếng Việt của [0089-lotuspad-packages.md](0089-lotuspad-packages.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Cả 176 class của `lotus-pad` nằm chung một package, `lotus.pad`, 172 class trong đó là package-private.
  Phần lớn đọc và ghi cùng một `Pad.Model` và trả lời cùng một `Pad.Msg`; chia những class đó ra nhiều package thì
  model và mọi message phải thành public mà chẳng tách được gì. Nhưng khoảng một nửa không hề đụng tới model: client
  của language server, bộ đọc Markdown, các hàm thuần về văn bản của trình soạn thảo, việc đọc ghi file. Đó là những
  thư viện chưa có tên.

## Quyết định

- **Package gốc là phần lõi.** `lotus.pad` chứa chương trình Model-Update-View: `Pad` (model, message, update),
  `PadView`, `Harness` và `HarnessView`, `Code`, các panel và view đọc model, và `Lotuspad`, điểm khởi chạy. Các kiểu
  ở đây vẫn package-private.
- **Package con là các thư viện mà lõi dùng.** Mỗi package là một nhóm chung một chủ đề:

  | Package | Chứa |
  |---|---|
  | `lotus.pad.lsp` | client của language server và các giá trị của giao thức (`Lsp`, `LspClients`, `LspPolicy`, `LanguagePort`, `Snippet`), cấu hình và độ tin cậy của chúng (`ServerConfig`, `Trust`, `TrustFile`), các server Lotuspad tự tải và giữ (`ManagedServers`, `ServerSources`, `Managed`, `Archive`, `Checksum`, `Version`, `HttpTransport`), JDK và mã nguồn thư viện (`Jdks`, `JdkSources`, `JdtlsData`, `Library`, `LibraryStore`), `TypeScripts` và `SearchPath` |
  | `lotus.pad.syntax` | các lexer tô màu cú pháp, danh mục ngôn ngữ và màu ngoặc (`Languages`, `LanguageCatalog`, `Rainbow`) |
  | `lotus.pad.text` | các hàm thuần về văn bản của trình soạn thảo (`Search`, `Chars`, `SelectedLines`, `Occurrences`, `GoToLine`, `CopyTrim`, `Tabstops`) và `Memo` |
  | `lotus.pad.markdown` | bộ đọc Markdown và sơ đồ Mermaid (`Markdown`, `Mermaid` và bốn loại sơ đồ của nó) |
  | `lotus.pad.diff` | diff theo dòng như các view vẽ, các dòng mở thêm và dải nối của review, thay đổi dạng cây thư mục (`Diffs`, `Unfold`, `Ribbons`, `GitTree`) |
  | `lotus.pad.files` | việc đọc ghi file của trình soạn thảo, `.editorconfig`, glob loại trừ, biểu tượng file và các dòng được chọn (`Disk`, `EditorConfig`, `Globs`, `FileSymbols`, `Picked`) |
  | `lotus.pad.look` | giao diện sáng tối của desktop, giao diện người dùng chọn và các extension mang giao diện tới (`Appearance`, `ThemeChoice`, `ExtensionIndex`, `ExtensionManifest`, `Semver`) |
  | `lotus.pad.commands` | lệnh, bảng phím, bố cục thanh menu và phím mặc định (`Command`, `CommandRegistry`, `Keymap`, `MenuBar`, `ZedKeys`) |
  | `lotus.pad.terminal` | giá trị cài đặt của panel terminal và nhật ký terminal (`TermPrefs`, `TermLog`) |
  | `lotus.pad.agent` | port của agent và engine AgentScope của nó, bot, session lưu trên đĩa, crew và các giá trị nhỏ của một session (`AgentPort`, `ScopeAgents`, `Bots`, `SessionStore`, `SessionFiles`, `SessionList`, `CrewDesk`, `TabGroups`, `Spending`, và các class còn lại) |

- **Luật.** Không package con nào nhắc tới một kiểu của package gốc: không qua import, không trong code, không bằng
  tên đầy đủ, không trong `{@link}` của tài liệu. Các package con phụ thuộc nhau mà không có vòng; hiện nay `terminal`,
  `look` và `syntax` không phụ thuộc package nào, `lsp` phụ thuộc `terminal`, `text` phụ thuộc `lsp`, `markdown`,
  `diff` và `commands` phụ thuộc `text`, `files` phụ thuộc `lsp` và `text`, còn `agent` phụ thuộc `lsp`, `diff` và
  `files`. `PackagesTest` giữ cả hai điều này (test đọc mã nguồn, nên nhắc tên trong lời văn thì được, còn link thì
  không).
- **Chỉ public chỗ được gọi.** Một kiểu hay thành viên của package con là public khi package gốc, một package con khác
  hay một test ở package khác gọi tới nó; phần còn lại vẫn package-private. Một kiểu lồng mà lambda ở package khác chỉ
  suy ra cũng phải public: trình biên dịch chấp nhận, nhưng JVM từ chối khi liên kết lambda.
- **Chỗ thư viện cần tới lõi thì đảo chiều phụ thuộc.** Bảng token gửi cho server là `Lsp.TOKEN_TYPES` và
  `Lsp.TOKEN_MODIFIERS` (trước là của `Decor`); khoá của các cài đặt khởi chạy chương trình (`TermPrefs.SHELL`, `ENV`,
  `DETECT_VENV`) thuộc về `TermPrefs` để `Trust` gọi được; `Mermaid.view` nhận kiểu message tổng quát và nhận khối mã
  để hiện khi không vẽ được (`HarnessView.mermaid` đưa khối mã của transcript).
- **Test đi theo class của nó** sang package mới khi không dùng gì của package gốc; test chạy cả chương trình
  (`Lotuspad.open`, `Pad`, `Harness`) ở lại package gốc và import thứ nó kiểm.

## Hệ quả

- Package gốc từ 176 class còn 94; mỗi package con đọc như một thư viện có một chủ đề.
- Class mới không cần model thì vào package con đúng chủ đề; class đọc hay tạo `Pad.Model` hoặc `Pad.Msg` thì vào
  package gốc.
- Không chia package gốc nhỏ hơn bằng cách dời file: các class ở đó dùng chung model. Muốn nó nhỏ hơn thì tách các
  class lớn (`Harness`, `HarnessView`, `Code`).
- `lotus-pad` không có `module-info`, nên thứ gì public trong package con là public trên class path.

## Test

`PackagesTest`: không package con nào nhắc tới kiểu của package gốc; import giữa các package con không có vòng.
