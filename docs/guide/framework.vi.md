# Framework Lotus: một vòng tham quan

> Bản gốc dành cho agent: [framework.md](framework.md). Quay lại [README](../../README.vi.md).

![Agent panel theo theme sáng của Auvyx, render không cần cửa sổ](../images/agent-panel.png)

<p align="center"><img src="../images/agent-panel-dark.png" alt="Cùng panel đó theo theme tối của Auvyx" width="49%"> <img src="../images/counter.png" alt="Thẻ counter" width="49%"></p>

[`Gallery`](../../lotus-examples/src/main/java/lotus/examples/Gallery.java) render không cần cửa sổ (Skia chạy trên CPU, tỉ lệ 2x) theo **design system Auvyx** (`lotus.kit`): token mặc định của bộ component Auvyx, cả sáng lẫn tối, dùng font của chính hệ điều hành: San Francisco trên macOS, Segoe UI trên Windows, font của desktop trên Linux (ảnh này chụp trong container Linux nên là Inter), còn code dùng font monospace của từng nền tảng (SF Mono, Cascadia Mono hoặc Consolas, `monospace` của desktop; ở đây là DejaVu Sans Mono). Tên font là danh sách giống `font-family` của CSS, nên code chỉ rơi về các font monospace khác. View không tự đặt màu hay kích thước nào; panel tối là cùng code đó với `Theme.dark()`. Font là một phần của theme: `Theme.light().withFonts(Fonts.auvyx())` dùng các font Auvyx đóng gói sẵn Recursive, Cascadia Code và Bricolage Grotesque ([ví dụ](../images/agent-panel-auvyx-fonts.png)). Chữ đặt trên baseline kiểu CSS (half-leading), nên nhãn nằm giữa nút như trong trình duyệt.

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

<p align="center"><img src="../images/desktop-agents-dark.png" alt="Agent panel trong cửa sổ thật sau khi bấm search-latency và Stop" width="70%"> <img src="../images/desktop-counter.png" alt="Counter trong cửa sổ thật sau bốn lần bấm" width="28%"></p>

Ảnh chụp cửa sổ thật (JWM, Skia trên OpenGL, chạy dưới Xvfb) sau những cú click thật: worktree được chọn rồi dừng, counter bằng 2 sau ba lần "More" và một lần "Less". Nhấn một nút, kéo sang nút khác rồi nhả thì không có gì xảy ra, giống mọi app desktop. Host cửa sổ chạy cùng vòng lặp và cùng state machine con trỏ với host headless, và chỉ vẽ khi có gì thay đổi.

## Bàn phím và focus

```java
ui.column(
    ui.input(model.draft(), "Ask something…", Draft::new).autofocus(true),
    ui.button("Send", new Send())
).onKey("enter", new Send()).onKey("mod-k", new OpenSearch());   // mod: ⌘ trên macOS, Ctrl ở nơi khác
```

<p align="center"><img src="../images/agent-panel-typing.png" alt="Ô soạn tin đang focus, có một từ được chọn" width="49%"> <img src="../images/desktop-typing.png" alt="Cửa sổ thật sau khi gõ tin nhắn và nhấn Enter; agent đã trả lời" width="49%"></p>

Ô soạn tin có focus ngay khi cửa sổ mở; Enter để gửi, và câu trả lời của agent đến sau một lát từ một command chạy nền. Ô nhập là controlled (giá trị nằm trong model), còn runtime giữ con trỏ soạn thảo, vùng chọn và chuỗi đang gõ của bộ gõ, nên Telex tiếng Việt và các bộ gõ IME khác đều chạy. Phím soạn thảo theo từng nền tảng: ⌥← và ⌥⌫ theo từ, ⌘← và ⌘⌫ tới đầu hoặc cuối dòng, ⌘A ⌘C ⌘X ⌘V trên macOS, phím Ctrl tương ứng ở nơi khác. Tab và Shift+Tab đi qua mọi ô nhập và nút, với vòng focus kiểu Auvyx. Phím tắt đi lên từ node đang focus tới root, binding sâu nhất thắng. Một binding có thể là chuỗi nét (`.onKey("mod-k mod-s", msg)`): runtime chờ phần còn lại (Escape huỷ, một giây im lặng thì chạy binding chỉ gồm nét đầu), và `.onChord(strokes -> msg)` báo cho chương trình biết đang chờ gì. Cùng script đó chạy được ở headless:

```java
var app = Headless.start(program, Size.of(1200, 780), text, Platform.MAC);
app.type("Run the auth suite").key("alt-shift-left").key("mod-x").key("enter").settle();
```

Ảnh bên trái do `Gallery` render. Ảnh bên phải là cửa sổ thật dưới Xvfb sau `xdotool type` và phím Return.

## Cuộn

```java
ui.column(ui.each(lines, Line::id, this::line)).grow(1).scrollY(ScrollAnchor.END)   // một khung chat
```

<p align="center"><img src="../images/agent-panel-sent.png" alt="Khung chat bị tràn, cuộn tới dòng mới nhất, có thanh cuộn mảnh" width="70%"></p>

Cột có `scrollY` sẽ cuộn khi nội dung cao hơn nó (cho nó `grow` hoặc chiều cao cố định). Độ cuộn thuộc về runtime, nên cuộn không bao giờ chạy lại `view`. Bánh xe chuột hay trackpad cuộn box trong cùng nằm dưới con trỏ; ↑ ↓ Page Up, Page Down, Home và End cũng cuộn khi không có ô nhập hay phím tắt nào nhận chúng; Tab cuộn để thứ nó focus hiện ra. `ScrollAnchor.END` làm khung chat mở ở dòng mới nhất và bám theo dòng mới khi bạn đang ở cuối; khi bạn cuộn lên để đọc lại, dòng mới không kéo màn hình đi. Ở headless: `app.scroll(x, y, dy)`, và tree dump in ra `scroll /2/2 118.89/118.89`.

## Chuyển động

```java
k.button("Send", new Send())                      // nút của kit đổi màu mượt khi rê chuột:
// .hover(Style.empty().background(primary.withAlpha(0.9))).transition(Kit.COLORS)
new Track(0, 100, 0, now, Spring.smooth()).value(now + 0.1)   // lotus.motion: chính xác ở mọi thời điểm
```

`lotus.motion` chứa lò xo giải tích: `Spring(duration, bounce)` (theo cách gọi của SwiftUI) và `Track`, cho vị trí và vận tốc chính xác ở mọi thời điểm và giữ nguyên cả hai khi đổi đích, nên đổi ý giữa chừng không bao giờ bị giật. View chỉ khai báo đích. Runtime animate style hover và đổi màu của box có `transition(spring)` (trong OKLab, nên chuyển màu trông đều), cuộn mượt khi dùng phím, Tab và khi chat bám theo dòng mới (bánh xe và trackpad vẫn cuộn trực tiếp), cho con trỏ soạn thảo nhấp nháy, và trên macOS làm thanh cuộn mờ dần sau khi cuộn. Không có gì animate ở lần xuất hiện đầu; `-Dlotus.reduceMotion=true` tắt chuyển động. Cửa sổ chỉ vẽ khi có gì đang chuyển động, rồi ngủ tới lần nhấp nháy kế tiếp. Ở headless, thời gian là ảo: `app.hover(x, y).advance(Duration.ofMillis(100))`, `app.idle()`.

## Chữ, tô màu và icon

