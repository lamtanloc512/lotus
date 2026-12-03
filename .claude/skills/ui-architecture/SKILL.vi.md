> Bản tiếng Việt để đọc. Agent dùng [SKILL.md](SKILL.md) (tiếng Anh). Sửa bản nào thì sửa cả bản kia.

# Kiến trúc UI (học từ GPUI và Rune)

> Bối cảnh và nguồn: [`docs/research/gpui-rune.vi.md`](../../../docs/research/gpui-rune.vi.md).

## 1. View và handler

View là hàm thuần `(S state, Ui<M> ui) -> Node<M>`. `M` là kiểu message mà handler sinh ra. `Ui<M>` là factory có kiểu, không giữ state: nó cố định `M` một lần để mọi lời gọi builder suy luận kiểu đúng.

Hai kiểu handler, đều thuần:

| Cỡ app | `M` | Handler | Update |
|---|---|---|---|
| Nhỏ | `Update<S>` (một hàm `S -> S`) | `ui.button("+", s -> s.withCount(s.count() + 1))` | `Program.simple(init, view)` áp dụng hàm đó |
| Lớn | `sealed interface Msg` của app | `ui.button("+", new Inc())` | `Program.of(init, view, update)` với `update(S, M) -> Next<S, M>` |

```java
static Node<Msg> view(Model m, Ui<Msg> ui) {
    return ui.column(
        ui.text("Count: " + m.count()).fontSize(24),
        ui.row(ui.button("-", new Dec()), ui.button("+", new Inc())).gap(8)
    ).gap(8).padding(16);
}
```

Handler được **xếp hàng** và áp dụng giữa các frame, không bao giờ chạy lúc đang dựng view. **Không có `notify()`**: state mới nghĩa là dựng lại.

## 2. Danh tính và key

- Danh tính = đường đi từ cha + key. Con tĩnh được nhận diện theo vị trí; con sinh từ collection **bắt buộc** có key.
- Cách duy nhất để dựng con từ collection là `ui.each(items, keyFn, rowFn)`, trả về `List<Keyed<M>>`. Factory của container nhận hoặc con tĩnh (varargs) hoặc danh sách có key, nên danh sách không có key sẽ không compile.
- Key trùng nhau giữa các anh em báo lỗi ngay khi tạo, exception ghi rõ key nào.
- State cục bộ của view (sau này) được gọi bằng key chuỗi tường minh trong phạm vi của nó, không bao giờ theo thứ tự gọi hay số dòng.

## 3. Hiệu ứng

`update` trả về `Next<S, M>`: state mới kèm một `Cmd<M>`. `Cmd` chỉ mô tả công việc; runtime chạy nó trên virtual thread và gửi kết quả về dưới dạng `M`. `Cmd` là monoid (`none()`, `batch`). Yêu cầu "mới nhất thắng" (tìm kiếm có debounce) là một biến thể `Cmd` bỏ các câu trả lời đã cũ.

## 4. State machine

Hành vi có chế độ hoặc pha (độ trễ hover, kéo, lặp khi giữ phím, gõ IME, thử lại) là một máy trạng thái tường minh:
- một `sealed interface State` mà mỗi record chỉ mang dữ liệu hợp lệ trong pha đó;
- một hàm thuần `step(State, Event) -> Step<State, Effect>` trả về hiệu ứng thay vì thực hiện;
- timer là sự kiện: state có hẹn giờ lưu token `Attempt`; câu trả lời mang attempt mà state không còn giữ thì không thay đổi gì.

Không dùng cụm boolean, field nullable và timestamp mà tổ hợp của chúng mới cho biết đang ở chế độ nào.

## 5. Animation không bao giờ đi qua code view

