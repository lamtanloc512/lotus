# Kế hoạch Lotuspad: lấp các khoảng trống

> Bản tiếng Anh cho agent: [lotuspad-plan.md](lotuspad-plan.md).

Công việc để lấp các khoảng trống trong [lotuspad-gaps.vi.md](lotuspad-gaps.vi.md), gồm 78 task chia
thành 7 epic. Viết ngày 2026-12-02, dựa trên `main` tại `f0e509b`.

Cỡ và model là phán đoán theo loại việc. Chưa ai đo thực tế. Hãy đối chiếu task với mã trước khi bắt
đầu, vì danh sách khoảng trống được lập bằng cách đọc mã nguồn, app chưa được chạy.

## Cách đọc bảng

| Ký hiệu | Model | Dùng khi |
|---|---|---|
| O | `claude-opus-5-5:high` | Kiểu public hoặc luật mới, thay đổi xuyên `lotus.api`, `lotus.core` và `lotus.render`, đồng thời và vòng đời tiến trình, một quyết định (spike, ADR) |
| S | `claude-sonnet-5-5:high` | Tính năng nằm trong một module, đã có thiết kế hoặc có mẫu sẵn trong mã để theo |
| H | `claude-haiku-5-5` | Việc cơ học: sao chép mẫu có sẵn, bảng dữ liệu, toggle, script |

Cỡ L là nhiều ngày và nhiều module, M là một module, S là một hai file.

Trạng thái là `todo`, tên nhánh khi đang có người làm, `xong trên <nhánh>` khi đã xong trên một nhánh
chưa vào `main`, hoặc `merged`. Task để trống cột "Cần" thì làm được bất cứ lúc nào.

## Quy tắc cho người nhận task

1. Mỗi task một git worktree, đặt ở `../lotus-ui-worktrees/<tên>`, nhánh `task/<tên>`, tách từ `main`.
2. `CLAUDE.md` áp dụng đầy đủ: dùng skill trong `.claude/skills` trước khi thiết kế, mỗi luật có một
   property test, mỗi tài liệu có bản `*.vi.md` bên cạnh.
3. Build bằng `mvn -q verify` từ gốc worktree, hoặc `mvn -q -pl <module> -am verify`. Không chạy
   `mvn install`. Mọi worktree dùng chung `~/.m2`, nên snapshot cài từ nhánh này sẽ bị nhánh khác lấy
   nhầm.
4. Không commit `.project`, `.classpath` và `.settings/`. Language server của Java tự ghi các file đó.
5. Task thiết kế (các dòng O có chữ "thiết kế", "quyết định" hoặc "spike") kết thúc bằng ba thứ: một tài
   liệu quyết định trong `docs/research/`, các kiểu public, và các luật viết thành property test. Task
   đó không chuyển mã đang gọi sang kiểu mới, trừ khi dòng task ghi rõ.
6. Commit trên nhánh của task. Không push, không merge, không đụng vào `main` hay worktree khác.
7. Nhánh task không sửa file này. Người điều phối cập nhật cột Trạng thái, nhờ vậy các nhánh không bao
   giờ xung đột ở đây.

## E1. Lõi văn bản và soạn thảo

| ID | Task | Cỡ | Model | Cần | Trạng thái |
|---|---|---|---|---|---|
| 1.1 | Thiết kế mô hình văn bản (rope hay piece table), `onChange` gửi delta hay cả text, các luật | M | O | | merged |
| 1.2 | Cài buffer và property test | M | S | 1.1 | merged (B-tree bất biến trong `Rope`, `Rope.builder()`, số đo trong `text-model.vi.md`) |
| 1.3 | Undo theo delta, gộp các lần gõ liền nhau | M | S | 1.2 | done |
| 1.4 | Chuyển `Editor`, `Interaction`, `Editors`, `Highlights`, `Pad.Doc` sang buffer mới | L | O | 1.2 | done |
| 1.5 | Mô hình nhiều selection và luật gộp chồng lấn | M | O | 1.4 | done |
| 1.6 | Lệnh multi-cursor: ⌘D, thêm caret trên hoặc dưới, chọn theo cột | M | S | 1.5 | done |
| 1.7 | Thiết kế display map (dòng văn bản sang dòng màn hình) dùng chung cho wrap và fold | M | O | 1.4 | done |
| 1.8 | Soft wrap: hình học, di chuyển caret, gutter, minimap | L | O | 1.7 | done |
| 1.9 | Code folding theo thụt lề | M | S | 1.7 | done |
| 1.10 | Ngoặc: tự đóng, tô cặp khớp, nhảy tới | S | S | | merged |
| 1.11 | Toggle comment theo ngôn ngữ | S | S | | merged |
| 1.12 | Lệnh dòng: di chuyển, nhân đôi, xóa, nối | S | H | | merged |
| 1.13 | Chọn encoding, xem ảnh và file nhị phân | M | S | | phần xem file đã merged (`Node.Picture`, tab ảnh và tab "không hiển thị được"; xem `pictures.vi.md`). Encoding đã merged: file được đọc là UTF-16 khi bắt đầu bằng byte order mark (giữ lại), nếu không là UTF-8, nếu không và không chứa NUL thì là Windows 1252, rồi ISO 8859-1 (`Disk.decode`); file được lưu bằng charset đã đọc nó, và một ký tự charset không chứa được sẽ chặn việc lưu và được nêu tên cùng dòng của nó (`Disk.encode`). Thanh trạng thái hiện encoding; bấm vào mở một thanh (`Encodings`) để mở lại file bằng charset khác (bị từ chối khi có thay đổi chưa lưu) hoặc lưu bằng một charset, cũng có trong bảng lệnh ("Reopen with Encoding…", "Save with Encoding…"); hot exit giữ charset của từng file; `charset` của `.editorconfig` là charset mà lần lưu ghi ra. Luật: văn bản mà charset chứa được thì đọc lại được bằng charset đó; UTF-8 được đọc là UTF-8; UTF-16 có mark ghi lại đúng từng byte |
| 1.14 | Bỏ giới hạn 16 MB | S | S | 1.4 | done |

## E2. Tìm kiếm, lệnh, bố cục

