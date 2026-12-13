# 0124. Điều hướng trong Agent view: một danh sách phiên, một header để chuyển, ba cách đọc một phiên

- Trạng thái: Đề xuất
- Ngày: 2026-12-11
- Phạm vi: Agent view của Lotuspad (thanh tiêu đề của `PadView`, `HarnessView`, sidebar, panel phải), sau đó Agent view của Lotus Studio (`ui.agent`, giữ giống nhau bằng test so điểm ảnh)

## Bối cảnh

Sau ADR 0114, Agent view ghi tên phiên đang mở ba lần: một tab trên thanh tiêu đề, một dòng trong sidebar và header trên khung chat. Tab và sidebar là hai danh sách của cùng các phiên, với hai cách mở, sắp xếp và nhóm. Việc của một sub-agent chỉ đọc được bên trong transcript của phiên cha. Các con số của một phiên (token, cache, thời gian từng bước) và toàn bộ quá trình chạy (từng lời gọi theo thứ tự, kèm thời gian) không có trang riêng. Dự án, nhánh và thay đổi cục bộ nằm ở ba chỗ (bộ chọn trên thanh tiêu đề, Overview, trang Git).

## Quyết định

Một danh sách phiên, nằm ở sidebar. Header trên cuộc trò chuyện cho biết đang ở đâu và chuyển giữa một phiên với các sub-agent của nó. Một phiên đọc được theo ba cách, là ba tab dưới header. Mọi tính năng đều giữ.

### Thanh tiêu đề trong Agent view

- Nút bật tắt sidebar, công tắc Agent/Editor, và bên phải nút bật tắt panel phải. Không có tab phiên, không có nút History, không có bộ chọn dự án hay nhánh trong view này; Editor view giữ nguyên thanh tiêu đề.
- ⌃Tab và ⌃⇧Tab chuyển sang phiên kế tiếp và phiên trước theo thứ tự trong sidebar; ⌘1 đến ⌘9 mở chín phiên đầu đang hiện.

### Sidebar

Từ trên xuống:

1. New Session (⌘N), rộng hết sidebar.
2. Một danh sách ngắn các nơi, mỗi nơi một biểu tượng và một tên: Review changes (thay đổi của dự án, phần review của ADR 0112), Skills & MCP (`SetupView`), Bots, Settings. Nơi đang mở được chọn.
3. **Needs you**: chỉ hiện khi có phiên ở bất kỳ dự án nào đang chờ duyệt hoặc chờ trả lời; các dòng là những phiên đó, mới nhất trước. Nhấn vào một dòng mở phiên đó ngay tại thẻ đang chờ.
4. **Projects**, có nút tìm (lọc phiên của mọi dự án theo tên khi gõ), menu lọc (All, Running, Needs me, Pinned) và nút thêm (mở một thư mục). Mỗi dự án là một dòng với biểu tượng thư mục và nhánh; dưới nó là các phiên, phiên ghim trước, rồi mới nhất, 8 phiên gần nhất rồi Show more (ADR 0114).
5. Dưới cùng là provider đã đăng nhập của phiên đang mở (tên và tài khoản hoặc host); nhấn vào mở phần cài đặt của provider đó.

Một dòng phiên có, từ trái sang phải: dấu trạng thái (vòng quay khi đang chạy, chấm hổ phách khi chờ người dùng, chấm màu nhấn khi có trả lời chưa xem, không có gì khi rảnh), tên, và bên phải là tuổi phiên; khi rê chuột có nút ghim và một menu (Rename, Pin, Copy id, Delete kèm hộp hỏi, ADR 0085). Phiên do phiên khác khởi tạo (ADR 0076) là một dòng thụt vào dưới phiên cha, sau một chevron để gập; dòng của phiên cha cho biết bao nhiêu phiên con đang chạy. Sidebar thay cho nhóm tab của ADR 0087 trong view này.

### Header

