# 68. Cuộc trò chuyện của riêng backend

> Bản tiếng Anh: [0068-backend-conversations.md](0068-backend-conversations.md). Giữ cả hai đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Accepted
- **Bối cảnh:** [0009](0009-sessions-on-disk.vi.md) cho yêu cầu kế tiếp của một phiên mở lại mang theo `Replay`, vì id
  của Claude Code chỉ nằm trong tiến trình đang chạy và thread của Codex chỉ nằm trong một map: mở lại lần sau, cả hai
  được kể lại cuộc trò chuyện trong khi backend vẫn còn nó. [0033](0033-sub-agents.vi.md) cho thấy một sub-agent là cuộc
  trò chuyện riêng, nhưng Claude Code báo kết quả `Task` qua kết quả của call, nên thẻ không có báo cáo và replay cũng
  không.

## Quyết định

Một phiên giữ id mà backend đang chạy nó biết cuộc trò chuyện bằng, để lần mở sau tiếp tục cuộc trò chuyện thay vì được
kể lại. **`Session.Backend(name, id)`** là một thành phần của `Session` (`Backend.NONE` khi không backend nào biết nó;
`known()` khi cả hai đều khác rỗng), nằm cạnh usage và mode, và mọi bản sao của phiên đều giữ nó.
**`AgentEvent.Backend(name, id)`** báo nó đúng như backend nói; `id` rỗng nghĩa là backend đã mất cuộc trò chuyện, và
Lotuspad đánh dấu phiên là mở lại để yêu cầu kế tiếp kể lại cuộc trò chuyện cho nó. Tên là tên của nhà cung cấp,
`ClaudeCode.NAME` và `Codex.NAME`.

**`Outgoing(request, replay, backend)`** là thứ một yêu cầu gửi đi. `text()` là replay khi người gọi có đưa, không thì là
request, nên backend không còn nhớ cuộc trò chuyện luôn đọc được nó; `backend()` nêu cuộc trò chuyện mà backend có thể
resume, và backend biết nó thì chỉ đọc request. `AgentPort.run` nhận một `Outgoing`, và `AgentPort.backend()` nêu
backend của chính port, để pad phân biệt cuộc trò chuyện của backend khác với của mình. `Harness.send` dựng nó: replay khi
phiên được mở lại, tua lại hay đã tóm tắt, và backend của phiên chỉ khi tên của nó là của port. Phiên mà một backend khác chạy lần cuối cũng được kể lại cuộc trò
chuyện, và cái port giữ về phiên bị quên trước, vì nó thiếu các lượt của backend kia: `Session.runBy(name)` ghi backend
mà yêu cầu được gửi tới (agent riêng của Lotuspad là `Agents.NAME`, không có id), và `Session.ranElsewhere(name)` cho
biết một backend khác đã chạy nó. `Session.forgotten()` là
backend đó bị bỏ, dùng ở nơi một bản tóm tắt hay việc bỏ tóm tắt làm cuộc trò chuyện thành mới; `Session.rewind` bỏ nó, và
engine quên bản sao của mình (`AgentPort.forget`).

Các engine resume bằng nó. Mỗi engine chọn cuộc trò chuyện bằng **`Outgoing.resumes(name, heard)`**, một hàm thuần: cái
engine nghe được trong lần chạy này, không thì id mà `out` nêu khi nó là của engine; không có gì khi replay đến mà không
nêu cuộc trò chuyện nào của engine, vì lúc đó người gọi biết không cuộc nào giữ nó (đổi backend, tua lại hay đã tóm tắt),
và engine bỏ bản sao của mình cùng tiến trình đang giữ nó. Tiến trình đang giữ một cuộc trò chuyện chỉ nhận request, tiến
trình mới nhận `text()`. `system/init`, `thread.started`, `thread/start` và `thread/resume` báo id thành
`AgentEvent.Backend`, chỉ gửi khi nó đổi.

Một cuộc trò chuyện backend không còn giữ không bắt người dùng làm gì: lượt tiếp tục trong một cuộc trò chuyện mới nhận
`text()`. "No conversation found with session ID" của Claude Code, trong một result hoặc là dòng cuối trên luồng lỗi khi
nó kết thúc mà không có result (`ClaudeCode.stale`, `afresh`); `codex exec resume` kết thúc trước khi mở thread
(`Codex.attempt`); và `thread/resume` bị từ chối, sau đó text được chọn khi thread đã mở (`CodexServer.open`). Mỗi trường
hợp báo `AgentEvent.Backend` không id, rồi id mới, kèm một ghi chú.

**`SessionCodec` format 7** ghi backend: một dòng `backend name id` ở phần đầu, hai trường trên item `subagent` cho phiên
của nó, và `name id` ở cuối dòng `head` của một block. Format 6 và cũ hơn đọc với không backend, nên một phiên lưu trước
đây vẫn đọc được và lượt kế tiếp của nó được kể lại cuộc trò chuyện như trước.

**Báo cáo của sub-agent** được giữ từ call đã chạy nó: khi call kết thúc `DONE` và cuộc trò chuyện riêng của sub-agent
không có câu trả lời nào của nó, kết quả được áp vào thành một `Session.Reply` dưới `Session.REPORT`
(`Session.reported`), và kết thúc nền của Claude Code (`task_notification`) làm điều đó với summary của nó, qua cùng phép kiểm tra. Nhờ vậy thẻ
hiện điều sub-agent báo cáo, và "Its answer:" của `Replay` mang nó tới model đã quên. Sub-agent đã tự nói thì giữ lời của
nó.

Luật: `SessionCodecLawsTest` (mọi phiên có backend đọc lại được; một block nêu backend mà nó kết thúc với; format 6 đọc
với không backend), `OutgoingLawsTest` (replay thay cho request; `resumes` giữ cái đã nghe trừ khi replay nói nó đã mất; phiên được một
backend chạy thì ghi tên nó, và chỉ lượt chạy của backend khác mới cho biết phiên đã chạy ở nơi khác), `SubAgentLawsTest`
(kết quả của Task là báo cáo của sub-agent không tự nói gì, và báo hai lần, hay báo lại lúc task kết thúc, thì không thêm
gì), `ClaudeCodeTest` (id được báo, phiên đọc lại resume nó và request đi một mình, cuộc trò chuyện mới nhận replay, cuộc
trò chuyện đã mất tiếp tục trong một cuộc mới nhận replay, replay không nêu cuộc trò chuyện thì bắt đầu cuộc mới),
`CodexTest` và `CodexServerFaultsTest` (thread đã mất được thay bằng thread mới nhận replay), `ResumeTest` (yêu cầu của pad mang id, mang cuộc trò chuyện khi backend đã mất nó, và khi
một backend khác chạy phiên lần cuối, một lần).