| ID | Task | Cỡ | Model | Cần | Trạng thái |
|---|---|---|---|---|---|
| 2.1 | Find: regex, hoa thường, whole word, trong vùng chọn | S | S | | merged |
| 2.2 | Tìm và thay thế toàn dự án (`Cmd.stream`, tôn trọng `.gitignore`) | M | S | | merged: trang Search của sidebar (`ProjectSearch`, ⇧⌘F) chạy truy vấn khi ngừng gõ, trên các file đã index trừ file git bỏ qua, file đang mở lấy theo nội dung trong editor, kết quả đến theo từng file; bấm vào để mở chỗ khớp; Replace All đi qua `Code.applyEdit` (file đang mở sửa trong bộ nhớ, file khác trên đĩa); luật: các edit cho ra đúng văn bản của `replaceAll` dù kiểu xuống dòng nào |
| 2.3 | Thiết kế command registry: lệnh là dữ liệu, dùng chung cho menu, phím, palette | M | O | | merged |
| 2.4 | Command palette | S | S | 2.3 | merged (⇧⌘P). Undo, Redo, Cut, Copy, Paste và Select All không có trong danh sách: chưa bấm được phím cho ô đang giữ focus (câu hỏi mở số 8 của `command-registry.vi.md`) |
| 2.5 | Keymap người dùng sửa được | M | S | 2.3 | merged: `~/.lotuspad/keymap` (các section `[context]` gồm những dòng `keys = command`, `= -` để bỏ gán) chồng lên phím mặc định; `UserKeys` đọc nó thuần (luật: parse của render là chính key map đó; văn bản bất kỳ đọc được mà không ném ngoại lệ), giữ nó trong model, và lưu file thì áp dụng lại kèm thông báo các lỗi (chỉ những lỗi do luật của người dùng gây ra). Open Key Map (palette, trang Editor của Settings, nơi liệt kê các lỗi) ghi sẵn một file mẫu có chú thích trước. Phím của cửa sổ, palette, menu chuột phải và các phím editor bắt giữ dùng key map đã gộp; menu bar gốc nhận nó ở lần mở sau |
| 2.6 | Go to line, danh sách dự án gần đây | S | H | | merged (dự án gần đây đến từ `f0e509b`) |
| 2.7 | Mô hình split pane (cây pane là ADT) | M | O | | merged: `Panes`, một cây gồm `Leaf` (các tab một pane giữ, theo id, và tab nó đang hiện) và `Split` (một trục và phần của bên thứ nhất), đặt trên danh sách tab duy nhất, mà tab active là tab của pane đang focus; sau mỗi message `Panes.sync` đưa cây khớp với các tab (tab đã đóng rời mọi pane, pane rỗng biến mất và pane bên cạnh nhận chỗ, tab được làm active vào pane đang focus). Split Right (⌘\\) hiện file bên cạnh chính nó, Split Down (⇧⌘\\), Focus Next và Previous Pane (⌃⌥→, ⌃⌥←), Close Pane (⌃⌥\\, bị từ chối khi có file chưa lưu mà chỉ pane đó hiện); mỗi pane có dải tab riêng, đóng một tab ở một pane khi pane khác cũng hiện nó thì nó vẫn mở ở đó, ⌃Tab xoay vòng các tab của pane, và thanh chia kéo được (`Drag.within`, khung của node cha, cho ra tỉ lệ). Pane không focus vẽ file của nó không có language server và nhận focus với phím hoặc cú bấm đầu tiên (`Panes.In`); editor của mỗi pane có key riêng nên caret và vị trí cuộn là của riêng nó. Luật: sau sync mọi tab mở nằm trong một pane và mọi pane hiện một tab của chính nó, pane đang focus hiện tab active; sync lũy đẳng; tab bỏ khỏi một pane vẫn ở pane kia |
| 2.8 | Kéo tab để sắp xếp và chuyển pane | S | S | 2.7 | merged: một tab vừa bấm được vừa kéo được: runtime biến cú bấm thành cú kéo khi con trỏ di chuyển `Pointer.SLOP` (4 px) lúc đang giữ nút, và cú kéo nêu các key dưới con trỏ (`Drag.over`, trong cùng trước). Thả lên một tab (`tab-<pane>-<doc>`) thì tab vào chỗ của tab đó (sau nó nếu đến từ phía trước), thả lên một pane (`pane-<pane>`) thì chuyển sang đó, và pane không còn tab nào thì biến mất (`Panes.DragTab`, `landing`, `moved`). Luật: tab được chuyển nằm cạnh tab nó được thả lên và các tab khác giữ thứ tự; key của một tab đọc lại được thành pane và tab của nó; thả trong khoảng slop là một cú bấm, quá đó là cú kéo không bấm gì |
| 2.9 | Autosave và hot exit | M | S | | merged: Settings có "Save as you type", lưu file nguyên trạng (không sửa, không định dạng) một giây sau khi ngừng gõ, và "Keep unsaved files on quit" (bật sẵn): ⌘Q giữ các file chưa lưu, cả file chưa đặt tên, trong `~/.lotuspad/unsaved` (mỗi thư mục một file, ghi trọn rồi mới chuyển vào) thay vì hỏi; lần mở sau trên thư mục đó mở lại chúng, vẫn chưa lưu so với nội dung hiện tại của file trên đĩa, rồi xóa bản giữ (`HotExit`, `Prefs.Saving`). Nếu không ghi được bản giữ thì không thoát và báo lý do; ⌘Q lần nữa thì thoát không giữ. Luật: bản giữ đọc lại đúng như đã ghi, bản bị cắt ngắn là lỗi hoặc các tài liệu còn nguyên của nó |
| 2.10 | Vim mode | L | O thiết kế, S cài | 1.5, 2.3 | todo |

## E3. Nền agent

