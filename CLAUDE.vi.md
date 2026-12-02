# lotus-ui

> Bản tiếng Việt để đọc. Agent dùng [CLAUDE.md](CLAUDE.md) (tiếng Anh). Sửa bản nào thì sửa cả bản kia trong cùng commit.

Framework UI khai báo cho Java 25: giao diện là hàm thuần của state, vẽ bằng GPU, chạy trên macOS, Windows và Linux.

## Quy tắc bắt buộc

1. **Java 25**, không dùng tính năng preview.
2. **Dùng skill trước khi viết code.** Mọi thiết kế mới bắt đầu bằng `paradigm-choice`, rồi nạp skill theo việc:

   | Việc | Skill |
   |---|---|
   | Tạo kiểu, module hoặc API mới | `paradigm-choice` (luôn luôn, trước tiên) |
   | View, handler, key, runtime, frame, animation, input, host headless | `ui-architecture` |
   | Class, record, factory, builder, method công khai | `java-api-design` |
   | Generics, enum, sealed hierarchy, switch trên kiểu | `java-types-generics` |
   | Exception, Result, đa luồng, lưu dữ liệu | `java-errors-concurrency` |
   | ADT, hàm thuần, Result, Cmd, Model-Update-View | `fp-in-java` |
   | Combinator, luật, monoid, property test | `fp-algebraic-design` |

3. **Lõi FP, vỏ OOP.** `update`, `view`, `layout`, `diff` là hàm thuần. Tài nguyên native và event loop là object đóng gói.
4. **Mỗi luật có một property test** (jqwik). Code lõi không merge nếu thiếu test.
5. Khi review, chạy checklist ở cuối mỗi skill liên quan.
6. **Tài liệu song ngữ.** `SKILL.md`, `CLAUDE.md`, `README.md` và `docs/**/*.md` viết bằng tiếng Anh (agent đọc). Mỗi file có bản tiếng Việt để đọc nằm cạnh (`*.vi.md`). Sửa bản nào thì sửa cả bản kia trong cùng commit.

## Quyết định (2026-12-02, xem `docs/research/gpui-rune.vi.md`)

