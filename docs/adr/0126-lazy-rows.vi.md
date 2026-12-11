# 0126. Hàng lười: một danh sách dài chỉ dựng và dàn trang những hàng gần khung nhìn

> Bản đọc tiếng Việt của [0126-lazy-rows.md](0126-lazy-rows.md). Sửa cả hai trong cùng một commit.

- Trạng thái: Chấp nhận
- Ngày: 2026-12-11
- Phạm vi: `lotus.api` (`Style.lazy`, `Node.Box.lazy`, `Node.Split.reveal`), `lotus.core` (`Binds`, `Layout`, `LazyRows`, `Windows`, `Interaction`, `AccessTree`), các danh sách của agent trong Lotus Studio (`ui.agent`)

## Bối cảnh

Cột theo cửa sổ ([ADR 0061](0061-windowed-transcript.vi.md)) chỉ đặt những con gần khung nhìn, nhưng view vẫn dựng mọi mục và layout vẫn đo từng mục một. Trong Agent view của Studio, ngữ cảnh của một hàng chứa độ dài của phiên, nên mỗi từ được stream về lại dựng lại mọi hàng của cuộc trò chuyện. Ở 4.000 mục, một từ stream về tốn 40 ms cho view và 70 ms cho layout (bảng bên dưới). Như vậy là phạm quy tắc 7 của CLAUDE.md: một bước không được tốn hơn khi phiên dài gấp mười.

## Quyết định

Một cột có thể là cột **lười** (`Style.lazy`, `Node.Box.lazy()`). Các hàng của `Node.Split` đầu tiên trong cột chỉ được dựng, đo và đặt khi ở gần phần mà hộp cuộn của nó đang hiện.

