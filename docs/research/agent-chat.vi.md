# Khung chat của agent: các ADE khác làm gì, Lotuspad giờ làm gì, còn lại gì

> Bản tiếng Anh (agent đọc): [agent-chat.md](agent-chat.md). Sửa bản này thì sửa bản kia trong cùng commit.

Ngày: 2026-12-03. Phạm vi: chế độ Agent của Lotuspad (bản hội thoại, thẻ công cụ, ô soạn) và khung bên phải.

## Đã xem những gì

Ghi chú này không tải trang nào: nó viết từ những gì các công cụ này đã cho thấy trong các bản phát hành công khai
đến cuối 2025, nên hãy kiểm lại với chính công cụ trước khi dựa vào.

| Công cụ | Khung chat của agent làm tốt điều gì |
|---|---|
| Zed (agent panel) | Markdown được vẽ, chữ chọn được; lời gọi công cụ là một dòng mở ra được; khối code có nút chép; thanh "files changed" cho mỗi luồng với Review và Reject All; chọn model và profile ngay ô soạn; đồng hồ token. |
| Cursor (agent) | Gộp các công cụ đã gập ("Read 3 files"); diff ngay trong dòng cho mỗi lần sửa, nhận hoặc bỏ; mỗi tin nhắn một checkpoint để quay lại; hàng đợi tin nhắn khi agent đang chạy; chip @-mention cho tệp, thư mục, tài liệu và web. |
| Claude Code (desktop và terminal) | Dòng trạng thái sống: vòng quay, đang làm gì, thời gian đã trôi, token; phần suy nghĩ gập lại; danh sách việc agent tự cập nhật; sửa đổi hiện thành diff; Esc để ngắt và tin nhắn xếp hàng khi nó đang làm. |
| Ứng dụng OpenAI Codex | Mỗi tác vụ là một thẻ có trạng thái; tóm tắt diff mỗi tác vụ với "apply" hoặc "create PR"; đầu ra lệnh dài được gập; worktree cho mỗi tác vụ. |
| opencode | Giao diện terminal với thanh bên: ngữ cảnh đã dùng, chi phí và tệp đã sửa theo phiên; lời gọi công cụ gập thành một dòng; đổi model theo phiên. |
| Conductor | Nhiều agent chạy song song trong các worktree; xem diff từng workspace trước khi gộp; trạng thái nhìn qua trong một danh sách. |
| Windsurf (Cascade) | Các bước gập lại kèm kết quả; chân trang "files changed" mỗi lượt với Accept all và Reject all; đi tiếp từ một checkpoint. |

Điểm chung: bản hội thoại đọc như văn xuôi, công cụ xong thì gập thành một dòng, mỗi lượt kết thúc bằng những gì
đã đổi, ô soạn chọn được model, và một khung bên hoặc chân trang đếm ngữ cảnh và tệp.

## Lotuspad giờ làm gì

1. **Markdown được vẽ.** Câu trả lời đi qua `Markdown.read` (đoạn văn, tiêu đề, đậm, nghiêng, code trong dòng,
   liên kết, danh sách, trích dẫn chứa khối, bảng dùng dấu `|`, đường kẻ, khối code có rào) và `MarkdownView` vẽ
   chúng. Khối code là trình soạn chỉ đọc, tô màu bằng bộ tô màu của Lotuspad theo chủ đề cú pháp, kèm tên ngôn
   ngữ và nút Copy. Liên kết mở trong trình duyệt, hoặc trong trình soạn nếu là đường dẫn trong thư mục của phiên
   (`path:12` hoặc `#L12` cho dòng). Câu trả lời đang chảy về giữ nguyên các nút: khối được khóa theo vị trí, và một
   rào chưa đóng đã là code. `Markdown.cached` nhớ những gì vừa đọc (có giới hạn số văn bản và số ký tự), nên bản
   hội thoại dài không phải đọc lại mọi câu trả lời mỗi khung hình. Thẻ hover dùng cùng bộ đọc và cách vẽ.
2. **Thẻ công cụ gập được.** (Từ mục 10, thẻ là chi tiết của một hàng trong nhóm các bước; lời gọi `name › tool` của
   sub-agent vẫn có thẻ riêng.) Đầu thẻ (mũi tên, biểu tượng, việc đã làm, `+a −r`, trạng thái) mở và đóng thẻ. Thẻ
   mở khi công cụ đang chạy, đang chờ trả lời hoặc thất bại, và đóng khi xong êm, cho đến khi người dùng lật nó
   (`Chat.flipped`: lần bấm lật nó khỏi mặc định). Khi mở, thẻ cho thấy lệnh và đầu ra, chỗ sửa dạng diff, hoặc đầu
   ra bằng phông code, cắt còn 12 dòng (12 dòng cuối với một lệnh) kèm "Show all N lines", và các nút nhẹ: Copy
   command, Copy output, Open file hoặc Open diff.
