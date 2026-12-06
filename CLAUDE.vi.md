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

Mỗi quyết định là một ADR trong [`docs/adr/`](docs/adr/README.vi.md): ngày, bối cảnh và toàn bộ quyết định. Đọc ADR của một vùng trước khi sửa nó. Quyết định mới hoặc thay đổi là một ADR (cả hai ngôn ngữ) cùng dòng của nó ở đây, trong cùng một commit; cách viết có trong mục lục.

- [0001 Mô hình runtime](docs/adr/0001-runtime-model.vi.md): cả hai kiểu handler (`Program.simple`, `Program.of`), flexbox tự viết trong `lotus.core`, Skia sau `lotus.render`.
- [0002 Animation](docs/adr/0002-animation.vi.md): spring của `lotus.motion`; runtime animate `transition`, `enter`/`exit` (bóng ma) và `cycle` (spin, pulse, shimmer); mọi thời lượng trong `lotus.kit.Motion`.
- [0003 Design system](docs/adr/0003-design-system.vi.md): view chỉ dùng token và component của `lotus.kit`; font thuộc về theme.
- [0004 Control](docs/adr/0004-controls.vi.md): một hình viên thuốc; `Kit.Size` đặt tên một hàng `Metrics`; cùng cỡ thì cùng chiều cao, bo góc và baseline.
- [0005 Hàng co](docs/adr/0005-rows-shrink.vi.md): `flex-shrink: 1`, không dưới min-content; `giveUp(n)` và `keepEnd()`.
- [0006 Chữ](docs/adr/0006-text.vi.md): glyph không hinting ở vị trí lẻ pixel; đoạn văn Skia ngắt dòng, `SkiaText` vẽ.
- [0007 Khung cửa sổ](docs/adr/0007-window-chrome.vi.md): icon vector (`Icons`, Lucide), thanh tiêu đề tự vẽ, menu bar macOS là dữ liệu (`MacApp`).
- [0008 Harness cho agent](docs/adr/0008-agent-harness.vi.md): `ReActAgent` của AgentScope với tool của ta trong `lotus-agent`; model phiên thuần sau `AgentPort`.
- [0009 Phiên trên đĩa](docs/adr/0009-sessions-on-disk.vi.md): `SessionCodec`, replay, checkpoint và rewind, review, nén, hàng đợi, plan, quyền, MCP, hook, skill, subagent, inline assist, đoán dòng, CLI và ACP, worktree; backend Codex và Claude Code. Stop được ưu tiên hơn các sự kiện Codex đang chờ và kết thúc trạng thái chờ duyệt.
- [0010 Editor](docs/adr/0010-editors.vi.md): dữ liệu `Indent` và `Syntax` (cặp, ngoặc, chú thích), scope TextMate, nhiều vùng chọn (`Multi`), wrap và fold (`DisplayMap`, `Folds`).
- [0011 Menu của editor](docs/adr/0011-editor-menu.vi.md): bốn nhóm của Zed; mục không dùng được thì vẫn hiện, bị tắt; phím lấy từ `PadCommands.keyLabel`.
- [0012 Command-click](docs/adr/0012-command-click.vi.md): `Assist.Links` và `Interaction.Held`; `Code.click` quyết định nhảy, liệt kê tham chiếu hay hiện popup.
- [0013 Minimap](docs/adr/0013-minimap.vi.md): nắm băng, hoặc nhấn để tới dòng dưới con trỏ, rồi kéo cả ra ngoài dải; `MiniScale`.
- [0014 Ảnh](docs/adr/0014-pictures.vi.md): `Node.Picture` của một `Image` đọc từ header; renderer giải mã một lần.
- [0015 Cửa sổ](docs/adr/0015-windows.vi.md): JWM và Skia trên GPU trong `lotus.desktop`; host headless và host cửa sổ dùng chung `Loop`.
- [0016 Cuộn](docs/adr/0016-scrolling.vi.md): độ cuộn là state của runtime theo `NodeId`; `END` bám theo nội dung mới; `scrollX` cuộn ngang (cây thư mục).
- [0017 Bàn phím](docs/adr/0017-keyboard.vi.md): phím tắt là dữ liệu trên box, focus nằm trong runtime, ô nhập được điều khiển.
- [0018 Git](docs/adr/0018-git.vi.md): git dòng lệnh với porcelain v2 sau `GitPort`; thanh ở lề, tô màu, trang Git (danh sách hoặc cây, nhóm, lịch sử, đồng bộ), blame, review.
- [0019 Tiến trình](docs/adr/0019-processes.vi.md): pty qua FFM API (`PtyProcesses`), `TermFeed` ngoài UI thread, `Node.Grid`, `Terminals`, `Tasks`. Bộ chọn task có thể chạy task trong tab terminal nền.
- [0020 Lệnh](docs/adr/0020-commands.vi.md): dữ liệu `Command`, `Keymap` được `~/.lotuspad/keymap` của người dùng phủ lên, một `CommandRegistry`, palette.
- [0021 Looks](docs/adr/0021-looks.vi.md): mặc định Light và Dark Modern của VS Code; `VsTheme` ánh xạ theme VS Code bất kỳ vào token; view không gọi tên màu.
- [0022 Hình dạng con trỏ chuột](docs/adr/0022-pointer-shapes.vi.md): `lotus.api.Cursor` qua `Style.cursor`; `Cursors.at`; `SetCursor` chỉ khi đổi.
- [0023 Mã nguồn thư viện](docs/adr/0023-library-sources.vi.md): định nghĩa ngoài dự án mở thành bản chỉ đọc trong `~/.lotuspad/sources` (`Library`, `classFileContents` của jdtls); server không đọc được nơi gốc của bản sao thì nhận bản sao như một file (`Library.askedAs`).
- [0024 Hover và nhấn](docs/adr/0024-hover-and-press.vi.md): lớp phủ `Kit.hover()` và `pressed()`; mọi thứ nhấn được đều có hover (`HoverLawTest`).
- [0025 Nút](docs/adr/0025-buttons.vi.md): nút phẳng: PRIMARY, SECONDARY (tonal), OUTLINE, GHOST; hàng Settings và thanh lưu.
- [0026 Liên kết với phím lệnh](docs/adr/0026-links-with-the-command-key.vi.md): lexer chọn tên, server xác nhận có định nghĩa (`Code.Answers`) rồi mới gạch chân.
- [0027 Độ rộng các panel](docs/adr/0027-panel-widths.vi.md): nội dung giữ `CONTENT_BASIS`; panel hai bên rộng cố định với `shrinkTo`; splitter kéo 1:1.
- [0028 Language server](docs/adr/0028-language-servers.vi.md): tìm trên `PATH` hoặc tự quản lý trong `~/.lotuspad/servers` (`ManagedServers`, `ServerSources`, `Archive`); `servers.json`.
- [0029 Chat của agent](docs/adr/0029-agent-chat.vi.md): `Style.selectable`, câu trả lời Markdown, những gì gập (`Chat`), một menu model tìm được (`ModelMenu`), các phần của panel phải, ô soạn xuống dòng, đưa lệnh xuống nền.
- [0030 Agent files](docs/adr/0030-agent-files.vi.md): panel phải giữ các thay đổi của phiên; mọi lối tới file agent tạo đều mở được nó.
- [0031 Context usage](docs/adr/0031-context-usage.vi.md): `AgentEvent.Usage` đúng như mỗi backend báo, không bịa; `ContextUse`; chip effort; giới hạn tài khoản (`AgentEvent.Limits`, `RateLimits`) và chi phí (`AgentEvent.Spent`, định dạng session 8) trong composer (`Spending`).
- [0032 Lề và hover](docs/adr/0032-gutter-and-hover.vi.md): thanh diff, số dòng, cột fold; tô hover sau 300 ms; câu trả lời được nhớ theo văn bản.
- [0033 Sub-agents](docs/adr/0033-sub-agents.vi.md): `AgentEvent.SubAgent` và `Within`, `Session.SubAgent` lồng nhau; thread của Codex, Task của Claude Code; `SubAgentsView`.
- [0034 Steering](docs/adr/0034-steering.vi.md): Enter trên phiên đang bận chờ phía trên ô soạn và lái khi agent chạy một lệnh, ⌘↩ xếp hàng, cả hai sửa được; `Session.Steer`; cách từng backend nhận.
- [0035 Phím](docs/adr/0035-keys.vi.md): phím tắt của Zed theo nền tảng (`ZedKeys`), chuỗi phím (`Chords`), context là box.
- [0036 Menu chuột phải](docs/adr/0036-context-menus.vi.md): `Anchor.placement`: tại con trỏ như macOS, chỉ lật khi buộc phải.
- [0037 Agent file viewer](docs/adr/0037-agent-file-viewer.vi.md): Tệp của Agent mở ở tab bên phải, và từng hunk liên kết đến Review changes với hàng đợi góp ý theo phiên.
- [0038 Tham chiếu](docs/adr/0038-references.vi.md): tab kết quả gồm các đoạn trích (`References`, `ReferencesView`), xem lướt ở pane bên; popup khi ít lựa chọn.
- [0039 Ổn định](docs/adr/0039-stability.vi.md): `Fault` theo từng pha, cây tốt gần nhất vẫn hiện; `Report` và `Watchdog`; giới hạn thời gian cho language server và backend; trường hợp nặng có chặn.
- [0040 Chi phí agent](docs/adr/0040-agent-cost.vi.md): `TokenBench`, cache theo nhà cung cấp (`Caching`), tool trả văn bản thuần, cắt instruction và output.
- [0041 Nén hội thoại và context](docs/adr/0041-compaction-and-context.vi.md): tóm tắt chạy nền khi tới ngưỡng của model (`Compaction`, `CompactAt`); một request mang gì (`Context`).
- [0042 Nút giữa chuột](docs/adr/0042-middle-button.vi.md): `onMiddlePress`; mọi tab đóng bằng nút này.
- [0043 Panel thư mục và các pane của trình soạn thảo](docs/adr/0043-folder-panel-and-editor-panes.vi.md): chọn hàng như Zed (`Picked`, `onPressHeld`), hỏi agent về các hàng, các pane của chế độ Editor, kéo để chia (`Panes.Zone`).
- [0044 Đóng tab và vùng chọn](docs/adr/0044-closing-and-selections.vi.md): đóng tab đã sửa thì hỏi (`Unsaved.Ask`); vùng chọn đánh dấu các chỗ trùng (`Occurrences`).
- [0045 Xem trước Markdown và Mermaid](docs/adr/0045-markdown-preview-and-mermaid.vi.md): tab `Pad.Preview` vẽ bằng `MarkdownView`; flowchart, sequence, class, state diagram, Gantt và pie chart Mermaid thành `Node.Drawing`, nhóm xếp như đồ thị lồng.
- [0046 Khôi phục không gian làm việc](docs/adr/0046-workspace-restore.vi.md): giá trị `Workspace` theo thư mục: tab, pane, caret, cuộn, fold, phiên, terminal và dự án đi theo phiên đang chọn. Hỗ trợ `--fresh`.
- [0047 Menu History](docs/adr/0047-history-menu.vi.md): phiên theo ngày (`SessionList`); file không đọc được là một hàng lặng.
- [0048 Thanh trạng thái](docs/adr/0048-status-bar.vi.md): dòng lặng của Zed (`StatusBar`): nút Projects, lỗi, hoạt động của server, caret; hạng nhường.
- [0049 Hunk diff tại chỗ](docs/adr/0049-inline-diff-hunks.vi.md): hàng `InlineBlock` trong editor; vạch ở lề mở thay đổi của nó (`Hunks`): stage, restore.
- [0050 Thanh hoạt động](docs/adr/0050-activity-bar.vi.md): cột trang sidebar của màn hình Editor (`ActivityBar`); mọi trang mới có icon ở đó.
- [0051 Khởi động](docs/adr/0051-startup.vi.md): các mốc `Startup` (`-Dlotus.startup=report|exit`) đo thời gian mở app; mỗi gói kèm một AOT cache tạo từ một lần mở (`train-aot.sh`); dùng ngay `PATH` đã lưu, font được làm ấm trên thread riêng; chưa sinh code lúc build.
- [0052 Chạy trên HarnessAgent](docs/adr/0052-harness-agent.vi.md): `HarnessAgent` bọc `ReActAgent`: hội thoại giữ trên đĩa (`Memories`), kết quả lớn ra file, chốt chặn khi gần đầy cửa sổ (`WindowGuard`).
- [0053 Outline](docs/adr/0053-outline.vi.md): trang sidebar liệt kê symbol của file đang hiện theo dạng cây (`Outline`): tô sáng symbol của con trỏ, nhấn để nhảy tới, gập được; ⇧⌘B.
- [0054 Tab Problems](docs/adr/0054-problems-tab.vi.md): các lỗi là một tab kết quả như project diagnostics của Zed (`Problems`): tiêu đề là số đếm, thông báo dưới dòng, lọc theo mức độ và nội dung, theo các server.
- [0055 Dán file và hình vào khung chat](docs/adr/0055-paste-into-chat.vi.md): phím dán trong khung soạn tin nhận file và hình đã copy (`Editor.onPasteFiles`, `lotus.desktop.Pasteboard`), được nhắc tới để hình đi dưới dạng ảnh.
- [0056 File đính kèm trong khung soạn tin](docs/adr/0056-composer-attachments.vi.md): các mention `@file` của draft thành chip trên chữ (`Mentions`, `HarnessView.attached`). Hình hiện thumbnail và giữ đường dẫn trong yêu cầu gửi cho agent. Nhấn chip để mở file hoặc nhấn X để bỏ.
- [0057 Tab cho diff](docs/adr/0057-diff-tabs.vi.md): dialog diff to hơn với **Open in New Tab** (`GitPanel.OpenInTab` mở một `Pad.Diff` chỉ đọc), và không có **Open in Editor** trong editor view.
- [0058 Cài đặt](docs/adr/0058-settings.vi.md): cài đặt là dữ liệu (`Setting`, `SettingsCatalog`, `Options`) trên các trang của Zed, có tìm kiếm; `settings.json` dùng key của Zed, của project đè của người dùng.
- [0059 Frame tăng dần](docs/adr/0059-incremental-frames.vi.md): cùng instance node là cùng layout (`Layout.measure` với `Measured` trước, `LayoutReuseLawsTest`); view memo các phần không đổi theo những gì chúng đọc (`HarnessView.PARTS`); frame không có state mới thì không vẽ gì; `Index`, một lượt đi cho mỗi cây đã layout.
- [0060 Phiên lưu theo khối](docs/adr/0060-sessions-saved-by-blocks.vi.md): định dạng 6 ghi mỗi text một lần và các phiên bản sau của một file thành các chỉnh sửa theo dòng (`TextDelta`); một phiên được ghi toàn bộ một lần cho mỗi lần chạy, rồi một khối những gì đã đổi cho mỗi lần lưu (`SessionCodec.append`, `SessionFiles`); khối bị cắt dở thì được bỏ qua; dòng cuối ghi tiêu đề và các số đếm.
- [0061 Transcript theo cửa sổ](docs/adr/0061-windowed-transcript.vi.md): `Style.windowed` đo mọi con có key của một cột trong box cuộn nhưng chỉ đặt những con gần phần đang hiện (`Windows`, `Measured.windows`); `Loop.window` layout lại cây không cần view khi cuộn vượt qua chúng; `Stage` không cho con nào quay lại vào hay ra.
- [0062 Inlay và paint](docs/adr/0062-inlays-and-paints.vi.md): `Inlay` là text bên trong một dòng không giữ index (caret bước qua nó, wrap đếm nó) và `Paints` đặt lên trên highlighter (`Runs`); `Decor` của Lotuspad hỏi server inlay hints và semantic tokens khi text đã yên, mang chúng qua các lần sửa, và ánh xạ type của token sang scope TextMate.
- [0063 Thanh công cụ của editor](docs/adr/0063-editor-toolbar.vi.md): breadcrumb (đường dẫn, rồi các symbol chứa caret, `Outline.path`) và quick action phía trên mỗi editor (`Toolbar`): Find, Inline Assist, menu Selection gồm các lệnh đã đăng ký (`Menus.registered`), Editor Controls là các cài đặt; `toolbar.*`.
- [0064 Ảnh phóng to được](docs/adr/0064-zoomable-pictures.vi.md): ảnh mở ở chế độ vừa khung; một thanh đổi bậc tỉ lệ (`Pictures.STEPS`), Fit và 100%, nhấp đúp để chuyển giữa chúng; phím zoom tác động lên tab ảnh; pinch hoặc ⌘ + wheel zoom mượt (`Box.onZoom`, `Pinch`, `Pinches`); tỉ lệ giữ theo đường dẫn (`Workspace.Live.zooms`), dùng chung cho tab ảnh và trình xem tệp của agent.
- [0065 Nút chạy](docs/adr/0065-run-buttons.vi.md): `GutterButton` đè lên số dòng nên text không dịch chuyển; `Runnables` tìm main và test (Java, Kotlin, Python, Go, Rust, JS/TS) rồi lập lệnh từ build quanh tệp (Maven, Gradle, Cargo, go, pytest, Vitest/Jest); lệnh chạy trong tab terminal và được giữ làm task gần nhất; `gutter.runnables`.
- [0066 Extension và theme màu](docs/adr/0066-extensions-and-themes.vi.md): manifest `package.json` của VS Code và `lotus-extension.json` (`ExtensionManifest`); cài vào `~/.lotuspad/extensions` (`Extensions.Folder`, `extensions.json`) từ `.vsix`, `.lotusext` hoặc một thư mục; chỉ theme màu, bỏ icon theme; Open VSX tìm kiếm, chi tiết và cài đặt có kiểm tra (`Gallery`); Select Color Theme ⌘K ⌘T với preview trực tiếp (`ThemePicker`).
- [0067 Plugin của agent](docs/adr/0067-agent-plugins.vi.md): plugin và marketplace theo dạng các agent khác dùng chung (`Plugins`), lưu trong `~/.lotuspad/plugins` (`PluginStore`, `PluginIndex`, `PluginStore.add` cho `owner/repo`, một địa chỉ git hoặc một thư mục); mục Customize của panel bên phải (`AgentSetup`) liệt kê và bật tắt chúng, và menu + của nó thêm một MCP server vào `mcp.json` (`McpServers.put`, `Json.render`), một skill, command hoặc subagent từ mẫu (`NewParts`), hoặc một plugin.
- [0068 Cuộc trò chuyện của riêng backend](docs/adr/0068-backend-conversations.vi.md): phiên giữ id mà backend đang chạy nó biết cuộc trò chuyện bằng (`Session.Backend`, được `AgentEvent.Backend` báo) và resume nó sau khi mở lại thay vì được kể lại cuộc trò chuyện (`Outgoing`, `Outgoing.resumes`); cuộc trò chuyện backend đã mất, hay phiên mà backend khác chạy lần cuối, được kể lại bằng replay; format 7 ghi nó, và kết quả của Task là báo cáo của sub-agent (`Session.REPORT`).
- [0069 JWM của riêng mình](docs/adr/0069-our-own-jwm.vi.md): mã nguồn Java và native của JWM 0.4.25 trong `lotus-jwm` (module `lotus.jwm`); thư viện macOS build từ `native/` trong mọi lần build trên Mac (`native/build-macos.sh`, command line tools của Xcode), thư viện Windows và Linux giải nén từ jar đã phát hành.
- [0070 Render thread trên macOS](docs/adr/0070-render-thread.vi.md): UI thread ghi mỗi frame thành một `Picture`; thread `lotus-render` phát lại nó vào một drawable và present, mới nhất trước (`Presenter`, luật trong `PresenterLawsTest`; `MetalLayer`, context GPU dưới một lock); frame trong lúc người dùng đổi kích thước cửa sổ (`isInLiveResize`) được vẽ trên UI thread cùng transaction của cửa sổ, mọi frame khác trên render thread; trong 1 giây sau input, mỗi lần làm tươi đều present một frame, phát lại picture cuối khi không có gì đổi (`Host.KEEP_ALIVE`, `MetalLayer.repeat`, ProMotion giữ đủ nhịp); display link của JWM dừng sau 30 tick rảnh và frame được xin lúc nghỉ được gửi ngay; `-Dlotus.renderThread=false` vẽ trên UI thread.
- [0071 ZGC thế hệ](docs/adr/0071-generational-zgc.vi.md): mọi bản Lotuspad đóng gói chạy `-XX:+UseZGC -Xmx4g -XX:SoftMaxHeapSize=768m -XX:ZUncommitDelay=30` (launcher macOS, `--java-options` của jpackage; heap ở gần mức dữ liệu còn sống), và `train-aot.sh` tạo AOT cache với cùng bộ dọn rác, vì JDK 25 từ chối cache tạo bằng bộ khác.
- [0072 Vẽ mà không chờ chương trình](docs/adr/0072-compositor.vi.md): cuộn như một phép tịnh tiến (`Offsets`), box đặt tương đối so với cha, một `Scene` gồm các phần được giữ lại mà `Compose.draw` vẽ tại một thời điểm; trên macOS render thread ghép khi có thứ gì chuyển động. Một model thread được để ngoài trừ khi input vẫn phải chờ.
- [0073 Accessibility](docs/adr/0073-accessibility.vi.md): role, tên và trạng thái là dữ liệu (`Access`, `Role`, tự suy ra khi không ghi), một `AccessTree` thuần cho mỗi frame đã đặt chỗ, dùng lại theo identity (`Headless.access()`, `dump` của nó), action của trình đọc là `Interaction.Read` gửi đúng thứ một lần nhấn hay phím gửi, `Cmd.announce`, đã làm (bước 1); role của kit và Lotuspad (switch, radio, tab, menu, một dialog lấy tên từ heading, cây, danh sách tab), mọi control đều có tên (`NamedLawTest`), `Role.NONE` cho scrim (bước 2); cầu nối macOS: AccessKit C 0.23.2 build từ tag (`build-accesskit.sh`), `AccessUpdate` (pixel vật lý, một lần cuộn là một node), `AccessKit` qua FFM, một `AccessBridge` cho mỗi cửa sổ, không dựng gì cho đến khi VoiceOver nghe và biến request của nó thành `Interaction.Read` (bước 3); chữ cho trình đọc: các run `AccessText` gồm ký tự trọn vẹn cho ô nhập, các hàng đang hiện của editor và màn hình terminal, id run giữ theo box và điểm bắt đầu, con `TEXT_RUN` kèm vùng chọn, `SET_TEXT_SELECTION` và `REPLACE_SELECTED_TEXT` thành `Interaction.Read.Select` và `Replace` (bước 4); cầu nối Windows và Linux: một `AccessBridge` trên một `Target` (`Mac`, `Windows`, `Unix`), HWND lấy qua `user32` (`Win32`), callback của AT-SPI ngoài thread UI được xếp lên thread UI, kiểm qua `pyatspi` trong CI (`AtSpiBridgeTest`), thư viện có trong gói Linux và Windows (bước 5); thông báo trong Lotuspad qua `Cmd.announce`: mỗi toast khi nó hiện, lỗi thì đọc ngay (`Toasts.said`), lượt của session đang hiện kết thúc hay hỏi (`Harness.said`), tab lệnh kết thúc (`Terminals.said`) (bước 6); bước 3 và 4 chưa kiểm trên Mac, bước 5 chưa kiểm trên Windows, bước 6 chưa kiểm với trình đọc.
- [0074 Cho sandbox của backend ghi .git](docs/adr/0074-sandbox-writes.vi.md): lệnh thất bại có nhắc `.git` (`SandboxWrites.deniedGit`) thì hỏi ngay trong hội thoại; Allow thêm nó vào `writable_roots` của Codex hoặc `sandbox.filesystem.allowWrite` của Claude Code (`AgentPort.allowGitWrites`) rồi thử lại; các lượt app-server mang theo các thư mục.
- [0075 Generative UI](docs/adr/0075-generative-ui.vi.md): block ```` ```a2ui ```` (A2UI v0.9) trong câu trả lời được `lotus.a2ui` vẽ trong chat (`Surface`, `SurfaceView`, `Charts`: Table, Chart, Stat bên cạnh catalog cơ bản); block nối tiếp surface trước và vẽ ngay khi đang viết; kiểm tra, hàm, ảnh; input theo từng block, lưu trong `forms.json` (`Chat.forms`); action của nút là request tiếp theo (`GenUi.request`); `UiBlocks` dặn mọi backend trừ khi tắt `agent.generative_ui`.
- [0076 Bot, và các session do agent khởi tạo](docs/adr/0076-bots-and-spawned-sessions.vi.md): các bot của người dùng (`Bots`, `~/.lotuspad/bots.txt`: provider, model, effort, mode, chỉ dẫn, worktree) trong một panel dưới Projects, mỗi session tắt bot hoặc đổi model cho bot; `list_bots`, `spawn_session`, `session_status`, `message_session` (`lotus.agent.Crew`) là tool của agent riêng và qua một MCP server trên loopback cho Claude Code và Codex (`CrewServer`); cửa sổ trả lời (`Crews`, `CrewDesk`), session con có tab riêng.

## Module

| Module | Vai trò | Kiểu | Trạng thái |
|---|---|---|---|
| `lotus.api` | `Node`, `Ui`, `Style`, `Cmd`, `Next`, `Program`, `Result`, `Image` (byte, định dạng và kích thước của một ảnh, đọc từ header), `Cells` (nội dung một `Node.Grid` hiển thị), `Offstage` và `Cycle` (cách một box đi vào, đi ra và tự chuyển động), `Cursor` (hình dạng con trỏ chuột trên một box), `Viewport` (dòng trên cùng của editor và các vùng gập đang đóng), `Drawing` (một hình vẽ vector gồm các đường và nhãn một dòng, hiện bằng `Node.Drawing` theo kích thước của nó, thu nhỏ cả khối cho vừa bề ngang được cấp), `Inlay` và `Paints` (text editor vẽ bên trong một dòng, style đặt lên các dải của nó): kiểu công khai | FP | đã có |
| `lotus.motion` | `Spring(duration, bounce)`, `Track` (vị trí và vận tốc chính xác, đổi đích giữ cả hai) | FP | đã có |
| `lotus.process` | Tiến trình trên pseudo-terminal hoặc pipe: `ProcessPort` (chạy, ghi, đổi kích thước, dừng, sổ các tiến trình đang chạy), `Launch`, `ProcessEvent`, `Exit`, `ProcessState`, `OutputTail`; `PipeProcesses`, cổng chạy bằng pipe, nơi các lệnh nền của agent chạy; `PtyProcesses`, pseudo-terminal trên macOS và Linux; `Processes`, gộp hai cổng làm một | Giá trị FP + port OOP | đã có (ConPTY dự kiến) |
| `lotus.core` | Layout flexbox, hit-test, xuất cây, `Loop` dùng chung (Model-Update-View, command chạy ngay hoặc trên virtual thread), state machine `Interaction` (chuột, focus, phím tắt, soạn thảo kèm bộ gõ IME, cuộn, chuyển động với `Stage`: box đi vào, bóng ma đi ra, cycle), host headless, và trong `lotus.core.vt` bộ phân tích VT thuần cùng màn hình cho terminal (`VtParser`, `Screen`, `Terminal`; byte vào, màn hình bất biến ra; tài liệu package liệt kê các chuỗi được hỗ trợ), `TermCells` và `TermKeys`, và `Grids`, tính kích thước cho `Node.Grid`, và cây accessibility (`AccessTree`, `Interaction.Read`, ADR 0073) (đã có); diff theo key (dự kiến) | FP lõi + runtime OOP | có một phần |
| `lotus.kit` | Design system Auvyx và các look: token `Theme`, thang chữ `Type`, component `Kit`, font đóng gói (OFL, xem `lotus-kit/NOTICE`), `SyntaxTheme` (theme của TextMate và VS Code), `Look`, `VsTheme` và `Colors` (theme VS Code thành look, độ tương phản), `Motion` (lò xo, khoảng cách và chu kỳ của kit) | FP | đã có |
| `lotus.a2ui` (`lotus-a2ui`) | Surface A2UI v0.9 dạng giá trị và view: `Surface` (gộp thông điệp thành một surface), `Data` (model theo JSON pointer), `Functions` (các hàm prop có thể gọi: định dạng, kiểm tra, logic), `SurfaceView` (vẽ bằng `lotus.kit`), `Charts` (cột, đường, tròn thành một `Drawing`), `Signal` (thao tác của người dùng); chỉ cần `lotus.kit` | FP | đã có |
| `lotus.render` | Skia (Skija 0.143.18): đo chữ, vẽ (ảnh được giải mã một lần và giữ lại, `PictureCache`), chụp PNG | OOP, mutation cục bộ | đã có |
| `lotus.jwm` (`lotus-jwm`) | JWM 0.4.25 giữ trong repo: cửa sổ, input, display link và các layer GPU; thư viện macOS build từ `native/` (ADR 0069) | OOP theo upstream | đã có |
| `lotus.desktop` | Cửa sổ thật: JWM (`lotus.jwm`) lo cửa sổ và input, Skia vẽ trên GPU (trên macOS một render thread phát lại từng frame đã ghi, ADR 0070); `Desktop.run(program, options, text)`; trình đọc màn hình qua AccessKit (`AccessKit`, `AccessUpdate`, `AccessBridge`, `Win32`, ADR 0073): VoiceOver, Narrator, Orca | Vỏ OOP | đã có (chuột, bàn phím, clipboard, IME, cầu nối trình đọc màn hình) |
| `lotus.examples` | App mẫu (counter, agent panel), `Gallery` render chúng ra PNG, và `DesktopDemo` mở chúng trong cửa sổ | View FP | đã có |
| `lotus.git` (`lotus-git`) | Git dưới dạng giá trị: `Git` (status, màu cây thư mục, nhánh, worktree, blame, và tham số mà mỗi parser đọc), `Patch` (các hunk của một file: parse, in ra cho `git apply`, áp dụng, dựng từ diff theo dòng), `Gutter` (dấu diff đi theo các lần sửa), và interface `GitPort`; `GitCli`, engine chạy git dòng lệnh (đọc, và ghi mỗi repository một lệnh một lúc); `Permalink` (liên kết tới các dòng của một file trên GitHub, GitLab hoặc Bitbucket từ địa chỉ remote, commit, đường dẫn và các dòng), đọc remote của repository và lịch sử của file (`Git.remotes`, `Git.history`, giới hạn 100 commit); một test spike chạy git thật | Lõi FP + interface port + engine OOP | đã có |
| `lotus.agent` (`lotus-agent`) | Coding agent: model phiên thuần (`AgentEvent`, `Session`, `SessionCodec`, `FileChange`, `Diff`) và cầu nối AgentScope (`lotus.agent.scope.Agents` trên `HarnessAgent`: `Harness`, `Memories`, `WindowGuard`; `ProjectTools`, `WebTools`, `AgentSettings`, `ConsoleLogin` cho tài khoản Anthropic Console qua `ant auth`; `Services`, các dịch vụ tương thích OpenAI có tên, và `Catalog`, danh sách model của một dịch vụ, đọc bằng hàm thuần và lấy qua HTTPS; key giữ theo host trong `AgentSettings.keys`, luật: sang dịch vụ khác rồi quay lại thì được lại key cũ), và công cụ dòng lệnh Codex của OpenAI làm backend thứ hai (`lotus.agent.codex`: `CodexEvents` và `AppServerEvents` thuần, trình chạy `Codex` và `CodexServer`, cái biết dừng lại hỏi; trạng thái đăng nhập và các model của nó được hỏi từ một `codex app-server` chạy ngắn, `account/read` và `model/list`, và hiện trong Settings), và công cụ dòng lệnh Claude Code của Anthropic làm backend thứ ba (`lotus.agent.claude`: `ClaudeEvents` và `Control` thuần, trình chạy `ClaudeCode`, một tiến trình stream-json cho mỗi phiên, biết dừng lại hỏi) | lõi FP + cầu nối OOP | đã có |
| `lotus.pad` | Lotuspad, một harness cho agent (phiên, thẻ tool, duyệt, diff trong dialog) và trình soạn thảo kiểu Notepad++: thanh tiêu đề tự vẽ với tab dạng viên thuốc và menu bar trên macOS, mở lại thư mục lần trước (⌘O để mở thư mục khác), panel thư mục có icon và theo dõi ổ đĩa (`FolderWatcher`), tab xem trước (chữ nghiêng cho tới khi nhấp đúp hoặc sửa), menu chuột phải (`Menus`), sidebar và panel bên phải đổi được độ rộng, kéo quá nhỏ thì đóng lại, ô chat kiểu Claude (nhiều dòng, danh sách, menu +, chế độ, model và effort, vòng context), tab phiên với menu History, panel dự án (branch git và worktree, `Projects`), và panel bên phải (context, thay đổi, hoặc cuộc hội thoại bên cạnh code), thông báo (`Toasts`), cài đặt font workbench, language server qua LSP4J (`LspClients`, cấu hình theo từng ngôn ngữ bằng `~/.lotuspad/servers.json` và `.lotuspad/servers.json` của dự án, đọc chồng lên nhau từng trường: lệnh, tắt, settings, initialization options (`ServerConfig`, luật: render rồi parse cho lại chính nó, phép gộp là một monoid); một file chưa có server nào phục vụ được thì, nếu ngôn ngữ là Java, Scala hay Kotlin, được phục vụ bằng server do Lotuspad tự tải (`Servers`, `ManagedServers`, trang Language servers trong Settings), còn không thì báo một lần kèm nút Install, chạy dòng lệnh cài của nền tảng trong một tab terminal (hoặc, với rust-analyzer và clangd, tự tải), và một lệnh kết thúc tốt sẽ mở lại các file đó; Restart Language Servers và việc lưu một `servers.json` khởi động lại chúng; cùng `Lsp` và `Code` thuần: lỗi, gợi ý hoàn thành, hover (thẻ ở lại khi chuột còn trên chữ hoặc trên thẻ, cuộn được, hiện Markdown qua bộ đọc thuần `Markdown` và mở liên kết: `file:` tới đúng dòng qua đường của Go to Definition, `http(s):` trong trình duyệt), định nghĩa, khai báo, triển khai, định nghĩa kiểu, các lời gọi tới và đi (một tầng) và tham chiếu (thành một tab kết quả các đoạn trích nhóm theo file, `References`, `ReferencesView`; một lựa chọn ngắn các định nghĩa là popup tại con trỏ), trợ giúp chữ ký, đánh dấu các chỗ dùng cùng ký hiệu, đổi tên có kiểm tra trước, code action và quick fix, ký hiệu trong file (⇧⌘O) và trong dự án (⌘T) qua bộ chọn `Symbols`, định dạng và định dạng vùng chọn (`textDocument/rangeFormatting`, các dòng bị chạm), ⌘-nhấp (Ctrl-nhấp trên Windows và Linux) vào một tên như Go to Definition, tên được gạch chân trong lúc giữ phím; quay lại và đi tới; chỉnh sửa nhiều file là một `Lsp.WorkspaceEdit` thuần, áp dụng trong bộ nhớ cho tài liệu đang mở và lên ổ đĩa từng byte cho các file còn lại, cách đếm dòng của giao thức bỏ qua dấu thứ tự byte; chỉnh sửa do chính server yêu cầu bị từ chối khi nó nêu phiên bản cũ hơn phiên bản gửi lần cuối), minimap, thanh diff ở lề và màu trạng thái ở panel thư mục (`Changes`), trang Git trong sidebar liệt kê thay đổi dạng danh sách hoặc cây (`GitTree`), theo nhóm, stage file và hunk, commit, đổi nhánh, fetch, pull, push hoặc publish, và hiện lịch sử cùng các file của mỗi commit (`GitPanel`), thanh hoạt động chứa các trang của sidebar ở màn hình Editor (`ActivityBar`), blame của dòng có caret sau chữ, commit của nó và Compare with HEAD (`Blame`), review cả một phiên với comment theo dòng gửi agent, commit các file của nó và pull request (`Review`), tab chứa văn bản, ảnh hoặc file nó không hiển thị được (`Pad.Tab`: `Doc`, `Picture`, `Other`, do `Disk.read` phân biệt theo byte của file; lệnh cho văn bản nhận một `Doc`), ⌘P, tìm và thay thế, tô màu cú pháp với theme TextMate nhập vào, theme màu từ extension cài từ `.vsix`, `.lotusext`, một thư mục hoặc Open VSX (`Extensions`, `Gallery`) và Select Color Theme có xem trước trực tiếp (`ThemePicker`, ⌘K ⌘T), thụt lề thông minh và đường kẻ thụt lề, thanh trạng thái, command palette (⇧⌘P), panel terminal nhiều tab (`Terminals`) và task runner (`Tasks`), tìm và thay thế toàn dự án trong trang Search của sidebar (`ProjectSearch`, ⇧⌘F; Replace All qua `Code.applyEdit`), lưu file có định dạng, cắt khoảng trắng cuối dòng và kết thúc bằng một dấu xuống dòng theo Settings hoặc `.editorconfig` của file (`Saves`, `EditorConfig`, `SaveFixes`), tự lưu và hot exit (`HotExit`: file chưa lưu được giữ khi thoát và mở lại ở lần chạy sau), chia pane (`Panes`: một cây pane trên danh sách tab duy nhất, được giữ khớp bởi `Panes.sync`; Split Right ⌘\\, mỗi pane một dải tab, thanh chia kéo được, kéo tab để sắp xếp hoặc sang pane khác), encoding (`Disk.decode`: UTF-16 theo mark, UTF-8, nếu không là Windows 1252; file được lưu bằng charset đã đọc nó, `Disk.encode` nêu tên ký tự không chứa được; Reopen hoặc Save with Encoding từ thanh trạng thái, `Encodings`), ⌘Q an toàn, và khôi phục không gian làm việc (`Workspace`: các tab phiên, các tab của trình soạn thảo với con trỏ, vị trí cuộn, vùng gập và ô chia, các khung và thư mục của terminal, lưu theo từng thư mục và đưa lại lúc khởi động trừ khi có `--fresh` hoặc cài đặt tắt) (`lotus.pad.Lotuspad [thư mục] [--dark] [--syntax theme] [--fresh]`) | View FP, việc đọc ghi file là `Cmd` | đã có |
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

Website nằm ở `site/` (HTML, CSS và JS thuần; thiết kế ở `site/DESIGN.md`), được `.github/workflows/pages.yml` đăng lên GitHub Pages mỗi lần push lên main có chạm tới nó; nút tải đọc bản release mới nhất.

Build `Lotuspad.app` cho macOS (kèm runtime Temurin 25 và icon riêng; chưa ký) sau `mvn -q install -DskipTests`: `lotus-pad/packaging/macos/build-app.sh arm64 target/dist` (hoặc `x64`). Mỗi gói đều mở app đã đóng xong một lần để tạo AOT cache (`lotus-pad/packaging/train-aot.sh`, cần màn hình, trên Linux dùng `xvfb-run`; app Mac chỉ tạo được trên Mac cùng CPU; `NO_AOT=1` bỏ bước này), và launcher đọc cache bằng `-XX:AOTCache`. Khi có Rust, `build-app.sh` và `app-image.sh` build thêm thư viện của AccessKit cho cầu nối trình đọc màn hình (`lotus-desktop/native/build-accesskit.sh`, ADR 0073); không có Rust thì app không hỗ trợ VoiceOver, Narrator hay Orca. Test của cầu nối chạy với thư viện do `LOTUS_ACCESSKIT` chỉ tới và bỏ qua khi không có; `AtSpiBridgeTest` còn cần một session bus và `pyatspi` (`dbus-run-session -- mvn …`, như CI chạy).
Bản Linux và Windows làm từ cùng một app image của jpackage (`lotus-pad/packaging/app-image.sh`: hai launcher `Lotuspad` và `lotus-agent`, runtime của jpackage giữ `bin/java` cho các language server được quản lý): `lotus-pad/packaging/linux/build-appimage.sh target/dist` tạo AppImage (`AppRun` mở Lotuspad, hoặc agent khi gọi `agent …` hay qua link tên `lotus-agent`; không có `appimagetool` thì để lại AppDir), `lotus-pad/packaging/windows/build-windows.sh target/dist` tạo file zip cho Windows (Git Bash). jpackage chỉ build cho chính máy nó chạy, nên `.github/workflows/release.yml` build mỗi bản trên runner riêng và phát hành chúng khi có tag `v*`; `.github/workflows/ci.yml` chạy `mvn verify`. Khi không có `--dark` hay `--light`, Lotuspad đọc chế độ sáng tối của desktop lúc mở (`Appearance`: `defaults`, `reg query`, `gsettings`).

Chạy Lotuspad trên một thư mục (build trước; trên macOS JWM có thể cần `-XstartOnFirstThread`):

```bash
mvn -q -pl lotus-pad dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

```bash
/opt/jdk-25/bin/java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.Lotuspad .
```

Xem các file PNG trước khi coi một thay đổi UI là xong.

Mỗi module Maven là một module JPMS (`src/main/java/module-info.java`). Test dùng JUnit 5, jqwik và AssertJ, chạy trên class path. Test của Lotuspad giữ quy ước của macOS trên mọi máy (`-Dlotus.platform=mac` trong `lotus-pad/pom.xml`; `Platform.current()` đọc `lotus.platform` trước `os.name`): chúng điều khiển cửa sổ headless như một máy Mac, nên bảng phím cũng phải là của Mac. Test về phím của nền tảng khác thì truyền nền tảng đó một cách tường minh.

## Làm việc với repo

Trước mỗi việc: `git fetch origin main` và làm trên code mới nhất. Trước khi push, fetch lại; nếu main đã đổi thì rebase.