- **Khi nào áp dụng.** Cột phải dàn như một cột và không cuộn ngang. Mọi con khác đều có khóa. Không có hộp cuộn bao quanh thì mọi hàng đều được đặt. Nếu không thỏa các điều trên, cờ không có tác dụng và `Binds` trải split ra như trước. Cờ không được kế thừa. Các con khác được dàn như con của một cột. Hàng không bao giờ giãn ra.
- **Binds để nguyên split.** `Binds.resolve` không trải split đầu tiên của cột lười. Layout dựng một hàng (`split.render`, đã trải các bind) khi đặt nó. Hàng đã dựng được giữ theo khóa chừng nào mục của nó (so theo danh tính), ngữ cảnh và việc nó có là hàng cuối hay không vẫn như cũ, và split không đòi vẽ lại nó.
- **Cột nhớ gì.** `LazyRows`, mỗi cột một cái theo `NodeId`, được chuyển từ lần layout này sang lần sau trong `Layout.Answers`, giữ chiều cao của từng hàng. Chiều cao là số đo lần cuối hàng được đặt, nếu chưa có thì lấy trung bình các hàng đã đo (32 px khi chưa đo hàng nào). Các tổng nằm trong một cây Fenwick, nên tìm đỉnh của một hàng hay tìm hàng ở một độ lệch chỉ tốn `O(log n)`. Danh sách mới được so với danh sách cũ theo danh tính, từng vị trí một. Hàng có mục đã đổi giữ chiều cao cũ làm ước lượng cho tới khi được đặt lại. Cột còn nhớ bề rộng tự nhiên của từng hàng ở bề rộng nó được cho, cùng bề rộng lớn nhất trong số đó (một `TreeMap` có đếm). Nó giữ các hàng đã dựng theo khóa, cắt về các hàng của lần layout cuối khi đã giữ hơn 1.024 hàng và gấp bốn lần số đó. Nó cũng giữ một chỉ mục từ khóa ra vị trí. Chỉ mục được dựng lần đầu có ai hỏi một khóa, rồi được cập nhật theo từng thay đổi.
- **Dải.** Các hàng chạm vào khung nhìn, nới thêm một chiều cao của hộp cuộn ở phía trên và phía dưới, được đặt. Cũng được đặt là các hàng quanh hàng mà split xin hiện ra (`Split.reveal(key)`), từ một chiều cao khung nhìn phía trên nó tới một chiều cao phía dưới. Nhờ vậy hàng có `revealed()` được cấp hộp dù nằm ở đâu, và runtime cuộn tới nó như với mọi hộp xin được hiện ra. Hàng ngoài dải lấy chiều cao đã nhớ hoặc chiều cao ước lượng. `Windows.Placed.lazy` ghi lại đoạn hàng đã đặt và các độ lệch mà đoạn đó còn phủ, để `Loop.window` dàn lại cây khi khung nhìn đi quá đoạn ấy (ADR 0061).
- **Đo khi hàng hiện ra.** Hàng được đặt sẽ được đo ở đúng bề rộng nó được đặt, và số đo thay cho ước lượng. Nếu sau đó chiều cao hay bề rộng của cột khác với điều nó đã báo cho cha, cùng lần layout ấy chạy lại từ những gì vừa biết (`Layout.settled`, tối đa 8 lượt, thường là 2). Khi thay đổi cuối cùng của danh sách chạm tới không quá 32 vị trí, các hàng bị chạm được dựng và đo ngay lúc đo cột, nên một từ stream về chỉ dàn cây một lần.
- **Bề rộng.** Cột rộng bằng con rộng nhất trong số các con khác và các hàng đã đo. Vì thế khi mọi hàng đều được đặt, nó rộng bằng cột dựng đủ, kể cả khi cha căn nó vào giữa.
- **Cuộn đứng yên.** Hộp cuộn bao quanh cột lười giữ một mốc trong `Interaction.Scroll`: khóa của một hàng đã đặt, vị trí của hàng, và đỉnh của hàng trong nội dung lúc chọn mốc. Khi một lần layout sau đặt hàng ấy chỗ khác vì các hàng phía trên đo ra cao hơn hay thấp hơn ước lượng, độ lệch và cả track dời đi đúng chừng ấy (`Interaction.shifted`), nên hàng đứng nguyên chỗ cũ trên màn hình. Hàng được tìm ở chỗ nó được đặt, nếu không thì ở chỗ mà chiều cao các hàng phía trên đưa nó tới (`Windows.Placed.top`). Một cú nhảy tính trong một lần layout (cho hiện một hàng, lần đầu tràn) lấy mốc từ chính lần layout ấy. Hộp neo ở cuối và đang dính ở cuối thì vẫn bám theo cuối. Hộp xin được hiện ra giờ được cuộn vào khung nhìn sau khi các đích cuộn đã theo frame mới (`Interaction.revealed`), không còn trước đó, nên hộp bám theo cuối không còn hủy cú hiện ra trong cùng một bước; điều này đúng với mọi cột, lười hay không.
- **Studio.** Cuộc trò chuyện (`AgentView.transcript`, và cột của một sub-agent), Trajectory (`TrajectoryView`, hàng cần hiện ra đi qua `Split.reveal`) và Statistics (`StatisticsView`) là các cột lười. Lotuspad giữ các cột theo cửa sổ.

Các luật (jqwik):

- `LazyLayoutLawsTest`: các hàng được đặt phủ khung nhìn và một lề, nối tiếp nhau, và hàng nào cũng cao đúng như khi dựng. Cuộn tới khóa nào cũng thấy hàng đó. Khi mọi hàng đã được đo, cột cao bằng tổng các hàng và khoảng cách. Hàng ở đỉnh khung nhìn đứng yên trên màn hình khi các hàng phía trên đo ra khác ước lượng. Khi mọi hàng đều được đặt, cột lười dàn y như cột dựng đủ: các hộp bằng nhau và rộng bằng nhau, căn giữa hay không. Một cú nhấn rơi đúng vào hàng vẽ dưới con trỏ. Cột lười có một con không khóa thì dựng mọi hàng.
- `LazyRowsLawsTest`: qua bất kỳ chuỗi thay hàng, thêm, bớt, đo hàng và đổi bề rộng được cho nào, đỉnh của một hàng bằng tổng chiều cao và khoảng cách phía trên nó; hàng ở một độ lệch là hàng có đỉnh và khoảng cách nằm phía trên độ lệch ấy; vị trí của một khóa là vị trí mục của nó trong danh sách hiện tại; hàng rộng nhất là bề rộng tự nhiên lớn nhất đã đo ở bề rộng được cho.
- `AccessTreeLawsTest.aLazyRowKnowsItsPlaceInTheWholeList`: hàng được đặt là một mục danh sách, vị trí và kích thước tập của nó đếm trên cả danh sách, kể cả các hàng chưa đặt.

