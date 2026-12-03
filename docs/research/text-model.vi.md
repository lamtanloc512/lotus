# Mô hình văn bản của trình soạn thảo

> Bản tiếng Anh cho agent: [text-model.md](text-model.md).

Task 1.1 của kế hoạch Lotuspad (epic E1): chọn cấu trúc chứa văn bản của editor, quyết định `onChange`
mang gì, và viết các luật. Tháng 12 năm 2026. Các kiểu nằm trong `lotus.api` (`Rope`, `Delta`, `Change`),
luật của chúng là property test (`RopeLawsTest`, `DeltaLawsTest`). Task 1.1 không chuyển nơi gọi nào.
Task 1.2 đặt cây vào trong `Rope` (mục 7).

## Code hiện nay làm gì

Ở mọi tầng, văn bản là một `String`, nên mỗi phím gõ tốn thời gian và bộ nhớ tỉ lệ với cả file:

- `Node.Editor` giữ văn bản dạng `String`, và `onChange` nhận nguyên chuỗi mới. `Pad.Edit(String)` của
  Lotuspad lưu nó vào `Pad.Doc.text`.
- `Interaction.areaEdited` so văn bản cũ và mới bằng `String.equals`, rồi gửi chuỗi mới. Undo giữ tới 1000
  bản chụp `TextEdit` nguyên vẹn, mỗi bản một bản sao văn bản.
- `Lines.of(edit.shown())` dựng lại chỉ mục dòng bằng cách quét văn bản. `Editors.view`, `reveal`, `clamp`,
  `caretRect`, `Interaction.refresh` và `areaEdited` đều làm vậy, nhiều lần mỗi khung hình. `Editors.maxX`
  còn duyệt mọi dòng mỗi khung hình để tìm dòng dài nhất.
- `Highlights.rows` tìm dòng đầu tiên bị đổi bằng `Arrays.mismatch(memo.toCharArray(), text.toCharArray())`,
  sao chép cả hai văn bản mỗi khung hình.
- `LspClients` gửi nguyên văn bản mỗi lần đổi (`TextDocumentContentChangeEvent(text)`).
- `Disk.MAX_BYTES` từ chối file lớn hơn 16 MB.

## Quyết định trong năm dòng

1. Văn bản là một `Rope`: cây cân bằng bất biến gồm các khúc, chia sẻ các cây con không đổi giữa các phiên
   bản. Task 1.1 giao một bản tham chiếu dựa trên `String`; task 1.2 đặt cây vào bên trong lớp.
2. `onChange` mang một `Change`: văn bản trước, một `Delta`, và văn bản sau.
3. Một `Delta` là danh sách thay thế `(from, to, text)` đã sắp xếp trên văn bản trước, ở dạng chuẩn. Nó
   áp dụng được, ghép được (`then`), đảo được và ánh xạ được vị trí.
4. Vị trí đếm theo đơn vị mã UTF-16, như trong `String`, `TextRange` và mã hoá mặc định của LSP. Dòng chỉ
   ngắt ở `'\n'`.
5. Task 1.4 chuyển nơi gọi trong tám bước. `ui.editor(String, ...)` ở lại làm adapter đến bước cuối, bước
   đó xoá nó.

## 1. Cấu trúc: rope bền vững

Rope là một cây cân bằng (B-tree, mỗi nút khoảng 8 đến 16 con) có lá là các khúc văn bản bất biến, mỗi
khúc khoảng 512 đến 2048 đơn vị UTF-16. Mỗi nút lưu sẵn bản tóm tắt cây con của nó, gồm độ dài, số `'\n'`,
và `String.hashCode` của nội dung (hash của một phép nối tính được từ hash và độ dài của các phần). Các
bản tóm tắt kết hợp được theo luật kết hợp, nên `lineOf`, `lineStart`, `charAt`, `slice`, `concat` và
`replace` đều chạy trong O(log n). Một lần sửa dựng O(log n) nút mới và dùng chung phần còn lại với phiên
bản trước. Nhờ vậy undo giữ phiên bản cũ với giá bằng số nút đã đổi. View giữ được văn bản trong state, và
một `Cmd` ở luồng khác đọc được một phiên bản trong lúc người dùng gõ, vì trong rope không gì thay đổi cả.

| Phương án | Vì sao không |
|---|---|
| Một `String` (hiện nay) | Mỗi lần sửa sao chép cả file. Mỗi nơi dùng lại quét nó từ đầu. |
| Piece table (piece tree của VS Code) | Nó ghi thêm vào một add-buffer mà mọi phiên bản dùng chung. Buffer đó là state khả biến giấu trong một giá trị, nên đọc từ luồng khác phải cẩn thận. Piece table bền vững vẫn cần một cây cân bằng trên các piece kèm tóm tắt dòng, tức là một rope có lá trỏ vào buffer. Điểm mạnh chính của nó, mở file mà không sao chép, không dùng được ở đây, vì đằng nào ta cũng giải mã UTF-8 sang UTF-16 khi đọc. |
| Gap buffer (Emacs) | Khả biến. Chỉ nhanh quanh một điểm, nên chống lại nhiều con trỏ ở xa nhau. Phiên bản cũ là bản sao đầy đủ. |
| Mảng dòng bền vững | Truy cập dòng trực tiếp, nhưng một file minified 10 MB là một dòng, và mỗi lần sửa nó sao chép 10 MB. Muốn chặn điều đó phải chia khúc trong dòng, tức là lại thành rope. |
| Sum tree tổng quát (`SumTree` của Zed) | Cùng ý tưởng, tổng quát hoá theo kiểu tóm tắt. Hiện một kiểu tóm tắt là đủ. Display map (1.7) có thể cần cây tổng quát; tách nó ra lúc đó không đổi kiểu public nào. |

