# 60. Phiên lưu theo khối

> Bản đọc tiếng Việt của [0060-sessions-saved-by-blocks.md](0060-sessions-saved-by-blocks.md). Sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-04
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Xem [ADR 0009](0009-sessions-on-disk.vi.md) và [`stability.vi.md`](../research/stability.vi.md), "Phiên dài". Một phiên được ghi toàn bộ ở cuối mỗi lượt và ở mỗi lần duyệt. Mỗi checkpoint giữ toàn bộ text của file nó, nên một phiên đã sửa 100 file trong 5 lượt là một file 14 MB ở 2.000 mục: 41 ms để mã hoá, 66 ms để đọc lại, và 14 MB được ghi cho mỗi lượt dù thay đổi rất ít.

## Quyết định

Một file phiên được ghi toàn bộ một lần cho mỗi lần chạy, rồi lớn dần theo các khối chỉ chứa những gì đã đổi. Định dạng phiên bản 6 của `SessionCodec`.

- **Một text chỉ được ghi một lần.** Text của một checkpoint và các text trước, sau và đã chấp nhận của một thay đổi là các dòng `text` riêng, có đánh số, và các dòng dùng một text thì gọi nó bằng số. Các text bằng nhau chỉ ghi một lần. Một text mà file của nó đã có phiên bản trước trong file thì được ghi thành các chỉnh sửa theo dòng từ phiên bản đó (`TextDelta`: các đoạn giữ, bỏ và thêm dòng) khi nó ngắn hơn ba phần tư độ dài của text. Việc tìm chỉnh sửa có giới hạn (tối đa 2.000 dòng thay đổi và 4 triệu số nguyên trạng thái), nên hai text lớn khác nhau được ghi nguyên chứ không tìm. Luật (`TextDeltaLawsTest`): một bản vá trả lại đúng text của nó, có hoặc không có ngắt dòng cuối và giữ nguyên `\r`; một bản vá không khớp với base của nó thì đọc ra là không có text, không bao giờ là exception.
- **Một lần lưu sau thêm một khối.** `SessionCodec.append(written, saved)` ghi các trường của phiên, các mục kể từ mục đầu tiên không phải cùng instance với mục đã ghi trước đó, mọi thay đổi (dưới dạng số text), các text chưa ghi trước đó, và một dòng `end`. `SessionFiles` giữ, cho mỗi file, những gì lần chạy này đã ghi vào nó (`SessionCodec.Written`) và nối khối vào. Lần lưu đầu tiên của một phiên trong một lần chạy ghi toàn bộ file (vào một file tạm, rồi chuyển đè lên file cũ). Cũng vậy với một lần lưu mà file không đúng cỡ như lần chạy này đã để lại, và một lần lưu mà các khối đã lớn hơn cỡ của cả file mà chúng nối vào (hoặc 64 KB).
- **Một khối bị cắt dở thì được bỏ qua.** Một sự cố trong lúc nối để lại một khối không đọc được đến cuối; nó bị bỏ cùng mọi thứ sau nó, và file đọc ra như trước khi có nó. Luật (`SessionCodecLawsTest`): một file cùng các khối của nó đọc ra như toàn bộ file của phiên cuối; cùng file đó với khối cuối bị cắt ở bất kỳ đâu đọc ra như file trước nó.
- **Dòng cuối là bản tóm tắt.** Mỗi dòng `end` ghi thời điểm lưu, tiêu đề và các số đếm, và phải khớp với những gì nó kết thúc. Danh sách History đọc 11 dòng đầu của một file và dòng cuối của nó (từ 8 KB cuối), nên nó hiện tiêu đề và thời gian của khối cuối.
- **`Session.apply` giữ nguyên.** Đo cho mỗi delta được stream: tối đa 32 µs và 186 KB cấp phát, ở 5.000 mục với một câu trả lời dài 100.000 ký tự. Chi phí tăng dần là chép danh sách mục và text của câu trả lời, cả hai đều tuyến tính và thấp hơn nhiều so với một frame. Giữ câu trả lời trong một rope sẽ đổi mọi nơi đọc `Session.Reply` mà không có lợi ích đo được.

Ở 2.000 mục với 100 file được sửa trong 5 lượt mỗi file, trên CPU:

| | Phiên bản 5 | Phiên bản 6 |
|---|---|---|
| File | 14.338 KB | 879 KB |
| Mã hoá toàn bộ file | 41,2 ms | 3,4 ms |
| Đọc lại | 66,0 ms | 4,2 ms |
| Một lần lưu của một lượt | ghi 14 MB | một khối 4 KB, 0,4 ms |

File phiên bản 1 đến 5 đọc như trước; Lotuspad ghi phiên bản 6, mà các phiên bản cũ hơn từ chối theo tên.
