# Ổn định: crash, hết giờ và treo (2026-12-04)

> Bản đọc tiếng Việt của [stability.md](stability.md). Sửa cả hai trong cùng một commit.

Người dùng báo Lotuspad "hay crash, timeout và treo". Họ chạy app macOS đã đóng gói (Metal, JWM) trên một project Maven nhiều module lớn (ezyfox-server), với jdtls từ Homebrew và backend Codex có sub-agent. Ghi chú này liệt kê bằng chứng, những gì đã đo, những gì đã đổi, và những gì vẫn chưa biết.

## Bằng chứng

1. **Một ngoại lệ làm đóng băng cửa sổ vĩnh viễn.** `~/Library/Logs/Lotuspad.log` có 527 bản `IllegalArgumentException: width must be finite and >= 0`, ném từ `Editors.minimap` bên trong `Interaction.overlay` bên trong `Host.paint`, mỗi frame một lần, ngày 2/12. Bản thân lỗi đã được sửa ở 56d90ee. Bài học là kiểu hỏng: một ngoại lệ trong view, layout, overlay hay paint bị ném ở mọi frame, không gì được vẽ, và người dùng không được báo gì. Ngoại lệ trong log không có giờ, và từ bản sửa đó log không còn ngoại lệ Java nào, nên cái gì treo hôm nay cũng không để lại dấu vết.
2. **Treo 8 s khi shape chữ.** `/Library/Logs/DiagnosticReports/Lotuspad_2026-12-02-210609_*.hang`: luồng chính không phản hồi 8 s, bận CPU trong `Shaper.shape` → `ParagraphImpl.layout` → `FontMgrRunIterator` → ICU `ubrk_open` của Skia, footprint 1,5 GB.
3. **Language server.** Mỗi yêu cầu LSP chờ 10 s (`TIMEOUT_S`), không gì bị hủy, và con trỏ khởi động vài câu hỏi mỗi lần dừng (hover, dò link, highlight). `language/status` và `language/eventNotification` của jdtls bị bỏ qua, nên LSP4J ghi 290 và 55 cảnh báo "Unsupported notification method".
4. **Backend agent.** `CodexServer.call` báo "Codex did not answer <method>" sau 60 s.
5. **Ghi đĩa.** Một tiến trình `java` ghi 34 GB trong 10 giờ ngày 3/12 (`java_2026-12-03-134914_*.diag`), chạy từ JDK SDKMAN của người dùng.
6. **Crash menu.** `~/Library/Logs/DiagnosticReports/java-2026-12-02-202241.ips` là SIGABRT trong `-[NSApplication setMainMenu:]` → `-[NSMenu _setMenuName:]`, từ một lần chạy khi đang phát triển.

## Đã đo gì, và đã đổi gì

### Fault (bằng chứng 1)

Không gì ném ra làm dừng vòng lặp nữa. `Loop` biến mọi lần ném thành một `lotus.api.Fault`:

- `update` ném thì giữ trạng thái trước message, và việc của nó không bao giờ khởi động.
- View hay layout ném thì cây tốt cuối cùng vẫn ở trên màn hình. `Loop.stale()` nói vậy, và cửa sổ vẽ một dòng dọc đáy.
- Command ném vượt qua `Result` của nó (một `Error`, hàm kết quả, message null) thì không gửi gì.

Host ghi từng fault qua `Report`. Lần đầu nó ghi cả stack, rồi một dòng ở lần thứ 2, 4, 8..., rồi stack lại sau 60 s yên. Lotuspad hiện nó thành một toast lỗi có Copy details. Host cửa sổ cũng sống sót khi một bước input, overlay hay paint ném: nó vẽ overlay tốt cuối cùng, hoặc một màn hình lỗi đơn giản. `Report.catchUncaught()` ghi mọi luồng chết.

Một lần chạy thử với view ném ở mỗi trạng thái lẻ đã ghi stack một lần và "again, 2 times", "again, 4 times", và cửa sổ vẫn vẽ các trạng thái tốt. Trước đây, cùng chương trình đó ném ở mọi frame và không vẽ gì.

Các luật trong `FaultLawsTest` phủ phần này: với mọi kịch bản message có update và view hỏng chèn ngẫu nhiên, vòng lặp vẫn trả lời và trạng thái là trạng thái tốt cuối cùng.

### Thời gian của luồng UI (mới)

`Watchdog` đo giờ từng pha trên luồng UI. Khi một việc vượt 250 ms, nó ghi stack của luồng kèm pha và lớp của message, lại mỗi 5 s khi còn nghẽn, và thêm một lần khi xong. Command chậm hơn 3 s được ghi, và một bảng thời gian đi đâu được ghi khi thoát.

Một lần khởi động nhàn rỗi 25 s trên bản sao ezyfox cho bảng này:

| pha | số lần | trung bình ms | tối đa ms |
|---|---|---|---|
| frame | 101 | 1,86 | 34,8 |
| event | 115 | 0,21 | 14,7 |
| update | 6 | 1,50 | 7,4 |

### Shape chữ và chi phí frame (bằng chứng 2)

`FrameBench` được mở rộng với các trường hợp nặng và chạy `SkiaText` thật. Paint raster CPU ở 2400x1600 tốn khoảng 6 tới 7 ms của mỗi con số dưới đây.

| Trường hợp | Trước | Sau |
|---|---|---|
| Mở một dòng 300.000 ký tự, không wrap | không xong sau 30 phút | 10,7 ms |
| Mở cùng dòng đó, có wrap | hơn 60 s | 18,8 ms |
| Gõ trong dòng đó | không đo được | 7,3 ms (1,5 ms không tính paint) |
| Mở file Java 30.000 dòng | 85 ms lúc lạnh | 14,8 ms |
| Gõ trong file đó | 10,0 ms | 8,8 ms (2,2 ms không tính paint) |
| Transcript 300 mục với output tool 20.000 dòng: frame đầu | 5.084 ms | 204 ms lúc lạnh, 40 ms lúc nóng |
| Cùng transcript, đang stream | ít nhất 5 s một frame | 16,7 ms |
| Hiện 2.000 tham chiếu | 236 ms (8.004 paragraph được shape) | 124 ms (4.004) |
| Mở review 80 file | 344 ms | 124 ms |
| Thư mục 5.000 file đang mở, một frame | 62,8 ms (p95 110,8) | 18,9 ms (p95 22,1) |

Đây là các nguyên nhân tìm được:

- **Nguyên nhân khả dĩ nhất của lần treo 8 s.** Một dòng editor được dàn rộng 1.000.000 px với một dòng. Dấu ba chấm sau đó shape mọi tiền tố của nó, từng grapheme một. Giờ nó chia đôi dần tới chỗ cắt. Báo cáo treo không có frame Java, nên mối liên hệ này khả dĩ nhưng chưa chứng minh.
- **Wrap đếm lại cột.** Nó đếm cột từ đầu dòng ở mỗi chỗ cắt; giờ nó mang cột theo.
- **Dòng dài là các ô.** Dòng dài hơn 1.000 ký tự được dàn theo ô bằng bước tiến của font và chỉ vẽ phần hiện ra. Dòng dài hơn 20.000 ký tự không được lex, đúng giới hạn của VS Code.
- **Transcript tính lại mỗi frame.** Mỗi thẻ sửa file chạy một diff Myers ở mọi frame. Mỗi lượt đã xong tìm trong output của từng lệnh ở mọi frame. `Diffs` và `AgentFiles.named` giờ nhớ cả hai.
- **Cache paragraph bị xóa liên tục.** Một danh sách dài hơn 512 paragraph SkiaText giữ bị shape hai lần mỗi frame. Chữ được đo ở bề rộng ít nhất bằng các dòng của nó giờ dùng lại kích thước không giới hạn.
- **Frame ổn định không shape gì.** Frame nghỉ shape 0 paragraph, 0 glyph run và 0 lần gọi shaper.

### Chặn luồng UI