Task 1.1 giao một `Rope` dựa trên `String` (một `String` và một `int[]` các điểm bắt đầu dòng, mỗi lần
sửa tốn O(n)) làm **bản cài đặt tham chiếu**. Task 1.2 thay phần bên trong lớp, giữ nguyên các phương
thức public, độ phức tạp mục tiêu ghi trên từng phương thức, cùng `RopeLawsTest` và `DeltaLawsTest`. Lớp
cũ còn lại trong thư mục test với tên `StringRope`, để benchmark đo cây so với nó. Mục 7 nói đã dựng gì.
Không khúc nào kết thúc giữa hai nửa của một cặp surrogate, để nếu sau này thêm số code point cho mỗi khúc
thì con số vẫn chính xác.

## 2. `onChange` mang gì: một `Change`

```java
public final class Change {            // chỉ dựng bằng Change.of(before, delta)
    Rope before(); Delta delta(); Rope after();
}

public record Delta(int lengthBefore, List<Replace> replacements) {
    public record Replace(int from, int to, Rope text) {}
    public enum Bias { BEFORE, AFTER }
    static Delta identity(int length);
    static Delta replace(int length, int from, int to, Rope text);
    static Delta diff(Rope before, Rope after);
    Rope apply(Rope text);
    Delta then(Delta next);
    Delta invert(Rope before);
    int map(int offset, Bias bias);
    int lengthAfter(); boolean isIdentity();
}
```

Chương trình giữ `change.after()`. Nơi làm việc theo từng lần sửa (language server, parser tăng dần, undo)
đọc `change.delta()` và tính vị trí trong `change.before()`. `Change.of` tính `after` từ hai thứ kia, nên
ba thứ không thể lệch nhau. Dựng `Change` theo cách khác thì không biên dịch được.

Nếu chỉ gửi văn bản mới, mọi nơi dùng phải diff hai văn bản để biết cái gì đổi, đúng phần việc O(n) mà
task này bỏ đi. Nếu chỉ gửi delta, chương trình phải áp nó lên văn bản nó đang giữ. Nếu chương trình đã
đổi văn bản đó trong lúc ấy (đọc lại từ đĩa, thay tất cả), delta không còn khớp, và chương trình hoặc lỗi
hoặc làm hỏng văn bản. Có `after` trong thông điệp thì chương trình không phải áp gì. Khi cần, nó so
`change.before()` với văn bản của nó theo tham chiếu.

**Dạng chuẩn.** Hàm dựng không sắp xếp gì. Nó từ chối các thay thế sai thứ tự, chồng nhau hoặc vượt quá
`lengthBefore`. Nó bỏ các thay thế rỗng (không xoá gì, không chèn gì) và gộp các thay thế chạm nhau. Sau
đó, hai delta giữ cùng những ký tự của văn bản cũ và đặt cùng văn bản vào giữa chúng thì bằng nhau như
record. Tính kết hợp của `then` và `invert(invert(d)) == d` đúng theo nghĩa bằng nhau, không chỉ cho cùng
kết quả. Một delta chứa được nhiều thay thế, nên gõ ở năm con trỏ, hay thay tất cả, là một delta và một
bước undo.

Một danh sách public các bước retain, delete, insert (Quill, ot.js) mang cùng thông tin. Danh sách thay
thế dễ đọc hơn và khớp một-một với range của LSP. `then` dùng các bước retain, delete, insert bên trong
lớp.

**Bias.** `map(offset, bias)` dời con trỏ, đầu vùng chọn hay một đánh dấu qua một lần sửa. Văn bản chèn
đúng tại vị trí đó nằm sau nó với `BEFORE` và trước nó với `AFTER`. Vị trí nằm hẳn bên trong vùng bị thay
đi về đầu hoặc cuối văn bản mới tuỳ bias. Vị trí ở đầu vùng bị thay đi về đầu, ở cuối vùng đi về cuối. Đây
là quy tắc của CodeMirror 6.

## 3. Vị trí, dòng và vị trí LSP

Vị trí đếm đơn vị mã UTF-16. `String`, `TextRange`, `Position.index`, `Highlighter.Token`, `Graphemes`
và `Lsp.Pos.character` đã đếm như vậy, các API văn bản của Skija và mã hoá vị trí mặc định của LSP cũng
thế. Đếm theo code point sẽ đặt một phép chuyển đổi ở mỗi ranh giới đó. Rope chứa được mọi dãy `char`,
như `String`. Con trỏ nằm trên ranh giới grapheme vì `TextEdit` và `Graphemes` giữ nó ở đó. Rope không
ép điều này.

Dòng chỉ ngắt ở `'\n'`. `Disk.read` và `TextEdit.cleanLines` đã đổi `\r\n` và `\r` thành `\n`, còn
`Pad.Doc.eol` nhớ file dùng kiểu nào. Một `'\r'` trong rope là ký tự thường. Văn bản có `k` dấu ngắt dòng
thì có `k + 1` dòng. Vị trí của một dấu ngắt dòng thuộc về dòng mà nó kết thúc.

Chỉ mục dòng nằm trên `Rope`: `lineCount()`, `lineOf(offset)`, `lineStart(line)`, `lineEnd(line)` (trước
dấu ngắt) và `offsetOf(line, column)`. Một vị trí LSP `(line, character)` đúng bằng
`(lineOf(o), o - lineStart(lineOf(o)))`, không cần chuyển đổi. `offsetOf` kẹp giá trị như `Lsp.index`.
Cột quá cuối dòng cho cuối dòng, dòng quá dòng cuối cho cuối văn bản. Server nào thoả thuận vị trí UTF-8
hay UTF-32 (`positionEncoding` của LSP 3.17) chỉ cần chuyển đổi trong một dòng, bằng cách cắt dòng đó ra
rồi đếm. Cột hiển thị (tab, ký tự rộng) không phải vị trí. Chúng ở lại `lotus.core.Lines` và sẽ sang
display map (1.7).

