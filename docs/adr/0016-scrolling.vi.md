# 16. Cuộn

> Bản tiếng Anh cho agent: [0016-scrolling.md](0016-scrolling.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

`scrollY(START | END)` trên một cột; độ cuộn là state của runtime trong `Interaction` (theo `NodeId`), áp dụng sau layout và trước hit-test và paint, `view` không bao giờ thấy. `END` bám theo nội dung mới khi người dùng đang ở cuối. `scrollX()` trên một cột cho nó cuộn ngang: các con được xếp rộng bằng con rộng nhất cần (ít nhất bằng bề rộng của hộp), nên không con nào bị cắt và tất cả rộng bằng nhau; độ cuộn ngang lưu cùng chỗ với độ cuộn dọc, dưới khoá `Scrolling.across(id)`, đổi khi wheel hoặc trackpad cuộn ngang, có thanh cuộn ở cạnh dưới. Cây thư mục cuộn được cả hai chiều, chữ lớn hơn code một cỡ (`buffer_font_size` + 1, `PadView.treeSize`), mỗi hàng cao `PadView.treeRow`. Luật trong `ScrollXTest` (mọi hàng rộng bằng hàng rộng nhất, độ cuộn nằm giữa đầu và cuối, đặt lên màn hình dời các hàng đúng bằng độ cuộn); headless trong `FolderPanelScrollTest`.
