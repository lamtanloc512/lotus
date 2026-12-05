# 69. JWM của riêng mình

> Bản đọc tiếng Việt của [0069-our-own-jwm.md](0069-our-own-jwm.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** [ADR 0015](0015-windows.vi.md) đặt cửa sổ và input lên jar JWM từ Maven Central. Cách một cửa sổ điều nhịp và present frame được quyết định trong code native của JWM, và đường đi của frame cần sửa ở đó: display link nghỉ khi cửa sổ nghỉ, present ngoài UI thread, và sau này là accessibility. Một dependency không sửa được thì không nhận được những thay đổi đó.

## Quyết định

Mã nguồn JWM nằm trong repo này thành module `lotus-jwm`, và `lotus.desktop` phụ thuộc vào nó thay cho jar đã phát hành.

- **Giữ những gì.** Mã nguồn Java của JWM 0.4.25 (`src/main/java`, các package `io.github.humbleui.jwm`, `.impl` và `.skija`, build với `lombok.config` của nó) và mã nguồn native cho macOS, Windows và Linux (`native/`), theo giấy phép Apache-2.0 của JWM (`lotus-jwm/LICENSE`, `lotus-jwm/NOTICE`). Jar là module `lotus.jwm` (file nguồn mới duy nhất là `module-info.java`); tên class và package giữ nguyên của JWM, để so một thay đổi với upstream theo từng file.
- **Thư viện macOS được build tại đây.** `native/build-macos.sh` biên dịch `native/macos` và `native/shared` bằng command line tools của Xcode thành `libjwm_arm64.dylib` và `libjwm_x64.dylib` (không cần CMake), chạy bởi profile `macos-native` trong mọi lần build trên Mac. Build Lotus trên Mac giờ cần command line tools.
- **Windows và Linux dùng thư viện của chính JWM 0.4.25,** giải nén từ jar đã phát hành lúc build; `native/windows` và `native/linux` là mã nguồn đã build ra chúng. Chừng nào một trong các thư viện đó chưa đổi, phía Java giữ nguyên mọi lời gọi native mà chúng cài đặt.
- **Sửa JWM là sửa Lotus:** thay đổi đi cùng thay đổi của Lotus cần đến nó, và ADR của thay đổi đó nói nó làm gì với JWM.
