# 137. Tab đang kéo di chuyển dưới bàn tay nắm và đáp xuống tại một vạch

> Bản tiếng Anh: [0137-tab-drag-cursor-and-drop-bar.md](0137-tab-drag-cursor-and-drop-bar.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-13
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Một tab đang kéo trong dải tab vẫn giữ con trỏ mũi tên thường, như mọi thứ vừa nhấn
  được vừa kéo được, và chỗ nó sẽ đáp xuống được báo bằng cách viền cả tab nó sẽ đáp lên (hoặc cả dải,
  khi ở cuối): nó nằm bên nào của tab đó thì phải đoán.

## Quyết định

**Một hình con trỏ mới, `Cursor.MOVE`.** Runtime hiện nó suốt lúc kéo một box cũng nhấn được (được
dời tới chỗ khác, như một tab); box được kéo mà không nhấn được vẫn giữ mũi tên resize, và con trỏ
riêng của box được kéo vẫn thắng (`Pointer.shape`). Desktop host ánh xạ nó sang `MouseCursor.MOVE`
mới của JWM: con trỏ `grabbing` của theme trên X11 (nếu không có thì `closedhand`, `dnd-move`,
`move`, rồi fleur của font lõi), `closedHandCursor` trên macOS, `IDC_SIZEALL` trên Windows.

**Chỗ đáp xuống là một vạch.** Một vạch rộng hai điểm màu primary đứng ở phía của tab nó sẽ đáp lên,
đúng nơi nó đáp: sau tab đó khi tab kéo tới từ phía trước nó, nếu không thì trước nó (`Panes.after`,
đúng thứ tự mà việc thả áp dụng), hoặc sau tab cuối khi nó đáp ở cuối dải. Vạch là một lớp nằm trên
tab (một stack, nhấn xuyên qua), nên không tab nào xê dịch khi đang kéo.

## Hệ quả

- Mọi box nhấn được và kéo được trong lotus-ui giờ hiện bàn tay nắm khi kéo.
- Bản build JWM trên Windows cũ hơn thay đổi này vẽ con trỏ mặc định cho `MOVE`.
- Luật: `DragCursorTest` (thứ nhấn được được dời bằng bàn tay nắm, suốt lúc kéo), `StudioPanesTest`
  (vạch nằm trước tab nó đáp trước, sau tab nó đáp sau, và biến mất khi thả).
