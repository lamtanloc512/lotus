# lotus-ui

Framework UI khai báo, vẽ bằng GPU, chạy trên mọi hệ điều hành, viết bằng Java 25.

[Read in English](README.md)

![Agent panel theo theme sáng của Auvyx, render không cần cửa sổ](docs/images/agent-panel.png)

<p align="center"><img src="docs/images/agent-panel-dark.png" alt="Cùng panel đó theo theme tối của Auvyx" width="49%"> <img src="docs/images/counter.png" alt="Thẻ counter" width="49%"></p>

[`Gallery`](lotus-examples/src/main/java/lotus/examples/Gallery.java) render không cần cửa sổ (Skia chạy trên CPU, tỉ lệ 2x) theo **design system Auvyx** (`lotus.kit`): token mặc định của bộ component Auvyx, cả sáng lẫn tối, dùng font của chính hệ điều hành: San Francisco trên macOS, Segoe UI trên Windows, font của desktop trên Linux (ảnh này chụp trong container Linux nên là Inter), còn code dùng font monospace của từng nền tảng (SF Mono, Cascadia Mono hoặc Consolas, `monospace` của desktop; ở đây là DejaVu Sans Mono). Tên font là danh sách giống `font-family` của CSS, nên code chỉ rơi về các font monospace khác. View không tự đặt màu hay kích thước nào; panel tối là cùng code đó với `Theme.dark()`. Font là một phần của theme: `Theme.light().withFonts(Fonts.auvyx())` dùng các font Auvyx đóng gói sẵn Recursive, Cascadia Code và Bricolage Grotesque ([ví dụ](docs/images/agent-panel-auvyx-fonts.png)). Chữ đặt trên baseline kiểu CSS (half-leading), nên nhãn nằm giữa nút như trong trình duyệt.

```java
record Model(int count) {}
sealed interface Msg permits Inc, Dec {}
record Inc() implements Msg {}
record Dec() implements Msg {}

static Next<Model, Msg> update(Model m, Msg msg) {
    return switch (msg) {
        case Inc _ -> Next.of(new Model(m.count() + 1));
        case Dec _ -> Next.of(new Model(m.count() - 1));
    };
}

static Node<Msg> view(Model m, Ui<Msg> ui) {
    return ui.column(
        ui.text("Count: " + m.count()).fontSize(24),
        ui.row(ui.button("-", new Dec()), ui.button("+", new Inc())).gap(8)
    ).gap(8).padding(16);
}

static final Program<Model, Msg> COUNTER = Program.of(new Model(0), Counter::view, Counter::update);
```

## Chạy thử không cần cửa sổ

```java
var app = Headless.start(COUNTER, Size.of(400, 300));
app.press("+").frame();
System.out.print(app.dump());
```
```
column [0,0 400x300] padding=16 gap=8
  text "Count: 1" [16,16 368x30] size=24
  row [16,54 368x17.5] gap=8
    row [16,54 7x17.5] onPress=Dec[]
      text "-" [16,54 7x17.5]
    row [31,54 7x17.5] onPress=Inc[]
      text "+" [31,54 7x17.5]
```

Build: `JAVA_HOME=/opt/jdk-25 mvn -q verify` (JDK 25, Maven 3.9).

## Chạy trong cửa sổ

```java
try (var text = SkiaText.inter()) {
    Desktop.run(COUNTER, WindowOptions.of("Counter", Size.of(400, 300)), text);
}
```

<p align="center"><img src="docs/images/desktop-agents-dark.png" alt="Agent panel trong cửa sổ thật sau khi bấm search-latency và Stop" width="70%"> <img src="docs/images/desktop-counter.png" alt="Counter trong cửa sổ thật sau bốn lần bấm" width="28%"></p>

Ảnh chụp cửa sổ thật (JWM, Skia trên OpenGL, chạy dưới Xvfb) sau những cú click thật: worktree được chọn rồi dừng, counter bằng 2 sau ba lần "More" và một lần "Less". Nhấn một nút, kéo sang nút khác rồi nhả thì không có gì xảy ra, giống mọi app desktop. Host cửa sổ chạy cùng vòng lặp và cùng state machine con trỏ với host headless, và chỉ vẽ khi có gì thay đổi.

## Bàn phím và focus

```java
ui.column(
    ui.input(model.draft(), "Ask something…", Draft::new).autofocus(true),
    ui.button("Send", new Send())
).onKey("enter", new Send()).onKey("mod-k", new OpenSearch());   // mod: ⌘ trên macOS, Ctrl ở nơi khác
```

<p align="center"><img src="docs/images/agent-panel-typing.png" alt="Ô soạn tin đang focus, có một từ được chọn" width="49%"> <img src="docs/images/desktop-typing.png" alt="Cửa sổ thật sau khi gõ tin nhắn và nhấn Enter; agent đã trả lời" width="49%"></p>