Độ dài là `int`, nên một văn bản chứa tối đa 2^31 − 1 đơn vị UTF-16 (2 GB ASCII, 4 GB bộ nhớ).

## 4. Các luật

Mỗi luật là một test `@Property`, chạy 1000 lần mỗi lần build. Cả 30 đã qua một lần với 20.000 lần thử
mỗi luật.

| Luật | Test |
|---|---|
| `of(s).toString().equals(s)`; `length` và `charAt` khớp với chuỗi | `RopeLawsTest.ofThenToStringGivesTheStringBack` |
| `concat` có tính kết hợp, `empty()` là phần tử đơn vị, độ dài cộng lại | `concatIsAssociative`, `emptyIsTheIdentityOfConcat`, `lengthIsAdditive` |
| `t.slice(0, k).concat(t.slice(k, n)).equals(t)`; `slice` là `substring` | `slicesConcatenateBackToTheWhole`, `sliceIsSubstring` |
| Bằng nhau theo nội dung; `hashCode` là của chuỗi, dù rope dựng cách nào | `equalityIsByContentAndTheHashIsTheStrings` |
| `lineCount` hơn số `'\n'` một; nối hai văn bản thì nhập một dòng | `lineCountIsOneMoreThanTheLineBreaks`, `lineCountsAddLessTheJoinedLine` |
| Các dòng lát kín văn bản giữa các dấu ngắt; `lineOf(o)` là dòng có khoảng chứa `o` | `linesTileTheTextBetweenLineBreaks`, `lineOfIsTheLineWhoseRangeHoldsTheOffset` |
| `offsetOf(lineOf(o), o - lineStart(lineOf(o))) == o`, và `offsetOf` kẹp giá trị | `offsetOfInvertsLineAndColumn`, `offsetOfClampsPastALineAndPastTheText` |
| Chèn rồi xoá, hay thay rồi đặt lại đoạn cũ, là đồng nhất | `insertThenDeleteIsIdentity`, `replacingAndPuttingTheSliceBackIsIdentity` |
| Hàm dựng giữ dạng chuẩn và lũy đẳng | `DeltaLawsTest.theConstructorKeepsNormalForm` |
| `d.apply(t).length() == d.lengthAfter()` | `applyGivesTheLengthAfter` |
| `identity` không đổi gì và là phần tử đơn vị của `then` ở cả hai phía | `identityChangesNothing`, `identityIsAUnitOfThen` |
| `a.then(b).apply(t) == b.apply(a.apply(t))`; `then` có tính kết hợp | `thenAppliesOneAfterTheOther`, `thenIsAssociative` |
| `d.invert(t)` hoàn tác `d`; đảo hai lần được lại `d` | `invertUndoes`, `invertingTwiceGivesTheDeltaBack` |
| `a.then(b).invert(t) == b.invert(a.apply(t)).then(a.invert(t))` | `theInverseOfAThenBIsTheInverseOfBThenTheInverseOfA` |
| `map` đơn điệu theo từng bias, `BEFORE <= AFTER`, nằm trong độ dài mới; identity không dời gì | `mapIsMonotoneInRangeAndBeforeNeverPassesAfter`, `mapThroughIdentityStays` |
| Ký tự được giữ, ánh xạ với `AFTER`, rơi đúng vào chính nó | `aKeptCharacterMapsOntoItself` |
| Ánh xạ qua `a.then(b)` bằng ánh xạ qua `a` rồi `b`, với vị trí ngoài các thay thế đã ghép | `mappingThroughThenIsMappingThroughEachOutsideTheirReplacements` |
| `diff(a, b).apply(a) == b`, với nhiều nhất một thay thế | `diffTurnsOneTextIntoTheOther` |
| `Change.of(t, d).after() == d.apply(t)` | `aChangeHoldsTheTextAfterItsDelta` |

Luật ánh xạ không đúng bên trong các thay thế đã gộp. Lấy `"abc"`, xoá `b`, rồi thay `a` bằng `Z`. Khi
ghép lại, đó là một thay thế `ab` bằng `Z`. Vị trí 1 với `BEFORE` đi tới 1 qua hai bước, và tới 0 qua delta
đã ghép. CodeMirror cũng có khoảng hở này. Nó không ảnh hưởng undo, vì undo không ánh xạ qua bước đã gộp,
và test phủ mọi vị trí bên ngoài các vùng đã gộp.

## 5. Các task sau dựng trên nó thế nào

**Undo theo delta (1.3).** Một bước undo là `Step(Delta forward, Delta inverse, vùng chọn trước, vùng chọn
sau)`, với `inverse = forward.invert(before)`. Undo áp inverse lên rope hiện tại và gửi
`Change.of(current, inverse)`; redo làm tương tự với forward. Các lần gõ liên tiếp gộp bằng phép ghép, với
`forward = a.then(b)`, `inverse = b.invert(middle).then(a.invert(before))`. Luật nghịch đảo ở trên bảo đảm
inverse đã gộp đúng là inverse mà một bước đơn lẻ sẽ có. Bộ nhớ của một bước là phần văn bản nó chạm vào,
và inverse cắt văn bản của nó ra từ rope cũ, nên hoàn tác "chọn tất cả, xoá" trên file 500 MB không sao
chép gì. Văn bản do chính chương trình đổi (đọc lại, thay tất cả) thành một bước qua `Delta.diff`.

Đã làm (2026-12-03) thành `lotus.core.History`, một giá trị trong `Interaction.Area` của mỗi editor: các bước
giữ hai delta và vùng chọn trước và sau (mỗi cái một anchor và một caret), gõ trong vòng `History.JOIN` (một
giây) kể từ lần gõ trước thì gộp vào bước mới nhất, và giữ tối đa `History.LIMIT` (1.000) bước. Một lịch sử
mà bước kế tiếp không còn khớp độ dài văn bản thì không hoàn tác gì. Luật trong `HistoryLawsTest`: hoàn tác
một sửa đổi đã ghi cho lại văn bản và vùng chọn trước nó, làm lại cho lại những cái sau; hoàn tác mọi bước
của một chuỗi bất kỳ cho lại văn bản đầu, mỗi lần qua một trạng thái chuỗi đó đã đi qua, và làm lại tất cả
cho văn bản cuối.

