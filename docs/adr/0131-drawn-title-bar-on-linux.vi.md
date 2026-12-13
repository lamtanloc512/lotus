# 131. Thanh title bar tự vẽ trên Linux thay thế thanh của window manager

> Bản tiếng Anh: [0131-drawn-title-bar-on-linux.md](0131-drawn-title-bar-on-linux.md). Giữ cả hai đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-12
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Thanh tự vẽ chỉ lấp đầy cửa sổ trên macOS; trên Linux window manager trang trí cửa
  sổ và thanh của chương trình nằm dưới thanh của hệ thống — bị bọc bởi một thanh title bar không
  thuộc về app, trên đó con trỏ lấy cursor và cỡ của compositor (ADR 0130). Windows đã có dạng tự
  vẽ: không caption, chương trình tự vẽ các nút.

## Quyết định

**`DRAWN` trên Linux có nghĩa giống như trên Windows.** `WindowFrame.of(LINUX, DRAWN)` là
`FULL_SIZE_CONTENT`: host ẩn các decoration (`WindowX11.setTitlebarVisible(false)`, qua
`_MOTIF_WM_HINTS` mà JWM đã nói) trước khi cửa sổ hiện, nội dung chạm tới mép trên, và chương trình
tự vẽ các nút caption (minimize, maximize, close) trong thanh của nó — `Titlebar.caption(Platform)`
giờ là "một thanh tự vẽ, không phải trên macOS". `SYSTEM` trên Linux không đổi.

**Thanh được kéo bằng chính tay của client.** Một cú nhấn trên thanh tự vẽ tới host dưới dạng
`MoveWindow`; trên Linux host giờ hỏi JWM (`WindowX11.moveWithPointer`): một cú nhấn grab con trỏ và
cửa sổ đi theo nó (`XMoveWindow` theo mỗi chuyển động), hai cú nhấn bật/tắt trạng thái maximized
bằng `_NET_WM_STATE`. Cửa sổ là override-redirect, nên window manager không di chuyển nó theo
`_NET_WM_MOVERESIZE` cũng không cho nó viền resize; cùng một grab đó resize nó từ mọi mép (con trỏ
hiện hình resize ở đó), thứ cửa sổ có decoration không bao giờ cần. Trong lúc grab được giữ, các sự
kiện configure chỉ ghi lại kích thước và vị trí, và Java relayout rồi vẽ lại tối đa hai mươi lần
mỗi giây (compositor không kéo giãn buffer của cửa sổ override-redirect theo, nên nội dung nếu
không sẽ đứng yên ở cỡ cũ trong một góc), và một lần nữa khi thả nút. macOS và Windows giữ đường
đi của chúng.

**Lotus Studio dùng nó; Lotuspad chưa.** Studio xin `DRAWN` trên macOS và Linux (thanh của nó mang
các nút caption trên Linux, hỏi `WindowControl` của infrastructure, nơi chạy chúng trên UI thread
qua host). Lotuspad xin `SYSTEM` trên Linux một cách tường minh, nên cửa sổ của nó giữ nguyên như
cũ: thanh của window manager ở trên thanh của chính nó. Không gì khác thay đổi.

## Hệ quả

- Trên Linux, cửa sổ tự vẽ không có nút, tiêu đề hay menu của hệ thống: thanh của chương trình là
  toàn bộ phía trên. Chương trình nào xin `DRAWN` ở đó mà không vẽ nút caption thì người dùng không
  có cách nào đóng, thu nhỏ hay phóng to bằng chuột — các luật của `WindowFrame` nói những chương
  trình nào thuộc loại đó.
- Con trỏ trên phía trên cửa sổ là của chính cửa sổ suốt từ đầu đến cuối, ở cỡ cursor của desktop
  (ADR 0130); không còn dải compositor với một cỡ khác.
- Resize cửa sổ không decoration là của chính client, từ một dải ở mỗi mép; không có viền của
  window manager để kéo to nó, và dải đó là nơi các cursor resize hiện.
