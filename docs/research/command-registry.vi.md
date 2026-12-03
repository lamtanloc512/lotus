# Bảng đăng ký lệnh

> Bản tiếng Anh cho agent: [command-registry.md](command-registry.md).

Task 2.3 trong kế hoạch Lotuspad. Viết ngày 2026-12-02, dựa trên `main` ở `f0e509b`.

## Vấn đề

Lệnh của Lotuspad đang nằm ở ba chỗ không biết gì về nhau:

- thanh menu macOS, `Lotuspad.MENUS`: các item `lotus.api.Menu` bấm một phím tắt;
- phím tắt, `PadView.keys`: 39 binding `onKey("mod-s", msg)` trên gốc của cửa sổ;
- menu chuột phải, `Menus.entries`: các item `MenuEntry` gửi một message và hiện phím tắt gõ tay
  (`.shortcut("⌘N")`).

Không có chỗ nào liệt kê các lệnh, nên chưa thể có command palette, key map do người dùng sửa, hay chế độ
Vim. Ba chỗ này đã bắt đầu lệch nhau. Menu chuột phải hiện ⌥⌘N, ⌥⌘C và ⌥⇧⌘C, những phím không ai gán, và
hiện ký hiệu macOS trên mọi nền tảng.

## Quyết định

1. Một lệnh là một giá trị, `Command<S, M>`: id, tiêu đề, nhóm và hành động. Hành động hoặc là `Send`, một
   hàm từ state ra message (rỗng khi lệnh bị tắt), hoặc là `Press`, một phím tắt mà ô text đang focus tự
   xử lý (Undo, Copy, Move Line Up).
2. Phím là một giá trị riêng, `Keymap`: các luật gán một chuỗi phím trong một context cho một id lệnh,
   hoặc bỏ gán nó. Key map mặc định và key map của người dùng cùng định dạng, và `defaults.then(user)` chồng
   cái này lên cái kia.
3. Một `CommandRegistry<S, M>` cấp dữ liệu cho ba đầu ra qua các hàm thuần. `keys` cho các binding `onKey`
   của một box, `menus` cho danh sách `lotus.api.Menu` của thanh menu, còn `palette` lọc lệnh theo một chuỗi
   tìm. `problems` liệt kê mọi tham chiếu hỏng và mọi xung đột phím.
4. Các kiểu nằm trong `lotus.pad`, generic theo `S` và `M`, và chỉ dùng `lotus.api`. Khi có chương trình thứ
   hai cần đến, chúng chuyển sang `lotus.api` nguyên vẹn.
5. Cách điều phối không đổi. View vẫn gắn binding `onKey`, runtime vẫn đẩy phím từ focus lên trên, và item
   menu vẫn bấm phím tắt. Không đụng đến `lotus.api`, `lotus.core` hay `lotus.desktop`.

## Các kiểu

Cả bốn đều là record bất biến (theo bảng của `paradigm-choice`: dữ liệu và hàm thuần).

### `Command<S, M>`

```java
record Command<S, M>(Command.Id id, String title, String category, Command.Action<S, M> action)

record Id(String value)                  // "file.save": lower-case words joined by dots, at least two
sealed interface Action<S, M> permits Send, Press
record Send<S, M>(Function<? super S, Optional<M>> message)   // empty: disabled in this state
record Press<S, M>(String keystroke)                         // the focused text field does the work

static Command<S, M> send(String id, String title, String category, M message)       // always enabled
static Command<S, M> when(String id, String title, String category,
                          Function<? super S, Optional<M>> message)
static Command<S, M> press(String id, String title, String category, String keystroke)
Optional<M> message(S state)    // Send: the function; Press: empty
boolean enabled(S state)        // Send: the message is present; Press: always
```

