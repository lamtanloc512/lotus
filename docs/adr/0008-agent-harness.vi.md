# 8. Harness cho agent

> Bản tiếng Anh cho agent: [0008-agent-harness.md](0008-agent-harness.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận; phần `ReActAgent` được thay bởi [0050](0050-harness-agent.vi.md)
- **Bối cảnh:** Xem [`agent-harness.vi.md`](../research/agent-harness.vi.md)

## Quyết định

coding agent là `ReActAgent` của AgentScope Java với bộ `ProjectTools` và `WebTools` của ta (`web_fetch`, chế độ nào cũng hỏi trừ Auto, mẫu lệnh được phép không áp dụng), nằm trong `lotus-agent` (chỉ chạy trên class path: phụ thuộc của AgentScope không phải module JPMS, nên Lotuspad cũng chạy trên class path). Model phiên (`lotus.agent`) là thuần và không bao giờ thấy kiểu của AgentScope; view nói chuyện với agent qua `Cmd.stream` và một `AgentPort`. Dialog là các lớp `ui.stack`. Settings là một giá trị (`Prefs`, có luật ghi ra rồi đọc lại) lưu qua `Env`; phần của agent là `AgentOptions` (số bước, mẫu lệnh được phép do hàm thuần `lotus.agent.Commands` kiểm tra, và có đọc file hướng dẫn hay không: `~/.lotuspad/AGENTS.md` của người dùng, rồi AGENTS.md hoặc CLAUDE.md của dự án).
