# 138. Alt là phím bổ trợ cho phím tắt ngoài macOS

> Bản tiếng Anh: [0138-alt-is-a-shortcut-off-mac.md](0138-alt-is-a-shortcut-off-mac.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-13
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Một ô nhập hay editor đang được focus giữ mọi phím in được không kèm Control hay
  Command để gõ chữ, nên trên Linux và Windows, Alt với một chữ cái (Alt+C, Alt+W, Alt+R của Find,
  Alt+T của Rerun Last Task, Alt+G B) không bao giờ tới được phím tắt của nó khi con trỏ đang ở trong
  editor hay ô nhập, và chữ cái mà X11 báo sau đó có thể bị gõ vào. Quy tắc này hợp với macOS, nơi
  Option gõ ra ký tự (⌥C là ç); ngoài macOS Alt không gõ ra gì, AltGr là một phím riêng (ISO_Level3_Shift
  của X11, hoặc Control và Alt cùng lúc trên Windows).

## Quyết định

**Một tổ hợp phím là phím tắt tùy theo nền tảng** (`Keystroke.isShortcut(Platform)`): có Control hay
Command, hoặc có Alt khi không phải macOS. `Interaction` hỏi nó ở mọi chỗ phân biệt gõ chữ với phím
tắt: ô nhập và editor đang focus chỉ giữ những gì không phải phím tắt, chữ gõ vào grid cũng vậy, và
chữ thừa mà hệ thống gửi sau phím của một phím tắt ("c" của X11 sau Alt+C) bị bỏ đi. macOS giữ
nguyên: Option với một chữ cái ở đó là gõ chữ.

## Hệ quả

- Trên Linux và Windows mọi phím tắt Alt đều chạy khi con trỏ ở trong editor hay ô nhập, và Alt với
  một chữ cái không gán gì thì không gõ ra gì, như thường lệ ở đó.
- AltGr vẫn gõ được: X11 không báo nó là Alt, còn Windows báo nó kèm Control, vốn đã là phím tắt cả
  trước lẫn sau quyết định này.
- Luật: `AltShortcutTest` (ngoài macOS Alt+C chạy phím tắt của nó và không gõ gì; trên macOS
  Option+C gõ ra ç; Alt là phím tắt đúng khi không phải macOS).
