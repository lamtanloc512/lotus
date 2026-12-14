# 144. Lotus Studio thay Lotuspad trong các bản phát hành

> Bản tiếng Anh: [0144-lotus-studio-replaces-lotuspad.md](0144-lotus-studio-replaces-lotuspad.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-14
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Lotus Studio (ADR 0110) giờ làm được những gì Lotuspad làm, các phần cuối là inlay
  hints và màu semantic (ADR 0139), xem file bên cạnh chat (ADR 0140), Reveal Package và log của
  language server. Các bản phát hành vẫn build Lotuspad, còn Studio chỉ có một thư mục Linux làm
  tạm: không AppImage, không app Mac, không bộ cài Windows, và nó bỏ qua tham số dòng lệnh, nên
  `lotus-studio ~/code` và `%f` của desktop entry không mở gì.

## Quyết định

**Studio đọc tham số dòng lệnh.** `lotus-studio [thư mục | file] [--dark | --light]` (`boot.Launch`,
thuần): một thư mục được mở thay cho thư mục mở lần trước, một file mở thư mục của nó rồi tới chính
nó, cờ giao diện đặt chế độ sáng tối của hệ thống; từ nó không biết thì bỏ qua. Quarkus trao các từ
cho producer của program (`@CommandLineArguments`).

**Studio có bộ đóng gói riêng, trong `lotus-studio/packaging`:**

- `app-image.sh`, Linux và Windows (Git Bash): app image jpackage của app Quarkus với runtime Java 25
  riêng (giữ `bin/java`), launcher `LotusStudio`, `lotus-agent` (một script chạy trên runtime đi kèm
  với các jar `lib/main` của app), thư viện AccessKit trong runtime (`LOTUS_ACCESSKIT`, không thì build
  bằng cargo), và AOT cache từ một lần chạy huấn luyện (`train-aot.sh`, `-Dlotus.startup=exit`); trên
  Linux thêm `install.sh` và desktop entry.
- `linux/build-appimage.sh` và `AppRun` (`agent …` hoặc link tên `lotus-agent` chạy agent),
  `windows/build-windows.sh` và `LotusStudio.iss` (Inno Setup, AppId riêng nên cài được cạnh
  Lotuspad), và `macos/build-app.sh` với `train-app.sh` và `sign-app.sh` (JRE của Temurin trong
  `Contents/`, app Quarkus trong `Resources/app`, ký và notarize như trước).
- App Mac chỉ build được trên máy Mac cùng CPU: app Quarkus ghi tên các jar lúc build, trong đó có
  thư viện Skia của máy build, nên không tráo jar của máy khác vào được.

**Release workflow build Lotus Studio** (`LotusStudio-<version>-…`, giữ nguyên đuôi tên nên nút tải
của website vẫn tìm thấy) từ `mvn -pl lotus-studio -am install`.

**Lotuspad nghỉ hưu:** không phát hành và không sửa nữa. Module của nó còn trong build chừng nào
`lotus-parity` còn vẽ nó cạnh Studio; nó bị xoá khi danh sách parity trống.

## Hệ quả

- Một lần chạy image đo ở đây: frame đầu sau 2,4 giây có AOT cache, 4,3 giây khi không có.
- Luật: `LaunchTest` (không từ nào thì không yêu cầu gì; từ đầu tiên không phải cờ là đích, được đổi
  thành đường dẫn tuyệt đối; cờ giao diện cuối cùng thắng).
- Chữ trên website và icon của sản phẩm vẫn ghi Lotuspad; chúng đổi cùng website.