- Một breadcrumb: tên phiên gốc; khi đang xem một sub-agent thì thêm " / ", tên sub-agent và một chevron lên xuống. Chevron mở danh sách sub-agent của phiên gốc: dấu trạng thái, tên, tên agent, token và thời gian, dấu tích ở cái đang xem. Nhấn tên phiên gốc để quay về.
- Sau tên là chế độ của phiên dưới dạng một chip nhạt (chế độ của ô nhập, cùng menu).
- Bên phải có nút Environment và menu "…" (Rename, Copy session id, Delete).
- Nút Environment mở một popover: dự án (tên, rồi đường dẫn màu nhạt), nhánh hoặc worktree (và phiên ghi vào đâu), thay đổi cục bộ (`n files +a −b`, nhấn vào mở Review changes), và các sub-agent đang chạy (mỗi cái một dòng để mở).
- Xem một sub-agent thì hiện transcript riêng của nó trong cùng cột (yêu cầu, các bước, câu trả lời, như phiên cha), chỉ đọc, trừ thẻ duyệt và thẻ câu hỏi của nó.

### Ba tab dưới header

**Chat** là cuộc trò chuyện của ADR 0114.

**Trajectory** là toàn bộ quá trình chạy dưới dạng các dòng, mỗi mục đã ghi một dòng, cũ nhất trước:

- Một dải ở trên với ba làn Input, Model và Tools theo thời gian của phiên; một vạch cho mỗi yêu cầu, mỗi lần gọi mô hình (theo độ dài) và mỗi lần gọi công cụ. Nhấn một vạch thì cuộn tới dòng của nó.
- Chip lọc Turns, Calls, Sub-calls (lời gọi của sub-agent) và ô tìm trên chữ của các dòng.
- Mỗi dòng: một nhãn (USER, ASSISTANT, THINKING, TOOL, SYSTEM) và một dòng chữ: nội dung, hoặc tên công cụ, đầu vào và `→` dòng đầu của kết quả, cắt theo độ rộng. Mỗi lượt bắt đầu bằng dấu "Turn n". Nhấn một dòng thì mở nó trong Chat đúng tại bước đó.

**Statistics** là một thẻ cho mỗi lượt, mới nhất ở cuối:

- Dòng đầu của yêu cầu, rồi các chip: số lời gọi lỗi (màu cảnh báo), mỗi công cụ kèm số lần (`bash ×39`), "n more", và số ký tự công cụ trả về (`→ 131.2K chars`).
- Một thanh chia thời gian của lượt theo loại (mô hình, từng loại công cụ).
- Một lưới: Context, Output, Cache hit, First token; Model time, Output speed, Tool time; rồi Total time dạng thanh.
- Gập bên dưới là cùng loại thẻ cho từng bước, có đánh dấu "cache miss" ở chỗ phần trúng cache bị tụt.
- Con số nào phiên không ghi thì hiện "—", không bao giờ ước lượng (ADR 0031).

Mỗi tab giữ vị trí cuộn của nó; đổi phiên vẫn giữ tab đang mở.

### Panel phải

Overview (ADR 0029) vẫn giữ, và có thêm tab Timeline: plan của phiên dưới dạng cây việc.

- Một thẻ Progress: thanh tiến độ, phần trăm đã xong, "n/m tasks done", thời gian từ lúc lập plan, và Active hoặc Done.
- Mỗi việc: dấu trạng thái, tên, một chip trạng thái (Done, Active, Pending), ghi chú, và thanh riêng; việc có bước con thì gập được.

Trên ô nhập, khi plan còn việc chưa xong, có một viên thuốc một dòng: tên plan, thanh tiến độ và phần trăm; nhấn vào mở Timeline.

### Chi phí

Mọi danh sách là một `ui.split` theo khóa của từng mục (ADR 0078), nên một từ được stream chỉ vẽ lại dòng của nó; Trajectory và Statistics được suy ra từ phiên một lần mỗi khi phiên đổi và giữ theo identity, không tính lại mỗi khung hình. Một phiên dài gấp mười vẫn tốn như nhau cho mỗi bước (quy tắc 7).

## Hệ quả