Message phụ thuộc vào state vì một số phím hiện nay đã như vậy. ⌘N gửi `NewSession` ở view agent và
`NewDoc` ở editor, ⌥⌘T đóng các tab khác tab đang mở, và F2 đổi tên file đang mở. Một hàm trả về
`Optional<M>` gộp "có bật không" và "message là gì" thành một sự thật duy nhất. Nếu tách riêng một
predicate `enabled` thì lệnh bị tắt vẫn phải tính ra một message, và code hiện tại cho thấy hậu quả: F2 khi
không có file nào mở sẽ gửi `PanelClose`, chỉ vì `onKey` cần một message nào đó.

`Press` tồn tại vì runtime nắm việc soạn text. Undo, Cut, Copy, Paste, Select All và các lệnh dòng của task
1.12 là `EditKeys` trong `lotus.core`, không phải message. Menu Edit và menu chuột phải của editor đã gọi
được chúng bằng cách bấm phím tắt của chúng (`Menu.edit()`, `MenuEntry.presses`). Đăng ký chúng thành lệnh
`Press` đưa chúng vào thanh menu, palette và phần kiểm tra xung đột mà không phải bịa ra message cho chúng.

### `Keymap`

```java
record Keymap(List<Keymap.Rule> rules)           // no two rules share a context and keys

record Context(String name)                       // Context.APP is "app"; later "vim.normal", "composer"
record Keys(List<String> strokes)                 // "ctrl-k ctrl-s", each stroke in normal form
static Keys Keys.parse(String text)               // strokes split on spaces; throws on an unknown key
List<Keystroke> Keys.resolve(Platform platform)
sealed interface Rule permits Bind, Unbind
record Bind(Context context, Keys keys, Command.Id command)
record Unbind(Context context, Keys keys)
sealed interface Match permits Run, Pending, None // Run(Command.Id)

static Keymap empty()
static Keymap of(List<Rule> rules)                // throws if two rules share a context and keys
static Bind bind(Context context, String keys, String command)
static Unbind unbind(Context context, String keys)
Keymap then(Keymap over)                          // over's rules win
List<Bind> bindings()                             // the Bind rules, in order
Optional<Keys> first(Context context, Command.Id command)   // the first one-stroke binding
Match match(Platform platform, List<Context> active, List<Keystroke> typed)
List<String> conflicts(Platform platform)
```

Mỗi lần bấm phím được giữ ở dạng ký hiệu (`mod` vẫn là `mod`), vì view không biết nền tảng; runtime mới
quy đổi `mod` khi phím tới, giống `onKey` hiện nay. `Keys` viết mỗi lần bấm theo một dạng chuẩn: modifier
theo thứ tự `mod ctrl alt shift cmd`, gộp các tên khác (`option` thành `alt`, `command` thành `cmd`), rồi
đến token của chính phím đó. Nhờ vậy `shift-mod-k` và `mod-shift-k` là cùng một tổ hợp phím, và luật của
người dùng viết theo cách nào cũng thay được luật mặc định viết theo cách kia.

`then` thay tại chỗ mỗi luật của key map gốc mà lớp chồng cũng có cùng context và phím, rồi nối thêm các
luật còn lại của lớp chồng. Một `Unbind` vẫn ở lại trong kết quả kể cả khi nó không gỡ gì, để `then` có
tính kết hợp. Người dùng muốn chuyển Save từ ⌘S sang ⌘⇧X sẽ viết hai luật, `Unbind(app, mod-s)` và
`Bind(app, mod-shift-x, file.save)`. Trình sửa key map của VS Code và Zed cũng ghi đúng hai mục như vậy.

`match` đi qua các context đang hoạt động từ trong ra ngoài. Ở mỗi context, binding khớp chính xác trả về
`Run` (binding đầu tiên theo thứ tự luật, và trước mọi binding dài hơn), binding mà `typed` là phần đầu của nó trả về `Pending`, còn không thì đi tiếp ra ngoài. Không khớp gì
thì trả về `None`. Phím hiện nay đều là một lần bấm và đi qua `onKey`; `match` có mặt để phục vụ chuỗi phím
(`g g` của Vim, `ctrl-k ctrl-s` kiểu Emacs), và có một luật ràng hai cách này với nhau.

