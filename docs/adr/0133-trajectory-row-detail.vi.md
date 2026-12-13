# 133. Một dòng Trajectory mở chi tiết của nó bên cạnh các dòng

> Bản tiếng Anh: [0133-trajectory-row-detail.md](0133-trajectory-row-detail.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-13
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Tab Trajectory của Agent view (ADR 0124) cắt mỗi mục còn một dòng, và nhấn một
  dòng thì chuyển sang tab Chat để hiện mục đó. Muốn đọc trọn output của một tool, số liệu của một
  lần gọi model hay những gì một request mang theo thì phải rời trajectory rồi tìm lại chỗ cũ.

## Quyết định

**Nhấn một dòng là chọn nó; chi tiết hiện bên cạnh các dòng.** Dòng sáng lên dưới con trỏ như
trước; khi được nhấn, nó được vẽ bằng màu selected với vạch màu accent ở bên trái, và các dòng
nhường hai phần năm chiều rộng cho một pane: tag của dòng, turn và step (và sub-agent), một nút hiện
mục đó trong chat (`HeaderMessage.Open`, hành vi nhấn cũ) và một nút đóng pane, rồi bốn tab trên một
vùng đọc cuộn được. Nhấn lại dòng đang chọn sẽ đóng pane (`HeaderMessage.Pick`, `Pane`, `Unpick`;
`Inspect.picked` giữ session, key của dòng và tab, tab được giữ khi chọn dòng khác). Một vạch trên
dải phía trên các dòng sáng lên dưới con trỏ và tooltip của nó nêu tag (và tool) của dòng, lúc bắt
đầu, lúc kết thúc và thời lượng, mỗi thứ một dòng (`lotus.render.Painter` giữ các dấu xuống dòng
của tooltip; tooltip không có thì vẫn một dòng); khi nhấn, nó cuộn tới dòng đó
và chọn nó (`HeaderMessage.Reveal`), và các vạch của dòng được chọn có viền.

**Các cách đọc là thuần (`domain.agent.Detail`).** `find` lần theo key của dòng (`i`, `i/j` vào một
sub-agent, sâu hơn cũng vậy) tới mục và stamp của nó. Summary liệt kê các thông tin — với lần gọi
model là request, context, cache hit, token output, thời gian tới token đầu, thời gian sinh và
throughput; với tool là tên, trạng thái, file và kích thước; với mọi mục là lúc bắt đầu và kéo dài
bao lâu — rồi phần đầu của Preview. Preview đọc text của nó như Markdown (input và output của tool
trong khối code, plan thành checklist). Raw là toàn bộ text bằng font code. Source liệt kê các
trường như session lưu, chuỗi được đặt trong ngoặc kép và cắt ở 4.000 ký tự.

**Không tốn gì khi không có gì đổi.** Key của dòng được chọn mang một dấu, nên chỉ dòng vừa chọn và
vừa bỏ chọn được vẽ lại; `Trajectory.find` giữ câu trả lời cuối cho cùng danh sách dòng và key;
pane đã vẽ được giữ khi mục, stamp, dòng, tab và theme vẫn là cùng instance, và Raw chỉ dàn tối đa
200.000 ký tự.

## Hệ quả

- Một dòng không còn rời tab Trajectory; hiện nó trong chat cần thêm một cú nhấn.
- Một dòng mà mục của nó không còn (session được tải lại ngắn hơn) không hiện pane; lựa chọn được
  giữ tới khi nhấn dòng khác hoặc đóng pane.
- Luật: `DetailLawsTest` (key của mọi dòng tìm ra mục của nó, Raw đầy đủ, Source nêu mọi trường,
  thời gian của một lần gọi), `HeaderPickTest` (chọn hai lần thì không hiện gì, dòng khác giữ tab),
  `StudioTrajectoryViewTest` (nhấn, nhấn lại, Source).
