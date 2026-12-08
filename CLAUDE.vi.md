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
   | Mọi thứ chạy theo frame, theo event hay theo message được stream: view, runtime, layout, cache, buffer | `performance` |

3. **Lõi FP, vỏ OOP.** `update`, `view`, `layout`, `diff` là hàm thuần. Tài nguyên native và event loop là object đóng gói.
4. **Mỗi luật có một property test** (jqwik). Code lõi không merge nếu thiếu test.
5. Khi review, chạy checklist ở cuối mỗi skill liên quan.
6. **Tài liệu song ngữ.** `SKILL.md`, `CLAUDE.md`, `README.md` và `docs/**/*.md` viết bằng tiếng Anh (agent đọc). Mỗi file có bản tiếng Việt để đọc nằm cạnh (`*.vi.md`). Sửa bản nào thì sửa cả bản kia trong cùng commit.
7. **Chi phí không tăng theo độ dài phiên.** Một bước, một frame hay một từ được stream không được tốn hơn khi transcript hoặc cây dài gấp mười. Nạp `performance` cho mọi thay đổi trên các đường đó và ghi số `LongBench` trước và sau.
8. **Subagent được giao model vừa với việc.** Chỉ giao việc có brief rõ ràng (các file, skill cần nạp, luật cần giữ, cần báo lại gì). Chọn model theo thứ việc cần:

   | Việc | Model |
   |---|---|
   | Thiết kế, ADR, thay đổi xuyên module, đọc profile rồi quyết định, lỗi khó, review đường nóng | model lớn nhất, hoặc giữ ở session chính |
   | Thay đổi đã đặc tả rõ trong một đến ba file, test cho các luật đã cho, bản `*.vi.md` từ bản tiếng Anh đã xong, cập nhật tài liệu từ một diff có sẵn | model cỡ vừa |
   | Tìm nơi dùng một thứ, liệt kê file, đọc log, chạy benchmark hoặc test rồi báo số | model nhỏ và nhanh nhất (agent explore chỉ đọc) |

   Subagent không push lên `main`. Session chính đọc diff của nó, chạy test rồi commit.
9. **Ít comment, chỉ ở mức trừu tượng.** Viết Javadoc cho kiểu và cho phương thức public hoặc khó hiểu: nó là gì, luật của nó, hợp đồng của nó. Thân phương thức không có comment; để tên, kiểu hoặc test nói thay. Comment, tài liệu và research chỉ ghi điều đã quyết định, không ghi ý tưởng đến từ đâu hay sản phẩm nào làm giống vậy; chỉ ghi nhận các dự án khác ở mục Cảm hứng của README.
 
## Quyết định

Mỗi quyết định là một ADR trong `docs/adr/`. Tìm ADR của một vùng trong mục lục [`docs/adr/README.vi.md`](docs/adr/README.vi.md) và đọc nó trước khi sửa vùng đó; quyết định mới hoặc thay đổi là một ADR (cả hai ngôn ngữ) cùng hàng của nó trong mục lục, trong cùng một commit.

## Module