- Hỗ trợ cả hai kiểu handler: hàm `S -> S` (`Program.simple`) và `Msg` + `update` (`Program.of`).
- Layout: tự viết tập con flexbox bằng Java thuần, nằm trong `lotus.core`.
- Renderer: dùng Skia qua Skija trước, đặt sau interface `lotus.render`.
- Animation: một module thuần riêng, `lotus.motion` (`Spring` và `Track` giải tích). Runtime lo animate; view chỉ khai báo đích (`hover`, `transition`). Thời gian là một đồng hồ trong state của `Interaction` (`Tick`), là đồng hồ ảo ở headless.
- Design system (2026-12-02): giao diện mặc định của bộ component Auvyx trong `auvyx-kits`, nằm ở `lotus.kit`. View chỉ dùng token và component của nó. Font thuộc về theme: mặc định là font của nền tảng (`Fonts.platform()`; code dùng font monospace của từng nền tảng: SF Mono, Cascadia Mono hoặc Consolas, `monospace` của desktop), font Auvyx đóng gói khi được chọn (`Fonts.auvyx()`). Tên font có thể là một danh sách kiểu CSS (`"Cascadia Mono, Consolas, Courier New"`), nên code không bao giờ rơi về font không đều. Chữ đặt trên baseline half-leading kiểu CSS, nên căn giữa như trong trình duyệt.
- Control (2026-12-02): một hình dạng cho mọi control, của tab file: viên thuốc bo tròn, lặng lẽ. `Kit.Size` (XS, SM, DEFAULT, LG) gọi tên một hàng của `Metrics` (chiều cao, bo góc, đệm hai bên, khoảng cách icon, cỡ icon, cỡ chữ), suy ra từ khoảng cách, bo góc và thang chữ của theme rồi nhân với tỉ lệ chữ của nó (`uiSize` của Prefs), nên cỡ chữ của workbench là nút chỉnh duy nhất. SM là tab (7 đơn vị, chữ 13 px, bo md), DEFAULT là 8 đơn vị. Nút mọi biến thể, `iconButton`, `segment`, `tab`, `item` (hàng hoặc chip bấm được, lặng lẽ), hàng menu, `toggle` và ô nhập (`input(..., size)`, cùng `framed` và `lineEditor` cho editor một dòng cần captures hoặc yêu cầu chọn) đều đọc bảng này; view chọn một cỡ và không tự viết bo góc hay chiều cao control. Một luật jqwik trong kit (`MetricsLawsTest`) và một luật đã bố cục trong Lotuspad (`ControlsLawTest`) giữ cho nút, nút icon, segment và ô nhập cùng cỡ cao bằng nhau, cùng bo góc và cùng đường chữ.
- Hàng co các con bị tràn như `flex-shrink: 1` của CSS, không bao giờ dưới min-content. Con có hạng nhường (`giveUp(n)`) trả bề rộng trước các con còn lại, hạng cao nhất trước, và về 0 nếu phải; chữ có `keepEnd()` bị cắt ở đầu, thay bằng dấu "…". Thanh trạng thái của Lotuspad dùng cả hai: thư mục của tệp, chữ của language server, mã hoá và các mục khác nhường theo thứ tự cố định, vị trí con trỏ và số vấn đề nhường cuối cùng.
- Chữ (2026-12-02): glyph được vẽ không hinting, ở vị trí lẻ pixel, như macOS vẽ. Đoạn văn của Skia ngắt và đo dòng; `SkiaText` shape lại từng dòng bằng font không hinting rồi vẽ các dãy glyph (một test kiểm tra nó khớp từng pixel với đoạn văn khi cùng hinting).
- Khung cửa sổ (2026-12-02): icon là dữ liệu vector (`lotus.api.Icon`, hiển thị bằng `Node.Graphic`; bộ Lucide trong `lotus.kit.Icons`). Chương trình có thể tự vẽ thanh tiêu đề (`WindowOptions.titlebar(DRAWN)`, `Box.dragWindow()`); menu bar của macOS là dữ liệu (`lotus.api.Menu`, mỗi mục bấm một phím tắt), được cài khi app khởi động xong (lúc JWM thay menu bar bằng cái của nó), và cài lại mỗi khi một cửa sổ nhận focus mà menu bar không còn là của ta (`MacApp.keepMenus`, `ensureMenus`; nội dung menu bar là `MenuBar` thuần). Các lời gọi AppKit mà JWM thiếu đi qua Foreign Function API trong `lotus.desktop` (`Objc`, `MacApp`), chỉ trên main thread.
- Harness cho agent (2026-12-02, xem `docs/research/agent-harness.vi.md`): coding agent là `ReActAgent` của AgentScope Java với bộ `ProjectTools` và `WebTools` của ta (`web_fetch`, chế độ nào cũng hỏi trừ Auto, mẫu lệnh được phép không áp dụng), nằm trong `lotus-agent` (chỉ chạy trên class path: phụ thuộc của AgentScope không phải module JPMS, nên Lotuspad cũng chạy trên class path). Model phiên (`lotus.agent`) là thuần và không bao giờ thấy kiểu của AgentScope; view nói chuyện với agent qua `Cmd.stream` và một `AgentPort`. Dialog là các lớp `ui.stack`. Settings là một giá trị (`Prefs`, có luật ghi ra rồi đọc lại) lưu qua `Env`; phần của agent là `AgentOptions` (số bước, mẫu lệnh được phép do hàm thuần `lotus.agent.Commands` kiểm tra, và có đọc file hướng dẫn hay không: `~/.lotuspad/AGENTS.md` của người dùng, rồi AGENTS.md hoặc CLAUDE.md của dự án).
- Phiên trên đĩa (2026-12-02, xem `docs/research/agent-harness.vi.md`): một phiên là một file văn bản trong `~/.lotuspad/sessions`, do `lotus.agent.SessionCodec` thuần ghi ra (có phiên bản; giải mã trả về `Result`, không bao giờ ném exception; luật `decode(encode(s))` bằng `s`, riêng phiên được lưu khi đang chạy thì trở về ở trạng thái rảnh kèm một ghi chú). Lotuspad ghi qua `SessionStore` bằng `Cmd` khi một lượt xong hoặc dừng chờ duyệt, không bao giờ ghi theo từng token; History liệt kê các phiên cũ của dự án và mở lại một phiên. Model không nhớ phiên được mở lại (tác vụ 3.2), và cuộc hội thoại nói rõ điều đó.
- Editor (2026-12-02): thụt lề là dữ liệu `Indent` trên editor (`editor.indent(...)`: một tab hoặc 1-8 dấu cách, các ký tự mở khối, màu đường kẻ; `Indent.detect(text, fallback)` đọc đơn vị của một file). Những gì editor biết về ngôn ngữ của nó ngoài màu và thụt lề cũng là dữ liệu `Syntax` (`editor.syntax(...)`, mặc định `Syntax.NONE`, không đổi gì): các cặp ngoặc và dấu nháy tự đóng khi gõ, nhảy qua và bao vùng chọn (hàm thuần trên `TextEdit`), và có làm vậy hay không (cài đặt "Close brackets and quotes" của Lotuspad). Chính các cặp đó điều khiển việc ghép ngoặc: `Brackets.partner` và `Brackets.at` (hàm thuần, đếm lồng nhau cùng loại, tối đa `Brackets.REACH` ký tự mỗi phía, không biết chuỗi và chú thích), runtime vẽ bằng `matchStyle` của editor (một style do view đặt, như style của `marks`: `Syntax` không chứa màu, nên Lotuspad giữ một `Syntax` cho mỗi ngôn ngữ) và tới đó bằng ⌃M (Ctrl+Shift+\ trên Windows và Linux). `Syntax.comment` (`Comment.None`, `Line(token)` hoặc `Block(open, close)`) là thứ ⌘/ (Ctrl+/) dùng để bật tắt chú thích, `TextEdit.toggleComment`: hàm thuần làm việc trên các dòng được chạm, để nguyên dòng trống và mang vùng chọn theo (cặp khối chỉ được viết quanh văn bản không chứa dấu đóng và chỉ gỡ khỏi một chú thích duy nhất, nếu không thì không đổi gì). Màu cú pháp được gọi tên bằng scope của TextMate và tra trong một `SyntaxTheme` (`lotus.kit`): mặc định Auvyx dựng từ token của theme, hoặc `.tmTheme` hay theme VS Code nhập bằng `SyntaxTheme.parse`.
- Command-click (2026-12-02): giữ riêng phím lệnh của nền tảng (⌘ trên macOS, Ctrl ở nơi khác; Ctrl-nhấp trên Mac là cú nhấp phụ của host và vẫn là menu ngữ cảnh) rồi nhấp vào một ký tự là đi theo một tên, như VS Code và Zed. Đây là tính năng của node editor, đăng ký qua `Assist.Links` (`editor.onCommandClick`, `onCommandOver`, `link(range, look)`): runtime báo chỉ số của ký tự dưới con trỏ (không bao giờ quá cuối dòng, trong lề số dòng hay trên minimap; cái gì là một tên thì chương trình quyết định), view hiển thị đoạn mà nó giữ như một liên kết (gạch chân bằng màu của `look`, con trỏ chuột là bàn tay trong lúc giữ phím trên đó), và editor không đăng ký gì thì không đổi. Runtime biết các phím bổ trợ từ `Interaction.Held`, do host gửi kèm mỗi sự kiện chuột và phím (cả khi chỉ bấm phím bổ trợ) và gửi tập rỗng khi cửa sổ mất focus; nó là trạng thái trong `Interaction.Reach`, nên gạch chân và bàn tay xuất hiện ở sự kiện phím hoặc cú di chuột ngay sau khi phím xuống và biến mất ở sự kiện phím hoặc cú di chuột ngay sau khi phím lên, không cần thăm dò. Một cú nhấn kèm phím lệnh đặt con trỏ và chọn như nhấn thường, nên kéo vẫn chọn; cú nhấp được báo khi nhả chuột trên cùng ký tự mà không chọn gì, sau message về vị trí con trỏ. Nhấp đúp và nhấp ba như khi không giữ phím. `Headless.hold`, `holdCommand` và `release` giữ phím trong test, còn `cursor()` đọc dạng con trỏ chuột gần nhất. Lotuspad đáp lại bằng cách hỏi server định nghĩa tại vị trí con trỏ (`Code.CommandClicked`, qua cùng `lookFor` và `GoTo` như F12, nên Go Back quay lại được), chỉ trên một tên (`Lsp.wordAt`) trong file có server phục vụ.
- Minimap (2026-12-02): nhấn lên băng thì nắm băng đúng chỗ đã nhấn, nhấn chỗ khác thì căn giữa băng tại con trỏ, và cả hai tiếp tục thành cú kéo cho tới khi nhả chuột, kể cả ngoài dải (con trỏ được coi như ở điểm gần nhất của dải, nên không gì khác phản ứng, không chọn chữ và không mở hover). Một hàm thuần, `MiniScale` trong `lotus.core`, ánh xạ con trỏ sang độ cuộn cho cú nhấn, cú kéo và việc vẽ băng; trạng thái nắm nằm trong `Area` của editor. File có bản thu nhỏ cao hơn dải thì chỉ hiện một cửa sổ trượt theo editor, và cú kéo đi theo cửa sổ đó.
- Ảnh (2026-12-02, xem `docs/research/pictures.vi.md`): `Node.Picture` (`ui.picture(image)`) hiển thị một `Image`, giá trị giữ các byte đã mã hoá cùng định dạng và kích thước pixel đọc từ header bằng Java thuần (`Image.of`: PNG, JPEG, GIF, WebP, BMP; không bao giờ ném ngoại lệ), nên layout tính được kích thước mà không cần giải mã. Tạo ảnh một lần ở chỗ đọc file và giữ trong state. Layout giữ tỉ lệ khi một cạnh để tự do; `Layout.fit` vẽ ảnh trong hộp, ở giữa (`CONTAIN` hoặc `SCALE_DOWN`). Renderer giải mã mỗi instance một lần, giải phóng khi chương trình bỏ nó (weak reference) và giới hạn cache; ảnh không giải mã được là một ô mờ, không bao giờ là ngoại lệ.
- Cửa sổ (2026-12-02): JWM (JetBrains Window Management) lo cửa sổ và input, backend GPU của Skia lo vẽ, nằm trong `lotus.desktop`. Host headless và host có cửa sổ chạy cùng một `Loop` và state machine `Interaction`.
- Cuộn (2026-12-02): `scrollY(START | END)` trên một cột; độ cuộn là state của runtime trong `Interaction` (theo `NodeId`), áp dụng sau layout và trước hit-test và paint, `view` không bao giờ thấy. `END` bám theo nội dung mới khi người dùng đang ở cuối.
- Bàn phím (2026-12-02): phím tắt là dữ liệu gắn trên box (`onKey("mod-s", msg)`, đi lên từ node đang focus), focus là một `NodeId` do runtime giữ, ô nhập là controlled và runtime giữ con trỏ soạn thảo, vùng chọn và chuỗi đang gõ của bộ gõ. Ưu tiên quy ước macOS (`mod` = Command, phím soạn thảo ⌥/⌘).
- Git (2026-12-02, xem `docs/research/git.vi.md`): Lotuspad chạy git dòng lệnh đã cài trên máy và đọc các định dạng dành cho máy của nó (porcelain v2 với `-z`); không dùng JGit. Giá trị và parser là thuần trong `lotus.git` (`Git`, `Patch`, `Gutter`), hiệu ứng đi qua `GitPort` từ command. Lệnh đọc truyền `--no-optional-locks`; cần git 2.36 trở lên. Task 4.3 (2026-12-02): Lotuspad hiện git bên cạnh văn bản. Thanh diff ở lề của editor là `editor.gutterMarks(List<GutterMark>)` (một tính năng chung của node editor: các khoảng dòng kèm màu do view chọn, vẽ trong chỗ trống sẵn có của lề nên văn bản không bao giờ dịch, kèm vạch trong minimap; `GutterMark` trong `lotus.api`, `Interaction.Bar` trong view đã vẽ, liệt kê trong tree dump dạng `gutterMarks=from..to=#màu`). Gốc so sánh là văn bản của file trong HEAD (`GitPort.show`), đọc một lần cho mỗi file và đọc lại khi HEAD đổi; dấu đi theo từng lần sửa ngay lập tức (`Gutter.follow`, trên các dòng không tính dòng trống sau dấu xuống dòng cuối) và ngừng gõ 300 ms thì làm chúng chính xác bằng diff theo dòng trong một command (`Changes.marks`, `lotus.agent.Diff` sang `Patch.of` sang `Gutter.marks`); không bao giờ hỏi git mỗi lần nhấn phím. File mà HEAD không có thì hiện mọi dòng là thêm khi status nói nó chưa theo dõi hoặc đã add, không hiện gì khi nó bị bỏ qua hoặc kho chưa có commit; không có kho, không có git, lỗi, file nhị phân hoặc file trên 2 triệu ký tự thì không hiện gì và không nói gì. Panel thư mục tô tên theo `Git.tints` (một `git status --ignored` cho mỗi kho, chạy bởi máy trạng thái thuần `Changes.Run`: tối đa một lệnh cùng lúc, một loạt yêu cầu chỉ để lại một lần chạy nữa chứ không mỗi yêu cầu một lần; hỏi khi khởi động, khi thư mục đổi, khi watcher gửi `Changed`, sau khi lưu), đường dẫn bị bỏ qua thì mờ và không tô thư mục chứa nó; watcher cũng theo dõi thư mục `.git` của kho và `.git/refs/heads` (`Changes.gitFolders`; thư mục mà file `.git` của một worktree liên kết trỏ tới), nên commit, checkout hay stage đều làm đọc lại status. State là `Changes.State` nằm trong `Projects.State`; port là `Pad.Env.git`, `GitCli` tìm trong `PATH` của login shell như các language server (`Lotuspad.git`).
- Tiến trình (2026-12-02, xem `docs/research/pty.vi.md`): pseudo-terminal qua Foreign Function API (`posix_openpt` và `posix_spawn` với `POSIX_SPAWN_SETSID` trên macOS và Linux, ConPTY trên Windows), không dùng pty4j và không có thư viện native riêng. Không bao giờ `fork` trong JVM. Tiến trình được dùng qua `ProcessPort` trong `lotus.process`, theo một `ProcessId` do model chọn; sự kiện của chúng (`Started`, `Output` là byte thô, `Ended`) đến qua `Cmd.stream`.
- Lệnh (2026-12-02, xem `docs/research/command-registry.md`): một lệnh là dữ liệu (`Command`: id, tiêu đề, nhóm, và hoặc một hàm từ state ra `Optional<Msg>`, hoặc một phím tắt mà ô text đang focus tự xử lý); phím là một `Keymap` riêng gồm các luật theo context, key map của người dùng chồng lên (`defaults.then(user)`); một `CommandRegistry` cho ra binding `onKey`, thanh menu và palette, còn `problems` kiểm tra tham chiếu và xung đột phím trên mọi nền tảng. Palette (⇧⌘P, Ctrl+Shift+P; `Palette`, một lớp phủ lên cả hai view) liệt kê các lệnh `Send` có message trong state, không bao giờ chính nó, kèm phím viết theo cách của nền tảng, và khi ô rỗng thì các lệnh vừa chạy đứng trước (giữ trong model); lệnh `Press` bị bỏ cho tới khi chương trình bấm được phím cho ô đang focus (xem các câu hỏi mở). Ô nhập và cửa sổ các dòng của nó là `Picking`, dùng chung với các picker ký hiệu. Nằm trong `lotus.pad` cho tới khi có chương trình thứ hai cần đến.