Ô soạn tin có focus ngay khi cửa sổ mở; Enter để gửi, và câu trả lời của agent đến sau một lát từ một command chạy nền. Ô nhập là controlled (giá trị nằm trong model), còn runtime giữ con trỏ soạn thảo, vùng chọn và chuỗi đang gõ của bộ gõ, nên Telex tiếng Việt và các bộ gõ IME khác đều chạy. Phím soạn thảo theo từng nền tảng: ⌥← và ⌥⌫ theo từ, ⌘← và ⌘⌫ tới đầu hoặc cuối dòng, ⌘A ⌘C ⌘X ⌘V trên macOS, phím Ctrl tương ứng ở nơi khác. Tab và Shift+Tab đi qua mọi ô nhập và nút, với vòng focus kiểu Auvyx. Phím tắt đi lên từ node đang focus tới root, binding sâu nhất thắng. Cùng script đó chạy được ở headless:

```java
var app = Headless.start(program, Size.of(1200, 780), text, Platform.MAC);
app.type("Run the auth suite").key("alt-shift-left").key("mod-x").key("enter").settle();
```

Ảnh bên trái do `Gallery` render. Ảnh bên phải là cửa sổ thật dưới Xvfb sau `xdotool type` và phím Return.

## Cuộn

```java
ui.column(ui.each(lines, Line::id, this::line)).grow(1).scrollY(ScrollAnchor.END)   // một khung chat
```

<p align="center"><img src="docs/images/agent-panel-sent.png" alt="Khung chat bị tràn, cuộn tới dòng mới nhất, có thanh cuộn mảnh" width="70%"></p>

Cột có `scrollY` sẽ cuộn khi nội dung cao hơn nó (cho nó `grow` hoặc chiều cao cố định). Độ cuộn thuộc về runtime, nên cuộn không bao giờ chạy lại `view`. Bánh xe chuột hay trackpad cuộn box trong cùng nằm dưới con trỏ; ↑ ↓ Page Up, Page Down, Home và End cũng cuộn khi không có ô nhập hay phím tắt nào nhận chúng; Tab cuộn để thứ nó focus hiện ra. `ScrollAnchor.END` làm khung chat mở ở dòng mới nhất và bám theo dòng mới khi bạn đang ở cuối; khi bạn cuộn lên để đọc lại, dòng mới không kéo màn hình đi. Ở headless: `app.scroll(x, y, dy)`, và tree dump in ra `scroll /2/2 118.89/118.89`.

## Chuyển động

```java
k.button("Send", new Send())                      // nút của kit đổi màu mượt khi rê chuột:
// .hover(Style.empty().background(primary.withAlpha(0.9))).transition(Kit.COLORS)
new Track(0, 100, 0, now, Spring.smooth()).value(now + 0.1)   // lotus.motion: chính xác ở mọi thời điểm
```

`lotus.motion` chứa lò xo giải tích: `Spring(duration, bounce)` (theo cách gọi của SwiftUI) và `Track`, cho vị trí và vận tốc chính xác ở mọi thời điểm và giữ nguyên cả hai khi đổi đích, nên đổi ý giữa chừng không bao giờ bị giật. View chỉ khai báo đích. Runtime animate style hover và đổi màu của box có `transition(spring)` (trong OKLab, nên chuyển màu trông đều), cuộn mượt khi dùng phím, Tab và khi chat bám theo dòng mới (bánh xe và trackpad vẫn cuộn trực tiếp), cho con trỏ soạn thảo nhấp nháy, và trên macOS làm thanh cuộn mờ dần sau khi cuộn. Không có gì animate ở lần xuất hiện đầu; `-Dlotus.reduceMotion=true` tắt chuyển động. Cửa sổ chỉ vẽ khi có gì đang chuyển động, rồi ngủ tới lần nhấp nháy kế tiếp. Ở headless, thời gian là ảo: `app.hover(x, y).advance(Duration.ofMillis(100))`, `app.idle()`.

## Lotuspad

<p align="center"><img src="docs/images/lotuspad-agent.png" alt="Chế độ Agent của Lotuspad: tab phiên, cuộc hội thoại, và số liệu của phiên ở bên phải" width="49%"> <img src="docs/images/lotuspad-agent-diff.png" alt="Chế độ Editor với cuộc hội thoại bên cạnh code, giao diện tối" width="49%"></p>

<p align="center"><img src="docs/images/lotuspad.png" alt="Lotuspad với thanh tiêu đề tự vẽ gồm các nút và tab dạng viên thuốc, file Java có tô màu cú pháp và đường kẻ thụt lề" width="49%"> <img src="docs/images/lotuspad-dark.png" alt="Lotuspad dùng theme Monokai nhập từ VS Code" width="49%"></p>

