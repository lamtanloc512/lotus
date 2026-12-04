# Khởi động: thời gian của một lần mở app đi đâu (2026-12-04)

> Bản tiếng Anh cho agent: [startup.md](startup.md). Sửa cả hai trong cùng một commit.

Mục tiêu là biết Lotuspad mất bao lâu từ lúc mở đến khung hình đầu tiên, thời gian đó đi đâu, và cách nào rút ngắn được. Có hai đòn bẩy được cân nhắc: AOT cache của JDK, và sinh class hoặc dữ liệu lúc build để lúc mở app chạy ít hơn.

## Cách đo

Các mốc `Startup` (xem [ADR 0051](../adr/0051-startup.vi.md)) cho thời gian của từng mốc tính từ lúc mở app. Mỗi cấu hình được mở bảy lần dưới Xvfb (OpenGL qua Mesa, 1440×900), với `-Dlotus.startup=exit --fresh --light`, trên thư mục lotus-ui, khi đĩa đã ấm và home để trống. Bảng ghi trung vị của từng mốc. Môi trường: JDK 25.0.5 (Temurin), Linux, 88 jar trên class path (76 MB). Lần mở đầu tiên khi đĩa còn lạnh mất khoảng 4 s và không có trong bảng.

## Kết quả

Đơn vị mili giây tính từ lúc mở, trung vị của bảy lần:

| Mốc | Class từ thư mục | Jar | Jar + AOT cache | LSP4J bỏ chữ ký + AOT cache |
|---|---|---|---|---|
| main | 176 | 170 | 170 | 120 |
| preferences read | 300 | 296 | 256 | 215 |
| search path | 333 | 336 | 280 | 243 |
| services made | 545 | 517 | 326 | 304 |
| fonts open | 582 | 552 | 339 | 317 |
| toolkit up | 663 | 624 | 368 | 349 |
| program started | 821 | 762 | 441 | 417 |
| first layout | 891 | 821 | 471 | 457 |
| first frame | 1005 | 944 | 525 | 522 |

1. **AOT cache cắt khoảng 45% thời gian mở.**
   - Một lần chạy huấn luyện (`-XX:AOTCacheOutput=lotus.aot`, cùng class path, thoát sau khung hình đầu tiên) ghi ra một cache 35 MB, chứa khoảng 4.200 class đã nạp và đã link, kể cả lambda.
   - Lần mở có `-XX:AOTCache=lotus.aot` nạp gần như mọi class từ cache này.
   - Cache chỉ chứa class đọc từ jar, không chứa class đọc từ thư mục, và phải dùng với đúng class path đã huấn luyện.
2. **Jar có chữ ký nằm ngoài cache, và việc kiểm chữ ký tốn khoảng 50 ms trước `main`.**
   - Hai jar của LSP4J có chữ ký. Việc nạp `Lotuspad` chạm tới chúng, nên chứng chỉ bị đọc trước khi `main` chạy (RSA key factory, kiểm tra thuật toán bị cấm).
   - Bỏ chữ ký thì `main` tới sớm hơn 50 ms, nhưng khung hình đầu tiên không sớm hơn, vì các pha sau phải chờ việc khác.
3. **Phần khởi tạo tĩnh của chính Lotuspad nhỏ.**
   - Khi có cache, class initialiser của `Lotuspad` bắt đầu ở khoảng 130 ms, và `main` tới sau đó khoảng 40 ms.
   - Phần lớn 40 ms đó là `ZedKeys` (khoảng 100 hàng chuỗi phím), `PadCommands` (registry, keymap, thanh menu) và `Lotuspad.MENUS`.
   - Chạy lần thứ hai trong cùng JVM, dựng các hàng mất 2 ms và keymap chưa tới 1 ms. Cái giá của lần đầu là lần thực thi đầu tiên: interpreter, bootstrap của lambda và của switch theo pattern. Bản thân công việc không tốn mấy.
4. **Một hello world tới `main` trong 23 ms, và trong 27 ms với toàn bộ class path của Lotuspad.** Độ dài class path không phải là cái giá.
5. **Các pha sau `main`, khi có cache:**
   - đọc preferences và log: khoảng 95 ms;
   - `PATH` của login shell: khoảng 28 ms;
   - dịch vụ (LSP client, git, agent, process): khoảng 60 ms;
   - font: 13 ms;
   - bộ công cụ cửa sổ: 32 ms;
   - khởi chạy chương trình (`init` và `view` đầu tiên): khoảng 67 ms;
   - layout đầu tiên: 40 ms;
   - khung hình đầu tiên: khoảng 65 ms.

