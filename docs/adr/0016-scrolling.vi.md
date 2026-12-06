# 16. Cuộn

> Bản tiếng Anh cho agent: [0016-scrolling.md](0016-scrolling.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

`scrollY(START | END)` trên một cột; độ cuộn là state của runtime trong `Interaction` (theo `NodeId`), áp dụng sau layout và trước hit-test và paint, `view` không bao giờ thấy. `END` bám theo nội dung mới khi người dùng đang ở cuối. `scrollX()` trên một cột cho nó cuộn ngang: các con được xếp rộng bằng con rộng nhất cần (ít nhất bằng bề rộng của hộp), nên không con nào bị cắt và tất cả rộng bằng nhau; độ cuộn ngang lưu cùng chỗ với độ cuộn dọc, dưới khoá `Scrolling.across(id)`, đổi khi wheel hoặc trackpad cuộn ngang, có thanh cuộn ở cạnh dưới. Cây thư mục cuộn được cả hai chiều, chữ lớn hơn code một cỡ (`buffer_font_size` + 1, `PadView.treeSize`), mỗi hàng cao `PadView.treeRow`. Luật trong `ScrollXTest` (mọi hàng rộng bằng hàng rộng nhất, độ cuộn nằm giữa đầu và cuối, đặt lên màn hình dời các hàng đúng bằng độ cuộn); headless trong `FolderPanelScrollTest`.

Kéo để cuộn (2026-12-05): `box.pans()` (`Style.pans`, không kế thừa) trên một box cuộn cho nó đi theo con trỏ: giữ nút trên nó, hoặc trên bất cứ thứ gì bên trong không nhận nhấn hay kéo, rồi di chuyển, thì nó cuộn ngược lại đúng bằng chừng ấy, ngay lập tức, trong phạm vi của nó (`Pointer.Panning`, `Interaction.panned`). Nó không gửi gì; một lần nhấn không di chuyển vẫn là một lần nhấn và nhấn đúp vẫn là nhấn đúp. Luật trong `PanTest`. Ảnh đang phóng to kéo được (ADR 0064).

Thanh cuộn nằm dưới một lớp phủ thì không vẽ (2026-12-06). Các thanh cuộn được vẽ sau toàn bộ cây, nên thanh cuộn của cuộc trò chuyện lộ ra xuyên qua dialog của sub-agent nằm trên nó. Giờ `Interaction.overlay` bỏ thanh cuộn khi có thứ được vẽ sau hộp cuộn của nó (anh em đứng sau của hộp hoặc của một tổ tiên: dialog, menu, lớp mờ) tô nền ngay dưới tâm thanh cuộn (`Interaction.covered`; chỉ xét các hộp có bounds chứa điểm đó). Lớp không có nền (lớp bắt click của menu) hoặc ở chỗ khác (toast) thì không ảnh hưởng. Test: `ScrollbarCoverTest`.

Reveal theo chiều ngang (2026-12-06): một hộp xin được hiện ra (`Style.reveal`) nằm trong một hộp cuộn ngang sẽ làm hộp cuộn ấy dịch ít nhất đủ để thấy trọn nó, hoặc thấy mép trái nếu nó rộng hơn (`Interaction.revealAcross`), dịch ngay như khi cuộn bằng wheel. Các tab session của view Editor dùng cơ chế này: tab đang hiện tự cuộn vào khung trong dải tab. Luật trong `RevealTest` (chuyển đi đâu thì hộp được chọn vẫn nằm trên màn hình; hộp đã nằm trong khung thì không dịch gì).

Kéo thanh cuộn (2026-12-06): nhấn lên thanh cuộn là giữ con chạy của nó (`Pointer.Thumbing`), di con trỏ thì hộp cuộn theo tỉ lệ: điểm đã nắm trên con chạy luôn nằm dưới con trỏ, kẹp trong hai đầu của hộp, cuộn ngay (`Interaction.thumbed`). Nhấn lên rãnh cạnh con chạy thì trước hết đưa giữa con chạy tới dưới con trỏ. Việc kéo vẫn tiếp tục khi ra ngoài cửa sổ cho tới khi nhả nút. Dải nhận nhấn của thanh cuộn là cột của con chạy dọc mép hộp, rộng thêm 2 px (`Interaction.thumbs`, `Thumb.strip`, cùng hình học mà overlay dùng để vẽ); nhấn ở đó không gửi gì và không nhấn thứ bên dưới, còn thanh cuộn nằm dưới một lớp phủ thì không nhận nhấn. Trên macOS thanh cuộn đang ẩn không nhận nhấn, nhưng con trỏ đi vào dải của nó thì nó hiện ra (`Interaction.nearThumb`) để nắm được, như thanh cuộn của hệ thống. Editor vẫn dùng minimap. Luật trong `ScrollbarDragTest` (độ cuộn theo cú kéo đúng tỉ lệ và nằm trong hai đầu; kéo ra ngoài cửa sổ; nhấn lên rãnh; nhấn cạnh thanh cuộn vẫn nhấn hàng; thanh cuộn macOS hiện dưới con trỏ; chiều ngang).