- `view` khai báo **đích** (màu, kích thước, vị trí). Runtime animate từ giá trị đang hiển thị tới đích bằng track lò xo giải tích trong `lotus.motion`.
- `Spring(duration, bounce)`: lấy được vị trí **và** vận tốc ở mọi thời điểm; đổi đích vẫn giữ vận tốc.
- Giá trị đổi mỗi frame (độ cuộn, độ kéo, màu đang chuyển) thuộc về runtime, không bao giờ thuộc `view` hay model. Chúng nằm trong state của `Interaction`, theo `NodeId`: chuyển động chỉ đặt lại vị trí và vẽ lại, không bao giờ chạy lại `view`.
- View khai báo cái gì được animate: `box.hover(style)` (như `:hover` của CSS) và `box.transition(spring)` (màu nền và màu viền, nội suy trong OKLab đã nhân alpha). Kit dùng `Kit.COLORS` cho mọi hiệu ứng hover. Mọi thứ bấm được đều có hover: dùng các control yên lặng của kit, có hover là `Kit.hover()` (lớp phủ màu chữ, không bao giờ là `theme.accent()`, vốn là màu xám của chính cửa sổ nên không thấy gì trên đó), hoặc `Kit.quiet(box)` cho hộp không phải nút; `HoverLawTest` báo lỗi khi một handler nhấn không có hover thấy được.
- Thời gian là dữ liệu: host đưa vào `Tick(now)`; ở headless thời gian là ảo (`advance`, `idle`), nên test animation chính xác tuyệt đối. `Interaction.nextFrameAt` cho biết khi nào hình tự thay đổi lần tới; host vẽ đúng lúc đó, còn lại thì ngủ. Không bao giờ animate bằng timer sửa state.
- Không có gì animate ở lần gắn đầu tiên. Giảm chuyển động (`Interaction.initial(true)`, `-Dlotus.reduceMotion=true`) làm mọi track nhảy thẳng tới đích.
- `box.opacity(x)` vẽ một box cùng mọi thứ bên trong thành một lớp; `transition` animate nó cùng với màu.
- Việc đến và đi cũng được khai báo: `box.enter(Offstage)` vẽ box từ trong suốt, lệch hoặc thu nhỏ tới đúng chỗ khi id node của nó xuất hiện lần đầu; `box.exit(Offstage)` tiếp tục vẽ nó như một bóng ma (box được layout lần cuối, trong `Stage`, vẽ đè lên các anh em cũ bên trong box gần nhất còn lại) khi nó đã biến khỏi view, không chiếm chỗ và không nhận input. Chỉ phần vẽ di chuyển: layout và con trỏ thấy box ở đúng chỗ ngay từ frame đầu. Danh tính quyết định cái gì là mới, nên hãy đặt key cho thứ đi vào (mục transcript theo mục, lớp theo bản chất, nút đổi chỗ theo trạng thái), và đừng đặt key theo chỉ số khi đầu danh sách thay đổi.
- Dấu hiệu đang làm việc là `box.cycle(Cycle)`: `Spin`, `Pulse`, `Shimmer`, tuần hoàn theo đồng hồ; dùng `Kit.spinner`, `shimmer`, `pulse`. `nextFrameAt` chỉ xin frame khi một box cycle đang hiện (trong cửa sổ và các box cắt nó, không bị box đục vẽ sau che); `moving()` và `Headless.idle` bỏ qua cycle, vì chúng không bao giờ dừng. Khi giảm chuyển động, vào và ra nhảy thẳng, spin đứng yên, pulse giữ giá trị giữa và shimmer không được vẽ.
- Chỉ chỉnh chuyển động trong `lotus.kit.Motion` (lò xo, khoảng cách, chu kỳ); view không bao giờ ghi một khoảng thời gian. Test đọc chuyển động tại một thời điểm từ các dòng `layer` và `ghost` của `Headless.dump` hoặc `overlay().layerOf(box)`.

## 6. Frame, dưới dạng kiểu