- **`ScopeAgents` giữ khóa khi kết nối MCP server.** Việc đó mất tới 40 s mỗi server. Luồng UI đọc `settings()`, `model()`, `ready()` và `canUseCodex()` dưới cùng monitor, nên một menu hay Settings bị đóng băng. Giờ chúng là các lần đọc không khóa.
- **Khởi động chờ `PATH` của login shell.** Nó mất 1,3 s ở đây, và tới 20 s khi một file rc của shell treo. Giờ khởi động chờ tối đa 3 s, rồi dùng `PATH` lần khởi động trước đã giữ.
- **git status đi qua thư mục bị ignore.** `git status --ignored` đi qua `node_modules` ở mỗi lần làm mới: 180 ms so với 40 ms với `--ignored=matching`. Lần đọc giảm từ 226 tới 261 ms xuống 78 tới 103 ms trên một project 58.000 file.
- **Panel thư mục không có giới hạn.** Giờ nó hiện 1.000 mục của một thư mục và nói còn bao nhiêu nữa.
- **Watcher vẫn nhỏ.** Nó đăng ký thư mục gốc, các thư mục đang mở, thư mục của các file đang mở và thư mục của git: 4 cho project thử, bất kể kích thước.
- **Mọi thứ khác vẫn ở ngoài luồng UI.** Cuộc rà soát đã grep `env.*`, `Files`, `ProcessBuilder` và future trong các đường update. Tất cả chạy trong `Cmd.perform` hoặc `Cmd.stream`, trừ vài lần gọi `stat` đơn lẻ.
- **Mỗi message đi qua search path của từng file đang mở.** Trên Windows watchdog bắt được `update Code.Event` giữ luồng UI 250 ms, và ngay sau khi mở app là 2,3 s, với stack trong `Programs.find` → `Files.isRegularFile`. `Code.sync` và `Decor.follow` hỏi `LspClients.language` về mọi tài liệu đang mở ở mỗi message, và mỗi câu trả lời đi qua search path (18 thư mục, mỗi thư mục bốn tên `PATHEXT`): khi jdtls đang import một project thì mỗi lần `stat` tốn 1 tới 35 ms, nên một message phải chờ 250 ms tới 2,3 s. Giờ chỗ một chương trình nằm, và chỗ nó không nằm, được giữ theo tên cho tới `Restart Language Servers` (`LspClients.restart`), cũng là chỗ việc đọc lại `servers.json` vốn đã đi qua, hoặc tới khi một lệnh chạy xong tốt đẹp (`Code.Recheck` gọi `LanguagePort.rescan`), nên một server cài từ nút Install được tìm thấy ngay (`LspSearchLawsTest`); một lần trượt giờ chỉ được tin trong mười giây, nên server cài ở bất kỳ terminal nào trong lúc Lotuspad đang chạy cũng được tìm thấy mà không cần mở lại (2026-12-09); một `servers.json` vẫn được đọc lại ngay khi thời gian của nó đổi, nên sửa nó có hiệu lực tức thì. Chỗ của `servers.json` gần nhất của project (một lần `stat` `.lotuspad/servers.json` ở mọi thư mục lên tới home, cho mỗi file đang mở ở mỗi message) cũng được giữ theo thư mục: đi lại sau hai giây, ngay lập tức khi bộ theo dõi thư mục báo một thay đổi ở thư mục đó hoặc phía trên (`Pad.Changed` → `LanguagePort.foldersChanged`), và sau một lần rescan hay restart, nên một message khi đã ấm chỉ tốn ba lần `stat` (file của người dùng, của project, bản ghi trust) dù thư mục sâu bao nhiêu (`LspSearchLawsTest`). Log trên Windows giảm từ 44 lần nghẽn luồng UI (một lần 3 s) trong chín phút xuống không còn lần nào sau lần vẽ lúc khởi động.

### Language server (bằng chứng 3)

Các số này lấy từ `RealProjectTest` trên bản sao ezyfox với jdtls 1.63, hai lần chạy trước thay đổi và hai lần sau.

| | Trước | Sau |
|---|---|---|
| Câu hỏi của con trỏ đang bay cùng lúc | 18 và 29 | 4 |
| Câu hỏi của con trỏ chậm nhất | 5,7 và 7,8 s | 0,6 s |
| Câu hỏi của con trỏ bị hủy | 0 | 24 và 25 |
| Cảnh báo "Unsupported notification" | 12 và 14 | 0 |
| Find References của `EzyPacket` (151 chỗ) | 8,5 và 10,9 s | 11,0 và 11,8 s |

Đây là các nguyên nhân:

- **Câu hỏi của con trỏ chồng chất.** Không gì bị hủy, nên chúng chờ sau nhau.
- **Server chết thì chết luôn.** Câu hỏi đang bay chờ 10 s để nhận "TimeoutException: null", và mọi câu sau thất bại với "Stream closed" cho tới khi khởi động lại bằng tay.
- **Câu hỏi có thể đi nhầm server.** Khi mở hai thư mục, một câu hỏi có thể tới server của thư mục kia.
- **Tiến độ của jdtls bị bỏ qua.** Thanh trạng thái báo "ready" khi jdtls còn đang import.

Chính sách giờ là dữ liệu (`LspPolicy`):

- **Câu hỏi thụ động** chờ 10 s và im lặng dù có chuyện gì. Mỗi loại tối đa một câu đang bay mỗi server, và câu sau hủy câu trước.
- **Câu hỏi chủ động** chờ 60 s và hiện tiến độ trên thanh trạng thái. Escape hủy chúng. Khi server đang nạp, chúng trả lời "jdtls is still loading the project".
- **Server chết** được báo một lần và khởi động lại sau 1, 5 và 30 s, rồi để dừng.
- **Khi thoát,** mỗi server và các tiến trình con của nó bị kết thúc.

### Backend agent (bằng chứng 4)

Đây là các nguyên nhân, tìm được khi đọc code:

- `CodexServer` chờ `inbox.take()` không giới hạn, nên một app server im lặng làm lượt treo mãi.
- `call()` chờ 60 s dưới một monitor mà `initialize` cũng giữ, nên Stop và các phê duyệt xếp hàng sau một lần khởi động.
- Bộ đọc của Claude Code cũng chờ `take()` không giới hạn.
- AgentScope thử lại mọi lỗi, cả 401 lẫn 429, và không có giới hạn khi nghẽn.
- Các lệnh git của `FolderSnapshot` đọc output trước khi chờ, nên giới hạn thời gian của chúng không bao giờ có tác dụng.

Giờ:

- **Tiến trình chết** kết thúc lượt kèm mã thoát và stderr. Yêu cầu sau tiếp tục thread.
- **Backend im lặng** hiện "Waiting for Codex… 45 s" từ giây thứ 15 và bị bỏ cuộc sau 10 phút.
- **Stop** kết thúc lượt ngay.
- **AgentScope** thử lại 429, 5xx, quá tải và rớt kết nối tối đa 5 lần, từ 2 s tới 30 s, nói trên dòng trạng thái.

Mọi trường hợp chạy với tiến trình giả có kịch bản. Không lượt thật nào được khởi động.

Output của tool được giữ tối đa 64 KB, đầu và đuôi. Với một phiên 300 output, 100 cái dài 20.000 dòng:

| | Trước | Sau |
|---|---|---|
| Kích thước file | 218 MB | 6,7 MB |
| Mã hóa | 605 tới 789 ms | 12 tới 27 ms |
| Ghi | 178 tới 233 ms | 7 tới 13 ms |

### Phiên dài (mới)

`LongBench` (trong test của `lotus-pad`, `mvn verify` không chạy) đo từng phần của một frame theo độ dài transcript. `SpinBench` đếm số frame được vẽ khi không có gì được bấm. Trung vị trên CPU, trước và sau, ở 2.000 mục (42.976 box đã layout):

| Mỗi lần gọi | Trước | Sau |
|---|---|---|
| Nhịp đồng hồ | 8,79 ms, 12.971 KB | 1,01 ms, 509 KB |
| Di chuột | 22,89 ms, 25.983 KB | 1,64 ms, 1.060 KB |
| Overlay | 6,24 ms | 1,27 ms |
| Lăn chuột | 29,97 ms | 12,47 ms |
| Refresh sau một message | 59,38 ms, 51 MB | 40,72 ms, 21 MB |

Đã đổi gì:

- **Một lượt đi cho mỗi cây đã layout.** `Index` liệt kê, trong một lượt đi, những gì runtime tìm ở mỗi bước: các node nhận focus, các box cần hiện ra, các box có style, đang vào, đang ra và chạy vòng, và chord sink. `Measured` giữ nó. Một bước không đổi gì giờ chỉ đi qua các box đó.
- **Editor không đổi được bỏ qua.** Refresh giữ nguyên trạng thái của editor khi text vẫn là cùng rope, không xin vùng chọn mới và không cuộn.
- **`Rope.contentEquals`** so text với một string bằng độ dài và hash trước, không dựng string.

- **Cache theo cỡ phiên.** Cache của reply đã vẽ, Markdown đã đọc, diff, input và output của tool giữ 512 tới 1.024 mục. Một cuộc hội thoại vẽ mọi mục theo thứ tự mỗi frame, nên quá cỡ đó thì mọi lần tra đều trượt. Giờ chúng giữ 8.192 mục và 32 triệu ký tự. Ở 2.000 mục, view từ 60,4 ms và 153 MB cấp phát mỗi frame xuống 13,9 ms và 28 MB, heap sau GC từ 36 lên 37 MB.
- **Không đọc đĩa mỗi frame.** View nhìn mọi file mà một request nhắc tới ở mỗi frame, và đọc lại mọi ảnh khi cuộc hội thoại có hơn 8 ảnh. Một đường dẫn chứa gì (không có, một file, một ảnh) được nhìn một lần, và giữ tới 256 ảnh và 128 MB.

- **Output của lệnh trong bộ nhớ có giới hạn.** `execute` đọc toàn bộ output của một lệnh vào bộ nhớ, và một lệnh chuyển xuống nền thì cứ thêm vào đó. `Captured` giữ 30.000 byte đầu và megabyte cuối, và đếm phần còn lại. `OutputTail` giữ các chunk dùng chung, nên một lần thêm chỉ chép byte của nó, không chép cả đuôi 64 KB. Text cuối của mỗi file Codex sửa được giữ cho 256 file dùng gần nhất.

