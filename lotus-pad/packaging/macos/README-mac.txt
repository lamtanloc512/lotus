Lotuspad 0.1.2 for macOS (preview, not signed)

1. Drag Lotuspad.app into your Applications folder.
2. Apple has not signed the app, so macOS blocks the first launch. Open the app once, then go to
   System Settings > Privacy & Security and press "Open Anyway" near the bottom of the page.
   Or run this in Terminal:
       xattr -dr com.apple.quarantine /Applications/Lotuspad.app
   (Since macOS 15, right-click > Open is no longer enough.)
3. Lotuspad opens the folder open last time (your home folder the first time); Cmd+O opens another.
   The dark theme follows macOS's Dark appearance.

From Terminal you can pick the folder or the syntax colours:
    /Applications/Lotuspad.app/Contents/MacOS/lotuspad-launch ~/code --syntax ~/Downloads/monokai.json

If the app does not open, see ~/Library/Logs/Lotuspad.log.
The app carries its own Java 25 runtime (Eclipse Temurin JRE, GPLv2 + Classpath Exception): no Java to install.
Licence: Apache-2.0.

-------- Tiếng Việt --------

Lotuspad 0.1.2 cho macOS (bản thử, chưa ký)

1. Kéo Lotuspad.app vào thư mục Applications.
2. Vì app chưa được Apple ký, macOS sẽ chặn lần mở đầu. Hãy mở app một lần, rồi vào
   Cài đặt hệ thống > Quyền riêng tư & Bảo mật > nhấn "Vẫn mở" (Open Anyway) ở cuối trang.
   Hoặc chạy lệnh này trong Terminal:
       xattr -dr com.apple.quarantine /Applications/Lotuspad.app
   (Từ macOS 15, nhấp chuột phải > Open không còn đủ.)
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