| ID | Task | Cỡ | Model | Cần | Trạng thái |
|---|---|---|---|---|---|
| 3.1 | Codec cho `Session` (luật round-trip), lưu vào `~/.lotuspad/sessions` | M | S | | merged |
| 3.2 | Khôi phục hội thoại phía model (bộ nhớ AgentScope, thread Codex) khi mở lại phiên | M | O | 3.1 | merged: yêu cầu kế tiếp phát lại cuộc hội thoại (`Replay`), cho cả hai backend; cả sau khi rewind |
| 3.3 | Checkpoint và revert theo lượt, xử lý file đã bị sửa sau đó | M | O | | merged: mỗi yêu cầu giữ một `Session.Checkpoint` cho mỗi file (codec định dạng 2), `Session.rewind`, `Merge.three` giữ lại phần người dùng sửa sau đó, nút "Revert" dưới mỗi yêu cầu |
| 3.4 | Chấp nhận hoặc từ chối từng hunk | M | S | 3.3 | merged: `FileChange.accepted` (phần đã duyệt), `accept` và `reject` theo hunk kèm luật; hunk bị từ chối được gỡ khỏi file qua `Merge.three` |
| 3.5 | Compact thật: tóm tắt, tự chạy khi gần đầy | M | S | | merged: `Session.Summary`, model tự tóm tắt (`AgentPort.summarize`), chạy bằng tay (bảng lệnh) hoặc khi một lượt xong mà context đã đầy 80%; phần phát lại bắt đầu từ bản tóm tắt |
| 3.6 | Ghi nhận thay đổi do lệnh shell gây ra | M | O | | merged: `FolderSnapshot` trước và sau mỗi lệnh (AgentScope và Codex), nội dung trước lấy từ `git stash create` |
| 3.7 | Xếp hàng tin nhắn, sửa và gửi lại tin cũ | M | S | | merged: yêu cầu viết lúc agent đang chạy chờ phía trên ô chat và được gửi khi mỗi lượt xong; "Revert" đưa một yêu cầu cũ về để sửa và gửi lại |
| 3.8 | Đưa diagnostics của LSP cho agent (tool mới, và kèm sau mỗi lần sửa) | M | O | | merged: tool `diagnostics` và lỗi kèm trong kết quả mỗi lần sửa (`Checks`, `LanguagePort.check`). File editor đang mở thì không gửi lại: chờ câu trả lời cho lần editor nạp lại (3 giây sau một lần sửa, 20 giây cho tool, tool có thể khởi động server); file khác thì mở cho câu hỏi rồi đóng |
| 3.9 | Tool `multi_edit` | S | H | | merged |
| 3.10 | Tool `web_fetch`, todo list (có `AgentEvent` và thẻ UI) | M | S | | merged: `web_fetch`; kế hoạch là `todo_write` (và `todo_list` của Codex) thành `AgentEvent.Todos`, một mục `Session.Plan` được cập nhật tại chỗ cho mỗi yêu cầu, và một thẻ |
| 3.11 | Lệnh chạy nền: sổ tiến trình, stream output, dừng | M | O | | merged: `start_background`, `read_background`, `stop_background` trên `PipeProcesses` (cổng tiến trình bằng pipe; cổng pty vẫn là 4.8), dừng cùng agent |
| 3.12 | MCP client (kiểm tra trước xem AgentScope đã có sẵn chưa) | M | S | | merged: client của AgentScope (stdio, streamable HTTP, SSE) với các server trong `~/.lotuspad/mcp.json` (`McpServers`, dạng `mcpServers` mà các agent khác dùng); tool của chúng được hỏi trước trừ khi có luật `tool:` cho phép. `.mcp.json` riêng của dự án chưa được đọc: nó sẽ chạy lệnh lấy từ repository |
| 3.13 | `AGENTS.md` lồng nhau, rules toàn cục, `CLAUDE.md` | S | H | | merged. File lồng nhau: AGENTS.md (hoặc CLAUDE.md) của thư mục con đi kèm kết quả lần đọc hay sửa đầu tiên ở đó, mỗi phiên một lần |
| 3.14 | Đính kèm ảnh; mention vùng chọn và diagnostics | M | S | | merged: ảnh được nhắc (`@mock.png`, thêm bằng "+") đến model dưới dạng ảnh (AgentScope `ImageBlock`, Codex `-i`; `Attachments`); vùng chọn dạng `@path:12-20` (2.x); lỗi của file đang mở bằng "Mention its problems" |
| 3.15 | Quyền theo tool và đường dẫn, "luôn cho phép" trên thẻ approval | M | S | | merged: `Permissions` (mẫu lệnh, `edit:<glob>`, `fetch:<glob>`), "Always allow" thêm luật; agent đang chạy nhận luật mới mà không quên hội thoại (`Agents.retune`) |
| 3.16 | Spike: cho backend Codex hỏi quyền | S | O | | merged: được, qua `codex app-server` (JSON-RPC, yêu cầu duyệt); xem `codex-approvals.vi.md` |
| 3.16b | Trình chạy Codex trên `codex app-server`: duyệt, `thread/resume`, `model/list` | L | O | 3.16 | xong: `CodexServer` (một app server, mỗi phiên một thread) với bộ đọc thuần `AppServerEvents`; Codex hỏi ở Ask và Edits, các quy tắc của người dùng trả lời thay, `codex exec` vẫn là phương án dự phòng; `model/list` và `account/read` điền Settings; không dùng `thread/resume` (việc phát lại hội thoại lo phần khởi động lại) |
| 3.17 | Hiện chi phí | S | H | | bị chặn: cần bảng giá từ chủ dự án. Bỏ phần "thêm provider": màn hình settings đã có sẵn |
| 3.18 | Hooks sau khi sửa | S | S | | merged: `~/.lotuspad/hooks.json` (`afterEdit`: glob và lệnh có `{file}`, `Hooks`); những gì hook làm đổi là một thay đổi riêng; sau đó là lỗi của server |

## E4. Git và terminal