- **Frame dùng lại** ([ADR 0059](../adr/0059-incremental-frames.vi.md)). Layout lấy lại câu trả lời của lần layout trước cho các instance node hai cây cùng có, và các phần của cuộc hội thoại được memo theo những gì chúng đọc, nên một từ được stream chỉ layout những gì đã đổi. Ở 2.000 mục: view 13,9 → 6,2 ms, layout 57,9 → 2,3 ms, refresh 35 → 15,2 ms; heap sau GC 39 MB.

- **Bước vào một cây mới rẻ hơn.** Khi dịch cây theo offset cuộn, mọi box không di chuyển (nằm ngoài mọi box đang cuộn) được giữ nguyên, và không còn box hoá một offset cho mỗi box. Đường dẫn của mỗi node trong `Index` dùng chung đường dẫn của node cha, thay vì một bản sao cho mỗi node nhận focus. `Index` cũng liệt kê các lưới terminal cần được báo kích thước, thứ mà bước refresh trước đây phải duyệt cả cây để tìm. Ở 2.000 mục, refresh cấp phát 18 MB thay vì 23 MB.

- **Phiên lưu theo khối** ([ADR 0060](../adr/0060-sessions-saved-by-blocks.vi.md)). Mỗi text của một file phiên được ghi một lần, và các phiên bản sau của một file được ghi thành các chỉnh sửa theo dòng; một lần lưu sau thêm một khối những gì đã đổi. Ở 2.000 mục với 100 file được sửa trong 5 lượt, file giảm từ 14.338 KB xuống 879 KB, mã hoá từ 41,2 xuống 3,4 ms, đọc lại từ 66,0 xuống 4,2 ms, và một lần lưu của một lượt từ ghi 14 MB xuống một khối 4 KB.

- **Transcript theo cửa sổ** ([ADR 0061](../adr/0061-windowed-transcript.vi.md)). Cột của cuộc hội thoại đo mọi mục nhưng chỉ đặt những mục trong khoảng một chiều cao view quanh phần đang hiện: 360 box ở 2.000 và ở 8.000 mục. Cuộn vượt qua chúng thì layout lại cùng cây không cần view. Ở 2.000 mục: refresh 13,3 → 0,40 ms, bước lăn chuột 8,2 → 0,08 ms, view 6,1 → 3,4 ms, layout 2,3 → 1,0 ms, heap 39 → 31 MB. Ở 8.000 mục: refresh 128 → 0,39 ms, bước lăn chuột 55 → 0,09 ms, view 26 → 8,6 ms, layout 15 → 4,1 ms, heap 117 → 86 MB.

Vẫn tăng theo transcript: view (tra memo cho mọi mục, 8,6 ms ở 8.000 mục) và layout (kích thước đã đo của mọi mục, 4,1 ms). Các bước của runtime thì không còn.

Nút định vị tệp trên thanh Files ([ADR 0043](../adr/0043-folder-panel-and-editor-panes.vi.md)) dùng lại cơ chế cuộn đến dòng của runtime. Hai lượt chạy `LongBench frames` trên macOS Apple Silicon đo refresh của transcript ở 500 mục mất 0,22–0,23 ms và cấp phát 228–231 KB mỗi lần trước thay đổi, rồi 0,27–0,28 ms và 228–229 KB sau thay đổi. Ở 2.000 mục, refresh mất 0,16–0,18 ms và cấp phát 215–217 KB trước, rồi 0,22–0,23 ms và 215–217 KB sau. Các khoảng thời gian lấy theo trung vị từng lượt chạy, còn cấp phát lấy theo trung bình. Cả hai phiên bản đặt 356 box ở 500 mục và 360 box ở 2.000 mục.

Tài liệu của một editor ([ADR 0017](../adr/0017-keyboard.vi.md), `Editor.document`) thêm vào `Interaction.refresh` một phép `equals` cho mỗi editor, giữa id của editor và id mà lịch sử undo của nó giữ, và chỉ cho editor bắt đầu lại khi hai id khác nhau. Mỗi bên hai lượt chạy `LongBench frames` trên macOS Apple Silicon, trước (f482d74e) và sau, lấy trung vị và cấp phát trung bình mỗi lần gọi: ở 500 mục, refresh 0,22–0,27 ms và 80 KB trước, 0,21–0,23 ms và 80–81 KB sau; ở 2.000 mục, refresh 0,12–0,15 ms và 76–79 KB trước, 0,12–0,14 ms và 77 KB sau; view và layout nằm trong cùng mức nhiễu (view ở 2.000 mục 0,91–1,13 ms trước, 0,98–1,10 ms sau). Cả hai phiên bản đặt 376 box ở 500 mục và 380 box ở 2.000 mục. Chi phí không tăng theo độ dài transcript.

- **Inlay và paint** ([ADR 0062](../adr/0062-inlays-and-paints.vi.md)) để transcript như cũ: ở 2.000 mục, view 3,59 → 3,29 ms, layout 1,13 → 1,12 ms, refresh 0,46 → 0,48 ms, với cùng lượng cấp phát mỗi lần gọi. Trong editor (`FrameBench editor`, một file 2 MB gồm 45.296 dòng), việc gõ và cuộn không đổi trong phạm vi nhiễu: gõ 12,7 và 13,3 ms một frame trước, 13,4 ms sau (lần chạy kia 18,4 ms là nhiễu, như paint của nó cho thấy). Với câu trả lời của server ở mọi dòng (`FrameBench decorated`: 45.297 hint và 63.415 dấu), một phím gõ tốn 19,3 tới 22,3 ms. Các câu trả lời được mang qua lần sửa (update, 1,5 ms) và các inlay cùng paint được tạo lại (view, 5,2 tới 6,0 ms). Cuộn giữ ở 9,3 ms. Chi phí đó tăng theo số câu trả lời trong file, không theo phiên.

- **Ngắt dòng theo độ rộng khi vẽ** (`DisplayMap.Widths`: các hàng của font tỉ lệ, như ô soạn, lấp đầy độ rộng mà chúng ngắt) để transcript như cũ. Bốn lần chạy ở 2.000 mục, trung vị trước và sau: view 1,55 tới 2,07 ms trước, 1,81 tới 2,03 ms sau; layout 0,32 tới 0,57 ms trước, 0,47 tới 0,56 ms sau; refresh 0,13 tới 0,24 ms cả hai; cấp phát mỗi lần gọi như nhau (view 1.995 tới 2.004 KB, layout 239 tới 243 KB). Font đơn cách giữ `CELLS`, nên editor code chỉ đo thêm một chuỗi đã cache mỗi lần `metrics` và không gì cho từng ký tự. Độ rộng của font tỉ lệ được giữ theo measurer và font: ASCII trong một mảng, grapheme khác trong một map tối đa 4.096.

- **Hash của một key, được giữ lại.** `Key` là một lớp final tính hash của giá trị một lần, vì runtime băm một key cho mọi node có key mà nó duyệt, mỗi frame, và hash của giá trị record từng bị tính lại ở mỗi lần gọi. `NodeId.equals` vốn đã bị chặn bởi độ sâu: nó dừng ở tổ tiên đầu tiên mà hai id dùng chung như một thể hiện, và hash hoặc một bước khác nhau kết thúc nó ngay. Hai lần chạy ở 2.000 mục, trung vị trước và sau, như nhau trong phạm vi nhiễu: view 3,79 tới 4,81 ms trước, 4,40 tới 4,44 ms sau; layout 1,72 ms cả hai lần trước, 1,31 tới 1,78 ms sau; refresh 0,52 tới 0,55 ms trước, 0,54 tới 0,66 ms sau; cấp phát mỗi lần gọi như nhau. Các key trong transcript phần lớn là chuỗi, mà Java đã giữ sẵn hash; một key kiểu record được lợi hơn.

