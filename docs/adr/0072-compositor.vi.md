# 72. Vẽ mà không chờ chương trình

> Bản đọc tiếng Việt của [0072-compositor.md](0072-compositor.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Đã chấp nhận (2026-12-05); bước 1, cuộn như một phép tịnh tiến, đã xong
- **Bối cảnh:** Trên macOS, UI thread chạy update, view, layout và bước `Interaction`, rồi ghi một `Picture` phẳng. Thread `lotus-render` chỉ phát lại nó ([ADR 0070](0070-render-thread.vi.md)). Khi update, view hoặc layout chậm, không có gì trên màn hình chuyển động: một cú cuộn đang diễn ra, các spring, caret, spinner và shimmer đều dừng cho đến khi picture kế tiếp được ghi. Log render trên một máy Mac cho thấy các lần đứng này:
  - `Changes.StatusRead`: view 271 ms và layout 303 ms, một frame 678 ms.
  - `Workspace.Restored`: update 57 ms, view 40 ms và layout 53 ms.
  - `Harness.PickSession`: khoảng 270 ms layout.
  - Các frame nặng đầu tiên: 80 đến 180 ms.

  Mục tiêu là chuyển động giữ nhịp của màn hình trong lúc chương trình làm việc, input vẫn phản ứng, và mọi hành vi giữ nguyên và test được headless. Hai hướng đã được cân nhắc. A: một compositor, nơi chuyển động được vẽ trên render thread từ các layer được giữ lại. B: một model thread, nơi update, view và layout rời khỏi UI thread.

## Các phép đo nói gì

- **Phần lớn các lần đứng là những chi phí không nên tồn tại.** Một view 271 ms hay một layout 303 ms sau git status vi phạm các quy tắc [performance](../../.claude/skills/performance/SKILL.vi.md), thread nào trả chi phí đó cũng vậy. Hình dạng tương tự xuất hiện trên Linux ở `FrameBench folder`: bật tắt một panel trên 4.000 file tốn một view 37 ms và một layout 33 ms.
- **Một chi phí trong view được trả ở mọi frame.** `FrameBench editor` thấy view của Lotuspad tốn 170 đến 190 ms ở mọi frame của một file 2 MB, cả khi cuộn lẫn khi gõ, vì `Runnables` đọc cả file mỗi lần. Nay nó là 2 ms khi cuộn ([stability](../research/stability.vi.md)).
- **Thứ người dùng thấy đứng là chuyển động.** Đó là một cú fling đang dừng dần, một spinner hay shimmer hiện khi đang tải, một lần fade, và nhịp nhấp nháy của caret. Mỗi thứ đã là một hàm thuần của thời gian: một `lotus.motion.Track` giải tích hoặc một `Cycle` trong state của `Interaction`.
- **Input trong lúc đứng là nhu cầu thứ hai, hiếm hơn.** Một lần nhấn hay một phím trong lúc layout 300 ms phải chờ nó. Chỉ B bỏ được lần chờ đó, và B cũng chỉ chuyển chi phí của mọi frame chậm sang thread của chương trình thay vì bỏ nó đi.

## Quyết định (đề xuất)

Làm A trong bốn bước, mỗi bước được giao và đo riêng. Sửa các frame chậm đã đo ở chính nguyên nhân của chúng. Bỏ B ra ngoài trừ khi các phép đo sau A vẫn cho thấy input phải chờ.

**1. Cuộn như một phép tịnh tiến** (phần [ADR 0059](0059-incremental-frames.vi.md) còn để dở).

- `Interaction.placed` không còn sao chép cây đã layout với nội dung của mọi box cuộn bị dời (`Scrolling.apply`). Frame giữ cây đã layout và một map offset theo `NodeId` (`Offsets`).
- Painter tịnh tiến khi vào một box cuộn. Hit test, con trỏ, focus và việc reveal một box trừ offset khi đi xuống trong một box như vậy.
- Các hình chữ nhật mà chương trình thấy, như anchor cho menu, caret và tooltip, được ánh xạ ra màn hình bằng một hàm duy nhất, `Offsets.screen(id, rect)`.
- Khi đó một bước con lăn đổi một con số, không đổi một cây.

**2. Box được đặt tương đối so với cha** (`Layout` giữ vị trí của mỗi box bên trong cha của nó).

- Một box chỉ di chuyển, vì một panel phía trên lớn ra, cửa sổ đổi kích thước hoặc một anh em được thêm vào, giữ instance của nó và mọi thứ bên trong.
- Các hình chữ nhật tuyệt đối được tính một lần cho mỗi `Measured`, trong lượt duyệt dựng `Index` của nó, cho đoạn code cần đến chúng.
- `LayoutReuseLawsTest` giữ các luật của nó, và thêm một luật: một cây con chỉ di chuyển là cùng một instance.
- *Đo trước (2026-12-05).* Một layout lấy lại box đã di chuyển dưới dạng bản chép đã tịnh tiến không làm `FrameBench` đổi: bật tắt panel trên 4.000 file vẫn layout mất 35 đến 42 ms dù có hay không, vì view dựng lại mọi node, nên không có gì để lấy lại. Bước này đi cùng bước 3, nơi một picture được giữ lại cần các instance còn nguyên sau khi di chuyển; tới lúc đó view giữ các phần không đổi là cùng một instance.

**3. Một scene gồm các phần được giữ lại, ghép bằng một hàm thuần.**

- Overlay và cây đã đặt trở thành một `Scene`, một cây các phần:
  - một phần `Picture`, ghi một lần;
  - một phần `Scroll`, cắt và tịnh tiến theo một track cuộn;
  - một phần `Moving`, áp track opacity, offset, scale và turn: một `Stage.Layer`;
  - một phần `Cycling`, một spin, pulse hoặc shimmer;
  - một phần `Blink`, cho caret.

  Mỗi phần chuyển động giữ các track điều khiển nó, như các giá trị lấy mẫu được tại mọi thời điểm.
- `Compose.draw(scene, t, canvas)` vẽ một scene tại thời điểm `t`. Picture của mỗi phần chỉ được ghi lại khi các box hoặc runtime style của nó đổi. Một phần có cây con là cùng các instance giữ `Picture` của nó.
- Mọi nền tảng đều ghép. Windows và Linux lúc đầu làm việc đó trên UI thread, như bây giờ, nên chỉ có một cách vẽ.

**4. Render thread ghép trên macOS.**

- `MetalLayer` và `Presenter` nhận một `Scene` thay cho một `Picture`.
- Khi scene mới nhất đang chuyển động tại thời điểm `t`, render thread ghép nó ở mỗi lần làm tươi, lấy mẫu các track của nó tại thời điểm của lần làm tươi đó. `Compose.movingAt(scene, t)` khớp với `Interaction.nextFrameAt`.
- UI thread chỉ ghi một scene mới khi nội dung đổi hoặc input đặt lại đích cho một track. Một bước con lăn, một cú kéo hay một lần nhấn vào thanh cuộn gửi một track mới. Display link của JWM nghỉ như trước khi không còn gì chuyển động.
- **Một cú cuộn quá phần đã ghi dừng ở mép của nó.** Một cột theo cửa sổ ([ADR 0061](0061-windowed-transcript.vi.md)) giữ thêm một chiều cao của view ở mỗi bên ngoài phần đang hiện. Do đó một cú fling khi UI thread bị chặn chạy đến mép đó, rồi chờ scene kế tiếp ở đấy. Nó không bao giờ hiện khoảng trống như nội dung.

**Sửa các frame chậm** đi cùng các bước này, như việc về hiệu năng:

- `Changes.StatusRead` và panel thư mục: tint theo từng hàng, và một danh sách hàng theo cửa sổ như của transcript. *Đã xong cho panel (2026-12-05):* mỗi hàng được giữ theo những gì nó đọc (`PadView.RowKey`), các hàng là một cột theo cửa sổ, và một cột theo cửa sổ xếp cả đoạn hàng đi tới hàng muốn được reveal.
- `Harness.PickSession`: transcript của một session được layout theo cửa sổ từ frame đầu tiên của nó.
- `Workspace.Restored`.

Mỗi bản sửa được đo bằng log render trên Mac và bằng `FrameBench` ở đây.

**Vì sao chưa làm B.**

- **Input có kiểm soát.** Các field và editor nhận giá trị của chương trình sau mỗi frame ([ADR 0017](0017-keyboard.vi.md)). Với một model bị trễ, một giá trị từ state cũ hơn sẽ phải được rebase dưới phần chữ đã gõ kể từ đó, kể cả IME composition. Đó là một phép merge ở mỗi lần gõ phím.
- **Cây cũ.** Một lần nhấn hay một phím sẽ được gửi vào một cây mà model đã thay mất. Message của nó có thể nêu một hàng không còn, và mọi handler đều phải chịu được điều đó.
- **Thứ tự và tính xác định.** Kết quả `Cmd` sẽ chạy đua với các frame. Host headless sẽ chạy model inline, nên một test không còn cho thấy được thứ tự khi có nhiều thread.
- **Bộ nhớ.** Hai cây cùng sống một lúc.

B vẫn có thể làm sau. Scene của A đúng là thứ UI thread sẽ tiếp tục vẽ trong khi một model thread làm việc. B chỉ được đề xuất lại nếu, sau A và các bản sửa, log render cho thấy input chờ hơn 50 ms trong sử dụng thông thường.

## Luật (mỗi luật là một property jqwik, headless)

- **Cùng pixel.** Với mọi state và thời điểm `t`, ghép scene tại `t` cho ra các pixel mà painter đơn thread hiện nay cho ra với state đó sau `Tick(t)`. Hai ảnh PNG raster so sánh bằng nhau, trên các cây sinh ngẫu nhiên có box cuộn, layer, cycle và một field đang focus.
- **Tịnh tiến bằng bản sao.** Hit test, con trỏ, reveal và việc vẽ với các offset cho ra điều chúng cho ra trên cây mà `Scrolling.apply` sao chép. `Scrolling.apply` ở lại trong các test làm oracle.
- **Đặt tương đối bằng đặt tuyệt đối.** Hình chữ nhật của mọi box trên màn hình là hình mà layout tuyệt đối cho ra. Một cây con chỉ di chuyển giữ các instance của nó.
- **Phần không đổi không được ghi lại.** Một phần có các box là cùng instance, với cùng runtime style, giữ cùng instance `Picture` trong scene kế tiếp.
- **Render thread lấy mẫu đúng điều runtime đang giữ.** Với mọi track trong một scene, giá trị của nó tại `t` bằng giá trị trong state của `Interaction` tại `Tick(t)`: offset cuộn, opacity, offset, scale và turn của layer, pha của cycle, và việc caret có hiện hay không.
- **Chuyển động không chờ.** Với đồng hồ giả và layer giả, như trong `PresenterLawsTest`, và không có scene mới trong N ms, một frame được present ở mỗi lần làm tươi khi `movingAt` còn đúng, và không frame nào sau đó.
- **Một cú cuộn không bao giờ rời phần đã ghi.** Một offset đã ghép nằm trong phạm vi mà phần của nó đã ghi.

## Đo trước và sau (mỗi bước)

- **Ở đây:** `LongBench frames` với 500 và 2.000 mục, `SpinBench`, và `FrameBench` (`editor`, `folder`, `resize`, `transcript`), với một JFR của UI thread.
- **Trên Mac:** các lần làm tươi không có present trong log render khi có thứ gì chuyển động, các dòng ghi chậm của nó, và lần resize theo kịch bản ("Đổi kích thước cửa sổ" trong [stability](../research/stability.vi.md)). Số đo macOS chỉ lấy được ở đó.

## Hệ quả

- Chuyển động được vẽ bởi render thread từ các giá trị, nên một lần đứng của chương trình không còn dừng một cú cuộn, một spinner hay một lần fade.
- Input vẫn chờ một frame chậm, như bây giờ. Các bản sửa làm cho những frame đó ngắn lại.
- Bước 1 và 2 đổi thứ mà frame giữ: các offset, và các vị trí tương đối so với cha. Mọi nơi đọc cây đã đặt chuyển sang `Offsets.screen` hoặc các hình chữ nhật của `Index`, từng module một, sau các luật oracle.
- Painter trở thành một bộ ghi các phần. `Snapshot` và các test vẫn vẽ cả frame, bằng cách ghép tại một thời điểm.