| ID | Task | Cỡ | Model | Cần | Trạng thái |
|---|---|---|---|---|---|
| 4.1 | Quyết định git CLI hay JGit; thiết kế `Git` thuần và `GitPort` | S | O | | merged |
| 4.2 | Cài `GitPort`: status, diff, nhánh | M | S | 4.1 | merged (`GitCli`, chỉ đọc: bảy hàm ghi ném lỗi cho tới 4.4) |
| 4.3 | Dấu diff ở gutter, trạng thái git trên cây thư mục | M | S | 4.2 | merged (so với HEAD; sửa trong thư mục đang thu gọn chưa được thấy cho tới khi có thứ khác làm mới) |
| 4.4 | Panel stage, commit, đổi nhánh | M | S | 4.2 | merged: trang "Git" của sidebar (`GitPanel`) liệt kê xung đột, thay đổi đã stage và chưa stage, stage và bỏ stage từng file, mở diff của một file để stage, bỏ stage hoặc huỷ từng hunk (huỷ cần bấm hai lần), commit kèm message hoặc amend, đổi hoặc tạo nhánh từ một menu; `GitCli` ghi, mỗi repository một lệnh một lúc |
| 4.5 | Blame, diff với HEAD | S | S | 4.2 | merged: dòng có caret hiện mờ sau chữ tác giả, ngày và tiêu đề commit (`Blame`, blame của buffer, hỏi khi nội dung đứng yên); Show Commit for Line và Compare with HEAD (`Harness.HeadView`) trong menu chuột phải và palette; một setting tắt blame |
| 4.6 | Quyết định PTY (pty4j hay FFM) và cổng tiến trình | S | O | | merged |
| 4.7 | Bộ phân tích VT thuần, có property test | M | S | | merged |
| 4.6b | Cổng tiến trình thật trên pseudo-terminal | M | O | 4.6 | merged: `PtyProcesses` (POSIX qua Foreign Function API: `posix_openpt`, `posix_spawn` với session mới, kích thước cửa sổ, tín hiệu cho cả nhóm) và `Processes.local()` |
| 4.8 | Node lưới terminal trong `lotus.api`, `lotus.core`, `lotus.render` | L | O | 4.6, 4.7 | merged: `Node.Grid` gồm `Cells` (`ui.grid`), kích thước tính bằng ô nguyên theo font (`Grids`), báo kích thước, chuột, phím, chữ gõ và dán; `TermCells` biến `Screen` của VT thành ô (bảng màu, scrollback, vùng chọn, con trỏ), `TermKeys` biến phím thành byte; painter vẽ các dải và con trỏ |
| 4.9 | Panel terminal, nhiều tab | S | S | 4.8 | merged: `Terminals`, panel dưới editor hoặc cuộc hội thoại (⌃\`, New Terminal ⌃⇧\`) với các tab login shell trong dự án, input ghi đúng thứ tự, dán có bracket, báo chuột hoặc chọn và copy, cuộn ngược bằng bánh xe, kéo đổi chiều cao; tab có shell thoát ổn thì đóng, tab khác ghi nó kết thúc ra sao |
| 4.10 | Worktree cho từng phiên, nhiều agent song song | L | O | 4.2 | merged: "New session in a worktree" (menu +, bảng lệnh) tạo `<repo>-<thời-điểm>` trên nhánh `lotus/<thời-điểm>` và đặt phiên làm việc ở đó; `ScopeAgents` giữ một agent cho mỗi thư mục (tối đa sáu), nên các phiên ở các worktree khác nhau chạy cùng lúc |
| 4.11 | Review nhiều file, comment theo dòng gửi agent, commit và PR từ phiên | M | S | 4.4 | merged: Review (cạnh danh sách file đã đổi, Review All ở tab Changes, palette) mở mọi file phiên đã đổi kèm các hunk để chấp nhận hoặc từ chối; bấm một dòng để viết comment dưới nó, và Send gửi agent mọi comment thành một yêu cầu (`Review.request`); chỉ các file của phiên được commit (`Review.paths`, message có thể để model gợi ý), và Create Pull Request push nhánh (`GitPort.push`) rồi mở trang của site (`Permalink.pullRequest`) |
| 4.12 | Task runner, chạy test | M | S | 4.9 | merged: `Tasks` tìm task của package.json (npm, pnpm, yarn hoặc bun theo lockfile), Maven, Gradle, makefile, Cargo, Go và pytest ở gốc thư mục; Run Task… (một thanh), Run Tests và Rerun Last Task chạy nó trong một tab terminal qua login shell |
| 4.13 | Debugger (DAP) | L | O | 4.9 | todo |

## E5. Cú pháp và LSP

| ID | Task | Cỡ | Model | Cần | Trạng thái |
|---|---|---|---|---|---|
| 5.1 | Spike và ADR: tree-sitter qua FFM hay grammar TextMate thuần Java | S | O | | merged |
| 5.2 | Cài lựa chọn đó, parse tăng dần, nối vào `Highlighter` | L | O | 5.1, 1.4 | todo |
| 5.3 | Grammar và query cho từng ngôn ngữ | S mỗi cái | H | 5.2 | todo |
| 5.4 | Outline, chọn theo nút cú pháp, ngôn ngữ nhúng | M | S | 5.2 | todo |
| 5.5 | Incremental sync | S | S | 1.4 | done |
| 5.6 | Signature help, document highlight, go to implementation và type | S mỗi cái | H | | merged |
| 5.7 | Rename symbol (sửa nhiều file), code actions | M | S | | merged |
| 5.8 | Document và workspace symbols (⌘T) | M | S | | merged (hai bộ chọn; chưa có outline panel) |
| 5.9 | API trang trí inline trong editor, cho inlay hints | M | O | 1.7 | merged: `lotus.api.Inlay` (text bên trong một dòng không giữ index: caret bước qua nó, một cú nhấn rơi vào index của nó, wrap đếm bề rộng của nó, có pill phía sau) và `Paints` (style đặt lên màu của highlighter), ADR 0062 |
| 5.10 | Inlay hints, semantic tokens | M | S | 5.9 | merged: `Decor` hỏi `textDocument/inlayHint` và `semanticTokens/full` khi text đã yên, mang các câu trả lời qua các lần sửa, vẽ hint thành inlay và tô tên bằng màu của theme cho scope TextMate của chúng; settings `inlay_hints.*`, `semantic_tokens.enabled`, ADR 0062 |
| 5.11 | Format on save, cắt khoảng trắng, `.editorconfig` | S | S | | merged: Settings có "Format on save", "Trim trailing whitespace" và "End with a line break" (`Prefs.Saving`); khi lưu, Lotuspad đọc các file `.editorconfig` của file từ thư mục của nó lên tới file root (`EditorConfig`: glob với `*`, `**`, `?`, tập ký tự, lựa chọn và dải số; file gần hơn thắng, `unset` bỏ một thuộc tính), nhờ server định dạng trước khi có server phục vụ file, rồi sửa tài liệu (`SaveFixes`; `trim_trailing_whitespace` và `insert_final_newline` của chính file thắng Settings) và ghi với `end_of_line` đã nêu; mở file thì lấy `indent_style`, `indent_size` và `end_of_line` của nó (`Saves`). Luật: các sửa đổi lũy đẳng và giữ nguyên số dòng; glob trơn khớp tên của nó ở mọi thư mục; các section đọc lại được, section sau thắng. `charset` là encoding mà lần lưu ghi ra (1.13) |
| 5.12 | Tự cài server, cấu hình theo dự án | M | S | | merged: `ServerConfig` đọc `servers.json` (`languageServers`: `command`, `disabled`, `settings`, `initializationOptions`) từ `~/.lotuspad`, rồi `.lotuspad` gần nhất của dự án, chồng từng trường; settings được gửi bằng `workspace/didChangeConfiguration` và trả lời `workspace/configuration` theo section. Một file thiếu server được báo một lần, có nút Install khi Lotuspad biết dòng lệnh của nền tảng (npm, rustup, go, cs ở mọi nơi; brew và xcode-select trên macOS); việc cài chạy trong một tab terminal và mọi lệnh kết thúc tốt sẽ mở lại các file đó. Restart Language Servers và Open Language Server Settings trong bảng lệnh; lưu một `servers.json` sẽ khởi động lại chúng. việc Lotuspad tự tải server là 5.14 |
| 5.13 | Đọc mã thư viện: Command-click vào `String` hiện lớp đó | M | S | | merged: định nghĩa ngoài dự án mở thành tab chỉ đọc; nơi `jdt://` của jdtls qua `java/classFileContents`, file ngoài thư mục thành bản sao trong `~/.lotuspad/sources` (`Library`, `LibraryStore`); `Editor.readOnly`, ổ khoá trên tab, "Read-only" ở thanh trạng thái; đã kiểm với jdtls thật (`JdtlsLibraryTest`) |
| 5.14 | Language server do Lotuspad tự tải và giữ; Java, Scala và Kotlin có sẵn | L | S | | merged: `ManagedServers` tải server mới nhất từ nhà phát hành qua HTTPS vào `~/.lotuspad/servers/<ngôn ngữ>/<phiên bản>/` (tải vào thư mục làm việc, kiểm tổng đã công bố, giải nén bằng `Archive` thuần Java không cho mục hay liên kết nào ra khỏi thư mục, thiết lập, chuyển vào chỗ trong một bước, rồi bỏ các phiên bản cũ; thất bại thì phiên bản trước vẫn dùng được), sau cổng `ServerManager` với mạng và Coursier được giả trong test. `ServerSources` đọc những gì từng nhà phát hành in ra: JDT LS (`jdtls/snapshots/latest.txt`), Metals (Maven Central qua launcher của Coursier, class path lưu tương đối), Kotlin language server của JetBrains (gói VS Code của bản `Kotlin/kotlin-lsp` mới nhất: 370 MB, runtime riêng, giấy phép plugin miễn phí của JetBrains), rust-analyzer và clangd (digest của GitHub). `Managed` là máy trạng thái (Missing, Fetching, Installed, UpdateAvailable, Failed), `Version` là thứ tự. Một file Java, Scala hay Kotlin không tìm thấy server thì tự tải server đã quản lý kèm toast tiến độ (`autoInstall: false` trong `servers.json` tắt việc đó), và chạy nó bằng Java mà Lotuspad đang chạy, cả trong app đóng gói; `source` (`auto`, `path`, `managed`) chọn server của một ngôn ngữ đến từ đâu. Settings > Language servers liệt kê mọi server với cái đang dùng cùng Install, Update, Remove và lựa chọn. Java, Scala, Kotlin, rust-analyzer và clangd thật được tải và chạy trong `RealServersTest` (tuỳ chọn). Chưa kiểm: bố cục Windows (`intellij-server.exe`, `config_win`), app có ký hay công chứng |

## E6. Nền tảng agent

| ID | Task | Cỡ | Model | Cần | Trạng thái |
|---|---|---|---|---|---|
| 6.1 | Subagent và agent tùy biến (định nghĩa là dữ liệu, transcript lồng nhau) | L | O | 3.1 | merged: tool `task`; subagent là Markdown (`~/.lotuspad/agents`, `.claude/agents`, `.lotuspad/agents`: mô tả, tool, chỉ dẫn) bên cạnh `general` có sẵn; mỗi subagent chạy trong cuộc hội thoại riêng, chỉ được làm những gì chế độ cho làm không cần hỏi, các lệnh gọi của nó hiện trong phiên dưới tên nó |
| 6.2 | Skills, slash command, custom command | M | S | 2.3 | merged: `/compact`, `/new`, `/mode`, `/model`, `/help` và lệnh tự định nghĩa (Markdown có `$ARGUMENTS`, từ `~/.lotuspad/commands`, `.lotuspad/commands`, `.claude/commands`), được gợi ý khi gõ `/`; skills (thư mục có `SKILL.md` trong `~/.lotuspad/skills`, `.lotuspad/skills`, `.claude/skills`) được liệt kê trong prompt và đọc bằng tool `skill` |
| 6.3 | Tách agent thành server, headless, CLI | L | O | 3.1 | merged: `lotus.agent.cli` (`Engine` theo cài đặt của người dùng, AgentScope hoặc Codex); `lotus-agent yêu-cầu…` in quá trình chạy hoặc JSON lines (`--json`), từ chối những gì lẽ ra phải hỏi trừ khi có `--yes`, tiếp tục một file phiên (`--session`); `Lotuspad.app/Contents/MacOS/lotus-agent` |
| 6.4 | ACP | M | O | 6.3 | merged: `lotus-agent acp` phục vụ ACP v1 qua stdio (`AcpServer`): initialize, session/new với bốn chế độ, session/prompt với các cập nhật tin nhắn, suy nghĩ, lệnh gọi tool (có diff) và kế hoạch, session/request_permission cho những gì chế độ cần hỏi, session/set_mode, session/cancel |
| 6.5 | Inline assist ⌘K | M | S | | merged: ⌘K (Ctrl+K) trên các dòng đang chọn hoặc dòng có con trỏ: model viết lại chúng theo yêu cầu (một lần gọi, không có tool), câu trả lời hiện thành diff phía trên editor, Accept đưa nó vào thành một lần sửa Undo được (`InlineEdit`) |
| 6.6 | Edit prediction (ghost text) | L | O | 5.9 | đã merge, mỗi lần một dòng: `lotus.api.Ghost` (`editor.ghost(...)`), chữ editor hiện sau con trỏ mà không giữ trong văn bản, vẽ sau cuối dòng khi sau con trỏ còn chữ (luật: ghost không làm xê dịch gì khác được vẽ); `Predict` của Lotuspad hỏi model (`AgentPort.summarize`) khi việc gõ dừng 600 ms ở cuối một dòng, hiện gợi ý chừng nào văn bản và con trỏ còn đúng như lúc hỏi, Tab nhận, Escape bỏ; tắt cho tới khi bật "Predict the rest of the line" trong Settings. Gợi ý nhiều dòng chờ display map (1.7) và 5.9 |

## E7. Nền tảng app

| ID | Task | Cỡ | Model | Cần | Trạng thái |
|---|---|---|---|---|---|
| 7.1 | Đóng gói Windows và Linux | M | S | | todo |
| 7.2 | Ký, notarise, updater | M | S | 7.1 | todo |
| 7.3 | Nhiều cửa sổ, multi-root | L | O | 2.7 | todo |
| 7.4 | Hệ extension | L | O | 2.3, 5.2 | todo |
| 7.5 | Accessibility (`lotus.platform`) | L | O | | todo |

## E8. Chat agent theo kiểu Claude, có steering

Thêm ngày 2026-12-03 từ trải nghiệm dùng app của chủ dự án. Lấy app desktop của Claude làm mẫu: transcript
đọc như văn xuôi, một loạt lời gọi tool gập thành một dòng ("Ran 4 commands, read README.md"), và tin
nhắn gửi trong lúc agent đang làm sẽ tới agent ở bước kế tiếp thay vì đợi hết lượt.

| ID | Task | Cỡ | Model | Cần | Trạng thái |
|---|---|---|---|---|---|
| 8.1 | Steering: tin nhắn gửi lúc agent đang làm tới model ở bước kế tiếp, trên cả ba backend (Codex `turn/steer`, stdin của Claude Code, một hook của AgentScope trước mỗi bước suy luận); composer gửi bằng Enter và xếp hàng bằng ⌘↩ | L | O | 3.7 | merged |
| 8.2 | Transcript dạng văn xuôi: một loạt tool gập thành một dòng tóm tắt, mở ra thành mỗi lời gọi một dòng, dòng đang chạy ("Writing Showcase.java 3m 0s") nằm trên nhóm đang chạy, yêu cầu của người dùng là bong bóng | M | S | | merged |
| 8.3 | Câu hỏi agent đặt ra hiện thành thẻ có lựa chọn trong transcript (AskUserQuestion của Claude Code, yêu cầu nhập của Codex) | M | S | 8.2 | todo |
| 8.4 | Thao tác dưới tin nhắn khi rê chuột (copy, thời gian) | S | S | 8.2 | todo. Cần hover của một box làm hiện các con của nó (`agent-chat.vi.md`, "Còn lại") |

## Tổng hợp và đường găng

28 task gán O, 43 task gán S và 7 task gán H.

Các task O là đường găng. 1.1 → 1.2 → 1.4 chặn phần còn lại của E1 (1.3, 1.5 đến 1.9, 1.14) và ba task của
E5 (5.2, 5.5, 5.9). 2.3 chặn palette, keymap, Vim mode, slash command và extension. 4.1 chặn mọi tính
năng git và worktree cho từng phiên. 3.1 chặn khôi phục phiên, subagent và agent server.

Phần lớn task S chạy song song được sau khi task O phía trên nó đã merge. Task H không cần thứ tự, trừ
5.3 phải đợi 5.2.

## Các đợt

**Đã vào `main` từ 2026-12-02.** Đợt 1, đợt 2 và phần làm sớm của đợt 3 đã merge vào `main` tại `48df2cf`
(chưa push). Việc mới lại tách từ `main`. Các ghi chú bên dưới kể lại cách các nhánh được gom về; chỗ nào
nói một nhánh chưa vào `main` thì điều đó đúng lúc viết. Sau khi merge, trên máy này còn bốn test hỏng
thay vì năm, đều trong `lotus-render` và đều do thiếu font (Inter, DejaVu Sans Mono):
`HarnessTest.projectsShowBranchesAndWorktreesOpen` hỏng vì git gọi một checkout bằng đường dẫn thật, và
đã được sửa.

Từ sau lần merge (2026-12-02, tất cả đã ở `main`, nằm ngoài các task đánh số trừ khi dòng task ghi khác):

- Từ việc chủ dự án dùng app: hover card giữ nguyên dưới con trỏ, cuộn được và render Markdown với link
  hoạt động; minimap kéo được; ảnh và các file không phải văn bản mở trong tab (nửa xem file của 1.13);
  menu bar macOS đầy đủ khi mở từ Finder; status bar luôn một dòng và bỏ dần các mục theo thứ tự cố định;
  Command-click nhảy theo tên.
- Các control dùng chung một bảng kích thước trong `lotus.kit` (`Metrics`), các nút đều phẳng như Settings
  của Claude (primary màu đặc, secondary tonal, outline viền mảnh, ghost), và ô nhập khớp với nút cùng cỡ.
- Icon: loại symbol dùng Codicons (`lotus.kit.SymbolIcons`); file và thư mục dùng icon theme Symbols,
  đóng gói thành ảnh kèm luật của chính theme (`FileSymbols`).
- Menu chuột phải của editor có: go to declaration, incoming và outgoing calls, format selection,
  add to agent thread, copy and trim, reveal và terminal cho file đang sửa, permalink tới dòng (GitHub,
  GitLab, Bitbucket) và lịch sử của file. `lotus-git` có thêm lệnh đọc remote và log của một file.
  `Position` giờ biết hướng của vùng chọn.
- Đã biết và còn mở: phím hợp âm (`mod-k mod-f`) được `Keymap` đọc nhưng runtime chỉ chuyển từng phím
  một; palette bỏ qua các lệnh bấm phím cho ô văn bản; chưa tính năng language server nào được chạy với
  server thật, và chưa có gì được thử trong cửa sổ thật ngoài việc mở app và đọc menu bar.

Đợt 1, bắt đầu 2026-12-02, Haiku: 1.12, 2.6, 3.9, 3.13, 5.6. **Xong ngày 2026-12-02.**

- Tất cả nằm trên `integrate/haiku-batch` tại `8f1d94c`, tách từ `main` tại `f0e509b`. Nhánh này chưa
  merge vào `main` và chưa push; chủ dự án quyết định lúc nào. Các nhánh `task/*` và worktree của đợt này
  đã xóa.
- Khi nhánh này chưa vào `main`, task bị hoãn vì đợt 1 nên tách từ `integrate/haiku-batch`, không tách từ
  `main`, hoặc đợi.
- Các file đợt này đã sửa, cho ai có nhánh chạm vào chúng: trong `lotus-core` là `TextEdit`, `EditKeys`,
  `Interaction` (lệnh dòng; `task/text-model` và 1.4 sẽ gặp các file này); trong `lotus-pad` là `Pad`,
  `PadView`, `Code`, `Lsp`, `LspClients`, `LanguagePort`, `Menus`, `Lotuspad`, `HarnessView`,
  `SettingsView`, và file mới `GoToLine` (`task/find-options` sẽ gặp `Pad` và `PadView` ở chỗ dựng thanh
  phía trên editor); trong `lotus-agent` là `ProjectTools`, `Agents`, và file mới `TextEdits`; cùng
  `CLAUDE.md`, `README.md`, `agent-harness.md` và các bản `.vi.md`.
- Không còn task H nào bắt đầu được: 3.17 cần bảng giá, 5.3 đợi 5.2.
- Trên máy này có năm test hỏng ngay trên `main`, trước mọi thay đổi: `SkiaTextTest` (3) và
  `SnapshotTest` (1) trong `lotus-render`, và `HarnessTest.projectsShowBranchesAndWorktreesOpen` trong
  `lotus-pad`. `mvn verify` dừng ở `lotus-render`, nên hãy dùng `-Dmaven.test.failure.ignore=true` rồi
  đọc báo cáo surefire. `/opt/jdk-25` trong `CLAUDE.md` không có ở đây; JDK mặc định là Java 25.

Đợt 2, bắt đầu 2026-12-02. **Xong 2026-12-02.** Năm quyết định mở khóa nhiều việc nhất, và ba tính năng
nằm trong những file không ai khác đang sửa:

| Task | Nhánh | Model | Kết quả |
|---|---|---|---|
| 1.1 | `task/text-model` | O | `Rope`, `Delta` và `Change` trong `lotus.api`, tạm dựa trên String cho tới 1.2. Offset tính theo đơn vị mã UTF-16. Xem `text-model.md` trên nhánh |
| 2.3 | `task/command-registry` | O | `Command`, `Keymap`, `MenuBar`, `CommandRegistry` trong `lotus.pad`. Commit thứ hai chuyển menu và phím gốc của Lotuspad sang registry. Xem `command-registry.md` |
| 4.1 | `task/git-port` | O | Dùng git dòng lệnh, không dùng JGit. Module mới `lotus-git` có `Git`, `Patch`, `Gutter` thuần và interface `GitPort`. Xem `git.md` |
| 4.6 | `task/pty-adr` | O | PTY qua FFM (`posix_openpt`, `posix_spawnp`), không dùng pty4j. Module mới `lotus-process` có `ProcessPort`. Spike đã chạy trên macOS và Linux. Windows chưa thử. Xem `pty.md` |
| 5.1 | `task/syntax-adr` | O | tree-sitter qua `jtreesitter`, không dùng grammar TextMate. Spike và số đo nằm trong `spike/syntax/`, chưa có kiểu public. Xem `syntax.md` |
| 3.1 | `task/session-codec` | S | `SessionCodec` có luật round-trip, file trong `~/.lotuspad/sessions`, mục "Earlier" trong History |
| 4.7 | `task/vt-parser` | S | `lotus.core.vt`: parser, `Screen` bất biến, `Terminal` |
| 2.1 | `task/find-options` | S | Regex, phân biệt hoa thường, whole word và trong vùng chọn, đặt trong `FindBar` mới |

Khi merge đợt 2. Tám nhánh của đợt này đã gom về `integrate/wave2` tại `0e2bb66`, tách từ `main` tại
`f0e509b`, trong worktree `../lotus-ui-worktrees/integrate-wave2`. Nhánh này chưa merge vào `main` hay
các nhánh integrate khác, và chưa push. Điểm 1 và 2 dưới đây đã được xử lý trong nhánh. Chỗ 2.1 gặp 2.3
cũng vậy: bốn tùy chọn find là lệnh trong `PadCommands`, và `FindBar.keys` đã bị xóa. Điểm 3 đến 5 dành
cho người merge `integrate/wave2` với `integrate/sonnet-batch`. Trên `integrate/wave2`,
`mvn verify -Dmaven.test.failure.ignore=true` chạy 650 test và chỉ hỏng năm test vốn hỏng trên `main`.

1. `CLAUDE.md` và `CLAUDE.vi.md` bị sửa trên năm nhánh (command-registry, git-port, pty-adr,
   session-codec, vt-parser). Mỗi nhánh thêm một dòng vào danh sách quyết định hoặc bảng module, nên
   chúng xung đột với nhau và với `integrate/haiku-batch`.
2. `pom.xml` gốc có thêm hai module trên hai nhánh, `lotus-git` và `lotus-process`.
3. `task/command-registry` để phần chuyển đổi trong một commit riêng (`f355776`). Commit đó viết trên
   `main`, nên phải làm lại trên các nhánh integrate và thêm các lệnh mới của chúng vào `PadCommands`.
   Agent của task đã thử trên `integrate/haiku-batch`, và phép kiểm của chính registry báo một xung đột
   có thật trên Windows và Linux: `mod-g` (find next) và `ctrl-g` (go to line) là cùng một tổ hợp phím
   ở đó.
4. `task/find-options` đổi `Pad.Model.find` từ `String` thành `Search.Find` và sửa các nhánh find trong
   `Pad.java` và `PadView.java`, là những file các nhánh integrate cũng đụng tới.
5. `task/session-codec` làm `lotus-agent` phụ thuộc `lotus-api`, để dùng `Result`.

Việc đợt 2 làm lộ ra:

- `ProcessPort` thật (engine PTY từ spike, pipe, sổ tiến trình) chưa có task. Nó nằm giữa 4.6 và 4.8,
  và 3.11 cũng cần nó. (Nay đã làm: pipe trong 3.11, pseudo-terminal là 4.6b.)
- ConPTY cho Windows chưa được viết. Nó thuộc về 7.1 hoặc một task riêng.
- 5.1 chưa có kiểu public và luật như quy tắc 5 yêu cầu, vì chúng cần `Rope` và `Change` của 1.1. Phần
  đó chuyển sang 5.2.
- Mở file lớn cần một builder `Rope` theo từng khối, làm trong 1.2 hoặc 1.14.
- Những phím do ô văn bản tự xử lý (undo, copy, lệnh dòng) chưa gán lại được cho tới khi `EditKeys`
  trong `lotus.core` thành dữ liệu. 2.5 cần điều đó.

Cố ý hoãn tới khi đợt 1 merge, vì sửa cùng file: 1.10 và 1.11 (phím của editor, trùng với 1.12), 5.7 và
5.8 (`LanguagePort`, `Lsp`, `LspClients`, trùng với 5.6), 3.8 và 3.10 (`ProjectTools`, trùng với 3.9).
3.5 đợi 3.1, vì mục tóm tắt sẽ thay đổi thứ codec phải lưu.

Đợt 3, khi các quyết định của đợt 2 đã merge: 1.2, 2.4, 2.5, 4.2, và các task bị hoãn ở trên.

Bắt đầu sớm, ngày 2026-12-02, bởi phiên đã chạy đợt 1, vì chúng chỉ đợi đợt 1: 1.10 và 1.11
(`task/editor-keys`), 5.7 (`task/lsp-edits`), 5.8 (`task/lsp-symbols`) và nửa `web_fetch` của 3.10
(`task/web-fetch`). Bốn nhánh này tách từ `integrate/haiku-batch`, không tách từ `main`, và sẽ được gom
về `integrate/sonnet-batch`. 3.8 và todo list của 3.10 chưa bắt đầu; dòng của chúng ghi lý do.

**Đã xong và đã merge, 2026-12-02.** `integrate/sonnet-batch` tại `4195fcf` giờ chứa tất cả: đợt 1
(`integrate/haiku-batch`), bốn task đợt 3 làm sớm này, các bản sửa sau review, và đợt 2
(`integrate/wave2`, đã merge vào). Nhánh chưa vào `main` và chưa push; chủ dự án quyết định lúc nào. Các
nhánh `task/*` và worktree của nó đã xóa. Việc mới nên tách từ `integrate/sonnet-batch` cho tới khi nhánh
này vào `main`.

- Test trên nhánh: `mvn verify -Dmaven.test.failure.ignore=true` chạy 1022 test và chỉ hỏng năm test vốn
  hỏng trên `main`.
- Điểm 3 đến 5 của mục "Merge đợt 2" đã xử lý xong. Các lệnh của đợt 1 và đợt 3 đã vào `PadCommands` và
  `PadCommandsTest` (go to line, hai bộ chọn symbol, implementation, type definition, signature help,
  rename symbol, quick fix). **Go to Line đổi từ `ctrl-g` sang `mod-l`** trên mọi nền tảng, hết trùng với
  Find Next. Các nhánh find và `CLAUDE.md` đã merge.
- Ba reviewer Opus tìm ra lỗi thật trong bốn task, đều đã sửa trên nhánh: rename ghi sai kết thúc dòng và
  sai cột (CRLF, byte order mark) vào file chưa mở; chỉnh sửa do server tự gửi bị áp vào văn bản đã đổi;
  comment khối có thể bị cắt hở; `web_fetch` đi theo redirect tới địa chỉ nội bộ mà người dùng không thấy
  và giới hạn thời gian bị tính lại sau mỗi redirect; thẻ duyệt có thể hiện giá trị khác với giá trị tool
  chạy (thẻ giờ đọc input bằng bộ đọc JSON thật, `lotus.agent.Json`); Enter trong bộ chọn symbol của dự
  án có thể nhảy tới kết quả của truy vấn trước.
- Lúc merge còn lộ ra việc backspace thường có thể để caret nằm giữa một ký tự (xóa thứ đứng trước một
  dấu kết hợp đứng riêng). `TextEdit` giờ chỉnh lại caret sau mọi lần sửa.
- Chưa làm, đã biết:
  - Chưa có gì ở đây được chạy với language server thật hay trong cửa sổ thật. Mọi kiểm tra là test
    headless và ảnh PNG.
  - `web_fetch` không chống DNS rebinding, và URL người dùng duyệt vẫn có thể là localhost hay địa chỉ
    nội bộ.
  - Hai chỉnh sửa ghi lần lượt vào cùng một file chưa mở: cái sau có thể dùng vị trí tính trước cái đầu.
    Các lần ghi không còn chen nhau, nhưng nội dung chưa được kiểm tra.
  - Toggle comment có thể đặt token ngay trước một dấu kết hợp đứng đầu dòng.
  - Chưa thử Option-Return (quick fix) có tới cửa sổ macOS dưới dạng phím hay không.
  - Join Lines chỉ có phím trên macOS (câu hỏi mở số 2 của `command-registry.md`); lệnh dòng và phím ngoặc
    nằm trong `EditKeys`, ngoài registry.

E8, bắt đầu 2026-12-03:

- 8.1 trên `task/steering`, tách từ `stab/agents` tại `e80e824`, không phải từ `main`. Nhánh đó viết lại
  cách mỗi backend chạy và kết thúc một lượt (`CodexServer`, `ClaudeCode`, `Agents`, `Resilient`), đúng
  chỗ steering phải sửa, và có sẵn các backend giả mà test cần. Vì vậy `task/steering` merge sau
  `task/stability` và `stab/agents`.
- 8.2 trên `task/chat-steps`, tách từ `main`. Nó đổi cách `HarnessView` vẽ transcript. 8.1 thêm rất ít ở
  đó (một yêu cầu steer đang chờ gửi), nên hai nhánh gặp nhau ở `HarnessView.transcript`.
- Đã kiểm trước khi bắt đầu: schema app server của codex-cli 0.173.0 có `turn/steer` (`threadId`,
  `expectedTurnId`, `input`) và từ chối nó với lượt review và compact. AgentScope 2.0.5 có hook
  `PreReasoningEvent`. Claude Code 2.1.307 chạy với `--input-format stream-json`, nên ghi được thêm một
  tin nhắn người dùng khi lượt đang chạy; tin đó tới model giữa lượt hay chỉ sau khi có kết quả thì chưa
  kiểm, và 8.1 phải tìm ra.

**E8 xong 2026-12-03** trên `integrate/chat` tại `47efe36` (worktree `../lotus-ui-worktrees/integrate-chat`):
`task/steering` đã merge `task/chat-steps` vào. Đã vào `main` từ `e8af67f`, chưa push. Khi merge, một steer là
vách ngăn giữa các nhóm bước giống như một yêu cầu, và dòng đang chạy của nhóm hiện trạng thái do backend báo
như dòng working. Trên nhánh này, `lotus-pad` chạy 996 test và `lotus-agent` 359 test, không test nào hỏng;
`lotus-render` hỏng bốn test font và `GridPaintTest`, test này cần DejaVu Sans Mono.

- Claude Code nhận steer giữa lượt: đã chạy binary `claude` 2.1.307 thật với một server model giả ở máy, vì
  tài khoản hết credit cho model thật. Một lần chạy Codex thật, rẻ, cũng nhận steer giữa lượt.
- Còn thiếu: steer chỉ gửi chữ (không gửi ảnh); steer đang chờ không sửa hay rút lại được, trừ khi bấm Stop;
  server ACP và dòng lệnh chưa steer được; một nhóm có lời gọi duy nhất còn đang chạy vẫn ghi "Ran a command"
  khi có steer đang chờ bên dưới; Stop chạy đua với một steer Claude Code vừa đọc có thể trả chữ về composer dù
  model đã thấy nó.