- **Nút chạy đọc một file lớn một lần** ([ADR 0065](../adr/0065-run-buttons.vi.md)). `FrameBench editor` (một file Java 2 MB gồm 45.296 dòng) cho thấy view của Lotuspad mất 170 tới 190 ms mỗi frame, cả khi cuộn lẫn khi gõ. `Runnables` tìm main và test trong toàn bộ văn bản ở mọi frame: memo của nó không giữ gì nặng hơn một phần mười sức chứa, mà 2 MB nặng hơn. Memo giờ chứa 64 triệu ký tự, và một dòng chỉ được thử với một mẫu khi nó có từ mà mẫu cần (`package`, `class`, `@`, `main`), và chỉ được sao chép bỏ chú thích và chuỗi khi nó có dấu nháy hoặc dấu gạch chéo. Hai lần chạy, trung vị: cuộn 184 tới 194 ms mỗi frame trước, 12,3 tới 14,7 ms sau (view 168 tới 176 → 1,7 tới 2,1 ms); gõ 189 tới 209 ms trước, 37,5 ms sau (view 169 tới 188 → 17 ms). Một phím gõ vẫn đọc lại toàn bộ văn bản cho các nút chạy, nên gõ trong file lớn tốn theo cỡ file, không theo cỡ session.
- **Frame của editor làm ít hơn.** Đường kẻ thụt lề từng tính một vị trí caret, bằng cách layout một dòng toàn dấu cách, cho mỗi đường ở mỗi hàng; giờ chúng tính một lần cho mỗi độ sâu trong một frame. Tô màu từng sao chép trạng thái dòng và lex mọi dòng đang hiện ở mỗi frame; một văn bản và cửa sổ không đổi giờ dùng lại token và trạng thái như cũ (luật: `HighlightLawsTest`, một cửa sổ hiện lại không lex gì), và một văn bản đã đổi sao chép trạng thái một lần. Viền, bóng và biểu tượng được vẽ bằng paint giữ theo từng thread và blur giữ theo cường độ (`Pens`, tối đa 32; luật: `PensLawsTest`, một paint dùng lại vẽ giống một paint mới), không phải một paint và filter native mới cho mỗi box. Trong cùng các lần chạy, phần của editor trong bước đi từ 2,8 tới 3,2 ms xuống 2,7 tới 2,9 ms khi gõ, và từ 2,2 tới 2,3 ms xuống 2,0 tới 2,1 ms khi cuộn; phần vẽ giữ ở 12 tới 14 ms.
- **Cuộn là một phép tịnh tiến** ([ADR 0072](../adr/0072-compositor.vi.md), bước 1). Một nấc cuộn từng chép lại mọi box trong box cuộn với chỗ mới của nó và dựng lại `Index` của khung cho bản chép. Giờ khung giữ cây như đã xếp cùng các độ cuộn (`Offsets`): hit-test đưa điểm vào mặt phẳng nội dung của box cuộn, painter dịch canvas, còn chỗ trên màn hình thì hỏi `Measured.screen`. `Scrolling.copy` được giữ làm chuẩn để so (`TranslationLawsTest`, `TranslatedPaintLawsTest`). `FrameBench`, hai lần chạy, trung vị: bảng thư mục 4.000 file cuộn mất 15,3 đến 16,8 ms một khung (trước là 27,6), phần input 13,1 → 4,1 ms; màn review 80 file mất 23,6 đến 24,7 ms (trước là 38,8), phần input 16,0 → 4,0 đến 4,3 ms. Transcript của agent vốn đã được cửa sổ hoá nên không đổi (7,1 đến 8,5 ms). Phần input và interaction còn lại (mỗi phần khoảng 4 ms) là việc tính hover và con trỏ trên một cây lớn.
- **Panel thư mục chỉ dựng và layout những gì đổi và những gì hiện** ([ADR 0072](../adr/0072-compositor.vi.md)). Mỗi hàng được giữ theo những gì nó đọc (mục của nó, mở hay đóng, được chọn, được reveal, tint git của nó và giao diện của panel), nên một hàng không đổi là cùng một node từ khung này sang khung khác. Các hàng là một cột theo cửa sổ, và một cột theo cửa sổ xếp cả đoạn hàng đi tới hàng muốn được reveal, nên Reveal Active File vẫn cuộn tới một hàng ở xa. `FrameBench folder`, 4.000 file, hai lần chạy: hiện lại panel mất 34 đến 38 ms một khung (trước là 104), view 35 → 10 đến 11 ms, layout 36 → 15 đến 16 ms, interaction 15 đến 17 → 0,8 ms; cuộn mất 5,8 đến 7,0 ms (15 đến 17 sau phép tịnh tiến, 27,6 trước đó). Hiện panel vẫn đo mọi hàng một lần, vì lần layout trước không có hàng nào.
- **Review giữ từng file và chỉ layout những gì hiện** (2026-12-07, [ADR 0077](../adr/0077-review-bands-and-unfolding.vi.md)). Review 127 file thay đổi của một session (`LongBench review`, mỗi file 40 dòng) tốn 160 ms mỗi frame sau bất kỳ message nào, kể cả một lần hover hay một chữ gõ vào commit message: view dựng lại mọi dòng của mọi file (55 ms), và layout đo rồi đặt 54.102 box (90 ms, refresh 17 ms). Giờ mỗi file được giữ theo đúng những gì nó đọc (`Review.FileKey`: thay đổi của nó, số dòng còn được hiện, split, focus, comment đang viết trong nó, các đoạn đã mở rộng, giao diện và cỡ chữ code), nên file không đổi là cùng một node, và danh sách file là một cột windowed. Hai lần chạy, trung vị: view 1,6 ms, layout 0,25 ms, refresh 0,45 ms, 1.590 box; cuộn 0,17 ms. Lúc mở vẫn tốn khoảng 400 ms một lần (view 200 ms, layout 216 ms: lần đầu phải dựng và đo mọi dòng của mọi file); mở lại thì các file đã được giữ.
- **Câu hỏi của agent thành một thẻ** ([ADR 0086](../adr/0086-agent-questions.vi.md)) để transcript như cũ. `LongBench frames` trên macOS Apple Silicon, trung vị/p95 và cấp phát mỗi lần gọi, bản gốc rồi nhánh. Ở 100 mục: view 1,20/1,67 → 1,34/1,90 ms, 597 → 598 KB; layout 0,38/0,56 → 0,38/0,54 ms; refresh 0,24/0,42 → 0,25/0,38 ms. Ở 2.000 mục: view 1,39/1,85 → 1,44/2,01 ms, 745 → 752 KB; layout 0,58/0,75 → 0,57/0,95 ms; refresh 0,19/0,27 → 0,17/0,36 ms. Bên review đo view 1,13/1,65 → 1,27/1,58 ms và 749 → 761 KB ở 2.000 mục. Chi phí giữ phẳng từ 100 tới 2.000 mục. Thẻ chỉ được vẽ khi có câu hỏi đang chờ.
- **Mỗi view có độ rộng panel bên phải riêng** (2026-12-07, [ADR 0046](../adr/0046-workspace-restore.vi.md)) mỗi frame vẫn chỉ đọc một độ rộng, chọn theo view đang hiện, như trước. `LongBench frames` trên macOS Apple Silicon, mỗi bên chạy hai lần, median/p95 và lượng cấp phát mỗi lần gọi, base (69619d33) rồi tới branch. Ở 100 item: view 1,13–1,16/1,50–1,69 → 1,15–1,27/1,62–2,20 ms, 576–579 → 586 KB; layout 0,36–0,37 → 0,37–0,44 ms; refresh 0,21 → 0,22–0,26 ms. Ở 2.000 item: view 0,95–0,97 → 1,01–1,05 ms, 705–709 → 706–715 KB; layout 0,44–0,47 → 0,48–0,50 ms; refresh 0,12 → 0,13 ms. Nằm trong độ nhiễu giữa các lần chạy; cả hai đều đặt 320 box ở 100 item và 380 box ở 2.000 item, nên chi phí không tăng theo độ dài transcript.
- **Nhóm tab session** ([ADR 0087](../adr/0087-session-tab-groups.vi.md)) thêm một lượt qua các tab session đang hiện mỗi frame (`TabGroups.segments`, tra hash, không tốn gì khi không session nào khởi động session khác). `LongBench frames` trên macOS Apple Silicon, bản gốc (69619d33) rồi nhánh, mỗi bên hai lần chạy liền nhau, trung vị/p95 và cấp phát mỗi lần gọi. Ở 100 mục: view 1,27/2,20 và 1,27/1,87 → 1,28/1,95 và 1,25/1,66 ms, 577–586 → 579–586 KB; layout 0,41–0,42 → 0,40–0,41 ms; refresh 0,25 → 0,24 ms. Ở 2.000 mục: view 1,00/1,31 và 0,94/1,36 → 0,94/1,40 và 0,98/1,30 ms, 677–694 → 691–700 KB; layout 0,48–0,51 → 0,46–0,51 ms; refresh 0,13 → 0,12–0,14 ms. Nằm trong nhiễu; chi phí giữ phẳng từ 100 tới 2.000 mục.
- **Kéo cuộn giữ box theo id** (22602dfa, [ADR 0016](../adr/0016-scrolling.vi.md)): mỗi lần di chuột trong lúc kéo cuộn tra box cuộn trong bảng các box cuộn của frame theo `NodeId` (một lần tra hash) thay vì duyệt mọi box cuộn để tìm box có nội dung là cùng một instance, nên mỗi lần di chuột rẻ hơn, và như nhau dù có bao nhiêu box cuộn. `LongBench frames` không có kéo cuộn; các dòng về con trỏ của nó đi qua cùng một bước. macOS Apple Silicon, base (a27fe0f6, v0.1.4) rồi nhánh này, chạy nối nhau hai lần mỗi bên, trung vị/p95 và bộ nhớ cấp phát mỗi lần gọi. Ở 100 mục: di chuột 0.15/0.23 và 0.15/0.38 → 0.14/0.32 và 0.15/0.26 ms, đều 52 KB; cuộn chuột 0.11/0.18–0.21 → 0.11/0.20–0.37 ms, 42 KB; tick 0.03 ms, 5 KB; refresh 0.21–0.23 → 0.24 ms, 75 → 74–75 KB. Ở 2.000 mục: di chuột 0.05–0.06/0.08 → 0.05–0.06/0.09–0.12 ms, 34–35 → 34–36 KB; cuộn chuột 0.05/0.07–0.08 → 0.05/0.09–0.12 ms, 35–37 KB; tick 0.01 ms, 5–6 KB; refresh 0.13–0.14 → 0.13 ms, 76–77 KB; view 1.02–1.05 → 1.00 ms; layout 0.49–0.50 → 0.45–0.48 ms. Nằm trong nhiễu; cả hai đặt 320 box ở 100 mục và 380 ở 2.000, nên chi phí không đổi theo độ dài transcript. Nhánh này còn cho mọi message đi qua `Harness.checked` ([ADR 0087](../adr/0087-session-tab-groups.vi.md): hai phép so sánh danh tính, chỉ kiểm tra thư mục khi session đang hiện đổi); `update` đo được 0.07–0.08/0.12–0.14 ms trước và 0.07/0.12–0.15 ms sau, 7 KB ở 100 mục và 37 KB ở 2.000 ở cả hai.
- **Từ dài trong câu trả lời được cắt thành mảnh** ([ADR 0029](../adr/0029-agent-chat.vi.md), 2026-12-08): `MarkdownView.cut` biến một từ dài hơn mười ký tự thành vài con của hàng tự xuống dòng thay vì một, mỗi block vẽ một lần (memo của câu trả lời giữ chúng); khi copy, mỗi text chọn được hỏi hàng tự xuống dòng nó chảy trong, chỉ trong lúc có vùng chọn. `LongBench frames` trên macOS Apple Silicon, base (`MarkdownView` của dev 1e811707) rồi nhánh, trung vị/p95 và bộ nhớ cấp phát mỗi lần gọi, trên một máy đang bận. Ở 100 mục: view 1.51/2.10 và 1.43/2.42 → 1.17/2.03, 1.18/1.85 và 1.83/5.20 ms, 586 → 580–586 KB; layout 0.47–0.50 → 0.37–0.57 ms, cả hai 149–151 KB; refresh 0.29 → 0.21–0.37 ms. Ở 2.000 mục: view 1.23/2.04 và 1.08/1.85 → 0.92/1.25, 1.64/4.54 và 1.41/2.36 ms, 677–700 → 674–696 KB; layout 0.49–0.64 → 0.42–0.75 ms, 302 → 300–303 KB; refresh 0.14–0.21 → 0.11–0.25 ms. Độ chênh giữa các lần chạy rộng hơn mọi khác biệt; số box được đặt tăng từ 320 lên 328 ở 100 mục và từ 380 lên 392 ở 2.000 (các từ dài của bench thành mảnh), và không đổi theo độ dài transcript.
- **Breadcrumbs bấm được** ([ADR 0094](../adr/0094-clickable-breadcrumbs.vi.md), 2026-12-08): thanh phía trên editor là mỗi thư mục một box và mỗi symbol một box thay vì một dòng chữ cho đường dẫn; các symbol là outline đã có, nên di chuyển con trỏ chỉ tính lại `Outline.path` và không hỏi gì; thư mục chỉ được đọc khi được bấm, trong một command. `LongBench frames` (view agent, nơi không có thanh này, chạy để chắc không có gì dùng chung bị đổi) trên macOS Apple Silicon, base (21edb086) rồi nhánh, mỗi bên hai lần nối tiếp, trung vị/p95 và bộ nhớ cấp phát mỗi lần gọi, trên một máy đang bận. Ở 100 mục: view 1.82/4.37 và 1.90/3.98 → 1.36/2.08 và 1.86/5.35 ms, 599–601 → 595–598 KB; layout 0.53–0.54 → 0.41–0.51 ms, cả hai 130–131 KB. Ở 2.000 mục: view 1.55/3.86 và 1.63/3.94 → 1.44/2.81 và 2.01/4.18 ms, 742–757 → 742–747 KB; layout 0.61–0.77 → 0.69–0.78 ms, 238–241 → 241 KB. Trong mức nhiễu; cả hai đặt 328 box ở 100 mục và 392 ở 2.000, không đổi theo độ dài transcript.
- **Khối UI đã được trả lời** ([ADR 0097](../adr/0097-answered-ui-blocks.vi.md), 2026-12-08): mỗi frame hỏi `Answers.of(session)`, hàm này trả lại kết quả đã giữ khi danh sách item vẫn là một, còn không thì chỉ fold các item thêm từ lần gọi trước cùng với item cuối; khóa của mỗi part có thêm lock của part đó, một lần tìm nhị phân trên các khối UI của session (bench không có khối nào). `LongBench frames` trên macOS Apple Silicon, base (dev 73da05af) rồi nhánh, median/p95 và bộ nhớ cấp phát mỗi lần gọi. Khi chạy base trước, nhánh đo chậm hơn ở cả view, layout lẫn refresh (refresh 0.10 → 0.20 ms, phần mà thay đổi không chạm tới), nên nguyên nhân là máy. Khi chạy nhánh trước, mỗi bên hai lần: ở 100 item, view 1.05/1.39 và 1.10/1.44 ms (nhánh) so với 1.09/1.58 và 1.03/1.41 ms (base), 593–595 KB ở cả hai; layout 0.32–0.34 ms ở cả hai; refresh 0.17–0.18 ms ở cả hai. Ở 2.000 item, view 0.92/1.34 và 0.92/1.26 ms so với 0.93/1.16 và 0.92/1.21 ms, 722–735 KB ở cả hai; layout 0.40–0.41 ms; refresh 0.10 ms. 331 box ở 100 item và 395 ở 2.000 ở cả hai. Chi phí không tăng theo độ dài transcript.
- **Khối UI đã được trả lời, fold được giữ neo vào các item đã ổn định** ([ADR 0097](../adr/0097-answered-ui-blocks.vi.md), 2026-12-08): fold được giữ trước đây là fold mọi item trừ item cuối, chỉ tin được khi item trước item cuối không đổi, nên mỗi chữ của một sub-agent không đứng cuối, mỗi kết quả tool chạy song song và mỗi chữ được stream khi có steer đang chờ đều fold lại cả transcript, và các khối của một câu trả lời bị chép sang một list mới mỗi lần. Giờ các fold dùng chung log chỉ-thêm và mỗi session giữ một fold ở mỗi message người dùng, steer và câu trả lời đã ổn định. `LongBench answers` (mới: mỗi frame một lần gọi `Answers.of`, cứ mười câu trả lời có một câu chứa khối UI, mười yêu cầu có một yêu cầu là action) trên macOS Apple Silicon, base (fix/rustup-answers 1e6a882c) rồi nhánh, mỗi bên hai lần, median/p95 và bộ nhớ cấp phát mỗi lần gọi. Khi một item trước item cuối đổi: trước là 79–95/113–141 µs và 180 KB ở 1.000 item, 584–602/815–896 µs và 2,9 MB ở 10.000, 14,3–14,7/16,2–17,3 ms và 139 MB ở 100.000; sau là 0,2/0,3 µs, 0,1/0,2–0,9 µs và 0,2–0,5/0,5–3,0 µs, 32–64 byte. Khi một câu trả lời stream trước một steer đang chờ: trước 54–56 µs, 577–603 µs và 14,2–15,1 ms; sau 0,8–0,9 µs, 1,0–1,1 µs và 1,4–3,0 µs. Khi câu trả lời cuối stream: trước 0,8 µs, 1,2 µs và 1,4–2,4 µs; sau 0,9–1,0 µs, 1,1 µs và 1,5–1,6 µs. `LongBench frames` (base rồi nhánh, mỗi bên một lần): ở 500 item view 2,01/4,00 và 1,79/3,36 ms, layout 0,73 và 0,67 ms; ở 2.000 view 1,75/3,94 và 1,43/2,02 ms, 751 và 779 KB, layout 0,77 và 0,61 ms, refresh 0,24 và 0,18 ms; 391 và 395 box ở cả hai. Chi phí một frame không tăng theo độ dài transcript.
- **Nhấp đúp và nhấp ba chọn theo đoạn** ([ADR 0029](../adr/0029-agent-chat.vi.md), 2026-12-08): lần nhấn thứ hai của cú nhấp đúp đọc các text của hàng tự xuống dòng quanh con trỏ như một text (`TextSelections.paragraph`, chỉ hàng đó, không bao giờ cả cây đã đặt), lần thứ ba chọn tất cả. `LongBench clicks` (mới: lần nhấn tạo vùng chọn, trên một từ của đoạn vẽ từng từ và trên một đoạn vẽ thành một text) trên macOS Apple Silicon, gốc (32787809) rồi thay đổi này, mỗi bên năm lượt chạy xen kẽ, 200 lần nhấn mỗi dòng, trung vị của các trung vị kèm khoảng, cấp phát mỗi lần nhấn. Ở 500 mục (đặt 396 box): nhấp đúp trên một từ 87 (85–90) → 101 (94–111) µs, 33 → 37 KB; nhấp ba trên một từ 56 (53–58) → 60 (55–62) µs; nhấp đúp trong một text 233 (227–243) → 229 (225–243) µs; nhấp ba trong một text 197 (193–202) → 198 (194–201) µs. Ở 2.000 mục (400 box): 45,5 (44–46) → 50,4 (48–52) µs, 30 → 35 KB; 40,5 → 41,5 µs; 201 → 196 µs; 190 → 191 µs. Nhấp đúp trên một từ tốn thêm 5 đến 13 µs, một lần mỗi cử chỉ, cho hàng nó đọc; ba dòng còn lại nằm trong khoảng dao động, và không dòng nào ở 2.000 mục tốn hơn ở 500 mục. Một lần nhấn trên một text bị giới hạn bởi việc đo text đó một lần (`pressAt`), kết quả được phép chọn dùng lại. `LongBench frames`, mỗi bên ba lượt xen kẽ, không có cú nhấp nhiều lần: khoảng của mọi dòng chồng lên nhau và cấp phát mỗi lần gọi như nhau (ở 2.000 mục di chuột 0,05 ms và 34 KB, cuộn 0,04–0,05 ms và 35 KB, tick 0,01 ms và 5 KB, refresh 0,09–0,14 → 0,12–0,21 ms và 78 KB, trong khi dòng view, vốn không chạy dòng mã nào đã đổi, dao động 0,80–1,03 → 0,94–1,32 ms giữa chính các lượt chạy đó).

