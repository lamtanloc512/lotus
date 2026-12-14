Lotus Studio 0.1.7 for macOS (preview)

1. Drag LotusStudio.app into your Applications folder.
2. Open it. A release is signed with a Developer ID and notarized by Apple, so macOS opens it after asking once
   whether to open an app downloaded from the internet.
   A build that is not signed is blocked at first launch: go to System Settings > Privacy & Security and press
   "Open Anyway", or run in Terminal
       xattr -dr com.apple.quarantine /Applications/LotusStudio.app
3. Lotus Studio opens the folder open last time; Cmd+O opens another. The dark look follows macOS's appearance.

From Terminal you can open a folder or a file:
    /Applications/LotusStudio.app/Contents/MacOS/lotus-studio-launch ~/code
The agent from a terminal: /Applications/LotusStudio.app/Contents/MacOS/lotus-agent [-C folder] request...

If the app does not open, see ~/Library/Logs/LotusStudio.log and ~/.lotus-studio/studio.log.
The app carries its own Java 25 runtime (Eclipse Temurin JRE, GPLv2 + Classpath Exception): no Java to install.
Licence: Apache-2.0.

-------- Tiếng Việt --------

Lotus Studio 0.1.7 cho macOS (bản thử)

1. Kéo LotusStudio.app vào thư mục Applications.
2. Mở app. Bản phát hành được ký bằng Developer ID và Apple notarize, nên macOS mở được sau khi hỏi một lần.
   Bản chưa ký bị chặn lần mở đầu: vào Cài đặt hệ thống > Quyền riêng tư & Bảo mật > "Vẫn mở", hoặc chạy
       xattr -dr com.apple.quarantine /Applications/LotusStudio.app
3. App mở lại thư mục lần trước; ⌘O để mở thư mục khác. Giao diện tối theo chế độ của macOS.

Mở một thư mục hoặc file từ Terminal:
    /Applications/LotusStudio.app/Contents/MacOS/lotus-studio-launch ~/code

Nếu app không mở: xem ~/Library/Logs/LotusStudio.log và ~/.lotus-studio/studio.log.
App mang sẵn Java 25 (Eclipse Temurin JRE) bên trong, không cần cài Java.
