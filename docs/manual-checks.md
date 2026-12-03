# Manual checks

Run on the iQOO 13 with the debug build (`./gradlew installDebug`) and again
with the R8 release. Record the SoC temperature before speed checks.

## Fresh install

- [ ] Clear app data; start: Chats is empty, "Download a model"; Library
      shows no models and the disk free space.
- [ ] With no model, New chat opens the Library rather than a broken chat.
- [ ] `adb push` a `.gguf` to `Android/data/dev.aether.chatapp/files/`;
      reopen the app: it appears in the Library and the chat's model list.
- [ ] Push a split `-00001-of-00002.gguf`: it is not offered.

## Library and downloads

- [ ] Catalog shows the six pinned models with family, quant, size and
      backend chips.
- [ ] Download Qwen2.5 0.5B Q4_0 over Wi-Fi; progress in the notification
      and the Library; the file's SHA-256 matches the catalog; the model
      appears and chats.
- [ ] Pause in the notification and in the Library; the `.part` survives;
      Resume continues from the same byte count.
- [ ] Start a 1 GB model, `adb shell am kill dev.aether.chatapp`, reopen:
      WorkManager resumes and the hash still matches.
- [ ] Turn airplane mode on mid-download; the worker fails cleanly and
      Resume still works.
- [ ] Cancel removes the `.part` and the row.
- [ ] Low storage: with less than size + 10% free, the download refuses
      with a readable message.
- [ ] Toggle "Allow downloads on mobile data"; a download starts on
      cellular only with the toggle on.
- [ ] Search "qwen"; open a repo; "Check header" shows family, quant,
      context and backends; an unsupported Q2_K disables Download.
- [ ] Gated model without a token shows the license/token message; saving
      a token in the Library changes the button to "Token ✓"; the token
      survives a restart and is not in plain text (`adb shell run-as ...
      cat files/datastore/app_settings.preferences_pb` if curious).
- [ ] Import a local `.gguf` from Downloads; progress, hash, header facts
      and a chat with it.
- [ ] Delete a model: the file goes, the row goes, the conversation stays.
- [ ] "Free model memory" turns the engine line idle.

## Conversations

- [ ] New chat creates a conversation; the first user text becomes the
      title (40 characters).
- [ ] Send a turn, reopen from Chats after a process kill: messages and
      stats are still there.
- [ ] Multi-turn: the reused count in the stats grows; the reply streams.
- [ ] Stats panel above the composer: tap the header to collapse it to one
      line (speed, tokens, context); the choice survives a restart; tap to
      expand again.
- [ ] Stop mid-reply: the partial reply is kept, marked stopped, and the
      next turn still works.
- [ ] Rotate during a reply: the stream continues and the messages survive.
- [ ] Background the app for 15 minutes: the model is unloaded; reopening
      reloads on the next send.
- [ ] Start a long reasoning reply (LFM3 or Gemma 4 with thinking on), go
      to the home screen, then turn the screen off: after about 10 s a
      "Writing a reply…" notification shows; the reply is complete when
      you come back, and the notification is gone.
- [ ] The same with the notification's Stop: the reply ends, marked
      stopped, and the next turn works.
- [ ] Long conversation: the "older messages are out of the model's
      memory" marker appears; the last user message still fits.
- [ ] Rename and delete a conversation; the model file stays.
- [ ] Long-press a user message: Copy, Edit (edits, truncates the tail,
      replies again), Delete.
- [ ] Long-press an assistant reply: Copy, Regenerate, Delete.
- [ ] Markdown: bold, italic, bullets, numbered lists, inline code, a
      fenced code block with a working Copy button.
- [ ] Markdown (2026-11-12 additions): ask for "a table comparing three
      phones" — columns line up, the header is shaded, a wide table
      scrolls sideways, in light and dark theme; a block quote has its
      bar the full height; a nested list indents; a link opens the
      browser; a table streams in without jumping about.
- [ ] Menu → Share chat: the share sheet opens with the chat as Markdown;
      paste into a notes app keeps the turns, a stopped reply says
      "(stopped)"; the item is greyed out while a reply streams.
- [ ] Drawer search: typing filters to chats whose title or messages
      contain the text, the match in bold; "No chats contain …" for none;
      the clear button brings the dated list back; opening a result ends
      the search. `ChatSearchDaoTest` covers the query itself.

## Agent tools and math (2026-12-03)

The tools and web search landed with unit tests (`AgentTest`,
`NativeToolsTest`) and device tests (`SearchSandboxDeviceTest`,
`EngineApiDeviceTest`), all passing on the iQOO 13 on 2026-12-03. Not yet
checked by hand in a real chat:

- [ ] run_code: ask for something that needs a script; the code runs in
      the sandbox and the result comes back into the reply.
- [ ] Web search: the Allow/Deny card shows before a search; Deny stops
      it cleanly, Allow runs it with the Tavily key.
- [ ] Stop during a search ends it, and the next turn works.
- [ ] Tool results are collapsed by default and expand on tap.
- [ ] Math: inline and display formulas render in replies, in light and
      dark theme, and while streaming.

## Settings

- [ ] Backend CPU/GPU/DSP: each loads and replies; a backend that refuses
      falls back to CPU with a notice (once a model that refuses is found).
- [ ] Cores `2-7`; context length; system prompt; temperature/top-p;
      longest reply (a fixed value, or unlimited); thinking (family / off /
      on); prompt lookup; fixed seed.
- [ ] "Unlimited reply": a reply runs until the model ends it or the
      context fills, and the fixed field is disabled while it is on.
- [ ] LFM3 defaults to family sampling (temperature 0.1, family top-k).
- [ ] "Measure" loads CPU/GPU/DSP and shows load time and decode tok/s;
      record them in `docs/backends.md`.
- [ ] "Unload" frees the session.

## Release

- [ ] `keystore.properties` (not committed) makes a signed release; without
      it the build is debug-signed.
- [ ] R8 release: catalog, search, import, download, chat, rename/delete,
      Markdown and settings all work.
- [ ] Record the app speeds next to the engine's numbers for the same model
      in `../Aether/results/release/`.

## Known gaps

- A reply still generating when Android force-stops the process is saved up
  to the last 500 ms and marked stopped on the next open. While the app is
  backgrounded or the screen is off, `ReplyService` keeps it running.
- The engine has no unlimited `max_tokens`: the app sends the room the
  prompt leaves behind, and generation still stops at the context.
- The per-model context cap is 8192 tokens, or 4096 for a model over 2 GB
  on an 8 GB phone: a conservative size/RAM cap, not a per-layer KV
  calculation. New models default to 4096.
