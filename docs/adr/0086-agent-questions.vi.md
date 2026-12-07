# 86. Câu hỏi của agent thành một thẻ

> Bản tiếng Anh (agent đọc): [0086-agent-questions.md](0086-agent-questions.md). Sửa bản nào thì sửa cả bản kia trong cùng commit.

- **Ngày:** 2026-12-07
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Tool `AskUserQuestion` của Claude Code hỏi người dùng từ một đến bốn câu, mỗi câu hai đến bốn lựa chọn và có cho chọn nhiều hay không. Nó đến host dưới dạng một control request `can_use_tool`. Lotuspad từng từ chối nó ("hãy hỏi trong câu trả lời"), nên model hỏi bằng lời và người dùng gõ câu trả lời.

## Quyết định

1. Một câu hỏi là một giá trị, `lotus.agent.Questions`: đọc từ input của lời gọi (`parse`, không bao giờ ném lỗi; input không phải một danh sách câu hỏi có nội dung riêng và lựa chọn có nhãn thì coi như không có câu nào), `Pick` của người dùng cho từng câu (chỉ số các lựa chọn, chỉ số ngay sau lựa chọn cuối là lời của chính họ), và câu trả lời: các nhãn đã chọn theo thứ tự lựa chọn, rồi lời của người dùng, nối bằng `", "`.
2. Claude Code: một câu hỏi đọc được thì chờ người dùng, bất kể chế độ hay luật của người dùng (luật không bao giờ cho phép nó). Câu trả lời là `allow` kèm `updatedInput`: input nguyên như khi đến, thêm `answers` (nội dung câu hỏi tới câu trả lời, `Questions.answered`). Bị bỏ qua thì là `deny` với một lời nhắn nói vậy (`ClaudeCode.SKIPPED`). Câu hỏi không đọc được thì bị từ chối bằng lời cũ, để một lượt chạy không bao giờ treo vì nó. `ExitPlanMode` giữ nguyên.
3. Input đã trả lời được báo lại dưới dạng lời gọi (`AgentEvent.ToolCall`), nên session giữ câu trả lời trong input của lời gọi, lưu xuống đĩa cùng nó.
4. `AgentPort.answer` nhận các input bên cạnh có và không (`answer(root, session, allowed, inputs, mode, emit)`; dạng cũ là dạng này không kèm input nào). Backend nào không đổi được input của lời gọi thì bỏ qua chúng.
5. Trong cuộc hội thoại, thẻ (`QuestionCard`) nằm đúng chỗ của thẻ xin phép, session ở `ASKING` như mọi lần xin phép (chấm trên tab): mỗi câu có header là một chip và nội dung câu hỏi, các lựa chọn là các hàng (dấu tròn khi chọn một, dấu vuông khi chọn nhiều) với nhãn và mô tả, một ô cho lời của chính người dùng, Submit (chờ tới khi câu nào cũng có trả lời) và Skip. Lời gọi của tool khác đang chờ cùng lúc vẫn có thẻ xin phép; Allow, Submit và Skip trả lời mọi lời gọi đang chờ. Thứ người dùng đã chọn nằm trong `Chat.asks` theo lời gọi, không bao giờ trong session, và bị bỏ khi đã trả lời.
6. Phím: composer đang trống trao cho thẻ ↑ ↓ (di chuyển), Return (chọn) và ⌘Return (gửi), không phím nào trong đó gõ ra chữ; trên chính thẻ thì phím cách và 1–9 cũng chọn. Chữ số không bị lấy khỏi composer, vì phím đó cũng đến như chữ được gõ.
7. Sau khi trả lời, lời gọi hiện trong transcript thành mỗi câu một dòng, `câu hỏi → câu trả lời` (hoặc Skipped).

## Định luật

`QuestionsLawsTest`: render rồi parse thì được lại các câu hỏi; input đã trả lời giữ các câu hỏi và các trường khác của input, và có câu trả lời cho mọi câu hỏi, mỗi câu là `answer` của pick của nó; bật một lựa chọn của câu chọn nhiều hai lần thì được lại pick cũ; câu chọn một giữ một lựa chọn; mọi văn bản khác đọc thành không có câu hỏi. `QuestionCardLawsTest`: sau mọi bước, hàng luôn nằm trên một hàng và câu chọn một giữ nhiều nhất một lựa chọn; một chữ số chọn lựa chọn đó của câu hỏi chứa hàng; xuống rồi lên thì về chỗ cũ; hàng và vị trí khớp nhau. `ClaudeCodeTest` chạy `claude` giả qua trả lời, bỏ qua và một câu hỏi hỏng; `QuestionCardTest` chạy thẻ headless.

## Các backend khác

App server của Codex có server request thử nghiệm `item/tool/requestUserInput` (câu hỏi có id, header, lựa chọn, `isOther`; trả lời theo id câu hỏi), và tool `question` của OpenCode hỏi qua form của nó (`form.created`, trả lời bằng `form.replied`). Chưa backend nào được phục vụ; cả hai đều ánh xạ được vào `Questions`.