### Bộ nhớ

`SoakTest` đo heap sau `System.gc()`:

- **500 file** mở, sửa và đóng: 17,2 → 19,5 MB.
- **Hai phiên 1.000 mục,** stream rồi xóa: 18,3, rồi 24,8 MB.
- **100.000 dòng terminal:** phẳng.

Chế độ dài, `-Dlotus.soak.long=true`, chững lại ở khoảng 26 MB.

Các cache này được giới hạn theo ký tự lẫn số mục:

- trạng thái editor của runtime, 32 triệu ký tự (tab đã đóng giữ cả văn bản cho tới khi 64 cái khác thay chỗ);
- memo highlight, 16 triệu;
- paragraph và glyph run của SkiaText, 4 triệu;
- các memo của view, mỗi cái 8 triệu.

### Crash menu (bằng chứng 6)

Lần abort là `NSInternalInconsistencyException`, "setting the main menu on a non-main thread". Nó được tái hiện với đúng các frame đó bằng cách chạy `MacApp.keepMenus` trong một JVM khởi động không có `-XstartOnFirstThread`. `MacApp` giờ chỉ đổi AppKit trên luồng chính và không khi menu đang được theo dõi; nếu không thì nó ghi một dòng và bỏ qua. App đóng gói vốn đã truyền cờ đó.

