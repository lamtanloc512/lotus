# 0125. Step timing: when each item happened and what each model call used

- Status: Proposed
- Date: 2026-12-11
- Area: `lotus.agent` (`Session`, `AgentEvent`, `SessionCodec`, the four backends' readers), Lotus Studio's shell (`AgentMessage`, `RunPerformer`, `AnswerPerformer`, `AgentHandler`) and its Statistics and Trajectory tabs (ADR 0124)

## Context

ADR 0124 gave a session two more ways to read it: Trajectory, the run on a strip of lanes, and Statistics, a card per turn and step with model time, first token, output speed, tool time, context, cache hit and total time. A session recorded none of those. It held its items in order, the last call's counts in one `Usage`, and nothing about when. The tabs showed "—" everywhere and drew the strip in recorded order.

The backends report much of it, each in its own way and each a different part. A figure must be what the backend said, never a guess (ADR 0031).

## Decision

### Times, stamped in the shell

Every item has a `Session.Stamp(began, ended)` in epoch milliseconds, kept in `Session.times`, one per item at the same index; `0` is not recorded.

- `Session.apply(s, event, at)` stays pure: the time is a parameter, the envelope of the event. The shell sets `at` where it receives the event: Studio's `AgentMessage.Event` carries it, read from the injected `InstantSource` by `RunPerformer` and `AnswerPerformer` as each event comes; the command line stamps each event as it reads it. `apply(s, event)` is `apply(s, event, 0)`: untimed.
- An item begins when the event that added it came. A tool call and a sub-agent also end, when their result or their last state came. A steer begins when the model read it (`Steered`). `Finished` ends what was still running.
- The request is stamped when its run starts: `RunPerformer` sends `AgentMessage.Sent(session, at)` before the run, and `Session.sent(at)` stamps the newest request once.
- **Law:** a stamp never changes while its item stays the same instance. `sent` replaces the request with a copy to keep it. Every cache that reuses work by an item's identity (the codec's append, Trajectory's and Statistics' derivations) also compares the stamp's identity, so a stamp alone that changed is seen.

### Model calls, as reported

`AgentEvent.Call(id, context, cached, output, began, first, last)` is one call to the model: the tokens in its window (cached part included), the part read from the cache, the tokens it wrote, when it was sent, its first token and its last. `-1` is a count not reported, `0` a time not reported. Pieces of one call fold by `merge`, a monoid: a figure reported later wins, one not reported keeps the earlier.

A call is stored as a transcript item, `Session.Call`, beside the step's items. A call with an id merges into the call of that id in the open turn; an empty id never merges. The conversation, the replay and the sub-agent views draw nothing for it. The session-wide `Usage` is unchanged and still fed by `AgentEvent.Usage`.

| Backend | Context | Cached | Output | Sent | First token | Last token |
|---|---|---|---|---|---|---|
| Lotuspad's own agent (AgentScope 2.0.5) | yes, `ChatUsage.inputTokens` | yes, `cachedTokens` | yes, `outputTokens` | yes, `ModelCallStartEvent.createdAt` | yes, `createdAt` of the call's first text, thinking or tool-call event | yes, `ModelCallEndEvent.createdAt` |
| Claude Code, stream-json with `--include-partial-messages` | yes, `message_start`'s input, cache creation and cache read | yes, cache read | yes, `message_delta`'s `output_tokens` | no: Claude Code does not say when it sent the request | yes, when the first `content_block_start` or `_delta` line was read | yes, when `message_stop` was read |
| Codex app server | yes, `thread/tokenUsage/updated`'s `last.inputTokens` | yes, `last.cachedInputTokens` | yes, `last.outputTokens` | no | no | no |
| Codex `exec` | no: only the turn's total, as before | no | no | no | no | no |
| OpenCode (`opencode serve`) | yes, `session.step.ended`'s input plus cache read | yes, cache read | yes, output | yes, `session.step.started.started` | yes, when `session.step.first-token` was read | yes, when `session.step.ended` was read |

"When it was read" is the runner's receipt time, read where it takes the line. A Codex report's id is its thread total, so one report heard twice is one call. A sub-agent's calls are kept in the sub-agent's own transcript.

### Format 9

`SessionCodec` writes format 9 and reads 4 to 9.

- An item that has a time is preceded by `at\tbegan\tended`, in the item list and inside a sub-agent's list. An item with no time has no such line, so an untimed session writes as format 8 did but for the version.
- A call is `item\tcall\tid\tcontext\tcached\toutput\tbegan\tfirst\tlast`, known only to format 9.
- A file of format 8 or older reads with no times and no calls.
- **Law:** decoding an encoded session gives the session, its times and calls included.
- Appending stays as large as what changed: a block starts at the first item whose instance or stamp changed. A streamed word writes one `at` line and one item line however long the session is.

