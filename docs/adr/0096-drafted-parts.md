# 96. A skill, command or subagent the agent drafts

> Vietnamese reader copy: [0096-drafted-parts.vi.md](0096-drafted-parts.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** The composer's + menu offers New Skill, New Command and New Subagent. Each opens `Customize.Form`, which takes a name and a one-line description, writes a placeholder with `NewParts.text` and opens it for the user to write. Writing a good one means knowing its format: the frontmatter keys, a description that says when it applies, `$ARGUMENTS` in a command, a subagent's tools and model.

## Decision

1. The form has a second path beside Create: a multi-line field, "What should it do?" (`Form.wish`, `Customize.Wish`), and a "Draft with the agent" button (`Customize.Draft`, also ⌘↩ in the field). It is the primary button once the field holds text; Create stays as it was and starts no session.
2. Drafting checks what Create checks plus a wish that is not blank, then makes the file exactly as Create does (same place, same placeholder, the user's or the project's). The command that made it answers `Customize.Drafted(made, title, prompt)`: the form closes and the file opens in the editor as after Create, then a new session starts in a tab of its own with `prompt` as its first request, titled "Draft skill name" (or command, subagent), working in the folder the form was opened from.
3. The prompt is a pure function, `NewParts.prompt(kind, name, file, wish)`: write that one file only (its absolute path), change nothing else, ask no questions; the user's text verbatim; the format rules of the kind (a `SKILL.md`'s `name` and a `description` that says when to use it; a command's optional `description` and `argument-hint` and a body with `$ARGUMENTS`; a subagent's `name`, `description`, `tools`, `model` and its system prompt).
4. A session with a first request is started by one function, `Harness.start(m, title, root, request, env)`: a new titled session (`State.fresh(mode, title)`, which `Crews.spawn` uses too, ADR 0087), rooted, then `Harness.send`. It runs in the user's default mode, so its edits ask for approval as any session's do, on the provider and model new sessions start on, which is the one the user picked last (`Harness.configure`).
5. The new session is shown: the editor holds the file and, in the Editor view, the conversation stands in the right-hand panel beside it, so the user watches the file fill in and answers its approvals.

## Laws

`NewPartsLawsTest`: a draft's prompt names its file, holds the user's text verbatim and says to change that one file only; it gives the rules of its kind (a skill's `name` and `description`, a command's `$ARGUMENTS`, a subagent's `tools` and `model`) and not another kind's. `CustomizeTest` drives both paths headless: Draft writes the placeholder, opens it, and starts one new session in the project folder, in the default mode, whose request is the prompt; Draft without a wish says why and writes nothing; Create starts no session.

## Not done

A part made for the user (`~/.lotuspad`) lies outside the session's folder; a backend that keeps its writes inside the folder asks for it, or refuses it, as it would for any such file.
