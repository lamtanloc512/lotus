# 51. Outline

> Bản tiếng Anh cho agent: [0051-outline.md](0051-outline.md).

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận

## Quyết định

outline là một trang của sidebar bên cạnh Files, Git và Search (`Outline`, state trong `Projects.State.outline`; `Workspace.Page.OUTLINE`, được giữ cùng workspace): các symbol của file mà editor đang hiện (của pane đang focus) theo dạng cây, lấy từ `textDocument/documentSymbol` của language server (`LanguagePort.documentSymbols`). Mỗi hàng là icon loại và tên của symbol dưới các đường dẫn hướng, giống cách panel thư mục vẽ cây; nhấn vào một hàng thì nhảy tới symbol (`Code.GoTo`, nên Go Back quay về được); symbol chứa symbol khác có mũi tên để gập (nhấn đúp cũng được; gập theo chuỗi tên dẫn tới nó, `Outline.key`, nên vẫn gập sau khi sửa), và phần đầu trang gập hoặc mở hết. Symbol chứa con trỏ được tô sáng: symbol sâu nhất mà toàn bộ phần thân chứa con trỏ, nếu không có thì symbol cuối cùng có tên bắt đầu trước con trỏ (`Outline.current`; `Lsp.Symbol.range` và `Lsp.Outline.range` giờ mang toàn bộ phần của symbol, từ `range` của server). Nó theo editor như blame (`Outline.follow`, sau mỗi message): khi trang đang hiện mà outline không ứng với văn bản đang hiện, server được hỏi khi văn bản đứng yên 400 ms (`Outline.REST`), các hàng cũ vẫn hiện trong lúc chờ; server còn đang khởi động mà trả về rỗng thì được hỏi lại sau 2 giây (`Outline.RETRY`); không hỏi gì khi trang bị ẩn. File không có server, file chưa lưu và lỗi đều được báo. Mở bằng nút thứ tư trên thanh trạng thái (Lucide `list-tree`), mục Outline ở đầu sidebar, và Show Outline (`view.outline`, ⇧⌘B, Ctrl+Shift+B ở nơi khác: `outline_panel::ToggleFocus` của Zed; có trong menu View). Luật trong `OutlineLawsTest` (không gập gì thì mọi symbol là một hàng theo thứ tự; gập ẩn đúng phần nằm dưới symbol bị gập; key kết thúc bằng tên symbol và có một phần cho mỗi cấp; symbol của con trỏ là symbol sâu nhất chứa nó), chạy headless trong `OutlineTest`, hình từ `OutlineShots`.
