# 130. Thư viện Linux cũng được build tại đây, và con trỏ lấy cỡ của desktop

> Bản tiếng Anh: [0130-linux-jwm-library-and-cursor-size.md](0130-linux-jwm-library-and-cursor-size.md). Giữ cả hai đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-12
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** ADR 0069 giữ mã nguồn JWM tại đây nhưng lấy thư viện Windows và Linux từ jar đã phát
  hành, cho tới khi một thay đổi của ta cần tới một trong hai thư viện đó. Con trỏ chuột là thay đổi
  đó: cỡ cursor của desktop environment là một lời yêu cầu, và một theme không nhất thiết phải có
  đúng cỡ đó — Capitaine Cursors bắt đầu ở 32 px cho một yêu cầu 24, nên libXcursor trả về ảnh
  32 px. Compositor Wayland scale ảnh đó về đúng cỡ đã yêu cầu; XWayland hiển thị cursor X11 ở
  nguyên cỡ pixmap. Vì vậy con trỏ to hơn trên cửa sổ Lotus so với trên các cửa sổ của chính
  desktop, bất kể Tweaks đang đặt cỡ nào.

## Quyết định

**Linux build thư viện của nó tại đây, như macOS.** Profile `linux-native` của `lotus-jwm` chạy
`native/build-linux.sh` trong `process-resources`, sau khi thư viện đã phát hành được giải nén, và
`libjwm_<arch>.so` của nó — biên dịch từ `native/linux` và `native/shared` cho kiến trúc của chính
máy build — thay thế thư viện đó trong jar. Windows vẫn dùng thư viện đã phát hành, không đổi.

**Ảnh cursor được resample về cỡ desktop đã yêu cầu.** `WindowManagerX11` nạp mỗi cursor hệ thống
ở `XcursorGetDefaultSize` (kích thước `Xcursor.size` của session, do desktop environment duy trì,
sau `XCURSOR_SIZE`) và, khi theme trả về một cỡ khác, resample nó về chiều rộng đã yêu cầu — chiều
cao giữ nguyên tỉ lệ, hotspot scale theo, bilinear premultiplied trên các pixel ARGB. Cửa sổ mới
cũng được tạo với mũi tên đó: thuộc tính cửa sổ chưa từng nêu một cursor, nên cursor của server
hiển thị cho tới lần đổi hình đầu tiên. Không nền tảng nào khác thay đổi: macOS và Windows lấy
cursor từ hệ thống, vốn đã tôn trọng cỡ của chính nó.

## Hệ quả

- Build trên Linux giờ cần một trình biên dịch C++ và các header phát triển X11 và OpenGL
  (`libx11-dev libxrandr-dev libxcursor-dev libxi-dev libgl-dev` trên Debian và Ubuntu); các
  workflow CI và release cài chúng. Runner Linux aarch64 của bản phát hành build thư viện arm64.
- Không đổi Java hay API: `MouseCursor` và host desktop giữ nguyên như cũ.
- Ở cỡ 24 của desktop, con trỏ trên cửa sổ Lotus là 24 px, như trên cửa sổ Wayland; theme nào có
  đúng cỡ đã yêu cầu thì dùng nguyên ảnh, không resample.