## App đã đóng gói

Image jpackage cho Linux, mở bằng chính launcher của nó, từ một thư mục khác với nơi nó được làm ra (như khi AppImage được mount), bảy lần, lấy trung vị:

| Image | main | first frame |
|---|---|---|
| runtime của jpackage như cũ (không có archive class data) | 227 | 1167 |
| có archive class data của JDK (`--generate-cds-archive`) | 186 | 1071 |
| có AOT cache của Lotuspad, đã chuyển chỗ | 246 | 650 |
| AppDir có AOT cache, đã chuyển chỗ | 247 | 594 |

Khi có cache, 4.775 class được nạp từ cache và khoảng 90 class thì không (các class của switch theo pattern, sinh ra lúc chạy). Chuyển thư mục không làm cache mất hiệu lực. Tạo cache làm việc đóng gói lâu thêm vài giây và image nặng thêm 39 MB.

## Các phương án đã cân nhắc

- **Đóng gói kèm AOT cache (đã làm).** Đây là khoản tiết kiệm lớn nhất với ít thay đổi nhất.
  - Script đóng gói chạy một lần mở huấn luyện của app đã đóng xong trên máy build (`train-aot.sh`), rồi thêm `-XX:AOTCache` vào launcher. Lần huấn luyện cần màn hình: runner của bản phát hành có sẵn, trên Linux thì dùng Xvfb.
  - Cache gắn với bản build JDK và với class path, nên được tạo sau khi jpackage đã sắp xếp runtime và các jar.
  - Cache không đọc được thì JVM báo lỗi ra standard error, và app vẫn mở được mà không có nó.
- **Sinh bảng lệnh, keymap và menu lúc build.**
  - Các framework làm việc lúc build lợi nhiều nhất nhờ bỏ được reflection, quét class path và proxy lúc khởi động. Lotuspad không có thứ nào như vậy: các registry của nó vốn đã là code thường.
  - Code được sinh ra vẫn chạy lúc mở app. Dữ liệu đọc từ file thì bớt được phần parse nhưng lại thêm một bộ đọc.
  - Đằng nào thì mức lợi tối đa cũng khoảng 40 ms, và còn ít hơn khi cache đã link sẵn các class đó.
- **Native image.** Chưa làm lúc này, vì vướng:
  - JNI và upcall FFM trong bộ công cụ cửa sổ và Skia;
  - reflection trong các thư viện JSON và LSP;
  - language server được quản lý cần `java.home/bin/java`;
  - không nạp class lúc chạy được, mà hệ plugin thì cần.
- **Đưa việc ra khỏi đường găng (đã làm).** Xem dưới đây.

## Ra khỏi đường găng

Các mốc chi tiết hơn (không giữ lại trong code) chia nhỏ các pha sau `main`, khi có AOT cache, bảy lần, lấy trung vị:

| Việc | Trước | Sau | Thay đổi |
|---|---|---|---|
| Đọc keymap của người dùng (`loadKeys`) | 49 ms | dưới 1 ms | file không có luật nào thì không so với bộ mặc định: phép so cũ duyệt cả registry hai lần |
| Dựng các language client (`new LspClients`) | 37 ms | dưới 1 ms | HTTPS client, vốn phải dựng TLS, được dựng ở request đầu tiên |
| `PATH` của login shell | 24 ms ở đây, 1,3 s đo trên một máy Mac | 2 ms | `PATH` đã lưu được dùng ngay; câu trả lời của shell được lưu cho lần mở sau |
| Layout đầu tiên | 59–72 ms | khoảng 28 ms | font được mở và vài chữ được shape trên thread khác, trong lúc đọc cài đặt và dựng dịch vụ |
| **Khung hình đầu tiên** | **507 ms** | **450 ms** | |

Thời gian của login shell tùy vào cách người dùng cấu hình shell: trên máy đã đo, nó mất 1,3 s và lần mở phải chờ. Giờ thì chỉ lần mở đầu tiên còn phải chờ.

Phần còn lại:
- JVM và cache trước `main`: khoảng 170 ms;
- cài đặt agent: khoảng 20 ms, vì view đầu tiên cần hiện chúng;
- bộ công cụ cửa sổ: khoảng 35 ms;
- `view` và layout đầu tiên: khoảng 50 ms;
- lần vẽ đầu tiên: khoảng 40 ms.