`view` → `Node` → `measure` → `Measured` → `apply` → `paint`. Mỗi pha chỉ nhận kiểu của pha trước, nên compiler ép đúng thứ tự.
- Cuộn nằm giữa layout và hit-test: layout bỏ qua nó (cột `scrollY` xếp các con tràn quá mép dưới của nó), rồi `Interaction.placed(state, measured)` đẩy nội dung của mỗi box cuộn lên theo độ cuộn. Hit-test và paint dùng cây đã đặt vị trí; painter cắt box cuộn theo khung của nó, nên phần bị che không nhìn thấy và không click được. Box cuộn cần bị giới hạn: `grow` trong một cột (con có grow trả lại chỗ khi cột bị tràn) hoặc chiều cao cố định.
- Layout là tập con flexbox tự viết bằng Java thuần trong `lotus.core` (không dùng engine layout native). Bề rộng đi từ trên xuống; chữ xuống dòng theo bề rộng được cấp.
- Hàng co các con bị tràn như `flex-shrink: 1` của CSS: theo tỉ lệ bề rộng tự nhiên, không bao giờ dưới bề rộng min-content (đoạn dài nhất không ngắt được), nên chữ dài trong hàng sẽ xuống dòng. Chỉ bề rộng cố định và từ không ngắt được mới tràn. Sắp thứ tự nhường bằng `giveUp(rank)`: con hạng cao hơn trả bề rộng trước (xuống min-content, rồi về 0: cho hộp đó `clip()`, và để khoảng cách trong padding của nó để đi cùng nó); con có hạng không đóng góp gì vào min-content của hàng; con không hạng co sau cùng. Chữ có `keepEnd()` ở trên một dòng và, khi không vừa, mất phần đầu, thay bằng dấu "…" (`Layout.keepEnd`), nên đường dẫn giữ được tên tệp. Panel độ rộng cố định do người dùng chỉnh dùng `shrinkTo(sàn)` để cửa sổ nhỏ lấy độ rộng từ nó, xuống tới sàn, trước khi ép panel nội dung giữ cơ sở của nó; độ rộng cố định đơn thuần không bao giờ co. Panel như vậy có `grow(0)`, nếu không nó chia chỗ trống với nội dung và thanh chia theo con trỏ với một phần tốc độ.
- Hit-test **sau** layout và **trước** paint, nên hover và con trỏ đúng ngay trong frame đó.
- Gom lô vẽ theo thứ tự z không gian (thứ tự = thứ tự lớn nhất đang chồng lên + 1).

## 7. Input và focus