- Tab phiên, nút History và chip nhóm tab rời khỏi Agent view; Editor view giữ thanh tiêu đề và các tab trong panel chat của nó.
- Ở Lotus Studio, panel agent của Editor view có hàng đó: các phiên đang mở thành tab (vòng quay khi phiên đang làm, chấm nhấp nháy khi phiên chờ người dùng, tên cắt ở 24 ký tự), New Session, History, Review, và Chat hoặc Overview (`AgentMessage.ShowBeside`, giữ trong `domain.agent.Panels`). Nút đóng của tab, bấm chuột giữa lên tab và lệnh Close Session trong palette đều cất phiên đi (`AgentMessage.PutAway`, `AgentRules.putAway`): phiên rời khỏi danh sách đang mở, file của nó còn nguyên, và nếu đã được ghi thì nằm trong các phiên thư mục giữ, nên History và sidebar vẫn liệt kê nó; phiên đang làm hay phiên cuối cùng thì ở lại, và chỉ Delete… ở sidebar mới xoá file, sau khi hỏi. History liệt kê các phiên đang mở, mới nhất trước, phiên đang xem có dấu tích, rồi 40 phiên được giữ mới nhất theo ngày ghi (`domain.agent.History`: Today, Yesterday, thứ và ngày, ngày kèm năm), rồi New Session và New Session in a Worktree. Các luật nằm trong `HistoryLawsTest` và `PanelsLawsTest`.
- Ở Lotus Studio, mỗi phiên thuộc về thư mục đang mở, nên New Session in a Worktree (mục cuối của History và lệnh trong palette) tạo một worktree cạnh bản checkout, trên một nhánh mới từ `HEAD` của nó, cả hai đặt tên theo giây lúc tạo (`domain.agent.WorktreeSession`: thư mục `<checkout>-yyyyMMdd-HHmmss`, nhánh `lotus/yyyyMMdd-HHmmss`; `MakeWorktree`, chạy bằng `git worktree add -b` trong `infrastructure.git.WorktreeMaker`), rồi mở thư mục đó; thư mục này chưa có phiên nào nên một phiên mới bắt đầu, các phiên hiện cạnh code và một thông báo cho biết thư mục và nhánh. Worktree gia nhập project của repository, và bộ chọn worktree liệt kê nó. Ngoài một repository git thì lệnh chỉ báo lại. Các luật nằm trong `WorktreeSessionLawsTest`; `StudioPickersTest` chạy nó trên một repository thật.
- Ở Lotus Studio, overview liệt kê, dưới các thông tin và plan của phiên, những gì transcript nói về phiên (`domain.agent.Overview`, thuần): các sub-agent ở mọi độ sâu, mỗi cái dưới cha của nó kèm dấu trạng thái và việc được giao, bấm vào thì hiện transcript của nó; các lệnh nó để chạy nền (`start_background` của agent ứng dụng này, lệnh được chuyển xuống nền, `run_in_background` của Claude Code), lần khởi động mới nhất của một tên với trạng thái mà lần đọc hay dừng sau đó cho, và những lệnh khởi động trước các mục đọc lại từ đĩa thì hiện là đã kết thúc, vì chúng kết thúc cùng ứng dụng đã chạy chúng (`SessionLibrary.readBack`); các lệnh nó đã chạy, mới nhất trước, bấm vào thì hiện lời gọi; những gì cài đặt trao cho các lần chạy của provider đang chọn, theo loại, kèm nút tới Skills & MCP; và, dưới Changes, những gì git báo là đã đổi trong repository của thư mục đang mở như trang Git liệt kê (biểu tượng, tên, thư mục và chữ cái thay đổi theo màu của từng file, bấm vào thì mở diff, xung đột hoặc thư mục untracked thì mở file; "No changes" khi cây làm việc khớp HEAD), cùng nút Review khi chính phiên đã đổi file (sửa ngày 2026-12-13: trước đó chỉ liệt kê file của riêng phiên, nên các sửa đổi ngoài phiên không bao giờ hiện). Mỗi mục gập lại bằng phần đầu của nó (`AgentMessage.Flip` trên `Overview.key`). Luật trong `OverviewLawsTest`; ảnh `studio-agent-view-overview-full`. Dưới các thông tin, mục Worktrees liệt kê các bản checkout của repository chứa thư mục mà phiên làm việc trong đó (`domain.agent.SessionTrees`, thuần, trên danh sách worktree của git đọc khi mở thư mục và giữ trong `Pickers.checkouts`): bản của chính nó trước, rồi từng bản khác nó nêu trong đường dẫn của một tool hay trong một lệnh, rồi những bản nó chỉ đổi file trong đó, mỗi bản kèm nhánh (hoặc commit, khi detached), vị trí so với bản của phiên và số file nó đã đổi ở đó; bấm vào một bản khác thì mở bản đó làm thư mục. Luật trong `SessionTreesLawsTest`. Mục bot chưa được vẽ.
- Làm ở Lotuspad trước, rồi Studio, với các cảnh so điểm ảnh cho sidebar, header cùng bộ chuyển và popover, và từng tab.
- Những gì phiên không ghi (thời gian token đầu tiên của từng bước với backend không báo) hiện "—" cho tới khi backend đó báo.
