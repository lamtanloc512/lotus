# 142. Lotus Studio's look is one instance while its inputs stay the same

> Vietnamese reader copy: [0142-studio-look-kept-by-identity.vi.md](0142-studio-look-kept-by-identity.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-14
- **Status:** Accepted
- **Context:** A streamed word in the Agent view allocated about 2.5 MB per step, and 7 to 10 MB
  when the session had changed one 5000-line file, with the right-hand panel shut. A profile
  (`StudioBench`, JFR's allocation samples summed by their `lotus.` frames) showed every visible row
  of the conversation drawn again on every word. The rows' split keeps a row while its context is
  equal, and the context holds the theme by identity; `Studio.look()` made a new `Look`, so a new
  `Theme`, on every call (`Look.with` for the UI font and size). The context changed each frame,
  the lazy column dropped its rows, and the finished turn's end ran `FileChange.counts`, a Myers
  diff of the whole file, every frame (64% of the bytes in that session). The rest was the key map's
  commands found by walking the registry once per binding and the root box copied once per key
  binding.

## Decision

**`Studio.look()` gives the same instance while its base look (by identity), UI fonts and type
scale are equal**: a one-entry memo of what it was made from. Views that key memos on the theme's
identity hit every frame.

**A change's line counts are worked out once**: `domain.agent.ChangeCounts.of(change)`, a `Memo`
bounded to 512 changes and 64 M characters, is what the turn's end, the session header, the
overview, the file preview and the conflict dialog read instead of `FileChange.counts`.

**The key map is put on the root once a frame without quadratic work**: `CommandRegistry.find`
reads an index by id kept for the registry asked last, and `StudioView.keys` builds the root's
handler list once instead of copying the box for each binding.

## Consequences

- A streamed word costs about 1 MB per step, the same with or without a 5000-line change, and flat
  from 20 to 400 turns. What is left is the window's other parts laid out again and the live reply
  read and wrapped again as it grows.
- Laws: `LookIdentityLawsTest` (the same look while the settings are unchanged; it follows the UI
  font size), `ChangeCountsLawsTest` (the change's own counts, the same tally asked again),
  `CommandRegistryLawsTest` (find agrees with a walk whichever registry was asked before).
- `StudioBench#streamedWordsWithABigChange` compares the two sessions after a warm-up, interleaved.