### Đổi kích thước cửa sổ (mới)

Kéo cạnh cửa sổ khi đang mở một phiên agent dài thì chậm: trong log render (ADR 0070) bản thân các frame mất 3 tới 16 ms, nhưng giữa kích thước này và kích thước kế tiếp trôi qua 60 tới 70 ms. Một bản ghi JFR của 241 lần resize bằng script (System Events đặt kích thước cửa sổ, một bản sao `~/.lotuspad` của người dùng) cho thấy thời gian của UI thread đi đâu:

- mỗi kích thước chạy view và dàn lại cây (`Loop.resize`), và mục Commands của panel bên phải dựng lại dòng của từng command: 156 trên 671 mẫu của main thread;
- `Interaction.sync`, phần cập nhật offset cuộn và các track màu, chạy qua mọi box có style ở cả ba bước máy mà một lần resize cần (tick trước refresh, refresh, tick của frame): 189 mẫu.

Thay đổi: mục Commands được memo theo danh sách item của phiên, so bằng identity (`HarnessView.COMMANDS`), và `sync` giữ lại cái nó vừa tính, nên một bước trên cùng cây đã dàn mà offset, track, hover, nhấn và cài đặt motion đúng là những cái nó đã đưa ra thì trả lại chúng nguyên vẹn (`Interaction.Synced`; `MotionTest.rememberingTheLastPassOfMotionChangesNothing` kiểm tra mọi state bằng nhau dù có hay không có nó). Số mẫu main thread qua 241 lần resize, mỗi bên hai lần chạy:

| | Trước | Sau |
|---|---|---|
| Mẫu main thread (10 ms) | 581, 565 | 313, 314 |
| Thời gian UI thread mỗi lần resize | khoảng 24 ms | khoảng 13 ms |
| `Interaction.sync` | 189 | 54 |
| View của panel bên phải | 173 | 19 |

Các lần resize bằng script bị System Events điều nhịp (khoảng 30 ms mỗi lần), nên thời gian giữa hai kích thước trong lần chạy đó không cho thấy thay đổi; số mẫu thì có. Còn lại mỗi lần resize là bước đặt chỗ của layout (một box chỉ dời chỗ vẫn được đặt lại, vì box tái dùng phải giữ nguyên hình chữ nhật), view của phần còn lại của cửa sổ và overlay.

### Editor có wrap (mới)

`FrameBench` (`wrapped`, `bigwrapped`, `editor`, `decorated`; `-Dbench.record=true` ghi frame thành picture như host macOS làm, thay vì paint lên surface raster) trên Apple M3 Pro, trung vị / p95 mỗi frame:

| Trường hợp | Trước | Sau |
|---|---|---|
| Cuộn một dòng 300.000 ký tự có wrap | 125,5 / 129,5 ms | 2,7 / 4,6 ms |
| Gõ trong dòng đó | 128,4 / 131,4 ms | 6,8 / 10,3 ms |
| Gõ trong file Java 30.000 dòng có wrap | 29,5 / 34,6 ms (input 22,1 ms) | 8,7 / 15,5 ms (input 0,5 ms) |
| Cuộn file Java 45.000 dòng, không wrap | 3,5 / 5,9 ms | 2,9 / 5,4 ms |

`LongBench frames` ở 500 và 2.000 item không đổi (view 1,40 ms, wheel 0,05 ms ở 2.000).

- **Khoảng trắng được đọc theo từng hàng trên cả dòng.** Mỗi hàng đang hiện của một dòng wrap hỏi `Decor.whitespace` các khoảng trắng của cả dòng, nên một dòng 300.000 ký tự bị đọc khoảng 40 lần mỗi frame. Giờ mỗi hàng chỉ đọc phần của nó và các cụm khoảng trắng vắt qua hai đầu hàng.
- **Mỗi phím gõ wrap lại mọi dòng.** Display map của file có wrap được dựng lại sau mỗi lần sửa, đọc mọi dòng qua rope. Giờ nó được dựng từ map của văn bản trước lần sửa: các dòng không bị đụng giữ nguyên hàng, các dòng phía sau dời đi đúng độ dài lần sửa (`DisplayMap.of(old, …)`, law trong `DisplayMapLawsTest`).
- **Vẫn tốn theo mỗi phím:** `Runnables` đọc cả file để tìm nút chạy sau mỗi lần sửa (tới ADR 0116: xem "Một phím trong file dài").

### Bảng thư mục đọc như một dự án (mới)

`TreeBench` (trong test của `lotus-pad`) mở repository này ở chế độ Editor, mở các package main và test của `lotus-pad` (368 dòng) rồi đo một khung hình dựng lại mọi dòng, một khung hình giữ nguyên các dòng, và riêng `PadView.rows`, trên dev (trước ADR 0091) và sau đó:

| Trường hợp | Trước | Sau |
|---|---|---|
| Khung hình, dựng lại mọi dòng | 6,9 ms | 7,1 ms |
| Khung hình, giữ các dòng | 4,5 ms | 4,5 ms |
| `PadView.rows` | 3,34 ms | 3,38 ms |

Bản đầu tốn gấp đôi (`PadView.rows` 6,9 ms): mỗi dòng package hỏi bộ lọc của bảng (`Workbench.shown`, một lần sắp xếp và các glob loại trừ) về toàn bộ danh sách của nó để xem có phải chỉ chứa một thư mục. Giờ `Tree.chain` dừng ở danh sách có hơn một mục không ẩn bằng dấu chấm, trước khi hỏi bộ lọc. `LongBench frames` ở 2.000 mục không đổi (view 0,88 / 1,25 ms trước, 0,95 / 1,15 ms sau; wheel 0,04 ms).