**Nhiều vùng chọn (1.5).** Runtime giữ danh sách vùng chọn đã sắp xếp, mỗi vùng là một vị trí anchor và
một vị trí head. 1.5 phải gộp các vùng chồng hoặc chạm nhau trước. Khi đó gõ phím dựng một `Delta` với một
thay thế cho mỗi vùng chọn, và phép kiểm thứ tự của hàm dựng canh luật gộp. Sau mỗi delta, hai đầu của mỗi
vùng chọn dời bằng `map`: con trỏ vừa gõ dùng `AFTER`, để nó nằm sau văn bản của chính nó.

Đã làm (2026-12-03) thành `lotus.core.Selections`, một giá trị: các vùng gồm anchor và head, đã sắp xếp,
không chồng cũng không chạm nhau (hàm dựng từ chối mọi thứ khác; `Selections.of` tạo dạng chuẩn), và một vùng
chính. Vùng gộp quay theo hướng của vùng chính nếu nó chứa vùng chính, nếu không thì theo hướng của vùng đầu
tiên. `replace` và `type` dựng một `Delta` với một thay thế cho mỗi vùng và để một con trỏ sau mỗi chỗ;
`map` dời con trỏ với `AFTER` và giữ hai đầu của vùng chọn bên trong phần nó chọn. Luật trong
`SelectionsLawsTest`: dạng chuẩn đã sắp xếp, tách rời, luỹ đẳng và không phụ thuộc thứ tự đưa vào, và phủ đúng
phần đã phủ; vùng chính chứa vùng chính được đưa vào; gõ ở mọi vùng bằng gõ ở từng vùng, từ cuối lên; gõ dời
con trỏ như ánh xạ qua delta của nó; ánh xạ qua thay đổi rỗng không đổi gì.

**Nhiều con trỏ (1.6).** Đã làm (2026-12-03). `TextEdit` giữ một vùng chọn, vùng chính; trạng thái runtime của
editor (`Interaction.Area`) giữ các vùng còn lại bên cạnh (`extra`), nên mọi lệnh viết cho một vùng chọn vẫn
giữ nguyên. Hàm thuần `lotus.core.Multi` chạy lệnh đó ở từng vùng chọn trên cùng một văn bản và gộp các thay
đổi thành một `Delta` (một bước undo): thay đổi của mỗi kết quả được tìm bằng `Multi.located`, hàm đặt một thay
đổi mơ hồ (xoá một ký tự trong một dãy ký tự giống nhau) theo vị trí con trỏ sau nó, nên hai con trỏ trong `aa`
xoá đúng ký tự của mình; thay đổi chồng lên thay đổi trước bị bỏ, và hai vùng chọn trên một dòng cùng đổi dòng
đó như nhau thì chỉ đổi một lần. Phím trong editor: ⌘D (Ctrl+D) chọn từ ở con trỏ, rồi từng chỗ tiếp theo có
văn bản đang chọn, quay vòng; ⇧⌘L (Ctrl+Shift+L) chọn mọi chỗ; ⌥⌘↑ ⌥⌘↓ (Ctrl+Alt+↑ ↓) thêm con trỏ phía trên
hoặc dưới ở cột của con trỏ chính; Option-click thêm con trỏ, kéo với Shift-Option chọn theo cột
(`Multi.column`, theo cột hiển thị, dòng ngắn có con trỏ ở cuối); Escape và một cú click thường giữ lại vùng
chính. Gõ, dán, di chuyển (mỗi con trỏ giữ cột riêng khi ↑ ↓), xoá, Enter, Tab và Shift-Tab tác động ở mọi vùng
chọn; Copy nối các đoạn đã chọn bằng dấu xuống dòng, và dán một đoạn có số dòng bằng số vùng chọn thì đặt mỗi
dòng vào một chỗ; undo, các lệnh theo dòng, Go to Bracket và comment chỉ tác động lên vùng chính, và bộ gõ chỉ
soạn ở vùng chính. Lotuspad liệt kê bốn lệnh trong palette. Luật trong `MultiLawsTest`: với một
vùng chọn thì đúng là lệnh đó; gõ ở nhiều chỗ là `Selections.type`; các vùng chọn sau mọi lệnh ở dạng chuẩn và
nằm trong văn bản; thay đổi tìm được biến văn bản trước thành văn bản sau. `MultiCursorTest` thử phím và chuột.

**Display map (1.7).** Display map đổi dòng văn bản thành hàng trên màn hình, cho wrap và fold. Nó là hàm
thuần của rope, các fold, bề rộng wrap và cỡ tab. Delta cho biết các dòng bị chạm: từ
`before.lineOf(r.from())` tới `before.lineOf(r.to())` cho mỗi thay thế, ánh xạ sang văn bản mới. Các hàng
ngoài đó được giữ nguyên. Map này có lẽ là một cây thứ hai có tóm tắt gồm số hàng và hàng rộng nhất, việc
đó cũng bỏ được vòng quét mọi dòng mỗi khung hình của `Editors.maxX`. Không gì trong `Rope` cản chuyện
này. Nếu 1.7 cần sum tree tổng quát, có thể tách cây của 1.2 ra mà không đổi kiểu public nào.