| Module | Vai trò | Kiểu | Trạng thái |
|---|---|---|---|
| `lotus.api` | `Node`, `Ui`, `Style`, `Cmd`, `Next`, `Program`, `Result`, `Image` (byte, định dạng và kích thước của một ảnh, đọc từ header), `Cells` (nội dung một `Node.Grid` hiển thị), `Offstage` và `Cycle` (cách một box đi vào, đi ra và tự chuyển động), `Cursor` (hình dạng con trỏ chuột trên một box), `Viewport` (dòng trên cùng của editor và các vùng gập đang đóng), `Drawing` (một hình vẽ vector gồm các đường và nhãn một dòng, hiện bằng `Node.Drawing` theo kích thước của nó, thu nhỏ cả khối cho vừa bề ngang được cấp), `Inlay` và `Paints` (text editor vẽ bên trong một dòng, style đặt lên các dải của nó): kiểu công khai | FP | đã có |
| `lotus.motion` | `Spring(duration, bounce)`, `Track` (vị trí và vận tốc chính xác, đổi đích giữ cả hai) | FP | đã có |
| `lotus.process` | Tiến trình trên pseudo-terminal hoặc pipe: `ProcessPort` (chạy, ghi, đổi kích thước, dừng, sổ các tiến trình đang chạy), `Launch`, `ProcessEvent`, `Exit`, `ProcessState`, `OutputTail`; `PipeProcesses`, cổng chạy bằng pipe, nơi các lệnh nền của agent chạy; `PtyProcesses`, pseudo-terminal trên macOS và Linux; `Processes`, gộp hai cổng làm một | Giá trị FP + port OOP | đã có (ConPTY dự kiến) |
| `lotus.core` | Layout flexbox, hit-test, xuất cây, `Loop` dùng chung (Model-Update-View, command chạy ngay hoặc trên virtual thread), state machine `Interaction` (chuột, focus, phím tắt, soạn thảo kèm bộ gõ IME, cuộn, chuyển động với `Stage`: box đi vào, bóng ma đi ra, cycle), host headless, và trong `lotus.core.vt` bộ phân tích VT thuần cùng màn hình cho terminal (`VtParser`, `Screen`, `Terminal`; byte vào, màn hình bất biến ra; tài liệu package liệt kê các chuỗi được hỗ trợ), `TermCells`, `TermKeys` và `TermFind` (tìm trong scrollback và màn hình), và `Grids`, tính kích thước cho `Node.Grid`, và cây accessibility (`AccessTree`, `Interaction.Read`, ADR 0073) (đã có); diff theo key (dự kiến) | FP lõi + runtime OOP | có một phần |
| `lotus.kit` | Design system Auvyx và các look: token `Theme`, thang chữ `Type`, component `Kit`, font đóng gói (OFL, xem `lotus-kit/NOTICE`), `SyntaxTheme` (theme của TextMate và VS Code), `Look`, `VsTheme` và `Colors` (theme VS Code thành look, độ tương phản), `Motion` (lò xo, khoảng cách và chu kỳ của kit), `Spinners` (icon chờ dạng flipbook) | FP | đã có |
| `lotus.a2ui` (`lotus-a2ui`) | Surface A2UI v0.9 dạng giá trị và view: `Surface` (gộp thông điệp thành một surface), `Data` (model theo JSON pointer), `Functions` (các hàm prop có thể gọi: định dạng, kiểm tra, logic), `SurfaceView` (vẽ bằng `lotus.kit`), `Charts` (cột, đường, tròn thành một `Drawing`), `Signal` (thao tác của người dùng); chỉ cần `lotus.kit` | FP | đã có |
| `lotus.render` | Skia (Skija 0.143.18): đo chữ, vẽ (ảnh được giải mã một lần và giữ lại, `PictureCache`), chụp PNG | OOP, mutation cục bộ | đã có |
| `lotus.jwm` (`lotus-jwm`) | JWM 0.4.25 giữ trong repo: cửa sổ, input, display link và các layer GPU; thư viện macOS build từ `native/` (ADR 0069) | OOP theo upstream | đã có |
| `lotus.desktop` | Cửa sổ thật: JWM (`lotus.jwm`) lo cửa sổ và input, Skia vẽ trên GPU (trên macOS một render thread phát lại từng frame đã ghi, ADR 0070); `Desktop.run(program, options, text)`; trình đọc màn hình qua AccessKit (`AccessKit`, `AccessUpdate`, `AccessBridge`, `Win32`, ADR 0073): VoiceOver, Narrator, Orca | Vỏ OOP | đã có (chuột, bàn phím, clipboard, IME, cầu nối trình đọc màn hình) |
| `lotus.examples` | App mẫu (counter, agent panel), `Gallery` render chúng ra PNG, và `DesktopDemo` mở chúng trong cửa sổ | View FP | đã có |
| `lotus.git` (`lotus-git`) | Git dưới dạng giá trị: `Git` (status, màu cây thư mục, nhánh, worktree, blame, và tham số mà mỗi parser đọc), `Patch` (các hunk của một file: parse, in ra cho `git apply`, áp dụng, dựng từ diff theo dòng), `Gutter` (dấu diff đi theo các lần sửa), và interface `GitPort`; `GitCli`, engine chạy git dòng lệnh (đọc, và ghi mỗi repository một lệnh một lúc); `Permalink` (liên kết tới các dòng của một file trên GitHub, GitLab hoặc Bitbucket từ địa chỉ remote, commit, đường dẫn và các dòng), đọc remote của repository và lịch sử của file (`Git.remotes`, `Git.history`, giới hạn 100 commit); một test spike chạy git thật | Lõi FP + interface port + engine OOP | đã có |
| `lotus.agent` (`lotus-agent`) | Coding agent: model phiên thuần (`AgentEvent`, `Session`, `SessionCodec`, `FileChange`, `Diff`) và cầu nối AgentScope (`lotus.agent.scope.Agents` trên `HarnessAgent`: `Harness`, `Memories`, `WindowGuard`; `ProjectTools`, `WebTools`, `AgentSettings`, `ConsoleLogin` cho tài khoản Anthropic Console qua `ant auth`; `Services`, các dịch vụ tương thích OpenAI có tên, và `Catalog`, danh sách model của một dịch vụ, đọc bằng hàm thuần và lấy qua HTTPS; key giữ theo host trong `AgentSettings.keys`, luật: sang dịch vụ khác rồi quay lại thì được lại key cũ), và công cụ dòng lệnh Codex của OpenAI làm backend thứ hai (`lotus.agent.codex`: `CodexEvents` và `AppServerEvents` thuần, trình chạy `Codex` và `CodexServer`, cái biết dừng lại hỏi; trạng thái đăng nhập và các model của nó được hỏi từ một `codex app-server` chạy ngắn, `account/read` và `model/list`, và hiện trong Settings), và công cụ dòng lệnh Claude Code của Anthropic làm backend thứ ba (`lotus.agent.claude`: `ClaudeEvents` và `Control` thuần, trình chạy `ClaudeCode`, một tiến trình stream-json cho mỗi phiên, biết dừng lại hỏi; `AskUserQuestion` của nó là `lotus.agent.Questions` thuần, người dùng trả lời trên `QuestionCard` của Lotuspad, ADR 0086), và server riêng của OpenCode làm backend thứ tư (`lotus.agent.opencode`, ADR 0083: `OpenCodeEvents` và `SignIn` thuần, trình chạy `OpenCode` trên `opencode serve` ở loopback với mật khẩu nó in ra, chỉ giữ trong bộ nhớ, session, sự kiện và yêu cầu cấp quyền thành thẻ xin duyệt; đăng nhập bằng trình duyệt là của chính OpenCode, và Lotuspad không bao giờ đọc credential của nó), và một bộ thiết lập cho mọi provider (`lotus.agent.setup`, ADR 0082: `Switches` theo đích là một monoid của các lớp, `Import` và `Ledger` nhập một lần từ Claude Code và Codex, `Effective` và `Projection` trao cho mỗi lần chạy MCP server, plugin, skill và subagent của nó; `SetupStore`, `Importer`, `RunFolder`), và bí mật của MCP server được giữ ngoài file (ADR 0095: `lotus.agent.secrets.Secrets`, keyring của hệ thống qua FFM hoặc `secrets.json` mode 600; `References` được giải khi lần chạy bắt đầu; phạm vi `McpScope`; `McpProbe` thử server bằng client của agent) | lõi FP + cầu nối OOP | đã có |
| `lotus.pad` | Lotuspad (lõi Model-Update-View ở `lotus.pad`; các thư viện nó dùng ở package con `lsp`, `syntax`, `text`, `markdown`, `diff`, `files`, `look`, `commands`, `terminal` và `agent`, không package nào trong đó nhắc tới kiểu của package gốc, ADR 0089), một harness cho agent (phiên, thẻ tool, duyệt, diff trong dialog) và trình soạn thảo kiểu Notepad++: thanh tiêu đề tự vẽ với tab dạng viên thuốc và menu bar trên macOS, mở lại thư mục lần trước (⌘O để mở thư mục khác), panel thư mục có icon và theo dõi ổ đĩa (`FolderWatcher`), đọc như một dự án: module, thư mục mã nguồn và test, gộp package, loại của các kiểu Java, Kotlin trong cây và trên tab (`Tree`, ADR 0091), và dưới mỗi dự án một dòng External Libraries gập chứa các thư viện của nó (module và SDK của Go, package Node với `node_modules` ẩn khỏi danh sách tệp, crate Cargo, venv Python; `files.Libraries`, `files.Ecosystems`, ADR 0098), tệp trong đó mở ở chế độ chỉ đọc, tab xem trước (chữ nghiêng cho tới khi nhấp đúp hoặc sửa), menu chuột phải (`Menus`), sidebar và panel bên phải đổi được độ rộng, kéo quá nhỏ thì đóng lại, Settings › Skills & MCP (`SetupView`: mọi MCP server, plugin, skill, command và subagent cùng nguồn của nó và một công tắc cho mỗi provider, global hoặc theo dự án, ADR 0082), ô chat kiểu Claude (nhiều dòng, danh sách, menu +, chế độ, model và effort, vòng context), tab phiên với menu History, gom nhóm theo việc ai khởi động ai (`TabGroups`, ADR 0087: một chip để gập, kéo và tách nhóm), session có worktree đã bị xoá thì chỉ đọc, panel dự án (branch git và worktree, `Projects`), và panel bên phải (context, thay đổi, hoặc cuộc hội thoại bên cạnh code), thông báo (`Toasts`) và alert hỏi trước những thao tác khó hoàn tác (`Alerts`, ADR 0085), cài đặt font workbench, language server qua LSP4J (`LspClients`, cấu hình theo từng ngôn ngữ bằng `~/.lotuspad/servers.json` và `.lotuspad/servers.json` của dự án, đọc chồng lên nhau từng trường: lệnh, tắt, settings, initialization options (`ServerConfig`, luật: render rồi parse cho lại chính nó, phép gộp là một monoid); một file chưa có server nào phục vụ được thì, nếu ngôn ngữ là Java, Scala hay Kotlin, được phục vụ bằng server do Lotuspad tự tải (`Servers`, `ManagedServers`, trang Language servers trong Settings), còn không thì báo một lần kèm nút Install, chạy dòng lệnh cài của nền tảng trong một tab terminal (hoặc, với rust-analyzer và clangd, tự tải), và một lệnh kết thúc tốt sẽ mở lại các file đó; Restart Language Servers và việc lưu một `servers.json` khởi động lại chúng; cùng `Lsp` và `Code` thuần: lỗi, gợi ý hoàn thành, hover (thẻ ở lại khi chuột còn trên chữ hoặc trên thẻ, cuộn được, hiện Markdown qua bộ đọc thuần `Markdown` và mở liên kết: `file:` tới đúng dòng qua đường của Go to Definition, `http(s):` trong trình duyệt), định nghĩa, khai báo, triển khai, định nghĩa kiểu, các lời gọi tới và đi (một tầng) và tham chiếu (thành một tab kết quả các đoạn trích nhóm theo file, `References`, `ReferencesView`; một lựa chọn ngắn các định nghĩa là popup tại con trỏ), trợ giúp chữ ký, đánh dấu các chỗ dùng cùng ký hiệu, đổi tên có kiểm tra trước, code action và quick fix, ký hiệu trong file (⇧⌘O) và trong dự án (⌘T) qua bộ chọn `Symbols`, định dạng và định dạng vùng chọn (`textDocument/rangeFormatting`, các dòng bị chạm), ⌘-nhấp (Ctrl-nhấp trên Windows và Linux) vào một tên như Go to Definition, tên được gạch chân trong lúc giữ phím, còn trên đường dẫn import (`ImportPaths`: Go, TS/JS, Python, các ngôn ngữ JVM, Rust, C/C++, C#, Swift và nhiều ngôn ngữ khác) thì gạch chân cả đường dẫn và đi tới package của nó, hoặc tới document link của server khi không có định nghĩa; quay lại và đi tới; chỉnh sửa nhiều file là một `Lsp.WorkspaceEdit` thuần, áp dụng trong bộ nhớ cho tài liệu đang mở và lên ổ đĩa từng byte cho các file còn lại, cách đếm dòng của giao thức bỏ qua dấu thứ tự byte; chỉnh sửa do chính server yêu cầu bị từ chối khi nó nêu phiên bản cũ hơn phiên bản gửi lần cuối), minimap, thanh diff ở lề và màu trạng thái ở panel thư mục (`Changes`), trang Git trong sidebar liệt kê thay đổi dạng danh sách hoặc cây (`GitTree`), theo nhóm, stage file và hunk, commit, đổi nhánh, fetch, pull, push hoặc publish, và hiện lịch sử cùng các file của mỗi commit (`GitPanel`), thanh hoạt động chứa các trang của sidebar ở màn hình Editor (`ActivityBar`), blame của dòng có caret sau chữ, commit của nó và Compare with HEAD (`Blame`), review cả một phiên với comment theo dòng gửi agent, commit các file của nó và pull request (`Review`), tab chứa văn bản, ảnh hoặc file nó không hiển thị được (`Pad.Tab`: `Doc`, `Picture`, `Other`, do `Disk.read` phân biệt theo byte của file; lệnh cho văn bản nhận một `Doc`), ⌘P, tìm và thay thế, tô màu cú pháp với theme TextMate nhập vào, theme màu từ extension cài từ `.vsix`, `.lotusext`, một thư mục hoặc Open VSX (`Extensions`, `Gallery`) và Select Color Theme có xem trước trực tiếp (`ThemePicker`, ⌘K ⌘T), thụt lề thông minh và đường kẻ thụt lề, thanh trạng thái, command palette (⇧⌘P), panel terminal nhiều tab (`Terminals`) và task runner (`Tasks`), tìm và thay thế toàn dự án trong trang Search của sidebar (`ProjectSearch`, ⇧⌘F; Replace All qua `Code.applyEdit`), lưu file có định dạng, cắt khoảng trắng cuối dòng và kết thúc bằng một dấu xuống dòng theo Settings hoặc `.editorconfig` của file (`Saves`, `EditorConfig`, `SaveFixes`), tự lưu và hot exit (`HotExit`: file chưa lưu được giữ khi thoát và mở lại ở lần chạy sau), chia pane (`Panes`: một cây pane trên danh sách tab duy nhất, được giữ khớp bởi `Panes.sync`; Split Right ⌘\\, mỗi pane một dải tab, thanh chia kéo được, kéo tab để sắp xếp hoặc sang pane khác), encoding (`Disk.decode`: UTF-16 theo mark, UTF-8, nếu không là Windows 1252; file được lưu bằng charset đã đọc nó, `Disk.encode` nêu tên ký tự không chứa được; Reopen hoặc Save with Encoding từ thanh trạng thái, `Encodings`), ⌘Q an toàn, và khôi phục không gian làm việc (`Workspace`: các tab phiên cùng bản nháp chưa gửi, các tab của trình soạn thảo với con trỏ, vị trí cuộn, vùng gập và ô chia, các khung và thư mục của terminal, lưu theo từng thư mục và đưa lại lúc khởi động trừ khi có `--fresh` hoặc cài đặt tắt) (`lotus.pad.Lotuspad [thư mục] [--dark] [--syntax theme] [--fresh]`) | View FP, việc đọc ghi file là `Cmd` | đã có |
| `lotus.platform` | Phần JWM còn thiếu: accessibility (ADR 0073: cây đã dựng trong `lotus.core`; cầu nối AccessKit trong `lotus.desktop` đã có cho macOS, Windows và Linux) | OOP | dự kiến |

`lotus.api`, `lotus.motion`, `lotus.process` và `lotus.core` chỉ được `requires java.base` (và lẫn nhau); `lotus.api` đọc `lotus.motion` để dùng `Spring`.

## Build

Maven 3.9 với JDK 25 trên `JAVA_HOME`. Setup script của môi trường cloud `lotus-ui` cài Temurin 25 vào `/opt/jdk-25`:

```bash
JAVA_HOME=/opt/jdk-25 mvn -q verify
```

Trên macOS, lần build biên dịch thư viện native của `lotus-jwm` (ADR 0069), cần command line tools của Xcode (`xcode-select --install`). Trên Linux, Skia cần `libEGL.so.1` (`apt-get install -y libegl1`), và các test chữ trong `lotus.render` đo các font đã cài: `fonts-inter fonts-jetbrains-mono fonts-dejavu-core fonts-dejavu-mono fonts-liberation fonts-noto-color-emoji` (CI cài chúng). Render các ví dụ ra PNG sau khi chạy `mvn -q install -DskipTests`:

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

Website nằm ở `site/` (HTML, CSS và JS thuần; thiết kế ở `site/DESIGN.md`), được Railway phục vụ (project `lotuspad-site`, service `site`, thư mục gốc `/site`, dựng tĩnh) ở https://lotus.auvyx.org/ (và https://site-production-8610aa95.up.railway.app/), dựng lại mỗi lần push lên main có chạm tới nó; nút tải dẫn tới file của bản release mới nhất, đọc từ `site/release.json` (workflow release ghi lên main sau khi phát hành; chỉ hỏi API của GitHub khi thiếu file đó), và Umami trong cùng project đếm lượt xem và lượt bấm tải (`site/DESIGN.md`, Analytics).

Build `Lotuspad.app` cho macOS (kèm runtime Temurin 25 và icon riêng; không ký trừ khi có `SIGN=1` hoặc `SIGN="identity"`, khi đó `sign-app.sh` ký nó: hardened runtime, `Lotuspad.entitlements`; bản phát hành được workflow phát hành ký bằng Developer ID và notarize, ADR 0081) sau `mvn -q install -DskipTests`: `lotus-pad/packaging/macos/build-app.sh arm64 target/dist` (hoặc `x64`). Mỗi gói đều mở app đã đóng xong một lần để tạo AOT cache (`lotus-pad/packaging/train-aot.sh`, cần màn hình, trên Linux dùng `xvfb-run`; app Mac chỉ tạo được trên Mac cùng CPU; `NO_AOT=1` bỏ bước này), và launcher đọc cache bằng `-XX:AOTCache`. Khi có Rust, `build-app.sh` và `app-image.sh` build thêm thư viện của AccessKit cho cầu nối trình đọc màn hình (`lotus-desktop/native/build-accesskit.sh`, ADR 0073); không có Rust thì app không hỗ trợ VoiceOver, Narrator hay Orca. Test của cầu nối chạy với thư viện do `LOTUS_ACCESSKIT` chỉ tới và bỏ qua khi không có; `AtSpiBridgeTest` còn cần một session bus và `pyatspi` (`dbus-run-session -- mvn …`, như CI chạy).
Bản Linux và Windows làm từ cùng một app image của jpackage (`lotus-pad/packaging/app-image.sh`: hai launcher `Lotuspad` và `lotus-agent`, runtime của jpackage giữ `bin/java` cho các language server được quản lý): `lotus-pad/packaging/linux/build-appimage.sh target/dist` tạo AppImage (`AppRun` mở Lotuspad, hoặc agent khi gọi `agent …` hay qua link tên `lotus-agent`; không có `appimagetool` thì để lại AppDir), `lotus-pad/packaging/windows/build-windows.sh target/dist` tạo bộ cài đặt dạng wizard cho Windows (`Lotuspad.iss`, Inno Setup 6: Program Files hoặc thư mục riêng của người dùng, mục trong Start menu, trình gỡ cài đặt) và file zip (Git Bash). jpackage chỉ build cho chính máy nó chạy, nên `.github/workflows/release.yml` build mỗi bản trên runner riêng và phát hành chúng khi có tag `v*`; `.github/workflows/ci.yml` chạy `mvn verify` trên các module mà thay đổi có thể làm hỏng và các module phụ thuộc vào chúng (`.github/scripts/affected-modules.sh`); thay đổi chỉ ở site, docs hay Markdown thì không chạy. Khi không có `--dark` hay `--light`, Lotuspad đọc chế độ sáng tối của desktop lúc mở (`Appearance`: `defaults`, `reg query`, `gsettings`).

Chạy Lotuspad trên một thư mục (build trước; trên macOS JWM có thể cần `-XstartOnFirstThread`):

```bash
mvn -q -pl lotus-pad dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

```bash
/opt/jdk-25/bin/java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.Lotuspad .
```

Xem các file PNG trước khi coi một thay đổi UI là xong.

Java được định dạng bằng google-java-format 2.0.0 (kiểu Google: thụt lề 2 dấu cách, 100 cột) qua Spotless, cấu hình trong `pom.xml` gốc: `mvn spotless:apply` định dạng mã nguồn và test của mọi module, `mvn spotless:check` kiểm tra chúng, và chạy `spotless:apply` trước khi commit (`verify` chưa bắt buộc). `.editorconfig` ở gốc nói điều tương tự cho trình soạn thảo. `.git-blame-ignore-revs` liệt kê các commit định dạng, `git blame` bỏ qua chúng (`git config blame.ignoreRevsFile .git-blame-ignore-revs`).

Mỗi module Maven là một module JPMS (`src/main/java/module-info.java`). Test dùng JUnit 5, jqwik và AssertJ, chạy trên class path. Test của Lotuspad giữ quy ước của macOS trên mọi máy (`-Dlotus.platform=mac` trong `lotus-pad/pom.xml`; `Platform.current()` đọc `lotus.platform` trước `os.name`): chúng điều khiển cửa sổ headless như một máy Mac, nên bảng phím cũng phải là của Mac. Test về phím của nền tảng khác thì truyền nền tảng đó một cách tường minh.

## Làm việc với repo

Trước mỗi việc: `git fetch origin main` và làm trên code mới nhất. Trước khi push, fetch lại; nếu main đã đổi thì rebase.
