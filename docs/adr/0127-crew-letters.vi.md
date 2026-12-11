# 0127. Các phiên biết tiến độ của nhau: bảng crew và thư

> Bản đọc tiếng Việt của [0127-crew-letters.md](0127-crew-letters.md). Giữ hai bản khớp nhau trong cùng một commit.

- Trạng thái: Đề xuất
- Ngày: 2026-12-11
- Phạm vi: `lotus.agent.Crew` và các công cụ của nó trên mọi backend; `Crews` và `CrewDesk` của Lotuspad; Agent view (panel phải, transcript, sidebar, header); sau đó là Lotus Studio

## Bối cảnh

ADR 0076 cho phép một agent mở các phiên do bot chạy. Nhưng các phiên chỉ nói chuyện được một chiều: phiên mở đọc phiên con bằng `session_status` và chỉnh hướng nó bằng `message_session`. Phiên con không viết ngược lên được. Các phiên cùng cha không thấy nhau. Khi phiên con xong, không ai được báo, nên phiên mở phải hỏi đi hỏi lại hoặc quên luôn. Phiên do bot chạy thì không được mở phiên nào. Người dùng chỉ thấy từng phiên trong tab riêng của nó, nên không biết ngay phiên nào đang chờ, phiên nào đang tắc, hay hai phiên đang cùng sửa một file.

Sub-agent (công cụ `task`, Task của Claude Code, một thread của Codex) thì khác. Nó là một lời gọi bên trong phiên: phiên chờ nó, nhận câu trả lời về, và dùng chung thư mục với nó. Sub-agent của Claude Code và Codex nằm bên trong backend của họ, nên Lotuspad đọc được nhưng không viết vào được. ADR này chỉ bàn về phiên. Sub-agent giữ nguyên như hiện nay và được mở qua bộ chuyển trong header (ADR 0124).

## Quyết định

### Crew

Một **crew** gồm một phiên gốc và mọi phiên được mở từ nó, ở bất kỳ tầng nào: đó là cây các liên kết `Bots.Spawned`. Mỗi phiên thuộc đúng một crew; phiên chưa mở phiên nào thì là một crew một mình. Các phiên chỉ đọc và viết trong crew của mình.

Một crew sâu tối đa 3 tầng (gốc, các con, các cháu) và chạy cùng lúc tối đa 8 thành viên. Lệnh mở phiên vượt một trong hai giới hạn này bị từ chối, kèm lý do. Quy tắc của ADR 0076 rằng phiên do bot chạy không được mở phiên nào nay trở thành giới hạn độ sâu này.

### Bảng

**Bảng** (`Crew.Board`, thuần) có một dòng cho mỗi thành viên:
- tiêu đề, bot, vai trò và phiên cha;
- pha: đang làm, chờ người dùng, rảnh, xong, lỗi hay đã đóng;
- tiến độ plan (số việc xong trên tổng, lấy từ plan cuối cùng);
- báo cáo mới nhất;
- các file đã đổi, thư mục hoặc worktree và nhánh;
- thời gian đã chạy và chi phí.

Bảng chỉ được suy ra từ các phiên, nên không thể lệch với chúng. Mỗi dòng là hàm của phiên của một thành viên, và bảng là các dòng đó xếp theo thứ tự cây. Khi phiên của một thành viên đổi, chỉ dòng của nó được dựng lại. Trong lúc áp dụng sự kiện, phiên giữ sẵn vài trường mà dòng cần đọc: số đếm của plan cuối, báo cáo mới nhất, tập đường dẫn đã đổi. Nhờ vậy dựng một dòng không phải duyệt cả transcript.

Khi hai thành viên đang chạy đều đã đổi cùng một file, mỗi bên nhận một ghi chú từ Lotuspad nêu tên file và thành viên kia. File được so theo đường dẫn tuyệt đối, nên các thành viên ở worktree khác nhau không bao giờ trùng. Bảng đánh dấu cả hai dòng. Mỗi cặp thành viên và mỗi file chỉ nhận ghi chú này một lần.

### Thư

Một **thư** đi từ thành viên này sang thành viên khác trong cùng crew:

```
Letter(id, from, to, kind, text, replyTo, hops)
kind ∈ { NOTE, ASK, ANSWER, RESULT }
```

- **NOTE**: thông tin, không cần trả lời.
- **ASK**: câu hỏi, cần một ANSWER.
- **ANSWER**: trả lời đúng một ASK; `replyTo` nêu ASK đó.
- **RESULT**: kết quả một lượt của thành viên. Lotuspad tự gửi, mô hình không bao giờ gửi.

`to` là id của một thành viên, `parent`, hoặc `all`. Thư gửi `all` phải là NOTE, và tới mọi thành viên khác.

Mỗi thư là một item trong cả hai transcript, cùng một id: chiều đi trong transcript của bên gửi, chiều đến trong transcript của bên nhận. Đây là `Session.Letter`, một item mới, nên định dạng file phiên lên phiên bản kế tiếp. Khi mô hình gửi thư, thẻ của lời gọi công cụ được gộp vào dòng thư.

Mô hình bên nhận đọc thư như văn bản từ một phiên khác: `[letter from <tiêu đề> (<bot>), <kind>] <nội dung>`. Đó là dữ liệu từ một agent ngang hàng, không phải yêu cầu của người dùng. Thư không cấp quyền gì. Mỗi bước của một thành viên vẫn hỏi người dùng theo chế độ của nó, và không thành viên nào được duyệt bước của thành viên khác.

### Chuyển thư

Một hàm thuần (`Crew.Postbox`) quyết định mỗi thư được xử lý ra sao, và `Crews` của Lotuspad thực hiện quyết định đó.

| Bên nhận | NOTE | ASK, ANSWER, RESULT |
|---|---|---|
| Đang làm | vào lượt đang chạy ở bước kế tiếp (steer của ADR 0034) | vào lượt đang chạy ở bước kế tiếp |
| Chờ người dùng (duyệt quyền, câu hỏi) | giữ lại tới khi người dùng trả lời | giữ lại tới khi người dùng trả lời |
| Rảnh | giữ lại, đưa vào lượt kế tiếp | mở một lượt mới |
| Đang chờ trong `wait_for_sessions` | trả về qua lời chờ đó | trả về qua lời chờ đó |
| Đã đóng, hoặc worktree đã bị xóa | từ chối, báo ngay cho bên gửi | từ chối, báo ngay cho bên gửi |

Thư không bao giờ cắt ngang một lời gọi công cụ đang chạy hay một thẻ đang chờ người dùng.

**RESULT.** Khi một lượt do thư hoặc do lệnh mở phiên khởi động kết thúc, Lotuspad gửi RESULT cho thành viên đã khởi động lượt đó. RESULT gồm:
- câu trả lời cuối của lượt, cắt còn 4.000 ký tự (giữ đầu và cuối);
- các file đã đổi, kèm số dòng thêm và bớt;
- tình trạng của plan.

Lượt do người dùng gõ trong tab của thành viên đó thì không gửi RESULT, vì người dùng đang ở đó; bảng vẫn hiện tình trạng của nó.

**Mọi ASK đều được trả lời.** Nếu bên nhận dừng, lỗi hoặc đóng trước khi trả lời, Lotuspad trả lời thay ("<tiêu đề> đã dừng trước khi trả lời"). Nhờ vậy không ai chờ một câu trả lời sẽ không bao giờ đến.

**Không có vòng lặp.**
- ANSWER và RESULT không cần trả lời.
- Một lượt chỉ do ANSWER, RESULT hoặc NOTE khởi động mà kết thúc không có chữ nào thì kết thúc lặng lẽ: không hiện gì, không báo ai.
- Phần mô tả công cụ dặn mô hình chỉ viết kết quả, vướng mắc và câu hỏi, không bao giờ viết lời xác nhận kiểu "đã nhận".

**Số chặng (hops).** Mỗi thư mang `hops`: số lượt do thư khởi động kể từ lần cuối người dùng làm gì đó trong crew. Tới 8 chặng thì thư bị giữ lại, và crew hiện trong Needs you là "tạm dừng: trao đổi quá nhiều", có nút Resume. Bất kỳ tin nào của người dùng cũng đưa số đếm về 0.