`conflicts(platform)` báo hai binding trong cùng một context có phím trùng nhau, hoặc phím của cái này là
phần đầu của cái kia, sau khi đã quy đổi `mod` cho nền tảng đó. `mod-g` và `ctrl-g` khác nhau khi viết ra
nhưng đụng nhau trên Windows và Linux.

### `MenuBar`

```java
record MenuBar(List<MenuBar.Menu> menus)
record Menu(String title, List<Item> items)
sealed interface Item permits Ref, Renamed, Separator
record Ref(Command.Id command)                    // shows the command's title
record Renamed(Command.Id command, String label)  // shows label instead
```

Thanh menu là một bố cục gồm các id lệnh, tách khỏi bản thân các lệnh. Một lệnh có thể nằm ở hai menu, và
`Renamed` dùng cho menu đặt tên riêng cho lệnh ở vị trí đó. Menu Agent hiện có "New Session", menu File có
"New (Session or File)", và cả hai đều bấm ⌘N.

### `CommandRegistry<S, M>`

```java
record CommandRegistry<S, M>(List<Command<S, M>> commands)   // unique ids, in order

static CommandRegistry<S, M> of(List<Command<S, M>> commands) // throws on a repeated id
Optional<Command<S, M>> find(Command.Id id)
List<Key<M>> keys(Keymap keymap, Keymap.Context context, S state)  // record Key<M>(String keystroke, M message)
List<lotus.api.Menu> menus(MenuBar bar, Keymap keymap)
List<Command<S, M>> palette(String query)
List<String> problems(Keymap keymap, MenuBar bar, Platform platform)
```

`keys` trả về, theo thứ tự trong key map, mọi binding một lần bấm trong `context` mà lệnh của nó là một
lệnh `Send` đã đăng ký và đang bật ở `state`, kèm message của nó. View gắn chúng lên box:
`for (var k : registry.keys(keymap, APP, m)) box = box.onKey(k.keystroke(), k.message());`.

`menus` biến mỗi `Ref` và `Renamed` thành một `lotus.api.Menu.Command` bấm một phím tắt. Với lệnh `Press`
đó là phím tắt của chính lệnh; với lệnh `Send` đó là `keymap.first(APP, id)`. Item nào không quy đổi được
(id lạ, lệnh `Send` không có binding một lần bấm trong `app`) sẽ bị bỏ ra, và `problems` nêu tên nó.

`palette` so chuỗi tìm, đã chuyển chữ thường và cắt khoảng trắng, như một dãy con của
`category + ": " + title`. Nó xếp trước các tiêu đề bắt đầu bằng chuỗi tìm, rồi đến tiêu đề chứa chuỗi tìm,
rồi các lệnh mà nhóm cộng tiêu đề chứa chuỗi tìm (`find reg` cho Find: Regular Expression), rồi phần còn lại,
và giữ thứ tự của registry trong cùng một hạng (các bậc là `Search.tier`, dùng chung với quick open và
các picker ký hiệu). Chuỗi tìm rỗng trả về mọi lệnh theo thứ tự registry. Lọc bỏ lệnh bị tắt là việc của
nơi gọi (task 2.4), vì `palette` không thấy state.

`problems` trả về mỗi lỗi một dòng dễ đọc:

- một luật trong key map nhắc tới lệnh chưa đăng ký;
- một luật trong key map gán cho lệnh `Press` (ô text giữ phím đó, nên binding sẽ không bao giờ chạy);
- hai binding xung đột trên `platform` (`Keymap.conflicts`);
- một binding `app` dùng phím tắt của một lệnh `Press`, nên ô text đang focus sẽ nuốt mất nó;
- một item menu nhắc tới lệnh chưa đăng ký;
- một item menu nhắc tới lệnh `Send` không có binding một lần bấm trong `app`.

## Các luật

Mỗi luật là một property jqwik trong `KeymapLawsTest` hoặc `CommandRegistryLawsTest`.

