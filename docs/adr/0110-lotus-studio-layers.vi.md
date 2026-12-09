# 110. Lotus Studio: làm lại Lotuspad theo các tầng clean architecture

> Bản đọc tiếng Việt của [0110-lotus-studio-layers.md](0110-lotus-studio-layers.md). Sửa bản nào thì sửa cả bản kia trong cùng commit.

- **Ngày:** 2026-12-09
- **Trạng thái:** Đề xuất
- **Bối cảnh:** Lõi của Lotuspad (`lotus-pad`, ADR 0089) là một package gồm 112 file, khoảng 73.000 dòng. Chủ dự án
  không tìm được đường trong đó. Một khảo sát trên nhánh của ADR 0109 đã đo vì sao tách nó tại chỗ rất tốn:
  - `Pad.Msg` là `sealed` và có 803 type con; trên class path, type con của một type `sealed` phải cùng package với nó;
  - 107 trong 112 file phụ thuộc lẫn nhau thành một vòng, vì các tính năng gọi thẳng `Pad.update` và hàm phụ của
    nhau, và khoảng 40 file chứa cả state, update lẫn view;
  - 106 hàm update vẫn chạm tới port qua `Pad.Env`;
  - chia theo tầng sẽ phải mở `public` khoảng 1.700 khai báo.

  Bản thân luật thì đã đúng ở mức từng hàm: không view nào gọi update, không update nào gọi view. Cái còn thiếu là
  một cấu trúc cho thấy luật đó và một bản build giữ luật đó.

## Quyết định

**Một module mới, `lotus-studio`, dựng lại Lotuspad theo tầng, và chép từng tính năng sang.** `lotus-pad` giữ nguyên
và vẫn được phát hành cho tới khi Lotus Studio làm được những gì nó làm; khi đó một ADR sau sẽ cho nó nghỉ.

**Năm tầng, mỗi tầng một package, tầng trong không bao giờ gọi tên tầng ngoài:**

| Tầng | Package | Chứa | Được dùng |
|---|---|---|---|
| Domain | `lotus.studio.domain` | state (`Studio`) và state, message, luật thuần của từng tính năng | giá trị của `lotus.api`, `lotus.kit`; không gì làm I/O |
| Application | `lotus.studio.application` | framework (`Handler`, `Reaction`, `Request`, `Performer`, `Dispatcher`) và handler của từng tính năng: nhận message, trả state mới và các request | domain |
| Infrastructure | `lotus.studio.infrastructure` | các `Performer`: đọc ghi file, chạy git, nói chuyện với language server | application, domain, mọi thư viện |
| UI | `lotus.studio.ui` | các view: nhận state, trả cây `Node` | domain, `lotus.kit` |
| Boot | `lotus.studio.boot` | `main` và các producer của container: thư mục lấy từ cấu hình, dispatcher của mọi bean tìm được, cửa sổ | tất cả |

Mỗi tầng có một package con cho từng tính năng (`domain.theme`, `application.theme`, `ui.theme`, …), nên đọc một tính
năng từ trên xuống: state và message của nó, handler của nó, performer của nó, view của nó.

**Framework**, trong `lotus.studio.application`:

- `Message` (ở domain) là một interface thường. Message của mỗi tính năng là một interface `sealed` riêng, trong
  package riêng, nên compiler vẫn kiểm `switch` của từng tính năng mà không package nào phải chứa mọi message.
- `Handler<M>` trả lời một họ message: `(Studio, M) -> Next<Studio, Message>`. Nó không giữ gì và không làm I/O.
- `Request<T>` là một record xin làm I/O và nói nó trả về gì (`ReadTheme(Path) implements Request<Look>`). Handler xin
  bằng `Requests.ask(request, onResult)`, một `Cmd` mà nếu chạy khi chưa gắn performer thì báo lỗi.
- `Performer<R>` làm một loại request: chỗ duy nhất có I/O. Tầng infrastructure hiện thực nó.
- `Reaction` chạy sau mọi message, theo thứ tự `priority()` của nó.
- `Dispatcher` giữ tất cả: đưa message cho handler duy nhất của nó, chạy các reaction theo thứ tự, và gắn từng request
  vào performer của nó trước khi `Loop` chạy command. Nó từ chối, ngay lúc được tạo, khi hai handler cùng nhận một
  message, hai reaction trùng priority, hoặc một request không có performer.
- Một tính năng không bao giờ gọi handler của tính năng khác. Nó gửi một message (`Requests.send(message)`) và
  dispatcher trả lời message đó ở lượt sau.
- Message từ bên ngoài đi vào bằng CDI event. Bean nào biết được một việc không ai hỏi (đĩa thay đổi, server báo về)
  thì `fire` một `Message` qua `Event<Message>`. `application.Inbox` nhận mọi `Message`, xếp vào hàng đợi, và program
  của cửa sổ đọc hàng đợi đó ngay từ lúc mở (`Inbox.attach`). Nhờ vậy message tới dispatcher như thể người dùng gửi.
  Event chỉ dùng cho loại message này: observer không trả về gì, nên request cần câu trả lời vẫn đi qua dispatcher và
  performer. Bean nào giữ tài nguyên thì mở và đóng theo event `Startup` và `Shutdown` của container
  (`jakarta.enterprise.event`).

