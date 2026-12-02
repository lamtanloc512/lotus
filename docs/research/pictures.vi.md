# Ảnh trong cây node

> Bản tiếng Anh cho agent: [pictures.md](pictures.md).

Quyết định ngày 2026-12-02, cho nửa trình xem (viewer) của task 1.13 trong [`lotuspad-plan.md`](lotuspad-plan.md).

## Câu hỏi

Một view phải hiển thị được PNG, JPEG, GIF, WebP hay BMP. Ba ràng buộc quyết định ảnh đến node bằng đường nào:

- `lotus.core` dàn trang cây node và chỉ được đọc `java.base`, nên nó không giải mã được ảnh. Nhưng nó vẫn cần kích thước ảnh theo pixel.
- `view` chạy mỗi frame và phải rẻ: không giải mã, không sao chép, không băm gì trong mỗi frame.
- Runtime so sánh các node, nên phép so sánh bằng của ảnh phải rẻ và phải đúng nghĩa.

## Hai cách

| | Đọc kích thước từ header, bằng Java thuần | Giải mã một lần trong `Cmd` qua `lotus.render` |
|---|---|---|
| Node giữ gì | Các byte đã mã hoá, định dạng và kích thước | Một handle tới pixel đã giải mã, hoặc một id vào bảng của renderer |
| Ai giải mã | Renderer, ở lần vẽ đầu, có cache | Command, trước khi view thấy ảnh |
| Bộ nhớ native | Renderer giữ, vì nó biết khi nào ảnh rời màn hình | Một giá trị trong model giữ; ai giải phóng khi model bỏ nó? |
| Headless và dàn trang | Biết kích thước mà không cần Skia: test, tree dump, layout đều chạy | Layout cần kích thước của handle; headless cần Skia |
| Chi phí | Vài chục dòng cho mỗi định dạng, có property test | Một tài nguyên native nằm trong lõi hàm |

Cách thứ hai đặt một tài nguyên có vòng đời vào một giá trị (trái với `paradigm-choice`: "code FP không giữ tham chiếu tới đối tượng OOP có vòng đời"). Cách thứ nhất giữ model thuần và để bộ nhớ native ở vỏ. Ta chọn cách thứ nhất.

## Quyết định

- `lotus.api.Image` là một giá trị: các byte đã mã hoá (sao chép khi nhận, trả ra dạng chỉ đọc), `Format`, chiều rộng và chiều cao theo pixel. `Image.of(bytes)` chỉ đọc header (chunk IHDR của PNG, logical screen của GIF, info header của BMP, các chunk VP8, VP8L và VP8X của WebP, start-of-frame đầu tiên của JPEG) và trả về rỗng với mọi thứ khác. Nó không bao giờ ném ngoại lệ. Hai ảnh bằng nhau khi byte bằng nhau; hash tính một lần; cùng một instance thì so sánh tức thì.
- Chương trình tạo ảnh một lần, ở chỗ nó đọc file (trong một `Cmd`), giữ ảnh trong state và truyền cùng instance đó cho mọi view. Không có gì chạy mỗi frame.
- `Node.Picture(image, fit, style)` là một node lá, tạo bằng `ui.picture(image)`. Layout tính kích thước từ số pixel, một pixel logic cho một pixel ảnh: không đặt gì thì là kích thước tự nhiên, thu nhỏ lại vừa chiều rộng được cho; chỉ đặt `width` thì chiều cao giữ đúng tỉ lệ; chỉ đặt `height` thì chiều rộng giữ đúng tỉ lệ (tối đa bằng chiều rộng được cho); đặt cả hai, `grow`, hoặc cha kéo giãn thì là hộp được cho. `Layout.fit(picture, box)` cho biết ảnh được vẽ ở đâu trong hộp: giữ tỉ lệ, ở giữa, không bao giờ ra ngoài hộp, to nhất có thể (`CONTAIN`) hoặc thêm điều kiện không to hơn kích thước tự nhiên (`SCALE_DOWN`), hai giá trị `object-fit` mà một trình xem cần. Màu nền của style phủ phần ảnh chiếm, nên pixel trong suốt để lộ màu đó.
- Tree dump in ra `picture png 640x480 [x,y wxh]`, để test headless đọc được.
- Renderer (`PictureCache` trong `lotus.render`) giải mã ảnh ở lần vẽ đầu bằng codec của Skia thành pixel raster và giữ lại. Nó nhận ra ảnh theo instance, qua một weak reference: khi chương trình bỏ ảnh, pixel được giải phóng ở lần vẽ sau. Nó cũng giữ tối đa 64 ảnh và 512 MB pixel, bỏ ảnh lâu nhất chưa vẽ trước. Ảnh quá 64 triệu pixel thì không giải mã. Ảnh không giải mã được (hoặc quá lớn) được nhớ là lỗi và vẽ thành một ô mờ có viền mảnh; việc vẽ không bao giờ ném ngoại lệ.

## Các định luật và nơi kiểm tra

| Định luật | Test |
|---|---|
| `Image.of` không ném ngoại lệ với mọi chuỗi byte, và không báo một ảnh rỗng | `ImageLawsTest` (lotus-api) |
| Với header sinh ra cho từng định dạng, `Image.of` trả lại đúng định dạng và kích thước đã ghi | `ImageLawsTest` |
| Không đặt gì: kích thước là số pixel khi vừa chiều rộng, nếu không thì bằng chiều rộng được cho, giữ tỉ lệ | `PictureLayoutLawsTest` (lotus-core) |
| Đặt một cạnh: cạnh kia giữ tỉ lệ (với chiều cao đặt sẵn, khi còn chỗ) | `PictureLayoutLawsTest` |
| Khi không bị kéo giãn, hộp sau dàn trang giữ tỉ lệ của ảnh | `PictureLayoutLawsTest` |
| Hình chữ nhật được vẽ nằm trong hộp, ở giữa, giữ tỉ lệ; `CONTAIN` chạm hai cạnh; `SCALE_DOWN` không vượt kích thước tự nhiên | `PictureLayoutLawsTest` |
| Mọi định luật flex vẫn đúng khi có ảnh trong các node lá | `LayoutPropertiesTest` (cây ngẫu nhiên giờ có ảnh) |
| Pixel của một ảnh một màu nằm đúng chỗ layout đặt; mọi định dạng giải mã được; giải mã một lần qua nhiều frame; được giải phóng khi không còn ai giữ; có giới hạn | `PictureTest` (lotus-render) |

## Chưa làm

Phóng to và kéo, ảnh động (GIF hiện frame đầu), hướng EXIF của JPEG, SVG (nó là văn bản), ảnh nguồn HiDPI hai pixel mỗi point.