| Luật | Phát biểu |
|---|---|
| Phần tử đơn vị của phép chồng | `Keymap.empty().then(k).equals(k)` và `k.then(Keymap.empty()).equals(k)`: key map người dùng rỗng không đổi gì |
| Tính kết hợp của phép chồng | `a.then(b).then(c).equals(a.then(b.then(c)))` |
| Lớp chồng thắng | với mọi tổ hợp phím `t` trong một context, lệnh mà `a.then(b)` chạy cho `t` (hoặc không lệnh nào) là của `b` khi `b` có luật cho `t`, nếu không thì của `a`. `Pending` còn tùy vào các binding dài hơn còn lại ở cả hai, nên toàn bộ câu trả lời của `match` chỉ bằng của bên sở hữu khi không bên nào bind một chuỗi bắt đầu bằng `t` |
| Dạng chuẩn | `Keys.parse(k.toString()).equals(k)`; hai cách viết của cùng một tổ hợp phím parse ra bằng nhau |
| Mỗi tổ hợp phím một luật | `Keymap.of` ném lỗi khi hai luật có cùng context và phím, dù viết theo cách nào |
| Tra cứu khớp binding | khi không có xung đột, mọi binding `b` cho `match(p, [b.context], b.keys) == Run(b.command)` và mọi phần đầu thực sự của `b.keys` cho `Pending` |
| Context trong cùng thắng | binding ở context đang hoạt động trong cùng che binding cùng phím ở các context ngoài hơn |
| Tìm ra xung đột | hai binding trong một context có phím đụng nhau trên `p` xuất hiện trong `conflicts(p)`; binding ở hai context khác nhau thì không bao giờ |
| Phím quy đổi được | mọi phím từ `registry.keys(keymap, c, s)` là một binding một lần bấm trong `c` của một lệnh `Send` đã đăng ký, và message của nó là `command.message(s)`; mọi binding như vậy đang bật đều có mặt |
| Menu quy đổi được | khi `problems` rỗng, `menus` có đủ tiêu đề của thanh menu và mỗi `Ref` hoặc `Renamed` một item, nhãn đúng như bố cục ghi, và phím tắt của mỗi item chạy đúng lệnh của nó (`match` cho `Run(id)`, hoặc đó là phím tắt của `Press`) |
| Tìm ra lỗi | id lạ trong key map hoặc thanh menu xuất hiện trong `problems`, có nêu tên |
| Palette là tập con | `palette(q)` chỉ chứa lệnh đã đăng ký, mỗi lệnh một lần |
| Palette ổn định | lệnh cùng hạng giữ thứ tự registry; chuỗi tìm rỗng trả về mọi lệnh theo thứ tự registry |
| Palette thu hẹp | `palette(q + c)` nằm trong `palette(q)` |

Bảng của chính Lotuspad thêm một test dựa trên ví dụ: trên mọi nền tảng, `problems` của registry, key map
và thanh menu thật đều rỗng.

## Các kiểu đặt ở đâu

`lotus.api` chứa `Menu`, `Keystroke` và `Handler.OnKey`, nên registry đặt cạnh chúng cũng hợp. Tạm thời nó
chưa vào đó. Lotuspad là chương trình duy nhất có thanh menu hay palette (`lotus.examples` không có cả hai),
và `java-api-design` nói API public là lời hứa mãi mãi. Code trong `lotus.pad` thì đổi thoải mái. Các kiểu
generic theo `S` và `M` và chỉ import `lotus.api` với `java.base`, nên chuyển chúng đi chỉ là đổi tên
package.

`lotus.kit` là design system: token và component. Giao diện của palette (task 2.4) vẫn nằm trong `lotus.pad`
(`Palette`, `Picking`): danh sách của nó dựng từ component của kit, còn ô nhập dùng chung với các picker ký
hiệu cần một editor bắt phím, thứ kit chưa có component. Model lệnh cũng không thuộc về kit.

## Các task sau gắn vào thế nào