Đã làm (2026-12-03) theo cách đơn giản hơn, cùng wrap (1.8) và folding (1.9). `lotus.core.DisplayMap` là một giá
trị làm từ chỉ mục dòng, các fold đang đóng và bề rộng wrap. Không có cả hai thì nó là ánh xạ đồng nhất: một hàng
là một dòng và mọi câu hỏi được trả lời từ chỉ mục dòng, nên editor không wrap, không fold thì không tốn gì. Ngược
lại nó giữ hai mảng, dòng và điểm đầu của mỗi hàng, dựng trong một lượt qua các dòng được hiện
(`DisplayMap.cached` giữ tám cái gần nhất theo instance văn bản, fold và bề rộng, vì mỗi khung hình hỏi nhiều lần);
một cây cập nhật theo delta để dành cho lúc file wrap quá dài cho lượt đó. Một dòng bị cắt sau khoảng trắng cuối
cùng còn vừa trong `wrap` cột hiển thị, hoặc chỗ hàng đầy khi không có khoảng trắng nào; không bao giờ cắt đôi một
ký tự, và con trỏ ở chỗ cắt thì nằm trên hàng bắt đầu ở đó. Một fold đóng (`DisplayMap.Fold(header, last)`) giữ
dòng header làm một hàng và ẩn phần còn lại. Editor (`Editors`) làm việc theo hàng: layout, cuộn, gutter (số dòng
chỉ ở hàng đầu của dòng), hình chữ nhật con trỏ và vùng chọn, ↑ ↓ và Page Up/Down theo hàng, điểm dưới con trỏ
chuột, guide, thanh diff ở gutter và minimap. Wrap là `editor.wrap(true)`, lấy bề rộng vùng chữ (không dưới 8 cột)
và tắt cuộn ngang. Luật trong `DisplayMapLawsTest`: không fold, không wrap thì hàng `r` là dòng `r`; các hàng của
một dòng được hiện ghép lại là dòng đó, dòng bị ẩn không có hàng; không hàng nào rộng hơn wrap trừ khi chỉ chứa một
ký tự; `rowOf` của điểm đầu một hàng là hàng đó và hàng tăng theo offset; một offset trở lại được từ hàng và cột
của nó. Hàng wrap bắt đầu ở mép trái vùng chữ, không theo thụt lề của dòng.

**Folding (1.9).** Đã làm (2026-12-03), theo thụt lề: `lotus.core.Folds` (thuần) nói một dòng là header của một
fold khi dòng không trống kế tiếp thụt sâu hơn, và fold chạy tới dòng thụt sâu hơn cuối cùng trước dòng không
trống đầu tiên không như vậy (dòng trống ở cuối nằm ngoài). Editor fold khi nó yêu cầu (`editor.folding(true)`) và
hiện số dòng: một chevron ở mỗi header, trong một cột riêng sau số dòng (mờ khi mở và chỉ hiện khi con trỏ ở trên gutter, chỉ
sang phải và luôn hiện khi đóng) mà một cú click bật tắt, một viên ba chấm sau chữ của header đang đóng mà một
cú click mở ra, và phím: ⌥⌘[ ⌥⌘] (Ctrl+Alt+[ và ]) đóng hoặc mở fold trong cùng ở
con trỏ, thêm Shift là mọi fold. Các fold đóng là trạng thái runtime trong `Interaction.Area.folds`, view không
thấy; mỗi lần sửa, undo, redo và văn bản do chương trình đặt ánh xạ chúng qua delta của nó (`Folds.map`): fold đi
theo các dòng của nó, và fold có dòng ẩn bị chạm thì mở ra. Con trỏ rơi vào dòng ẩn (vùng chọn, Go to Line, tìm
kiếm) mở các fold quanh nó, và đóng một fold trùm lên con trỏ thì đưa con trỏ về cuối header. Luật trong
`FoldsLawsTest`: mỗi fold `all` cho là fold `at` cho ở header của nó và chỉ ẩn dòng sâu hơn hoặc trống; sửa phía
trên một fold dời nó theo số dòng thêm vào; sửa bên trong phần fold ẩn thì mở nó. `WrapFoldTest` thử wrap và fold
trong editor, `FoldColumnTest` thử cột chevron. Lotuspad fold trong mọi editor code; "Wrap lines" trong Settings (`Prefs.wrap`, mặc định tắt) và
Toggle Word Wrap trong palette bật wrap, palette có Fold, Unfold, Fold All và Unfold All.

**Đồng bộ LSP tăng dần (5.5).** Với `TextDocumentSyncKind.Incremental`, mỗi `Change` thành một
`didChange` với một content change cho mỗi thay thế, theo thứ tự `from` giảm dần. Vị trí lấy từ
`change.before()`, là `(lineOf(from), from - lineStart(...))` tới vị trí tương tự cho `to`, còn văn bản là
`r.text().toString()`. LSP áp các content change theo thứ tự, nên thứ tự giảm dần giữ mọi vị trí phía
trước còn đúng. Có một chỗ vướng. `LanguagePort.change` bỏ các bản cập nhật cũ hơn bản đã gửi, đúng cho
nguyên văn bản nhưng sai cho delta. 5.5 phải gửi mọi thay đổi theo thứ tự cho mỗi file, hoặc gửi lại nguyên
văn bản sau một khoảng hở.

Đã làm (2026-12-03) mà không vướng chỗ đó: `LspClients` giữ, cho mỗi tài liệu, rope mà server có lần cuối, và
gửi phần khác nhau giữa nó và rope mới, không phải các thay đổi của chính editor. `Lsp.sync(before, after)`
tìm phần đầu chung và phần cuối chung của hai rope (bỏ qua các cây con chúng dùng chung) và cho một sửa đổi
theo vị trí của `before`, đọc từ chỉ mục dòng của rope (`Lsp.posInLines`; tài liệu của Lotuspad kết thúc dòng
chỉ bằng `\n`). Một bản cập nhật muộn bị bỏ không để lại khoảng hở, vì lần khác nhau kế tiếp lấy từ cái server
đang có. Nguyên văn bản được gửi cho server đồng bộ toàn phần, và khi dấu byte order mark xuất hiện hoặc mất đi
(nó không bao giờ được gửi). `LanguagePort.change` nhận `Rope`. Luật trong `LspSyncLawsTest`: sửa đổi áp lên
văn bản trước cho văn bản sau, và vị trí từ chỉ mục dòng là vị trí đếm từng ký tự; `LspClientsTest` sửa một
file trong pyright theo vùng và gợi ý hoàn thành trên kết quả.

