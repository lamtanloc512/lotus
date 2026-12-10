# 109. Lớp vỏ của Lotuspad là các bean nói chuyện qua event

> English copy: [0109-pad-shell-beans.md](0109-pad-shell-beans.md). Giữ hai bản khớp nhau trong cùng một commit.

- **Ngày:** 2026-12-09
- **Trạng thái:** Đề xuất
- **Bối cảnh:** Lõi của Lotuspad là hàm thuần (`update` và `view` của từng tính năng), nhưng lớp vỏ ghép các tính năng lại không theo quy ước nào, nên người đọc không biết bắt đầu từ đâu:
  - `Pad.Env`, một record 17 port dựng tay trong `Lotuspad.main`, được truyền vào mọi `update`, nên hàm nào cũng với tới được mọi port;
  - `Pad.step` chuyển message của từng tính năng tới nơi xử lý bằng một `switch` viết tay;
  - `Pad.update` chạy các tính năng theo dõi mọi message bằng tám lời gọi lồng nhau (`Harness.checked(Terminals.follow(Workbench.reveal(Decor.follow(Outline.follow(Blame.follow(Changes.follow(Code.follow(…))))))))`), nên thứ tự của chúng nằm trong cách lồng;
  - I/O được viết thành lambda `Cmd.perform(() -> port.call())` ngay trong `update`, nên test chỉ chạy được chúng chứ không đọc được đã yêu cầu gì.

  Giai đoạn sau cho plugin gắn vào Lotuspad và nói chuyện với nó qua HTTP và socket. Plugin cần một tập event ổn định để nghe và gửi, và một chỗ để cắm vào; hiện chưa có cả hai. Một spike (branch `spike/quarkus-arc`, có `docs/research/quarkus-arc-spike.md`) cho thấy container CDI của Quarkus 4.0.1, ArC, chạy được Lotuspad: build được, mở cửa sổ JWM trên thread đầu tiên, đóng gói `Lotuspad.app` với AOT cache của JDK (`quarkus.package.jar.type=aot-jar`, 5.332 trên 6.949 class lấy từ cache), và test vẫn là unit test thường. Nó tốn khoảng 55 ms lúc khởi động (714 → 769 ms tới frame đầu, bản đóng gói) và khoảng 30 jar (11 MB).

## Quyết định

**Container.** Lớp vỏ của Lotuspad do Quarkus ArC (Quarkus 4) dựng. Các bean và thứ tự chạy của chúng được tìm lúc build; port thiếu hoặc mơ hồ làm build hỏng. ArC chỉ dựng lớp vỏ. Các hàm thuần giữ nguyên chữ ký và được gọi từ bean. Không dùng `@QuarkusTest`: test dựng các bean đó bằng tay (`Shell.of(...)`), như 2.3k test đang dựng `Env` hôm nay.

**Năm vai.** Mỗi class của lớp vỏ là một trong số này, nói qua interface và annotation CDI của nó:

| Vai | Interface | Scope | Giữ port | Làm gì |
|---|---|---|---|---|
| Handler | `Handler<M extends Pad.Msg>` | `@Singleton` | không | trả lời các message nó sở hữu bằng `update` thuần của tính năng: một `Model` mới và các effect nó yêu cầu |
| Reaction | `Reaction` | `@Singleton`, `@Priority(n)` | không | chạy sau mỗi message, theo thứ tự priority; thay một lời gọi `follow` |
| Effect | `Effect<E extends Pad.Effect>` | `@ApplicationScoped` | có, qua constructor `@Inject` | làm một loại effect ngoài UI thread và trả lời bằng một message |
| Source | `Source` | `@ApplicationScoped` | có | gửi các message bắt đầu từ bên ngoài: file watcher, output của process, event của agent, notification của language server; sau này là plugin |
| Store | `Store` (một cái) | `@ApplicationScoped` | không | giữ `Model`, chạy từng message một trên UI thread, rồi đưa các effect được yêu cầu cho `Loop` |

**Một đường đi cho message.** `Msg → Handler (thuần) → Reactions (thuần, theo @Priority) → Model mới + effect được yêu cầu → Effect bean (I/O, ngoài UI thread) → Msg`. State chỉ đổi trong Store, trên UI thread, theo thứ tự message tới, như `Loop` làm hôm nay; không observer `@ObservesAsync` nào đổi state.

**Effect là giá trị.** Một effect là một record dưới `sealed interface Pad.Effect` (`ReadBlame(Path file)`, `SavePrefs(Prefs prefs)`, …). Handler yêu cầu nó bằng `Effects.ask(effect, onResult)`, trả về một `Cmd.Perform` mà phần việc là chính record đó (`Effects.Ask`); gọi nó khi chưa gắn thì lỗi. Trước khi `Loop` chạy một command, Store gắn mỗi `Ask` vào `Effect` bean đúng loại. Nhờ vậy test của handler đọc được đã yêu cầu effect nào với giá trị gì mà không cần chạy chúng; test của lớp vỏ gắn effect bean giả. `Cmd`, `Loop` và `lotus.api` không đổi.