3. **Chữ chọn và chép được.** Bản hội thoại là `selectable()`: kéo chuột qua chữ đã vẽ để chọn xuyên đoạn, từ và
   thẻ, ⌘C để chép (`lotus.core.TextSelections`). Khối code chọn như trình soạn. Mỗi yêu cầu và mỗi lượt đã xong có
   nút Copy.
4. **Menu model.** Chip model trên ô soạn hỏi dịch vụ của agent danh sách model (`AgentPort.models`, mỗi dịch vụ
   một lần, giữ trong `Chat.models`) và mở `ModelMenu`. OpenCode Zen liệt kê khoảng 28 model, nên bản đầu (mỗi model
   một hàng hai dòng, rồi bốn hàng nỗ lực hai dòng) tràn khỏi cửa sổ. Menu nay là một picker theo kiểu của Zed và
   Cursor:
   - Ô tìm kiếm có focus khi menu mở. Mọi từ phải có trong id hoặc tên, không phân biệt hoa thường. ↑ ↓ di chuyển,
     Enter chọn, Escape đóng. Đó là `Picking.field` dùng chung của các picker.
   - Mỗi model một dòng: tên, nhãn Free khi id hoặc tên nói là miễn phí, cửa sổ ngữ cảnh mờ bên phải (`200K`, `1M`),
     dấu check ở model đang chạy. Hàng là `Kit.item` cỡ SM nên hover và nhấn như mọi hàng khác.
   - Nhóm Recent đứng đầu (ba model chọn gần nhất, giữ trong `Prefs.recentModels`), rồi mọi model theo họ mà id nêu
     (Claude, GPT, Gemini, Grok, DeepSeek, Qwen, GLM, Kimi, Mistral, Other), trong nhóm giữ thứ tự của dịch vụ. Gõ
     chữ thì ẩn Recent.
   - Menu cao tối đa 60% cửa sổ và 420 px, đặt trên chip và kẹp trong cửa sổ; danh sách là cột cuộn được. Phím giữ
     hàng được chọn trong tầm nhìn bằng cách vẽ danh sách từ dòng đưa nó vào những hàng đầu; con lăn cuộn phần đã vẽ.
   - Mức nỗ lực là một hàng segmented dưới danh sách với các mức backend có: Low, Medium, High và Max (Max chỉ ở nơi
     mức nỗ lực tới được model, không cho lập luận kiểu OpenAI). Đổi mức không đóng menu.
   - Hàng backend ở trên cùng khi có hơn một cái được cấu hình: Anthropic, mỗi dịch vụ có tên có khóa, Codex khi đã
     cài. Chọn một cái thì liệt kê model của nó (hỏi một lần như các cái khác) và chưa đổi gì cho agent cho tới khi
     chọn một model, nên lựa chọn dở dang không bao giờ để phiên ở một model mà dịch vụ không có.
   - "Other services and keys…" mở Cài đặt.

   Chọn một model là cấu hình agent (`Catalog.use` nơi dịch vụ quyết định API theo từng model, chỉ đổi model với
   Codex), nhớ nó là gần đây và lưu prefs, áp dụng từ yêu cầu kế tiếp. Cửa sổ ngữ cảnh hiển thị lấy từ danh sách
   của dịch vụ khi nó có nói. Cửa sổ hiện ra lấy từ thứ backend đã báo khi làm việc (token usage của Codex, result của Claude Code), rồi từ danh sách của dịch vụ khi nó có nói, rồi từ một bảng ngắn, rồi không có gì: model không ai biết thì chưa có phần trăm cho tới khi có báo cáo (CLAUDE.md, "Context usage"). Hàng nỗ lực liệt kê các mức trong danh sách riêng của model (Codex: tới sáu mức, nằm một hàng với nhãn ở trên). Lớp của menu là scrim và panel không lồng nhau, nên bấm vào chỗ trống của panel không
   đóng menu. Luật và ví dụ: `ModelMenuTest`. Cửa sổ thật có thể còn khác ở: focus ô tìm kiếm khi menu mở (mới kiểm
   tra headless) và cảm giác của con lăn trên danh sách.