**Parse tăng dần (5.2).** Parser kiểu tree-sitter muốn mỗi lần sửa ở dạng điểm đầu, cuối cũ và cuối mới,
theo byte và theo điểm (dòng, cột). Với đầu vào UTF-16, byte bằng hai lần vị trí của ta, còn điểm lấy từ
`lineOf` và `lineStart` trong `before` và `after`. Parser đọc văn bản qua một callback, mà `slice` đáp ứng
được (1.2 có thể thêm iterator theo khúc để tránh những bản sao nhỏ). Bộ tô màu theo dòng hiện nay lấy dòng
đổi đầu tiên từ delta (`after.lineOf` của điểm đầu đã ánh xạ của thay thế đầu tiên), thay cho
`Arrays.mismatch` trên hai mảng sao chép.

## 6. Chuyển nơi gọi (task 1.4)

Đã xong (2026-12-03). Các bước dưới đây là kế hoạch; cách mỗi bước được làm nằm sau danh sách. Mỗi bước
build được, giữ `mvn -q verify` xanh và là một commit (5 và 6 đi cùng 3 và 4).

1. **`Lines` đọc rope.** `Lines.of(Rope)` bọc chỉ mục dòng của rope mà không quét. `Lines.of(String)` bọc
   `Rope.of(s)`. Cột hiển thị (`expand`, `expandedIndex`, `rawIndex`, `index`) không đổi.
2. **`TextEdit` giữ một `Rope`.** Một cài đặt phục vụ cả ô một dòng lẫn editor. `Input` đổi giá trị
   `String` của nó ở ranh giới, gần như không tốn gì với cỡ một ô nhập. Mỗi thao tác sửa cũng dựng `Delta`
   nó tạo ra, để bước 4 có sẵn mà không phải diff. `Graphemes` nhận `CharSequence` và đọc một cửa sổ quanh
   vị trí. Các test `TextEdit` hiện có giữ chuỗi của chúng qua `Rope.of`.
3. **`Node.Editor` mang rope.** Các thành phần của nó thành `Rope text` và
   `Function<? super Change, ? extends M> onChange`, còn `change(String)` thành `change(Change)`. `Ui` có
   thêm `editor(Rope, Function<? super Change, ? extends M>)`. `editor(String, Function<? super String, ...>)`
   ở lại làm adapter (`Rope.of(text)`, và `c -> f.apply(c.after().toString())`), nên `PadView` và
   `HarnessView` biên dịch không đổi. Hiện chỉ `lotus.core` đọc `ed.text()` (`Interaction`, `TreeDump`).
4. **`Interaction` gửi change.** `areaEdited` gửi `Change.of(before.text(), delta)`. "Văn bản có đổi
   không" thành `!delta.isIdentity()`. `refresh` nhận rope của chương trình. Cùng tham chiếu thì không đổi
   gì. Nếu khác, `Delta.diff(old, new)` cho bước undo và dời con trỏ (hiện con trỏ nhảy về cuối; dời nó là
   một thay đổi hành vi nhỏ cần nói rõ trong commit đó). Undo vẫn giữ bản chụp `TextEdit`, giờ chúng dùng
   chung cấu trúc. 1.3 thay chúng bằng delta.
5. **`Editors` và composition.** Mỗi khung hình dựng `Lines` từ rope một lần và chỉ cắt các dòng đang thấy.
   `TextEdit.shown()` khi có IME composition là `text.replace(start, end, composed)`.
6. **`Highlights`.** Memo giữ rope nó đã tô. Rope y hệt nghĩa là không có gì đổi. Nếu không, area ghi lại
   vị trí thấp nhất mà các delta đã chạm từ khung hình trước và đưa sang, thay cho `Arrays.mismatch`.
7. **Lotuspad.** `Pad.Doc.text` và `saved` thành `Rope`, `Pad.Edit` mang một `Change`. Trạng thái chưa lưu
   là `!text.equals(saved)`; phép so bằng của 1.2 dừng sớm ở các nút dùng chung. Thay tất cả dựng một
   `Delta` từ `Search.all`. `Search` làm việc trên `CharSequence`, thứ mà biểu thức chính quy nhận. `Disk.read`
   trả về rope và `Disk.write` ghi từng khúc. `LanguagePort.change` vẫn gửi `toString()` đến 5.5
   (đã xong: giờ gửi vùng đã đổi).
8. **Xoá adapter.** Chuyển hai editor của `HarnessView` (bản nháp trong ô soạn và kết quả chỉ đọc) sang
   rope và xoá `editor(String, ...)`. Sau bước này không đường editor nào nhận `String`.

**Như đã làm.** Các bước 1 đến 7 đi đúng kế hoạch, với những khác biệt sau. `Delta.diff` tìm hai đầu chung
bằng `Rope.commonPrefix` và `commonSuffix`, bỏ qua các cây con mà hai rope dùng chung, nên diff một phiên
bản với bản đã sửa của nó tốn theo độ sâu của cây và các khúc đã đổi, không theo độ dài (luật: hai đầu tìm
được là của chính các chuỗi). `Highlights` lấy dòng đổi đầu tiên cũng theo cách đó, không từ một vị trí ghi
lại. Trong Lotuspad, các record mang văn bản của tài liệu (blame, dự đoán, định dạng, đổi tên, symbol, bản
gốc của gutter) giữ `Rope`, còn các hàm thuần đọc nó (vị trí `Lsp`, `Search`, `SelectedLines`, `GoToLine`,
`Predict.wanted`) nhận `CharSequence`; `Chars` tìm dấu xuống dòng qua chỉ mục dòng của rope. `String` chỉ
được tạo ở ranh giới: language server (đến 5.5, nay đã xong), đĩa (đến 1.14), diff dòng của git, và prompt.
`Changes.edit` tìm các dòng đổi từ hai đầu chung của các rope.

