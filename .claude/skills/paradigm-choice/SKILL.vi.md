> Bản tiếng Việt để đọc. Agent dùng [SKILL.md](SKILL.md) (tiếng Anh). Sửa bản nào thì sửa cả bản kia.

# Chọn OOP hay FP

Nguyên tắc gốc: **lõi FP, vỏ OOP** (functional core, imperative shell).
- **FP** cho mọi thứ là *dữ liệu* và *phép tính*.
- **OOP** cho mọi thứ là *tài nguyên có vòng đời*, và cho *điểm mở rộng* mà bên thứ ba sẽ cắm vào.

## Bảng quyết định

| Tình huống | Chọn | Hình dạng code |
|---|---|---|
| Dữ liệu: state, message, style, theme, kích thước, màu | FP | `record` bất biến |
| Tập kiểu **đóng**, hay thêm **phép toán** mới | FP | `sealed interface` + `record` + `switch` vét cạn |
| Tập kiểu **mở**, người khác thêm **kiểu** mới | OOP | `interface` + đa hình, nạp bằng `ServiceLoader` |
| Biến đổi: layout, diff, validate, hit-test | FP | hàm `static` thuần, không đọc/ghi gì ngoài tham số |
| Gộp: style, constraint, vùng bẩn | FP | monoid: `empty()` + `combine(a, b)` có tính kết hợp |
| Hiệu ứng: mạng, file, timer, clipboard | FP | hiệu ứng là dữ liệu (`Cmd`), runtime mới thực thi |
| Tài nguyên native: cửa sổ, surface, font, texture | OOP | `final class` đóng gói, `implements AutoCloseable` |
| Engine có trạng thái: event loop, scheduler | OOP | một object sở hữu state mutable, API công khai nhỏ |
| Chế độ và pha: độ trễ hover, kéo, IME, thử lại | FP | state machine: state `sealed` + hàm thuần `step(state, event)` trả về hiệu ứng (xem `ui-architecture`) |
| Giá trị được animate | FP | track lò xo giải tích trong `lotus.motion`, runtime lấy mẫu; `view` chỉ đặt đích |
| Vòng lặp nóng (render mỗi frame) | Mutation cục bộ | mutable bên trong, thuần với bên ngoài (Red Book ch.14) |
| Bề mặt API công khai | OOP hygiene | static factory, builder, `final`, export tối thiểu (xem `java-api-design`) |

## Hai câu hỏi chọn nhanh

1. **Có danh tính và vòng đời không?** Có (cửa sổ, kết nối, texture) → object. Không (màu, kích thước, state) → record.
2. **Expression problem:** thứ sẽ được thêm sau là *kiểu mới* → OOP interface. Là *phép toán mới* trên các kiểu đã biết → FP sealed + switch.

## Ranh giới

- Code FP **không** được giữ tham chiếu tới object OOP có vòng đời. Lõi thuần nhận và trả giá trị; vỏ OOP gọi lõi.
- Mutation chỉ được phép bên trong một object OOP hoặc bên trong một hàm, và **không bao giờ rò ra ngoài**: không trả về mảng hay collection mutable, không giữ tham số mutable.
- Java không có higher-kinded types: **không** dựng `Monad<F>` trừu tượng. Mỗi kiểu cụ thể (`Result`, `Cmd`, `Parser`) tự có `map` và `flatMap`.

## Checklist trước khi viết

- [ ] Đã ghi trong Javadoc của kiểu: đây là giá trị (FP) hay tài nguyên/engine (OOP)?
- [ ] Nếu là giá trị: `record`, mọi field bất biến, collection đã `List.copyOf`.
- [ ] Nếu là tập đóng: `sealed`, và mọi `switch` trên nó không có nhánh `default`.
- [ ] Nếu là tài nguyên: `AutoCloseable`, đóng được nhiều lần mà không lỗi, ghi rõ luồng nào được gọi.
- [ ] Hiệu ứng nằm ở vỏ, không nằm trong `update`, `view`, `layout` hay `diff`.
