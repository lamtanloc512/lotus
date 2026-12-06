Lotuspad 0.1.1 cho macOS (bản thử, chưa ký)

1. Kéo Lotuspad.app vào thư mục Applications.
2. Vì app chưa được Apple ký, lần đầu hãy chạy lệnh này trong Terminal:
       xattr -dr com.apple.quarantine /Applications/Lotuspad.app
   (hoặc nhấp chuột phải vào app > Open > Open).
3. Mở app: nó mở lại thư mục lần trước (lần đầu là thư mục nhà). ⌘O hoặc nút thư mục
   trên thanh trên cùng để mở thư mục khác. Theme tối tự bật khi macOS ở chế độ Dark.

Chạy từ Terminal để chọn thư mục hoặc màu cú pháp:
    /Applications/Lotuspad.app/Contents/MacOS/lotuspad-launch ~/code --syntax ~/Downloads/monokai.json

Màu cú pháp TextMate/VS Code:
  - mở file .tmTheme hoặc theme .json của VS Code trong Lotuspad rồi nhấn ⇧⌘T;
  - hoặc đặt file ở ~/.lotuspad/syntax-theme.json (hoặc .tmTheme) để app luôn dùng nó.

Phím (cũng có trong menu bar): ⌘O mở thư mục, ⌘P mở file, ⌘F tìm/thay, ⌘S lưu, ⇧⌘S lưu thành,
⌘N file mới, ⌘W đóng tab, ⌘1-9 chuyển tab, ⌘B ẩn/hiện panel, ⌘Q thoát.
Nhấp "Spaces: 4" ở thanh trạng thái để đổi kiểu thụt lề.

VoiceOver (⌘F5) đọc được cửa sổ: nút, ô nhập, cây thư mục, tab, menu và hộp thoại. Nếu VoiceOver
chỉ thấy một cửa sổ trống, xem dòng "accessibility:" trong ~/Library/Logs/Lotuspad.log.

Nếu app không mở: xem ~/Library/Logs/Lotuspad.log.

App mang sẵn Java 25 (Eclipse Temurin JRE, GPLv2 + Classpath Exception) bên trong, không cần cài Java.