**2.4, command palette (đã xây, `Palette`).** Một lớp `ui.stack` phủ lên cả hai view (xếp sau các menu, nên
chạy được cả ở view Agent vốn không có thanh bar). State của nó, `Palette.State`, gồm thanh đang mở (chuỗi
gõ và dòng được chọn) và các lệnh đã chạy từ palette trong lần chạy app này, mới nhất trước, tối đa năm,
không ghi ra đĩa; nó nằm trong `Code.State` cạnh state của picker ký hiệu, nên các lời gọi constructor của
`Pad.Model` không đổi. Các dòng là `Palette.listed(registry, state, recent, typed)`, một hàm thuần: các lệnh
`Send` của registry có message trong state (lệnh bị tắt thì bỏ ra, như câu hỏi mở đã cho phép), trừ chính
palette, mỗi lệnh một lần. Ô rỗng bắt đầu bằng các lệnh vừa chạy mà còn chạy được, rồi đến thứ tự registry.
Chuỗi gõ giữ thứ hạng của `registry.palette(query)`, nên nhóm cũng được tính. Mỗi dòng hiện nhóm, tiêu đề và
`keymap.first(APP, id)` dưới dạng `Keystroke.label(platform)` (⇧⌘P trên macOS, Ctrl+Shift+P ở nơi khác); lệnh
có nhiều phím hiện phím đầu. Enter hoặc một cú click gửi message của lệnh cho state hiện tại qua
`Pad.update`, như phím của nó, rồi đóng thanh; Escape đóng và không đổi gì. Ô nhập và cửa sổ các dòng đi theo
dòng được chọn là `Picking`, dùng chung với các picker ký hiệu.

Các lệnh `Press` không được liệt kê. Phím bấm đi tới node đang focus, và ô nhập của chính palette là node
đang focus cho đến khi lớp của nó biến mất; không có `Effect` hay `Cmd` nào bấm phím thay cho chương trình
sau một khung hình, nên không gửi được phím tới editor đã có focus trước đó. Focus thì tự quay lại: khi ô
của thanh rời cây, runtime focus lại node `autofocus` đầu tiên (editor, hoặc ô soạn ở view Agent). Muốn liệt
kê Undo, Copy và các lệnh còn lại cần một `lotus.api.Cmd` hoặc `Interaction.Effect` mới bấm phím cho node
đang focus (câu hỏi mở 8). Chỉ lần chạy từ palette được tính là gần đây: một phím gửi message trần, không có
id lệnh để ghi lại.

**2.5, key map của người dùng (đã làm, xem `UserKeys`; nó được giữ trong model thay vì trong `Prefs`, vì là một file riêng).** Parse `~/.lotuspad/keymap` thành một `Keymap` ở biên (một `Result`, không
bao giờ là exception, có luật round-trip), giữ nó trong `Prefs`, và dùng `defaults.then(user)` ở mọi chỗ
hiện đang dùng key map mặc định. Hiện `problems` của key map đã gộp trong phần cài đặt. Thanh menu native
chỉ được cài một lần khi khởi động, nên phím đã đổi chỉ tới menu sau khi khởi động lại, trừ khi
`lotus.desktop` học được cách cài lại menu.

**2.10, chế độ Vim.** Mode là context: `vim.normal`, `vim.insert`, `vim.visual`, đặt trong cùng khi Vim
bật. Chuỗi phím là `Keys` có nhiều lần bấm, và `match` đã trả lời được `Pending`. Thứ Vim còn thiếu nằm ở
runtime: một cách để editor ở normal mode chuyển các lần bấm chưa gán cho chương trình thay vì gõ chúng ra,
và một chuỗi phím đang chờ giữ trong model kèm thời gian chờ (`Cmd.after`). Số đếm (`3dd`) thuộc về máy
trạng thái riêng của Vim, nó sẽ chạy lệnh ba lần.

**6.2, slash command.** Slash command là cách kích hoạt thứ ba, bên cạnh phím và item menu: một bảng từ tên
(`/compact`) sang `Command.Id`, do ô soạn đọc. Lệnh tùy chỉnh nạp từ file trở thành lệnh `Send` có message
mang theo prompt, được thêm vào registry khi đọc thư mục. Slash command nhận tham số thì gửi một message
`Harness` kèm tham số; registry không mô hình hóa tham số.

