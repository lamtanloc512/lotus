# 70. Render thread trên macOS

> Bản đọc tiếng Việt của [0070-render-thread.md](0070-render-thread.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Mọi giai đoạn của một frame đều chạy trên UI thread: update, view, layout, paint, flush GPU, chờ drawable và present, mà JWM làm cùng transaction Core Animation của cửa sổ (nó chờ GPU xếp lịch xong phần việc). Một frame phải chờ GPU thì giữ chân event kế tiếp. Display link của JWM cũng không bao giờ dừng sau khi đã chạy, nên một cửa sổ đứng yên vẫn đánh thức một thread ở mỗi lần màn hình làm tươi. [ADR 0069](0069-our-own-jwm.vi.md) làm cho cả hai sửa được.

## Quyết định

Trên macOS với Metal, UI thread ghi lại từng frame và một render thread vẽ nó.

- **UI thread ghi, render thread vẽ.** Khi JWM gửi event frame, host vẽ frame như trước nay, lên canvas của một `PictureRecorder` ở kích thước của layer tính bằng pixel thiết bị, rồi đưa `Picture` cho `MetalLayer.submit`. Render thread (`lotus-render`, một platform thread ở độ ưu tiên cao nhất) chờ một drawable, phát lại picture vào đó, flush context GPU rồi present. Một `Picture` bất biến và tự giữ tham chiếu tới các text blob, ảnh và path nó vẽ, nên các cache trên UI thread có thể bỏ chúng ra trong lúc đó.
- **Mới nhất trước.** `Presenter` giữ một frame chờ: frame mới hơn thay chỗ nó, và frame bị thay được đóng mà không vẽ. Frame được đánh số theo thứ tự submit, và frame cũ hơn frame vừa vẽ thì bị bỏ. Luật (`PresenterLawsTest`): mọi frame đã đưa vào đều được đóng đúng một lần, dù có vẽ hay không; các frame được vẽ theo thứ tự đưa vào, mỗi frame tối đa một lần; khi thread rảnh thì frame đưa vào sau cùng đã được vẽ; một lần đưa vào chỉ khi chỗ trống (`offerIfEmpty`) không bao giờ thay một frame đang chờ; sau khi đóng thì không vẽ gì nữa.
- **GPU mỗi lúc một chủ.** Context của thiết bị Metal, drawable và kích thước của layer được dùng dưới một lock (`MetalLayer`), bởi render thread hoặc bởi UI thread cho frame nó tự vẽ. Luật thread của [`java-errors-concurrency`](../../.claude/skills/java-errors-concurrency/SKILL.vi.md) đổi theo: UI thread sở hữu cây, runtime state và mọi lần ghi; render thread chỉ phát lại các picture đã ghi.
- **Kích thước người dùng đang đổi được vẽ ngay.** Frame trong lúc cửa sổ đổi kích thước dưới tay người dùng (kéo cạnh, phóng to: `WindowMac.isInLiveResize`) được vẽ trên UI thread và present cùng transaction của cửa sổ (`setPresentsWithTransaction(true)`), để cửa sổ và nội dung đổi kích thước cùng lúc. Frame kế tiếp vẽ trên render thread tắt transaction đi, dưới lock, và không có frame phát lại nào (bên dưới) được đưa vào khi nó còn bật. Mọi lần resize khác, kể cả các frame đầu tiên của cửa sổ, được vẽ trên render thread, nên việc biên dịch shader của frame đầu không tốn gì của UI thread. Mọi frame khác được command buffer của nó present ngay khi GPU xong, theo nhịp làm tươi của màn hình (`setDisplaySyncEnabled(true)`).
- **Đủ nhịp trong lúc người dùng thao tác.** Màn hình hạ nhịp làm tươi khi frame ngừng đến (ProMotion) sẽ hiện vài frame đầu sau một quãng nghỉ ở nhịp thấp. Trong `Host.KEEP_ALIVE` (1 giây) sau input cuối (phím, chữ gõ, con trỏ, con lăn, ngón tay: `JwmInput.isInput`), host xin một frame ở mỗi lần làm tươi. Frame được xin vì hình có thể đã đổi thì được ghi như thường; frame khác thì phát lại picture cuối trên render thread (`MetalLayer.repeat`, chỉ đưa vào khi chỗ trống, nên không bao giờ thay một frame mới), UI thread không tốn gì. `-Dlotus.keepAlive=false` tắt nó.
- **Cửa sổ đứng yên không đánh thức gì.** Display link của JWM dừng sau 30 tick không có frame nào được xin. Một frame được xin khi nó đang dừng thì được gửi ngay, rồi link chạy lại, nên frame đầu tiên sau khi nghỉ không phải chờ tick nào.
- **Cái gì hỏng trên render thread** được báo như mọi lỗi khác, thành một `Fault` giai đoạn `DRAW` với chủ thể `present`, trên UI thread.
- **Log render.** `-Dlotus.renderLog=true` ghi qua `Report` một dòng cho mỗi frame được vẽ (số thứ tự, đường đi: `thread`, `repeat` hoặc `ui:live-resize`, kích thước, và số mili giây cho việc ghi, chờ trong hàng, chờ lock và chờ drawable, vẽ và flush, present, tổng cộng, và bao nhiêu frame bị frame mới hơn thay), một dòng cho mỗi frame bị bỏ qua, mỗi lần resize và mỗi lần đổi cách present; frame nào ghi mất từ 16 ms trở lên thì kèm theo các pha từ 1 ms trở lên của nó (`FrameTrace`); display link của JWM ghi khi nó dừng và chạy lại (`LayerMetal.setLogging`).
- **Các nền tảng khác giữ nguyên** lúc này: Direct3D 12, OpenGL và layer raster vẫn vẽ trên UI thread, qua các layer của chính JWM. `-Dlotus.renderThread=false` đưa macOS về `LayerMetalSkija` của JWM.

Thay đổi trong JWM (`lotus-jwm`):

| File | Thay đổi |
|---|---|
| `native/macos/cc/LayerMetal.mm` | `swapBuffers` present cùng transaction chỉ khi `presentsWithTransaction` bật, còn lại qua command buffer; drawable được lấy và present trong autorelease pool, và drawable không có thì bỏ qua; native mới để đặt `presentsWithTransaction` và `displaySyncEnabled`, mở và xả một autorelease pool, và bật log của display link |
| `LayerMetal.java` | `nextDrawableTexturePtr` và `swapBuffers` gọi được từ bất kỳ thread nào, mỗi lúc một thread; `setPresentsWithTransaction`, `setDisplaySyncEnabled`, `autoreleasePoolPush`, `autoreleasePoolPop`, `setLogging` |
| `native/macos/cc/WindowMac.mm`, `.hh` | display link dừng sau 30 tick rảnh và chạy lại kèm một frame ngay; `scheduleFrame` mỗi lúc gửi tối đa một frame; `_nIsInLiveResize` |
| `WindowMac.java` | `isInLiveResize()` |

Chưa làm ở đây: Windows và Linux vẫn vẽ trên UI thread.