### Công cụ

Tên các công cụ của ADR 0076 giữ nguyên, để prompt và danh sách công cụ được phép hiện có vẫn chạy. Có thêm hai công cụ mới. Mọi backend có cùng bộ công cụ: agent riêng của Lotuspad dùng dạng công cụ Java, Claude Code và Codex dùng qua `CrewServer`.

| Công cụ | Làm gì | Hỏi người dùng |
|---|---|---|
| `list_bots` | như cũ | không |
| `spawn_session(bot, title, prompt)` | như cũ; bị từ chối khi vượt giới hạn độ sâu hoặc số phiên chạy | theo chế độ |
| `session_status(session)` | dòng của thành viên đó trên bảng, hoặc cả bảng khi để trống; nay đọc được mọi thành viên trong crew, không chỉ con của bên gọi | không |
| `message_session(session, text, kind, reply_to)` | gửi một thư; `session` là một thành viên, `parent` hoặc `all`; `kind` là `note` (mặc định), `ask` hoặc `answer` | theo chế độ |
| `wait_for_sessions(sessions, until, seconds)` | chờ tới khi các thành viên được nêu (mọi thành viên nếu để trống) đạt `until`: `result` (mỗi thành viên đã gửi RESULT), `any` (thư đầu tiên gửi cho bên gọi) hoặc `idle`; tối đa 600 giây; trả về các thư đã tới và bảng | không |
| `report_progress(text)` | ghi báo cáo của bên gọi lên bảng; một dòng, tối đa 200 ký tự | không |

Claude Code và Codex được đặt thời gian chờ cho công cụ MCP ít nhất bằng lần chờ dài nhất. Sẽ thử với các CLI thật, như đã làm cho ADR 0076.

### Giao diện

**Tab Crew** ở panel phải, cạnh Timeline, Context và Changes. Tab hiện khi crew của phiên đang xem có nhiều hơn một thành viên.

```
Crew · 3 running · 1 needs you                              [Message all]
┌ Move checkout (root)            ● running   3/5 ▓▓▓░░  12m  $0.84
├─ Bo · worker  Port client       ● needs you 2/3 ▓▓░    6m   $0.21   Open  Message
│   "Waiting for OK to run mvn test"
├─ Cy · tester  Refund tests      ◌ running   1/4 ▓░░░   4m   $0.10
│   ⚠ also changed PaymentsClient.java (Bo)
└─ Ada · explorer Find callers    ✓ done                 2m   $0.03   Review 3 files
```

- Mỗi thành viên một dòng, theo thứ tự cây, gồm:
  - dấu trạng thái (như ADR 0124), bot, vai trò và tiêu đề;
  - pha và tiến độ plan;
  - thời gian và chi phí.
- Dưới mỗi dòng là báo cáo mới nhất, hoặc cảnh báo trùng file.
- Nhấn vào dòng thì mở phiên đó. Message mở một ô nhập một dòng ngay dưới dòng đó. Review mở các thay đổi của thành viên đó.
- **Message all** gửi chữ người dùng gõ tới mọi thành viên đang chạy, như yêu cầu của chính người dùng.

**Trong transcript:**
- mỗi thư là một dòng gọn, `← From Bo · ask` hoặc `→ To Cy · note`; nội dung dài hơn ba dòng thì được gập lại;
- RESULT là một thẻ, gồm phần đầu câu trả lời, các file đã đổi, và hai nút Open, Review changes.

**Sidebar** (ADR 0124): dòng của phiên cha tổng hợp crew, ví dụ "2 running · 1 needs you", kèm một thanh mảnh thể hiện tiến độ plan của crew. Thành viên đang chờ người dùng vẫn nằm trong Needs you như trước.

**Header** (ADR 0124):
- breadcrumb hiện đủ đường đi, `root › Bo › …`;
- bộ chuyển ⇅ liệt kê sub-agent của phiên và các thành viên crew, với biểu tượng khác nhau: sub-agent là một lời gọi, thành viên là một phiên.

**Thông báo:** hiện toast khi một thành viên mà người dùng không đang xem làm xong hoặc đang chờ người dùng. Crew bị tạm dừng nằm trong Needs you.