## Số đo

`TranscriptBench` (trong test của Studio, `mvn verify` không chạy): Agent view của Studio ở 1920×1080 với một phiên gồm nhiều loại mục (yêu cầu, suy nghĩ, trả lời, lời gọi công cụ), cuối phiên có một câu trả lời đang stream. Mỗi từ stream về gồm: `Session.apply`, view với các bind đã giải, layout từ lần trước, refresh của runtime. Số trung vị trên Apple M3 Pro, trước (theo cửa sổ) và sau (lười):

| Mỗi lần gọi | 100 trước | 100 sau | 1.000 trước | 1.000 sau | 4.000 trước | 4.000 sau |
|---|---|---|---|---|---|---|
| View | 2,00 ms | 0,61 ms | 10,2 ms | 0,50 ms | 38,4 ms | 0,59 ms |
| Layout | 1,89 ms | 1,17 ms | 15,5 ms | 0,92 ms | 66,4 ms | 0,90 ms |
| Refresh | 0,19 ms | 0,17 ms | 0,17 ms | 0,12 ms | 0,15 ms | 0,09 ms |
| Một nấc cuộn | 0,12 ms | 0,11 ms | 0,04 ms | 0,05 ms | 0,02 ms | 0,04 ms |
| Cuộn suốt (p95) | 0,23 ms | 0,44 ms | 0,49 ms | 1,30 ms | 1,07 ms | 0,39 ms |
| Số lần dàn lại trong 240 nấc cuộn | 11 | 13 | 21 | 27 | 21 | 26 |

Chạy mỗi bên hai lần, các trung vị chênh nhau dưới 10%. View và layout của một từ stream về giờ tốn như nhau ở 4.000 mục và ở 100 mục. Cuộn suốt cuộc trò chuyện phải dàn lại cây nhiều hơn một chút (cột lười còn dàn lại khi chiều cao các hàng ổn định dần), mỗi lần tối đa 3,5 ms.

## Những gì chưa phủ

- **Focus và Tab** chỉ tới được các hàng đã đặt. Tab qua hàng đặt cuối cùng thì đi tiếp sang thứ nằm sau danh sách, như ở cột theo cửa sổ. Trạng thái runtime bên trong một hàng rời khỏi dải (độ lệch cuộn, con trỏ của editor) bị quên, như với mọi hộp biến mất.
- **Hit testing** chỉ thấy các hàng đã đặt. Hàng nào trên màn hình cũng đã được đặt, nên cú nhấn luôn rơi đúng chỗ nó được vẽ.
- **Cây trợ năng** chỉ chứa các hàng đã đặt. Mỗi hàng báo vị trí của mình trong cả danh sách và kích thước danh sách, nên trình đọc màn hình đọc "12 trên 4.000". Nó không nhảy tới được một hàng chưa đặt nếu không cuộn.
- **Tìm kiếm và chọn chữ** đọc cây đã dàn, nên chỉ thấy các hàng đã đặt. Một vùng chọn chép chữ của các hàng đang được đặt lúc chép. Muốn tìm trong cả cuộc trò chuyện thì phải tìm trong model (các mục của phiên), không tìm trong cây, rồi cho hiện hàng tìm được bằng `Split.reveal`.
- **Thanh cuộn** phản ánh chiều cao ước lượng của những hàng chưa từng được đặt. Con chạy ổn định dần khi các hàng được đo. Một hàng đo ở bề rộng cũ giữ chiều cao ấy cho tới khi được đặt lại.
- **Những gì vẫn lớn theo danh sách:** view dựng danh sách mục của split (mỗi mục một tham chiếu), `LazyRows` so danh sách mới với danh sách cũ theo danh tính, và lần đầu tra một khóa thì dựng chỉ mục một lần. Đó đều là so sánh tham chiếu, không dựng và không đo gì.