## Module

| Module | Vai trò | Kiểu | Trạng thái |
|---|---|---|---|
| `lotus.api` | `Node`, `Ui`, `Style`, `Cmd`, `Next`, `Program`, `Result`, `Image` (byte, định dạng và kích thước của một ảnh, đọc từ header): kiểu công khai | FP | đã có |
| `lotus.motion` | `Spring(duration, bounce)`, `Track` (vị trí và vận tốc chính xác, đổi đích giữ cả hai) | FP | đã có |
| `lotus.process` | Tiến trình trên pseudo-terminal hoặc pipe: `ProcessPort` (chạy, ghi, đổi kích thước, dừng, sổ các tiến trình đang chạy), `Launch`, `ProcessEvent`, `Exit`, `ProcessState`, `OutputTail` | Giá trị FP + port OOP | đã có port và luật; phần chạy thật còn trong kế hoạch |
| `lotus.core` | Layout flexbox, hit-test, xuất cây, `Loop` dùng chung (Model-Update-View, command chạy ngay hoặc trên virtual thread), state machine `Interaction` (chuột, focus, phím tắt, soạn thảo kèm bộ gõ IME, cuộn), host headless, và trong `lotus.core.vt` bộ phân tích VT thuần cùng màn hình cho terminal (`VtParser`, `Screen`, `Terminal`; byte vào, màn hình bất biến ra; tài liệu package liệt kê các chuỗi được hỗ trợ) (đã có); diff theo key (dự kiến) | FP lõi + runtime OOP | có một phần |
| `lotus.kit` | Design system Auvyx: token `Theme`, thang chữ `Type`, component `Kit`, font đóng gói (OFL, xem `lotus-kit/NOTICE`), `SyntaxTheme` (theme của TextMate và VS Code) | FP | đã có |
| `lotus.render` | Skia (Skija 0.143.18): đo chữ, vẽ (ảnh được giải mã một lần và giữ lại, `PictureCache`), chụp PNG | OOP, mutation cục bộ | đã có |
| `lotus.desktop` | Cửa sổ thật: JWM 0.4.25 lo cửa sổ và input, Skia vẽ trên GPU; `Desktop.run(program, options, text)` | Vỏ OOP | đã có (chuột, bàn phím, clipboard, IME) |
| `lotus.examples` | App mẫu (counter, agent panel), `Gallery` render chúng ra PNG, và `DesktopDemo` mở chúng trong cửa sổ | View FP | đã có |
| `lotus.git` (`lotus-git`) | Git dưới dạng giá trị: `Git` (status, màu cây thư mục, nhánh, worktree, blame, và tham số mà mỗi parser đọc), `Patch` (các hunk của một file: parse, in ra cho `git apply`, áp dụng, dựng từ diff theo dòng), `Gutter` (dấu diff đi theo các lần sửa), và interface `GitPort`; `GitCli`, engine chạy git dòng lệnh (chỉ đọc); một test spike chạy git thật | Lõi FP + interface port + engine OOP | đã có (ghi dự kiến, task 4.4) |
| `lotus.agent` (`lotus-agent`) | Coding agent: model phiên thuần (`AgentEvent`, `Session`, `SessionCodec`, `FileChange`, `Diff`) và cầu nối AgentScope (`lotus.agent.scope.Agents`, `ProjectTools`, `WebTools`, `AgentSettings`, `ConsoleLogin` cho tài khoản Anthropic Console qua `ant auth`), và công cụ dòng lệnh Codex của OpenAI làm backend thứ hai (`lotus.agent.codex`: `CodexEvents` thuần, trình chạy `Codex`) | lõi FP + cầu nối OOP | đã có |
| `lotus.pad` | Lotuspad, một harness cho agent (phiên, thẻ tool, duyệt, diff trong dialog) và trình soạn thảo kiểu Notepad++: thanh tiêu đề tự vẽ với tab dạng viên thuốc và menu bar trên macOS, mở lại thư mục lần trước (⌘O để mở thư mục khác), panel thư mục có icon và theo dõi ổ đĩa (`FolderWatcher`), tab xem trước (chữ nghiêng cho tới khi nhấp đúp hoặc sửa), menu chuột phải (`Menus`), sidebar và panel bên phải đổi được độ rộng, kéo quá nhỏ thì đóng lại, ô chat kiểu Claude (nhiều dòng, danh sách, menu +, chế độ, model và effort, vòng context), tab phiên với menu History, panel dự án (branch git và worktree, `Projects`), và panel bên phải (context, thay đổi, hoặc cuộc hội thoại bên cạnh code), thông báo (`Toasts`), cài đặt font workbench, language server qua LSP4J (`LspClients`, cùng `Lsp` và `Code` thuần: lỗi, gợi ý hoàn thành, hover (thẻ ở lại khi chuột còn trên chữ hoặc trên thẻ, cuộn được, hiện Markdown qua bộ đọc thuần `Markdown` và mở liên kết: `file:` tới đúng dòng qua đường của Go to Definition, `http(s):` trong trình duyệt), định nghĩa, triển khai, định nghĩa kiểu, trợ giúp chữ ký, đánh dấu các chỗ dùng cùng ký hiệu, tham chiếu, đổi tên có kiểm tra trước, code action và quick fix, ký hiệu trong file (⇧⌘O) và trong dự án (⌘T) qua bộ chọn `Symbols`, định dạng, ⌘-nhấp (Ctrl-nhấp trên Windows và Linux) vào một tên như Go to Definition, tên được gạch chân trong lúc giữ phím; quay lại và đi tới; chỉnh sửa nhiều file là một `Lsp.WorkspaceEdit` thuần, áp dụng trong bộ nhớ cho tài liệu đang mở và lên ổ đĩa từng byte cho các file còn lại, cách đếm dòng của giao thức bỏ qua dấu thứ tự byte; chỉnh sửa do chính server yêu cầu bị từ chối khi nó nêu phiên bản cũ hơn phiên bản gửi lần cuối), minimap, thanh diff ở lề và màu trạng thái ở panel thư mục (`Changes`), tab chứa văn bản, ảnh hoặc file nó không hiển thị được (`Pad.Tab`: `Doc`, `Picture`, `Other`, do `Disk.read` phân biệt theo byte của file; lệnh cho văn bản nhận một `Doc`), ⌘P, tìm và thay thế, tô màu cú pháp với theme TextMate nhập vào (⇧⌘T), thụt lề thông minh và đường kẻ thụt lề, thanh trạng thái, command palette (⇧⌘P), ⌘Q an toàn (`lotus.pad.Lotuspad [thư mục] [--dark] [--syntax theme]`) | View FP, việc đọc ghi file là `Cmd` | đã có |
| `lotus.platform` | Phần JWM còn thiếu: accessibility | OOP | dự kiến |