- **Giữ theo từng thư mục (2026-12-08):** `Workbench.shown` giữ các mục hiện ra của mỗi thư mục đang mở trong một `Memo` (2.048 thư mục, 400.000 mục), khoá theo danh sách, các thư mục gốc và các glob loại trừ đã biên dịch (so theo identity) cùng các cài đặt (so theo giá trị), nên một khung hình không lọc và sắp xếp lại danh sách nào không đổi (`WorkbenchLawsTest`: cái được giữ đi theo mọi thay đổi cài đặt). `TreeBench`, mỗi bên hai lần: `PadView.rows` trước là 3.420 và 3.455 µs, sau là 54 và 54 µs; khung hình dựng lại mọi dòng trước là 7,0 đến 7,4 ms, sau là 3,5 đến 3,9 ms; khung hình giữ nguyên các dòng trước là 4,5 đến 4,7 ms, sau là 1,1 ms.
- **External Libraries (2026-12-08):** [ADR 0098](../adr/0098-external-libraries.vi.md) thêm một dòng External Libraries gập dưới mỗi dự án, đọc trong một command và nhớ theo thời điểm sửa, nên không khung hình nào đọc manifest. `TreeBench` trên repository này (374 dòng, chưa mở dòng thư viện nào), mỗi bên hai lần trên `dev` (6b0bb626) và trên thay đổi: `PadView.rows` trước là 56 và 58 µs, sau là 57 và 59 µs; khung hình dựng lại mọi dòng trước là 4,1 đến 4,7 ms, sau là 3,5 đến 4,1 ms; khung hình giữ nguyên các dòng trước là 1,1 đến 1,3 ms, sau là 0,9 đến 1,4 ms. Khi mở thư viện của một dự án Node (dependencies, `@types`, devDependencies và thư mục của `lodash`, 658 dòng): `PadView.rows` 9 đến 11 µs khi đã chạy nóng, khung hình dựng lại mọi dòng 5,5 đến 5,8 ms, khung hình giữ nguyên các dòng 1,4 đến 2,1 ms.
- **Nhóm thư viện có giới hạn (2026-12-08):** một nhóm trong External Libraries, như một thư mục, hiện tối đa `PadView.FOLDER_ROWS` (1.000) thư viện, rồi một dòng cho biết còn bao nhiêu. `TreeBench --crates 3000` (một dự án Rust có `Cargo.lock` ghim 3.000 crate, mở nhóm `Cargo.lock`), mỗi bên ba lượt: trước là 3.005 dòng, khung hình dựng lại mọi dòng 31 đến 38 ms, khung hình giữ nguyên các dòng 6,2 đến 7,6 ms, `PadView.rows` 112 đến 136 µs; sau là 1.006 dòng, 9,8 đến 10,9 ms khi đã chạy nóng (15 đến 20 ms ở lượt đầu), 1,9 đến 3,0 ms, 88 đến 108 µs. Ở 20.000 crate các khung hình vẫn vậy (9,7 đến 10,3 ms, 2,6 đến 2,7 ms khi đã chạy nóng); `PadView.rows` vẫn duyệt mọi thư viện, 225 đến 269 µs.

### Câu trả lời đang stream bên cạnh editor (mới)

[ADR 0092](../adr/0092-streaming-beside-the-editor.vi.md). `FrameBench beside` (mới: view Editor mở một file Java 3.000 dòng, cuộc trò chuyện ở panel bên phải, 80 mẩu mỗi giây, 240 frame) và `FrameBench agent` (cuộc trò chuyện một mình), `-Dbench.record=true`, 2.000 item, trên Apple M3 Pro. Mỗi bên chạy hai lần, trên `dev` (b8b6ab53) và trên thay đổi này; trung vị mỗi frame stream, và số byte một frame cấp phát (mới có trong `FrameBench`):

| Trường hợp | Trước | Sau |
|---|---|---|
| Cạnh editor: frame | 3,49, 3,64 ms | 2,03, 1,39 ms |
| Cạnh editor: view | 1,28, 1,34 ms | 0,92, 0,64 ms |
| Cạnh editor: layout | 0,51, 0,53 ms | 0,47, 0,38 ms |
| Cạnh editor: interaction và overlay | 1,26, 1,25 ms | 0,22, 0,13 ms |
| Cạnh editor: cấp phát mỗi frame | 3,42, 3,41 MB | 1,62, 1,63 MB |
| Cạnh editor: số lần đo chữ mỗi layout | 73 | 63 |
| Cuộc trò chuyện một mình: frame | 1,78, 2,70 ms | 2,19, 1,47 ms |
| Cuộc trò chuyện một mình: cấp phát mỗi frame | 1,48, 1,45 MB | 1,45, 1,47 MB |

Ở 100 item cạnh editor: trước là 3,65, 3,96 ms và 3,2 MB, sau là 1,69, 1,33 ms và 1,4 MB. `LongBench frames` ở 2.000 item: view 1,31, 1,32 → 0,83, 0,93 ms, layout 0,57, 0,56 → 0,40, 0,41 ms, refresh 0,21 → 0,10 ms, overlay 0,04 → 0,03 ms và 34 → 27 KB; tick, di chuột và cuộn không đổi. `LongBench apply` không đổi: một mẩu tốn 2,8 µs ở 1.000 item và 8,8 µs ở 5.000.

Profile JFR của `FrameBench beside` trước thay đổi, gom theo frame `lotus.` đầu tiên: cấp phát lớn nhất là `Editors.minimap` (khoảng 230 MB cả lượt chạy), `Keystroke.<init>` (phím tắt được tính lại mỗi frame) và `Style.with`; lá CPU nóng nhất là `RopeTree.lineStart` (một phần mười số mẫu). Không cái nào liên quan tới transcript.

- **Pane của editor được dựng lại mỗi frame.** Một mẩu stream chỉ đổi harness, vậy mà view vẫn dựng lại editor và các thanh của nó, nên layout đo lại chúng. Giờ `PadView.text` vẽ chúng từ model có harness cố định và giữ lại lần vẽ cuối (luật trong `TextAreaMemoLawsTest`).
- **Các dòng của editor được tính lại mỗi frame.** `Interaction.overlay` hỏi `Editors.view` hàng, màu cú pháp và minimap của editor ở mọi frame. `Area` của nó là instance mới mỗi frame chỉ vì `usedAt` thay đổi. Giờ view được giữ theo từng editor khi đầu vào của nó vẽ ra như nhau (luật trong `EditorViewMemoLawsTest`).
- **Mỗi mẩu là một bước.** Các mẩu của một câu trả lời đến trong cùng một frame giờ là một bước (`Program.joins`, `Harness.join`; luật trong `JoinLawsTest` và `StreamJoinLawsTest`). Với 80 mẩu mỗi giây của bench thì tiết kiệm không nhiều, vì mỗi frame chỉ có một hai mẩu. Nó giới hạn việc của một stream nhanh hơn ở mức một bước mỗi frame.
- **Vẫn tốn theo mỗi frame:** thanh tiêu đề, sidebar, activity bar và thanh trạng thái vẫn được dựng lại mỗi frame, và painter vẫn ghi lại cả cửa sổ.

### Một bước không sao chép gì của transcript (mới)

Danh sách item của session là một `Seq` (lotus-agent: một trie bất biến rộng 32 với node cuối để riêng, `SeqLawsTest`), nên một mẩu stream chỉ thay một item với chi phí O(log n) thay vì sao chép cả danh sách; một mẩu chữ hay suy nghĩ chỉ nhìn item cuối; và danh sách file đã đổi chỉ bị sao chép ở bước có đổi file (`Session.Frozen`). `LongBench apply`, mỗi bên hai lần, reply dài 1.000 ký tự: trước là 2,3 và 2,3 µs và 8.293 byte mỗi mẩu ở 100 item, 2,8 và 2,6 µs và 22.677 byte ở 1.000, 6,4 và 6,4 µs và 86.677 byte ở 5.000; sau là 1,0 và 4,6 µs (khởi động) và 6.453 byte ở 100, 0,4 và 0,4 µs và 6.469 byte ở 1.000, 0,2 và 0,2 µs và 6.469 byte ở 5.000. Có file đã đổi, ở 1.000 item: 50 file trước là 9,5 và 8,3 µs và 29.712 byte, sau là 0,7 và 2,0 µs và 472 byte; 300 file trước là 9,1 và 8,9 µs và 62.288 byte, sau là 0,4 và 0,4 µs và 448 byte. `LongBench frames` ở 2.000 item sau khi đổi: view 1,07 và 0,90 ms, layout 0,40 và 0,41 ms, refresh 0,14 và 0,10 ms, như trước trong phạm vi nhiễu.

- **Vẫn tốn theo mỗi mẩu:** chữ của reply đang stream được nối lại (`r.text() + delta`), nên một mẩu lớn dần theo độ dài của chính reply đó (khoảng một byte mỗi ký tự: 25 KB ở 20.000 ký tự), không bao giờ theo độ dài session.

### Cuộn chuột trên một panel (mới)

[ADR 0016](../adr/0016-scrolling.vi.md). Báo cáo: editor cuộn mượt, bảng thư mục và panel bên phải thì không. `LongBench panels` (mới: 2.000 file mở trong bảng thư mục, một file 3.000 dòng trong editor, 500 mục trong cuộc trò chuyện bên cạnh, con trỏ lần lượt đặt trên từng chỗ; trackpad cuộn 6 px mỗi frame, chuột cuộn một nấc 40 px mỗi sáu frame; `-Dbench.record=true`), Apple M3 Pro, mỗi bên chạy hai lần trên `dev` (2c735607) và trên thay đổi:

| Trường hợp | Trước | Sau |
|---|---|---|
| Bảng thư mục, trackpad: event / frame | 0,13, 0,08 / 0,62, 0,52 ms | 0,09, 0,09 / 0,54, 0,57 ms |
| Bảng thư mục, nấc chuột: bước dời lớn nhất trong một frame | 40 px, 40 trên 240 frame có dời | 10,9 px, 239 trên 240 |
| Bảng thư mục, nấc chuột: frame | 0,41, 0,42 ms, 311, 283 KB | 0,40, 0,40 ms, 293, 297 KB |
| Cuộc trò chuyện bên cạnh, nấc chuột: bước dời lớn nhất trong một frame | 40 px, 38 trên 240 frame có dời | 10,9 px, 238 trên 240 |
| Editor, trackpad: frame | 6,57, 6,82 ms, 3,8 MB | 6,18, 6,60 ms, 3,8 MB |
| Editor, nấc chuột: bước dời lớn nhất trong một frame | 10,9 px, 239 trên 240 | như cũ |

