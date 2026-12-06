# 81. Bản phát hành macOS được ký

> Bản tiếng Anh (cho agent): [0081-signed-macos-releases.md](0081-signed-macos-releases.md). Giữ hai bản khớp nhau trong cùng commit.

- **Ngày:** 2026-12-06
- **Trạng thái:** Chấp nhận

## Bối cảnh

Đến 0.1.2, app macOS được phát hành chưa ký, và macOS 15 chặn app như vậy ở lần mở đầu: người dùng phải tìm "Open
Anyway" trong Cài đặt hệ thống hoặc xoá cờ quarantine trong Terminal. App ký bằng identity Apple Development cũng bị
chặn, vì chỉ chữ ký Developer ID kèm ticket notarize mới qua được Gatekeeper trên máy Mac khác. Notarize đòi hardened
runtime, timestamp an toàn và chữ ký trên mọi file nhị phân trong bundle, kể cả thư viện native trong các jar (của
Skia, JWM, Netty). Khoá ký không được đến tay các job build hay test.

## Quyết định

- Workflow phát hành ký trong một job riêng, `sign-macos`, chạy sau các bản build đã test, mỗi CPU một lần trên máy Mac
  của CPU đó, trong GitHub environment `release`: job duy nhất đọc chứng chỉ (`.p12`, base64) và App Store Connect
  API key dùng để notarize. Các secret và cách tạo chúng nằm trong CONTRIBUTING, mục Phát hành.
- Job đặt chứng chỉ vào một keychain riêng, tạo cho lần chạy và xoá sau đó, lấy identity "Developer ID Application"
  của team `MQT3MB6VWY` (team khác không được ký), rồi chạy `sign-app.sh`.
- `sign-app.sh` ký từ trong ra ngoài với hardened runtime và `Lotuspad.entitlements`: trước hết thư viện native trong
  các jar (giải nén, ký, đặt lại; bỏ file chữ ký riêng của jar), rồi mọi file Mach-O và script khởi chạy, file chạy
  của runtime, và bundle. Chữ ký Developer ID kèm timestamp an toàn; chữ ký khác làm offline, không có timestamp.
- Jar đã đổi thì không còn khớp AOT cache làm từ nó ([ADR 0051](0051-startup.vi.md)), nên `sign-app.sh` làm lại cache
  (`train-app.sh`, đúng lần chạy mà `build-app.sh` chạy) trước khi ký bundle.
- App được gửi cho `notarytool` và phải về `Accepted` (nếu không, job in log của notary rồi báo lỗi); ticket được
  staple, rồi `stapler validate` và `spctl --assess` phải qua. File zip được làm lại bằng `ditto`, giữ chữ ký của các
  script, với README cạnh app.
- Bản phát hành chỉ lấy file macOS từ `sign-macos`. Không có secret thì job cảnh báo và chuyển tiếp zip chưa ký, để
  bản phát hành không bao giờ bị kẹt.

## Hệ quả

- Bản phát hành mở được trên mọi máy Mac sau câu hỏi duy nhất macOS hỏi với mọi app tải về.
- Phát hành lâu hơn: notarize chờ Apple, tới 30 phút, và AOT cache được làm hai lần.
- Chưa kiểm trên Mac: lần chạy đầu tiên với tag và đủ secret là phép thử. Nếu notarize từ chối một file, log trong
  lần chạy sẽ nêu tên file đó.