**Container nối các phần lại.** Container CDI của Quarkus là ArC (`quarkus-arc`, build bằng `quarkus-maven-plugin`;
không dùng BOM của platform vì nó sẽ ghim lại phiên bản thư viện của các module khác). ArC tìm mọi `Handler`,
`Reaction` và `Performer`: mỗi cái là một bean `@Singleton`. Performer cần gì thì nhận qua `@Inject`, ví dụ
`StudioHome`, thư mục do `lotus.studio.home` chỉ định (mặc định `~/.lotus-studio`). Tuỳ chọn khi khởi động là
configuration chứ không phải tham số dòng lệnh: `boot.StudioConfig` là một `@ConfigMapping` cho các khoá `lotus.studio.*`
(`home`, `dark`, `window.title`, `window.width`, `window.height`). Giá trị đọc từ `application.properties`, từ system
property (`-Dlotus.studio.dark=true`) hoặc từ biến môi trường. `boot.StudioBeans` dùng nó để dựng `Dispatcher` (từ `@All`
của từng loại), `Program` và `WindowOptions`. `boot.StudioApp` là `@QuarkusMain`: nó nhận hai thứ đó và mở cửa sổ trên
luồng đã gọi `main`, ngoài ra không làm gì khác. Thêm một tính năng chỉ
là thêm bean, không sửa gì trong `boot`. Các tầng chỉ dùng annotation của `jakarta.inject`. Chỉ `boot` được nhắc tới
`io.quarkus` và API cấu hình. Nếu một request không có bean performer thì container dừng ngay lúc khởi động, vì
`Dispatcher.of` từ chối nó.

**Giữ bằng test:** `ArchitectureTest` giữ các tầng bằng luật ArchUnit trên class đã biên dịch: mỗi tầng chỉ được các
tầng bên ngoài nó dùng; domain, application và UI không dùng API file, mạng hay process; mọi `Performer` nằm ở
infrastructure; handler và reaction không có field instance; domain và UI không dùng gì của CDI và chỉ boot nhắc tới
container; mọi handler, reaction và performer là `@Singleton`, nên không cái nào bị sót. `StudioAppTest` là một
`@QuarkusTest`: nó lấy dispatcher từ container, giống như app. Các luật của dispatcher (một message một chủ, reaction
theo priority, dispatcher rỗng không đổi gì, mọi request gắn đúng một performer) là property jqwik trong
`DispatcherLawsTest`.

**Chép một tính năng** nghĩa là: state và message của nó sang `domain.<tính năng>`, hàm update thành handler trong
`application.<tính năng>` (mỗi `Cmd.perform` thành một request), phần I/O thành performer trong
`infrastructure.<tính năng>`, view sang `ui.<tính năng>`, test đi cùng. Code chép từ `lotus-pad` và chỉ sửa chỗ các
tầng đòi.

**Mốc đầu tiên:** framework, `ArchitectureTest`, `DispatcherLawsTest`, và Select Color Theme (các look có sẵn, Follow
system, và file theme VS Code trong `~/.lotus-studio/themes`), chạy trong cửa sổ thật.

**Tính năng thứ hai:** panel thư mục. ⌘O mở một thư mục qua hộp thoại của hệ thống. Panel liệt kê thư mục đó, thư mục
con lên trước, và bấm vào một thư mục thì mở nó ra. Thư mục mở lần trước được mở lại khi khởi động (`folder=` trong
settings). `infrastructure.files.FolderWatcher` theo dõi thư mục gốc và các thư mục đang mở, rồi `fire`
`FilesMessage.Changed`; message này tới panel qua `Inbox`. Đây là chỗ đầu tiên dùng event và `Startup`, `Shutdown`.

**Thứ tự các phần còn lại** nằm trong [`docs/studio/roadmap.vi.md`](../studio/roadmap.vi.md): mỗi bước chép gì từ
`lotus-pad`, và message nào đến từ bên ngoài.

## Hệ quả

- Người đọc bắt đầu từ một tầng và một tên tính năng, và bản build giữ các tầng tách nhau.
- Hai app sống song song tới khi Studio đuổi kịp; sửa một tính năng đã chép thì sửa ở cả hai, hoặc chỉ ở Studio.
- Chép chậm hơn dời: các tính năng gọi thẳng update của nhau (editor, panes, agent) phải đổi các lời gọi đó thành
  message.
- Họ message `sealed` của mỗi tính năng nằm trong package của tính năng đó, nên luật "type con của type `sealed` phải
  cùng package" vẫn thỏa mà không cần module descriptor. `lotus-studio` vẫn là một module có tên; lần đầu nó cần
  `lotus-agent` (một automatic module) thì phải để ý.