- Phím tắt là dữ liệu gắn trên box: `box.onKey("mod-s", msg)`, message chính là action (một record). `mod` giữ nguyên dạng ký hiệu đến lúc dispatch: Command trên macOS, Control ở nơi khác, do host đang chạy chương trình đọc. Phím đi tới node đang focus trước, rồi lên dần các node cha (bubble); binding sâu nhất khớp thì thắng; khi không có gì focus thì chỉ root nghe. Chưa có pha capture: chỉ thêm khi có trường hợp thật cần.
- Focus là một giá trị: một `NodeId` (đường đi gồm key và chỉ số tính từ root) nằm trong state của runtime, không bao giờ là cờ của widget. Ô nhập và box bấm được thì nhận focus; Tab và Shift+Tab đi theo thứ tự cây; vòng focus chỉ hiện khi focus đến từ bàn phím hoặc là ô nhập (`:focus-visible`). Click vào nút thì focus giữ nguyên (như macOS), click vào chỗ trống thì bỏ focus.
- Ô nhập là controlled: giá trị nằm trong model (`ui.input(value, placeholder, Msg::new)`); runtime giữ con trỏ soạn thảo, vùng chọn và chuỗi đang gõ của bộ gõ (`TextEdit`, không bao giờ cắt giữa một ký tự ghép) và sau mỗi frame lấy lại giá trị chương trình giữ. Chữ gõ vào đến từ sự kiện text của hệ điều hành, không bao giờ suy ra từ mã phím, nên bố cục bàn phím, phím chết và bộ gõ (Telex tiếng Việt, CJK) đều chạy. Phím tắt soạn thảo theo từng nền tảng (`EditKeys`: ⌥← nhảy từ và ⌘← về đầu dòng trên macOS, Ctrl+← ở nơi khác).
- Văn bản nhiều dòng là `ui.editor(text, onChange)`: cũng controlled, lấp đầy box của nó, tự cuộn và chỉ vẽ các dòng đang thấy. Runtime giữ con trỏ soạn thảo, lịch sử undo và độ cuộn của mỗi editor theo `NodeId` (gắn key editor theo tài liệu để mỗi file giữ trạng thái riêng). Chương trình điều khiển nó bằng dữ liệu, không bằng lời gọi: `select(range, token)` áp dụng một lần cho mỗi token (tìm kiếm, nhảy tới dòng), `onCaret` báo vị trí con trỏ, `marks` tô sáng. Ô nhập hoặc editor có `autofocus` nhận focus khi nó xuất hiện. `editor.readOnly(true)` dành cho văn bản người dùng được đọc nhưng không được sửa (mã nguồn thư viện): gõ, dán, soạn IME, xoá, hoàn tác và làm lại đều không làm gì (phím làm đổi văn bản không được nhận nên Tab đi tiếp, và `areaEdited` từ chối mọi thay đổi văn bản như tuyến phòng thủ cuối), còn con trỏ, vùng chọn, Copy, tìm và command-click vẫn chạy; chương trình vẫn có thể thay văn bản. Tô màu cú pháp là `editor.highlight(h)`: một `Highlighter` là hàm thuần, làm việc theo từng dòng với một trạng thái được mang theo; giữ một instance cho mỗi ngôn ngữ và theme để bộ nhớ tạm tăng dần của runtime dùng lại được kết quả. Lexer gọi tên token bằng scope của TextMate (`keyword.control`, `string.quoted`, `comment.line`...) và lấy cách hiển thị từ một `SyntaxTheme` (`lotus.kit`), không bao giờ viết cứng màu, để theme `.tmTheme` và theme VS Code nhập vào áp dụng được. Việc báo tiến độ trong lúc chạy (một agent, một lần tải) là `Cmd.stream(emit -> ..., done)`: mỗi message phát ra tới `update` theo đúng thứ tự. Dialog là `ui.stack(trang, lớp)`: lớp trên cùng nhận click, và viền focus của node bị che không được vẽ. Menu cũng là dữ liệu: các mục `MenuEntry` được `Kit.contextMenu(anchor, close, entries)` vẽ thành một lớp của stack, mở bằng `onContextMenu(anchor -> msg)`; Cắt, Chép, Dán của nó là `presses("mod-c")`, nên ô đang focus tự làm việc đó. Thanh chia là `onDrag(axis, drag -> msg)` (điểm bắt đầu và khoảng kéo; giữ độ rộng trong model). Nhấp đúp là `onDoublePress(msg)`. Nút mở popover là `onPressAt(anchor -> msg)` (`Kit.iconMenuButton` cho nút icon): anchor là vị trí của nút, nên `Kit.contextMenu`/`popover` mở ngay bên cạnh nó. Ô chat là một editor có `onSubmit(msg)` và `lists(true)`. Công cụ ngôn ngữ của editor code dùng `editor.squiggles(...)`, `onCaretAt(anchor -> msg)` (mở danh sách gợi ý ở đó), `onHover((index, anchor) -> msg)` (gửi khi chuột đứng yên 0,3 giây; sau đó index -1 một lần khi chuột đi tới chỗ không phải chữ cũng không phải box có `onHoverChange`, và -2 khi một cú nhấn hoặc con lăn kết thúc hover), `onHoverMove((index, anchor) -> msg)` (khi hover đang mở, gửi mỗi index mới mà chuột tới dọc theo chữ, kể cả khi quay lại từ thẻ của nó) và `captures(Map.of("down", msg, ...))` (các phím mà popup lấy khỏi editor); `minimap(true)` thêm minimap ở bên phải, do runtime vẽ và cuộn khi nhấp hoặc kéo (hàm thuần `MiniScale` ánh xạ con trỏ sang độ cuộn cho cú nhấn, cú kéo và cả việc vẽ băng; cú kéo được giữ trong `Area` của editor cho tới khi nhả chuột và tiếp tục khi con trỏ ra ngoài dải). Cái khác với một phiên bản đã lưu hiện ở lề: `gutterMarks(List<GutterMark>)` (`GutterMark(from, to, color)` tính theo dòng từ 0, `to` không gồm, `from == to` là một điểm giữa hai dòng nơi dòng bị xóa; chương trình chọn màu từ theme, nên core và render không biết gì về git) vẽ một thanh ở mép trái của lề trong chỗ trống mà số dòng để lại (3 px, bo tròn), nên văn bản không bao giờ dịch khi dấu xuất hiện hay mất đi, một tam giác nhỏ cho điểm, và một vạch trong minimap; editor không có số dòng hoặc không có dấu thì không đổi, và tree dump liệt kê chúng dạng `gutterMarks=from..to=#màu`. Đi theo một tên bằng chuột cũng là một `Assist`: `onCommandClick((index, anchor) -> msg)` (phím lệnh của nền tảng được giữ riêng, nhấn và nhả trên cùng một ký tự mà không chọn gì; con trỏ soạn thảo đã ở đó; Control-nhấp trên macOS vẫn là menu ngữ cảnh), `onCommandOver((index, anchor) -> msg)` (khi giữ phím trên một ký tự, gửi mỗi index mới, rồi -1 một lần khi nhả phím hoặc chuột rời khỏi chữ) và `link(Optional<TextRange>, look)` (câu trả lời của view: đoạn được gạch chân bằng màu của `look`, kèm bàn tay chỉ trong lúc giữ phím trên nó). Index là ký tự dưới con trỏ chuột, không bao giờ quá cuối dòng, trong lề số dòng hay trên minimap; cái gì là một tên thì chương trình quyết định. Runtime biết phím từ `Interaction.Held`, do host gửi kèm mọi sự kiện chuột và phím, nên liên kết hiện và mất theo sự kiện phím hoặc chuột kế tiếp, không thăm dò. Editor không đặt cái nào thì bỏ qua phím này. Thanh chia đóng panel của nó khi bị kéo quá nhỏ vẫn chạy tiếp: runtime giữ handler của lần kéo cho tới khi nhả chuột, nên cùng lần kéo đó mở lại được panel. Message gửi trễ là `Cmd.after(thời-gian, msg)` (thông báo tự ẩn); runtime giữ thời gian nên test headless dịch thời gian bằng `advance`. Lớp phủ cả cửa sổ nhưng chỉ hiện ít thứ (thông báo, thẻ hover) đặt `passThrough(true)` và các thẻ của nó `passThrough(false)`, như `pointer-events` của CSS. Thẻ phải ở lại khi chuột đang trên nó đánh dấu box bằng `onHoverChange(over -> msg)` (như `mouseenter` và `mouseleave`: gửi khi chuột di chuyển, true khi vào box hoặc thứ gì trong box, false khi rời; chương trình đóng thẻ sau một khoảng ân hạn kể từ khi chuột rời cả chữ lẫn thẻ, xem `Code.HOVER_GRACE`); `maxHeight(h)` cùng `scrollY()` giới hạn một thẻ cao, và `wraps()` cho các con của một hàng chảy xuống dòng tiếp (một đoạn văn gồm từ và các đoạn có kiểu; chữ hover của Lotuspad được hàm thuần `Markdown.read` đọc thành khối và đoạn rồi vẽ theo đó). Giữ gốc của cửa sổ luôn là một stack, kể cả khi chỉ có một lớp, để popup mở trên trang không làm trang đổi chỗ trong cây (editor sẽ mất trạng thái), và đặt phím tắt toàn app lên gốc đó. Panel bo góc mà các con có nền riêng thì cần `clip()`. Nhãn phải nằm trên một dòng (nhãn của nút) là `text.noWrap()`, như `white-space: nowrap` của CSS: hàng không bao giờ co nó nhỏ hơn cả dòng của nó. Icon là dữ liệu (`ui.icon(Icons.X)`, path Lucide trong `lotus.kit.Icons`), không bao giờ dùng ký tự như ▸ hay ×. Ảnh là `ui.picture(image)` (`Node.Picture`): tạo `Image` một lần bằng `Image.of(bytes)` ở chỗ đọc file (một `Cmd`), giữ trong state và truyền cùng instance đó cho mọi view, để không đọc hay giải mã gì mỗi frame; layout biết kích thước pixel từ header và giữ tỉ lệ khi một cạnh để tự do, và `fit(SCALE_DOWN)` giữ ảnh nhỏ ở đúng kích thước của nó trong một hộp lớn. App tự vẽ thanh tiêu đề thì gắn `dragWindow()` cho nó và chừa `WindowOptions.Titlebar.INSET` cho các nút cửa sổ của macOS; menu là các mục `lotus.api.Menu` bấm những phím tắt mà view đã gắn, nên mỗi lệnh chỉ có một chỗ cài đặt. Thụt lề cũng là dữ liệu: `editor.indent(Indent)` đặt đơn vị mà Tab chèn, các ký tự mà sau đó Enter thêm một mức, và màu đường kẻ; đọc đơn vị của file bằng `Indent.detect` khi mở. Các cặp của ngôn ngữ cũng là dữ liệu: `editor.syntax(Syntax)` gọi tên các dấu ngoặc và dấu nháy tự đóng khi gõ (gõ dấu mở thì thêm dấu đóng trước khoảng trắng, cuối dòng hoặc một dấu đóng; dấu đóng gõ trước chính nó thì nhảy qua; dấu mở gõ khi đang chọn thì bao vùng chọn; Backspace trong cặp rỗng xóa cả hai); `Syntax.NONE` mặc định không đổi gì, và chỉ một ký tự gõ vào mới kích hoạt, không bao giờ là dán, composition hay văn bản của chương trình. Khi con trỏ chạm một dấu ngoặc, runtime tô nó và dấu cặp bằng nền của `matchStyle` trên editor (`editor.matchStyle(style)`, view đặt từ theme như `marks`; `Syntax` là dữ liệu ngôn ngữ, không có màu, nên view có thể giữ một cái cho mỗi ngôn ngữ) (`EditorView.brackets`, vẽ cạnh `marks`, không thay chúng); ⌃M (macOS) hoặc Ctrl+Shift+\ đưa con trỏ tới dấu cặp, và editor không có dấu ngoặc thì để phím đó cho các binding bao quanh. `Syntax.comment` (một token dòng hoặc một cặp khối) là thứ ⌘/ (Ctrl+/) bật tắt trên các dòng được chạm (`TextEdit.toggleComment`); với `Comment.NONE` phím này cũng để cho các binding bao quanh editor. Cửa sổ không được đóng ngay thì truyền một message đóng vào `Desktop.run`; chương trình thoát bằng một command gọi `Desktop.quit()`.
- Chuột, focus, dispatch phím và soạn thảo là một state machine thuần duy nhất, `Interaction.step(state, event, measured, text, platform) -> Step(state, effects)`, với các effect `Send`, `SetCursor`, `Copy`, `RequestPaste`, `TextInputEnabled`. Nó lo cả cuộn: bánh xe cuộn box trong cùng dưới con trỏ mà còn cuộn được theo hướng đó (rồi tới các box cha); ↑ ↓ PgUp PgDn Home End chưa gán phím tắt thì cuộn box chứa focus, nếu không thì box dưới con trỏ; Tab cuộn để node vừa nhận focus hiện ra; box neo ở `END` bám theo nội dung mới khi người dùng đang ở cuối (chat, log). Một lần bấm là nhấn xuống và nhả ra trên cùng một node bấm được; di chuột không bao giờ gửi message. Host chỉ thực hiện effect, không tự quyết định gì.
- Hình dạng con trỏ chuột là dữ liệu, như CSS `cursor`: `lotus.api.Cursor` (`ARROW`, `TEXT`, `HAND`, `RESIZE_COLUMN`, `RESIZE_ROW`, `NOT_ALLOWED`, `CROSSHAIR`, `WAIT`) đặt bằng `box.cursor(Cursor)` hoặc `Style.cursor`, được thừa hưởng bởi mọi thứ trong box. Nó là hàm thuần của state và frame đã đặt chỗ (`Interaction.cursor(state, placed, text)`, trên `Cursors.at`), tính lại sau mỗi sự kiện, tick và frame mới, nên frame đổi dưới một con trỏ đứng yên vẫn đúng; host chỉ được báo qua `SetCursor` khi hình dạng khác với hình lần trước đã báo (`Interaction.Reach.shown`), và phải thực hiện mọi effect của mọi bước (bước nào bị bỏ effect sẽ để cửa sổ chậm một hình). Node gần nhất có style cursor quyết định; nếu không, ô nhập là chữ I, văn bản của editor cũng vậy (không phải số dòng hay minimap), box có `onDrag` hiện mũi tên đổi cỡ theo trục của nó (trừ khi có node bấm được gần con trỏ hơn), còn lại là mũi tên; một cú kéo giữ nguyên hình của nó đến khi nhả nút, một vùng chọn đang kéo trong ô nhập vẫn là chữ I, và giữ phím lệnh trên một liên kết mà editor đang hiện thì thành bàn tay. Nút bấm là mũi tên, như trên macOS: view tự ghi `cursor(Cursor.HAND)` cho thứ mở ra cái khác (liên kết). Test đọc nó bằng `Headless.cursor()`.
- Chữ đã vẽ mà người dùng được chọn và chép (bản hội thoại, nhật ký) là `box.selectable()` (`Style.selectable`, kế thừa): runtime giữ vùng chọn (`Interaction.Sweep`), kéo qua các text thì chọn xuyên chúng theo thứ tự cây, ⌘C chép, và một lần nhấn không di chuyển vẫn là lần nhấn, nên liên kết và nút bên trong vẫn chạy. Đoạn văn vẽ thành một hàng các từ giữ dấu cách sau mỗi từ trong text của nó, để bản chép có dấu cách. Kiểm thử kéo bằng `down`/`hover`/`up` và đọc `Headless.selectedText()` và `clipboard()`.

