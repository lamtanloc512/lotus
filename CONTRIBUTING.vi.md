# Đóng góp cho Lotus và Lotuspad

> Bản tiếng Anh: [CONTRIBUTING.md](CONTRIBUTING.md).

Cảm ơn bạn đã giúp. Báo lỗi, ý tưởng, tài liệu và code đều được chào đón.

## Báo lỗi

Mở một issue, kèm theo:

- bạn đã làm gì, bạn mong đợi gì, và điều gì đã xảy ra;
- nền tảng của bạn (macOS, Windows hay Linux, và loại CPU), và phiên bản hoặc commit của Lotuspad;
- log của Lotuspad nếu nó không mở được: `~/Library/Logs/Lotuspad.log` trên macOS,
  `~/.local/state/lotuspad/lotuspad.log` với bản AppImage, hoặc terminal mà bạn đã chạy nó.

## Build và chạy test

Cần JDK 25 và Maven 3.9. Trên Linux, Skia cần thêm `libegl1`.

```bash
mvn -q verify
```

Lệnh này chạy mọi unit test, property test và test giao diện không cửa sổ. Các test khởi động language server thật
sẽ được bỏ qua khi máy không có server đó, hoặc luôn bỏ qua với `-Dlotus.skipRealServers=true`. Chạy test của một
module bằng `-pl`:

```bash
mvn -q -pl lotus-core -am verify
```

Một thay đổi về những gì được vẽ chỉ xong khi bạn đã nhìn tận mắt. Hãy vẽ ảnh không cần cửa sổ (xem
[tham quan framework](docs/guide/framework.vi.md)) hoặc chạy Lotuspad (xem [README](README.vi.md#cài-đặt)), rồi xem
kết quả.

## Code được viết thế nào

Các quy tắc nằm trong [`CLAUDE.md`](CLAUDE.vi.md) và trong các skill thiết kế ở [`.claude/skills`](.claude/skills).
Tóm tắt:

1. **Java 25, không dùng tính năng preview.** Mỗi module Maven là một module JPMS.
2. **Lõi hàm, vỏ hướng đối tượng.** `update`, `view`, dàn trang và diff là hàm thuần trên record bất biến và sealed
   type. Tài nguyên native và vòng lặp sự kiện là đối tượng có thể đóng. Hiệu ứng là giá trị `Cmd`.
3. **Mỗi luật có một property test** (jqwik), và code lõi không được merge nếu thiếu test. Hãy ưu tiên test không
   cửa sổ (`Headless`) gõ phím và click, hơn là test gọi phương thức private.
4. **Chọn mô hình trước.** Một kiểu, module hay API mới bắt đầu bằng skill `paradigm-choice`. Sau đó theo skill hợp
   với việc đang làm (`ui-architecture`, `java-api-design`, `java-types-generics`, `java-errors-concurrency`,
   `fp-in-java`, `fp-algebraic-design`, `performance`), và chạy checklist của nó khi review.
5. **Tài liệu song ngữ.** `README.md`, `CLAUDE.md`, `CONTRIBUTING.md`, các file `SKILL.md` và `docs/**/*.md` viết bằng
   tiếng Anh, và mỗi file có bản tiếng Việt nằm cạnh (`*.vi.md`). Sửa cả hai trong cùng một commit. Nếu bạn không
   viết được tiếng Việt, hãy ghi rõ trong pull request, và người duy trì sẽ bổ sung bản dịch.

## Gửi thay đổi

1. Fork repository và tạo nhánh từ `main` mới nhất.
2. Mỗi pull request chỉ một chủ đề, có test và tài liệu đi kèm trong cùng thay đổi.
3. Chạy `mvn -q verify` trước khi push.
4. Mô tả những gì đã đổi và vì sao. Kèm ảnh chụp cho mọi thứ nhìn thấy được.

Khi gửi đóng góp, bạn đồng ý rằng nó được cấp phép theo [Apache License 2.0](LICENSE), như phần còn lại của dự án.
