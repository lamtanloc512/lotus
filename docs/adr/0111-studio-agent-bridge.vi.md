# 111. Agent của Lotus Studio: session của engine là một value, một lượt chạy đi qua performer

> Bản tiếng Anh: [0111-studio-agent-bridge.md](0111-studio-agent-bridge.md). Sửa một bản thì sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-10
- **Trạng thái:** Đề xuất (bước 17 trong roadmap của ADR 0110, đã làm một phần)
- **Bối cảnh:** Agent của Lotuspad là một class `Harness` 5.472 dòng, bên cạnh là `HarnessView`
  4.797 dòng: state, luật, command và cách vẽ nằm chung, agent đi qua `AgentPort`, mọi message là
  subtype của một `Pad.Msg` sealed. Các tầng của Lotus Studio (ADR 0110) tách những thứ đó ra, và
  agent là tính năng lớn nhất phải chuyển, nên hình dạng của nó được quyết một lần ở đây.

## Quyết định

**Transcript là chính value của engine.** `lotus.agent.Session` đã giữ items, phase và usage, và
`Session.apply(session, AgentEvent)` đã fold một event vào đó một cách thuần. Lotus Studio giữ danh
sách các session đó và không copy luật của chúng: message mang event, handler gọi `apply`, còn tool
card, reply đang stream hay việc dừng là do engine. Copy sẽ tạo ra bộ luật thứ hai phải giữ khớp.

**Một lượt chạy là một request; event của nó quay về qua inbox.** `RunAgent`, `AnswerAgent` và
`StopAgent` là value trong `application.agent`, được performer trong `infrastructure.agent` làm trên
`lotus.agent.scope.Agents` — một `Agents` cho mỗi folder, đóng khi container đóng. Lượt chạy block
tới khi turn xong hoặc dừng để hỏi, nên không bao giờ chạy trên UI thread; mỗi `AgentEvent` nó báo
được bắn ra thành `AgentMessage.Event` qua event bus của CDI, `Inbox` xếp hàng và loop fold đúng thứ
tự. Độ sẵn sàng cũng là message (`AgentMessage.Readiness`), vì chỉ lượt chạy biết được: model được
đặt tên trong lúc app đang chạy phải tới được composer mà domain không gọi port.

**Lời người dùng và lời agent là một dòng.** Composer gửi thứ đã gõ (`Session.ask`, hoặc `steer` khi
đang chạy); card phê duyệt trả lời mọi call đang chờ một lượt (`Session.answered`, rồi
`AnswerAgent`); cả hai ghi vào cùng một session. Panel nằm bên phải editor, mở bằng nút Agent/Editor
ở title bar và nút panel phải ở status bar — hai chỗ trước đây chỉ nói rằng view chưa có.

**Engine được giữ theo folder và theo model, còn độ sẵn sàng đi theo settings.** `Agents` đóng cứng
model lúc nó được tạo, nên `SettingsAgent` đánh khoá cache theo folder và theo model mà settings đang
nêu: đặt tên model khác trong Settings tới được lượt chạy kế tiếp mà không phải mở lại cửa sổ. Agent
của một model không còn được nêu thì ở lại tới khi cửa sổ đóng, vì một lượt chạy đã dừng để hỏi phải
được chính agent đã hỏi trả lời. Độ sẵn sàng cũng không do domain hỏi lại: một reaction thấy settings
nêu model khác, báo cho composer, rồi hỏi `ModelReady` — một request, nên nó là performer đọc thứ
port nói ngay lúc đó.

**Session của một folder được giữ mỗi cái một file, và trở về cùng cửa sổ.** Một session là một file
dưới `~/.lotus-studio/sessions/<hash của folder>/<id>.session`, chữ do `SessionCodec` viết,
`AtomicFile` đặt vào chỗ của nó nguyên vẹn: mỗi session một file nên một lần ghi không đụng gì khác,
và một cú crash để lại file cũ hoặc file mới. File cửa sổ biết chúng ở version 5 — các id theo thứ
tự, cái đang hiện, thứ đã gõ trong từng cái, và panel agent có mở hay không — và version 1 tới 4 vẫn
đọc được, không có session nào. Một folder mở ra thì liệt kê những gì folder của nó giữ
(`ListSessions`) và đọc từng session mà cửa sổ nêu tên theo id (`LoadSession`); một session chưa ai
hỏi gì thì không có file và trở về như đúng tab nó từng là. Transcript được ghi khi thứ vừa xảy ra là
một bước (`SaveSession`) và không bao giờ ghi trong lúc chữ đang stream về, nên một reply dài không
bị ghi từng chữ; đóng một session thì quên file của nó và những gì engine còn nhớ về nó
(`DeleteSession`). Engine nhớ một cuộc trò chuyện theo folder và id của session, những thứ giống nhau
ở mọi lần mở; cuộc trò chuyện engine không còn nhớ thì được kể lại thành chữ (`Replay`), nên một
request gửi trong session được khôi phục chạy với những gì đã nói.

## Hệ quả

- Domain vẫn thuần, luật của nó là của engine cộng vài luật về session và nháp (`AgentLawsTest`,
  `ModelFieldsLawsTest`); luật của handler là về cái nó hỏi và cái nó từ chối (`AgentHandlerTest`).
- Viết luật của model cho thấy settings dùng `xhigh` cho effort extra-high chứ không phải `extra`:
  một setting đọc lại thành medium. Cả hai chiều giờ dùng giá trị mà settings đưa ra.
- Model và mức suy nghĩ của composer là chip chỉ đọc, bấm vào thì mở settings AI: một chỗ ghi đè
  theo session sẽ là chỗ thứ hai model của engine đến từ, mà engine chỉ nhận một.
- Câu hỏi của agent (`AskUserQuestion`), review, setup và MCP, và parity scene còn lại, theo thứ tự
  đó, trong roadmap.