**Event là bề mặt cho plugin, về sau.** Plugin sẽ viết bằng ngôn ngữ nào cũng được và biên dịch ra WebAssembly, được nạp và gỡ khi Lotuspad đang chạy, và chạy trong sandbox: plugin không chạm được gì ngoài các hàm host đưa cho nó. Mô hình lấy theo Flexy (`wit/flexy.wit` và `docs/PLUGINS.md` trong `lamtanloc512/Agent-Harness`): interface viết bằng WIT, giá trị đi qua dưới dạng text JSON, chỉ đăng ký trong lúc `init` của plugin và bị gỡ hết khi unload, event theo tên mà plugin subscribe hoặc handle ở một priority (`emit`, `call`, `collect`, `reply`), mỗi lần gọi có hạn mức thời gian và bộ nhớ, và các quyền do người dùng cấp. Route HTTP, WebSocket và request ra ngoài thuộc về host; plugin đăng ký, host phục vụ. ADR sau chọn runtime WebAssembly trên JVM, package WIT và các event được công bố. ADR này chừa sẵn chỗ nối cho nó:

- Message và effect vẫn là nội bộ, đổi tự do. Thứ plugin thấy là một event có tên với payload JSON, được host dựng từ message qua một bảng ánh xạ do host giữ, nên đổi tên một record không làm hỏng plugin nào.
- Plugin không bao giờ chạy trên UI thread: gửi một event cho plugin là một `Effect`, và những gì plugin gửi lại, hoặc khởi đầu từ một route, socket hay lịch chạy, đi vào như một `Source` gửi message. Plugin chậm hay lỗi không làm mất frame nào và không đổi được `Model` trừ khi qua một message.
- Reaction xếp theo `@Priority` giống handler của plugin xếp theo priority của chúng, số nhỏ chạy trước, nên handler của plugin đặt xen được giữa các reaction của chính Lotuspad.

**Chuyển sang, từng tính năng một.**

1. Store, năm interface, `Effects`, các producer của port hiện có (`PadBeans`) và phần build, đóng gói bằng Quarkus (`build-app.sh`, `train-app.sh`, `app-image.sh`) vào trước. `Pad.update` là handler duy nhất cho mọi message chưa chuyển, và tám lời gọi `follow` là một reaction, nên Lotuspad chạy như cũ.
2. Rồi mỗi tính năng chuyển trong commit riêng: message của nó sang một `Handler`, `follow` của nó sang một `Reaction` có priority giữ đúng thứ tự hiện nay, các lambda `Cmd.perform` sang record effect và `Effect` bean, và case của nó rời `Pad.step`. Hai tính năng đầu là `ThemePicker` (một handler, hai port) và `Blame` (một reaction và một effect trên `GitPort`).
3. Khi không còn code nào đọc `Pad.Env`, `Pad.step` hay chuỗi `follow` lồng nhau thì xóa chúng.

Luật (jqwik, `ShellLawsTest`):

- mỗi message có nhiều nhất một handler sở hữu; registry từ chối hai chủ;
- reaction chạy theo thứ tự `@Priority`, bất kể container liệt kê chúng theo thứ tự nào;
- không có handler và reaction nào thì một message để nguyên `Model` và không yêu cầu gì;
- gắn effect không đổi `Model`, và mỗi effect được yêu cầu gắn vào đúng một `Effect` bean, nếu không thì lớp vỏ hỏng ngay lúc khởi động chứ không đợi tới lúc effect được yêu cầu;
- chuyển một tính năng không đổi câu trả lời nào: với message sinh ngẫu nhiên, handler đã chuyển và `Pad.update` cũ cho ra `Model` bằng nhau và yêu cầu cùng các effect.

## Hệ quả

- Người đọc bắt đầu từ vai: tính năng làm gì là `Handler` của nó, nó theo dõi gì là `Reaction` của nó, nó chạm gì bên ngoài là các `Effect` bean và constructor `@Inject` của chúng.
- Handler và reaction không giữ port, nên không thể vô tình làm I/O.
- Khởi động chậm hơn khoảng 55 ms và gói nặng hơn khoảng 11 MB; `LongBench` và thời gian tới frame đầu được đo trước và sau bước đầu tiên.
- Log của AgentScope đi qua log manager của Quarkus; cần kiểm tra `LogFile` vẫn bắt được nó.
- Các script đóng gói chạy layout `aot-jar` của Quarkus trên mọi nền tảng.