5. **Khung bên phải.** Các mục gập được: Session (ngữ cảnh đã dùng so với cửa sổ kèm thanh, model và mức nỗ lực,
   chạy trên đâu, chế độ, số yêu cầu và lời gọi công cụ, thời gian đang làm hoặc thời gian của lượt trước, số token
   đã viết, số tệp đã đổi kèm `+a −r`), Plan (danh sách việc mới nhất), Commands (mỗi lệnh kèm kết quả), và Changes
   dưới một vách ngăn kéo được để chia chiều cao (`Chat.split`).
6. **Hover khắp nơi.** Mọi thứ bấm được trong chế độ Agent và khung bên sáng lên dưới con trỏ: đầu thẻ, liên kết,
   chip tệp, đầu mục, vách ngăn, các dòng và ghi chú trong Review, và các điều khiển của kit.
7. **Nút nhẹ.** Hành động là nút chữ dạng ghost có biểu tượng (Copy, Revert, Review, Open diff, Show all); chỉ Send,
   Allow và commit còn tô đặc. Các nút viền trong hộp thoại của agent thành nút ghost.
8. **Cuối một lượt.** Dưới mục cuối của lượt đã xong: Copy (câu trả lời của lượt), số tệp đã đổi kèm `+a −r`, một
   chip mỗi tệp mở diff của nó, và Review. Phần suy nghĩ gập thành một dòng ("Thinking" và vài chữ đầu), mở khi nó
   là việc mới nhất của agent đang làm.

9. **Sub-agent.** Khi agent khởi động các sub-agent (công cụ multi-agent của Codex, Task của Claude Code), chúng hiện
   tại chỗ agent khởi động chúng thành một thẻ Subagents: mỗi sub-agent một hàng với tên và vai trò, dòng đầu của
   nhiệm vụ, việc nó đang làm ("Running mvn test", "Editing Foo.java", phần đầu câu trả lời khi đã xong), nó đã làm
   bao lâu và một vòng quay chuyển dần thành dấu tích hoặc dấu chéo. Bấm một hàng mở một hộp thoại phủ gần hết cửa
   sổ, theo dõi sub-agent đó khi nó làm: nhiệm vụ của nó, rồi cuộc hội thoại riêng của nó được vẽ như cuộc chính
   (câu trả lời, phần suy nghĩ, thẻ công cụ mở và đóng được), cuộn tới mới nhất, đóng bằng Escape. Khung bên phải
   liệt kê mọi sub-agent của phiên (sub-agent lồng thì thụt vào) và mở cùng hộp thoại đó; một lời gọi mà sub-agent
   xin phép chờ dưới bản hội thoại như của chính agent, kèm tên ai đang hỏi; dòng trạng thái ghi "Waiting for 2
   subagents" khi agent đang chờ chúng. Mô hình là một `Session` riêng của sub-agent, gấp bằng cùng bộ reducer, được
   lưu trong tệp phiên (định dạng 4); các thread con của Codex được chuyển vào lượt chạy ngay khi lệnh spawn nêu tên
   chúng, kèm những gì chúng đã nói trước đó, và lượt chạy chỉ kết thúc khi chúng đã xong (CLAUDE.md, "Sub-agents").

10. **Lái giữa chừng (steering, task 8.1).** Khi agent đang làm, Enter gửi yêu cầu vào chính lượt đang chạy, như
    ứng dụng desktop của Claude: model đọc nó ở bước kế tiếp (sau khi công cụ đang chạy xong, trước lần gọi model
    sau), lượt chạy vẫn tiếp tục, và yêu cầu hiện trong bản hội thoại như lời của người dùng, ở cuối, kèm một dòng mờ
    "Sending at the next step" bên dưới cho tới khi backend báo model đã nhận; sau đó nó nằm yên ở chỗ đó và những gì
    đến sau nằm sau nó. ⌘↩ (Ctrl+Enter) thì xếp hàng, và chữ gợi ý của ô soạn nói vậy khi agent đang làm ("Message the
    agent as it works · ⌘↩ to queue"); khi rảnh, cả hai phím đều gửi. Backend không nhận một lần lái (không có lượt
    nào chạy, lượt review hoặc compact của Codex, `codex exec`) thì đưa nó vào hàng đợi phía trên ô soạn; lượt chạy
    kết thúc trước khi model đọc thì đặt nó lên đầu hàng đợi, thành yêu cầu kế tiếp; Stop trả các lần lái chưa đọc về
    ô soạn. Lần lái là `Session.Steer` (đã đọc hay chưa) trong mô hình thuần, có luật trong `SteeringLawsTest`; mỗi
    backend chuyển nó thế nào nằm trong [agent-harness.vi.md](agent-harness.vi.md), mục "Lái giữa chừng".