## 8. Headless trước

Mọi app chạy được không cần cửa sổ: đồng hồ ảo, xuất cây element, input viết sẵn, và (khi có `lotus.render`) render ra PNG. Test và agent kiểm chứng UI theo cách này. Một tính năng chưa xong nếu chưa quan sát được ở chế độ headless.

Host headless và host cửa sổ (`lotus.desktop`) chạy cùng một `Loop` và cùng một state machine `Interaction`; chỉ khác đồng hồ, nơi chạy command, clipboard và canvas. Script đã chạy đúng ở headless (`app.key("tab").type("hi").key("enter")`) nghĩa là cùng các phím và cú click đó chạy đúng với bàn phím và chuột thật. Truyền nền tảng vào `Headless.start` để `mod` mang cùng nghĩa trên mọi máy. Không bao giờ đặt hành vi vào host.

## 9. Design system: Auvyx, qua lotus.kit

- Mọi view định kiểu bằng `lotus.kit`: token của `Theme` (`background`, `foreground`, `muted`, `primary`, `border`…, `space(n)`, `radiusMd()`…) và component của `Kit` (`button`, `card`, `badge`, `status`, `input`, `sidebarItem`, `separator`…).
- **Không viết mã màu, số pixel hay tên font trong view.** Giao diện mới là một `Theme` mới, không sửa rải rác từng view. Kích thước tính bằng đơn vị khoảng cách, và hình dạng của một control đến từ một bảng duy nhất: `Kit.Size` (XS, SM, DEFAULT, LG) cho `kit.metrics(size)` (`Metrics`: chiều cao, bo góc, đệm hai bên, khoảng cách icon, cỡ icon và cỡ chữ), suy ra từ khoảng cách và thang chữ của theme rồi nhân với tỉ lệ chữ của theme, nên cỡ chữ của workbench làm tất cả cùng to nhỏ. Nút mọi biến thể, nút icon, segment, tab (`kit.tab`, hình dạng mà các control khác theo: SM cao 7 đơn vị, chữ 13 px, bo md), hàng danh sách và chip (`kit.item`), hàng menu, công tắc và ô nhập (`kit.input(..., size)`, `kit.framed`) đều đọc bảng này, và một test luật giữ cho control cùng cỡ cao bằng nhau, cùng bo góc và cùng đường chữ. View không tự viết bo góc hay chiều cao control cho thứ kit đã có; nó chọn một `Kit.Size`.
- Giao diện mặc định là giao diện gốc của bộ component Auvyx (`auvyx-kits`: `components/bundle/tokens.css`, kích thước theo `base.min.css`), cả light và dark. Font nằm trong theme: mặc định là `Fonts.platform()` (font giao diện và font monospace cho code của hệ điều hành, dạng danh sách dự phòng, không kèm file, render bằng `SkiaText.of`), hoặc `Fonts.auvyx()` (Recursive, Cascadia Code, Bricolage Grotesque, đóng gói trong `AuvyxFonts`, render bằng `SkiaText.withFonts`). Chữ được đặt trên baseline half-leading kiểu CSS; không bao giờ tự xê dịch nhãn để căn giữa. View đọc `theme.fonts()`, không bao giờ viết tên font.
- Mọi cặp chữ/nền giữ độ tương phản 4,5:1 ở cả hai theme; có test kiểm tra. Component cần một màu mà theme chưa có thì theme cần thêm token, chứ không viết mã màu vào component.