- **Không phải do giá.** Trackpad dời mọi chỗ 6 px mỗi frame, đúng 1:1, ngay lập tức; một frame của panel tốn một phần mười frame của editor (không message, không view, không layout; cuộn trong editor gửi `CaretAt` và dựng lại view mỗi frame).
- **Mà do nấc chuột.** Chỉ nhánh editor của `Interaction.wheel` đọc `Wheel.stepped` và trượt; box cuộn thì nhảy trọn một nấc trong một frame. Giờ nó trượt theo cùng spring.
- `LongBench frames` ở 500 và 2.000 mục không đổi: wheel 0,10, 0,10 → 0,11, 0,11 ms và 0,04, 0,05 → 0,05, 0,05 ms, 35 đến 42 KB.

### Minimap trên mỗi frame (2026-12-09)

- Một bản ghi JFR của cửa sổ đang chạy (827 s, editor mở minimap) cho 10.7% mẫu của main thread trong `RopeTree.lineStart`, tất cả đi vào từ `Editors.minimap`, và 29.3 GB `Object[]` trong `Interaction$Overlay.<init>` (35 MB/s trên UI thread, copy năm identity map mỗi frame). ZGC không phải nguyên nhân: 1.271 lần pause tốn tổng 9.4 ms.
- Frame khi cuộn: 37 frame dài hơn 100 ms, dài nhất 218 ms.
- Sau ADR 0107: một dòng thu nhỏ được tính một lần theo map, highlighter, bề rộng dải và các mark (chặn 4.096 dòng), và overlay giữ chính các map được đưa.
- `LongBench blame -Dbench.lines=5000`: một frame 0.11/0.32 ms và 69 KB → 0.10/0.20 ms và 63 KB.
- `LongBench minimap -Dbench.minimap.lines=5000` (2.814 block trong miniature): frame không đổi gì 45 → 38 KB; một bước cuộn 2.15/3.83 ms → 1.97/3.16 ms (median/p95), cấp phát như nhau. Bước đó là các dòng của vùng text.
- Chưa ghi JFR lại trên app đã cài.


### Vị trí trên đường vẽ của frame (2026-12-09)

- Sau khi minimap rời đường vẽ (ADR 0107), JFR cho 46% số mẫu `RopeTree.charAt` còn lại nằm sau `Lsp.lineEnd`: `pos` và `index` đếm ký tự từ đầu text.
- `LongBench lsp -Dbench.lsp.lines=5000`, 1.000 lần đổi: `Lsp.pos` 731.9/765.1 ms → 0.46/0.59 ms, `Lsp.index` 727.1/752.0 ms → 0.43/0.53 ms (ADR 0108).
- Còn mở: `Style.with`/`Style.combine` trong `Overlay.styleOf` (20% cấp phát, 3% mẫu của main thread) và folder watcher dò file (`newDirectoryStream` 18% và `UnixFileAttributes.get` 13% cấp phát).

### Một phím trong file dài (2026-12-11)

- `FrameBench big` ở 10,000 và 50,000 dòng (`-Dbench.lines`) đo được `view` của một phím là 2.4 và 7.3 ms, cấp phát 5.4 và 16 MB. Gõ ở 90% file (`-Dbench.at=0.9`), một frame mất 23 và 65 ms, cấp phát 103 MB ở 50,000 dòng.
- JFR: `Runnables.find` đọc cả file ở mỗi phím (47% mẫu, khoảng 60% lượng cấp phát được lấy mẫu); màu của minimap được memo dưới miniature mà mỗi lần sửa thay mới, nên một phím tô màu lại từ dòng 0 (98% của `Interaction.overlay` khi gõ ở 90%); `Editors.longest` và `Brackets.partner` copy text ở mỗi phím.
- Sau ADR 0116 (mỗi dữ kiện về cả file được mang qua một lần sửa bằng `Lines.changed`): frame của một phím là 12 đến 16 ms ở cả hai kích thước, ở đầu file và ở 90%, có wrap hay không; `view` 0.9 đến 1.8 ms và 2 MB mỗi phím ở cả hai kích thước. `FrameBench editor` (45,296 dòng): `view` 7.15, 6.72 → 1.16, 1.67 ms, 14.6 → 2.1 MB mỗi phím.
- Vẫn tỉ lệ với file, ở tốc độ copy bộ nhớ: state các dòng của `Highlights`, các mảng row của map được wrap, các mark của lượt quét. Một lần sửa làm đổi state của lượt quét cho phần còn lại của file (một `{` chưa đóng, `/*`) quét lại tới cuối file một lần.

### Một từ stream về trong cuộc trò chuyện dài của Studio (2026-12-11)

- `TranscriptBench` (trong test của Studio) ở 100, 1,000 và 4,000 mục đo được `view` của một từ stream về là 2.00, 10.2 và 38.4 ms, layout là 1.89, 15.5 và 66.4 ms: cột theo cửa sổ (ADR 0061) chỉ đặt các hàng gần khung nhìn, nhưng view dựng lại mọi hàng (ngữ cảnh của hàng chứa độ dài phiên) và layout đo từng hàng.
- Sau ADR 0126 (hàng lười: layout chỉ dựng và đo các hàng gần khung nhìn): `view` 0.61, 0.50 và 0.59 ms, layout 1.17, 0.92 và 0.90 ms. Cuộn suốt cuộc trò chuyện phải dàn lại cây 13 đến 27 lần trong 240 nấc (trước là 11 đến 21), mỗi lần tối đa 3.5 ms.
- Vẫn tỉ lệ với cuộc trò chuyện, theo tham chiếu: danh sách phần của view, và `LazyRows` so danh sách mới với danh sách cũ theo danh tính.

## Vẫn chưa biết

- **Lần treo hay crash thật của người dùng có thể không thuộc điều nào ở trên.** Các bản build ngày 3/12 không để lại ngoại lệ Java nào, và không có báo cáo treo nào sau ngày 2/12. Lần tới sẽ để lại dấu vết trong `~/Library/Logs/Lotuspad.log`:
  - `lotus: the UI thread has been busy for N ms in <pha> <chủ thể>` kèm stack. Chủ thể là lớp của message như `Code.Hovered`, hoặc một event như `EventFrameSkija`. Đọc các frame `lotus.` trên cùng.
  - `lotus: <pha> failed (<chủ thể>): <ngoại lệ>` kèm stack, cho một fault Lotuspad đã sống sót qua.
  - `lotus: slow command: <message> took N s`, cho việc nền chậm nhưng vô hại với cửa sổ.
  - Một bảng thời gian của luồng UI đi đâu, mỗi lần thoát.
  - Nếu log kết thúc mà không có bảng đó, tiến trình đã chết mà không chạy shutdown hook. Điều đó chỉ tới một crash native hoặc bị kill; xem `~/Library/Logs/DiagnosticReports` tìm `Lotuspad*.ips` vào lúc đó.
  - Copy Diagnostics trong bảng lệnh đưa bảng đó và 100 dòng mới nhất vào clipboard.
- **34 GB ghi đĩa chưa giải thích được.** Đường dẫn trong báo cáo khớp với JDK SDKMAN của người dùng, mà jdtls, Maven, Lotuspad chạy từ terminal, và jdtls của Zed đều chạy trên đó. jdtls của Zed đã được thấy chạy trên máy này với `-data ~/Library/Caches/jdtls/...`. Thư mục dữ liệu jdtls của Lotuspad ổn định theo project (`~/.lotuspad/jdtls/<hash>`, 0,5 tới 103 MB), và không tìm thấy vòng lặp nào import lại.
- **Lần import jdtls kéo dài vài phút không tái hiện được.** Import lạnh bản sao ezyfox sẵn sàng sau 4 tới 5 s và build xong sau khoảng 8 s.
- **Vẫn vượt ngân sách 50 ms:**
  - frame đầu của một transcript nặng, 204 ms lúc lạnh, một lần mỗi phiên được mở;
  - hiện 2.000 tham chiếu, 124 ms, và gõ khi danh sách đang mở, 27,6 ms (danh sách đặt mọi hàng: có thể là một cột theo cửa sổ, ADR 0061);
  - mở review 80 file, 124 ms.
- **View và layout của transcript vẫn tăng theo độ dài,** khoảng 1 µs và 0,5 µs một mục (ADR 0061).
- **Chưa làm:**
  - đường dự phòng `codex exec` theo từng yêu cầu chưa có giới hạn khi nghẽn;
  - toàn văn của một output tool bị cắt không được giữ ở đâu;
  - `Diff.myers` sao chép frontier ở mỗi bước, nên diff rất lớn tốn bộ nhớ;
  - mỗi `Changed` của watcher đọc lại mọi file đang mở của thư mục;
  - `Code.sync` hỏi `LspClients.language()` cho mọi tài liệu đang mở ở mỗi message (1,5 ms với 60 tab).
- **Chưa kiểm trên cửa sổ GPU thật.** Chi phí paint ở trên được đo trên raster CPU.
