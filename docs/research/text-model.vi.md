# Mô hình văn bản của trình soạn thảo

> Bản tiếng Anh cho agent: [text-model.md](text-model.md).

Task 1.1 của kế hoạch Lotuspad (epic E1): chọn cấu trúc chứa văn bản của editor, quyết định `onChange`
mang gì, và viết các luật. Tháng 12 năm 2026. Các kiểu nằm trong `lotus.api` (`Rope`, `Delta`, `Change`),
luật của chúng là property test (`RopeLawsTest`, `DeltaLawsTest`). Task này không chuyển nơi gọi nào.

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
   bản. Lớp trong nhánh này là bản tham chiếu dựa trên `String`. Task 1.2 đặt cây vào bên trong nó.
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

Task này chưa dựng cây. `Rope` ở đây giữ một `String` và một `int[]` các điểm bắt đầu dòng, nên mỗi lần
sửa tốn O(n). Đây là **bản cài đặt tham chiếu**, không phải cấu trúc cuối cùng. Task 1.2 thay phần bên
trong lớp, giữ nguyên các phương thức public, độ phức tạp mục tiêu ghi trên từng phương thức, cùng
`RopeLawsTest` và `DeltaLawsTest`. Kích thước khúc do 1.2 chọn. Không bao giờ nên kết thúc một khúc giữa
hai nửa của một cặp surrogate, để nếu sau này thêm số code point cho mỗi khúc thì con số vẫn chính xác.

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

**Nhiều vùng chọn (1.5).** Runtime giữ danh sách vùng chọn đã sắp xếp, mỗi vùng là một vị trí anchor và
một vị trí head. 1.5 phải gộp các vùng chồng hoặc chạm nhau trước. Khi đó gõ phím dựng một `Delta` với một
thay thế cho mỗi vùng chọn, và phép kiểm thứ tự của hàm dựng canh luật gộp. Sau mỗi delta, hai đầu của mỗi
vùng chọn dời bằng `map`: con trỏ vừa gõ dùng `AFTER`, để nó nằm sau văn bản của chính nó.

**Display map (1.7).** Display map đổi dòng văn bản thành hàng trên màn hình, cho wrap và fold. Nó là hàm
thuần của rope, các fold, bề rộng wrap và cỡ tab. Delta cho biết các dòng bị chạm: từ
`before.lineOf(r.from())` tới `before.lineOf(r.to())` cho mỗi thay thế, ánh xạ sang văn bản mới. Các hàng
ngoài đó được giữ nguyên. Map này có lẽ là một cây thứ hai có tóm tắt gồm số hàng và hàng rộng nhất, việc
đó cũng bỏ được vòng quét mọi dòng mỗi khung hình của `Editors.maxX`. Không gì trong `Rope` cản chuyện
này. Nếu 1.7 cần sum tree tổng quát, có thể tách cây của 1.2 ra mà không đổi kiểu public nào.

**Đồng bộ LSP tăng dần (5.5).** Với `TextDocumentSyncKind.Incremental`, mỗi `Change` thành một
`didChange` với một content change cho mỗi thay thế, theo thứ tự `from` giảm dần. Vị trí lấy từ
`change.before()`, là `(lineOf(from), from - lineStart(...))` tới vị trí tương tự cho `to`, còn văn bản là
`r.text().toString()`. LSP áp các content change theo thứ tự, nên thứ tự giảm dần giữ mọi vị trí phía
trước còn đúng. Có một chỗ vướng. `LanguagePort.change` bỏ các bản cập nhật cũ hơn bản đã gửi, đúng cho
nguyên văn bản nhưng sai cho delta. 5.5 phải gửi mọi thay đổi theo thứ tự cho mỗi file, hoặc gửi lại nguyên
văn bản sau một khoảng hở.

**Parse tăng dần (5.2).** Parser kiểu tree-sitter muốn mỗi lần sửa ở dạng điểm đầu, cuối cũ và cuối mới,
theo byte và theo điểm (dòng, cột). Với đầu vào UTF-16, byte bằng hai lần vị trí của ta, còn điểm lấy từ
`lineOf` và `lineStart` trong `before` và `after`. Parser đọc văn bản qua một callback, mà `slice` đáp ứng
được (1.2 có thể thêm iterator theo khúc để tránh những bản sao nhỏ). Bộ tô màu theo dòng hiện nay lấy dòng
đổi đầu tiên từ delta (`after.lineOf` của điểm đầu đã ánh xạ của thay thế đầu tiên), thay cho
`Arrays.mismatch` trên hai mảng sao chép.

## 6. Chuyển nơi gọi (task 1.4)

Chỉ là kế hoạch. Task này không chuyển gì. Mỗi bước build được, giữ `mvn -q verify` xanh và là một commit.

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
   trả về rope và `Disk.write` ghi từng khúc. `LanguagePort.change` vẫn gửi `toString()` đến 5.5.
8. **Xoá adapter.** Chuyển hai editor của `HarnessView` (bản nháp trong ô soạn và kết quả chỉ đọc) sang
   rope và xoá `editor(String, ...)`. Sau bước này không đường editor nào nhận `String`.

Sau đó 1.14 bỏ `Disk.MAX_BYTES` khi `Disk.read` giải mã được thành từng khúc mà không cần một `String`
lớn (xem các câu hỏi mở).

Những gì giữ tương thích mã nguồn suốt 1.4: `TextRange`, `Position`, `Selection`, `Squiggle`,
`Highlighter` và `Indent` giữ kiểu và nghĩa, vì vị trí vẫn là UTF-16. Kết quả tìm kiếm, gạch sóng và vị trí
LSP tính hôm nay vẫn trỏ đúng các ký tự đó sau này. Những gì cố ý đổi: kiểu của `text()`, `onChange()` và
`change(...)` trên `Node.Editor` (chỉ đọc bên trong `lotus.core`), và nội dung của `Pad.Edit` và
`Harness.Draft`.

## Câu hỏi mở

1. **Đọc file rất lớn.** `Rope.of` nhận `CharSequence`, nên đọc file vẫn dựng một `String` trước. 1.2
   hoặc 1.14 nên thêm một builder nối các khúc đã giải mã (ví dụ `Rope.read(Reader)`).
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
