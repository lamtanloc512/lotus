# Hiệu năng: chi phí không tăng theo độ dài phiên

> Bản tiếng Việt để đọc. Agent dùng [SKILL.md](SKILL.md) (tiếng Anh). Sửa bản nào thì sửa cả bản kia trong cùng commit.

Câu hỏi cho mọi thay đổi: **một bước, một frame hay một từ được stream có tốn hơn khi phiên dài gấp mười không?**
Nếu có thì đó là lỗi, kể cả khi số đo hôm nay trông vẫn ổn. Mỗi quy tắc dưới đây ứng với một lỗi có thật đã làm một
phiên 2.000 mục tốn 60 đến 80 ms mỗi frame (xem `docs/research/stability.vi.md`, "Phiên dài", và ADR 0059).

## 1. Mỗi cây đã layout chỉ duyệt một lần

- Không bao giờ duyệt cả cây đã đặt chỗ trong một bước, một tick hay một lần di chuột. Những gì runtime tìm ở mỗi bước
  thuộc về `Index` (dựng một lần cho mỗi `Measured`, `Measured.index()`); các bước sau chỉ ghé những box nó liệt kê.
- Một loại box mới mà runtime phải tìm (lưới cần báo kích thước, box cần hiện ra) là một danh sách mới trong `Index`,
  không phải một lần duyệt mới trong `Interaction`.
- Một bước không đổi gì thì trả về sớm (`settled`, các đường tắt trong `refresh`) và không cấp phát gì.

## 2. Dùng lại theo danh tính

- `Layout.measure(tree, viewport, text, previous)` lấy lại mọi box có node **cùng instance** với lần trước. Vậy view
  phải trả về cùng instance `Node` cho phần nào có đầu vào không đổi: memo phần đó theo những gì nó đọc
  (`HarnessView.PARTS`, `PartKey`).
- Khoá memo so giá trị lớn theo danh tính (`Same`), không bao giờ bằng `equals` sâu trên cả transcript.
- Một record sao chép collection khi tạo (`List.copyOf`, `Map.copyOf`) sẽ có danh tính mới mỗi lần: intern nó ở nơi
  đọc (`lastChanges`), nếu không memo sẽ miss ở mọi frame.
- State bằng nhau thì không vẽ gì: `Loop.frame()` trả về sớm khi state, lỗi và độ cũ không đổi.
- Một danh sách lớn dần theo phiên chỉ đặt những gì gần view: một cột theo cửa sổ (`windowed()`, ADR 0061). Box được đặt, `Index` và mọi bước của runtime (tick, di chuyển, lăn chuột, refresh) khi đó tốn như nhau ở 500 mục và ở 8.000.
- Một phép biến đổi cây trả về chính đầu vào khi bên dưới không có gì đổi (`Scrolling.shift` giữ các box không di
  chuyển), để cấu trúc được dùng chung chứ không bị sao chép.

## 3. Cache vừa với tập đang dùng

- View vẽ mọi mục theo thứ tự ở mỗi frame. Một LRU nhỏ hơn số mục khi đó **miss mọi lần tra** (truy cập vòng). Đặt cỡ
  cache theo mục cho phiên dài nhất (8.192 mục) và giới hạn cả số ký tự hoặc byte (`Memo(entries, weight)`).
- Mọi cache, map và list lớn dần theo lúc dùng đều có giới hạn: số mục **và** số byte. Map theo file, thread hay
  request là một LRU có trần (`CodexServer.known`, 256).
- Cache đọc mỗi frame phải hit; kiểm tra tỉ lệ hit bằng `LongBench` ở 2.000 mục.

## 4. Không I/O, không chặn trong view hay update

- View không bao giờ gọi `Files.*`, chạy tiến trình hay đọc đồng hồ không lấy từ state. Một đường dẫn chứa gì thì tra
  một lần rồi memo (`HarnessView.held`), và việc đụng đĩa là một `Cmd`.
- Mã hoá, lưu và parse thứ lớn chạy ngoài UI thread (`Cmd.perform` trên virtual thread).

## 5. Buffer có giới hạn cho mọi thứ từ bên ngoài

- Output của tiến trình, log, stream từ server: giữ phần đầu và phần cuối (`Captured`) hoặc một vòng các khúc dùng
  chung (`OutputTail`), và đếm phần bị cắt. Không bao giờ `readAllBytes` hay dùng `StringBuilder` không giới hạn cho
  thứ một lệnh in ra.
- Một lần nối chỉ sao chép các byte mới; không dựng lại cả buffer cho mỗi khúc.

## 6. Vòng lặp nóng không cấp phát thứ tránh được

- Không dùng stream trong code chạy cho từng node (`HitTest.pressable` từng tạo một stream cho mỗi box: 670 MB trong
  một profile). Dùng vòng lặp thường.
- Không box hoá: `Map<K, Float>.getOrDefault(id, 0f)` cấp phát một `Float` mỗi lần gọi. Đọc bằng `get` rồi so với
  `null`.
- Không `List.copyOf(path)` cho từng node. Dùng chung cấu trúc: đường dẫn nối tiếp đường dẫn của cha
  (`FocusTree.Trail`), id liên kết (`NodeId.child`).
- Chỉ cấp phát bản sao khi có gì đó khác (sao chép ở lần đổi đầu tiên), và trả về đầu vào khi không có gì đổi.

## 7. Đo trước và sau

- Thay đổi ở view, `Interaction`, `Layout`, `Scrolling`, `Index`, `Loop`, một cache hay một buffer phải đo bằng
  `LongBench` (trong test của `lotus-pad`; `frames` với `-Dbench.items=500,2000`) trước và sau, và `SpinBench` khi đụng
  tới animation. Ghi số vào `docs/research/stability.md` (cả hai ngôn ngữ).
- Để tìm chỗ tốn, ghi JFR (`-XX:StartFlightRecording=settings=profile`) rồi cộng `jdk.ExecutionSample` và
  `jdk.ObjectAllocationSample` theo các frame `lotus.` đầu tiên. Sửa dòng lớn nhất, rồi đo lại.
- CPU của container dao động: chạy hai lần, so trung vị và lượng cấp phát mỗi lần gọi, không so một p95 đơn lẻ.

## Checklist review

- [ ] Không có gì mới duyệt cả cây ở mỗi bước; thứ runtime cần ở mỗi bước nằm trong `Index`.
- [ ] Phần không đổi của view là cùng instance `Node` ở frame sau (memo theo những gì nó đọc, khoá theo danh tính).
- [ ] Không khoá memo nào bị dựng lại mỗi frame; collection bị sao chép thì được intern.
- [ ] Mọi cache hay map mới có giới hạn cả số mục và số byte, và đủ lớn cho phiên 2.000 mục.
- [ ] Không `Files.*`, tiến trình hay lời gọi chặn trong `view` hay `update`.
- [ ] Output từ bên ngoài có giới hạn (đầu và cuối, vòng, trần).
- [ ] Không stream, box hoá hay sao chép theo từng node trong vòng lặp theo node; đầu vào không đổi thì trả về nguyên.
- [ ] Số `LongBench` trước và sau có trong `stability.md` (en và vi).