### Statistics

Per step, from the step's `Call` items and the stamps:

- Context and cached: the last call's. Cache hit: cached over context, clamped to [0, 1], only when both are known. "cache miss": the step's hit fell below half the step before's, both known.
- Output: summed over the step's calls, only when each reported it. Model time: last token less sent, summed, only when each call has both. First token: the first call's first token less its sent time. Output speed: output over the time from first token to last, only when both are known and that time is not zero.
- Tool time: each call's end less its start, from the stamps; a sub-agent's is the seconds it worked.
- A step's time runs from where the step before ended (the request's stamp, for the first) to its latest recorded time. A turn's total is its steps' summed, so the steps tile the turn: **law**, the sums of the steps are the turn.
- An idle session's `Usage` still fills the last step's context when no call reported one.

### Trajectory

- A row's time is its item's stamp; a tool call's duration is its end less its start.
- A model call is a `MODEL` row in the step it belongs to. Its line is what the backend reported: context, cached share, output, first token and the time it wrote, each only when known; its duration runs from the request to the last token when both were recorded. A call with nothing reported says so.
- The strip lays the marks on real time when two or more are timed and they cover some time: each column covers a power of two times one second, as few as leave at most 160 columns, and names in each lane the first mark, in recorded order, that touches it. A model mark runs from its call's sent time (or first token) to its last, a tool mark from its start to its end, the others are instants. A session with no times (any written before format 9) keeps the strip in recorded order.

### Timeline

The Timeline tab shows the plan, whose tasks are not steps, and a view reads no clock it does not get from state: a running step's elapsed time does not fit it, and it is unchanged.

## Consequences

- Statistics and Trajectory show real numbers for sessions recorded from now on; older sessions read as before, with "—" and the strip in recorded order. The parity fixtures carry no times and no calls, so Studio draws them as Lotuspad does.
- Claude Code runs with `--include-partial-messages`. It sends a `stream_event` line per streamed piece, which the reader parses and mostly passes over; the text still comes whole from the `assistant` line. That costs one small JSON parse per piece, the same at any session length.
- A transcript is a little longer: one `Call` item per model call and one `at` line per item in the file.
- Codex's calls have counts but no times, so its model time, first token and speed stay "—"; Claude Code's model time and first token stay "—" for want of the sent time, though its output speed is known.
- Lotuspad receives the same calls and draws nothing for them; its tabs do not read them.

## Laws and tests

- `CallLawsTest`: `merge` is associative, has the empty call as identity, and a later figure wins.
- `SessionTimesLawsTest`: `apply` is a function of its arguments; every stamp is a time it was given; no time is time 0; a stamp changes only with its item; a call reported in pieces is one item; steers and `sent`.
- `SessionCodecTimesLawsTest` and `SessionCodecLawsTest`: format 9 round trips with random stamps and calls; format 8 reads with no times; a call before format 9 is an error; a block is as large as the change; blocks read as the whole file.
- Per backend, fed recorded lines that carry usage: `ModelCallsTest` (AgentScope), `ClaudeCallsTest`, `TokenUsageLawsTest` (Codex), `OpenCodeEventsLawsTest`.
- Studio's `StatisticsLawsTest`: the sums of the steps are the turn and the steps tile it; the speed is the output over the writing time and present only when both are known; the cache hit is in [0, 1]; a timed session derived as it grows is the session derived from nothing.
- Studio's `TrajectoryLawsTest`: a row's time is its stamp; spans never end before they start; a model call is one `MODEL` row with what was reported; the real-time strip names the first span per column and lane; a timed session derived as it grows is derived as from nothing; the strip kept while events come one by one is, at every event, the strip derived from nothing.
- `StudioTimingViewTest`: the tabs show the figures of a timed session and "—" for an untimed one, and the conversation draws a call as nothing.

## What it costs

- `Session.times` is a persistent `Seq` beside the items: an event adds or replaces one stamp.
- Statistics and Trajectory derive again only from the first item whose instance or stamp changed, as before.
- The real-time strip keeps, from the strip it made last, each prefix's earliest start and latest end and the span that names each column. When the spans it is given were derived from those, it reads only the spans after the ones kept and the columns (at most 160); it reads every span again only when the strip's first time or its column length changes, and the length doubles, so that is seldom.