**Bước 8, đã đổi.** `editor(String, ...)` ở lại, làm adapter cho văn bản ngắn: bản nháp của ô soạn và các
kết quả chỉ đọc trong cuộc trò chuyện, vài trăm ký tự, nơi một `String` không tốn gì và giữ các view đó đơn
giản. Tài liệu không bao giờ đi qua nó. Xoá nó không được gì đo được.

1.14 (xong, 2026-12-03) đã bỏ `Disk.MAX_BYTES`. `Disk.read` giải mã văn bản ngay khi đọc, qua một
`InputStreamReader` với bộ giải mã báo lỗi và `Disk.LineEnds` (đổi `\r\n` và `\r` thành `\n`, ghi nhận
CRLF và NUL trong lúc đọc), thẳng vào `Rope.read`; file lớn hơn giới hạn ảnh cũng không bao giờ bị giữ thành
một mảng byte, và file không phải UTF-8 được đọc lại bằng bảng mã dự phòng. `Disk.write` và `Disk.encode`
nhận `CharSequence` và mã hoá từng lát 64K (không bao giờ giữa hai nửa của một cặp surrogate), kiểm tra
trước rằng bảng mã chứa được mọi ký tự, nên không ghi gì khi có ký tự không chứa được. Giới hạn duy nhất còn
lại là bộ nhớ: file lớn hơn một phần tư heap mà Java được dùng thì bị từ chối, có nói rõ. `Indent.detect`
đọc 10.000 dòng đầu. Luật: đọc qua `LineEnds` theo từng mẩu cỡ bất kỳ cho kết quả như thay dấu xuống dòng
trên cả chuỗi (`DiskLargeTest`, test này cũng mở và ghi lại một file 17 MB đúng từng byte).

Những gì giữ tương thích mã nguồn suốt 1.4: `TextRange`, `Position`, `Selection`, `Squiggle`,
`Highlighter` và `Indent` giữ kiểu và nghĩa, vì vị trí vẫn là UTF-16. Kết quả tìm kiếm, gạch sóng và vị trí
LSP tính hôm nay vẫn trỏ đúng các ký tự đó sau này. Những gì cố ý đổi: kiểu của `text()`, `onChange()` và
`change(...)` trên `Node.Editor` (chỉ đọc bên trong `lotus.core`), và nội dung của `Pad.Edit` và
`Harness.Draft`.

## 7. Cây như đã dựng (task 1.2)

`Rope` giữ một `RopeTree.Node` (package-private) và `RopeTree` mô tả hình dạng đã dựng ra nó. Cả hai đều
bất biến, mọi trường đều final và được tính lúc dựng (không có hash lưu lười), nên luồng nào cũng đọc được
mọi phiên bản.

**Hình dạng.** Một B-tree: lá là các khúc `String` dài 512 đến 2048 đơn vị UTF-16, nút nhánh có 8 đến 16
con, mọi lá ở cùng một độ sâu, và chỉ gốc được phép nhỏ hơn (một lá đơn, hoặc hai con). Mỗi nút lưu độ dài,
số `'\n'`, `String.hashCode` và 31^độ dài (để nút cha ghép hash của các con mà không đọc văn bản). Nút
nhánh còn giữ tổng dồn độ dài và số dòng của các con, nên mỗi tầng một lần quét các con là đủ để tra cứu.
Các hằng là `RopeTree.MIN_LEAF`, `MAX_LEAF`, `MIN_CHILDREN`, `MAX_CHILDREN`. Gốc của văn bản 1 MB cao 3 (bốn
tầng kể cả lá), 16 MB cao 4, 100 MB cao 5.

**Khúc không được kết thúc ở đâu.** Giữa một high surrogate và một low surrogate. Builder cắt sớm một đơn
vị, phép gộp hai khúc dời điểm cắt một đơn vị, và `concat` cắt lại hai khúc ở rìa quanh một mối nối sẽ xé
đôi một cặp. `RopeTree.check` (test gọi sau mỗi bước) kiểm tra điều đó, cùng giới hạn kích thước, độ sâu,
và mọi bản tóm tắt lưu sẵn so với giá trị tính lại.

**Các phép toán.** `slice` cắt hai lá ở rìa và dùng chung mọi cây con nằm giữa. `join` đi xuống theo sống
của cây cao hơn tới độ cao của cây thấp hơn rồi gộp ở đó. `replace` là hai `slice` và hai `join`. Một lần
sửa dựng 9 đến 14 nút và sao chép khoảng một khúc (1.537 đơn vị cho một ký tự chèn vào), ở 1 MB cũng như ở
100 MB. `equals` trả về ngay khi độ dài, số dòng hoặc hash khác nhau; nếu không, nó đi song song trên hai
cây và bỏ qua mọi cây con là cùng một đối tượng ở hai bên, nên một phiên bản và bản undo của nó so sánh
trong thời gian tỉ lệ với phần đã đổi (0,5 micro giây ở 100 MB), còn hai văn bản bằng nhau không liên quan
thì O(n).

**Dựng.** `Rope.builder()` (`append(CharSequence)`, `append(Reader)`, `build()`) cắt khúc 1536 đơn vị khi
các mảnh tới và dựng cây từ dưới lên, trong O(n) với một lần sao chép mỗi đơn vị. `Rope.read(Reader)` là
việc đó cho một reader. Không nơi nào giữ cả văn bản như một chuỗi. Offset vẫn là `int`: cây có độ dài vượt
2^31 − 1 ném `ArithmeticException`.