## 10. Quy tắc hiệu năng

- Không cấp phát trong frame ổn định ở đường nóng; tái dùng buffer (`MemorySegment` ngoài heap cho dữ liệu instance gửi GPU).
- Mọi cache có giới hạn cả số mục **và** số byte. Cache theo frame dùng hai thế hệ (hiện tại, trước) hoán đổi mỗi frame.
- Cửa sổ rảnh thì không vẽ gì. Không I/O file trên UI thread.
- Chạy với generational ZGC.

## 11. Module

| Module | Chứa | Phụ thuộc |
|---|---|---|
| `lotus.api` | `Node`, `Ui`, `Style`, `Cmd`, `Next`, `Program`, `Result` | `java.base` |
| `lotus.motion` | `Spring`, `Track` (giải tích, chính xác ở mọi thời điểm) | `java.base` |
| `lotus.core` | runtime, diff theo key, layout flexbox, state machine, host headless | `lotus.api`, `lotus.motion` |
| `lotus.kit` | design system Auvyx: `Theme`, `Type`, `Kit`, `AuvyxFonts` | `lotus.api` |
| `lotus.render` | renderer Skia (Skija) sau một interface | `lotus.core` |
| `lotus.desktop` | host cửa sổ JWM: đổi pixel thiết bị sang pixel logic, event thành `Pointer`, chỉ vẽ khi cần | `lotus.render` |
| `lotus.platform*` | phần JWM còn thiếu: IME, accessibility cho từng hệ điều hành | `lotus.core` |

## Checklist review

- [ ] View nhận `(state, ui)` và thuần; handler sinh giá trị `M` hoặc hàm `S -> S`.
- [ ] Con sinh từ collection đi qua `ui.each` kèm key.
- [ ] Không `notify`, không chạy lại `view` để animate.
- [ ] Chế độ là state machine có `step` thuần và attempt token.
- [ ] Hành vi mới thấy được trong host headless (xuất cây hoặc script).
- [ ] View chỉ dùng token và component của `lotus.kit`: không mã màu, không số pixel thô, không tên font.
