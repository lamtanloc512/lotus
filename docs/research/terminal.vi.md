# Tối ưu terminal: số đo trước và sau, và những gì còn lại

> Bản tiếng Anh: [terminal.md](terminal.md).

Công việc ngày 2026-12-03 trên terminal tích hợp của Lotuspad (`lotus.core.vt`, `Node.Grid`, bộ vẽ lưới,
`lotus.process.PtyProcesses`, `lotus.pad.Terminals`). Mọi số đo dưới đây lấy trên cùng một máy (Apple
M-series, 14 nhân, macOS, Java 25.0.5.1). Các bench nằm trong mã test và chạy bằng tay: `TermBench`
(lotus-pad: pty thật, với một luồng UI giả lập vẽ một khung mỗi 16,7 ms), `GridBench` (lotus-render: vẽ),
`ScrollbackBench` và `VtBench` (lotus-core).

## Những gì sai

1. **Một lỗi crash trong test của bộ vẽ, và một lỗi font thật phía sau.** `GridPaintTest` hỏng với
   `ArrayIndexOutOfBounds`. Test đọc một pixel ngoài ảnh, vì lưới rộng 488 px trong một hộp 380 px: trên
   macOS không có "DejaVu Sans Mono", Core Text không có bí danh `monospace`, và lưới rơi về Helvetica Neue
   (12,2 px một ô thay vì 8,5). Máy nào thiếu font code thì terminal thành font tỉ lệ.
2. **Mỗi lần đọc là một message, được phân tích trên luồng UI.** Trên macOS mỗi lần đọc pty khoảng 1 KB,
   nên `seq` tạo 190.000 message mỗi giây, mỗi cái được `update` phân tích trên luồng UI. Với `yes`, hàng
   đợi lớn không giới hạn (308 MB đang chờ) và Ctrl-C mất 12 giây mới hiện.
3. **Mỗi ô là một `String`.** Một hàng là một `String[]` và một `long[]`, nên một hàng scrollback tốn 1 đến
   2,6 KB.
4. **Bộ vẽ vẽ từng ký tự một**, mỗi ký tự một paragraph: 7,6 ms cho lưới 200x60.
5. **Một dấu kết hợp làm view ném lỗi.** `e` + U+0301 làm một dải tính hai ô cho một ô, dải sau chồng lên
   nó và `Cells` ném `IllegalArgumentException`: bất kỳ chữ Việt nào gõ ở dạng tách dấu.

## Những gì đã đổi

- `SkiaText` phân giải `monospace` thành một font đơn cách đã cài, và `Grids.spec` đặt nó cuối chồng font
  của lưới, nên layout, input và vẽ cùng đo một ô đơn cách. `GridPaintLawsTest`: mọi `Cells` vẽ không ném
  lỗi, bên trong hộp của lưới.
- `TermFeed` (lotus-core) phân tích trên một luồng parser riêng, sau một bộ đệm 256 KB. Khi bộ đệm đầy thì
  luồng đọc chờ, bộ đệm của chính pty đầy và chương trình chờ: back-pressure thay cho một hàng đợi. UI nhận
  `Terminal` mới nhất dưới dạng một frame bất biến tối đa mỗi 8 ms, ngay lập tức sau một lúc yên (nên echo
  không bị chậm), và không bao giờ vẽ dở trong một lần cập nhật đồng bộ (mode 2026, tới 150 ms). `Consoles`
  (Lotuspad) giữ một feed cho mỗi chương trình theo `ProcessId` và đổi kích thước feed với pty cùng lúc.
- Các hàng là mảng phẳng: mỗi ô một mã `int` (0 là trống, -1 là nửa sau của ký tự rộng, một code point,
  hoặc chỉ số một cluster), mỗi ô một kiểu chữ `long`, cả hai được cắt khi hàng cuộn khỏi màn hình, không có
  mảng kiểu chữ khi hàng không có kiểu nào. `Screen.scrolledOff` đếm mọi hàng từng cuộn khỏi màn hình, nên
  khung nhìn đã cuộn lên và vùng chọn ở yên trên chữ của chúng khi output tiếp tục.
- Bộ vẽ vẽ theo dải: `SkiaText.drawCells` dựng một text blob cho mỗi dải và mỗi font, mỗi glyph ở cột của
  nó (ký tự rộng căn giữa trong hai ô, ký tự font thiếu thì lấy từ font dự phòng của hệ thống), và giữ các
  blob theo chữ, spec và kích thước ô. `TermCells` nhớ các hàng đã vẽ theo danh tính, nên một hàng chỉ dịch
  lên thì không tốn gì. `BoxGlyphs` vẽ ký tự khung (đọc từ tên Unicode), khối và dấu ngăn Powerline thành
  hình lấp đầy ô, không hở giữa các hàng dù cao bao nhiêu.
- Reflow: đổi kích thước thì gói lại màn hình chính và scrollback của nó; con trỏ giữ ký tự của nó và dấu
  nhắc ở lại đáy. Nó chạy trong feed, ngoài luồng UI (10.000 hàng mất 3 đến 6 ms).
  Ở dấu nhắc của shell (OSC 133 A, đến khi có C) thì các hàng của dấu nhắc được xoá trắng và giữ nguyên số
  hàng: shell vẽ lại bằng cách lùi lên đúng số hàng nó đã vẽ, và một dấu nhắc bị gói lại sẽ để lại bản sao.

