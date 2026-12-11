# 0114. Diện mạo khung chat của agent

- Trạng thái: Đề xuất
- Ngày: 2026-12-10
- Phạm vi: Agent view của Lotuspad và khung chat cạnh editor (`HarnessView`, `QuestionCard`, `Menus`), bảng agent của Lotus Studio (`ui.agent`)

## Bối cảnh

Khung chat của Lotuspad và Studio chứa nhiều thứ: yêu cầu, phần suy nghĩ, kế hoạch, sub-agent, mỗi tool call là một thẻ, thẻ duyệt quyền, câu hỏi, composer với các chip, vòng context. Mỗi phần được vẽ một cỡ, một độ đậm riêng, nên một lượt dài trông như một chồng hộp và khó theo dõi cuộc trò chuyện. Studio phải giống Lotuspad (ADR 0110, test pixel parity), nên diện mạo được quyết một lần cho cả hai.

## Quyết định

Khung chat là một cột chữ, ít hộp. Mọi tính năng đều giữ; chỉ đổi cách vẽ từng phần. Các giá trị dưới đây tính bằng pixel logic; màu ghi cho giao diện sáng rồi đến giao diện tối.

### Chữ và màu

- Chữ trong chat cỡ 14 px, dòng cao 24 px. Màu mực `#0F1115` / `#F9FAFB`; mực mờ `#81858C` / `#ADB2B8`; mực phụ (chip) `#61666B` / `#CFD3D6`; màu nhấn `#4176E6` / `#7AAAFF`.
- Nền trang `#FFFFFF` / `#151517`; sidebar `#F9FAFB` / `#1B1B1C`.

### Cột hội thoại

- Cuộc trò chuyện là một cột rộng tối đa 880 px, canh giữa trong phần bên cạnh sidebar; composer rộng 912 px, nằm dưới cột.
- Yêu cầu của người dùng là bong bóng bên phải: tối đa hai phần ba cột, `#EDF3FE` / `#2C2C2E`, bo góc 20, đệm 10 x 16, cỡ 14 px; bên dưới là giờ gửi và nút sao chép, màu mờ, 12 px.
- Mỗi lượt mở đầu bằng một dòng tiêu đề mờ, "Working…" khi đang chạy, rồi "Completed in 12s" kèm mũi tên, phía trên một đường kẻ mảnh; mũi tên gập phần quá trình của lượt (suy nghĩ và tool call), giữ lại câu trả lời.
- Chữ của model là chữ thường 14 px trên nền trang, Markdown như hiện nay.
- Phần suy nghĩ là một dòng mờ có biểu tượng ("Thinking", "Thought for 4s"); mở ra thì chữ của nó hiện mờ bên dưới.
- Các tool call liền nhau gộp thành một dòng tóm tắt mờ: biểu tượng theo loại của call đầu tiên và các loại nối lại ("Ran commands, read files, edited 2 files"). Mở ra, mỗi call là một dòng mờ: biểu tượng, tên tool, " · ", việc nó đã làm; call lỗi có màu destructive, và bấm vào một call vẫn hiện input và output như trước.
- Một lượt kết thúc bằng một hàng nút biểu tượng nhẹ (sao chép câu trả lời và các nút sẵn có) cùng số token và thời gian của lượt, màu mờ, 12 px.
- Kế hoạch, sub-agent, duyệt quyền và câu hỏi vẫn là thẻ, vẽ theo một kiểu thẻ chung: bo góc 12, viền mảnh 0.5 px (`rgba(0,0,0,.1)` / `rgba(255,255,255,.12)`), không có nền riêng, chữ 14 px, đầu thẻ 13 px đậm vừa, màu mực phụ. Thẻ duyệt quyền giữ các nút; viền của nó là viền mảnh, sắc thái của nó là một dấu màu nhỏ cạnh đầu thẻ chứ không phải viền màu.

### Composer

- Một hộp bo góc 28 trên màu trang (`#FFFFFF` / `#2C2C2E`), có viền mảnh và bóng mềm (0 4 16, 3 %), chữ 14 px, placeholder màu mực mờ.
- Dưới ô chữ là một hàng: nút + tròn, chip chế độ (13 px, đậm vừa, mực phụ, mũi tên), rồi chip model và effort ở bên phải, vòng context, và nút gửi tròn 32 px màu nhấn, mũi tên trắng; khi lượt đang chạy thì nút này là Stop.
- Dưới hộp, canh giữa, mờ, 12 px: số lượt, số token của session và phần lấy từ cache.

### Sidebar

- Sidebar của Agent view rộng 280 px trên màu sidebar: nút New Session (viền, bo góc 10, rộng hết), rồi từng project với các session bên dưới thành dòng cao 32 px, bo góc 12, dòng đang chọn trên nền `rgba(38,49,72,.06)` / `rgba(255,255,255,.08)`, tuổi của session ở bên phải, mờ, 11 px.

### Những gì không đổi

Các message, lệnh và phím tắt; nội dung panel bên phải (vẽ theo cùng kiểu thẻ); khung chat cạnh editor, vẫn là cột đó ở độ rộng của panel, bong bóng tối đa 85 %.

## Hệ quả

- `HarnessView`, `QuestionCard` và composer của Lotuspad đổi trước; `ui.agent` của Studio theo cùng các giá trị, và test parity có thêm cảnh Agent view và khung chat cạnh editor, sáng và tối.
- Ảnh để duyệt chụp ở 1920 x 1080.
- Gộp tool call nghĩa là một lượt dài sẽ ngắn cho tới khi mở ra; `Chat` giữ các nhóm đang mở theo từng session, như nó giữ các phần gập khác.