**Dừng một thành viên** khi bên dưới nó còn thành viên đang chạy thì phải hỏi trước (ADR 0085): Stop all, hoặc Only this. Mặc định là Only this.

**Trajectory** (ADR 0124) có thêm chế độ Crew: mỗi thành viên một làn theo thời gian thật, có dấu ở mỗi thư. Chế độ này làm khi đã có thời gian thật từ ADR 0125.

### Luật

Mỗi luật có một property test bằng jqwik.

- Bảng là hàm của các phiên thành viên: cùng các phiên cho cùng một bảng. Đổi một thành viên chỉ dựng lại một dòng.
- Một thư đã chuyển nằm trong đúng hai transcript: chiều đi một lần ở bên gửi, chiều đến một lần ở bên nhận. Chuyển lại lần nữa không đổi gì.
- Không thư nào ra khỏi crew của nó.
- ANSWER trả lời một ASK đã gửi cho chính bên gửi ANSWER đó. Mỗi ASK có nhiều nhất một ANSWER.
- Mọi ASK đều kết thúc bằng một câu trả lời: của bên nhận, hoặc của Lotuspad khi bên nhận dừng, lỗi hay đóng.
- `Postbox` là hàm toàn phần: mỗi loại thư và trạng thái bên nhận cho đúng một quyết định, như bảng trên.
- Một chuỗi lượt do thư khởi động mà không có hành động nào của người dùng thì dừng ở 8 chặng.
- Ghi chú trùng file được gửi nhiều nhất một lần cho mỗi cặp và mỗi file.
- Crew không bao giờ sâu quá 3 tầng và không bao giờ chạy quá 8 thành viên.

### Chi phí

Bảng có tối đa 8 dòng đang chạy, và mỗi dòng được dựng từ các trường phiên đã giữ sẵn. Khung hình của phiên đang xem không tăng theo độ dài transcript của các thành viên khác, và một từ được stream ở một thành viên chỉ dựng lại nhiều nhất là dòng của chính nó (quy tắc 7). `LongBench` có thêm một crew 8 thành viên, mỗi thành viên 10.000 mục, stream ở một thành viên; đo trước và sau.

### Thứ tự làm

1. `lotus-agent`:
   - `Crew.Board`, `Crew.Postbox` và `Session.Letter`, kèm các luật;
   - phiên bản kế tiếp của định dạng file phiên (ghi và đọc), file cũ vẫn đọc được;
   - tham số và mô tả mới cho các công cụ trên cả ba backend.
2. Lotuspad:
   - trong `Crews`: chuyển thư, RESULT, trả lời thay khi bên nhận dừng, số chặng, ghi chú trùng file;
   - tab Crew, dòng thư và thẻ RESULT, tổng hợp ở sidebar, đường đi trong header, toast, hộp hỏi khi dừng;
   - test headless và ảnh chụp 1920×1080.
3. Chế độ Crew của Trajectory, sau ADR 0125.
4. Lotus Studio, giữ giống Lotuspad bằng test so điểm ảnh.

## Hệ quả

- Mỗi thành viên biết mọi thành viên khác đang ở đâu mà không phải hỏi từng người. Kết quả của thành viên làm xong tự tới bên đã yêu cầu, không phải hỏi liên tục.
- Các thành viên có thể làm song song trên cùng một việc và phối hợp với nhau. Hai phiên cùng sửa một file được báo ngay, khi vẫn còn kịp tránh xung đột.
- Thư chỉ tốn token khi cần. NOTE gửi tới thành viên đang rảnh chờ lượt kế tiếp của nó, và các lượt lặng lẽ không hiện gì.
- Định dạng file phiên lại đổi. Nếu phát hành cùng ADR 0125 thì hai thay đổi dùng chung một phiên bản định dạng.
- Sub-agent vẫn nằm ngoài crew: chúng không nhận thư được, vì sub-agent của Claude Code và Codex nằm trong backend của họ.
- Chưa quyết định ở đây: một crew dùng chung giữa nhiều cửa sổ, một thành viên chạy trên máy khác, và thư có đính kèm file.
