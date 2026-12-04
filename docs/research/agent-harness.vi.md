# Harness desktop cho một coding agent

> Bản tiếng Anh cho agent: [agent-harness.md](agent-harness.md).

Nghiên cứu để biến Lotuspad thành một harness: app desktop nơi coding agent làm việc trong một thư mục,
còn người dùng theo dõi, duyệt và xem lại. Tháng 12 năm 2026.

## Các harness hiện có làm gì

| App | Cách dựng | Thứ nó hiển thị |
|---|---|---|
| [OpenCode desktop](https://opencode.ai/docs/server/) | Là client của `opencode serve`, một server HTTP cục bộ (Hono trên Bun) có OpenAPI ở `/doc` và server-sent events (`/event`, `/global/event`); TUI, app desktop và web đều nói chuyện với cùng server | phiên, cuộc hội thoại kèm lời gọi tool, hỏi quyền, file đã đổi |
| Claude Code desktop | Agent chạy thành tiến trình cục bộ cho mỗi phiên, mặc định trong git worktree riêng (bản thiết kế lại tháng 4/2026) | các phiên song song ở sidebar, ô review với diff theo từng dòng |
| Codex app, Conductor | Mỗi agent một workspace và nhánh riêng; terminal, diff, check và pull request theo workspace | nhiều agent cùng lúc, mỗi agent có diff riêng |
| Threadlines, 1Code, Tessera, Tcode (mã nguồn mở) | Bọc các agent sẵn có (Claude Code, Codex, OpenCode, hoặc agent nói ACP) | xem trước diff, thực thi tool trực tiếp, hoàn tác việc agent đã làm |

Điểm chung:

1. **Danh sách phiên ở bên cạnh**, mỗi phiên có tiêu đề lấy từ yêu cầu đầu tiên và trạng thái (đang làm,
   chờ bạn, xong).
2. **Cuộc hội thoại là một dòng thời gian**: yêu cầu, chữ của agent, và một thẻ gọn cho mỗi lời gọi tool
   (đọc, tìm, sửa kèm `+n −m`, lệnh kèm kết quả).
3. **Duyệt ngay trong dòng chảy**: agent dừng trước khi sửa file hay chạy lệnh; thẻ cho thấy nó sẽ làm gì
   (một diff, một dòng lệnh) kèm Allow và Deny, và một chế độ cho phép một số việc mà không cần hỏi.
4. **Xem lại bằng diff**: mọi file phiên đã đổi, kèm số dòng, mở ra thành diff.
5. **Agent là một bộ máy riêng**: UI tiêu thụ một luồng sự kiện (chữ từng phần, lời gọi tool bắt đầu và
   kết thúc, kết quả, yêu cầu duyệt) và gửi lại yêu cầu, câu trả lời và lệnh dừng.

## Chọn bộ máy agent

Người dùng muốn dùng [AgentScope Java](https://github.com/agentscope-ai/agentscope-java) (framework agent
của Alibaba; bản 2.0.5 trên Maven Central, group `io.agentscope`). Nó hợp: Lotuspad viết bằng Java, và
`ReActAgent` của AgentScope đã có đủ thứ điểm 5 cần:

- `streamEvents` trả về luồng sự kiện có kiểu, gần với AG-UI: `TextBlockDeltaEvent`, `ToolCallDeltaEvent`
  và `ToolCallEndEvent`, `ToolResultTextDeltaEvent` và `ToolResultEndEvent`, `AgentEndEvent`;
- một bộ máy quyền (`PermissionMode` DEFAULT, ACCEPT_EDITS, EXPLORE, BYPASS; luật allow, deny, ask) dừng
  bằng `RequireUserConfirmEvent` và chạy tiếp với các `ConfirmResult` trong metadata của message sau;
- `interrupt(userId, sessionId)` để dừng một lượt chạy, trạng thái theo từng phiên `(userId, sessionId)`;
- model cho Anthropic, các dịch vụ tương thích OpenAI, DashScope, Gemini và Ollama dưới dạng extension.

Chúng tôi đã thử `HarnessAgent` cấp cao hơn của AgentScope trước (workspace, file system sandbox, memory,
skill, subagent) và lúc đó để sang bên: file system của nó ghi vào một workspace overlay nếu không cấu hình
kỹ, nó ghi log của chính nó vào thư mục dự án, và nó gọi model thêm một lần sau mỗi lượt để giữ memory. Với
một trình soạn thảo mà mục đích là "agent sửa file của bạn, bạn xem lại", một `ReActAgent` đơn giản với bộ
tool riêng làm việc thẳng trong thư mục khi đó gọn và dễ đoán hơn.

Từ 2026-12-04, agent lại được dựng bằng `HarnessAgent`, cấu hình sao cho không điều nào ở trên xảy ra:
workspace của nó nằm ngoài project và project là lớp chỉ đọc bên dưới, transcript (file log) và memory tắt,
tool của ta giữ nguyên. Nó lấy state store, việc đưa kết quả lớn ra file, và compactor của AgentScope làm
chốt chặn; xem `agentscope-harness.vi.md`, mục "Chạy trên HarnessAgent".

## Những gì đã làm

- `lotus.api`: `Cmd.stream` (một command phát message trong lúc chạy, cho sự kiện của agent) và
  `Axis.STACK` (các lớp chồng, cho dialog).
- `lotus-agent`: model phiên thuần (`AgentEvent`, `Session` với `apply`, `FileChange`, `Diff` theo dòng
  bằng thuật toán Myers), đều có luật, và `lotus.agent.scope.Agents`, cầu nối sang AgentScope với
  `ProjectTools` (`read_file`, `list_files`, `glob_files`, `grep_files`, `write_file`, `edit_file`,
  `multi_edit`, `execute`) báo nội dung trước và sau của mỗi lần ghi file, và `WebTools` (`web_fetch`: một yêu cầu
  GET tới trang http hoặc https, chỉ văn bản, đọc tối đa 2 MB; HTML đi qua hàm thuần `HtmlText`, các quyết định
  là hàm thuần của `WebPages`). `web_fetch` gửi địa chỉ ra khỏi máy, nên nó không thuộc tập chỉ đọc cũng không thuộc
  tập sửa file, và mẫu lệnh được phép không áp dụng cho nó: chế độ Ask và Edits hỏi, chế độ Plan từ chối, chế độ Auto
  chạy luôn. Client không bao giờ tự theo chuyển hướng: công cụ theo tối đa 5 lần, mỗi bước đều được kiểm tra (http
  hoặc https, không bao giờ từ https xuống http, không có user name hay mật khẩu, không đi từ máy chủ công khai tới địa
  chỉ loopback, link-local, riêng tư hay any-local, và chỉ trong cùng máy chủ và cổng của URL đã duyệt hoặc bản nâng
  http lên https của nó); chuyển hướng sang máy chủ khác kết thúc lần tải bằng một thông báo bảo model tải nó bằng lời
  gọi riêng, để người dùng duyệt. Một thời hạn chung cho mọi bước. Không chống DNS rebinding.
  Thẻ đọc JSON đầu vào của lời gọi bằng `lotus.agent.Json` (bộ đọc chặt chẽ, chỉ object ngoài cùng, khóa trùng thì lấy
  khóa cuối, so khóa sau khi bỏ escape) đúng như công cụ đọc; đầu vào không phải JSON hợp lệ được hiện nguyên văn.
- Lotuspad: chế độ Agent (phiên và thay đổi trong panel bên thu gọn được, cuộc hội thoại với thẻ tool và
  thẻ duyệt, ô soạn có chế độ và nút Stop) bên cạnh chế độ Editor; file và diff mở thành dialog trên cuộc
  hội thoại, có nút Open in Editor.

## Phiên trên đĩa

Mỗi phiên là một file, `~/.lotuspad/sessions/<launch>-<id>.session` (`<launch>` là giờ khởi động cộng một
đuôi ngẫu nhiên của lần chạy Lotuspad đó, vì lần chạy nào cũng đánh số phiên từ `s1`). Văn bản do
`lotus.agent.SessionCodec` tạo (thuần, không phụ thuộc thêm): các dòng gồm trường cách nhau bằng tab, escape
bằng dấu gạch chéo ngược cho tab, xuống dòng, ký tự điều khiển khác và surrogate lẻ, và dòng đầu
`lotus-session<TAB>1` ghi phiên bản định dạng. Phần đầu: `id`, `title`, `root`, `saved`, `phase`, `reply`,
`mode`, `usage`, số mục và số thay đổi; rồi mỗi mục của bản ghi một dòng `item`, mỗi file đã đổi một dòng
`change` (đường dẫn, nội dung trước, nội dung sau); rồi `end`. Giải mã trả về `Result`: file của bản Lotuspad
mới hơn, file bị cắt và mọi hỏng hóc khác là một lỗi kèm số dòng, không bao giờ là exception. Menu History chỉ
đọc phần đầu.

Luật: `decode(encode(s))` bằng `s`, trừ việc phiên được lưu khi đang chạy hoặc đang chờ trả lời sẽ trở về ở
trạng thái rảnh, các lệnh gọi còn mở đánh dấu thất bại, cuối cùng có một ghi chú nói lượt chạy chưa xong
(`Session.interrupted`): sau khi khởi động lại không còn gì đang chạy. Phiên được ghi (file tạm, rồi đổi tên
nguyên tử) khi một lượt xong hoặc dừng chờ duyệt, khi gửi yêu cầu, và khi thoát với các phiên còn đang chạy;
không bao giờ ghi vì chữ đang chảy về. Phiên chưa có yêu cầu nào thì không ghi. Xóa phiên thì xóa file của nó.

Model không nhớ phiên được mở lại (bộ nhớ AgentScope và thread của Codex nằm trong RAM), cũng không nhớ phiên
đã rewind về một yêu cầu trước: cuộc hội thoại hiện một dòng nói rõ điều đó, và yêu cầu kế tiếp được gửi kèm
cuộc hội thoại tới lúc đó ở đầu (`lotus.agent.Replay`), nên backend nào cũng nối tiếp được.

Claude Code là backend thứ ba: Lotuspad điều khiển chương trình `claude` của chính người dùng qua giao thức
stream-json của nó, một tiến trình cho mỗi phiên, và các câu hỏi của nó thành thẻ xin duyệt. Thiết kế, giao thức hỏi
quyền và những gì không áp dụng bên trong Claude Code nằm trong [claude-code-backend.vi.md](claude-code-backend.vi.md).

## Lái giữa chừng

Một yêu cầu viết khi agent đang làm sẽ đi vào lượt đang chạy (task 8.1): model đọc nó ở bước kế tiếp thay vì sau khi
lượt kết thúc. Thiết kế dựa trên ba phần.

- **Mô hình.** `Session.steer(text)` thêm một `Session.Steer(id, text, delivered=false)`: nó luôn nằm trong các mục
  cuối cùng (những gì lượt chạy làm trong lúc đó đứng trước nó) cho tới khi `AgentEvent.Steered(id)` đánh dấu nó, và
  mọi lần lái gửi trước nó, là đã đọc; sau đó nó nằm yên tại chỗ. Lần lái thuộc về lượt nó được gửi vào, nên nó không
  mở lượt mới (thẻ kế hoạch, checkpoint và phần kết lượt nhìn qua nó). `Session.end(s, finished)` lấy các lần lái chưa
  đọc ra khỏi bản hội thoại, theo thứ tự (`Session.Unsent`); `Session.withdraw(id)` lấy lại một lần lái bị từ chối cùng
  các lần sau nó. Luật (`SteeringLawsTest`, jqwik trên mọi chuỗi gửi, trả lời, đọc và sự kiện của agent trong một
  lượt): mỗi lần lái ở đúng một chỗ (đã đọc trong bản hội thoại, đang chờ, bị từ chối, hoặc được trả lại khi lượt kết
  thúc), nên không bao giờ mất và không bao giờ bị đọc hai lần; thứ tự các lần lái được giữ ở mỗi chỗ đó; phần kết
  trả lại đúng những gì đang chờ; đọc hai lần không đổi gì thêm. Tệp phiên (định dạng 5) giữ lần lái đã đọc thành một
  dòng `item steer` và không bao giờ ghi lần lái chưa đọc: giống hàng đợi, đó là lời người dùng đang trên đường đi.
- **Cổng.** `AgentPort.steer(root, session, id, text)` trả lời backend có nhận lần lái vào lượt không. Lotuspad hỏi
  từng lần lái một cho mỗi phiên (`Harness.Layout.sending`), nên backend nhận chúng đúng thứ tự gửi; bị từ chối thì lần
  lái đó và mọi lần sau đi vào cuối hàng đợi; khi lượt kết thúc, các lần lái chưa đọc lên đầu hàng đợi (xong hoặc lỗi)
  hoặc trở về ô soạn (bị dừng), `Harness.ended`, có luật trong `SteerEndLawsTest`. Backend không bao giờ giữ một lần
  lái đã nhận cho lượt sau, nên những gì lượt chạy chưa đọc là phần của bên gọi gửi tiếp.
- **Các backend.**
  - App server của Codex: `turn/steer` với `threadId`, `expectedTurnId` và input, cùng id của lần lái làm
    `clientUserMessageId`. Schema của codex-cli 0.173.0 (`codex app-server generate-json-schema`) cho câu trả lời
    (`TurnSteerResponse { turnId }`) và các lỗi (`activeTurnNotSteerable` với `NonSteerableTurnKind` review hoặc
    compact, `expectedTurnId` không phải lượt đang chạy, không có lượt nào chạy); input quay lại thành một thread item
    `userMessage` có `clientId` là id đó, và `item/started` đó là `Steered`. Một lần chạy thật (ba lệnh `sleep 3`, lái
    trong lệnh đầu) cho thấy item đến ngay sau câu trả lời, khi lệnh vẫn đang chạy, và câu cuối của model có từ mã mà
    lần lái yêu cầu. `codex exec` không lái được.
  - Claude Code 2.1.307: một dòng `{"type":"user","uuid":…}` thứ hai vào input của tiến trình `claude -p` đang chạy.
    Đã đo (xem dưới): Claude Code nhận nó ở ranh giới công cụ kế tiếp, ngay trong lượt, và ghi các dòng
    `command_lifecycle` cho uuid đó (`queued` khi đọc, `started` khi model nhận, `completed`); `started` là `Steered`.
    Lần lái mà lượt chạy kết thúc trước khi nhận thì Claude Code chạy thành một lượt riêng ngay sau `result`, nên lần
    chạy đi tiếp vào lượt đó thay vì kết thúc (nếu không nó sẽ chạy hai lần). Stop trước hết gửi
    `cancel_async_message` cho mỗi lần lái chưa đọc (`cancelled: true`, và không lượt nào chạy cho nó), rồi mới ngắt;
    không có bước hủy đó thì Claude Code chạy nó sau khi bị ngắt (`still_queued`).
  - AgentScope 2.0.5: một hộp thư cho mỗi phiên, được một middleware (`MiddlewareBase.onReasoning`) rút ra trước mỗi
    bước suy luận vào cuộc hội thoại (input của lần gọi này và context trong trạng thái agent, để các bước sau vẫn
    giữ), rồi `Steered`. API `Hook` và `PreReasoningEvent` bị đánh dấu sẽ gỡ trong 2.0.5, nên dùng middleware. Lần lái
    đến trong bước cuối thì vẫn chưa đọc: hộp thư đóng khi lần chạy kết thúc và Lotuspad gửi nó làm yêu cầu kế tiếp.

Claude Code làm gì với dòng user thứ hai được đo bằng chính binary `claude` 2.1.307 và các cờ của Lotuspad
(`ClaudeCodeRealTest.aSteerReachesTheModelMidTurn`), với một server model đóng thế trên localhost
(`-Dlotus.claudeBaseUrl`), vì tài khoản đang có không còn credit cho một lần gọi model thật. Server đóng thế yêu cầu
ba lệnh Bash `sleep 3` lần lượt và ghi lại mỗi request. Lần lái được viết ngay sau `tool_use` đầu tiên; request thứ hai
tới model đã chứa nó, sau `tool_result` đầu tiên, dạng "The user sent a new message while you were working: …", và
output của Claude Code là:

```
{"type":"command_lifecycle","command_uuid":"66dc95a1-…","state":"queued",…}     (khi đọc lần lái)
{"type":"user","message":{"content":[{"tool_use_id":"toolu_1…","type":"tool_result",…}]},…}
{"type":"command_lifecycle","command_uuid":"66dc95a1-…","state":"started",…}    (trước lần gọi model thứ hai)
{"type":"assistant",…"tool_use"… "sleep 3" …}                                    (lần gọi 2 và 3 theo sau)
{"type":"command_lifecycle","command_uuid":"66dc95a1-…","state":"completed",…}
{"type":"result","subtype":"success",…}
```

Lần lái viết sau `tool_result` cuối (lần gọi model cuối đang chạy) nhận `queued`, rồi `result` của lượt, rồi
`started` và một lượt thứ hai với `result` riêng. Lần lái kèm theo một lệnh ngắt nhận `still_queued: [uuid]` và chạy
thành lượt mới sau đó; có `cancel_async_message` trước thì nhận `cancelled` và không có gì chạy.

Checkpoint: lần đầu một yêu cầu sửa một file thì phiên giữ nội dung file trước yêu cầu đó (`Session.Checkpoint`).
Nút "Revert" dưới một yêu cầu đưa mọi file bị sửa từ đó trở đi về như cũ và bỏ phần hội thoại từ đó; nếu người
dùng đã tự sửa file sau đó thì chỉ phần agent sửa bị gỡ (`Merge.three`). Hộp diff cho chấp nhận hoặc từ chối từng
hunk (`FileChange.accept`, `reject`).

Lệnh làm đổi file (`sed -i`, `git checkout`, trình sinh code) vào danh sách thay đổi: thư mục được liệt kê trước
và sau mỗi lệnh (`FolderSnapshot`), và nội dung file trước đó lấy từ `git stash create` (cây làm việc thành một
commit, không đụng gì vào nó); file bị đổi mà git không theo dõi thì được nêu tên trong kết quả của tool nhưng không
có diff. Chưa có: mỗi thư mục chạy một agent một lúc; chưa có git worktree.