11. **Các bước như văn xuôi (task 8.2).** Bản hội thoại đọc như ứng dụng desktop của Claude: yêu cầu là một bong bóng
   bên phải, câu trả lời là Markdown được vẽ và không có thẻ, còn các lời gọi công cụ nằm giữa chúng gập thành một
   dòng chữ mờ ("Ran 4 commands, read README.md" kèm mũi tên). `Steps` thuần cắt các mục của phiên thành các phần, một
   phép chia (không mất, không đổi thứ tự): `Group` là một chuỗi lời gọi công cụ cùng phần suy nghĩ, checkpoint và
   lời gọi `todo_write` nằm giữa chúng (nó bắt đầu bằng một lời gọi, và call id của công cụ đầu tiên là khóa của nó);
   `Agents` là các sub-agent liên tiếp (thẻ của chúng, như trước); mọi mục khác (yêu cầu, câu trả lời, thông báo, kế
   hoạch, bản tóm tắt, và lời gọi do sub-agent thực hiện, tên dạng `name › tool`) kết thúc chuỗi và đứng riêng. Một
   yêu cầu gửi giữa lượt là một bức tường như vậy, nên nó tách chuỗi thành hai nhóm. Dòng chảy về chỉ thêm vào phần mới
   nhất và không bao giờ đổi khóa của phần đứng trước, nên không có gì bị đổi khóa hay mở lại khi lượt chạy tiếp tục.
   Dòng chữ là `Steps.summary`: các loại được đếm theo thứ tự xuất hiện lần đầu (`Ran 4 commands`, `read README.md`
   hoặc `read 3 files`, `edited Pad.java and 2 more`, `searched 2 patterns`, `fetched github.com`, `used diagnostics 2
   times`), viết hoa chữ đầu, rồi `1 failed` màu lỗi và `1 not run` màu mờ. Khi agent đang làm trong nhóm mới nhất (phiên
   đang chạy và nhóm là phần cuối, `HarnessView.lives`) dòng đó là dòng sống: vòng quay, việc đang làm (`doing`,
   `running`, kèm dấu chấm lửng) và đồng hồ; nó trở thành bản tóm tắt khi có gì đó theo sau hoặc lượt kết thúc. Dòng
   đang làm riêng vẫn còn cho khoảng giữa các nhóm (mô hình nghĩ trước lời gọi đầu tiên, viết câu trả lời sau một chuỗi)
   và cho hộp thoại của sub-agent khi phần mới nhất của nó không phải một nhóm. Nhóm đóng cho đến khi người dùng bấm,
   trừ khi có lời gọi đang chờ trả lời hoặc thất bại (`Steps.openByDefault`); khi mở, mỗi lời gọi một hàng (mũi tên, biểu
   tượng, việc đã làm, `+a −r`, trạng thái; một lệnh thì ghi lệnh đã chạy), và bấm một hàng mở chi tiết của lời gọi như
   thân thẻ trước đây (lệnh và đầu ra, diff, Open file, Open diff), tự mở với lời gọi thất bại
   (`Steps.rowOpenByDefault`). Cả hai lần bấm là khóa của `Chat.flipped`, `Chat.steps(session, firstCall)` và
   `Chat.card(session, call)`. Lời gọi của sub-agent hiện dưới dạng `name › tool` giữ thẻ của nó. Bong bóng là một hàng
   chia 3 : 7 mà bên lớn giữ bong bóng sát mép phải, nên rộng tối đa 70% và không rộng hơn chữ của nó; Copy và Revert
   vẫn nằm dưới nó khi agent rảnh. Các luật trong `StepsLawsTest` (các phần theo thứ tự chính là các mục; một nhóm
   không chứa yêu cầu, câu trả lời, thông báo, kế hoạch hay bản tóm tắt; thêm một mục chỉ đổi phần mới nhất và giữ khóa
   của nó; dòng tóm tắt nêu mỗi loại một lần theo thứ tự xuất hiện lần đầu và đếm lỗi; một nhóm mở đúng khi có lời gọi
   đang chờ hoặc thất bại) và các view trong `StepsViewTest`; ảnh sinh từ `StepsShotsTest` (`-Dlotus.shots=<thư mục>`).

   ![Một lượt: câu trả lời giữa các chuỗi bước, một chuỗi mở với một lời gọi thất bại](../images/agent-steps.png)
   ![Cùng cảnh ở giao diện tối](../images/agent-steps-dark.png)
   ![Chuỗi mới nhất đang chạy: dòng sống với đồng hồ](../images/agent-steps-live.png)
   ![Cùng cảnh ở giao diện tối](../images/agent-steps-live-dark.png)

