# lotus-ui lấy gì từ GPUI và Rune

> Bản tiếng Việt để đọc. Agent dùng [gpui-rune.md](gpui-rune.md) (tiếng Anh). Sửa bản nào thì sửa cả bản kia trong cùng commit.

**Trạng thái:** đã chấp nhận ngày 2026-12-02. Đã đưa vào skill `ui-architecture`, `fp-in-java`, `paradigm-choice` và `CLAUDE.md`. Quyết định: hỗ trợ cả hai kiểu handler; tự viết tập con flexbox bằng Java thuần; dùng renderer Skia (Skija) trước; thêm module `lotus.motion`.

**Nguồn.** Rune: [`anomalyco/rune`](https://github.com/anomalyco/rune) ở commit `898ec9f` (12/2026), đọc trực tiếp: `README.md`, `ARCHITECTURE.md`, `PLAN.md`, `research/01-gpui-zed-warp.md`, `research/06-reactivity-animation.md`. GPUI: lấy từ `research/01-gpui-zed-warp.md` của Rune, bài này trích mã nguồn Zed ở commit `5447804` (10/2026) tới từng dòng; mã nguồn Zed chưa được đọc trực tiếp cho tài liệu này.

## Mỗi framework trong một đoạn

**GPUI** (UI của editor Zed, Rust). `App` sở hữu mọi model và view dưới dạng `Entity<T>`; view cài đặt `Render` và được vẽ lại khi `cx.notify()` đánh dấu nó bẩn. Mỗi frame dựng cây element mới bằng builder kiểu Tailwind (`div().flex().gap_2()`), chạy pipeline 3 pha (`request_layout` → `prepaint` → `paint`), layout bằng Taffy, rồi vẽ một danh sách phẳng gồm 7 loại primitive theo lô (instanced). Bàn phím đi qua cây dispatch gồm key context, action và focus handle.

**Rune** (Anomaly, Rust; theme mẫu `themes/opencode` dựng lại OpenCode Desktop bằng native). View là hàm thường `fn view(&State, &mut Cx) -> El` trả về cây element có key, đã xoá kiểu; runtime diff theo key vào một cây giữ lại (retained). Handler nhận `&mut State`, được xếp hàng và chạy giữa các frame. Animation không bao giờ chạy lại view: view chỉ khai báo *đích*, còn các track lò xo (spring) giải tích tự di chuyển giữa các đích. Hành vi có chế độ là state machine tường minh (`enum State` + hàm thuần `step(state, event) -> Effects`). Mọi app chạy được không cần màn hình (headless): agent render ra PNG, xuất cây element và điều khiển bằng input viết sẵn. Một shader SDF "uber-quad" 128 byte vẽ gần hết UI.

Rune đã đánh giá GPUI và quyết định **không** fork; kết luận và lý do nằm ở `research/01` mục 6–7.

## Lấy nguyên

| Ý tưởng | Từ | Vì sao hợp với lotus-ui |
|---|---|---|
| View là hàm thường trả về cây; không class view, không macro | Rune | Giống `view(Model) -> Node` của ta; chỉ một cách làm |
| Cây giữ lại có **key**; **bắt buộc** key cho con sinh từ danh sách, thiếu thì báo lỗi rõ ràng khi dựng | Rune | `diff` đúng và rẻ; không lỗi danh tính theo vị trí |
| State cục bộ của view theo key chuỗi trong phạm vi (`state("open", () -> false)`), không theo thứ tự gọi | Rune | Tránh lỗi thứ tự hook kiểu React và danh tính theo số dòng, cả hai đều vỡ khi hot reload |
| Handler được **xếp hàng**, chạy giữa các frame, không bao giờ chạy lúc đang dựng view | Rune | Không gọi lồng nhau; hợp với mô hình một UI thread |
| **Không `notify()` thủ công**: state đổi là tự dựng lại | Rune (bác bỏ cách của GPUI) | Hết hẳn loại lỗi quên `notify` của GPUI |
| **Animation không đi qua code view**: view khai báo đích; track lò xo chạy giữa các lần commit | Rune (bác bỏ cách dựng lại mỗi tick của GPUI) | Chuyển động 120 Hz mà không chạy lại `view`, `layout` hay `diff` |
| Track giải tích `Spring(duration, bounce)`, lấy được vị trí **và** vận tốc ở mọi thời điểm; đổi đích giữ nguyên vận tốc | Rune | Toán thuần, tất định, viết property test được |
| Giá trị `Live<T>` cho đại lượng đổi mỗi frame (cuộn, kéo) đi vòng qua `view` | Rune | Giữ `view` thuần và rẻ |
| State machine tường minh: state `sealed` + hàm thuần `step(state, event) -> Effects` + attempt token để bỏ timer hoặc phản hồi đã cũ | Rune | Vốn là quy tắc `fp-in-java`; Rune chứng minh nó chạy ở quy mô lớn (focus, độ trễ hover, chế độ cuộn) |
| Yêu cầu "mới nhất thắng" (`Latest<T>`): truy vấn nền có debounce, kết quả cũ bị bỏ | Rune | Mẫu `Cmd` có sẵn cho ô tìm kiếm |
| **Chế độ headless**: render ra PNG, xuất cây element, input viết sẵn, đồng hồ ảo cố định | Rune | Agent (cả CI, cả máy này không có màn hình) kiểm chứng UI được |
| Kiểu năng lực (capability type) giữa các pha (`measure` trả `Measured`; `apply` chỉ nhận `Measured`) | Rune | Type-state trong Java: compiler ép đúng thứ tự các pha của frame |
| Hit-test **sau** layout và **trước** paint | GPUI | Hover và con trỏ đúng ngay trong frame đó, không trễ 1 frame |
| Dispatch action + keymap: key context, đường focus, capture rồi bubble | GPUI | Mô hình bàn phím gọn, test được; action là record |
| `FocusHandle` là một giá trị tường minh | GPUI | Focus là dữ liệu, không phải cờ ẩn trong widget |
| Cache layout hai thế hệ (map frame hiện tại/frame trước, hoán đổi mỗi frame) | GPUI | Giữ lại và tự dọn mà không cần quản lý LRU |
| Thứ tự z theo không gian (`BoundsTree`: thứ tự = thứ tự lớn nhất đang chồng lên + 1) để gom lô vẽ | GPUI | 100 dòng danh sách thành khoảng 3 lệnh vẽ thay vì 300 |
| Style là builder nối chuỗi (`.padding(16).gap(8).fill(...)`) | Cả hai | Khớp skill combinator; giá trị bất biến |
| Không cấp phát trong frame ổn định, cache có giới hạn (cả số mục **và** số byte) | Rune | Khớp Effective Java Item 6 và quy tắc vòng lặp nóng của ta |

## Chỉnh lại cho Java

| Ý tưởng | Dạng Rust | Dạng Java |
|---|---|---|
| Handler sửa state | `on_press(\|s: &mut S\| s.on = !s.on)` | Record bất biến: handler là `UnaryOperator<S>`, ví dụ `.onPress(s -> s.withOn(!s.on()))`; có thể trả `Next<S>` kèm `Cmd`. App lớn dùng `Msg` + `update` |
| `El` xoá kiểu để compile nhanh | builder đóng hộp, không generic sâu | `sealed interface Node` + record: vốn đã xoá kiểu, không tốn thời gian compile |
| Arena cho element mỗi frame | bump allocator xoá mỗi frame | Cấp phát TLAB của JVM vốn là bump allocator; giữ rác mỗi frame ít và chạy **generational ZGC** |
| Bản ghi instance 128 byte `#[repr(C)]` đẩy lên GPU | `Vec<Instance>` kiểu `Pod` | `MemorySegment` ngoài heap với `MemoryLayout` (FFM API), tái dùng qua các frame |
| Hot reload | vá bảng nhảy bằng `subsecond` | HotSwap của JVM cho thân method; nạp lại module view của app trong một **`ModuleLayer`** mới (JPMS) mà vẫn giữ state |
| Accessibility | AccessKit (Rust) | API C của AccessKit qua FFM, hoặc cầu nối riêng cho từng hệ điều hành sau |
| Layout | Taffy (Rust) | Yoga qua binding LWJGL, hoặc tự viết tập con flexbox bằng Java thuần (test headless được) |
| Định hình chữ (text shaping) | Parley + HarfRust | Module paragraph của Skia qua Skija, hoặc HarfBuzz qua LWJGL |
| Renderer | shader SDF uber-quad tự viết trên wgpu/Metal | Bắt đầu bằng Skia (Skija) sau interface `lotus.render`; pipeline SDF riêng có thể thay sau |

## Bỏ: không hợp với Java (hoặc không cần)

| Ý tưởng | Vì sao họ có | Vì sao lotus-ui bỏ |
|---|---|---|
| `Entity<T>` + lease của `EntityMap`, `Context<T>`, `double_lease_panic` của GPUI | Lách luật một chủ sở hữu và borrow checker của Rust | Java có GC và record bất biến; không cần lease. Rune cũng bác bỏ |
| `RuntimeCore` xoá kiểu `#[repr(C)]` với kiểm tra `offset_of!` | Tránh sinh lại runtime cho mỗi kiểu state | Generics của Java vốn bị xoá; một class runtime dùng cho mọi `S` |
| Proc macro (`#[derive(IntoElement)]`, `#[derive(Model)]`) | Sinh code của Rust | Java thuần; không annotation processor, không reflection |
| Vẽ lại view mỗi frame, animate bằng cách dựng lại cây con | Di sản immediate mode của GPUI | Cả Rune và skills của ta đều bác bỏ |
| Cache view của GPUI theo khoảng chỉ số trong vector của frame | Đường tắt CPU | Dễ vỡ (Rune xếp vào mục Avoid); diff theo key thay thế |
| Tự vendor và vá `winit`, `wgpu-hal`, `naga`, AccessKit | Rune sở hữu toàn bộ stack | Quá nặng lúc này; dùng binding Java có người bảo trì, chỉ vá khi bị chặn |
| Host web (WASM) và iOS, script Luau | Phạm vi nền tảng của Rune | Ngoài phạm vi desktop v1 |
| MSAA 4× toàn cửa sổ cho mỗi lô path | Chi tiết renderer GPUI | Điểm nghẽn đã biết (Rune mục 6 Avoid); không liên quan khi Skia vẽ path |

## Đề xuất thay đổi cho lotus-ui

1. **Handler**: hỗ trợ cả handler `S -> S` viết tại chỗ (app nhỏ) và `Msg` + `update` (app lớn). Cả hai đều thuần.
2. **Key**: `Node` có `key` tuỳ chọn; con sinh từ collection bắt buộc có key, kiểm tra lúc dựng cây.
3. **Animation**: module thuần mới chứa track lò xo; `view` chỉ đặt đích. `Live<T>` cho cuộn và kéo.
4. **State machine**: thêm mẫu `step` + `Effects` + attempt token vào `fp-in-java`.
5. **Headless trước**: `lotus.core` có host headless (đồng hồ ảo, xuất cây, input viết sẵn) trước khi có cửa sổ thật; render ra PNG khi có Skija.
6. **Các pha của frame là kiểu**: `view` → `Node` → `measure` → `Measured` → `apply` → `paint`.
7. **Module mới** `lotus.motion` (thuần, chỉ `java.base`), nằm cạnh `lotus.core`.