**7.4, extension.** Một extension đóng góp các giá trị: lệnh, luật key map và item menu. Id lệnh của nó bắt
đầu bằng tên của chính nó (`ext.prettier.format`), được kiểm tra ở biên nơi extension được nạp, nên id lặp
không bao giờ tới được `CommandRegistry.of`. `Pad.Msg` là sealed nên không thêm record mới được, vì vậy
message của lệnh extension là một record chung như `Extensions.Run(Command.Id)`, được shell chuyển tới
extension.

**Các nhánh merge trước nhánh này.** Chúng được gom trên `integrate/haiku-batch`. `task/go-to-line` thêm
item "Go to Line…" vào menu Find và một binding gốc `ctrl-g`. Trong registry, đó là
`Command.send("find.go-to-line", "Go to Line…", "Find", new Pad.GoToLineShow())`, một luật
`bind(APP, "ctrl-g", "find.go-to-line")` và một `MenuBar.item` trong menu Find sau một dấu phân cách. Khi đó
luật xung đột sẽ fail trên Windows và Linux, nơi `mod-g` (Find Next) cũng là `ctrl-g`. Code hiện tại che lỗi
này vì `onKey` đầu tiên thắng, nên ở đó không gọi được Go to Line. `task/lsp-requests` thêm ba phím gốc,
`mod-f12`, `alt-f12` và `shift-mod-space`, tức là thêm ba lệnh `Send`. `task/line-commands` thêm phím editor
trong `EditKeys` và không thêm item menu nào. Chúng trở thành lệnh `Press` (`edit.move-line-up` trên
`alt-up`, v.v.) để palette liệt kê được. Từ `b860af1` chúng chạy trên mọi nền tảng, trừ Join Lines
(`ctrl-j`) vẫn chỉ có trên macOS.

Hai commit chuyển đổi đã được thử trên `integrate/haiku-batch` (cherry-pick rồi bỏ đi). Các phép so menu và
phím, `LotuspadTest` và `CodeTest` đều qua với các phần thêm ở trên, còn test `problems` fail đúng một dòng:
`app: mod-g (find.next) and ctrl-g (find.go-to-line) are the same keys on WINDOWS`.

## Các phương án bị loại

| Phương án | Vì sao không |
|---|---|
| Phím tắt mặc định là một field của `Command` | Một lệnh có thể có nhiều phím (⌘F và ⌥⌘F đều mở Find), phím khác nhau theo context và sau này theo nền tảng, và key map của người dùng đằng nào cũng cần một định dạng. Một định dạng luật chung cho mặc định và người dùng, như Zed và VS Code làm |
| `enabled` là một predicate bên cạnh hàm message | Hai sự thật phải khớp nhau. Các fallback `PanelClose` cho F2 và ⌥⌘T tồn tại vì phím bị tắt vẫn phải nêu ra một message |
| Lệnh là các record `Msg` liệt kê trong một bảng | Nhiều message phụ thuộc vào state (`CloseOthers(active)`), việc soạn text của runtime không có message, và extension không thêm record vào một `Msg` sealed được |
| Một đường điều phối mới: `Handler.OnCommand`, hoặc item menu gửi id lệnh | Phải sửa `lotus.api`, `lotus.core` và `lotus.desktop`, trong khi cơ chế đẩy phím lên của `onKey` đã điều phối được rồi. Đáng làm khi menu cần hiện item bị tắt hoặc theo key map đổi lúc đang chạy |
| Đưa các kiểu vào `lotus.api` ngay | Mới có một chương trình dùng. Chuyển khi có chương trình thứ hai |
| Key map đánh khóa bằng `Keystroke` đã quy đổi | View sẽ cần biết nền tảng, thứ thuộc về runtime. Test headless chạy như macOS trên mọi máy |

## Chuyển đổi

