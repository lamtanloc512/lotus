# 144. Lotuspad được build từ Lotus Studio; module lotus-pad bị deprecated

> Bản tiếng Anh: [0144-lotuspad-built-from-lotus-studio.md](0144-lotuspad-built-from-lotus-studio.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-14
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Lotus Studio (ADR 0110), tức Lotuspad dựng lại theo từng tầng, giờ làm được những gì
  Lotuspad đầu tiên (`lotus-pad`) làm, các phần cuối là inlay hint và màu semantic (ADR 0139), xem
  file bên cạnh chat (ADR 0140), Reveal Package và log của language server. Các bản phát hành vẫn
  build `lotus-pad`, còn Studio chỉ có một thư mục Linux làm tạm: không AppImage, không app Mac,
  không bộ cài Windows, và nó bỏ qua tham số dòng lệnh, nên `lotuspad ~/code` và `%f` của desktop
  entry không mở gì.

## Quyết định

**Sản phẩm vẫn là Lotuspad; code của nó là `lotus-studio`.** Những gì người dùng thấy đều ghi
Lotuspad: tiêu đề cửa sổ, tiêu đề của editor trống, mọi thông báo, các gói cài và tên file. Code giữ
tên của nó (`lotus-studio`, `lotus.studio`, "Lotus Studio" trong Javadoc), và thư mục riêng
`~/.lotus-studio`, có định dạng file khác với `~/.lotuspad` của Lotuspad đầu tiên.

**Nó đọc tham số dòng lệnh.** `lotuspad [thư mục | file] [--dark | --light]` (`boot.Launch`, thuần):
một thư mục được mở thay cho thư mục mở lần trước, một file mở thư mục của nó rồi tới chính nó, cờ
giao diện đặt chế độ sáng tối của hệ thống; từ nó không biết thì bỏ qua. Quarkus trao các từ cho
producer của program (`@CommandLineArguments`).

**Nó được đóng gói từ `lotus-studio/packaging`:**

- `app-image.sh`, Linux và Windows (Git Bash): app image jpackage của app Quarkus với runtime Java 25
  riêng (giữ `bin/java`), launcher `Lotuspad`, `lotus-agent` (một script chạy trên runtime đi kèm với
  các jar `lib/main` của app), thư viện AccessKit trong runtime (`LOTUS_ACCESSKIT`, không thì build
  bằng cargo), và AOT cache từ một lần chạy huấn luyện (`train-aot.sh`, `-Dlotus.startup=exit`); trên
  Linux thêm `install.sh` và `lotuspad.desktop`.
- `linux/build-appimage.sh` và `AppRun` (`agent …` hoặc link tên `lotus-agent` chạy agent),
  `windows/build-windows.sh` và `Lotuspad.iss`, và `macos/build-app.sh` với `train-app.sh` và
  `sign-app.sh` (JRE của Temurin trong `Contents/`, app Quarkus trong `Resources/app`, ký và notarize
  như trước). Chúng giữ các định danh của Lotuspad đầu tiên, bundle id `dev.lotusui.lotuspad` trên Mac
  và AppId của bộ cài, nên bản mới cài đè lên bản cũ.
- App Mac chỉ build được trên máy Mac cùng CPU: app Quarkus ghi tên các jar lúc build, trong đó có
  thư viện Skia của máy build, nên không tráo jar của máy khác vào được.

**Release workflow build `lotus-studio`** (`mvn -pl lotus-studio -am install`) và phát hành
`Lotuspad-<version>-…` với tên như trước.

**`lotus-pad` bị deprecated:** không phát hành và không sửa nữa, ghi rõ trong pom, Javadoc của package
và trên stderr khi nó chạy. Nó còn trong build chừng nào `lotus-parity` còn vẽ nó cạnh Lotus Studio,
và bị xoá khi danh sách parity trống.

## Hệ quả

- Một lần chạy image đo ở đây: frame đầu sau 2,4 giây có AOT cache, 4,3 giây khi không có.
- Luật: `LaunchTest` (không từ nào thì không yêu cầu gì; từ đầu tiên không phải cờ là đích, được đổi
  thành đường dẫn tuyệt đối; cờ giao diện cuối cùng thắng).
- Thiết lập, session và key của Lotuspad đầu tiên (`~/.lotuspad`) không được chuyển; Lotus Studio đọc
  những gì nó được làm để đọc (danh sách bot, setup của Claude Code và Codex) và giữ phần của riêng nó.
- Trên Linux, WM_CLASS của cửa sổ là `lotuspad` (`WindowOptions.appId`, từ `lotus.studio.window.app-id`;
  cửa sổ mặc định là `lotus`), desktop entry ghi `StartupWMClass=lotuspad`, nên cửa sổ đang chạy mang icon
  của entry; `install.sh` làm mới icon cache của người dùng và ghi đường dẫn đầy đủ của launcher vào `Exec`, vì
  PATH của phiên desktop thường thiếu `~/.local/bin` và entry có chương trình không tìm thấy sẽ bị ẩn
  (`WindowOptionsTest`).