`lotus.api`, `lotus.motion`, `lotus.process` và `lotus.core` chỉ được `requires java.base` (và lẫn nhau); `lotus.api` đọc `lotus.motion` để dùng `Spring`.

## Build

Maven 3.9 với JDK 25 trên `JAVA_HOME`. Setup script của môi trường cloud `lotus-ui` cài Temurin 25 vào `/opt/jdk-25`:

```bash
JAVA_HOME=/opt/jdk-25 mvn -q verify
```

Trên Linux, Skia cần `libEGL.so.1` (`apt-get install -y libegl1`). Render các ví dụ ra PNG sau khi chạy `mvn -q install -DskipTests`:

```bash
mvn -q -pl lotus-examples dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

```bash
/opt/jdk-25/bin/java --enable-native-access=ALL-UNNAMED -cp "lotus-examples/target/classes:$(cat lotus-examples/target/cp.txt)" lotus.examples.Gallery target/gallery
```

Mở một ví dụ trong cửa sổ thật (JWM; Metal trên macOS, Direct3D 12 trên Windows, OpenGL trên Linux; `-Dlotus.backend=metal|direct3d|opengl|raster` để chọn khác, dù raster từng bị crash dưới Xvfb). Tham số: `counter`, hoặc bỏ trống để mở agent panel, kèm `--dark` và `--auvyx-fonts`; `-Dlotus.reduceMotion=true` tắt animation:

```bash
/opt/jdk-25/bin/java --enable-native-access=ALL-UNNAMED -cp "lotus-examples/target/classes:$(cat lotus-examples/target/cp.txt)" lotus.examples.DesktopDemo counter
```

Khi không có màn hình (container cloud), chạy dưới Xvfb: `xvfb-run -a -s "-screen 0 1280x800x24"`, click bằng `xdotool mousemove X Y click 1` (cửa sổ nằm ở 0,0, toạ độ lấy từ tree dump) và chụp màn hình bằng `import -window root`. Trên Linux, cửa sổ cần `libgl1 libglx-mesa0 libgl1-mesa-dri libopengl0`; Xvfb, xdotool và ImageMagick chỉ dùng cho bước kiểm tra này.

Build `Lotuspad.app` cho macOS (kèm runtime Temurin 25 và icon riêng; chưa ký) sau `mvn -q install -DskipTests`: `lotus-pad/packaging/macos/build-app.sh arm64 target/dist` (hoặc `x64`).

Chạy Lotuspad trên một thư mục (build trước; trên macOS JWM có thể cần `-XstartOnFirstThread`):

```bash
mvn -q -pl lotus-pad dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

```bash
/opt/jdk-25/bin/java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.Lotuspad .
```

Xem các file PNG trước khi coi một thay đổi UI là xong.

Mỗi module Maven là một module JPMS (`src/main/java/module-info.java`). Test dùng JUnit 5, jqwik và AssertJ, chạy trên class path.

## Làm việc với repo

Trước mỗi việc: `git fetch origin main` và làm trên code mới nhất. Trước khi push, fetch lại; nếu main đã đổi thì rebase.