Commit cuối chuyển Lotuspad sang registry mà không đổi hành vi nào. `PadCommands` giữ registry, key map
mặc định và thanh menu. `PadView.keys` hỏi registry để lấy các binding `onKey`, và `Lotuspad.MENUS` trở
thành `REGISTRY.menus(MENU_BAR, KEYS)`. Một test so menu suy ra với danh sách viết tay cũ, và các binding
gốc với các binding cũ ở view agent, view editor, khi có và khi không có file đang mở. Menu chuột phải không
chuyển. Item của chúng tác động lên đối tượng được click, không phải đối tượng đang active, và lấy phím tắt
từ key map sẽ làm đổi những gì chúng hiện (xem các câu hỏi mở).

## Câu hỏi mở cho người điều phối

1. Sau khi `task/go-to-line` merge, `ctrl-g` và `mod-g` đụng nhau trên Windows và Linux, và test xung đột
   fail. Chọn một phím mặc định khác ở đó, hoặc cho key map mặc định là một hàm của nền tảng. Đã chốt khi
   merge các nhánh: Go to Line là `mod-l` trên mọi nền tảng, và test xung đột đã qua.
2. Join Lines (`ctrl-j`) chỉ có trên macOS trong `EditKeys`. Chỉ đăng ký nó ở đó (một registry dựng theo
   nền tảng), hoặc cho nó một phím trên mọi nền tảng.
3. F2 khi không có file mở và ⌥⌘T khi không có tab gửi `PanelClose`, làm đóng panel đang mở. Bản chuyển
   đổi giữ nguyên điều đó. Cho chúng thành bị tắt (message rỗng) chỉ là sửa một dòng trong `PadCommands`
   cho mỗi cái.
4. Agent → New Session bấm ⌘N, nên ở view editor nó mở một file mới. Bản chuyển đổi giữ nguyên điều đó.
5. Menu chuột phải hiện phím tắt không ai gán (⌥⌘N, ⌥⌘C, ⌥⇧⌘C) và ký hiệu macOS trên mọi nền tảng. Lấy
   chúng từ `keymap.first(...)` sửa được cả hai, và làm đổi những gì menu hiện.
6. Key map của người dùng chỉ tới thanh menu native sau khi khởi động lại, và thanh menu không làm mờ được
   lệnh bị tắt. Cả hai cần `lotus.desktop` dựng lại menu từ chương trình, một thay đổi nên xếp lịch cùng
   2.5.
7. Lệnh `Press` chưa gán lại được cho tới khi `EditKeys` trở thành dữ liệu trong `lotus.core`. Tới lúc đó,
   `problems` báo lỗi cho luật người dùng gán một lệnh như vậy.
8. Palette không liệt kê các lệnh `Press` (Undo, Redo, Cut, Copy, Paste, Select All), vì chưa có gì cho
   chương trình bấm một phím cho ô sẽ có focus khi lớp của chính nó đóng. Một `Cmd` hoặc `Effect` bấm phím
   sau khung hình kế tiếp, trong `lotus.api` và `lotus.core`, sẽ cho phép liệt kê chúng.

## Cập nhật (2026-12-03): chuỗi phím, phím theo nền tảng và ngữ cảnh

Thiết kế ở trên vẫn đúng, với các thay đổi sau ([keymap-zed.vi.md](keymap-zed.vi.md) có bảng):

- `keys` trả về mọi binding trong một ngữ cảnh, một nét hay một chuỗi (`Box.onKey("mod-k mod-s", ...)`); runtime chờ phần
  còn lại (`lotus.core.Chords`). `problems` vẫn báo xung đột giữa một binding và phần đầu của binding khác trong một ngữ cảnh.
- Bảng phím mặc định được dựng cho một nền tảng, `PadCommands.keys(platform)`, từ một bảng duy nhất `ZedKeys`; `Command.Press`
  có một nét cho mỗi nền tảng (rỗng khi editor không có phím).
- Phím có ngữ cảnh là các hộp: `app`, `agent`, `terminal`, `git`. Một mục menu chỉ cần binding một nét trên macOS, nền tảng
  duy nhất có thanh menu. `Keymap.shown` và `shownAnywhere` cho phím để viết cạnh một lệnh: binding một nét đầu tiên, nếu
  không thì chuỗi đầu tiên, như `⌘K ⌘S`.
