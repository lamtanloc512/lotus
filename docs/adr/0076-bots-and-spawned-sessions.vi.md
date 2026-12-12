# 76. Bot, và các session do agent khởi tạo

> Bản tiếng Anh: [0076-bots-and-spawned-sessions.md](0076-bots-and-spawned-sessions.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-06
- **Trạng thái:** Đã chấp nhận

## Bối cảnh

Sub-agent làm việc bên trong session đã khởi tạo nó: người dùng thấy nó trong một thẻ và một dialog, không nói chuyện
được với nó, và nó chạy trên backend của session. Người dùng muốn agent chính giao việc cho cả một session: mỗi
session có tab riêng, người dùng xem, trả lời và steer được, chạy bằng model được chọn cho việc đó (model rẻ và nhanh
để đọc log, model mạnh để review, Codex cho việc này, Claude Code cho việc kia). Những model nào được dùng là lựa chọn
của người dùng, đặt một lần, và mỗi session có thể thu hẹp hoặc đổi model cho riêng nó.

Lotuspad chạy ba backend. Agent riêng của Lotuspad (AgentScope) nhận tool Java trực tiếp. Claude Code và Codex chạy
tool của riêng chúng và chỉ nhận tool khác từ các MCP server được khai báo cho chúng.

## Quyết định

- **Bot** (`Bots`, thuần, luật trong `BotsLawsTest`). Một bot gồm id, tên, mô tả dùng để làm gì (một dòng agent đọc),
  chỉ dẫn gửi kèm mỗi việc, provider cùng địa chỉ và model, effort, mode (Ask, Edits, Plan, Auto) và việc mỗi session
  nó chạy có làm trong git worktree riêng hay không. Danh sách là global: `~/.lotuspad/bots.txt` (`AgentPort.bots`,
  `keepBots`; ghi ra file mới rồi đổi tên đè lên), một dòng tiêu đề rồi mỗi bot một khối dòng `key value`, chỉ dẫn
  nằm trên một dòng với `\n` và `\\` được escape. Dòng không biết thì bỏ qua; văn bản bất kỳ đọc ra bot hoặc lỗi.
- **Panel Bots** nằm dưới Projects trong sidebar của view Agent (`Crews.panel`): mỗi bot cùng model và effort; nút +
  tạo bot theo settings đang dùng và mở nó trong dialog (`Crews.Editing`): tên, dùng để làm gì, chỉ dẫn (một editor),
  và các select cho provider, model, effort, mode (`Crews.select`, một nút trông như ô nhập, mở `Menus.Pick`: các
  provider mà model menu liệt kê, các model đã liệt kê của provider đó với mặc định đứng đầu, các effort provider nhận,
  bốn mode), cùng công tắc worktree. Save lưu danh sách; Delete xoá bot.
- **Bot riêng của từng session** (`Bots.Override`, `Layout.bots`): Overview có mục Bots liệt kê mọi bot, mỗi bot một
  card riêng (tên, vai trò, rồi model và effort), có công tắc để tắt nó cho session này và các select để đổi model hay effort chỉ cho session này; ↶ trả lại như cũ.
  Workspace giữ chúng theo từng tab session (`session-bot <place> <bot> <off> <effort|-> <model|->`). Session do bot
  chạy thì hiện bot nào và ai khởi tạo nó.
- **Crew** (`lotus.agent.Crew`): bốn tool, giống nhau cho mọi backend. `list_bots` (các bot mà session gọi được dùng,
  theo cách session đó cấu hình), `spawn_session(bot, title, prompt)`, `session_status(session)` (một session mà
  session gọi đã khởi tạo: đang làm, chờ người dùng, hay đã xong, kèm câu trả lời cuối; để trống thì là tất cả) và
  `message_session(session, text)`. Spawn trả về ngay id session mới: session gọi làm tiếp.
- **Cửa sổ trả lời** (`Crews`). Mỗi lời gọi thành một `CrewDesk.Request` kèm future; `CrewDesk.serve`, một stream
  chạy từ lúc mở app (`Crews.start`), chuyển từng request vào vòng update dưới dạng `Crews.Asked`, nơi trả lời từ state
  và hoàn tất future trong một command (lời gọi chờ tối đa hai phút). Spawn mở một tab session mới với tiêu đề được
  yêu cầu, session của bên gọi vẫn đang hiện, gốc ở thư mục của bên gọi, chạy theo settings của bot với key đang dùng
  (`Bots.Bot.settings`, `AgentSettings.sendingAs`, lựa chọn theo session của ADR 0029), theo mode của bot, và gửi cho
  nó chỉ dẫn của bot rồi tới việc cần làm. Bot có worktree thì trước hết tạo `../<folder>-<stamp>-<session>` trên một
  nhánh mới (`Crews.TreeMade`), và từ đó session làm việc trong worktree (`Layout.moved`: nó được đặt ở thư mục của
  session cha cho tới khi git tạo xong worktree; trước 2026-12-07 nó ở luôn đó, nên bot chạy trong thư mục cha và tab
  của nó hiện thư mục cha; `CrewTest.aSessionInAWorktreeWorksThereAndItsTabShowsThatWorktree`). Chọn tab của nó thì
  cửa sổ chuyển sang worktree đó, chọn tab của session cha thì cửa sổ quay về. Trong panel Projects, worktree nằm dưới dòng repository của nó; dòng đó tự mở ra để dòng worktree là dòng đang chọn, kể cả khi git đã liệt kê repository trước lúc worktree được tạo (`Projects.joined`, `Projects.Read`; `CrewTest.showingABotsTabOpensItsProjectAtItsWorktree`). Message được đưa vào lượt đang chạy của session dưới dạng steer, hoặc gửi thành yêu
  cầu tiếp theo khi session đang rảnh. Cửa sổ nhớ ai khởi tạo mỗi session (`Bots.Spawned`, và `session-by <place>
  <parent> <bot>` trong workspace); chỉ session khởi tạo mới đọc hay gửi message cho nó, và session do bot chạy không
  tự khởi tạo session nào.
- **Agent đề xuất bot; người dùng quyết định** (`save_bot`, `delete_bot`). Người dùng hiếm khi tự tay cấu hình bot,
  nên agent bất kỳ có thể đề xuất một bot: tên, dùng để làm gì, chỉ dẫn, provider, model, effort, mode và worktree,
  hoặc thay đổi cho một bot có sẵn theo id (`Crew.saveBot`, một map các `Crew.BOT_FIELDS`). Trường không đọc được
  (provider không có trong danh sách, effort hay mode không tồn tại) được trả lời ngay kèm những giá trị có thể dùng.
  Nếu không, dialog của bot mở ra đã điền sẵn, có một dòng ghi session nào đã đề xuất (`Crews.Proposal`); không gì được
  lưu cho tới khi người dùng bấm Save, sau khi sửa tuỳ ý, và agent được báo những gì đã lưu (`described`), hoặc người
  dùng đã bỏ qua (Discard, Escape, bấm ra ngoài, mọi `Harness.CloseDialog`: `Crews.discarded`). Đề xuất xoá mở cùng
  dialog với tiêu đề "Delete Bot?" và hai nút Delete, Keep. Điều này đúng ở mọi mode, kể cả Auto: quyết định nằm ở
  Lotuspad chứ không ở backend, nên các tool này chạy mà backend không cần hỏi trước. Đề xuất đến khi đang có dialog
  khác mở thì được trả lời ngay ("the user has another window open"). Lời gọi chờ người dùng tối đa 30 phút
  (`CrewDesk.USER_SECONDS`). Bot do agent đề xuất giữ nguồn gốc (`Bot.origin`, tiêu đề session, dòng `origin` trong
  `bots.txt`), hiện bằng biểu tượng lấp lánh trong panel. `list_bots` kết thúc bằng các provider bot có thể chạy và
  các model đã liệt kê của từng provider, các effort và các mode, để agent đề xuất đúng thứ có thật.
- **Agent riêng**: `Agents.crew` đăng ký các tool (`Agents.CrewTools`) một lần cho agent chính, không cho sub-agent;
  bên gọi là session mà model của nó đã hỏi (khoá session của `RuntimeContext` → `owners`). `list_bots`,
  `session_status`, `save_bot` và `delete_bot` chạy không cần hỏi (hai tool sau hỏi trong dialog của Lotuspad); spawn
  và message hỏi trừ khi mode cho phép.
- **Claude Code và Codex**: `CrewServer`, một MCP server qua Streamable HTTP trên loopback, khởi động ở lần chạy đầu
  tiên cần tới, mỗi session một địa chỉ (`http://127.0.0.1:<port>/mcp/<token>/<session>`, token là một bí mật ngẫu
  nhiên). Nó trả lời JSON-RPC gửi bằng POST với JSON: `initialize`, `ping`, `tools/list`, `tools/call`, và nhận
  notification; GET bị từ chối (không có event stream), sai token là 404. Claude Code nhận `--mcp-config` với server
  và `--allowedTools=` cho các tool không cần nó hỏi (hai tool chỉ đọc, và hai tool do dialog quyết định) (`ClaudeCode.crewFlags`); Codex exec nhận
  `-c mcp_servers.lotuspad.url=…` và `default_tools_approval_mode="approve"`, vì exec không bao giờ hỏi và sẽ từ chối
  lời gọi; app server của Codex nhận đúng như vậy dưới dạng `config` của thread.
- Đã thử với công cụ thật: Claude Code 2.1.307 (haiku) và Codex 0.173 (exec và app server) liệt kê được bot và khởi
  tạo session qua server; không có approval mode thì Codex từ chối `spawn_session` ("requires approval, but approval
  policy is never").

## Hệ quả

- Agent chia việc ra nhiều session mà người dùng thấy và điều khiển được, mỗi session chạy model được chọn cho nó, và
  làm tiếp trong lúc chúng chạy. Người dùng trả lời câu hỏi của session con trong tab của nó.
- Session con là session bình thường: được lưu, khôi phục, đổi tên và đóng như mọi session khác. Ai khởi tạo chúng
  được lưu cùng workspace; session con mà session khởi tạo đã đóng thì không còn ai đọc được nó.
- Các tool crew thêm bốn schema vào mỗi request của agent có crew, và Codex chạy chúng không hỏi.
- Chưa làm: kết quả của session con không tự đẩy về cho bên gọi (bên gọi hỏi bằng `session_status`); không giới hạn
  số session một agent khởi tạo.
- Ở Lotus Studio, các bot là cùng những giá trị đó (`domain.bots.Bots`, luật trong `BotsLawsTest`) với cùng định dạng,
  giữ trong `~/.lotus-studio/bots.txt` (`infrastructure.bots.BotFile`); khi Studio chưa có danh sách riêng thì nó đọc
  danh sách của Lotuspad, và một danh sách không đọc được thì không bao giờ bị ghi đè. Menu Bots ở sidebar của Agent
  view liệt kê chúng, mỗi bot kèm model và effort, rồi New Bot…; bấm vào thì mở `ui.bots.BotDialog` (tên, dùng để
  làm gì, hướng dẫn, các ô chọn provider, model, effort và mode, công tắc worktree; Delete hỏi trước), trạng thái của
  nó là `domain.bots.Crew` (luật trong `CrewLawsTest`); bot mới chạy trên model đang dùng. Ảnh `studio-bot-dialog`.
  Mục Bots của overview (`ui.bots.BotRows`) hiện mỗi bot trên một thẻ riêng với công tắc tắt nó cho phiên đang xem
  và các ô chọn cho nó model hay effort khác chỉ trong phiên đó, ↶ trả lại thiết lập của chính nó; file workspace, nay
  là version 7, giữ chúng (`session-bot <place> <bot> <off> <effort|-> <model|->`, `Snapshot.bots`) và mang chúng trở
  lại cùng cửa sổ (`BotsMessage.Overrides`). Ảnh `studio-agent-view-overview-bots`.
- Crew của Studio: `infrastructure.bots.CrewDesk` là `Crew` mà mọi provider nhận (`Backends.crew`: agent riêng của
  Studio dùng nó như tool, Claude Code và Codex qua `CrewServer`, khởi động ở lần chạy đầu cần nó). Mỗi lời gọi được
  bắn vào inbox thành `BotsMessage.Asked` với một số riêng (`domain.bots.CrewCall`) và chờ `AnswerCrew` mang số đó:
  hai phút, hoặc nửa giờ với một đề xuất; lời gọi không được trả lời kịp thì được báo như vậy. `BotsHandler` trả lời
  qua `domain.bots.CrewRules` thuần (luật trong `CrewRulesLawsTest`). `spawn_session` mở phiên trong một tab riêng
  cạnh phiên đang xem (`Agent.opened`), nằm dưới phiên cha ở sidebar, và gửi cho nó hướng dẫn của bot cùng nhiệm vụ
  (`AgentMessage.Tell`); phiên của bot worktree chờ worktree của nó (`MakeWorktree`, `BotsMessage.TreeMade`) rồi làm
  việc ở đó. Phiên do bot chạy thì chạy trên bot đó như phiên cha đang có nó và trong worktree của nó (`Crew.runsOn`,
  `Crew.root`, `RunAgent.on`, `AgentPort.run` có model); câu trả lời, steer và context của nó cũng đi tới cùng thư mục
  đó. `save_bot` và `delete_bot` mở hộp thoại bot kèm đề xuất (`Crew.Proposal`: ai đề xuất; đề xuất xoá thì hiện
  Delete và Keep), và lời gọi được trả lời bằng việc người dùng đã làm; bot lưu theo cách này giữ tiêu đề phiên đã đề
  xuất nó làm nguồn gốc. File workspace, nay là version 8, giữ các phiên do bot chạy và worktree của chúng (`session-by
  <place> <bot> <parent>`, `session-tree <place> <folder>`). Ảnh `studio-bot-dialog-proposed`.