12. **Tệp mở trong bảng (2026-12-04).** Bản hội thoại nên ở lại trước mắt khi xem một tệp; Lotuspad trước đây rời chế độ Agent sang Editor ở mỗi lần bấm tệp. Giờ bấm vào một tệp trong chế độ Agent (liên kết trong câu trả lời, Open file hay Open diff của một hàng công cụ, chip tệp của một lượt, một hàng Changes) hiện nó ở bảng bên phải, dưới một dải tab: Overview, rồi mỗi tệp đang mở một tab (`FilePreview`, tối đa 8, tệp được hiện lâu nhất đóng trước, mỗi phiên có bộ riêng). Trình xem là một trình soạn thảo chỉ đọc với màu của giao diện và các dòng phiên đã đổi ở lề; tệp phiên đã đổi có nút chuyển File | Diff (Diff là các hunk của hộp thoại diff, có chấp nhận và từ chối). Liên kết có `:12` cuộn tới và đánh dấu dòng trong 1,6 giây. Ảnh, tệp không hiện được và tệp đã mất đều tự nói ra. Copy path, Open in Editor (và nhấp đúp vào tab, hay ⌘-click) sang chế độ Editor ở đúng dòng. Tệp được đọc lại khi một công cụ hoặc một lượt kết thúc và giữ độ cuộn; tệp đang mở ở Editor hiện văn bản chưa lưu. Escape trả bàn phím về ô soạn, ⌘W và Close File Preview đóng tệp đang hiện. Bảng rộng ra cho tệp (600 px, tối đa 1400) trong khi bản hội thoại giữ nền 360 px, và độ rộng riêng này được nhớ tách khỏi độ rộng của overview. Luật trong `FilePreviewLawsTest`, luồng trong `FilePreviewTest`, luật hover và thanh chia trong `HoverLawTest` và `PanelWidthLawsTest`.

Giữ từ trước: dòng trạng thái đang làm với vòng quay, bước hiện tại và đồng hồ; hàng đợi các yêu cầu gõ khi agent
đang làm (giờ bằng ⌘↩); Revert theo từng yêu cầu (checkpoint); xin phép kèm xem trước.

## Còn lại gì

- **Chi phí.** Chưa có bảng giá, nên khung bên chỉ hiện token, không hiện tiền.
- **Model riêng cho từng phiên.** Menu đổi cài đặt của agent, mọi phiên đều dùng; muốn phiên giữ model riêng thì
  `AgentPort.run` phải nhận model.
- **Codex cạnh dịch vụ API trong cùng menu.** Menu liệt kê model của dịch vụ hiện tại; chuyển giữa Codex và khóa
  API vẫn nằm trong Cài đặt.
- **Nhảy về cuối.** Bản hội thoại theo nội dung mới khi người dùng đang ở cuối (`ScrollAnchor.END`), nhưng chưa có
  nút để quay lại sau khi cuộn lên: view không thấy được độ cuộn.
- **Hành động hiện khi hover.** Các hành động luôn hiện, nhẹ nhàng; muốn chỉ hiện dưới con trỏ thì cần cách để hover
  của một hộp làm lộ ra các con của nó.
- **Sửa và thử lại.** Revert đưa yêu cầu về ô soạn; chưa có nút Retry một lần bấm.
- **Chọn chữ.** Chưa tự cuộn khi kéo quá mép bản hội thoại, chưa Shift-click để nối dài, và Copy chưa có trong menu
  chuột phải cho chữ đã vẽ.
- **Sub-agent chưa thấy trong một lượt thật.** Việc định tuyến của Codex dựa theo mã nguồn và schema của app server
  và một server theo kịch bản; chưa chạy một lượt multi-agent thật (tốn token). Công cụ `task` riêng của AgentScope
  vẫn hiện lời gọi thành thẻ `name › tool` chứ chưa phải sub-agent.
- **Bảng.** Các cột chia đều bề ngang; chưa canh lề theo hàng `:---:`.
- **Lái kèm hình.** Một lần lái được gửi dạng chữ: hình nó nhắc tới (`@mock.png`) chỉ được gửi thành ảnh khi đi
  cùng một yêu cầu riêng.
- **Lần lái đã gửi không sửa được.** Ứng dụng của Claude cho sửa hoặc bỏ một tin đang chờ; ở đây một lần lái đang
  chờ bước kế chỉ lấy lại được bằng Stop.
- **Tác giả chưa thấy trình xem trong cửa sổ thật.** Trình xem được kiểm tra headless và qua ảnh PNG; cảm giác kéo bảng rộng hơn và dùng Escape trong cửa sổ thật thì chưa.
