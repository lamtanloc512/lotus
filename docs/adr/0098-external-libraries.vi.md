# 98. Đường dẫn import mở được, và External Libraries trong cây dự án

> Bản đọc tiếng Việt của [0098-external-libraries.md](0098-external-libraries.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Command-click chỉ đi theo tên. Một đường dẫn import như `"github.com/micro-editor/micro/v2/internal/util"` nằm trong chuỗi, nên chưa bao giờ là link; còn document link mà server đưa cho nó (gopls đưa địa chỉ pkg.go.dev) sẽ mở trình duyệt chứ không mở mã nguồn của package. Bảng thư mục (ADR 0091) chỉ hiện mã nguồn JDK dưới External Libraries. Thư viện của dự án Go, Node, Rust hay Python không có trong bảng, còn `node_modules` làm cây đầy hàng nghìn thư mục.

## Quyết định

**Đường dẫn import.** `lsp.ImportPaths.at(file, text, index)` là hàm thuần. Nó trả về toàn bộ đường dẫn mà câu import nêu, tại một vị trí:

- Go: trong dòng `import "…"` hoặc trong khối `import ( … )`;
- TS và JS: `from "…"`, `import "…"`, `import("…")`, `require("…")`;
- Python: `import a.b, c as d`, `from a.b import …`;
- Java, Kotlin, Scala và Groovy: tên được import, bỏ `.*`;
- Rust: `use a::b`, `extern crate`;
- C, C++ và Objective-C: `#include` và `#import`;
- C#: `using`;
- Swift và Haskell: `import`;
- PHP: `use A\B` và `require '…'`;
- Ruby: `require`;
- Dart: `import '…'`;
- Lua: `require`;
- Zig: `@import`.

Giữ phím command trên một đường dẫn, `Code.linked` gạch chân cả đường dẫn ngay, không hỏi server trước như với một tên. Command-click (`Code.followImport`) hỏi định nghĩa tại ký tự được bấm:

- gopls đến package, typescript-language-server đến tệp của module, pyright đến module, jdtls đến kiểu.
- Chỗ nằm ngoài dự án được giữ thành bản sao chỉ đọc (`lsp.Library`), như mọi định nghĩa khác.
- Chỉ khi không có định nghĩa mới hỏi `textDocument/documentLink` (`LanguagePort.links`, `Lsp.DocLink`; client giờ khai báo khả năng này). Link chứa vị trí đó được mở như link trong thẻ: `http(s)` mở trình duyệt, `file:` mở tại dòng của nó.
- Link `file:`, hay định nghĩa, trỏ tới một đường dẫn không có trên đĩa được đọc như đường dẫn module (`ImportPaths.files`): chính đường dẫn đó, rồi lần lượt thêm mỗi đuôi mà đường dẫn module hay bỏ (`.ts`, `.tsx`, `.d.ts`, `.js`, `.jsx`, `.mjs`, `.cjs`), rồi tệp `index` của thư mục với từng đuôi. Tệp đầu tiên có trên đĩa được mở. Khi không có tệp nào (output build chưa được build, `../lib/…`), một thông báo nói "Nothing at" đường dẫn đó, chứ không báo lỗi mở tệp.
- Bấm vào phần package của dòng `package` hay `import` trong Java vẫn hiện thư mục của nó (ADR 0084).

**Gốc thư viện: mỗi hệ sinh thái một hàm thuần.** `files.Libraries` biến nội dung manifest, cùng vài dữ kiện về đĩa được truyền vào, thành các giá trị `Lib`: tên, phiên bản, thư mục, nhóm, trực tiếp hay gián tiếp, đã cài chưa, lệnh để cài, và hình của nó.

- `go`: các dòng `require` của `go.mod`, đứng lẻ hay trong khối. `// indirect` đánh dấu gián tiếp. Gốc là `$GOMODCACHE/<đường dẫn đã mã hoá>@<phiên bản đã mã hoá>`, trong đó `escape` viết chữ hoa thành `!` cùng chữ thường. `replace` đưa module sang một module khác. Module bị thay bằng một thư mục (`=> ./api`, `=> ../b`) là mã nguồn của chính dự án nên bị bỏ ra, như crate `path` của Cargo; nếu liệt kê nó, tệp của chính người dùng sẽ mở ở chế độ chỉ đọc.
- `goSdk`: `$GOROOT/src`, phiên bản đọc từ `$GOROOT/VERSION`.
- `node`: `dependencies`, `devDependencies`, `peerDependencies` và `optionalDependencies`; một package thuộc nhóm đầu tiên nêu nó, nằm ở `node_modules/<tên>`. Phiên bản là bản đã cài, không thì bản được yêu cầu. Tên nào sẽ trỏ ra ngoài `node_modules` thì bỏ. `installer` đọc lockfile để chọn npm, pnpm, yarn hay bun.
- `cargo`: các bảng dependency của `Cargo.toml`, bảng thường và `target.…`, theo phiên bản `Cargo.lock` ghim. Gốc là `~/.cargo/registry/src/<index>/<tên>-<phiên bản>`. Các crate khác từ registry trong lockfile là gián tiếp, trong nhóm `Cargo.lock`. Crate theo đường dẫn bị bỏ qua. Khoá có dấu chấm chỉ tên crate: `serde.workspace = true` là `serde`, theo phiên bản lockfile ghim.
- `python`: mỗi `*.dist-info` trong `site-packages` của môi trường ảo (`.venv`, `venv`, `env`, `.env` có `pyvenv.cfg`), tại thư mục mà `top_level.txt` của nó nêu. Package là trực tiếp khi `requirements.txt` hay `pyproject.toml` yêu cầu (`wanted`, PEP 621, Poetry; tên so bằng `normalize`). Chính thư mục `site-packages` đứng cuối danh sách.
- `sorted`: các nhóm theo thứ tự xuất hiện đầu tiên, rồi trực tiếp trước gián tiếp, rồi theo tên không phân biệt hoa thường.

**Lớp vỏ.** `files.Ecosystems` đọc các tệp của từng hệ sinh thái và nhớ kết quả của mỗi dự án theo thời điểm sửa của các tệp đó (64 dự án, LRU). Cùng các tệp ấy thì trả về cùng một instance danh sách. Nó chạy trong một command (`Tree.libraries`) mỗi lần chính thư mục của dự án được liệt kê: lúc mở và sau mỗi thay đổi watcher báo trong thư mục đó, nên sửa `go.mod`, `go.sum`, `package.json`, một lockfile hay `node_modules` đều khiến nó đọc lại. Nó còn nhớ thời điểm sửa của những thư mục mà lần đọc không thấy đổi (`Ecosystems.watched`): chỗ mỗi thư viện chưa cài sẽ nằm, và các thư mục ở đầu (`site-packages`). Nhờ vậy sau `go mod download`, `cargo fetch` hay `pip install`, lần đọc kế tiếp thấy chúng đã cài. Thư mục của Go lấy từ `go env GOMODCACHE GOROOT`, hỏi một lần (tối đa 10 giây; `go` treo thì bị dừng, và câu trả lời, hay giá trị mặc định, được nhớ lại); không được thì dùng `$GOMODCACHE`, `$GOPATH/pkg/mod` hoặc `~/go/pkg/mod`. Thêm hệ sinh thái là thêm một `Ecosystem` (các tệp, các manifest, cách đọc) vào `Ecosystems.ALL`; cây chỉ đọc `Lib`.

**Cây.** `Tree.Facts` giữ thư viện của từng dự án và những dòng External Libraries đang mở (`shelves`, theo id). Bên dưới các mục của chính dự án, `PadView.shelf` đặt một dòng **External Libraries** đang gập. Trong đó có:

- JDK, với dự án đang làm việc (không còn là một mục riêng);
- các thư viện không thuộc nhóm nào, ở trên cùng (Go SDK, `node_modules`, `site-packages`);
- một dòng cho mỗi nhóm, một dòng scope cho package có scope (`@types`);
- mỗi thư viện: hình, tên, phiên bản màu nhạt đứng sau (thư viện gián tiếp có thêm chữ `indirect`).

Thư viện chưa cài thì mờ đi, lệnh cài hiện màu nhạt phía sau và trong tooltip (`go mod download`, `npm install`, `cargo fetch`).

- `PadView.Row` mang một `Tree.Shelf`: `Plain`, `Heading`, `Group`, `Scope` và `Held`. Thư mục của một thư viện được đặt khoá theo dòng mà nó treo dưới, nên một thư mục hiện ở hai nơi là hai dòng. Id của một thư viện gồm tên, phiên bản và thư mục của nó, nên các gói Python dùng chung một thư mục namespace (`google-auth` và `google-api-core` đều cài vào `google`) là hai dòng riêng.
- Một nhóm hiện tối đa `PadView.FOLDER_ROWS` (1.000) thư viện, như một thư mục hiện tối đa ngần ấy mục, rồi một dòng cho biết còn bao nhiêu, nên một `Cargo.lock` hàng nghìn crate không làm khung hình tốn hơn một nghìn dòng.
- Thư mục của thư viện chỉ được liệt kê khi mở ra (`Pad.Toggle`, `Pad.list`), như thư mục của dự án.
- Tệp trong thư viện mở ở chế độ chỉ đọc: `Pad.readOnly(m, tab)` hỏi `Tree.shelved`, tức là đi ngược lên các thư mục cha của tệp và so với các gốc thư viện; tập gốc được nhớ theo identity của map thư viện. Việc kiểm tra nằm ở chỗ ghi văn bản, không ở từng lệnh: `Pad.readOnly(m, path)` từ chối `Saves.save` (Save, Save As đè lên tệp, Save with Encoding) và mọi `Code.applyEdit` chạm tới một tệp như vậy (đổi tên, edit do server tự gửi, Replace All), và thanh trạng thái hiện Read-only cho nó.
- `node_modules` bị ẩn khỏi các dòng của chính dự án, trừ khi bật `project_panel.show_node_modules` (Show node_modules trong menu ⋯).
- Collapse All cũng gập luôn các dòng thư viện.
- Reveal một package của JDK sẽ mở dòng External Libraries trước.

Chưa làm ở đây: jar của Maven và Gradle. Chúng cần mở mã nguồn trong jar thành file system cho từng dependency, điều mà mã nguồn JDK mới chỉ làm cho một archive. ADR 0100 thêm chúng.

Luật trong `ImportPathsLawsTest`:

- mọi index trong đường dẫn của một câu import đều cho cả đường dẫn, ở mọi ngôn ngữ trên;
- ký tự ngay trước và ngay sau thì không;
- chuỗi trên dòng không import gì thì không phải đường dẫn;
- văn bản nào cũng cho một câu trả lời nằm trên dòng của index.
- một đường dẫn module trước hết là chính nó, sau đó chỉ là các tệp nằm cạnh nó mang tên nó hoặc các tệp `index` trong thư mục của nó, mỗi tệp một lần.

Luật trong `LibrariesLawsTest`:

- mỗi module được require là một gốc tại đường dẫn đã mã hoá, trực tiếp trừ khi bị đánh dấu;
- module bị thay bằng một thư mục không là gốc nào;
- module thiếu mang `go mod download`;
- mã hoá giữ nguyên chữ thường và không để hai chữ khác hoa thường trùng nhau;
- mỗi package là một gốc trong nhóm đầu tiên của nó, với phiên bản đã cài;
- mỗi crate là một gốc ở phiên bản bị khoá, trực tiếp khi manifest nêu tên;
- chuẩn hoá tên là idempotent;
- mỗi `dist-info` là một package, trực tiếp khi được yêu cầu;
- văn bản nào cũng cho một câu trả lời;
- các thư viện khác nhau về tên, phiên bản hay thư mục có id dòng khác nhau (`ShelfLawsTest`);
- `sorted` là hoán vị idempotent, giữ thứ tự nhóm, đặt trực tiếp trước gián tiếp, rồi theo tên.

Kiểm thử: `ImportFilesTest` (đường dẫn thiếu đuôi, tệp index của thư mục, không có gì trên đĩa); `EcosystemsTest` (một dự án Node đọc ra với phiên bản đã cài, chỉ đọc lại sau khi có thay đổi); headless `ImportLinksTest` (gạch chân mà không gửi request, đi theo định nghĩa, đi theo document link khi không có định nghĩa) và `LibraryShelfTest` (nhóm, scope, `node_modules` bị ẩn rồi hiện lại, liệt kê lười, tệp chỉ đọc mà cả edit của server lẫn Save with Encoding đều không đổi được, các gói chung namespace nằm cạnh nhau); ảnh từ `LibraryShelfTest.drawsThePanelWhenAskedTo`.