## Số đo

TermBench, 80x24, pty thật (`/tmp/terminal-bench-before.txt`, `-after.txt`):

| Luồng | Trước: message/s, ms UI mỗi khung p95 (max) | Sau |
|---|---|---|
| `seq 1 2000000` | 189.000/s, 13,8 (30,5) | 166/s, 0,25 (16,2) |
| `yes \| head -n 3000000` | 147.000/s, 7,4 (31,9) | 157/s, 0,06 (23,4) |
| `cat` 50 MB | 78.500/s, 164 (164); 80 MB/s | 134/s, 0,66 (4,3); 97 MB/s |
| 100k dòng có màu | 141.000/s, 11,5 (11,5) | 136/s, 0,59 (0,59) |
| `find /` trong 10 s | 17.400/s, 2,9 (19,2) | 176/s, 0,08 (0,33) |
| `yes`, rồi Ctrl-C | tồn 308 MB; dừng 12.074 ms; echo 12.075 ms | tồn 1,1 MB; dừng 34 ms; echo 16 ms |

`seq` và `yes | head` bị giới hạn bởi chính chương trình (chúng ghi từng dòng ra tty), không phải bởi
terminal. "ms UI mỗi khung" là phần của terminal: áp dụng các message và vẽ màn hình thành ô.

GridBench, 200x60 chữ có màu ở scale 2, raster: 7,63 ms mỗi khung trước, 2,40 sau (2,49 khi đang cuộn).

ScrollbackBench, byte heap cho mỗi hàng scrollback (giữ 10.000): 80 cột không màu 1.142 trước, 355 sau; có
màu 1.033 và 791; 200 cột không màu 2.577 và 352; có màu 2.480 và 798.

VtBench (parser và màn hình, khối 64 KB): 104 đến 116 MB/s không màu, 79 đến 111 MB/s có màu; riêng parser
570 đến 614 MB/s. Không đổi về bản chất; công việc đã rời khỏi luồng UI.

## Kiểm tra đúng đắn với chương trình thật

`RealProgramsTest` (tuỳ chọn: `-Dlotus.realPrograms=true`) chạy, trên pty thật trong một HOME tạm: một dòng
tiến độ vẽ lại bằng `\r` và backspace, less (màn hình phụ, lật trang, dấu nhắc trở lại), vim (gõ tiếng Việt,
`:wq`), git log --graph --color, top, man, tmux với hai pane, và một shell có dòng dài được reflow rộng ra và
hẹp lại. Tất cả qua trên macOS.

Thêm vào màn hình: OSC 7 (thư mục, nên tab mới mở ở đó), hyperlink OSC 8 theo ô (giữ qua scrollback và
reflow), ghi clipboard OSC 52 (chỉ copy khi Settings cho phép), số lần chuông, trả lời DECRQM, chuỗi emoji
ZWJ, cờ và VS16 trong một ô rộng, ô trống đệm mà ký tự rộng bị xuống dòng để lại. Báo focus (mode 1004) qua
`onFocus` mới của lưới.

## Cách dùng

Bộ gõ: lưới nghe `onCompose`, nên Telex hiện ngay ở con trỏ, gạch dưới, và chỉ phần đã xác nhận mới được
ghi. Option là Meta là một cài đặt (tắt trên macOS). ⌘C copy, ⌘V dán (có bracket), ⌘K xoá scrollback và giữ
dấu nhắc, ⌘-click mở một địa chỉ trong trình duyệt hoặc `đường_dẫn:dòng:cột` trong editor (tương đối với
thư mục của terminal). Một tab có in ra khi bị ẩn hiện một chấm; khung nhìn đã cuộn lên có một nút nhẹ quay
về output mới nhất; chiều cao panel bị cửa sổ giới hạn và mép của nó theo con trỏ 1:1. Màu lấy từ các khoá
`terminal.*` của giao diện, và chữ giữ độ tương phản 4.5:1 với ô của nó như `minimumContrastRatio` của VS
Code. Chương trình chết theo ứng dụng.

## Những gì còn lại

- ⌘F tìm trong scrollback.
- Thanh cuộn, và cuộn có quán tính ngoài những gì trackpad gửi.
- Con trỏ nhấp nháy (blink của DECSCUSR được đọc, không được vẽ) và cài đặt nhấp nháy.
- Gạch dưới liên kết khi giữ ⌘ trên nó (click thì chạy; chưa có kiểu khi rê chuột).
- Hỏi trước khi đóng tab mà shell đang chạy một lệnh (hiện gửi hang-up cho cả cây tiến trình).
- Tiêu đề tab từ lệnh đang chạy khi shell không đặt (OSC 0 và 2 thì đã theo).
- Vị trí cửa sổ chọn chữ của bộ gõ trên lưới chưa được kiểm tra trong cửa sổ thật (không được phép gửi
  input giả); bản thân phần đang soạn đã được test headless.
- XTVERSION, truy vấn màu OSC 4, 10 và 11, ngăn xếp tiêu đề, DECLRMM, chuyển tiếp DCS.
- Hàng scrollback có màu vẫn giữ một kiểu chữ `long` cho mỗi ô (khoảng 800 byte một hàng); lưu theo dải kiểu
  sẽ giảm một nửa.
- ConPTY trên Windows.