Tô màu là `editor.highlight(highlighter)`: một `Highlighter` tô từng dòng một, bắt đầu từ trạng thái của dòng đó (đang trong comment khối, text block...). Runtime nhớ trạng thái đầu mỗi dòng và sau mỗi lần sửa chỉ tô lại từ dòng thay đổi tới cuối màn hình; một property test kiểm tra kết quả này luôn bằng việc tô cả file từ đầu. Màu đến từ `SyntaxTheme` trong `lotus.kit`: `SyntaxTheme.parse(file)` đọc property list `.tmTheme` và JSON của VS Code (cho phép comment và dấu phẩy thừa), còn `style(root, scope)` khớp selector như TextMate (tiền tố theo từng phần có dấu chấm, ngữ cảnh `source.python string`, loại trừ `a - b`, mỗi thuộc tính lấy từ luật cụ thể nhất, hòa thì luật sau thắng). Property test ghi theme ngẫu nhiên ra cả hai định dạng rồi đọc lại phải y nguyên.

Icon là `ui.icon(Icons.FOLDER)`: một `Node.Graphic` chứa icon nét dạng vector (`lotus.api.Icon`, các path SVG vẽ nét với đầu tròn), kích thước và màu theo style; `lotus.kit.Icons` có một bộ lấy từ Lucide, bộ icon mà component Auvyx và shadcn/ui dùng (ISC, xem `lotus-kit/NOTICE`). Ảnh là `ui.picture(image)`: một `Node.Picture` hiển thị một `lotus.api.Image` (byte của một file PNG, JPEG, GIF, WebP hay BMP, mà `Image.of` đọc định dạng và kích thước từ header, không cần giải mã), có kích thước như `<img>` của CSS (số pixel của nó, thu nhỏ cho vừa chiều rộng được cho; đặt một cạnh thì cạnh kia giữ tỉ lệ) và được vẽ trong hộp, ở giữa, to nhất có thể hoặc (`fit(SCALE_DOWN)`) không to hơn kích thước thật; renderer giải mã một lần và giải phóng khi chương trình bỏ ảnh (xem `../research/pictures.vi.md`). Box nhận nhấp đúp (`onDoublePress`), menu khi nhấp chuột phải hoặc Control-nhấp (`onContextMenu`, nhận một `Anchor`: điểm được nhấp và kích thước cửa sổ) và lần nhấn gõ một tổ hợp phím cho ô đang focus (`pressKeys("mod-c")`, cho Cắt, Chép, Dán của menu); `Kit.contextMenu(anchor, close, entries)` vẽ menu từ dữ liệu `MenuEntry`, mở về phía ngược lại khi gần mép cửa sổ. Box bo góc có thể cắt các con theo hình của nó (`clip()`), và viền được vẽ đè lên các con, nên dialog giữ được góc bo. Editor có thể là ô chat: `onSubmit(msg)` gửi khi nhấn Enter (Shift+Enter xuống dòng) và `lists(true)` tiếp tục các mục `- ` và `1. `. Một cửa sổ có thể để chương trình tự vẽ thanh tiêu đề (`WindowOptions.titlebar(DRAWN)`): trên macOS nội dung trải tới mép trên, dưới các nút cửa sổ, và một box gắn `dragWindow()` kéo được cửa sổ ở phần trống và phóng to khi nhấp đúp. `WindowOptions.menus(...)` điền menu bar của macOS; mỗi `Menu.item(label, keystroke)` bấm phím tắt của nó, nên làm đúng việc phím tắt làm và hiện phím tắt đó. Cả hai nói chuyện với AppKit qua Foreign Function API của Java.

Chữ được vẽ không hinting, ở vị trí lẻ pixel, như macOS vẽ: glyph giữ đúng hình đã thiết kế thay vì bị nắn theo lưới pixel. Bộ máy đoạn văn của Skia luôn hinting, nên `SkiaText` vẫn dùng nó để ngắt dòng và đo, rồi shape lại từng dòng bằng font không hinting và vẽ các dãy glyph; một test kiểm tra rằng khi bật đúng hinting của đoạn văn, cách vẽ này cho ra đúng từng pixel của đoạn văn (font dự phòng, giãn chữ, đoạn đậm và nghiêng, dòng xuống hàng, dấu "…").
