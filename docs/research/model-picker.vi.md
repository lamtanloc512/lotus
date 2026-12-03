# Bộ chọn model: opencode làm gì, Lotuspad lấy gì, bỏ gì

> Bản tiếng Anh (agent đọc): [model-picker.md](model-picker.md). Sửa bản này thì sửa bản kia trong cùng commit.

Ngày: 2026-12-05. Phạm vi: menu model của ô soạn và phần chọn effort.

## opencode làm gì

Đọc từ mã nguồn (`packages/app/src/providers/models/select-dialog.tsx`, `picker-sections.ts`, `manage.tsx`,
`packages/tui/src/component/dialog-model.tsx`), không phải từ tài liệu.

- Một danh sách model của mọi nhà cung cấp đã kết nối. Không phải chọn nhà cung cấp trước; ô tìm đọc tiêu đề và
  tên nhà cung cấp (`fuzzysort` với khóa `title` và `category`).
- Thứ tự: Favorites, rồi Recent (model đã yêu thích không lặp lại), rồi mỗi nhà cung cấp một mục, model miễn phí
  tách ra và xếp cuối (`splitFreeModels`). Model miễn phí là theo `isFreeModel`.
- Mục của nhà cung cấp gập được (`store.collapsed`); khi tìm luôn hiện mọi kết quả.
- Model miễn phí có nhãn "Free". Model yêu thích có dấu. Mod+F bật tắt yêu thích của hàng đang chọn.
- Hàng đang chọn có tooltip chi tiết model (`ModelTooltip`).
- Chân menu có "Manage models" (hộp thoại ẩn và hiện model) và "Connect provider".
- Variant (mức suy luận) là một điều khiển riêng trong ô soạn, có phím để xoay vòng.
- Chọn model thì đóng bộ chọn trước, rồi mới ghi model gần đây và variant.

## Lotuspad lấy gì

- Một danh sách tìm được, nhà cung cấp theo thứ tự cố định: Anthropic và từng dịch vụ có khóa, Codex và Claude Code
  khi đã cài, cái đang chạy. Chọn model của nhà cung cấp khác thì đổi nhà cung cấp, model và effort trong một bước
  (`ModelMenu.Pick`).
- Favourites và Recent đứng đầu khi chưa gõ gì (`ModelPicks`, `Prefs.recentModels`, luật trong `ModelPicksLawsTest`
  và `ModelMenuTest`). Model đang chạy đứng đầu Recent nếu chưa là yêu thích, nên menu vừa mở đã thấy tiêu đề, hàng
  đang chọn và các mục bên dưới, không phải cuộn.
- Mục nhà cung cấp gập được, nhóm Free xếp cuối, đánh dấu chỗ khớp trong tên, ngôi sao, ⌘F trên hàng đang chọn.
- Thẻ chi tiết cạnh menu cho hàng đang chọn, chỉ có những gì nhà cung cấp báo. Nó nằm ở phía còn chỗ và biến mất
  khi cả hai phía đều hết chỗ.
- Manage models là một chế độ của menu (nút thanh trượt): hàng thành nút mắt; model bị ẩn không bao giờ hiện, trừ
  cái đang chạy.
- Chân menu "Manage providers and keys…" mở Settings, có đệm đủ bốn phía của bảng.
- Chip effort cạnh chip model, ẩn khi model chỉ có một effort, và ⇧⌘D để xoay vòng.
- Nhà cung cấp đang được hỏi có vòng quay và ghi chú dưới tiêu đề của nó; cái lỗi nói vì sao và không chặn các cái
  khác.
- Menu cao tối đa 60% cửa sổ và 420 px; danh sách cuộn bên trong, ô tìm và chân menu đứng yên.

## Bỏ gì

- Xếp hạng mờ (fuzzy). Tìm giữ mọi model có nhà cung cấp, id và tên chứa mọi từ, theo thứ tự danh sách, và đánh dấu
  chỗ đầu tiên mỗi từ khớp.
- Giá, tốc độ và nhãn khả năng trong thẻ chi tiết: danh sách Lotuspad đọc không có.
- "Connect provider" làm hàng chân thứ hai: trang model của Settings làm cả hai.
- Cấu hình sẵn khi đăng nhập (`signInDefaults` của opencode).

## Đã kiểm

Headless: `ModelMenuTest` và `HoverLawTest` (mọi chỗ bấm của menu, chip effort và chế độ quản lý đều có hover), và
ảnh PNG của menu mở, có favourites, ở chế độ quản lý, với nhà cung cấp lỗi, ở 640x520 và với 400 model, cả hai giao
diện. Chưa kiểm trong cửa sổ thật: con trỏ và phím với nhà cung cấp thật, và chuyển động vào ra của menu.
