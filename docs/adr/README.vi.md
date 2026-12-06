# Các quyết định kiến trúc (ADR)

> Bản tiếng Anh cho agent: [README.md](README.md).

Một ADR là một quyết định: ngày, trạng thái, điều dẫn tới nó và toàn bộ quyết định. Quyết định mới là một ADR mới
với số tiếp theo; quyết định thay đổi một quyết định trước là một ADR mới có phần bối cảnh nêu ADR nó thay thế, và trạng
thái của ADR cũ thành `Superseded by NNNN`. Bổ sung nhỏ cho một quyết định (một luật, một test, một số đo) thì ghi vào
ADR của nó. Viết bằng tiếng Anh với bản tiếng Việt bên cạnh (`NNNN-ten.vi.md`), và thêm dòng của nó vào mục lục này và
vào danh sách Decisions trong `CLAUDE.md`, tất cả trong cùng một commit.

| ADR | Quyết định | Ngày | Tóm tắt |
|---|---|---|---|
| [0001](0001-runtime-model.vi.md) | Mô hình runtime | 2026-12-02 | cả hai kiểu handler (`Program.simple`, `Program.of`), flexbox tự viết trong `lotus.core`, Skia sau `lotus.render` |
| [0002](0002-animation.vi.md) | Animation | 2026-12-02 | spring của `lotus.motion`; runtime animate `transition`, `enter`/`exit` (bóng ma) và `cycle` (spin, pulse, shimmer); mọi thời lượng trong `lotus.kit.Motion` |
| [0003](0003-design-system.vi.md) | Design system | 2026-12-02 | view chỉ dùng token và component của `lotus.kit`; font thuộc về theme |
| [0004](0004-controls.vi.md) | Control | 2026-12-02 | một hình viên thuốc; `Kit.Size` đặt tên một hàng `Metrics`; cùng cỡ thì cùng chiều cao, bo góc và baseline |
| [0005](0005-rows-shrink.vi.md) | Hàng co | 2026-12-02 | `flex-shrink: 1`, không dưới min-content; `giveUp(n)` và `keepEnd()` |
| [0006](0006-text.vi.md) | Chữ | 2026-12-02 | glyph không hinting ở vị trí lẻ pixel; đoạn văn Skia ngắt dòng, `SkiaText` vẽ |
| [0007](0007-window-chrome.vi.md) | Khung cửa sổ | 2026-12-02 | icon vector (`Icons`, Lucide), thanh tiêu đề tự vẽ, menu bar macOS là dữ liệu (`MacApp`) |
| [0008](0008-agent-harness.vi.md) | Harness cho agent | 2026-12-02 | `ReActAgent` của AgentScope với tool của ta trong `lotus-agent`; model phiên thuần sau `AgentPort` |
| [0009](0009-sessions-on-disk.vi.md) | Phiên trên đĩa | 2026-12-02 | `SessionCodec`, replay, checkpoint và rewind, review, nén, hàng đợi, plan, quyền, MCP, hook, skill, subagent, inline assist, đoán dòng, CLI và ACP, worktree; backend Codex và Claude Code |
| [0010](0010-editors.vi.md) | Editor | 2026-12-02 | dữ liệu `Indent` và `Syntax` (cặp, ngoặc, chú thích), scope TextMate, nhiều vùng chọn (`Multi`), wrap và fold (`DisplayMap`, `Folds`) |
| [0011](0011-editor-menu.vi.md) | Menu của editor | 2026-12-02 | bốn nhóm của Zed; mục không dùng được thì vẫn hiện, bị tắt; phím lấy từ `PadCommands.keyLabel` |
| [0012](0012-command-click.vi.md) | Command-click | 2026-12-02 | `Assist.Links` và `Interaction.Held`; `Code.click` quyết định nhảy, liệt kê tham chiếu hay hiện popup |
| [0013](0013-minimap.vi.md) | Minimap | 2026-12-02 | nắm băng, hoặc nhấn để tới dòng dưới con trỏ, rồi kéo cả ra ngoài dải; `MiniScale` |
| [0014](0014-pictures.vi.md) | Ảnh | 2026-12-02 | `Node.Picture` của một `Image` đọc từ header; renderer giải mã một lần |
| [0015](0015-windows.vi.md) | Cửa sổ | 2026-12-02 | JWM và Skia trên GPU trong `lotus.desktop`; host headless và host cửa sổ dùng chung `Loop` |
| [0016](0016-scrolling.vi.md) | Cuộn | 2026-12-02 | độ cuộn là state của runtime theo `NodeId`; `END` bám theo nội dung mới |
| [0017](0017-keyboard.vi.md) | Bàn phím | 2026-12-02 | phím tắt là dữ liệu trên box, focus nằm trong runtime, ô nhập được điều khiển |
| [0018](0018-git.vi.md) | Git | 2026-12-02 | git dòng lệnh với porcelain v2 sau `GitPort`; thanh ở lề, tô màu, trang Git, blame, review |
| [0019](0019-processes.vi.md) | Tiến trình | 2026-12-02 | pty qua FFM API (`PtyProcesses`), `TermFeed` ngoài UI thread, `Node.Grid`, `Terminals`, `Tasks` |
| [0020](0020-commands.vi.md) | Lệnh | 2026-12-02 | dữ liệu `Command`, `Keymap` được `~/.lotuspad/keymap` của người dùng phủ lên, một `CommandRegistry`, palette |
| [0021](0021-looks.vi.md) | Looks | 2026-12-03 | mặc định Light và Dark Modern của VS Code; `VsTheme` ánh xạ theme VS Code bất kỳ vào token; view không gọi tên màu |
| [0022](0022-pointer-shapes.vi.md) | Hình dạng con trỏ chuột | 2026-12-03 | `lotus.api.Cursor` qua `Style.cursor`; `Cursors.at`; `SetCursor` chỉ khi đổi |
| [0023](0023-library-sources.vi.md) | Mã nguồn thư viện | 2026-12-03 | định nghĩa ngoài dự án mở thành bản chỉ đọc trong `~/.lotuspad/sources` (`Library`, `classFileContents` của jdtls) |
| [0024](0024-hover-and-press.vi.md) | Hover và nhấn | 2026-12-03 | lớp phủ `Kit.hover()` và `pressed()`; mọi thứ nhấn được đều có hover (`HoverLawTest`) |
| [0025](0025-buttons.vi.md) | Nút | 2026-12-03 | nút phẳng: PRIMARY, SECONDARY (tonal), OUTLINE, GHOST; hàng Settings và thanh lưu |
| [0026](0026-links-with-the-command-key.vi.md) | Liên kết với phím lệnh | 2026-12-03 | lexer chọn tên, server xác nhận có định nghĩa (`Code.Answers`) rồi mới gạch chân |
| [0027](0027-panel-widths.vi.md) | Độ rộng các panel | 2026-12-03 | nội dung giữ `CONTENT_BASIS`; panel hai bên rộng cố định với `shrinkTo`; splitter kéo 1:1 |
| [0028](0028-language-servers.vi.md) | Language server | 2026-12-03 | tìm trên `PATH` hoặc tự quản lý trong `~/.lotuspad/servers` (`ManagedServers`, `ServerSources`, `Archive`); `servers.json` |
| [0029](0029-agent-chat.vi.md) | Chat của agent | 2026-12-03 | `Style.selectable`, câu trả lời Markdown, những gì gập (`Chat`), một menu model tìm được (`ModelMenu`), các phần của panel phải |
| [0030](0030-agent-files.vi.md) | Agent files | 2026-12-03 | panel phải giữ các thay đổi của phiên; mọi lối tới file agent tạo đều mở được nó |
| [0031](0031-context-usage.vi.md) | Context usage | 2026-12-03 | `AgentEvent.Usage` đúng như mỗi backend báo, không bịa; `ContextUse`; chip effort; giới hạn tài khoản và chi phí trong composer (`RateLimits`, `Spending`) |
| [0032](0032-gutter-and-hover.vi.md) | Lề và hover | 2026-12-03 | thanh diff, số dòng, cột fold; tô hover sau 300 ms; câu trả lời được nhớ theo văn bản |
| [0033](0033-sub-agents.vi.md) | Sub-agents | 2026-12-03 | `AgentEvent.SubAgent` và `Within`, `Session.SubAgent` lồng nhau; thread của Codex, Task của Claude Code; `SubAgentsView` |
| [0034](0034-steering.vi.md) | Steering | 2026-12-03 | Enter lái phiên đang chạy, ⌘↩ xếp hàng; `Session.Steer`; cách từng backend nhận |
| [0035](0035-keys.vi.md) | Phím | 2026-12-03 | phím tắt của Zed theo nền tảng (`ZedKeys`), chuỗi phím (`Chords`), context là box |
| [0036](0036-context-menus.vi.md) | Menu chuột phải | 2026-12-03 | `Anchor.placement`: tại con trỏ như macOS, chỉ lật khi buộc phải |
| [0037](0037-agent-file-viewer.vi.md) | Agent file viewer | 2026-12-04 | tab tệp bên phải, liên kết đến vị trí review và hàng đợi góp ý theo phiên |
| [0038](0038-references.vi.md) | Tham chiếu | 2026-12-04 | tab kết quả gồm các đoạn trích (`References`, `ReferencesView`), xem lướt ở pane bên; popup khi ít lựa chọn |
| [0039](0039-stability.vi.md) | Ổn định | 2026-12-04 | `Fault` theo từng pha, cây tốt gần nhất vẫn hiện; `Report` và `Watchdog`; giới hạn thời gian cho language server và backend; trường hợp nặng có chặn |
| [0040](0040-agent-cost.vi.md) | Chi phí agent | 2026-12-04 | `TokenBench`, cache theo nhà cung cấp (`Caching`), tool trả văn bản thuần, cắt instruction và output |
| [0041](0041-compaction-and-context.vi.md) | Nén hội thoại và context | 2026-12-04 | tóm tắt chạy nền khi tới ngưỡng của model (`Compaction`, `CompactAt`); một request mang gì (`Context`) |
| [0042](0042-middle-button.vi.md) | Nút giữa chuột | 2026-12-04 | `onMiddlePress`; mọi tab đóng bằng nút này |
| [0043](0043-folder-panel-and-editor-panes.vi.md) | Panel thư mục và các pane của trình soạn thảo | 2026-12-04 | chọn hàng như Zed (`Picked`, `onPressHeld`), hỏi agent về các hàng, các pane của chế độ Editor, kéo để chia (`Panes.Zone`) |
| [0044](0044-closing-and-selections.vi.md) | Đóng tab và vùng chọn | 2026-12-04 | đóng tab đã sửa thì hỏi (`Unsaved.Ask`); vùng chọn đánh dấu các chỗ trùng (`Occurrences`) |
| [0045](0045-markdown-preview-and-mermaid.vi.md) | Xem trước Markdown và Mermaid | 2026-12-04 | tab `Pad.Preview` vẽ bằng `MarkdownView`; flowchart, sequence, class, state diagram, Gantt và pie chart Mermaid thành `Node.Drawing`, nhóm xếp như đồ thị lồng |
| [0046](0046-workspace-restore.vi.md) | Khôi phục không gian làm việc | 2026-12-04 | giá trị `Workspace` theo thư mục: tab, pane, caret, cuộn, fold, phiên, terminal; `--fresh` |
| [0047](0047-history-menu.vi.md) | Menu History | 2026-12-04 | phiên theo ngày (`SessionList`); file không đọc được là một hàng lặng |
| [0048](0048-status-bar.vi.md) | Thanh trạng thái | 2026-12-04 | dòng lặng của Zed (`StatusBar`): nút Projects, lỗi, hoạt động của server, caret; hạng nhường |
| [0049](0049-inline-diff-hunks.vi.md) | Hunk diff tại chỗ | 2026-12-04 | hàng `InlineBlock` trong editor; vạch ở lề mở thay đổi của nó (`Hunks`): stage, restore |
| [0050](0050-activity-bar.vi.md) | Thanh hoạt động | 2026-12-04 | cột trang sidebar của màn hình Editor (`ActivityBar`); mọi trang mới có icon ở đó |
| [0051](0051-startup.vi.md) | Khởi động | 2026-12-04 | các mốc `Startup` đo thời gian mở app; mỗi gói kèm AOT cache tạo từ một lần mở; chưa sinh code lúc build |
| [0052](0052-harness-agent.vi.md) | Chạy trên HarnessAgent | 2026-12-04 | `HarnessAgent` bọc `ReActAgent`: hội thoại giữ trên đĩa (`Memories`), kết quả lớn ra file, chốt chặn khi gần đầy cửa sổ (`WindowGuard`) |
| [0053](0053-outline.vi.md) | Outline | 2026-12-04 | trang sidebar liệt kê symbol của file đang hiện theo dạng cây (`Outline`): tô sáng symbol của con trỏ, nhấn để nhảy tới, gập được; ⇧⌘B |
| [0054](0054-problems-tab.vi.md) | Tab Problems | 2026-12-04 | các lỗi là một tab kết quả như project diagnostics của Zed (`Problems`): tiêu đề là số đếm, thông báo dưới dòng, lọc theo mức độ và nội dung, theo các server |
| [0055](0055-paste-into-chat.vi.md) | Dán file và hình vào khung chat | 2026-12-04 | phím dán trong khung soạn tin nhận file và hình đã copy (`Editor.onPasteFiles`, `lotus.desktop.Pasteboard`), được nhắc tới để hình đi dưới dạng ảnh |
| [0056](0056-composer-attachments.vi.md) | File đính kèm trong khung soạn tin | 2026-12-04 | các mention `@file` của draft thành chip trên chữ (`Mentions`, `HarnessView.attached`): hình hiện thumbnail, file hiện tên |
| [0057](0057-diff-tabs.vi.md) | Tab cho diff | 2026-12-04 | dialog diff to hơn với **Open in New Tab** (`GitPanel.OpenInTab`, `Pad.Diff`), và không có **Open in Editor** trong editor view |
| [0058](0058-settings.vi.md) | Cài đặt | 2026-12-04 | cài đặt là dữ liệu (`Setting`, `SettingsCatalog`, `Options`) trên các trang của Zed, có tìm kiếm; `settings.json` dùng key của Zed, của project đè của người dùng; những gì lấy từ Zed và những gì không |
| [0059](0059-incremental-frames.vi.md) | Frame tăng dần | 2026-12-04 | cùng instance node là cùng layout (`Layout.measure` với `Measured` trước); view memo các phần không đổi (`HarnessView.PARTS`); không có state mới, không có frame mới; `Index` |
| [0060](0060-sessions-saved-by-blocks.vi.md) | Phiên lưu theo khối | 2026-12-04 | định dạng 6: mỗi text một lần, phiên bản sau là các chỉnh sửa theo dòng (`TextDelta`); các lần lưu sau thêm một khối những gì đã đổi (`SessionCodec.append`); khối bị cắt dở thì được bỏ qua; dòng cuối là bản tóm tắt |
| [0061](0061-windowed-transcript.vi.md) | Transcript theo cửa sổ | 2026-12-05 | một cột theo cửa sổ đo mọi con có key nhưng chỉ đặt những con gần phần đang hiện (`Style.windowed`, `Windows`); cuộn vượt qua chúng thì layout lại không cần view (`Loop.window`); các con quay lại không vào và không ra |
| [0062](0062-inlays-and-paints.vi.md) | Inlay và paint | 2026-12-05 | text bên trong một dòng không có index riêng (`Inlay`) và style đặt lên các dải (`Paints`) trong editor; Lotuspad hỏi server inlay hints và semantic tokens (`Decor`), mang qua các lần sửa cho tới câu trả lời kế tiếp |
| [0063](0063-editor-toolbar.vi.md) | Thanh công cụ của editor | 2026-12-05 | một thanh phía trên mỗi editor: breadcrumb (đường dẫn, các symbol chứa caret từ outline, `Outline.path`) và quick action (Find, Inline Assist, menu Selection và Editor Controls, `Toolbar`); các cài đặt `toolbar.*` |
| [0064](0064-zoomable-pictures.vi.md) | Ảnh phóng to được | 2026-12-05 | thanh các bậc zoom, Fit và 100% phía trên ảnh, nhấp đúp để chuyển giữa chúng, phím zoom trên tab ảnh (`Pictures`); tỉ lệ giữ theo đường dẫn trong `Workspace.Live.zooms` |
| [0065](0065-run-buttons.vi.md) | Nút chạy | 2026-12-05 | `GutterButton` vẽ đè lên số dòng; `Runnables` tìm entry point và test theo ngôn ngữ rồi chạy chúng bằng build quanh tệp trong một tab terminal |
| [0066](0066-extensions-and-themes.vi.md) | Extension và theme màu | 2026-12-05 | manifest của extension, nơi lưu trong `~/.lotuspad/extensions`, theme màu từ Open VSX với chi tiết và cài đặt có kiểm tra (`Gallery`), Select Color Theme với preview trực tiếp (`ThemePicker`) |
| [0067](0067-agent-plugins.vi.md) | Plugin, skill và MCP server của agent | 2026-12-05 | plugin và marketplace theo dạng các agent khác dùng chung, lưu trong `~/.lotuspad/plugins`; mục Customize của panel bên phải liệt kê chúng và thêm MCP server, skill, command, subagent và plugin |
| [0068](0068-backend-conversations.vi.md) | Cuộc trò chuyện của riêng backend | 2026-12-05 | phiên giữ id mà backend của nó biết nó bằng (`Session.Backend`, `AgentEvent.Backend`) và resume nó sau khi mở lại (`Outgoing`); format 7 ghi nó; kết quả của Task là báo cáo của sub-agent |
| [0069](0069-our-own-jwm.vi.md) | JWM của riêng mình | 2026-12-05 | mã nguồn JWM 0.4.25 trong `lotus-jwm`; thư viện macOS build tại đây (`native/build-macos.sh`), Windows và Linux lấy từ jar đã phát hành |
| [0070](0070-render-thread.vi.md) | Render thread trên macOS | 2026-12-05 | UI thread ghi một `Picture`, `lotus-render` phát lại và present nó, mới nhất trước (`Presenter`, `MetalLayer`); kích thước mới vẽ ngay cùng transaction của cửa sổ; display link được nghỉ |
| [0071](0071-generational-zgc.vi.md) | ZGC thế hệ | 2026-12-05 | mọi bản Lotuspad đóng gói chạy `-XX:+UseZGC`; AOT cache của nó được tạo với cùng bộ dọn rác |
| [0072](0072-compositor.vi.md) | Vẽ mà không chờ chương trình | 2026-12-05 | cuộn như một phép tịnh tiến, box đặt tương đối so với cha, một `Scene` gồm các phần được giữ lại, ghép tại một thời điểm, do render thread ghép trên macOS; một model thread tạm để ngoài |
| [0073](0073-accessibility.vi.md) | Accessibility | 2026-12-05 | chấp nhận, đã làm bước 1 đến 6 (cầu nối macOS và phần chữ chưa kiểm trên Mac, cầu nối Windows chưa kiểm trên Windows, phần thông báo chưa kiểm với trình đọc; Linux đã kiểm qua AT-SPI trong CI): ngữ nghĩa là dữ liệu (`Access`, `Role`), role trong kit và Lotuspad với mọi control đều có tên, một `AccessTree` thuần dùng lại theo identity, action của trình đọc là event của `Interaction`, thư viện C của AccessKit qua FFM trên macOS, Windows và Linux, text run kèm vùng chọn và hành động với chữ, đọc toast, lượt agent và task kết thúc, không dựng gì khi không có trình đọc nghe |
| [0074](0074-sandbox-writes.vi.md) | Cho sandbox của backend ghi .git | 2026-12-05 | Lệnh thất bại có nhắc `.git` (`SandboxWrites.deniedGit`) thì hỏi ngay trong hội thoại; Allow thêm `.git` của repository vào `writable_roots` của Codex hoặc `sandbox.filesystem.allowWrite` của Claude Code rồi để agent thử lại; mỗi lượt app-server mang theo các thư mục |
| [0075](0075-generative-ui.vi.md) | Generative UI trong hội thoại | 2026-12-06 | Block ```` ```a2ui ```` gồm component A2UI v0.9 trong câu trả lời được `lotus.a2ui` vẽ tại chỗ (`Surface`, `SurfaceView`, `Charts`); input giữ giá trị theo từng block (`Chat.forms`) và nút bấm gửi action thành request tiếp theo; mọi backend được dặn catalog (`UiBlocks`) |
| [0076](0076-bots-and-spawned-sessions.vi.md) | Bot, và các session do agent khởi tạo | 2026-12-06 | Các bot của người dùng (provider, model, effort, mode, chỉ dẫn, worktree) trong panel dưới Projects, đổi được theo từng session; agent khởi tạo session bằng một bot trong tab riêng, xem nó đang ở đâu và nhắn thêm (`list_bots`, `spawn_session`, `session_status`, `message_session`): tool của agent riêng, MCP server trên loopback cho Claude Code và Codex |
| [0077](0077-review-bands-and-unfolding.vi.md) | Review: dòng gọn, mở rộng ngữ cảnh, dải nối giữa hai bên | 2026-12-06 | Dòng review cao cố định 18 px với code 13 px (`DiffCode.dense`); ngữ cảnh bị gấp mở 20 dòng lên hoặc xuống, hoặc mở hết (`Unfold`, `Review.Expand`); Split vẽ mỗi bên một cột nối bằng dải cong (`Ribbons`), có Keep và Revert từng hunk |
| [0078](0078-binds-and-splits.vi.md) | Bind và split | 2026-12-06 | `ui.bind` và `ui.split` chỉ được vẽ lại khi thứ chúng đọc của model duy nhất đổi, được resolve trước layout (`Binds`); children của box được kiểm tra một lần; transcript là một split. |
| [0079](0079-trusting-project-configuration.vi.md) | Tin cấu hình của một dự án | 2026-12-06 | `command` của server và `terminal.shell`, `terminal.env`, `terminal.detect_venv` của dự án chỉ áp dụng khi người dùng tin file đúng như nó đang là (`Trust`, theo đường dẫn và SHA-256, trong `~/.lotuspad/trusted.json`); phần còn lại áp dụng ngay; hỏi một lần trong một dialog (`Trusting`) với Trust và Not now; các file Claude Code và Codex của dự án chỉ nạp khi đã được tin |
| [0080](0080-waiting-icons.vi.md) | Icon chờ là flipbook | 2026-12-06 | `Cycle.Frames`, một flipbook gồm các hình chỉ xin frame khi đổi trang; `lotus.kit.Spinners` (orbit, sparkle, wave, equalizer, moon, braille, blob); `agent.spinner` của Lotuspad: một kiểu, vòng xoay, hoặc mỗi lượt một kiểu khác |
