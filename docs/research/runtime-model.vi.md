# Mô hình runtime

> Bản tiếng Việt để đọc. Agent dùng [runtime-model.md](runtime-model.md) (tiếng Anh). Sửa bản nào thì sửa cả bản kia trong cùng commit.

**Trạng thái:** chấp nhận ngày 2026-12-02. Đã đưa vào skill `ui-architecture`, `fp-in-java`, `paradigm-choice` và
`CLAUDE.md`. Đây là các quy tắc runtime tuân theo; bảng module trong `CLAUDE.md` cho biết phần nào đã build.

## Quyết định

1. **Handler:** dùng cả hai kiểu. App nhỏ dùng handler `S -> S` viết tại chỗ (`Program.simple`). App lớn dùng `Msg` +
   `update` (`Program.of`). Cả hai đều thuần.
2. **Dàn trang:** một tập con flexbox của riêng mình, viết bằng Java thuần, trong `lotus.core`, nên test được không
   cần cửa sổ.
3. **Renderer:** trước hết là Skia qua Skija, nằm sau interface `lotus.render`. Sau này có thể thay bằng pipeline SDF
   của riêng mình.
4. **Animation:** một module thuần riêng, `lotus.motion`, chỉ phụ thuộc `java.base`.

## View và trạng thái

| Quy tắc | Vì sao |
|---|---|
| View là một hàm bình thường trả về cây. Không có lớp view, không có macro | Chỉ một cách làm; `view(Model) -> Node` |
| Cây giữ lại có **khóa**. Con dựng từ một tập hợp phải mang khóa, thiếu khóa thì build báo lỗi rõ ràng | `diff` đúng và rẻ, không có lỗi do nhận diện theo vị trí |
| Trạng thái cục bộ của view theo khóa chuỗi tường minh trong một phạm vi (`state("open", () -> false)`), không bao giờ theo thứ tự gọi | Nhận diện theo thứ tự gọi hay số dòng sẽ hỏng khi hot reload |
| Handler được **xếp hàng** và áp dụng giữa các frame, không bao giờ trong lúc dựng view | Không gọi lồng; hợp với một luồng UI duy nhất |
| Đổi trạng thái nghĩa là dựng lại; không có `notify()` thủ công | Không còn loại lỗi quên báo |
| Các chế độ là máy trạng thái tường minh: trạng thái `sealed` + hàm thuần `step(state, event) -> Effects`, có attempt token để bỏ timer và câu trả lời đã cũ | Focus, độ trễ hover và các chế độ cuộn vẫn test được |
| Yêu cầu "mới nhất thắng": truy vấn nền có debounce, kết quả cũ bị bỏ | Một mẫu `Cmd` dùng ngay cho ô tìm kiếm |
| Style là builder nối chuỗi (`.padding(16).gap(8).fill(...)`) trên giá trị bất biến | Hợp với skill về combinator |

## Animation

| Quy tắc | Vì sao |
|---|---|
| **Animation không bao giờ chạy qua code view.** View nêu đích đến; quỹ đạo lò xo tiến lên giữa các frame | Chuyển động 120 Hz mà không chạy lại `view`, `layout` hay `diff` |
| Quỹ đạo giải tích `Spring(duration, bounce)`, lấy được vị trí **và** vận tốc tại mọi thời điểm; đổi đích giữ nguyên vận tốc | Thuần, tất định, test bằng property được |
| Các đại lượng theo từng frame (cuộn, độ lệch khi kéo) nằm ngoài `view` | Giữ `view` thuần và rẻ |

## Frame

| Quy tắc | Vì sao |
|---|---|
| Các pha của frame là kiểu: `view` → `Node` → `measure` → `Measured` → `apply` → `paint`, mỗi pha chỉ nhận kiểu của pha trước | Trình biên dịch bắt đúng thứ tự |
| Hit test **sau** dàn trang và **trước** khi vẽ | Hover và con trỏ đúng ngay trong frame đó, không trễ một frame |
| Bàn phím: ngữ cảnh phím, đường focus, capture rồi bubble; action là record | Mô hình bàn phím gọn và test được |
| Focus là một giá trị tường minh | Focus là dữ liệu, không phải cờ ẩn trong widget |
| Cache dàn trang hai thế hệ (frame này và frame trước, đổi chỗ mỗi frame) | Giữ lại được mà tự dọn, không cần sổ sách LRU |
| Thứ tự z theo không gian để gộp lệnh vẽ (thứ tự = thứ tự chồng lấn cao nhất + 1) | Một trăm dòng danh sách chỉ tốn vài lệnh vẽ, không phải hàng trăm |
| Frame ổn định không cấp phát; cache giới hạn theo số mục **và** số byte | Effective Java Item 6 và quy tắc vòng lặp nóng |
| **Không cửa sổ trước tiên:** vẽ ra PNG, in cây, kịch bản nhập liệu, trên đồng hồ ảo cố định | Agent, CI và máy không màn hình kiểm tra được UI |

## Trong Java

| Vấn đề | lotus-ui làm thế nào |
|---|---|
| Handler đổi trạng thái | Record bất biến: handler là `UnaryOperator<S>`, ví dụ `.onPress(s -> s.withOn(!s.on()))`, hoặc trả về `Next<S>` kèm `Cmd` |
| Kiểu phần tử | `sealed interface Node` + record |
| Rác theo frame | Giữ nhỏ; cấp phát cục bộ theo luồng của JVM vốn đã là bump allocator; ZGC thế hệ |
| Dữ liệu instance cho pipeline GPU của riêng mình | `MemorySegment` ngoài heap với `MemoryLayout` (FFM API), dùng lại qua các frame |
| Hot reload | HotSwap cho thân hàm; nạp lại module view của app trong một `ModuleLayer` (JPMS) mới mà vẫn giữ trạng thái |
| Trợ năng | Cầu nối theo từng hệ điều hành qua FFM (dự kiến, `lotus.platform`) |
| Định hình chữ | Module paragraph của Skia qua Skija |

## Không làm

| Ý tưởng | Vì sao không |
|---|---|
| Đồ thị sở hữu có "cho mượn" cho model và view | Java có GC và record bất biến; không gì cần cho mượn |
| Sinh code (derive, annotation processor, reflection) | Java thuần là đủ |
| Dựng lại view mỗi frame để làm animation | View nêu đích đến; quỹ đạo tự di chuyển (xem Animation) |
| Cache view theo khoảng chỉ số trong bộ đệm frame | Dễ vỡ; diff có khóa thay thế |
| Mang theo và vá cả bộ cửa sổ và GPU | Quá nặng; dùng binding Java được duy trì (JWM, Skija) và chỉ vá khi bị chặn |
| Host web và di động, scripting | Ngoài phạm vi bản desktop v1 |
| Multisampling toàn cửa sổ cho mỗi lô path | Một nút thắt đã biết; không liên quan khi Skia vẽ path |
