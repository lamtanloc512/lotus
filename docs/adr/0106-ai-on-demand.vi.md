# 106. Chỉ hỏi model khi tính năng cần đến nó

> Bản gốc tiếng Anh: [0106-ai-on-demand.md](0106-ai-on-demand.md). Sửa bản nào thì sửa cả bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Trước đây thư mục mở ra ở view Agent, và khi chưa cài model thì view đó hiện ngay thẻ "Connect a model". Người chỉ cần một trình soạn thảo thấy như thể bắt buộc phải cài AI. Lotuspad phải dùng được như trình soạn thảo khi chưa nối model nào, và chỉ hỏi model khi người dùng dùng một tính năng cần đến nó. Các tính năng AI vẫn giữ nguyên chỗ, và người đã cài model không thấy gì khác.

## Quyết định

- **Chưa có model thì thư mục mở ở view Editor.** `Harness.landed` trả về view Editor khi `ready` là false, còn harness đã sẵn sàng thì giữ nguyên. Hàm này chạy lúc khởi động (`Lotuspad.start`), khi mở thư mục từ dòng lệnh hay từ màn hình chào (`Lotuspad.opened`), và khi khôi phục workspace (`Workspace.apply`). Vì thế, cửa sổ đóng lúc đang ở view Agent sẽ mở lại ở Editor chừng nào chưa có model. View Agent vẫn chỉ cách một cú bấm hoặc một phím tắt như trước, và hiện thẻ cài đặt ở đó.
- **Dùng tính năng AI khi chưa có model thì phần cài đặt hiện trong một dialog, và dialog giữ lại việc người dùng định làm.** `Connect.Open(then, under)` là một `Harness.Dialog`. `then` là message vừa bị chặn, giữ lại dưới dạng giá trị. `under` là dialog bị nó che, ví dụ màn review hay form thêm mới, và dialog này quay lại khi nó đóng. Dialog nói rõ việc gì cần model, rồi đưa ra các cách cài (`HarnessView.choices`): API key của Anthropic, Sign in with Anthropic, Codex với ChatGPT, Claude Code (`Connect.UseClaudeCode`, lưu provider qua `AgentPort.configure`) và OpenCode. Bấm "Not now", nhấn Escape hoặc bấm ra ngoài thì dialog đóng và việc đang chờ bị bỏ.
- **Model sẵn sàng thì việc đang chờ chạy đúng một lần.** `Connect.carried` chạy sau mỗi bước trong `Pad.update`. Nếu bước đó làm harness sẵn sàng (lưu key, đăng nhập xong, chọn Codex, Claude Code hay OpenCode) trong lúc dialog đang mở, nó trả lại dialog bị che rồi áp dụng `then` ngay trong bước đó. Dialog không còn nữa nên việc không thể chạy lần thứ hai.
- **Những chỗ sẽ hỏi:** Send từ ô soạn tin (`Harness.Send` kèm id của session; bản nháp vẫn nằm trong ô soạn tin; các lệnh slash chỉ đổi cửa sổ như `/new`, `/clear`, `/mode`, `/model`, `/help` thì không hỏi), Compact Conversation, sửa inline bằng ⌘K (`InlineEdit.Ask`, giữ lại câu lệnh đã gõ), Suggest để viết commit message và Send Queue to Agent trong màn review (`Review.Suggest`, `Review.Send`, hiện đè lên màn review), và Draft with the agent trong form thêm mới (`Customize.Draft`, hiện đè lên form). Mở view Agent hay một session thì không cần model; ở đó hiện thẻ cài đặt. `Harness.unready`, dùng ở những chỗ không giữ việc nào, giờ mở dialog không kèm việc nào, thay cho thông báo "Set up a model first" trước đây.
- **Không có gì tự chạy hay tự hỏi.** Khi chưa có model, gợi ý sửa code (edit prediction) không làm gì (`Predict.typed`, `Predict.Due`): không hỏi, không báo, không gửi request. Lúc khởi động, hạn mức của backend chỉ được đọc khi đã có model (`Harness.startLimits`). Danh sách model thì vốn đã chỉ được tải khi có model. Lúc khởi động chỉ còn việc đọc file trên máy (model đã lưu, hạn mức, form, bot, session, phần cài đặt đã import) và tìm chương trình `claude` và `codex`.

## Escape và Agent view (2026-12-08)

Escape đóng hộp thoại thiết lập dù focus đang ở đâu (gốc cửa sổ bắt phím này khi hộp thoại mở, `PadView`), và khi hộp
thoại che inline assist, Escape đóng hộp thoại và giữ assist (`InlineEdit.Discard`). Agent view không vẽ thẻ thiết lập
trong transcript khi hộp thoại đang mở (`Connect.asking`), nên phần thiết lập chỉ hiện một lần. Test trong
`AiOnDemandTest`.


## Hệ quả

- Người dùng mới mở thư mục và soạn thảo ngay. Lần đầu dùng tính năng AI, họ được hỏi chọn model, rồi việc họ định làm được thực hiện.
- Các luật đều có test (`AiOnDemandTest`, `WelcomeTest`, `WorkspaceTest`, `ReviewTest`, `CustomizeTest`). Khi chưa có model, mọi đường khởi động đều mở ở Editor. Chạy trình soạn thảo headless (gõ, lưu, Go to File, tìm kiếm, bảng Git, terminal, các lệnh khác trong palette) không bao giờ hiện phần cài đặt và không gọi phương thức làm việc nào của một `AgentPort` theo dõi. Mỗi chỗ đều hỏi, và sau một lần đăng nhập giả lập thì việc của nó xảy ra đúng một lần. Gợi ý sửa code không bao giờ hỏi và không bao giờ gọi ra ngoài.
- Vào Settings › Agent bằng đường khác thì vẫn cài được model, nhưng không có việc nào được làm tiếp.
