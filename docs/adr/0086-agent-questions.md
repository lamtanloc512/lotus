# 86. The agent's questions as a card

> Vietnamese reader copy: [0086-agent-questions.vi.md](0086-agent-questions.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-07
- **Status:** Accepted
- **Context:** Claude Code's `AskUserQuestion` tool asks the user one to four questions, each with two to four options and whether several may be chosen. It comes to the host as a `can_use_tool` control request. Lotuspad refused it ("ask in your reply instead"), so the model asked in prose and the user typed the answer.

## Decision

1. A question is a value, `lotus.agent.Questions`: read from the call's input (`parse`, which never throws; input that is not a list of questions with their own texts and labelled options reads as none), the user's `Pick` per question (option indices, the index past the last for their own words), and the answer: chosen labels in the options' order, then the user's own words, joined by `", "`.
2. Claude Code: a question that reads waits for the user whatever the mode or the user's rules (they never allow it). The answer is `allow` with `updatedInput`: the input as it came plus `answers` (question text to answer, `Questions.answered`). Dismissed, it is `deny` with a message that says so (`ClaudeCode.SKIPPED`). A question that does not read is refused with the old text, so a run never hangs on it. `ExitPlanMode` is unchanged.
3. The answered input is reported again as the call (`AgentEvent.ToolCall`), so the session keeps the answers in the call's input, on disk with it.
4. `AgentPort.answer` takes the inputs beside the yes and no (`answer(root, session, allowed, inputs, mode, emit)`; the old form is the same with none). A backend that cannot change a call's input ignores them.
5. In the conversation the card (`QuestionCard`) stands where the approval card does, with the session `ASKING` as for any approval (the tab's dot): per question its header as a chip and its text, the options as rows (a round mark for one choice, a square one for several) with label and description, a field for the user's own words, Submit (it waits until every question has an answer) and Skip. Calls of other tools waiting at the same time keep the approval card; Allow, Submit and Skip answer every waiting call. What the user picked lives in `Chat.asks` by call, never in the session, and is dropped once answered.
6. Keys: an empty composer hands the card ↑ ↓ (move), Return (choose) and ⌘Return (submit), none of which types; on the card itself space and 1–9 choose too. Digits are not taken from the composer, since the keystroke would also arrive as typed text.
7. Answered, the call reads in the transcript as one line per question, `question → answer` (or Skipped).

## Laws

`QuestionsLawsTest`: render then parse gives the questions back; the answered input keeps the questions and the input's other fields, and carries an answer for every question, each the `answer` of its pick; toggling an option of a multiple choice twice gives the pick back; a single choice holds one option; any other text reads as no questions. `QuestionCardLawsTest`: the row stays on a row and a single choice holds at most one option after any steps; a number picks that option of the row's question; down then up comes back; rows and places agree. `ClaudeCodeTest` drives the fake `claude` through answering, dismissing and a malformed question; `QuestionCardTest` drives the card headless.

## Other backends

Codex's app server has an experimental `item/tool/requestUserInput` server request (questions with id, header, options, `isOther`; answers by question id), and OpenCode's `question` tool asks through its forms (`form.created`, answered by `form.replied`). Neither is served yet; both would map onto `Questions`.