**Chọn các hằng.** `RopeBench shapes` trên văn bản 16 MB (tốt nhất trong năm vòng 0,3 giây, cùng máy như
dưới):

| Khúc, số con | Chèn | `lineOf` | Số nút | Nút dựng mỗi lần sửa | Độ cao |
|---|---|---|---|---|---|
| 128..512, 4..8 | 315 ns | 117 ns | 49.941 | 17 | 6 |
| 256..1024, 8..16 | 511 ns | 140 ns | 23.308 | 11 | 4 |
| 512..2048, 4..8 | 414 ns | 204 ns | 12.491 | 15 | 5 |
| **512..2048, 8..16** | 416 ns | 244 ns | 11.657 | 12 | 4 |
| 512..2048, 16..32 | 627 ns | 212 ns | 11.280 | 9 | 3 |
| 1024..4096, 8..16 | 677 ns | 336 ns | 5.832 | 11 | 4 |
| 2048..8192, 8..16 | 933 ns | 598 ns | 2.917 | 9 | 3 |

Khúc nhỏ hơn làm số nút gấp đôi mà sửa không nhanh hơn, khúc lớn hơn làm một lần sửa và một lần tra dòng
chậm đi (cả hai đều quét một khúc), còn 16 đến 32 con sao chép nhiều hơn mỗi tầng. Phỏng đoán đầu tiên của
thiết kế chính là điểm gập.

**Số đo.** Apple M4 Pro, 14 lõi, 48 GB, macOS, OpenJDK 25.0.5.1 (heap mặc định, 12 GB). Chạy
`java -cp lotus-api/target/classes:lotus-api/target/test-classes:lotus-motion/target/classes lotus.api.RopeBench [1 16 100 shapes]`
sau `mvn -q -pl lotus-api test-compile`. Đó là một hàm main, không phải test, nên `mvn verify` không bao giờ
chạy nó. Các test chỉ khẳng định về số nút và số ký tự (`RopeBenchTest`, `RopeTreeTest`), không bao giờ về
thời gian. Văn bản là các dòng sinh sẵn dài 20 đến 90 ký tự. Bản tham chiếu là `StringRope`, lớp của task
1.1. "Dựng" của nó chỉ quét các điểm bắt đầu dòng, vì nó đã được đưa sẵn một `String`.

| | Cây 1 MB | Tham chiếu 1 MB | Cây 16 MB | Tham chiếu 16 MB | Cây 100 MB | Tham chiếu 100 MB |
|---|---|---|---|---|---|---|
| Dựng từ `String` | 275 µs | 326 µs | 4,8 ms | 6,0 ms | 31,6 ms | 38,4 ms |
| Dựng từ `Reader` | 290 µs | | 5,5 ms | | 35,0 ms | |
| Chèn một ký tự ở giữa | 450 ns | 872 µs | 403 ns | 16,2 ms | 365 ns | 101 ms |
| Xoá một ký tự ở giữa | 1,07 µs | 735 µs | 1,10 µs | 13,0 ms | 1,18 µs | 82 ms |
| `lineOf(offset)` | 163 ns | 41 ns | 224 ns | 52 ns | 381 ns | 68 ns |
| `lineStart(line)` | 144 ns | 11 ns | 238 ns | 12 ns | 277 ns | 11 ns |
| `charAt` | 31 ns | 11 ns | 44 ns | 11 ns | 55 ns | 11 ns |
| Cắt 50 dòng (một màn hình) | 1,29 µs | 1,12 µs | 1,74 µs | 1,34 µs | 1,60 µs | 1,35 µs |
| `equals`, một phiên bản với bản sửa của nó | 316 ns | 34 µs | 437 ns | 577 µs | 517 ns | 3,6 ms |
| `equals`, bằng nhau, không dùng chung gì | 57 µs | 35 µs | 1,2 ms | 573 µs | 5,1 ms | 3,5 ms |

Một lần sửa tốn như nhau ở mọi kích thước, còn của bản tham chiếu tăng theo văn bản: đó là mục đích. Các
phép đọc tốn hơn mảng phẳng và `String` của bản tham chiếu (3 đến 25 lần, vẫn dưới 400 ns), đó là giá của
cây, và cắt một màn hình chậm hơn 15 đến 30 phần trăm. So hai văn bản bằng nhau mà không dùng chung gì chậm
hơn `String.equals` tới khoảng 2 lần.

## Câu hỏi mở

1. **Đọc file rất lớn.** 1.2 đã trả lời: `Rope.read(Reader)` và `Rope.builder()` cắt khúc ngay khi dữ liệu
   tới, và từ 1.14 `Disk.read` giải mã thẳng vào chúng thay vì vào một `String`.
2. **`commonPrefix`.** `Delta.diff` và memo của `Highlights` đều cần độ dài phần đầu chung của hai rope.
   Trên cây, việc đó tốn O(log n) khi hai rope dùng chung nút. 1.2 có thể thêm `Rope.commonPrefix(Rope)`
   như một phương thức nữa có test luật.
3. **Rebase một delta lên delta khác.** Các sửa đổi định dạng của language server, hay sửa đổi của agent
   tính trên phiên bản N, có thể tới sau khi người dùng đã gõ. Dời hai đầu của mỗi thay thế qua delta của
   người dùng là xử lý được. Một `Delta.rebase(Delta over)` với luật hội tụ của OT sẽ biến nó thành phép
   toán có test. Chưa cần trước 5.x.
4. **Code point.** Hiện không gì cần đếm code point. Nếu một server chỉ nói vị trí UTF-32, tóm tắt số code
   point theo khúc giữ phép chuyển đổi ở O(log n).
5. **Danh sách Decisions trong `CLAUDE.md`** nên có thêm dòng "Text model" khi nhánh này được merge. Nhánh
   này không đụng `CLAUDE.md` để tránh xung đột với các nhánh anh em.