Một harness cho coding agent kèm trình soạn thảo kiểu Notepad++, viết bằng lotus-ui ([`lotus-pad`](lotus-pad/src/main/java/lotus/pad)). Chế độ Agent chạy một coding agent trên thư mục đang mở, dựng trên `ReActAgent` của [AgentScope Java](https://github.com/agentscope-ai/agentscope-java) (module [`lotus-agent`](lotus-agent)): bạn viết yêu cầu, agent đọc, tìm, sửa file và chạy lệnh trong đó, và mỗi lời gọi tool hiện thành một thẻ. Khi được đưa một đường link, nó đọc trang bằng `web_fetch` (chỉ http và https; HTML trả về thành văn bản dễ đọc, JSON, XML và văn bản thường giữ nguyên, loại khác bị từ chối; một yêu cầu GET, không cookie, không đăng nhập, tự công cụ theo chuyển hướng, tối đa 5 lần, chỉ trong cùng máy chủ và cổng đã được duyệt hoặc từ http lên https của chính máy chủ đó và không bao giờ tới địa chỉ cục bộ hay riêng tư: chuyển hướng sang máy chủ khác chỉ được báo lại cho agent, nó phải tải bằng một lời gọi riêng để bạn duyệt, đọc tối đa 2 MB, một giới hạn thời gian cho cả lời gọi, trả về 20.000 ký tự trừ khi nó xin nhiều hơn, tối đa 100.000). Trước khi sửa file, chạy lệnh hay tải trang nó dừng ở một thẻ xin duyệt có xem trước (diff của bản sửa, dòng lệnh, toàn bộ địa chỉ) với Allow và Deny; chế độ (Ask, Edits, Plan, Auto) quy định việc nó được tự làm, và Stop (⌘.) dừng lượt chạy. Tải trang gửi địa chỉ ra khỏi máy, nên chỉ chạy không cần hỏi ở chế độ Auto: chế độ Edits và danh sách lệnh được phép không áp dụng cho nó, còn chế độ Plan thì từ chối. Các phiên mở thành tab trên thanh tiêu đề; nút đồng hồ bên cạnh liệt kê mọi phiên, mới nhất trước, kèm dự án của nó, và mở lại phiên đã đóng tab. Panel bên (⌘B) chứa các dự án: mọi thư mục đã mở, được nhớ qua các lần mở app, mỗi cái kèm branch git của nó, và các worktree khác của một repository nằm bên dưới (lấy từ `git worktree list`); thư mục không có git thì hiện như thư mục thường. Nhấp vào một dự án hay một worktree thì editor và các phiên mới làm việc ở đó, còn phiên đã chạy thì vẫn làm việc trong thư mục của nó; menu chuột phải cho hiện nó trong Finder, mở terminal ở đó, chép đường dẫn hoặc bỏ nó khỏi danh sách. Bên dưới các dự án là những file phiên hiện tại đã đổi, kèm `+n −m`; file đã đổi mở thành diff trong một dialog, file agent đụng tới cũng mở ở đó, và Open in Editor đưa nó vào một tab. Dán API key của Anthropic vào thẻ hiện ra lần đầu (lưu ở `~/.lotuspad/agent.properties`), hoặc đặt `ANTHROPIC_API_KEY`, hoặc nhấn Sign in with Anthropic để dùng tài khoản Anthropic Console thay cho key: nó chạy công cụ dòng lệnh [`ant`](https://github.com/anthropics/anthropic-cli) của Anthropic (`brew install anthropics/tap/ant`), lệnh `ant auth login` mở trình duyệt, rồi mỗi lần gọi model lấy một token ngắn hạn từ `ant auth print-credentials`; chi phí tính vào mức dùng API của tài khoản đó, không phải gói đăng ký Claude. Hoặc nhấn Use Codex with ChatGPT để chạy agent trên công cụ dòng lệnh [Codex](https://github.com/openai/codex) của OpenAI (`npm install -g @openai/codex`): Codex tự đăng nhập bằng gói ChatGPT của bạn (`codex login` mở trình duyệt), nên Lotuspad không bao giờ giữ thông tin đăng nhập của tài khoản đó, và mỗi yêu cầu chạy `codex exec --json` trong thư mục, nối tiếp thread của phiên, với tin nhắn, lệnh và thay đổi file (dạng diff) hiện trong cuộc hội thoại. Ở chế độ này Codex không dừng lại để hỏi: Ask và Plan chỉ đọc, Edits được sửa thư mục, Auto được dùng cả mạng. Nhà cung cấp khác thì sửa trong file đó.

<p align="center"><img src="docs/images/lotuspad-lsp.png" alt="Lotuspad gợi ý code Python bằng pyright: lỗi được gạch chân và đếm trên thanh trạng thái" width="70%"></p>

<p align="center"><img src="docs/images/lotuspad-settings.png" alt="Settings của Lotuspad: mục Agent với các lệnh được chạy không cần hỏi" width="70%"></p>

Phía trên cuộc hội thoại có một dòng tiêu đề ghi thư mục và phiên, kèm lượng context đã dùng. Panel bên phải (⌥⌘B, hoặc nút ở cuối thanh tiêu đề) cho xem phiên dưới dạng số liệu (model và effort, giới hạn và mức dùng context, token đầu ra, số tin nhắn, số lần gọi tool, số file đã đổi) hoặc các thay đổi của nó ở chế độ Agent, và hiện cuộc hội thoại cùng ô chat bên cạnh code ở chế độ Editor; kéo cạnh của nó để đổi độ rộng, kéo quá nhỏ so với độ rộng tối thiểu thì nó đóng lại (kéo ngược ra trong cùng lần kéo thì mở lại). Lỗi hay việc đã xong hiện thành thông báo ở góc cửa sổ, có nút khi cần làm gì đó ("Set up a model first" mở Settings); thông tin và thành công tự ẩn sau bốn giây, cảnh báo sau tám giây, lỗi ở lại cho tới khi đóng. Settings > Appearance còn chọn font của workbench (của hệ thống hoặc Auvyx) và cỡ chữ. Cửa sổ là một lớp vỏ màu xám chứa thanh tiêu đề và sidebar, còn nội dung nằm trong một panel bo góc bên trong; kéo đường ranh giữa chúng để đổi độ rộng sidebar (độ rộng được ghi nhớ); kéo quá nhỏ thì sidebar cũng đóng lại. Ô chat làm giống của Claude: yêu cầu viết được nhiều dòng (Enter để gửi, Shift+Enter để xuống dòng, danh sách `- ` hoặc `1. ` tự tiếp tục, và hiện thành dấu chấm đầu dòng trong cuộc hội thoại), bên dưới là "+" (thêm file hoặc thư mục, chèn vào dạng `@đường-dẫn`), chế độ kèm mô tả việc mỗi chế độ cho phép, model (Opus, Sonnet hoặc Haiku 5.5) và mức effort (Low, Medium, High hoặc Extra high: `output_config.effort` của Claude với adaptive thinking, hoặc reasoning effort của OpenAI), một vòng tròn cho biết context window đã đầy bao nhiêu (nhấp vào để xem số liệu), và nút gửi hoặc dừng. Settings (⌘, hoặc nút bánh răng) có bốn mục: Model (nhà cung cấp: Anthropic hoặc dịch vụ tương thích OpenAI, API key hiển thị dạng che, tên model, địa chỉ), Agent (chế độ cho phiên mới; các lệnh chạy không cần hỏi như `mvn test` hay `git *`, lệnh nối nhau chỉ chạy khi mọi phần đều có trong danh sách; đọc hướng dẫn (`~/.lotuspad/AGENTS.md` của bạn, rồi `AGENTS.md` của thư mục, hoặc `CLAUDE.md` của nó nếu không có); số bước cho mỗi yêu cầu), Appearance (System, Light hoặc Dark đổi ngay; cỡ chữ code; màu cú pháp) và Editor (kiểu thụt lề cho file mới, số dòng, đường kẻ thụt lề, tự đóng ngoặc và dấu nháy). Lưu trong `~/.lotuspad/settings.properties`. Nghiên cứu và thiết kế: [docs/research/agent-harness.vi.md](docs/research/agent-harness.vi.md).

Chế độ Editor (⇧⌘E; ⇧⌘A để quay lại) là trình soạn thảo. Trên macOS nó tự vẽ thanh tiêu đề như Safari và app Claude: các nút cửa sổ, rồi nút panel thư mục, mở nhanh và mở thư mục, các tab dạng viên thuốc và nút + tạo file mới; kéo phần trống để di chuyển cửa sổ. Có menu bar thật (File, Edit, Find, View, Window), icon Lucide cho thư mục và từng loại file, và khi mở app thì mở lại thư mục lần trước mà không hỏi (⌘O để mở thư mục khác bằng hộp chọn thư mục của hệ thống). Có panel thư mục theo dõi ổ đĩa (file mới, file bị xóa và file bị sửa tự hiện ra, file đang mở mà chưa có thay đổi chưa lưu thì tự tải lại), tab (nhấp một lần vào file thì mở trong tab xem trước chữ nghiêng, lần nhấp sau dùng lại tab đó; nhấp đúp vào file hoặc tab, hoặc sửa file, thì giữ tab lại), menu khi nhấp chuột phải (trên file hoặc thư mục: mở, hỏi agent về nó, hiện trong Finder, chép đường dẫn, tạo file mới, chuyển vào Thùng rác; trên tab: đóng các tab khác, đóng các tab bên phải, giữ tab; trên văn bản: cắt, chép, dán; trên phiên: xóa), ⌘P mở file bằng vài chữ cái trong tên, ⇧⌘P (Ctrl+Shift+P ở nơi khác) mở command palette ở cả hai view (gõ để lọc mọi lệnh đang chạy được theo tiêu đề hoặc nhóm, nên `find reg` ra Find: Regular Expression; mỗi dòng hiện phím theo cách nền tảng viết; ↑ ↓ chọn, Enter hoặc một cú click chạy lệnh như phím của nó, Escape đóng; khi chưa gõ gì thì các lệnh vừa chạy đứng trước), ⌘F tìm và thay thế với mọi kết quả được tô sáng, ⌘S lưu (⇧⌘S lưu thành; file giữ nguyên kiểu xuống dòng CRLF), ⌘N, ⌘W (nhấn hai lần để bỏ thay đổi chưa lưu), ⌘1–9 và ⌃Tab chuyển tab, ⌘B ẩn hiện panel, và thanh trạng thái có dòng, cột, vùng chọn, ngôn ngữ, mã hóa và kiểu xuống dòng. Ảnh cũng mở trong tab: PNG, JPEG, GIF (frame đầu), WebP hay BMP, nhận ra bằng các byte đầu chứ không bằng tên (SVG là văn bản và mở như văn bản), thu nhỏ vừa tab khi lớn hơn và giữ kích thước thật khi nhỏ hơn, trên nền xám để thấy phần trong suốt, với kích thước pixel, định dạng và dung lượng trên đĩa ở thanh trạng thái; ảnh tự tải lại khi file đổi, và các lệnh cho văn bản (lưu, tìm, đi tới dòng, định dạng) không đụng tới nó. Ảnh quá 64 MB hoặc 50 triệu pixel, văn bản quá 16 MB, và file không thuộc loại nào (file nén, font, PDF) mở một tab nói rõ Lotuspad không hiển thị được và có hai nút Open with Default App và Reveal in Finder; chỉ file không đọc được mới báo lỗi. Phần văn bản là `ui.editor`: chỉ vẽ các dòng đang thấy, có số dòng, undo (⌘Z, ⇧⌘Z), Tab và ⇧Tab trên các dòng được chọn, và các phím di chuyển con trỏ kiểu macOS. Thụt lề: mỗi file mở ra với đơn vị nó đang dùng (tab, hoặc 2, 4, 8 dấu cách, đọc từ các dòng của nó; file mới dùng 4 dấu cách), hiện trên thanh trạng thái, nhấp vào để đổi; Enter giữ thụt lề và thêm một mức sau `{`, `(` hoặc `[` (và `:` trong Python, YAML), Enter giữa `{}` đưa `}` xuống dòng riêng, gõ dấu đóng trên dòng trống thì lùi một mức, Backspace trong phần thụt lề bằng dấu cách xóa cả một mức, và có đường kẻ đánh dấu từng mức, nối qua cả dòng trống. Dấu ngoặc và dấu nháy tự đóng khi gõ: `(`, `[`, `{` và các dấu nháy của ngôn ngữ file thêm dấu đóng khi ký tự sau là dấu cách, cuối dòng hoặc một dấu đóng (dấu nháy còn cần ký tự trước nó không phải chữ hay số, nên dấu nháy đơn trong văn xuôi vẫn nguyên), gõ dấu đóng thì nhảy qua nó, gõ dấu mở khi đang chọn thì bao vùng chọn lại, và Backspace giữa một cặp rỗng xóa cả hai; Settings > Editor tắt được. Khi con trỏ chạm một dấu ngoặc (ngay sau nó, hoặc không thì ngay trước nó), dấu đó và dấu cặp của nó được tô nền, và ⌃M trên macOS (Ctrl+Shift+\ trên Windows và Linux) đưa con trỏ tới dấu cặp; nó đếm các dấu ngoặc cùng loại và nhìn tối đa 100.000 ký tự mỗi phía, không biết chuỗi hay chú thích. ⌘/ (Ctrl+/) chú thích các dòng đang chọn, hoặc bỏ chú thích khi tất cả đã có: `//` cho Java, Kotlin, Scala, JavaScript, TypeScript, C, C++, Rust, Go và Swift, `#` cho Python, shell, YAML, TOML và các định dạng cấu hình, và một cặp bao quanh các dòng cho CSS (`/* */`), HTML, XML và Markdown (`<!-- -->`); JSON và văn bản thuần không có chú thích nên phím này không làm gì ở đó. Dòng trống để nguyên, các dấu thẳng hàng ở mức thụt nhỏ nhất, và một lần undo là hoàn lại. Tô màu cú pháp cho Java, Kotlin, Scala, JavaScript, TypeScript, C, C++, Rust, Go, Swift, CSS, Python, shell, YAML, TOML, JSON, Markdown và XML/HTML, gọi tên bằng scope của TextMate và tô theo một syntax theme: mặc định là theme Auvyx dựng từ token của theme nên chạy được cả hai theme, hoặc bất kỳ `.tmTheme` của TextMate hay theme `.json` của VS Code (mở file theme rồi nhấn ⇧⌘T, hoặc chạy với `--syntax file`), với màu, chữ đậm, chữ nghiêng và nền editor của nó; nhấp đúp chọn một từ, nhấp ba lần chọn một dòng; thay thế có thể undo; ⌘Q và nút đóng cửa sổ hỏi trước khi mất file chưa lưu. Phần hiểu code đến từ các language server đã cài trên máy Mac, qua Language Server Protocol ([LSP4J](https://github.com/eclipse-lsp4j/lsp4j)): pyright (hoặc basedpyright, pylsp) cho Python, typescript-language-server cho JavaScript và TypeScript, jdtls cho Java, rust-analyzer, gopls, clangd cho C, C++ và Objective-C, kotlin-language-server, sourcekit-lsp, metals, và các server trong vscode-langservers-extracted cho CSS, HTML và JSON; chúng được tìm trên `PATH` của login shell và khởi động khi một file thuộc ngôn ngữ của chúng được mở. Lỗi được gạch chân (đỏ là lỗi, vàng là cảnh báo) và đếm trên thanh trạng thái, nhấp vào để xem danh sách (⇧⌘M); gợi ý hoàn thành hiện ra khi gõ tên hoặc dấu `.` (⌃Space để gọi), chọn bằng ↑↓ và Enter hoặc Tab; để chuột yên trên một tên thì hiện chữ ký, tài liệu và lỗi của nó; F12 nhảy tới định nghĩa, kể cả ở file khác; ⇧F12 liệt kê các chỗ tham chiếu, kèm dòng code của từng chỗ; ⌘F12 tới chỗ triển khai và ⌥F12 tới định nghĩa kiểu; giữ ⌘ (Ctrl trên Windows và Linux) rồi nhấp vào một tên cũng tới định nghĩa của nó, và trong lúc giữ phím tên đó được gạch chân, con trỏ chuột thành bàn tay (⌃-nhấp trên macOS vẫn là menu ngữ cảnh); ⇧⌘O liệt kê các ký hiệu của file theo dàn ý của server (gõ để lọc và xếp hạng, ↑↓ để chọn, Enter hoặc nhấp để nhảy tới đó và ⌃- để quay lại); ⌘T tìm ký hiệu trong cả dự án: server so khớp chữ đã gõ, chỉ được hỏi khi người dùng ngừng gõ, và mỗi dòng cho thấy file của nó; ⇧⌘Space hiện chữ ký của lời gọi đang chứa con trỏ; các chỗ khác dùng cùng ký hiệu dưới con trỏ được tô nhạt (khi panel Find mở, dấu của Find thay thế chúng); ⌃- quay lại chỗ vừa ở và ⌃⇧- đi tới lại; ⇧⌥F định dạng file; ⇧F6 (hoặc Rename Symbol… trong menu chuột phải) đổi tên ký hiệu dưới con trỏ: một thanh phía trên editor giữ tên hiện tại, lấy từ phép kiểm tra của chính server nếu có (server có thể báo chỗ đó không đổi tên được), nếu không thì lấy từ chữ dưới con trỏ; Enter hỏi server, và các chỉnh sửa của nó thay đổi mọi file liên quan: file đang mở trong tab đổi trong bộ nhớ (thành đã sửa, chưa lưu; undo một bước) còn các file khác được ghi vào ổ đĩa mà không đổi gì ngoài các chỗ được sửa (kiểu xuống dòng, kể cả khi lẫn lộn, và dấu thứ tự byte được giữ nguyên; file không phải UTF-8 thì bị nêu tên và để nguyên; tài liệu đang mở nhận xuống dòng LF trong phần server chèn vào), và các server được báo những file nào đã được ghi, kèm một thông báo đếm số chỗ và số file (chỉnh sửa tạo, đổi tên hoặc xóa file, hoặc tự chồng lên nhau, bị từ chối toàn bộ; câu trả lời cho văn bản đã đổi trong lúc chờ bị bỏ); ⌥Enter (hoặc Quick Fix… trong menu chuột phải) hỏi server nó đề nghị gì tại con trỏ hoặc trên vùng chọn, kèm các lỗi ở đó, và liệt kê câu trả lời tại con trỏ, quick fix lên đầu, chọn bằng ↑↓ rồi Enter, Tab hoặc nhấp: chỉnh sửa của một action được áp dụng như khi đổi tên, action mà server liệt kê không kèm chỉnh sửa thì được hỏi thêm trước, và lệnh của nó (nếu có) được gửi cho server sau chỉnh sửa (server cũng có thể yêu cầu editor chỉnh sửa trong lúc chạy một lệnh: chúng được áp dụng theo cùng cách, trừ khi dành cho phiên bản của tài liệu cũ hơn phiên bản server được gửi lần cuối, khi đó bị từ chối; lệnh mà server chưa từng liệt kê thì không được gửi). Minimap ở bên phải editor cho thấy cả file thu nhỏ, đánh dấu phần đang hiện trên màn hình, và cuộn khi nhấp (băng được căn giữa tại điểm nhấp) hoặc kéo (băng đi theo con trỏ, kể cả khi con trỏ ra ngoài dải, cho tới khi nhả chuột). Git hiện bên cạnh văn bản: một thanh mỏng ở lề số dòng trên mỗi dòng khác với phiên bản của file trong HEAD (xanh lá cho dòng thêm, xanh dương cho dòng sửa, một dấu đỏ nhỏ nơi dòng bị xóa), thanh đi theo việc gõ ngay lập tức và được làm chính xác khi ngừng gõ, trong chính tiến trình này, không hỏi lại git; file git chưa biết hiện mọi dòng là dòng thêm, còn file ngoài kho, file nhị phân hay rất lớn thì không hiện gì và không báo lỗi. Ở panel thư mục, tên được tô theo trạng thái của kho chứa thư mục đang mở (sửa, thêm hoặc chưa theo dõi, xung đột, xóa, bị bỏ qua thì mờ), thư mục theo những gì thay đổi bên trong; mỗi kho một lệnh `git status`, không bao giờ mỗi file một lệnh, tối đa một lệnh cùng lúc, đọc lại khi thư mục đổi, sau khi lưu và khi thư mục của chính git đổi (commit, checkout hay stage). Git là dòng lệnh, tìm theo cách tìm language server, từ `PATH` của login shell. Các thanh là `editor.gutterMarks(...)`, một tính năng chung của node editor (cũng có vạch nhỏ trong minimap). Chạy bằng `lotus.pad.Lotuspad [thư mục] [--dark] [--syntax theme]` (xem CLAUDE.md), hoặc build `Lotuspad.app` cho macOS, kèm Java runtime và icon riêng, bằng `lotus-pad/packaging/macos/build-app.sh arm64` (hoặc `x64`). Chưa có: tự xuống dòng, hộp thoại mở và lưu file native.

Tô màu là `editor.highlight(highlighter)`: một `Highlighter` tô từng dòng một, bắt đầu từ trạng thái của dòng đó (đang trong comment khối, text block...). Runtime nhớ trạng thái đầu mỗi dòng và sau mỗi lần sửa chỉ tô lại từ dòng thay đổi tới cuối màn hình; một property test kiểm tra kết quả này luôn bằng việc tô cả file từ đầu. Màu đến từ `SyntaxTheme` trong `lotus.kit`: `SyntaxTheme.parse(file)` đọc property list `.tmTheme` và JSON của VS Code (cho phép comment và dấu phẩy thừa), còn `style(root, scope)` khớp selector như TextMate (tiền tố theo từng phần có dấu chấm, ngữ cảnh `source.python string`, loại trừ `a - b`, mỗi thuộc tính lấy từ luật cụ thể nhất, hòa thì luật sau thắng). Property test ghi theme ngẫu nhiên ra cả hai định dạng rồi đọc lại phải y nguyên.

Icon là `ui.icon(Icons.FOLDER)`: một `Node.Graphic` chứa icon nét dạng vector (`lotus.api.Icon`, các path SVG vẽ nét với đầu tròn), kích thước và màu theo style; `lotus.kit.Icons` có một bộ lấy từ Lucide, bộ icon mà component Auvyx và shadcn/ui dùng (ISC, xem `lotus-kit/NOTICE`). Ảnh là `ui.picture(image)`: một `Node.Picture` hiển thị một `lotus.api.Image` (byte của một file PNG, JPEG, GIF, WebP hay BMP, mà `Image.of` đọc định dạng và kích thước từ header, không cần giải mã), có kích thước như `<img>` của CSS (số pixel của nó, thu nhỏ cho vừa chiều rộng được cho; đặt một cạnh thì cạnh kia giữ tỉ lệ) và được vẽ trong hộp, ở giữa, to nhất có thể hoặc (`fit(SCALE_DOWN)`) không to hơn kích thước thật; renderer giải mã một lần và giải phóng khi chương trình bỏ ảnh (xem `docs/research/pictures.vi.md`). Box nhận nhấp đúp (`onDoublePress`), menu khi nhấp chuột phải hoặc Control-nhấp (`onContextMenu`, nhận một `Anchor`: điểm được nhấp và kích thước cửa sổ) và lần nhấn gõ một tổ hợp phím cho ô đang focus (`pressKeys("mod-c")`, cho Cắt, Chép, Dán của menu); `Kit.contextMenu(anchor, close, entries)` vẽ menu từ dữ liệu `MenuEntry`, mở về phía ngược lại khi gần mép cửa sổ. Box bo góc có thể cắt các con theo hình của nó (`clip()`), và viền được vẽ đè lên các con, nên dialog giữ được góc bo. Editor có thể là ô chat: `onSubmit(msg)` gửi khi nhấn Enter (Shift+Enter xuống dòng) và `lists(true)` tiếp tục các mục `- ` và `1. `. Một cửa sổ có thể để chương trình tự vẽ thanh tiêu đề (`WindowOptions.titlebar(DRAWN)`): trên macOS nội dung trải tới mép trên, dưới các nút cửa sổ, và một box gắn `dragWindow()` kéo được cửa sổ ở phần trống và phóng to khi nhấp đúp. `WindowOptions.menus(...)` điền menu bar của macOS; mỗi `Menu.item(label, keystroke)` bấm phím tắt của nó, nên làm đúng việc phím tắt làm và hiện phím tắt đó. Cả hai nói chuyện với AppKit qua Foreign Function API của Java.

Chữ được vẽ không hinting, ở vị trí lẻ pixel, như macOS vẽ: glyph giữ đúng hình đã thiết kế thay vì bị nắn theo lưới pixel. Bộ máy đoạn văn của Skia luôn hinting, nên `SkiaText` vẫn dùng nó để ngắt dòng và đo, rồi shape lại từng dòng bằng font không hinting và vẽ các dãy glyph; một test kiểm tra rằng khi bật đúng hinting của đoạn văn, cách vẽ này cho ra đúng từng pixel của đoạn văn (font dự phòng, giãn chữ, đoạn đậm và nghiêng, dòng xuống hàng, dấu "…").

## Trạng thái

Đã có và đã test: `lotus.api` (các kiểu giá trị), `lotus.core` (layout flexbox có kích thước cố định và grow, hit-test, xuất cây, host headless) và `lotus.render` (đoạn văn Skia có xuống dòng, cắt kèm dấu "…", khoảng cách dòng, giãn chữ; nền bo góc, viền và đổ bóng mềm; font đóng gói; chụp PNG) và `lotus.kit` (design system Auvyx: token, thang chữ, font, component); `lotus.desktop` mở cửa sổ thật có chuột, bàn phím, focus, ô nhập, bộ gõ IME, clipboard và cuộn; `lotus.examples` chứa các app mẫu. Hàng co các con như `flex-shrink` của CSS. `lotus.motion` (lò xo) điều khiển hover, transition, cuộn mượt và con trỏ soạn thảo. `ui.editor` là editor nhiều dòng, và [Lotuspad](#lotuspad) là một app hoàn chỉnh dựng trên nó. Tiếp theo: phiên còn lại sau khi khởi động lại, diff theo key, animation cho layout. Repo cũng chứa bộ quy tắc thiết kế trong [`.claude/skills/`](.claude/skills/), rút từ *Effective Java* (bản 3) và *Functional Programming in Scala*. Mỗi skill có `SKILL.md` tiếng Anh cho agent và `SKILL.vi.md` tiếng Việt để đọc (bảng dưới dẫn tới bản tiếng Việt):

| Skill | Nội dung |
|---|---|
| [`paradigm-choice`](.claude/skills/paradigm-choice/SKILL.vi.md) | Khi nào OOP, khi nào FP |
| [`ui-architecture`](.claude/skills/ui-architecture/SKILL.vi.md) | View, key, hiệu ứng, state machine, animation, frame, headless (học từ GPUI và Rune) |
| [`java-api-design`](.claude/skills/java-api-design/SKILL.vi.md) | Thiết kế class và API công khai |
| [`java-types-generics`](.claude/skills/java-types-generics/SKILL.vi.md) | Generics, enum, sealed hierarchy |
| [`java-errors-concurrency`](.claude/skills/java-errors-concurrency/SKILL.vi.md) | Lỗi, đa luồng, lưu dữ liệu |
| [`fp-in-java`](.claude/skills/fp-in-java/SKILL.vi.md) | Hàm thuần, ADT, Result, Cmd |
| [`fp-algebraic-design`](.claude/skills/fp-algebraic-design/SKILL.vi.md) | Combinator, luật, monoid, property test |
